package local.douyindl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.junit.Test;

public class QualityPickerTest {
    private static final String TARGET = "7708004713992434027";
    private static final String OTHER = "7708565670058129913";

    private static String payload(String id) {
        return "{\"aweme_list\":[{\"aweme_id\":\"" + id + "\",\"video\":{"
                + "\"play_addr\":{\"url_list\":[\"https://cdn.test/current.mp4\"],\"width\":540,\"height\":960},"
                + "\"bit_rate\":["
                + "{\"bit_rate\":1000000,\"play_addr\":{\"url_list\":[\"https://cdn.test/low.mp4\"],\"width\":540,\"height\":960}},"
                + "{\"bit_rate\":5947567,\"play_addr\":{\"url_list\":[\"https://cdn.test/high.mp4\"],\"width\":1080,\"height\":1920}}"
                + "]}}]}";
    }

    private static QualityPicker.Candidate pick(String text) {
        return QualityPicker.pick(Collections.singletonList(text), TARGET);
    }

    @Test
    public void picksTheHighestResolutionThenTheHigherBitrateForTheTargetOnly() {
        QualityPicker.Candidate candidate = pick(payload(TARGET));
        assertEquals("https://cdn.test/high.mp4", candidate.url);
        assertEquals(1080, candidate.width);
        assertEquals(1920, candidate.height);
        assertEquals(5947567L, candidate.bitrate);
        assertNull(pick(payload(OTHER)));
    }

    @Test
    public void readsCamelCaseUriEncodedRouterAndStreamingPageData() throws Exception {
        String camel = "{\"awemeDetail\":{\"awemeId\":\"" + TARGET + "\",\"video\":{\"bitRateList\":["
                + "{\"bitRate\":2222222,\"playAddr\":{\"urlList\":[\"https://cdn.test/cam.mp4\"],\"width\":720,\"height\":1280}}]}}}";
        assertEquals("https://cdn.test/cam.mp4", pick(camel).url);
        assertEquals(1080, QualityPicker.pick(Collections.singletonList(URLEncoder.encode(payload(TARGET), StandardCharsets.UTF_8)), TARGET).width);
        assertEquals(1080, pick("window._ROUTER_DATA = " + payload(TARGET) + ";").width);
        assertEquals(1080, pick("12:" + payload(TARGET)).width);
        assertEquals(1080, pick("__pace_f.push([1," + payload(TARGET) + "])").width);
    }

    @Test
    public void skipsAdaptiveStreamsAndMalformedPayloads() {
        String adaptive = "{\"aweme_id\":\"" + TARGET + "\",\"video\":{\"play_addr\":{\"url_list\":[\"https://cdn.test/master.m3u8\"],\"width\":2160,\"height\":3840},"
                + "\"bit_rate\":[{\"bit_rate\":1,\"play_addr\":{\"url_list\":[\"https://cdn.test/real.mp4\"],\"width\":720,\"height\":1280}}]}}";
        QualityPicker.Candidate candidate = QualityPicker.pick(Collections.singletonList(adaptive), TARGET);
        assertEquals("https://cdn.test/real.mp4", candidate.url);
        assertNull(pick("{ broken"));
        assertNull(QualityPicker.pick(Collections.singletonList(payload(TARGET)), "not-a-video-id"));
    }
}
