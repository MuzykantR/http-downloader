import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Итоговый отчет по всем задачам загрузки с сохранением в текстовый файл.
 */
public class DownloadReport {
    private final List<DownloadTask> tasks;
    private final long totalDurationMs;

    public DownloadReport(List<DownloadTask> tasks, long totalDurationMs) {
        this.tasks = tasks;
        this.totalDurationMs = totalDurationMs;
    }

    /**
     * Формирует текстовую таблицу по задачам и общую сводку.
     */
    public String formatText() {
        int completedCount = 0;
        int cancelledCount = 0;
        int failedCount = 0;
        long totalBytes = 0;

        StringBuilder sb = new StringBuilder();
        sb.append("=== Итоговый отчет ===\n");
        sb.append(String.format("%-4s %-20s %-11s %-11s %-8s %-8s %s%n",
                "ID", "Файл", "Статус", "Размер", "Попытки", "Время", "Ошибка"));
        sb.append("------------------------------------------------------------------------------\n");

        for (DownloadTask task : tasks) {
            DownloadStatus status = task.getStatus();
            switch (status) {
                case COMPLETED:
                    completedCount++;
                    totalBytes += task.getDownloadedBytes();
                    break;
                case CANCELLED:
                    cancelledCount++;
                    break;
                case FAILED:
                    failedCount++;
                    break;
                default:
                    break;
            }

            String sizeText = formatBytes(task.getDownloadedBytes());
            String timeText = String.format("%.2f с", task.getElapsedMillis() / 1000.0);
            String errorText = task.getErrorMessage();
            if (errorText == null || errorText.isEmpty()) {
                errorText = "-";
            }

            sb.append(String.format("%-4d %-20s %-11s %-11s %-8d %-8s %s%n",
                    task.getId(),
                    task.getFileName(),
                    status.name(),
                    sizeText,
                    task.getAttempts(),
                    timeText,
                    errorText));
        }

        double seconds = totalDurationMs / 1000.0;
        long avgSpeed = 0;
        if (seconds > 0) {
            avgSpeed = (long) (totalBytes / seconds);
        }

        sb.append("------------------------------------------------------------------------------\n");
        sb.append("Всего: ").append(tasks.size())
                .append(" | Успешно: ").append(completedCount)
                .append(" | Отменено: ").append(cancelledCount)
                .append(" | Ошибки: ").append(failedCount).append("\n");
        sb.append("Скачано: ").append(formatBytes(totalBytes))
                .append(" | Время: ").append(String.format("%.2f с", seconds))
                .append(" | Средняя скорость: ").append(formatBytes(avgSpeed)).append("/с\n");

        return sb.toString();
    }

    /**
     * Сохраняет сформированный отчет в UTF-8 файл.
     */
    public void saveToFile(Path path) throws IOException {
        Files.writeString(path, formatText(), StandardCharsets.UTF_8);
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "?";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format("%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        return String.format("%.2f MB", mb);
    }
}
