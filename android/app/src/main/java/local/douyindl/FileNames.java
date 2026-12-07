package local.douyindl;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Pure file naming and MP4 header checks, kept separate so they are unit testable. */
public final class FileNames {
    private FileNames() {}

    public static String fileName(String title) {
        String base = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").replaceAll("[. ]+$", "").trim();
        if (base.isEmpty()) base = "抖音视频";
        if (base.length() > 60) base = base.substring(0, 60);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return base + "-" + stamp + ".mp4";
    }

    public static boolean looksLikeMp4(byte[] header, int length) {
        if (header == null || length < 8 || header.length < 8) return false;
        return header[4] == 'f' && header[5] == 't' && header[6] == 'y' && header[7] == 'p';
    }
}
