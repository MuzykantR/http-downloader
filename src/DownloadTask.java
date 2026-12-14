import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Модель одной задачи загрузки: URL, файл, прогресс, попытки и управление паузой/отменой.
 */
public class DownloadTask {
    private final int id;
    private final String url;
    private final String fileName;
    private final Path outputPath;
    private final AtomicLong downloadedBytes = new AtomicLong(0);
    private final AtomicInteger attempts = new AtomicInteger(0);
    private final Object pauseLock = new Object();

    private volatile DownloadStatus status = DownloadStatus.WAITING;
    private volatile long totalBytes = -1;
    private volatile String errorMessage = "";
    private volatile long startTimeMs = 0;
    private volatile long endTimeMs = 0;
    private volatile boolean cancelled = false;
    private volatile boolean paused = false;

    public DownloadTask(int id, String url, String fileName, Path outputPath) {
        this.id = id;
        this.url = url;
        this.fileName = fileName;
        this.outputPath = outputPath;
    }

    public int getId() {
        return id;
    }

    public String getUrl() {
        return url;
    }

    public String getFileName() {
        return fileName;
    }

    public Path getOutputPath() {
        return outputPath;
    }

    public DownloadStatus getStatus() {
        return status;
    }

    public void setStatus(DownloadStatus status) {
        this.status = status;
    }

    public long getDownloadedBytes() {
        return downloadedBytes.get();
    }

    public void addDownloadedBytes(long delta) {
        downloadedBytes.addAndGet(delta);
    }

    public void resetDownloadedBytes() {
        downloadedBytes.set(0);
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public void setTotalBytes(long totalBytes) {
        this.totalBytes = totalBytes;
    }

    public int getAttempts() {
        return attempts.get();
    }

    public void incrementAttempts() {
        attempts.incrementAndGet();
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        if (errorMessage == null) {
            this.errorMessage = "";
        } else {
            this.errorMessage = errorMessage;
        }
    }

    public void setStartTimeMs(long startTimeMs) {
        this.startTimeMs = startTimeMs;
    }

    public long getEndTimeMs() {
        return endTimeMs;
    }

    public void setEndTimeMs(long endTimeMs) {
        this.endTimeMs = endTimeMs;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public boolean isPaused() {
        return paused;
    }

    /**
     * Помечает задачу отмененной и будит поток, если он стоит на паузе.
     */
    public void requestCancel() {
        synchronized (pauseLock) {
            cancelled = true;
            paused = false;
            pauseLock.notifyAll();
        }
    }

    /**
     * Приостанавливает задачу до вызова resume или отмены.
     */
    public void pause() {
        synchronized (pauseLock) {
            if (!cancelled) {
                paused = true;
            }
        }
    }

    /**
     * Снимает задачу с паузы и будит ожидающий поток.
     */
    public void resume() {
        synchronized (pauseLock) {
            paused = false;
            pauseLock.notifyAll();
        }
    }

    /**
     * Блокирует рабочий поток, пока задача находится на паузе.
     */
    public void waitIfPaused() throws InterruptedException {
        synchronized (pauseLock) {
            while (paused && !cancelled) {
                status = DownloadStatus.PAUSED;
                pauseLock.wait();
            }
        }
    }

    public int getProgressPercent() {
        if (totalBytes <= 0) {
            return -1;
        }
        return (int) ((downloadedBytes.get() * 100) / totalBytes);
    }

    public long getElapsedMillis() {
        if (startTimeMs <= 0) {
            return 0;
        }
        if (endTimeMs <= 0) {
            return System.currentTimeMillis() - startTimeMs;
        }
        return endTimeMs - startTimeMs;
    }
}
