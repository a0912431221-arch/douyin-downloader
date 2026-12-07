package local.douyindl;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Sequential batch of download targets with per-item state, retry and cancel. */
public final class DownloadQueue {
    public enum State { PENDING, RUNNING, DONE, FAILED, CANCELED }

    public static final class Item {
        public final String id;
        public final String url;
        public final String key;
        public State state = State.PENDING;
        public String error;
        public String resultFile;
        public long bytes;
        public String quality;

        Item(String id, String url, String key) { this.id = id; this.url = url; this.key = key; }
    }

    public static final class EnqueueResult {
        public final int added;
        public final int duplicates;
        EnqueueResult(int added, int duplicates) { this.added = added; this.duplicates = duplicates; }
    }

    private final List<Item> items = new ArrayList<>();
    private int sequence;

    public synchronized EnqueueResult enqueue(List<String> urls) {
        Set<String> known = new HashSet<>();
        for (Item item : items) if (item.state == State.PENDING || item.state == State.RUNNING) known.add(item.key);
        int added = 0, duplicates = 0;
        for (String url : urls) {
            if (url == null || url.isEmpty()) continue;
            String videoId = LinkParser.videoIdOf(url);
            String key = videoId == null ? url : videoId;
            if (!known.add(key)) { duplicates++; continue; }
            items.add(new Item("q" + (++sequence), url, key));
            added++;
        }
        return new EnqueueResult(added, duplicates);
    }

    public synchronized Item nextPending() {
        for (Item item : items) if (item.state == State.PENDING) return item;
        return null;
    }

    public synchronized void markRunning(Item item) { item.state = State.RUNNING; item.error = null; }

    public synchronized void markDone(Item item, String file, long bytes, String quality) {
        item.state = State.DONE; item.resultFile = file; item.bytes = bytes; item.quality = quality; item.error = null;
    }

    public synchronized void markFailed(Item item, String message) { item.state = State.FAILED; item.error = message; }

    public synchronized void markCanceled(Item item, String message) { item.state = State.CANCELED; item.error = message; }

    public synchronized boolean retry(String id) {
        for (Item item : items) {
            if (!item.id.equals(id)) continue;
            if (item.state != State.FAILED && item.state != State.CANCELED) return false;
            item.state = State.PENDING; item.error = null; item.resultFile = null; item.bytes = 0; item.quality = null;
            return true;
        }
        return false;
    }

    public synchronized boolean remove(String id) {
        for (int index = 0; index < items.size(); index++) {
            Item item = items.get(index);
            if (!item.id.equals(id) || item.state == State.RUNNING) continue;
            items.remove(index);
            return true;
        }
        return false;
    }

    public synchronized int cancelAll() {
        int canceled = 0;
        for (Item item : items) {
            if (item.state == State.PENDING || item.state == State.RUNNING) {
                item.state = State.CANCELED;
                item.error = "已取消";
                canceled++;
            }
        }
        return canceled;
    }

    public synchronized List<Item> items() { return new ArrayList<>(items); }

    public synchronized Item item(String id) {
        for (Item item : items) if (item.id.equals(id)) return item;
        return null;
    }

    public synchronized boolean busy() {
        for (Item item : items) if (item.state == State.RUNNING) return true;
        return false;
    }

    public synchronized int count(State state) {
        int total = 0;
        for (Item item : items) if (item.state == state) total++;
        return total;
    }
}
