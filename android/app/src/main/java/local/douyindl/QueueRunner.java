package local.douyindl;

/** Runs a queue one item at a time; a failure never stops the rest of the batch. */
public final class QueueRunner {
    public interface Runner { Result execute(DownloadQueue.Item item) throws Exception; }

    public interface Listener {
        void onFinished(DownloadQueue.Item item, Exception error);
        void onIdle();
    }

    public static final class Result {
        public final String file;
        public final long bytes;
        public final String quality;
        public Result(String file, long bytes, String quality) { this.file = file; this.bytes = bytes; this.quality = quality; }
    }

    private final DownloadQueue queue;
    private final Runner runner;
    private final Listener listener;
    private volatile boolean canceled;
    private volatile Thread worker;

    public QueueRunner(DownloadQueue queue, Runner runner, Listener listener) {
        this.queue = queue;
        this.runner = runner;
        this.listener = listener;
    }

    /** Blocking loop; call from a background thread. */
    public void run() {
        worker = Thread.currentThread();
        try {
            while (!canceled) {
                DownloadQueue.Item item = queue.nextPending();
                if (item == null) break;
                queue.markRunning(item);
                Exception failure = null;
                try {
                    Result result = runner.execute(item);
                    if (!canceled) queue.markDone(item, result.file, result.bytes, result.quality);
                    else queue.markCanceled(item, "已取消");
                } catch (Exception error) {
                    failure = error;
                    if (canceled || item.state == DownloadQueue.State.CANCELED) queue.markCanceled(item, "已取消");
                    else queue.markFailed(item, error.getMessage() == null ? "下载失败。" : error.getMessage());
                }
                if (listener != null) listener.onFinished(item, failure);
            }
        } finally {
            if (listener != null) listener.onIdle();
        }
    }

    /** Stops the current item and cancels everything still pending. */
    public void cancel() {
        canceled = true;
        queue.cancelAll();
        Thread current = worker;
        if (current != null) current.interrupt();
    }

    public boolean isCanceled() { return canceled; }
}
