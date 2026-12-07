package local.douyindl;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loads the target video page off screen and reads the platform's own quality
 * metadata. The page is never trusted with app state: only bounded JSON strings
 * cross the bridge, and every candidate is matched against the requested video id.
 */
public final class MetadataCollector {
    public interface Callback {
        void onReady(String url, int width, int height, String description, String title);
        void onFailed(String message);
    }

    private static final long DEADLINE_MS = 20000;
    private static final long POLL_MS = 1200;
    private static final long SETTLE_MS = 1500;
    private static final long MIN_SEARCH_MS = 3500;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView webView;
    private Callback callback;
    private String targetId;
    private String mode;
    private long startedAt;
    private long bestAt;
    private QualityPicker.Candidate best;
    private boolean settled;
    private boolean polling;
    private String pageTitle = "";
    private int videoWidth;
    private int videoHeight;
    private String videoSource = "";

    public MetadataCollector(Activity activity) { this.activity = activity; }

    public void start(String videoUrl, String targetId, String mode, Callback ready) {
        cancel();
        this.callback = ready;
        this.targetId = targetId;
        this.mode = mode;
        this.startedAt = System.currentTimeMillis();
        this.settled = false;
        this.best = null;
        this.bestAt = 0;
        this.polling = false;
        this.pageTitle = "";
        this.videoSource = "";
        this.videoWidth = 0;
        this.videoHeight = 0;

        WebView view = new WebView(activity);
        webView = view;
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUserAgentString(USER_AGENT);
        settings.setSupportMultipleWindows(false);
        // A real viewport keeps the player's own requests flowing. It is inserted
        // behind the opaque app content so it never receives touches or shows through.
        view.setClickable(false);
        view.setFocusable(false);
        view.addJavascriptInterface(new Bridge(), "dlBridge");
        view.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView web, String url, android.graphics.Bitmap favicon) {
                web.evaluateJavascript(INJECT_JS, null);
            }
            @Override public void onPageFinished(WebView web, String url) {
                web.evaluateJavascript(INJECT_JS, null);
                poll();
            }
            @Override public boolean shouldOverrideUrlLoading(WebView web, android.webkit.WebResourceRequest request) {
                return !isDouyinPage(request.getUrl() == null ? null : request.getUrl().toString());
            }
        });
        try {
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content != null) content.addView(view, 0, new FrameLayout.LayoutParams(1080, 1920));
        } catch (Exception ignored) {
            // An unattached WebView still executes pages; attach is only a compatibility aid.
        }
        view.loadUrl(videoUrl);
        handler.postDelayed(this::deadline, DEADLINE_MS);
    }

    public void cancel() {
        settled = true;
        polling = false;
        handler.removeCallbacksAndMessages(null);
        destroyWebView();
        callback = null;
    }

    private void poll() {
        if (settled || webView == null) return;
        if (!polling) {
            polling = true;
            handler.postDelayed(this::poll, POLL_MS);
        }
        webView.evaluateJavascript(SNAPSHOT_JS, value -> {
            if (settled) return;
            applySnapshot(value);
            if (mode != null && !mode.equals("highest") && videoWidth > 0 && videoSource.startsWith("https://")) {
                ready(videoSource, videoWidth, videoHeight, "当前播放画质：" + videoWidth + " × " + videoHeight);
            }
        });
        if (best != null && System.currentTimeMillis() - bestAt >= SETTLE_MS && System.currentTimeMillis() - startedAt >= MIN_SEARCH_MS) {
            ready(best.url, best.width, best.height, "已识别尺寸档位中最高：" + best.describe());
        }
    }

    private void applySnapshot(String value) {
        if (value == null || value.isEmpty() || "null".equals(value)) return;
        try {
            Object outer = Json.parse(value);
            if (!(outer instanceof String)) return;
            Object parsed = Json.parse((String) outer);
            if (!(parsed instanceof Map)) return;
            Map<?, ?> snapshot = (Map<?, ?>) parsed;
            Object title = snapshot.get("title");
            if (title instanceof String && !((String) title).isEmpty()) pageTitle = ((String) title).replaceAll("[-_ ]*抖音.*$", "");
            Object scripts = snapshot.get("scripts");
            if (scripts instanceof List) for (Object script : (List<?>) scripts) if (script instanceof String) considerPayload((String) script);
            Object source = snapshot.get("src");
            if (source instanceof String) videoSource = (String) source;
            videoWidth = number(snapshot.get("width"));
            videoHeight = number(snapshot.get("height"));
        } catch (Exception ignored) {
            // Partial or oversized page data is simply retried on the next poll.
        }
    }

    private void considerPayload(String payload) {
        if (settled || mode == null || !mode.equals("highest")) return;
        QualityPicker.Candidate candidate = QualityPicker.pick(Collections.singletonList(payload), targetId);
        if (candidate == null || candidate.width <= 0 || candidate.height <= 0) return;
        if (best == null || candidate.width * candidate.height > best.width * best.height
                || (candidate.width * candidate.height == best.width * best.height && candidate.bitrate > best.bitrate)) {
            best = candidate;
            bestAt = System.currentTimeMillis();
        }
    }

    private void deadline() {
        if (settled) return;
        String message = mode != null && mode.equals("highest")
                ? "20 秒内未获取到带分辨率的画质档位。请重试，或改用“当前播放画质”兼容模式。"
                : "20 秒内未识别到可下载视频。请确认链接是公开视频后重试。";
        fail(message);
    }

    private void ready(String url, int width, int height, String description) {
        if (settled) return;
        settled = true;
        handler.removeCallbacksAndMessages(null);
        destroyWebView();
        Callback target = callback;
        callback = null;
        if (target != null) target.onReady(url, width, height, description, pageTitle);
    }

    private void fail(String message) {
        if (settled) return;
        settled = true;
        handler.removeCallbacksAndMessages(null);
        destroyWebView();
        Callback target = callback;
        callback = null;
        if (target != null) target.onFailed(message);
    }

    private void destroyWebView() {
        WebView view = webView;
        webView = null;
        if (view == null) return;
        try { view.stopLoading(); view.loadUrl("about:blank"); } catch (Exception ignored) {}
        try {
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent != null) parent.removeView(view);
        } catch (Exception ignored) {}
        try { view.destroy(); } catch (Exception ignored) {}
    }

    private final class Bridge {
        @JavascriptInterface
        public void receive(String json) {
            if (json == null || json.length() > 4 * 1024 * 1024) return;
            handler.post(() -> considerPayload(json));
        }
    }

    private static boolean isDouyinPage(String url) {
        if (url == null) return false;
        try {
            URI uri = new URI(url);
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            return host.equals("douyin.com") || host.endsWith(".douyin.com") || host.equals("iesdouyin.com") || host.endsWith(".iesdouyin.com") || host.endsWith(".bytedance.com");
        } catch (Exception ignored) { return false; }
    }

    private static int number(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        return 0;
    }

    private static final String INJECT_JS = "(function(){"
            + "if(window.__dlHook)return 'already';window.__dlHook=true;"
            + "var B=window.dlBridge;if(!B)return 'no-bridge';"
            + "function send(t){try{if(t&&t.length<4000000)B.receive(t);}catch(e){}}"
            + "function wanted(u){u=String(u||'');return u.indexOf('/aweme/detail')>=0||u.indexOf('/aweme/v1/web/aweme/detail')>=0;}"
            + "var f=window.fetch;if(f){window.fetch=function(input,init){var p=f.apply(this,arguments);"
            + "try{var u=(input&&input.url)||input;if(wanted(u)){p.then(function(r){try{r.clone().text().then(send).catch(function(){});}catch(e){}}).catch(function(){});}}catch(e){}"
            + "return p;};}"
            + "var open=XMLHttpRequest.prototype.open,sendX=XMLHttpRequest.prototype.send;"
            + "XMLHttpRequest.prototype.open=function(m,u){this.__dl=u;return open.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.send=function(){var x=this;try{if(wanted(this.__dl))x.addEventListener('load',function(){try{send(x.responseText);}catch(e){}});}catch(e){}return sendX.apply(this,arguments);};"
            + "return 'hooked';})()";

    private static final String SNAPSHOT_JS = "(function(){"
            + "var all=[].slice.call(document.querySelectorAll('video'));"
            + "var vids=all.filter(function(v){var r=v.getBoundingClientRect();return r.width>80&&r.height>80;})"
            + ".sort(function(a,b){return b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight;});"
            + "var v=vids[0];if(v){v.muted=true;try{v.play();}catch(e){}}"
            + "var scripts=[],bytes=0,nodes=document.querySelectorAll('script');"
            + "for(var i=0;i<nodes.length&&scripts.length<16;i++){var t=nodes[i].textContent||'';"
            + "if(t.length>4000000||bytes+t.length>4000000)continue;"
            + "if(nodes[i].id==='RENDER_DATA'||nodes[i].id==='_ROUTER_DATA'||t.indexOf('__pace_f.push')>=0||t.indexOf('_ROUTER_DATA =')>=0){scripts.push(t);bytes+=t.length;}}"
            + "return JSON.stringify({scripts:scripts,src:v?(v.currentSrc||v.src||''):'',width:v?v.videoWidth:0,height:v?v.videoHeight:0,title:document.title||''});})()";
}
