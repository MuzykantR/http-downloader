/**
 * Текущий статус задачи загрузки.
 */
public enum DownloadStatus {
    WAITING,
    DOWNLOADING,
    PAUSED,
    RETRYING,
    COMPLETED,
    CANCELLED,
    FAILED
}
