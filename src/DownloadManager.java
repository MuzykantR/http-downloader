import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Управляет пулом потоков, очередью загрузок, отменой, паузой и итоговым отчетом.
 */
public class DownloadManager {
    private final int maxConcurrent;
    private final int maxRetries;
    private final long retryDelayMs;
    private final Path outputDir;
    private final List<DownloadTask> tasks = new ArrayList<>();
    private final ConcurrentHashMap<Integer, Future<?>> futures = new ConcurrentHashMap<>();

    private ExecutorService executor;
    private long batchStartMs = 0;
    private long batchEndMs = 0;

    public DownloadManager(int maxConcurrent, int maxRetries, long retryDelayMs, Path outputDir) {
        this.maxConcurrent = maxConcurrent;
        this.maxRetries = maxRetries;
        this.retryDelayMs = retryDelayMs;
        this.outputDir = outputDir;
    }

    /**
     * Читает список HTTP/HTTPS ссылок из текстового файла, пропуская пустые строки и комментарии с #.
     */
    public static List<String> loadUrlsFromFile(Path filePath) throws IOException {
        List<String> lines = Files.readAllLines(filePath, StandardCharsets.UTF_8);
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String lower = line.toLowerCase();
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                throw new IOException("Некорректный URL в строке " + (i + 1) + ": " + line);
            }
            urls.add(line);
        }
        return urls;
    }

    /**
     * Создает задачи и запускает их в фиксированном пуле потоков.
     */
    public void startDownloads(List<String> urls) throws IOException {
        Files.createDirectories(outputDir);
        tasks.clear();
        futures.clear();

        batchStartMs = System.currentTimeMillis();
        batchEndMs = 0;
        executor = Executors.newFixedThreadPool(maxConcurrent);

        for (int i = 0; i < urls.size(); i++) {
            int taskId = i + 1;
            String url = urls.get(i);
            String fileName = makeFileName(taskId, url);
            Path targetPath = outputDir.resolve(fileName);

            DownloadTask task = new DownloadTask(taskId, url, fileName, targetPath);
            tasks.add(task);

            DownloadWorker worker = new DownloadWorker(task, maxRetries, retryDelayMs);
            Future<?> future = executor.submit(worker);
            futures.put(taskId, future);
        }
    }

    private String makeFileName(int taskId, String url) {
        String path = URI.create(url).getPath();
        String name = "file.bin";
        if (path != null && !path.isEmpty()) {
            int slash = path.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < path.length()) {
                String tail = path.substring(slash + 1);
                if (!tail.isEmpty()) {
                    name = tail;
                }
            }
        }
        return taskId + "_" + name;
    }

    /**
     * Отменяет отдельную загрузку по ее номеру.
     */
    public boolean cancelTask(int taskId) {
        DownloadTask task = findTaskById(taskId);
        if (task == null) {
            return false;
        }
        DownloadStatus status = task.getStatus();
        if (status == DownloadStatus.COMPLETED || status == DownloadStatus.CANCELLED || status == DownloadStatus.FAILED) {
            return false;
        }
        task.requestCancel();
        task.setStatus(DownloadStatus.CANCELLED);
        Future<?> future = futures.get(taskId);
        if (future != null) {
            future.cancel(true);
        }
        return true;
    }

    public void cancelAll() {
        for (DownloadTask task : tasks) {
            cancelTask(task.getId());
        }
    }

    /**
     * Ставит активную или ожидающую задачу на паузу.
     */
    public boolean pauseTask(int taskId) {
        DownloadTask task = findTaskById(taskId);
        if (task == null) {
            return false;
        }
        DownloadStatus status = task.getStatus();
        if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.WAITING || status == DownloadStatus.RETRYING) {
            task.pause();
            if (status == DownloadStatus.DOWNLOADING) {
                task.setStatus(DownloadStatus.PAUSED);
            }
            return true;
        }
        return false;
    }

    /**
     * Возобновляет задачу, стоящую на паузе.
     */
    public boolean resumeTask(int taskId) {
        DownloadTask task = findTaskById(taskId);
        if (task == null || !task.isPaused()) {
            return false;
        }
        task.resume();
        if (task.getStatus() == DownloadStatus.PAUSED) {
            task.setStatus(DownloadStatus.DOWNLOADING);
        }
        return true;
    }

    /**
     * Ждет завершения всех задач и закрывает пул потоков.
     */
    public void waitForCompletion() {
        if (executor == null) {
            return;
        }
        for (DownloadTask task : tasks) {
            Future<?> future = futures.get(task.getId());
            if (future == null) {
                continue;
            }
            try {
                future.get();
            } catch (CancellationException e) {
                task.setStatus(DownloadStatus.CANCELLED);
                if (task.getEndTimeMs() == 0) {
                    task.setEndTimeMs(System.currentTimeMillis());
                }
            } catch (ExecutionException e) {
                String msg = e.getMessage();
                if (e.getCause() != null) {
                    msg = e.getCause().getMessage();
                }
                task.setErrorMessage(msg);
                task.setStatus(DownloadStatus.FAILED);
                if (task.getEndTimeMs() == 0) {
                    task.setEndTimeMs(System.currentTimeMillis());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        executor.shutdown();
        batchEndMs = System.currentTimeMillis();
    }

    public List<DownloadTask> getTasks() {
        return tasks;
    }

    public DownloadReport buildReport() {
        long duration = batchEndMs - batchStartMs;
        return new DownloadReport(tasks, duration);
    }

    private DownloadTask findTaskById(int taskId) {
        for (DownloadTask task : tasks) {
            if (task.getId() == taskId) {
                return task;
            }
        }
        return null;
    }
}
