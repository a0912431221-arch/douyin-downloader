package local.douyindl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class HistoryStoreTest {
    private Path directory;

    @Before
    public void setUp() throws Exception {
        directory = Files.createTempDirectory("douyin-history-");
    }

    @After
    public void tearDown() throws Exception {
        File[] files = directory.toFile().listFiles();
        if (files != null) for (File file : files) file.delete();
        directory.toFile().delete();
    }

    private HistoryStore store(int limit) {
        return new HistoryStore(directory.resolve("history.json").toFile(), limit);
    }

    @Test
    public void finishedDownloadsSurviveReopeningNewestFirst() {
        HistoryStore first = store(100);
        first.add(new HistoryStore.Entry("content://downloads/a", "a.mp4", 64, "7708004713992434027", "1080 × 1920", 1));
        first.add(new HistoryStore.Entry("content://downloads/b", "b.mp4", 128, null, null, 2));
        List<HistoryStore.Entry> entries = store(100).load();
        assertEquals(2, entries.size());
        assertEquals("b.mp4", entries.get(0).name);
        assertEquals("7708004713992434027", entries.get(1).videoId);
        assertEquals(64, entries.get(1).bytes);
    }

    @Test
    public void theSameFileIsRecordedOnceAndMovesToTheFront() {
        HistoryStore store = store(100);
        store.add(new HistoryStore.Entry("content://downloads/a", "a.mp4", 1, null, null, 1));
        store.add(new HistoryStore.Entry("content://downloads/b", "b.mp4", 1, null, null, 2));
        store.add(new HistoryStore.Entry("content://downloads/a", "a.mp4", 1, null, null, 3));
        assertEquals(2, store.load().size());
        assertEquals("a.mp4", store.load().get(0).name);
    }

    @Test
    public void theHistoryIsCappedAndADamagedFileNeverBreaksTheNextEntry() throws Exception {
        HistoryStore capped = store(3);
        for (int index = 0; index < 5; index++) capped.add(new HistoryStore.Entry("content://downloads/" + index, index + ".mp4", 1, null, null, index));
        assertEquals(3, capped.load().size());
        assertEquals("4.mp4", capped.load().get(0).name);

        Path damaged = directory.resolve("damaged.json");
        Files.write(damaged, "{ not json".getBytes(StandardCharsets.UTF_8));
        HistoryStore broken = new HistoryStore(damaged.toFile(), 10);
        assertTrue(broken.load().isEmpty());
        broken.add(new HistoryStore.Entry("content://downloads/new", "new.mp4", 1, null, null, 9));
        assertEquals("new.mp4", new HistoryStore(damaged.toFile(), 10).load().get(0).name);
    }
}
