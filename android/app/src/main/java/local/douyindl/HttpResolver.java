package local.douyindl;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/** Expands a Douyin short link into the canonical video URL without loading the page. */
public final class HttpResolver {
    private static final int MAX_HOPS = 6;
    private static final int TIMEOUT_MS = 8000;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private HttpResolver() {}

    public static String resolve(String shareUrl) throws IOException {
        String current = shareUrl;
        for (int hop = 0; hop < MAX_HOPS; hop++) {
            String videoId = LinkParser.videoIdOf(current);
            if (videoId != null) return LinkParser.canonical(videoId);
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(current).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setRequestMethod("HEAD");
                connection.setRequestProperty("User-Agent", USER_AGENT);
                int status = connection.getResponseCode();
                String location = connection.getHeaderField("Location");
                if (status >= 300 && status < 400 && location != null) {
                    String next = LinkParser.normalize(new URL(new URL(current), location).toString());
                    if (next == null) throw new IOException("分享链接跳转到了不支持的地址。");
                    current = next;
                    continue;
                }
                throw new IOException("未找到单条视频。请复制公开视频的分享链接，暂不支持图集、直播或主页。");
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        throw new IOException("分享链接跳转次数过多，请重新复制链接。");
    }
}
