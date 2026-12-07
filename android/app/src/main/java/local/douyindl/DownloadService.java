package local.douyindl;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Foreground download of one resolved video; the activity drives the batch order. */
public final class DownloadService extends Service {
    public static final String ACTION_START = "local.douyindl.START";
    public static final String ACTION_CANCEL = "local.douyindl.CANCEL";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_QUALITY = "quality";
    public static final String EXTRA_VIDEO_ID = "videoId";
    private static final String CHANNEL = "downloads";
    private static final int NOTIFICATION_ID = 41;

    private final AtomicBoolean canceled = new AtomicBoolean(false);
    private Thread worker;
    private NotificationManager notifications;
    private HistoryStore history;
    private volatile int lastPercent = -1;

    public static void start(Context context, String url, String title, String quality, String videoId) {
        Intent intent = new Intent(context, DownloadService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_QUALITY, quality)
                .putExtra(EXTRA_VIDEO_ID, videoId);
        context.startForegroundService(intent);
    }

    public static void cancel(Context context) {
        context.startService(new Intent(context, DownloadService.class).setAction(ACTION_CANCEL));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notifications = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        history = new HistoryStore(new File(getFilesDir(), "download-history.json"), 200);
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        notifications.createNotificationChannel(channel);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(startId); return START_NOT_STICKY; }
        if (ACTION_CANCEL.equals(intent.getAction())) {
            canceled.set(true);
            Thread running = worker;
            if (running != null) running.interrupt();
            DownloadBus.finished(false, "已取消。", null);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String url = intent.getStringExtra(EXTRA_URL);
        if (url == null) { stopSelf(startId); return START_NOT_STICKY; }
        canceled.set(false);
        lastPercent = -1;
        startForeground(NOTIFICATION_ID, buildNotification(0, 0, "准备下载…"));
        final String title = intent.getStringExtra(EXTRA_TITLE);
        final String quality = intent.getStringExtra(EXTRA_QUALITY);
        final String videoId = intent.getStringExtra(EXTRA_VIDEO_ID);
        worker = new Thread(() -> download(url, title, quality, videoId, startId), "video-download");
        worker.start();
        return START_NOT_STICKY;
    }

    private void download(String url, String title, String quality, String videoId, int startId) {
        try {
            MediaStoreSaver.Saved saved = MediaStoreSaver.save(this, url, title, canceled, (received, total) -> {
                DownloadBus.progress(received, total);
                updateNotification(received, total);
            });
            history.add(new HistoryStore.Entry(saved.uri, saved.name, saved.bytes, videoId, quality, System.currentTimeMillis()));
            DownloadBus.finished(true, "已保存 " + saved.name, saved.uri);
        } catch (Exception error) {
            String message = error.getMessage() == null ? "下载失败。" : error.getMessage();
            DownloadBus.finished(false, canceled.get() ? "已取消。" : message, null);
        } finally {
            try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception ignored) {}
            stopSelf(startId);
        }
    }

    private void updateNotification(long received, long total) {
        int percent = total > 0 ? (int) (received * 100 / total) : -1;
        if (percent >= 0 && percent == lastPercent) return;
        lastPercent = percent;
        String text = total > 0
                ? String.format(Locale.US, "%.1f / %.1f MB", received / 1048576.0, total / 1048576.0)
                : String.format(Locale.US, "%.1f MB", received / 1048576.0);
        notifications.notify(NOTIFICATION_ID, buildNotification(percent, received, text));
    }

    private Notification buildNotification(int percent, long received, String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open);
        if (percent >= 0) builder.setProgress(100, Math.min(100, percent), false);
        else builder.setProgress(0, 0, true);
        return builder.build();
    }

    @Override
    public void onDestroy() {
        canceled.set(true);
        Thread running = worker;
        if (running != null) running.interrupt();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
