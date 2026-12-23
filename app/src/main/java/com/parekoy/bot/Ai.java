package com.parekoy.bot;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 0.14: the ai command's question to Gemini, copied from Python 3.3 (_ask_gemini): the same free
 * Gemini address with the question in the path, no API key, User-Agent Mozilla/5.0, a 20 second
 * timeout, 3 tries with 2 seconds between them, and the answer from the JSON's "response".
 *
 * -Dparekoy.aiUrl changes the address, only so the Linux tests can use a local stand-in.
 */
final class Ai {
    private Ai() { }

    static final String URL = "https://gemini-3-flash-api-sujan.vercel.app/";

    /** Returns the answer ("" when the JSON had none); throws with Python's error text after the third try. */
    static String ask(String question, Consumer<String> log) throws Exception {
        String url = System.getProperty("parekoy.aiUrl", URL) + PyNet.quote(question, "");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "Mozilla/5.0");
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                Object data = Json.parse(new String(PyNet.get(url, headers, 20), StandardCharsets.UTF_8));
                if (!(data instanceof Map)) throw new PyNet.PyError("'" + pyType(data) + "' object has no attribute 'get'", 0);
                return PyNet.strip(Json.str(data, "response"));
            } catch (Exception e) {
                String m = Lyrics.msg(e);
                log.accept("Gemini attempt " + (attempt + 1) + " failed: " + m);
                if (attempt < 2) Thread.sleep(2000);
                else throw new PyNet.PyError(m, 0);
            }
        }
        return "";
    }

    private static String pyType(Object o) {
        if (o instanceof java.util.List) return "list";
        if (o instanceof String) return "str";
        if (o instanceof Double) return "float";
        if (o instanceof Boolean) return "bool";
        return "NoneType";
    }

    /**
     * Python reply_long, line for line: lines are packed into parts of at most 480 characters
     * (joined with newlines); a line longer than that is packed word by word, joined with spaces.
     */
    static java.util.List<String> splitLong(String text) {
        final int maxLen = 480;
        java.util.List<String> chunks = new java.util.ArrayList<>();
        String current = "";
        for (String line : text.split("\n", -1)) {
            if (PyNet.len(line) > maxLen) {
                if (!current.isEmpty()) { chunks.add(current); current = ""; }
                for (String w : line.split(" ", -1)) {
                    String test = !current.isEmpty() ? current + " " + w : w;
                    if (PyNet.len(test) > maxLen) {
                        if (!current.isEmpty()) chunks.add(current);
                        current = w;
                    } else {
                        current = test;
                    }
                }
            } else {
                String test = !current.isEmpty() ? current + "\n" + line : line;
                if (PyNet.len(test) > maxLen) {
                    if (!current.isEmpty()) chunks.add(current);
                    current = line;
                } else {
                    current = test;
                }
            }
        }
        if (!current.isEmpty()) chunks.add(current);
        return chunks;
    }
}
