package com.parekoy.bot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A small JSON reader (objects become Map, arrays List, numbers Double), so the core
 *  needs no library on Linux or Android. Enough for the Radio Browser answers. */
final class Json {
    private final String s;
    private int i;
    /** Stabilization: how deep the value being read is nested, and the deepest accepted. The reader is
     *  recursive, so a deeply nested text used to end in a StackOverflowError: an Error, which none
     *  of the callers' catch (Exception) blocks catch, so it took the thread (or the app) down.
     *  200 is far past anything real: a Radio Browser answer is about five levels. */
    private int depth;
    static final int MAX_DEPTH = 200;

    private Json(String s) { this.s = s; }

    static Object parse(String text) {
        Json j = new Json(text);
        j.ws();
        Object v = j.value();
        return v;
    }

    static Object parseComplete(String text) {
        Json j = new Json(text);
        j.ws();
        Object value = j.value();
        j.ws();
        if (j.i != text.length()) throw new IllegalArgumentException("Extra text after JSON");
        return value;
    }

    static String str(Object m, String key) {
        if (!(m instanceof Map)) return "";
        Object v = ((Map<?, ?>) m).get(key);
        if (v == null) return "";
        if (v instanceof Double) {
            double d = (Double) v;
            if (d == Math.rint(d)) return String.valueOf((long) d);
        }
        return String.valueOf(v);
    }

    static double num(Object m, String key) {
        if (!(m instanceof Map)) return 0;
        Object v = ((Map<?, ?>) m).get(key);
        if (v instanceof Double) return (Double) v;
        if (v instanceof Boolean) return ((Boolean) v) ? 1 : 0;
        try { return Double.parseDouble(String.valueOf(v)); } catch (Exception e) { return 0; }
    }

    private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

    private Object value() {
        if (i >= s.length()) throw new IllegalArgumentException("JSON ended early");
        char c = s.charAt(i);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i)) { i += 4; return null; }
        int st = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (st == i) throw new IllegalArgumentException("Bad JSON at " + i);
        // Stabilization: a broken number ("1e", "--1", "1.2.3") is bad JSON, not a NumberFormatException
        try { return Double.parseDouble(s.substring(st, i)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Bad JSON number at " + st); }
    }

    private Map<String, Object> object() {
        if (++depth > MAX_DEPTH) throw new IllegalArgumentException("JSON nested too deeply");
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            i++; ws();
            if (i < s.length() && s.charAt(i) == '}') { i++; return m; }
            while (true) {
                ws();
                String k = string();
                ws();
                if (i >= s.length() || s.charAt(i) != ':') throw new IllegalArgumentException("Bad JSON at " + i);
                i++; ws();
                m.put(k, value());
                ws();
                if (i >= s.length()) throw new IllegalArgumentException("JSON ended early");
                char c = s.charAt(i++);
                if (c == '}') return m;
                if (c != ',') throw new IllegalArgumentException("Bad JSON at " + i);
            }
        } finally {
            depth--;
        }
    }

    private List<Object> array() {
        if (++depth > MAX_DEPTH) throw new IllegalArgumentException("JSON nested too deeply");
        try {
            List<Object> a = new ArrayList<>();
            i++; ws();
            if (i < s.length() && s.charAt(i) == ']') { i++; return a; }
            while (true) {
                ws();
                a.add(value());
                ws();
                if (i >= s.length()) throw new IllegalArgumentException("JSON ended early");
                char c = s.charAt(i++);
                if (c == ']') return a;
                if (c != ',') throw new IllegalArgumentException("Bad JSON at " + i);
            }
        } finally {
            depth--;
        }
    }

    private String string() {
        if (i >= s.length() || s.charAt(i) != '"') throw new IllegalArgumentException("Bad JSON at " + i);
        i++;
        StringBuilder b = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            if (i >= s.length()) throw new IllegalArgumentException("JSON ended early");
            char e = s.charAt(i++);
            switch (e) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'r': b.append('\r'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u': {
                    if (i + 4 > s.length()) throw new IllegalArgumentException("Bad JSON escape at " + i);
                    try { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); }
                    catch (NumberFormatException bad) { throw new IllegalArgumentException("Bad JSON escape at " + i); }
                    i += 4;
                    break;
                }
                default: b.append(e);
            }
        }
        throw new IllegalArgumentException("JSON ended early");
    }
}
