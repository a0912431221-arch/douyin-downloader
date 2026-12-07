package local.douyindl;

import java.util.concurrent.CopyOnWriteArrayList;

/** In-process progress fan-out between the download service and the visible screen. */
public final class DownloadBus {
    public interface Listener {
        void onProgress(long received, long total);
        void onFinished(boolean success, String message, String fileUri);
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private DownloadBus() {}

    public static void add(Listener listener) { if (listener != null) LISTENERS.addIfAbsent(listener); }
    public static void remove(Listener listener) { LISTENERS.remove(listener); }

    static void progress(long received, long total) {
        for (Listener listener : LISTENERS) listener.onProgress(received, total);
    }

    static void finished(boolean success, String message, String fileUri) {
        for (Listener listener : LISTENERS) listener.onFinished(success, message, fileUri);
    }
}
