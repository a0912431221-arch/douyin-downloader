package local.douyindl;

import java.util.Locale;

/** Pure classification of page/network signals used to explain Android acquisition failures. */
public final class PageSignals {
    private PageSignals() {}

    public static boolean isDetailApi(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("/aweme/detail") || lower.contains("/aweme/v1/web/aweme/detail");
    }

    /** "verification" / "login" / "content" / "unknown" for diagnostics and user hints. */
    public static String classify(String text) {
        if (text == null || text.isEmpty()) return "unknown";
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("安全验证") || lower.contains("完成验证") || lower.contains("验证码")
                || lower.contains("captcha") || lower.contains("verify you") || lower.contains("访问过于频繁")) {
            return "verification";
        }
        if (lower.contains("扫码登录") || lower.contains("登录后查看") || lower.contains("log in to continue")) {
            return "login";
        }
        return "content";
    }
}
