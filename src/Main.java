import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Точка входа и консольный интерфейс загрузчика.
 */
public class Main {
    private static final long RETRY_DELAY_MS = 1000;
    private static final long PROGRESS_INTERVAL_MS = 1500;

    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);
        LocalTestServer demoServer = null;

        try {
            System.out.println("Многопоточный загрузчик файлов");
            System.out.println("1 - список URL из файла");
            System.out.println("2 - демо-режим (локальный сервер)");

            int mode = readInt(scanner, "Режим (1 или 2, Enter = 1): ", 1, 2, 1);

            Path urlsPath;
            if (mode == 2) {
                demoServer = new LocalTestServer();
                demoServer.start();
                urlsPath = Paths.get("demo_urls.txt");
                demoServer.writeDemoUrlsFile(urlsPath);
                System.out.println("Локальный сервер запущен, список ссылок в " + urlsPath);
            } else {
                urlsPath = readFilePath(scanner, "Файл со списком URL (Enter = urls.txt): ", "urls.txt");
            }

            List<String> urls = DownloadManager.loadUrlsFromFile(urlsPath);
            if (urls.isEmpty()) {
                System.out.println("В файле нет ссылок.");
                return;
            }
            System.out.println("Ссылок в списке: " + urls.size());

            String folder = readLineOrDefault(scanner, "Папка сохранения (Enter = downloads): ", "downloads");
            int maxConcurrent = readInt(scanner, "Одновременных загрузок (1..32, Enter = 2): ", 1, 32, 2);
            int maxRetries = readInt(scanner, "Повторов при ошибке (0..10, Enter = 2): ", 0, 10, 2);

            DownloadManager manager = new DownloadManager(maxConcurrent, maxRetries, RETRY_DELAY_MS, Paths.get(folder));
            manager.startDownloads(urls);

            System.out.println("Команды: status | pause <id> | resume <id> | cancel <id> | cancel all");

            AtomicBoolean finished = new AtomicBoolean(false);
            Object printLock = new Object();

            ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor();
            monitor.scheduleAtFixedRate(new Runnable() {
                @Override
                public void run() {
                    synchronized (printLock) {
                        if (!finished.get()) {
                            printProgress(manager.getTasks());
                        }
                    }
                }
            }, 0, PROGRESS_INTERVAL_MS, TimeUnit.MILLISECONDS);

            Thread inputThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (!finished.get() && scanner.hasNextLine()) {
                        String line = scanner.nextLine();
                        if (finished.get()) {
                            break;
                        }
                        handleCommand(line, manager, printLock);
                    }
                }
            });
            inputThread.setDaemon(true);
            inputThread.start();

            manager.waitForCompletion();
            finished.set(true);
            monitor.shutdownNow();

            synchronized (printLock) {
                printProgress(manager.getTasks());
                DownloadReport report = manager.buildReport();
                System.out.println(report.formatText());
                Path reportPath = Paths.get("report.txt");
                report.saveToFile(reportPath);
                System.out.println("Отчет записан в " + reportPath.toAbsolutePath());
            }
        } catch (IOException e) {
            System.out.println("Ошибка: " + e.getMessage());
        } finally {
            if (demoServer != null) {
                demoServer.stop();
            }
        }
    }

    private static void handleCommand(String rawLine, DownloadManager manager, Object printLock) {
        String trimmed = rawLine.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        String[] parts = trimmed.split("\\s+");
        String cmd = parts[0].toLowerCase();

        synchronized (printLock) {
            if (cmd.equals("status")) {
                printProgress(manager.getTasks());
                return;
            }
            if (cmd.equals("cancel") && parts.length >= 2 && parts[1].equalsIgnoreCase("all")) {
                manager.cancelAll();
                System.out.println("Отменены все загрузки.");
                return;
            }
            if (cmd.equals("cancel") || cmd.equals("pause") || cmd.equals("resume")) {
                if (parts.length < 2) {
                    System.out.println("Нужен номер задачи.");
                    return;
                }
                int id;
                try {
                    id = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    System.out.println("Неверный номер: " + parts[1]);
                    return;
                }
                if (cmd.equals("cancel")) {
                    if (manager.cancelTask(id)) {
                        System.out.println("Задача #" + id + " отменена.");
                    } else {
                        System.out.println("Нельзя отменить задачу #" + id);
                    }
                } else if (cmd.equals("pause")) {
                    if (manager.pauseTask(id)) {
                        System.out.println("Задача #" + id + " на паузе.");
                    } else {
                        System.out.println("Нельзя поставить на паузу задачу #" + id);
                    }
                } else {
                    if (manager.resumeTask(id)) {
                        System.out.println("Задача #" + id + " возобновлена.");
                    } else {
                        System.out.println("Нельзя возобновить задачу #" + id);
                    }
                }
                return;
            }
            System.out.println("Неизвестная команда: " + trimmed);
        }
    }

    private static void printProgress(List<DownloadTask> tasks) {
        System.out.println();
        for (DownloadTask task : tasks) {
            String bar = buildBar(task.getProgressPercent(), task.getStatus());
            String done = DownloadReport.formatBytes(task.getDownloadedBytes());
            String total = "?";
            if (task.getTotalBytes() > 0) {
                total = DownloadReport.formatBytes(task.getTotalBytes());
            }
            String err = "";
            if (task.getStatus() == DownloadStatus.RETRYING || task.getStatus() == DownloadStatus.FAILED) {
                if (!task.getErrorMessage().isEmpty()) {
                    err = " (" + task.getErrorMessage() + ")";
                }
            }
            System.out.println(String.format("#%-2d %-16s %s  %9s / %-9s  %-11s [попытка %d]%s",
                    task.getId(), task.getFileName(), bar, done, total, task.getStatus().name(), task.getAttempts(), err));
        }
    }

    private static String buildBar(int percent, DownloadStatus status) {
        if (percent < 0) {
            if (status == DownloadStatus.COMPLETED) {
                percent = 100;
            } else {
                return "[    ?     ]   ? ";
            }
        }
        int filled = (percent * 10) / 100;
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 10; i++) {
            if (i < filled) {
                sb.append("#");
            } else {
                sb.append("-");
            }
        }
        sb.append("] ");
        sb.append(String.format("%3d%%", percent));
        return sb.toString();
    }

    private static int readInt(Scanner scanner, String prompt, int min, int max, int defaultValue) {
        while (true) {
            System.out.print(prompt);
            String line = scanner.nextLine().trim();
            if (line.isEmpty()) {
                return defaultValue;
            }
            try {
                int value = Integer.parseInt(line);
                if (value >= min && value <= max) {
                    return value;
                }
                System.out.println("Нужно число от " + min + " до " + max);
            } catch (NumberFormatException e) {
                System.out.println("Введите целое число.");
            }
        }
    }

    private static String readLineOrDefault(Scanner scanner, String prompt, String defaultValue) {
        System.out.print(prompt);
        String line = scanner.nextLine().trim();
        if (line.isEmpty()) {
            return defaultValue;
        }
        return line;
    }

    private static Path readFilePath(Scanner scanner, String prompt, String defaultPath) {
        while (true) {
            String text = readLineOrDefault(scanner, prompt, defaultPath);
            Path path = Paths.get(text);
            if (Files.isRegularFile(path)) {
                return path;
            }
            System.out.println("Файл не найден: " + text);
        }
    }
}
