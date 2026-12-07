package local.douyindl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import java.util.List;

import org.junit.Test;

public class LinkParserTest {
    @Test
    public void collectsEveryDistinctLinkInOrderAndCapsTheBatch() {
        String text = "第一条 https://v.douyin.com/AAA/ 复制打开\n第二条 https://www.douyin.com/video/7708004713992434027\n重复 https://v.douyin.com/AAA/";
        List<String> links = LinkParser.extract(text);
        assertEquals(2, links.size());
        assertEquals("https://v.douyin.com/AAA/", links.get(0));
        assertEquals("https://www.douyin.com/video/7708004713992434027", links.get(1));

        StringBuilder many = new StringBuilder();
        for (int index = 0; index < 25; index++) many.append("https://v.douyin.com/L").append(index).append("/\n");
        assertEquals(20, LinkParser.extract(many.toString()).size());
    }

    @Test
    public void rejectsLookalikesAndMissingLinks() {
        assertThrows(IllegalArgumentException.class, () -> LinkParser.extract("https://v.douyin.com.evil.test/a"));
        assertThrows(IllegalArgumentException.class, () -> LinkParser.extract("https://name:secret@v.douyin.com/a"));
        assertThrows(IllegalArgumentException.class, () -> LinkParser.extract("http://v.douyin.com/a"));
        assertThrows(IllegalArgumentException.class, () -> LinkParser.extract("看看这个视频"));
    }

    @Test
    public void theOpenVideoModalWinsOverThePathAndCanonicalUrlIsStable() {
        assertEquals("7708565670058129913", LinkParser.videoIdOf("https://www.douyin.com/video/7708004713992434027?modal_id=7708565670058129913"));
        assertNull(LinkParser.videoIdOf("https://v.douyin.com/MTDzuLeelE0/"));
        assertEquals("7708004713992434027", LinkParser.videoIdOf("https://www.douyin.com/video/7708004713992434027"));
        assertEquals("https://www.douyin.com/video/7708004713992434027", LinkParser.canonical("7708004713992434027"));
        assertThrows(IllegalArgumentException.class, () -> LinkParser.canonical("not-a-number"));
        assertNull(LinkParser.videoIdOf("https://www.douyin.com/user/example"));
    }
}
