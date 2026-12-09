package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON parser (stdlib only — the core has no JSON library).
 * Supports objects, arrays, strings (with escapes incl. unicode escapes), numbers,
 * true/false/null. Duplicate object keys: the last one wins. Input is
 * capped at 64 MiB to bound parser work; malformed input throws
 * IllegalArgumentException with a position. Used by {@link RetainedAnalysis}
 * to import MAT/Jifa-style dominator reports.
 */
public final class MiniJson {
    private static final int MAX_INPUT_BYTES = 64 * 1024 * 1024;

    private final String src;
    private int pos;

    private MiniJson(String src) { this.src = src; }

    public static Object parse(String json) {
        if (json == null) throw new IllegalArgumentException("json must not be null");
        if (json.length() > MAX_INPUT_BYTES) throw new IllegalArgumentException("json exceeds 64 MiB cap");
        MiniJson p = new MiniJson(json);
        p.skipWs();
        Object v = p.value();
        p.skipWs();
        if (p.pos != p.src.length()) throw p.err("trailing content");
        return v;
    }

    private IllegalArgumentException err(String msg) {
        return new IllegalArgumentException("JSON parse error at offset " + pos + ": " + msg);
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
            else break;
        }
    }

    private Object value() {
        if (pos >= src.length()) throw err("unexpected end of input");
        char c = src.charAt(pos);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (c == 't') { expect("true"); return Boolean.TRUE; }
        if (c == 'f') { expect("false"); return Boolean.FALSE; }
        if (c == 'n') { expect("null"); return null; }
        if (c == '-' || (c >= '0' && c <= '9')) return number();
        throw err("unexpected character '" + c + "'");
    }

    private void expect(String lit) {
        if (!src.startsWith(lit, pos)) throw err("expected '" + lit + "'");
        pos += lit.length();
    }

    private Map<String, Object> object() {
        Map<String, Object> out = new LinkedHashMap<>();
        pos++; // {
        skipWs();
        if (pos < src.length() && src.charAt(pos) == '}') { pos++; return out; }
        while (true) {
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != '"') throw err("expected object key");
            String key = string();
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != ':') throw err("expected ':'");
            pos++;
            skipWs();
            out.put(key, value());
            skipWs();
            if (pos >= src.length()) throw err("unterminated object");
            char c = src.charAt(pos);
            if (c == '}') { pos++; return out; }
            if (c != ',') throw err("expected ',' or '}'");
            pos++;
        }
    }

    private List<Object> array() {
        List<Object> out = new ArrayList<>();
        pos++; // [
        skipWs();
        if (pos < src.length() && src.charAt(pos) == ']') { pos++; return out; }
        while (true) {
            skipWs();
            out.add(value());
            skipWs();
            if (pos >= src.length()) throw err("unterminated array");
            char c = src.charAt(pos);
            if (c == ']') { pos++; return out; }
            if (c != ',') throw err("expected ',' or ']'");
            pos++;
        }
    }

    private String string() {
        pos++; // opening quote
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (pos >= src.length()) throw err("unterminated escape");
                char e = src.charAt(pos++);
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > src.length()) throw err("bad \\u escape");
                        sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                        pos += 4;
                    }
                    default -> throw err("bad escape '\\" + e + "'");
                }
            } else {
                sb.append(c);
            }
        }
        throw err("unterminated string");
    }

    private Number number() {
        int start = pos;
        if (pos < src.length() && src.charAt(pos) == '-') pos++;
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        boolean fraction = false;
        if (pos < src.length() && src.charAt(pos) == '.') {
            fraction = true; pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            fraction = true; pos++;
            if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        String text = src.substring(start, pos);
        try {
            if (fraction) return Double.parseDouble(text);
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw err("bad number '" + text + "'");
        }
    }

    // ---- typed access helpers (null-safe, throw on wrong type) ----

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object v, String what) {
        if (!(v instanceof Map)) throw new IllegalArgumentException(what + " must be a JSON object");
        return (Map<String, Object>) v;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asArray(Object v, String what) {
        if (!(v instanceof List)) throw new IllegalArgumentException(what + " must be a JSON array");
        return (List<Object>) v;
    }

    public static String asString(Object v, String what) {
        if (!(v instanceof String)) throw new IllegalArgumentException(what + " must be a string");
        return (String) v;
    }

    public static long asLong(Object v, String what) {
        if (v instanceof Number n) return n.longValue();
        throw new IllegalArgumentException(what + " must be a number");
    }

    public static String optString(Map<String, Object> obj, String key, String def) {
        Object v = obj.get(key);
        return v instanceof String s ? s : def;
    }

    public static long optLong(Map<String, Object> obj, String key, long def) {
        Object v = obj.get(key);
        return v instanceof Number n ? n.longValue() : def;
    }
}
