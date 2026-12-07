package local.douyindl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal strict JSON reader. Page data is untrusted and may be huge, so parsing is
 * bounded and never evaluates script text; org.json is avoided to keep the parser
 * testable on a plain JVM.
 */
public final class Json {
    private static final int MAX_DEPTH = 64;
    private static final int MAX_NODES = 200000;

    public static final class JsonException extends Exception {
        JsonException(String message) { super(message); }
    }

    private final String text;
    private int index;
    private int nodes;

    private Json(String text) { this.text = text; }

    public static Object parse(String value) throws JsonException {
        if (value == null) throw new JsonException("empty input");
        Json parser = new Json(value);
        Object result = parser.readValue(0);
        parser.skipWhitespace();
        if (parser.index != value.length()) throw new JsonException("trailing data at " + parser.index);
        return result;
    }

    private Object readValue(int depth) throws JsonException {
        if (depth > MAX_DEPTH) throw new JsonException("nesting too deep");
        if (++nodes > MAX_NODES) throw new JsonException("too many values");
        skipWhitespace();
        if (index >= text.length()) throw new JsonException("unexpected end of input");
        char current = text.charAt(index);
        if (current == '{') return readObject(depth);
        if (current == '[') return readArray(depth);
        if (current == '"') return readString();
        if (current == 't') { expect("true"); return Boolean.TRUE; }
        if (current == 'f') { expect("false"); return Boolean.FALSE; }
        if (current == 'n') { expect("null"); return null; }
        return readNumber();
    }

    private Map<String, Object> readObject(int depth) throws JsonException {
        Map<String, Object> result = new LinkedHashMap<>();
        index++;
        skipWhitespace();
        if (peek() == '}') { index++; return result; }
        while (true) {
            skipWhitespace();
            if (peek() != '"') throw new JsonException("expected key at " + index);
            String key = readString();
            skipWhitespace();
            if (peek() != ':') throw new JsonException("expected ':' at " + index);
            index++;
            result.put(key, readValue(depth + 1));
            skipWhitespace();
            char next = peek();
            if (next == ',') { index++; continue; }
            if (next == '}') { index++; return result; }
            throw new JsonException("expected ',' or '}' at " + index);
        }
    }

    private List<Object> readArray(int depth) throws JsonException {
        List<Object> result = new ArrayList<>();
        index++;
        skipWhitespace();
        if (peek() == ']') { index++; return result; }
        while (true) {
            result.add(readValue(depth + 1));
            skipWhitespace();
            char next = peek();
            if (next == ',') { index++; continue; }
            if (next == ']') { index++; return result; }
            throw new JsonException("expected ',' or ']' at " + index);
        }
    }

    private String readString() throws JsonException {
        StringBuilder builder = new StringBuilder();
        index++;
        while (index < text.length()) {
            char current = text.charAt(index++);
            if (current == '"') return builder.toString();
            if (current != '\\') { builder.append(current); continue; }
            if (index >= text.length()) break;
            char escape = text.charAt(index++);
            switch (escape) {
                case '"': builder.append('"'); break;
                case '\\': builder.append('\\'); break;
                case '/': builder.append('/'); break;
                case 'b': builder.append('\b'); break;
                case 'f': builder.append('\f'); break;
                case 'n': builder.append('\n'); break;
                case 'r': builder.append('\r'); break;
                case 't': builder.append('\t'); break;
                case 'u':
                    if (index + 4 > text.length()) throw new JsonException("bad unicode escape");
                    try { builder.append((char) Integer.parseInt(text.substring(index, index + 4), 16)); }
                    catch (NumberFormatException error) { throw new JsonException("bad unicode escape"); }
                    index += 4;
                    break;
                default: throw new JsonException("bad escape at " + index);
            }
        }
        throw new JsonException("unterminated string");
    }

    private Double readNumber() throws JsonException {
        int start = index;
        while (index < text.length()) {
            char current = text.charAt(index);
            if ((current >= '0' && current <= '9') || current == '-' || current == '+' || current == '.' || current == 'e' || current == 'E') index++;
            else break;
        }
        if (start == index) throw new JsonException("unexpected character at " + index);
        try { return Double.valueOf(text.substring(start, index)); }
        catch (NumberFormatException error) { throw new JsonException("bad number at " + start); }
    }

    private void expect(String literal) throws JsonException {
        if (!text.startsWith(literal, index)) throw new JsonException("expected " + literal + " at " + index);
        index += literal.length();
    }

    private char peek() throws JsonException {
        if (index >= text.length()) throw new JsonException("unexpected end of input");
        return text.charAt(index);
    }

    private void skipWhitespace() {
        while (index < text.length()) {
            char current = text.charAt(index);
            if (current == ' ' || current == '\n' || current == '\r' || current == '\t') index++;
            else break;
        }
    }
}
