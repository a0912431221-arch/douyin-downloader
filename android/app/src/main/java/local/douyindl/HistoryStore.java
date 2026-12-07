package local.douyindl;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Completed downloads kept in a small JSON file next to the app's private data. */
public final class HistoryStore {
    public static final class Entry {
        public final String file;
        public final String name;
        public final long bytes;
        public final String videoId;
        public final String quality;
        public final long at;

        public Entry(String file, String name, long bytes, String videoId, String quality, long at) {
            this.file = file; this.name = name; this.bytes = bytes; this.videoId = videoId; this.quality = quality; this.at = at;
        }
    }

    private final File file;
    private final int limit;

    public HistoryStore(File file, int limit) {
        this.file = file;
        this.limit = limit > 0 ? limit : 200;
    }

    public List<Entry> load() {
        List<Entry> entries = new ArrayList<>();
        try {
            Object parsed = Json.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            Object list = parsed instanceof Map ? ((Map<?, ?>) parsed).get("entries") : parsed;
            if (!(list instanceof List)) return entries;
            for (Object value : (List<?>) list) {
                if (!(value instanceof Map)) continue;
                Map<?, ?> map = (Map<?, ?>) value;
                Object path = map.get("file");
                if (!(path instanceof String)) continue;
                entries.add(new Entry((String) path,
                        text(map.get("name"), baseName((String) path)),
                        number(map.get("bytes")),
                        text(map.get("videoId"), null),
                        text(map.get("quality"), null),
                        number(map.get("at"))));
                if (entries.size() >= limit) break;
            }
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
        return entries;
    }

    /** Records a finished file once; the same file moves to the front instead of duplicating. */
    public List<Entry> add(Entry entry) {
        if (entry == null || entry.file == null || entry.file.isEmpty()) return load();
        List<Entry> next = new ArrayList<>();
        next.add(entry);
        for (Entry existing : load()) if (!existing.file.equals(entry.file)) next.add(existing);
        if (next.size() > limit) next = new ArrayList<>(next.subList(0, limit));
        write(next);
        return next;
    }

    private void write(List<Entry> entries) {
        File temporary = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            if (file.getParentFile() != null) file.getParentFile().mkdirs();
            StringBuilder builder = new StringBuilder("{\"version\":1,\"entries\":[");
            for (int index = 0; index < entries.size(); index++) {
                Entry entry = entries.get(index);
                if (index > 0) builder.append(',');
                builder.append("{\"file\":\"").append(escape(entry.file)).append('"')
                        .append(",\"name\":\"").append(escape(entry.name)).append('"')
                        .append(",\"bytes\":").append(entry.bytes)
                        .append(",\"videoId\":").append(entry.videoId == null ? "null" : "\"" + escape(entry.videoId) + "\"")
                        .append(",\"quality\":").append(entry.quality == null ? "null" : "\"" + escape(entry.quality) + "\"")
                        .append(",\"at\":").append(entry.at).append('}');
            }
            builder.append("]}");
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                output.write(builder.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!temporary.renameTo(file)) {
                Files.write(file.toPath(), builder.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            // Bookkeeping must never break a successful download.
            try { if (temporary.exists()) temporary.delete(); } catch (Exception ignoredAgain) {}
        }
    }

    private static String escape(String value) {
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            switch (current) {
                case '"': builder.append("\\\""); break;
                case '\\': builder.append("\\\\"); break;
                case '\n': builder.append("\\n"); break;
                case '\r': builder.append("\\r"); break;
                case '\t': builder.append("\\t"); break;
                default:
                    if (current < 0x20) builder.append(String.format("\\u%04x", (int) current));
                    else builder.append(current);
            }
        }
        return builder.toString();
    }

    private static String text(Object value, String fallback) { return value instanceof String ? (String) value : fallback; }
    private static long number(Object value) {
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof String) { try { return Long.parseLong((String) value); } catch (NumberFormatException ignored) { return 0; } }
        return 0;
    }
    private static String baseName(String path) { int at = path.lastIndexOf('/'); return at < 0 ? path : path.substring(at + 1); }
}
