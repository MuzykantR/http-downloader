import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;

/**
 * Рабочая задача для скачивания одного файла по HTTP с повторными попытками.
 */
public class DownloadWorker implements Runnable {
    private static final int BUFFER_SIZE = 8192;

    private final DownloadTask task;
    private final int maxRetries;
    private final long retryDelayMs;

    public DownloadWorker(DownloadTask task, int maxRetries, long retryDelayMs) {
        this.task = task;
        this.maxRetries = maxRetries;
        this.retryDelayMs = retryDelayMs;
    }

    /**
     * Скачивает файл с учетом паузы, отмены и повторов при временных ошибках.
     */
    @Override
    public void run() {
        if (isStopped()) {
            task.setStatus(DownloadStatus.CANCELLED);
            return;
        }

        task.setStartTimeMs(System.currentTimeMillis());
        int totalAttempts = maxRetries + 1;

        for (int attempt = 1; attempt <= totalAttempts; attempt++) {
            HttpURLConnection connection = null;
            try {
                task.waitIfPaused();
                if (isStopped()) {
                    finish(DownloadStatus.CANCELLED, "");
                    return;
                }

                task.incrementAttempts();
                task.resetDownloadedBytes();
                task.setStatus(DownloadStatus.DOWNLOADING);

                connection = (HttpURLConnection) URI.create(task.getUrl()).toURL().openConnection();
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(10000);

                int code = connection.getResponseCode();
                if (code >= 200 && code < 300) {
                    task.setTotalBytes(connection.getContentLengthLong());
                    boolean ok = downloadBody(connection);
                    if (ok) {
                        finish(DownloadStatus.COMPLETED, "");
                    } else {
                        deletePartialFile();
                        finish(DownloadStatus.CANCELLED, "");
                    }
                    return;
                }

                deletePartialFile();
                if (code >= 500 && attempt < totalAttempts) {
                    if (!waitBeforeRetry("HTTP " + code)) {
                        finish(DownloadStatus.CANCELLED, "");
                        return;
                    }
                } else {
                    finish(DownloadStatus.FAILED, "HTTP " + code);
                    return;
                }
            } catch (InterruptedException e) {
                deletePartialFile();
                Thread.currentThread().interrupt();
                finish(DownloadStatus.CANCELLED, "");
                return;
            } catch (IOException e) {
                deletePartialFile();
                if (isStopped()) {
                    finish(DownloadStatus.CANCELLED, "");
                    return;
                }
                String reason = e.getMessage();
                if (reason == null || reason.isEmpty()) {
                    reason = e.getClass().getSimpleName();
                }
                if (attempt < totalAttempts) {
                    if (!waitBeforeRetry(reason)) {
                        finish(DownloadStatus.CANCELLED, "");
                        return;
                    }
                } else {
                    finish(DownloadStatus.FAILED, reason);
                    return;
                }
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
    }

    private boolean downloadBody(HttpURLConnection connection) throws IOException, InterruptedException {
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = connection.getInputStream();
             FileOutputStream out = new FileOutputStream(task.getOutputPath().toFile())) {
            while (true) {
                task.waitIfPaused();
                if (isStopped()) {
                    return false;
                }
                task.setStatus(DownloadStatus.DOWNLOADING);
                int bytesRead = in.read(buffer);
                if (bytesRead == -1) {
                    break;
                }
                if (isStopped()) {
                    return false;
                }
                out.write(buffer, 0, bytesRead);
                task.addDownloadedBytes(bytesRead);
            }
            return true;
        }
    }

    private boolean waitBeforeRetry(String reason) {
        task.setErrorMessage(reason);
        task.setStatus(DownloadStatus.RETRYING);
        try {
            Thread.sleep(retryDelayMs);
            return !isStopped();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean isStopped() {
        return task.isCancelled() || Thread.currentThread().isInterrupted();
    }

    private void finish(DownloadStatus status, String error) {
        task.setErrorMessage(error);
        task.setStatus(status);
        task.setEndTimeMs(System.currentTimeMillis());
    }

    private void deletePartialFile() {
        try {
            Files.deleteIfExists(task.getOutputPath());
        } catch (IOException e) {
        }
    }
}
