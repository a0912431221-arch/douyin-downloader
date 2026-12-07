package local.douyindl;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure parsing of Douyin share text: which links exist and which video each one targets. */
public final class LinkParser {
    public static final int MAX_BATCH = 20;
    private static final String[] HOSTS = {"v.douyin.com", "www.douyin.com", "douyin.com", "www.iesdouyin.com", "iesdouyin.com"};
    private static final Pattern LINK_PATTERN = Pattern.compile("https?://[^\\s<>\"“”]+");
    private static final Pattern TRAILING = Pattern.compile("[，。；！）)]+$");
    private static final Pattern VIDEO_PATH = Pattern.compile("^/(?:share/)?video/(\\d{10,30})(?:/|$)");
    private static final Pattern VIDEO_ID = Pattern.compile("^\\d{10,30}$");

    private LinkParser() {}

    /** Every distinct Douyin link in paste order, capped at {@link #MAX_BATCH}. */
    public static List<String> extract(String text) {
        if (text == null || text.length() > 20000) throw new IllegalArgumentException("请粘贴抖音分享内容。");
        List<String> urls = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = LINK_PATTERN.matcher(text);
        while (matcher.find() && urls.size() < MAX_BATCH) {
            String href = normalize(matcher.group());
            if (href == null) continue;
            String videoId = videoIdOf(href);
            if (!keys.add(videoId == null ? href : videoId)) continue;
            urls.add(href);
        }
        if (urls.isEmpty()) throw new IllegalArgumentException("没有找到抖音链接，请复制抖音里的“分享 → 复制链接”。");
        return urls;
    }

    public static String videoIdOf(String url) {
        if (url == null) return null;
        try {
            URI uri = new URI(url.trim());
            String modal = queryValue(uri.getRawQuery(), "modal_id");
            if (modal != null && VIDEO_ID.matcher(modal).matches()) return modal;
            String path = uri.getRawPath();
            if (path == null) return null;
            Matcher matcher = VIDEO_PATH.matcher(path);
            return matcher.find() ? matcher.group(1) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static String canonical(String videoId) {
        if (videoId == null || !VIDEO_ID.matcher(videoId).matches()) throw new IllegalArgumentException("视频编号不合法。");
        return "https://www.douyin.com/video/" + videoId;
    }

    static String normalize(String raw) {
        String link = TRAILING.matcher(raw).replaceAll("");
        try {
            URI uri = new URI(link);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) return null;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (!isDouyinHost(host) || uri.getUserInfo() != null) return null;
            int port = uri.getPort();
            if (port != -1 && port != 443) return null;
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            String query = uri.getRawQuery();
            return "https://" + host + path + (query == null ? "" : "?" + query);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isDouyinHost(String host) {
        for (String allowed : HOSTS) if (allowed.equals(host)) return true;
        return false;
    }

    private static String queryValue(String query, String name) {
        if (query == null) return null;
        for (String part : query.split("&")) {
            int index = part.indexOf('=');
            String key = index < 0 ? part : part.substring(0, index);
            if (!name.equals(key)) continue;
            String value = index < 0 ? "" : part.substring(index + 1);
            try { return java.net.URLDecoder.decode(value, "UTF-8"); } catch (Exception ignored) { return value; }
        }
        return null;
    }
}
