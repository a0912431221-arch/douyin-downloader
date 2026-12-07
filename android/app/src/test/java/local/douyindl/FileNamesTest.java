package local.douyindl;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class FileNamesTest {
    @Test
    public void unsafeTitleCharactersAreReplacedAndTheFileAlwaysEndsWithMp4() {
        String name = FileNames.fileName("a/b:c*d?e\"f<g>h|i");
        assertTrue(name.endsWith(".mp4"));
        assertFalse(name.matches(".*[\\\\/:*?\"<>|].*"));
        assertTrue(name.startsWith("a_b_c_d_e_f_g_h_i-"));
    }

    @Test
    public void missingOrVeryLongTitlesStillProduceASafeName() {
        assertTrue(FileNames.fileName(null).startsWith("抖音视频-"));
        assertTrue(FileNames.fileName("   ").startsWith("抖音视频-"));
        StringBuilder longTitle = new StringBuilder();
        for (int index = 0; index < 100; index++) longTitle.append('长');
        String name = FileNames.fileName(longTitle.toString());
        assertTrue(name.length() <= 60 + 1 + 15 + 4);
        assertTrue(name.startsWith("长长"));
    }

    @Test
    public void onlyMp4HeadersCountAsCompleteVideo() {
        byte[] mp4 = new byte[]{0, 0, 0, 32, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        assertTrue(FileNames.looksLikeMp4(mp4, mp4.length));
        byte[] html = "<html><body>x</body></html>".getBytes(StandardCharsets.US_ASCII);
        assertFalse(FileNames.looksLikeMp4(html, html.length));
        assertFalse(FileNames.looksLikeMp4(new byte[]{0, 0, 0, 1}, 4));
        assertFalse(FileNames.looksLikeMp4(null, 0));
    }
}
