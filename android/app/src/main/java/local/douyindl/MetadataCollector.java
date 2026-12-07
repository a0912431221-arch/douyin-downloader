package local.douyindl;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.webkit.ScriptHandler;
import androidx.webkit.ServiceWorkerClientCompat;
import androidx.webkit.ServiceWorkerControllerCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Loads the target video page off screen and obtains the platform's own quality data.
 *
 * The page is never trusted with app state: quality candidates are matched against the
 * requested video id. Two independent acquisition paths exist so a missed JS hook does
 * not break downloads:
 *   1. the detail API response is intercepted and replayed to Java (works regardless of
 *      when page scripts run);
 *   2. an injected script mirrors fetch/XHR and reports script snapshots.
 * A visible preview mode lets the user clear a verification wall manually.
 */
public final class MetadataCollector {
    public interface Callback {
        void onReady(String url, int width, int height, String description, String title);
        void onFailed(String message);
    }

    public interface Diagnostics { void log(String event, String detail); }

    private static final long DEADLINE_MS = 25000;
    private static final long POLL_MS = 1200;
    private static final long SETTLE_MS = 1500;
    private static final long MIN_SEARCH_MS = 3500;
    private static final int MAX_BODY = 4 * 1024 * 1024;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<String> intercepted = Collections.synchronizedSet(new HashSet<>());
    private WebView webView;
    private ScriptHandler documentStartHandler;
    private Callback callback;
    private Diagnostics diagnostics = (event, detail) -> {};
    private String targetId;
    private String mode;
    private long startedAt;
    private long bestAt;
    private QualityPicker.Candidate best;
    private boolean settled;
    private boolean polling;
    private boolean previewVisible;
    private boolean extended;
    private String pageTitle = "";
    private String videoSource = "";
    private String bodyHint = "";
    private int videoWidth;
    private int videoHeight;
    private int detailCount;
    private int lastResourceCount;
    private String lastSummary = "";

    public MetadataCollector(Activity activity) { this.activity = activity; }

    public void start(String videoUrl, String targetId, String mode, Callback ready, Diagnostics logs) {
        cancel();
        this.callback = ready;
        this.diagnostics = logs == null ? (event, detail) -> {} : logs;
        this.targetId = targetId;
        this.mode = mode;
        this.startedAt = System.currentTimeMillis();
        this.settled = false;
        this.polling = false;
        this.previewVisible = false;
        this.extended = false;
        this.best = null;
        this.bestAt = 0;
        this.pageTitle = "";
        this.videoSource = "";
        this.bodyHint = "";
        this.videoWidth = 0;
        this.videoHeight = 0;
        this.detailCount = 0;
        this.lastSummary = "";
        intercepted.clear();
        log("start", "mode=" + mode + " id=" + targetId);

        WebView view = new WebView(activity);
        webView = view;
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUserAgentString(USER_AGENT);
        settings.setSupportMultipleWindows(false);
        view.addJavascriptInterface(new Bridge(), "dlBridge");
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(view, true);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                documentStartHandler = WebViewCompat.addDocumentStartJavaScript(view, INJECT_JS, Collections.singleton("*"));
                log("inject-document-start", "supported");
            } catch (Exception error) {
                log("inject-document-start-failed", String.valueOf(error.getMessage()));
            }
        } else {
            log("inject-document-start", "unsupported");
        }
        installServiceWorkerInterceptor();
        view.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView web, String url, android.graphics.Bitmap favicon) {
                log("page-started", shorten(url));
                web.evaluateJavascript(INJECT_JS, value -> log("inject-started", String.valueOf(value)));
            }
            @Override public void onPageFinished(WebView web, String url) {
                log("page-finished", shorten(url) + " · " + web.getTitle());
                web.evaluateJavascript(INJECT_JS, value -> log("inject-finished", String.valueOf(value)));
                poll();
            }
            @Override public boolean shouldOverrideUrlLoading(WebView web, WebResourceRequest request) {
                String url = request.getUrl() == null ? null : request.getUrl().toString();
                boolean allow = isDouyinPage(url);
                if (!allow) log("navigation-blocked", shorten(url));
                return !allow;
            }
            @Override public void onReceivedError(WebView web, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) log("page-error", error.getErrorCode() + " " + error.getDescription() + " " + shorten(String.valueOf(request.getUrl())));
            }
            @Override public void onReceivedHttpError(WebView web, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame()) log("page-http-error", response.getStatusCode() + " " + shorten(String.valueOf(request.getUrl())));
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView web, WebResourceRequest request) {
                String url = request.getUrl() == null ? null : request.getUrl().toString();
                if (!PageSignals.isDetailApi(url) || !intercepted.add(url)) return null;
                return interceptDetail(request, url);
            }
        });
        try {
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content != null) content.addView(view, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            else activity.addContentView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            // Behind the opaque app content: laid out and "visible" to the page, but
            // never drawn over the UI and never the first touch target.
            view.setAlpha(0.01f);
            view.setClickable(false);
            view.setFocusable(false);
        } catch (Exception error) {
            log("attach-failed", String.valueOf(error.getMessage()));
        }
        view.loadUrl(videoUrl);
        handler.postDelayed(() -> nudge(1), 2500);
        handler.postDelayed(() -> nudge(2), 6000);
        handler.postDelayed(this::deadline, DEADLINE_MS);
    }

    private void nudge(int round) {
        WebView view = webView;
        if (settled || view == null) return;
        view.evaluateJavascript(NUDGE_JS, null);
        log("nudge", String.valueOf(round));
    }

    private void installServiceWorkerInterceptor() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) {
            log("sw-interceptor", "unsupported");
            return;
        }
        try {
            ServiceWorkerControllerCompat controller = ServiceWorkerControllerCompat.getInstance();
            controller.setServiceWorkerClient(new ServiceWorkerClientCompat() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                    String url = request.getUrl() == null ? null : request.getUrl().toString();
                    if (!PageSignals.isDetailApi(url) || !intercepted.add("sw:" + url)) return null;
                    log("sw-detail", clip(url, 300));
                    return interceptDetail(request, url);
                }
            });
            log("sw-interceptor", "installed");
        } catch (Throwable error) {
            log("sw-interceptor-failed", String.valueOf(error.getMessage()));
        }
    }

    private void refetchKnownDetailUrls() {
        WebView view = webView;
        if (settled || view == null) return;
        view.evaluateJavascript(DETAIL_REFETCH_JS, value -> {
            if (value != null && !"null".equals(value) && !"0".equals(value) && !"-1".equals(value)) log("refetch", String.valueOf(value));
        });
    }

    public void showPreview() {
        WebView view = webView;
        if (view == null || settled) return;
        previewVisible = true;
        view.setAlpha(1f);
        view.setClickable(true);
        view.setFocusable(true);
        view.bringToFront();
        view.requestFocus();
        log("preview-shown", shorten(view.getUrl()));
    }

    public void hidePreview() {
        WebView view = webView;
        previewVisible = false;
        if (view == null) return;
        view.setAlpha(0.01f);
        view.setClickable(false);
        view.setFocusable(false);
        ViewParent parent = view.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(view);
            ((ViewGroup) parent).addView(view, 0);
        }
        log("preview-hidden", "");
    }

    public boolean isPreviewVisible() { return previewVisible; }

    public boolean hasPage() { return webView != null && !settled; }

    public void cancel() {
        settled = true;
        polling = false;
        previewVisible = false;
        handler.removeCallbacksAndMessages(null);
        destroyWebView();
        callback = null;
    }

    private WebResourceResponse interceptDetail(WebResourceRequest request, String url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            for (Map.Entry<String, String> header : request.getRequestHeaders().entrySet()) {
                String name = header.getKey();
                if (name == null) continue;
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.equals("host") || lower.equals("connection") || lower.equals("accept-encoding") || lower.equals("content-length")) continue;
                connection.setRequestProperty(name, header.getValue());
            }
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) connection.setRequestProperty("Cookie", cookie);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(12000);
            connection.setRequestMethod("GET");
            int status = connection.getResponseCode();
            if (status != 200) {
                log("detail-api-status", status + " " + shorten(url));
                return null;
            }
            InputStream input = connection.getInputStream();
            byte[] body;
            try { body = readBounded(input); } finally { input.close(); }
            if (body.length == 0) return null;
            final String text = new String(body, StandardCharsets.UTF_8);
            handler.post(() -> {
                detailCount++;
                log("detail-api", body.length + " chars");
                considerPayload(text);
            });
            return new WebResourceResponse("application/json", "UTF-8", new ByteArrayInputStream(body));
        } catch (Exception error) {
            log("detail-api-error", String.valueOf(error.getMessage()));
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private byte[] readBounded(InputStream input) throws java.io.IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[32 * 1024];
        int total = 0, read;
        while ((read = input.read(buffer)) >= 0) {
            output.write(buffer, 0, read);
            total += read;
            if (total >= MAX_BODY) break;
        }
        return output.toByteArray();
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
            } else if (mode != null && !mode.equals("highest") && videoSource.startsWith("https://")) {
                ready(videoSource, 0, 0, "当前播放画质（分辨率未知）");
            }
        });
        refetchKnownDetailUrls();
        if (best != null && System.currentTimeMillis() - bestAt >= SETTLE_MS && System.currentTimeMillis() - startedAt >= MIN_SEARCH_MS) {
            ready(best.url, best.width, best.height, "已识别尺寸档位中最高：" + best.describe());
        }
    }

    private void applySnapshot(String value) {
        if (value == null || value.isEmpty() || "null".equals(value)) {
            log("snapshot-empty", "");
            return;
        }
        try {
            Object outer = Json.parse(value);
            if (!(outer instanceof String)) { log("snapshot-unexpected", String.valueOf(outer)); return; }
            Object parsed = Json.parse((String) outer);
            if (!(parsed instanceof Map)) return;
            Map<?, ?> snapshot = (Map<?, ?>) parsed;
            Object title = snapshot.get("title");
            if (title instanceof String && !((String) title).isEmpty()) pageTitle = ((String) title).replaceAll("[-_ ]*抖音.*$", "");
            Object hint = snapshot.get("bodyHint");
            if (hint instanceof String) bodyHint = (String) hint;
            Object scripts = snapshot.get("scripts");
            if (scripts instanceof List) for (Object script : (List<?>) scripts) if (script instanceof String) considerPayload((String) script);
            Object source = snapshot.get("src");
            if (source instanceof String) videoSource = (String) source;
            videoWidth = number(snapshot.get("width"));
            videoHeight = number(snapshot.get("height"));
            int videos = number(snapshot.get("videos"));
            Object resources = snapshot.get("res");
            int resourceCount = resources instanceof List ? ((List<?>) resources).size() : 0;
            if (resourceCount > 0 && resourceCount != lastResourceCount) {
                lastResourceCount = resourceCount;
                log("resources", resourceCount + " " + clip(String.valueOf(((List<?>) resources).get(0)), 400));
            }
            Object visibility = snapshot.get("visibility");
            String summary = "videos=" + videos + " src=" + (videoSource.isEmpty() ? "-" : "yes") + " w=" + videoWidth + " h=" + videoHeight
                    + " scripts=" + (scripts instanceof List ? ((List<?>) scripts).size() : 0)
                    + " res=" + resourceCount
                    + " vis=" + (visibility == null ? "?" : visibility)
                    + " signal=" + PageSignals.classify(bodyHint);
            if (!summary.equals(lastSummary)) {
                lastSummary = summary;
                log("snapshot", summary);
            }
        } catch (Exception error) {
            log("snapshot-invalid", String.valueOf(error.getMessage()));
        }
    }

    private void considerPayload(String payload) {
        if (settled || mode == null || !mode.equals("highest")) return;
        QualityPicker.Candidate candidate = QualityPicker.pick(Collections.singletonList(payload), targetId);
        if (candidate == null || candidate.width <= 0 || candidate.height <= 0) return;
        log("candidate", candidate.describe());
        if (best == null || candidate.width * candidate.height > best.width * best.height
                || (candidate.width * candidate.height == best.width * best.height && candidate.bitrate > best.bitrate)) {
            best = candidate;
            bestAt = System.currentTimeMillis();
        }
    }

    private void deadline() {
        if (settled) return;
        if (previewVisible && !extended) {
            // Give the user time to clear a verification wall in the visible preview.
            extended = true;
            log("deadline-extended", "preview visible");
            handler.postDelayed(this::deadline, 60000);
            return;
        }
        boolean verification = "verification".equals(PageSignals.classify(bodyHint));
        log("deadline", "details=" + detailCount + " signal=" + PageSignals.classify(bodyHint) + " preview=" + previewVisible);
        String message;
        if (verification) {
            message = "页面要求安全验证。请点『预览页面』完成验证后重试。";
        } else if (mode != null && mode.equals("highest")) {
            message = "未获取到带分辨率的画质档位。可点『预览页面』确认页面能正常播放后重试，或改用“当前播放画质”兼容模式。";
        } else {
            message = "未识别到可下载视频。可点『预览页面』确认页面能播放后重试。";
        }
        fail(message);
    }

    private void ready(String url, int width, int height, String description) {
        if (settled) return;
        settled = true;
        log("ready", description);
        handler.removeCallbacksAndMessages(null);
        destroyWebView();
        Callback target = callback;
        callback = null;
        if (target != null) target.onReady(url, width, height, description, pageTitle);
    }

    private void fail(String message) {
        if (settled) return;
        settled = true;
        log("failed", message);
        handler.removeCallbacksAndMessages(null);
        destroyWebView();
        Callback target = callback;
        callback = null;
        if (target != null) target.onFailed(message);
    }

    private void destroyWebView() {
        WebView view = webView;
        webView = null;
        try { if (documentStartHandler != null) documentStartHandler.remove(); } catch (Exception ignored) {}
        documentStartHandler = null;
        if (view == null) return;
        try { view.stopLoading(); view.loadUrl("about:blank"); } catch (Exception ignored) {}
        try {
            ViewParent parent = view.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(view);
        } catch (Exception ignored) {}
        try { view.destroy(); } catch (Exception ignored) {}
    }

    private void log(String event, String detail) {
        try { diagnostics.log(event, detail == null ? "" : detail); } catch (Exception ignored) {}
    }

    private static String shorten(String value) {
        if (value == null) return "";
        return value.length() > 120 ? value.substring(0, 120) + "…" : value;
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() > max ? value.substring(0, max) + "…" : value;
    }

    private final class Bridge {
        @JavascriptInterface
        public void receive(String json) {
            if (json == null || json.length() > MAX_BODY) return;
            handler.post(() -> {
                detailCount++;
                log("bridge-payload", json.length() + " chars");
                considerPayload(json);
            });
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
        } catch (Exception ignored) {
            return false;
        }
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

    private static final String DETAIL_REFETCH_JS = "(function(){try{"
            + "if(!window.__dlRefetched)window.__dlRefetched={};"
            + "function send(t){try{if(t&&t.length<4000000)window.dlBridge.receive(t);}catch(e){}}"
            + "function fromCache(u){try{if(!window.caches)return;caches.match(u).then(function(r){return r?r.text():'';})"
            + ".then(function(t){if(t)send(t);}).catch(function(){});}catch(e){}}"
            + "var urls=performance.getEntriesByType('resource').map(function(e){return e.name||'';})"
            + ".filter(function(n){return /aweme\\/detail/.test(n);});"
            + "var fresh=urls.filter(function(u){return !window.__dlRefetched[u];}).slice(-3);"
            + "fresh.forEach(function(u){window.__dlRefetched[u]=1;"
            + "fromCache(u);"
            + "fetch(u,{credentials:'include'}).then(function(r){return r.text();})"
            + ".then(send).catch(function(){fromCache(u);});});"
            + "return fresh.length;}catch(e){return -1;}})()";

    private static final String NUDGE_JS = "(function(){try{"
            + "var v=document.querySelector('video');"
            + "if(v){v.muted=true;v.preload='auto';var p=v.play();if(p&&p.catch)p.catch(function(){});}"
            + "try{document.dispatchEvent(new Event('visibilitychange'));window.dispatchEvent(new Event('resize'));}catch(e){}"
            + "return v?'video':'none';}catch(e){return 'err';}})()";

    private static final String SNAPSHOT_JS = "(function(){"
            + "var all=[].slice.call(document.querySelectorAll('video'));"
            + "var vids=all.filter(function(v){var r=v.getBoundingClientRect();return r.width>80&&r.height>80;})"
            + ".sort(function(a,b){return b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight;});"
            + "var v=vids[0]||all[0]||null;"
            + "if(v){v.muted=true;try{v.play();}catch(e){}}"
            + "var scripts=[],bytes=0,nodes=document.querySelectorAll('script');"
            + "for(var i=0;i<nodes.length&&scripts.length<16;i++){var t=nodes[i].textContent||'';"
            + "if(t.length>4000000||bytes+t.length>4000000)continue;"
            + "if(nodes[i].id==='RENDER_DATA'||nodes[i].id==='_ROUTER_DATA'||t.indexOf('__pace_f.push')>=0||t.indexOf('_ROUTER_DATA =')>=0){scripts.push(t);bytes+=t.length;}}"
            + "var res=[];try{res=performance.getEntriesByType('resource').map(function(e){return e.name||'';})"
            + ".filter(function(n){return /aweme\\/detail|\\.mp4|m3u8|\\.mpd/.test(n);}).slice(0,12);}catch(e){}"
            + "var body=document.body?document.body.innerText||'':'';"
            + "return JSON.stringify({scripts:scripts,src:v?(v.currentSrc||v.src||''):'',width:v?v.videoWidth:0,height:v?v.videoHeight:0,title:document.title||'',bodyHint:body.slice(0,300),videos:all.length,res:res,visibility:document.visibilityState||''});})()";
}
