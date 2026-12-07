package local.douyindl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PageSignalsTest {
    @Test
    public void onlyTargetDetailEndpointsAreIntercepted() {
        assertTrue(PageSignals.isDetailApi("https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=7708004713992434027"));
        assertTrue(PageSignals.isDetailApi("https://www.iesdouyin.com/aweme/v1/web/aweme/detail/?aweme_id=1"));
        assertFalse(PageSignals.isDetailApi("https://www.douyin.com/aweme/v1/web/aweme/feed/"));
        assertFalse(PageSignals.isDetailApi("https://www.douyin.com/video/7708004713992434027"));
        assertFalse(PageSignals.isDetailApi(null));
    }

    @Test
    public void verificationAndLoginWallsAreRecognizedFromPageText() {
        assertEquals("verification", PageSignals.classify("请完成安全验证后继续访问"));
        assertEquals("verification", PageSignals.classify("访问过于频繁，请稍后再试"));
        assertEquals("login", PageSignals.classify("扫码登录后查看更多"));
        assertEquals("content", PageSignals.classify("抖音 - 记录美好生活"));
        assertEquals("unknown", PageSignals.classify(""));
        assertEquals("unknown", PageSignals.classify(null));
    }
}
