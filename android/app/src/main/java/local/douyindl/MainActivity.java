package local.douyindl;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Paste or share Douyin links, acquire each target off screen, download through the service. */
@SuppressLint("SetTextI18n") // Chinese-only UI; progress strings are assembled live from byte counts.
public final class MainActivity extends Activity implements DownloadBus.Listener {
    private static final int NOTIFICATION_PERMISSION = 7;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<String> logs = Collections.synchronizedList(new ArrayList<>());

    private DownloadQueue queue;
    private HistoryStore history;
    private MetadataCollector collector;
    private DownloadQueue.Item current;
    private String qualityMode = "highest";
    private String currentQualityText = "";

    private EditText share;
    private Spinner quality;
    private Button paste;
    private Button start;
    private Button cancel;
    private Button previewPage;
    private Button diagnosticsButton;
    private ProgressBar progress;
    private TextView status;
    private TextView qualityStatus;
    private TextView historyEmpty;
    private LinearLayout queueList;
    private LinearLayout historyList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        share = findViewById(R.id.share);
        quality = findViewById(R.id.quality);
        paste = findViewById(R.id.paste);
        start = findViewById(R.id.start);
        cancel = findViewById(R.id.cancel);
        progress = findViewById(R.id.progress);
        status = findViewById(R.id.status);
        qualityStatus = findViewById(R.id.quality_status);
        historyEmpty = findViewById(R.id.history_empty);
        queueList = findViewById(R.id.queue_list);
        historyList = findViewById(R.id.history_list);

        ArrayAdapter<String> modes = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                new String[]{getString(R.string.quality_highest), getString(R.string.quality_current)});
        modes.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        quality.setAdapter(modes);

        queue = new DownloadQueue();
        history = new HistoryStore(new File(getFilesDir(), "download-history.json"), 200);
        collector = new MetadataCollector(this);

        paste.setOnClickListener(view -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null && clipboard.getPrimaryClip() != null && clipboard.getPrimaryClip().getItemCount() > 0) {
                CharSequence text = clipboard.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (text != null) share.setText(text.toString());
            }
        });
        start.setOnClickListener(view -> startBatch());
        cancel.setOnClickListener(view -> cancelAll());
        previewPage = findViewById(R.id.preview_page);
        diagnosticsButton = findViewById(R.id.diagnostics);
        previewPage.setOnClickListener(view -> togglePreview());
        diagnosticsButton.setOnClickListener(view -> showDiagnostics());
        logDiagnostic("app-start", "");
        fromIntent(getIntent());
        renderHistory();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        DownloadBus.add(this);
    }

    @Override
    protected void onStop() {
        DownloadBus.remove(this);
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        fromIntent(intent);
    }

    @Override
    protected void onDestroy() {
        collector.cancel();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void fromIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text != null && !text.isEmpty()) share.setText(text);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (collector != null && collector.isPreviewVisible()) {
            collector.hidePreview();
            status.setText("已关闭预览，读取仍在进行。");
            return;
        }
        super.onBackPressed();
    }

    private void togglePreview() {
        if (collector == null) return;
        if (collector.isPreviewVisible()) {
            collector.hidePreview();
            status.setText("已关闭预览，读取仍在进行。");
            return;
        }
        if (collector.hasPage()) {
            collector.showPreview();
            status.setText("已显示页面：完成验证或等视频播放后，按返回键关闭预览。");
            return;
        }
        status.setText("当前没有正在读取的页面。请先点“解析并下载”，在读取画质期间点此查看页面。");
    }

    private void showDiagnostics() {
        String text;
        synchronized (logs) {
            int from = Math.max(0, logs.size() - 120);
            text = String.join("\n", logs.subList(from, logs.size()));
        }
        if (text.isEmpty()) text = "暂无诊断信息。先点“解析并下载”再来看。";
        final String report = text;
        new AlertDialog.Builder(this)
                .setTitle("诊断信息（可复制后发给开发者）")
                .setMessage(report)
                .setPositiveButton("复制", (dialog, which) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("douyin-diagnostics", report));
                    status.setText("诊断信息已复制到剪贴板。");
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void logDiagnostic(String event, String detail) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + " " + event
                + (detail == null || detail.isEmpty() ? "" : " " + detail);
        logs.add(line);
        while (logs.size() > 400) logs.remove(0);
    }

    private void startBatch() {
        if (current != null) { status.setText("已有任务在进行，请先取消。"); return; }
        List<String> links;
        try {
            links = LinkParser.extract(share.getText().toString());
        } catch (IllegalArgumentException error) {
            status.setText(error.getMessage());
            return;
        }
        qualityMode = quality.getSelectedItemPosition() == 1 ? "current" : "highest";
        DownloadQueue.EnqueueResult result = queue.enqueue(links);
        if (result.added == 0) {
            status.setText("这些链接已经在队列里了。");
            return;
        }
        status.setText("已加入 " + result.added + " 条链接" + (result.duplicates > 0 ? "（跳过重复 " + result.duplicates + " 条）" : "") + "，开始下载。");
        logDiagnostic("batch", "added=" + result.added + " duplicates=" + result.duplicates + " mode=" + qualityMode);
        progress.setProgress(0);
        qualityStatus.setText("");
        renderQueue();
        runNext();
    }

    private void cancelAll() {
        queue.cancelAll();
        collector.cancel();
        DownloadService.cancel(this);
        current = null;
        setBusy(false);
        status.setText("已取消。");
        renderQueue();
    }

    private void runNext() {
        if (current != null || queue.busy()) return;
        DownloadQueue.Item item = queue.nextPending();
        if (item == null) {
            setBusy(false);
            renderQueue();
            return;
        }
        current = item;
        queue.markRunning(item);
        renderQueue();
        setBusy(true);
        status.setText("正在解析链接…（第 " + position(item) + " / " + queue.items().size() + " 条）");
        logDiagnostic("resolve-start", item.url);
        worker.execute(() -> {
            try {
                String resolved = LinkParser.videoIdOf(item.url) != null
                        ? LinkParser.canonical(LinkParser.videoIdOf(item.url))
                        : HttpResolver.resolve(item.url);
                String videoId = LinkParser.videoIdOf(resolved);
                main.post(() -> {
                    if (current != item) return;
                    acquire(item, resolved, videoId);
                });
            } catch (Exception error) {
                main.post(() -> failCurrent(error.getMessage() == null ? "链接解析失败。" : "链接解析失败：" + error.getMessage()));
            }
        });
    }

    private void acquire(DownloadQueue.Item item, String pageUrl, String videoId) {
        if (current != item) return;
        status.setText("链接已解析，正在后台读取画质…");
        logDiagnostic("acquire", pageUrl + " mode=" + qualityMode);
        collector.start(pageUrl, videoId, qualityMode, new MetadataCollector.Callback() {
            @Override public void onReady(String url, int width, int height, String description, String title) {
                if (current != item) return;
                currentQualityText = description;
                qualityStatus.setText(description);
                status.setText("正在下载…");
                DownloadService.start(MainActivity.this, url, title, description, videoId);
            }

            @Override public void onFailed(String message) {
                if (current != item) return;
                status.setText(message);
                failCurrent(message);
            }
        }, this::logDiagnostic);
    }

    private void failCurrent(String message) {
        DownloadQueue.Item item = current;
        current = null;
        logDiagnostic("item-failed", message);
        if (item != null) queue.markFailed(item, message);
        setBusy(false);
        renderQueue();
        runNext();
    }

    @Override
    public void onProgress(long received, long total) {
        main.post(() -> {
            int percent = total > 0 ? (int) (received * 100 / total) : 0;
            progress.setProgress(percent);
            status.setText(total > 0
                    ? String.format(Locale.US, "正在下载 %.1f / %.1f MB", received / 1048576.0, total / 1048576.0)
                    : String.format(Locale.US, "正在下载 %.1f MB", received / 1048576.0));
        });
    }

    @Override
    public void onFinished(boolean success, String message, String fileUri) {
        main.post(() -> {
            DownloadQueue.Item item = current;
            current = null;
            logDiagnostic("download-finished", success + " " + message);
            if (item != null) {
                if (success) queue.markDone(item, fileUri, 0, currentQualityText);
                else queue.markFailed(item, message);
            }
            setBusy(false);
            status.setText(message);
            progress.setProgress(success ? 100 : 0);
            renderQueue();
            renderHistory();
            runNext();
        });
    }

    private void setBusy(boolean busy) {
        start.setEnabled(!busy);
        cancel.setEnabled(busy);
        share.setEnabled(!busy);
        quality.setEnabled(!busy);
        paste.setEnabled(!busy);
    }

    private int position(DownloadQueue.Item item) {
        List<DownloadQueue.Item> items = queue.items();
        for (int index = 0; index < items.size(); index++) if (items.get(index).id.equals(item.id)) return index + 1;
        return 1;
    }

    private void renderQueue() {
        queueList.removeAllViews();
        for (DownloadQueue.Item item : queue.items()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dip(4), 0, dip(4));
            TextView label = new TextView(this);
            StringBuilder text = new StringBuilder(stateText(item.state)).append(" · ").append(labelOf(item));
            if (item.error != null && item.state == DownloadQueue.State.FAILED) text.append(" · ").append(item.error);
            label.setText(text);
            label.setTextColor(getColor(item.state == DownloadQueue.State.FAILED ? R.color.error : R.color.text_primary));
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (item.state == DownloadQueue.State.FAILED || item.state == DownloadQueue.State.CANCELED) {
                row.addView(smallButton(getString(R.string.retry), view -> retry(item)));
            } else if (item.state == DownloadQueue.State.PENDING) {
                row.addView(smallButton(getString(R.string.remove), view -> remove(item)));
            } else if (item.state == DownloadQueue.State.DONE && item.resultFile != null) {
                row.addView(smallButton(getString(R.string.open), view -> openFile(item.resultFile)));
            }
            queueList.addView(row);
        }
    }

    private void retry(DownloadQueue.Item item) {
        if (queue.retry(item.id)) {
            status.setText("已重新加入队列。");
            renderQueue();
            runNext();
        }
    }

    private void remove(DownloadQueue.Item item) {
        if (queue.remove(item.id)) renderQueue();
    }

    private void renderHistory() {
        List<HistoryStore.Entry> entries = history.load();
        historyList.removeAllViews();
        historyEmpty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        for (HistoryStore.Entry entry : entries.subList(0, Math.min(entries.size(), 8))) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dip(4), 0, dip(4));
            TextView label = new TextView(this);
            label.setText(entry.name + (entry.quality == null ? "" : " · " + entry.quality));
            label.setTextColor(getColor(R.color.text_muted));
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(smallButton(getString(R.string.open), view -> openFile(entry.file)));
            historyList.addView(row);
        }
    }

    private Button smallButton(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dip(10), dip(2), dip(10), dip(2));
        button.setOnClickListener(listener);
        return button;
    }

    private void openFile(String uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(uri), "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception error) {
            status.setText("无法打开该文件：" + error.getMessage());
        }
    }

    private static String stateText(DownloadQueue.State state) {
        switch (state) {
            case PENDING: return "等待中";
            case RUNNING: return "进行中";
            case DONE: return "已完成";
            case FAILED: return "失败";
            case CANCELED: return "已取消";
            default: return "";
        }
    }

    private static String labelOf(DownloadQueue.Item item) {
        if (item.key != null && item.key.matches("\\d{10,30}")) return "视频 " + item.key;
        return item.url;
    }

    private int dip(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
