package local.douyindl;

import java.net.URI;
import java.net.URLDecoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chooses the highest identifiable stream for one target video from page payloads.
 * Mirrors the Windows quality selector: same target id only, never a recommended video,
 * and a candidate without resolution is not treated as a quality decision.
 */
public final class QualityPicker {
    public static final class Candidate {
        public final String url;
        public final int width;
        public final int height;
        public final long bitrate;

        Candidate(String url, int width, int height, long bitrate) {
            this.url = url; this.width = width; this.height = height; this.bitrate = bitrate;
        }

        public String describe() {
            StringBuilder builder = new StringBuilder().append(width).append(" × ").append(height);
            if (bitrate > 0) builder.append(" · ").append(String.format(Locale.US, "%.2f", bitrate / 1000000.0)).append(" Mbps");
            return builder.toString();
        }
    }

    private static final int MAX_PAYLOAD = 4 * 1024 * 1024;
    private static final int MAX_CANDIDATES = 300;
    private static final int MAX_VISITED = 40000;
    private static final int MAX_DEPTH = 32;
    private static final Pattern TARGET = Pattern.compile("^\\d{10,30}$");
    private static final Pattern ROUTER_ASSIGNMENT = Pattern.compile("^(?:window\\.)?_ROUTER_DATA\\s*=\\s*([\\s\\S]*?)\\s*;?$");
    private static final Pattern BLOCK_PREFIX = Pattern.compile("^[a-zA-Z0-9]+:(\\[.*|\\{.*)$");
    private static final String[] MARKERS = {"__pace_f.push(", "JSON.parse("};

    private QualityPicker() {}

    public static Candidate pick(List<String> payloads, String targetId) {
        if (targetId == null || !TARGET.matcher(targetId).matches()) return null;
        List<Candidate> candidates = new ArrayList<>();
        IdentityHashMap<Object, Boolean> visited = new IdentityHashMap<>();
        int[] budget = {MAX_VISITED};
        for (String payload : payloads) {
            if (candidates.size() >= MAX_CANDIDATES) break;
            for (Object root : variants(payload)) walk(root, targetId, candidates, visited, budget);
        }
        candidates.sort(Comparator.comparingInt((Candidate candidate) -> candidate.width * candidate.height).reversed()
                .thenComparing(Comparator.comparingLong((Candidate candidate) -> candidate.bitrate).reversed()));
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private static void walk(Object root, String targetId, List<Candidate> candidates, IdentityHashMap<Object, Boolean> visited, int[] budget) {
        Deque<Object[]> stack = new ArrayDeque<>();
        stack.push(new Object[]{root, 0});
        while (!stack.isEmpty() && budget[0] > 0) {
            Object[] frame = stack.pop();
            Object value = frame[0];
            int depth = (Integer) frame[1];
            if (value == null) continue;
            if (value instanceof String) {
                for (Object variant : variants((String) value)) stack.push(new Object[]{variant, depth + 1});
                continue;
            }
            if (!(value instanceof Map) && !(value instanceof List)) continue;
            if (visited.put(value, Boolean.TRUE) != null) continue;
            if (depth > MAX_DEPTH) continue;
            budget[0]--;
            if (value instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) value;
                Object id = first(map, "aweme_id", "awemeId", "item_id", "itemId", "id");
                if (id != null && targetId.equals(String.valueOf(id))) {
                    Object video = first(map, "video", "videoInfo");
                    collect(video instanceof Map ? (Map<?, ?>) video : map, candidates);
                }
                for (Object child : map.values()) if (child != null) stack.push(new Object[]{child, depth + 1});
            } else {
                for (Object child : (List<?>) value) if (child != null) stack.push(new Object[]{child, depth + 1});
            }
        }
    }

    private static void collect(Map<?, ?> video, List<Candidate> candidates) {
        if (video == null) return;
        addAddress(first(video, "play_addr", "playAddr"), video, candidates);
        Object rates = first(video, "bit_rate", "bitRateList", "bitRate");
        if (rates instanceof List) {
            int index = 0;
            for (Object rate : (List<?>) rates) {
                if (++index > 100) break;
                if (rate instanceof Map) addAddress(first((Map<?, ?>) rate, "play_addr", "playAddr"), (Map<?, ?>) rate, candidates);
            }
        }
    }

    private static void addAddress(Object address, Map<?, ?> owner, List<Candidate> candidates) {
        if (address == null || candidates.size() >= MAX_CANDIDATES) return;
        List<Object> sources = new ArrayList<>();
        if (address instanceof String) sources.add(address);
        else if (address instanceof List) sources.addAll((List<?>) address);
        else if (address instanceof Map) {
            Object urls = first((Map<?, ?>) address, "url_list", "urlList");
            if (urls instanceof List) sources.addAll((List<?>) urls);
            else sources.add(address);
        }
        int index = 0;
        for (Object source : sources) {
            if (++index > 20) break;
            Object raw = source instanceof String ? source : source instanceof Map ? first((Map<?, ?>) source, "src", "url") : null;
            if (!(raw instanceof String)) continue;
            String value = (String) raw;
            if (value.length() > 20000 || !isDirectHttpsVideo(value)) continue;
            int width = positive(source instanceof Map ? ((Map<?, ?>) source).get("width") : null);
            if (width == 0 && address instanceof Map) width = positive(((Map<?, ?>) address).get("width"));
            if (width == 0) width = positive(owner == null ? null : owner.get("width"));
            int height = positive(source instanceof Map ? ((Map<?, ?>) source).get("height") : null);
            if (height == 0 && address instanceof Map) height = positive(((Map<?, ?>) address).get("height"));
            if (height == 0) height = positive(owner == null ? null : owner.get("height"));
            long bitrate = positiveLong(owner == null ? null : first(owner, "bit_rate", "bitRate", "bitrate"));
            candidates.add(new Candidate(value, width, height, bitrate));
        }
    }

    private static boolean isDirectHttpsVideo(String value) {
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) return false;
            String lower = value.toLowerCase(Locale.ROOT);
            return !lower.contains(".m3u8") && !lower.contains(".mpd");
        } catch (Exception ignored) {
            return false;
        }
    }

    // Page payloads arrive as JSON, URL-encoded RENDER_DATA, router assignments and
    // streaming chunks. Only JSON arguments are read; page code is never executed here.
    static List<Object> variants(String text) {
        List<Object> results = new ArrayList<>();
        if (text == null) return results;
        String trimmed = text.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_PAYLOAD) return results;
        Object direct = attempt(trimmed);
        if (direct != null) { results.add(direct); return results; }
        if (trimmed.indexOf('%') >= 0) {
            try { Object decoded = attempt(URLDecoder.decode(trimmed, "UTF-8")); if (decoded != null) return single(results, decoded); } catch (Exception ignored) {}
        }
        Matcher assignment = ROUTER_ASSIGNMENT.matcher(trimmed);
        if (assignment.find()) {
            Object value = attempt(assignment.group(1));
            if (value != null) return single(results, value);
        }
        int lines = 0;
        for (String line : trimmed.split("\n")) {
            if (++lines > 256 || results.size() >= 32) break;
            Matcher block = BLOCK_PREFIX.matcher(line);
            if (!block.matches()) continue;
            Object value = attempt(block.group(1));
            if (value != null) results.add(value);
        }
        if (!results.isEmpty()) return results;
        for (String marker : MARKERS) {
            int from = 0;
            while (results.size() < 32) {
                int at = trimmed.indexOf(marker, from);
                if (at < 0) break;
                int start = at + marker.length();
                int end = balancedEnd(trimmed, start);
                from = start;
                if (end < 0) break;
                Object value = attempt(trimmed.substring(start, end));
                if (value != null) results.add(value);
                from = end + 1;
            }
        }
        return results;
    }

    private static List<Object> single(List<Object> results, Object value) { results.add(value); return results; }

    private static Object attempt(String text) {
        try { return Json.parse(text); } catch (Exception ignored) { return null; }
    }

    private static int balancedEnd(String text, int start) {
        int depth = 0;
        boolean quoted = false, escaped = false;
        for (int index = start; index < text.length(); index++) {
            char current = text.charAt(index);
            if (quoted) {
                if (escaped) escaped = false;
                else if (current == '\\') escaped = true;
                else if (current == '"') quoted = false;
                continue;
            }
            if (current == '"') quoted = true;
            else if (current == '[' || current == '{') depth++;
            else if (current == ']' || current == '}') depth--;
            else if (current == ')' && depth == 0) return index;
        }
        return -1;
    }

    private static Object first(Map<?, ?> map, String... keys) {
        if (map == null) return null;
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null) return value;
        }
        return null;
    }

    private static int positive(Object value) {
        long number = positiveLong(value);
        return number > 0 && number <= Integer.MAX_VALUE ? (int) number : 0;
    }

    private static long positiveLong(Object value) {
        if (value instanceof Number) {
            double number = ((Number) value).doubleValue();
            return number > 0 && Double.isFinite(number) ? (long) number : 0;
        }
        if (value instanceof String) {
            try {
                double number = Double.parseDouble((String) value);
                return number > 0 && Double.isFinite(number) ? (long) number : 0;
            } catch (NumberFormatException ignored) { return 0; }
        }
        return 0;
    }
}
