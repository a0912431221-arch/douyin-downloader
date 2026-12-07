package local.douyindl;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Downloads one progressive MP4 into the public Downloads/抖音下载 folder through
 * MediaStore, so no storage permission is needed and incomplete files are never visible.
 */
public final class MediaStoreSaver {
    public interface Progress { void onProgress(long received, long total); }

    public static final class Saved {
        public final String uri;
        public final long bytes;
        public final String name;
        Saved(String uri, long bytes, String name) { this.uri = uri; this.bytes = bytes; this.name = name; }
    }

    private static final int CHUNK = 64 * 1024;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private MediaStoreSaver() {}

    public static Saved save(Context context, String url, String title, AtomicBoolean canceled, Progress progress) throws Exception {
        HttpURLConnection connection = null;
        Uri pending = null;
        ContentResolver resolver = context.getContentResolver();
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setRequestProperty("Referer", "https://www.douyin.com/");
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("视频服务器未返回完整文件（HTTP " + status + "）。");
            String type = connection.getContentType();
            if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("video/")) throw new IOException("服务器返回的不是视频文件。");
            long total = connection.getContentLengthLong();
            byte[] header = new byte[32];
            int headerBytes = 0;
            InputStream input = connection.getInputStream();
            try {
                while (headerBytes < header.length) {
                    int read = input.read(header, headerBytes, header.length - headerBytes);
                    if (read < 0) break;
                    headerBytes += read;
                }
                if (headerBytes < 12) throw new IOException("视频内容为空。");
                String marker = new String(header, 4, 4, "US-ASCII");
                if (!"ftyp".equals(marker)) throw new IOException("获取的内容不是完整 MP4 视频。");
                String name = fileName(title);
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(MediaStore.Downloads.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/抖音下载/");
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                pending = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (pending == null) throw new IOException("无法在“下载/抖音下载”中创建文件。");
                long received = 0;
                try (OutputStream output = resolver.openOutputStream(pending, "w")) {
                    if (output == null) throw new IOException("无法写入目标文件。");
                    output.write(header, 0, headerBytes);
                    received = headerBytes;
                    byte[] buffer = new byte[CHUNK];
                    int read;
                    while ((read = input.read(buffer)) >= 0) {
                        if (canceled.get()) throw new IOException("已取消。");
                        output.write(buffer, 0, read);
                        received += read;
                        if (progress != null) progress.onProgress(received, total);
                    }
                }
                if (total > 0 && received != total) throw new IOException("视频下载不完整，请重试。");
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                resolver.update(pending, done, null, null);
                if (progress != null) progress.onProgress(received, received);
                return new Saved(pending.toString(), received, name);
            } finally {
                input.close();
            }
        } catch (Exception error) {
            if (pending != null) {
                try { resolver.delete(pending, null, null); } catch (Exception ignored) {}
            }
            throw error;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static String fileName(String title) {
        String base = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").replaceAll("[. ]+$", "").trim();
        if (base.isEmpty()) base = "抖音视频";
        if (base.length() > 60) base = base.substring(0, 60);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return base + "-" + stamp + ".mp4";
    }

    static boolean looksLikeMp4(byte[] header, int length) {
        if (length < 8) return false;
        return header[4] == 'f' && header[5] == 't' && header[6] == 'y' && header[7] == 'p';
    }
}
