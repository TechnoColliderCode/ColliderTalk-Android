package com.parekoy.bot;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.9: the bot's TeamTalk messages in another language. 1.9.1: the translations are no longer
 * built in; they're files in the Parekoy/language folder (see setDir and template()).
 *
 * The bot still builds every message in English (English stays the source of truth). Just before
 * a message goes out, each line is looked up in i18n/en.txt, the list of every line the bot can
 * say, written as templates: "Volume set to {0}%". The line with the same key (key()) in the
 * language's file is the template in that language, and the parts in braces (song titles, numbers, nicknames, commands) are put back
 * unchanged. A line that isn't in the list (a song title, an AI answer, lyrics, what an owner
 * typed) goes out as it is. Commands are never translated: they're kept out of the templates.
 *
 * Text that must never be translated (lyrics, AI answers, chat relays) starts with RAW.
 */
public final class I18n {
    private I18n() { }

    /** Put in front of text that must go out exactly as it is. Removed before sending. */
    public static final String RAW = "\uE000";
    static final char RLM = '\u200F', LRM = '\u200E';

    // ------------------------------------------------------------------ 1.9.1 language folder
    // Parekoy has English built in and nothing else. Translations are plain text files that users
    // put in the "language" folder inside the Parekoy folder (Parekoy/language/fa.txt and so on);
    // see template() for the format. A line that is missing, empty or has other placeholders than
    // the English is shown in English.

    /** The file Parekoy writes with every English line, for translators to copy. Not a language. */
    public static final String TEMPLATE = "template.txt";
    public static final String README = "README.txt";

    private static volatile java.io.File dir;
    private static final Map<String, Lang> loaded = new ConcurrentHashMap<>();

    /** One translation file, read once (again after reload() or when the file changed). */
    static final class Lang {
        final String code;
        final long modified, length;
        final Map<String, String> entries;   // key -> text (escapes undone)
        volatile String[] table;              // bot/code-built lines, aligned with en.txt
        volatile long checkedAt;
        Lang(String code, long modified, long length, Map<String, String> entries) {
            this.code = code; this.modified = modified; this.length = length; this.entries = entries;
        }
    }

    /** Where the translation files are (null: none, English only). */
    public static void setDir(java.io.File d) {
        dir = d;
        loaded.clear();
    }

    public static java.io.File dir() { return dir; }

    /** Read the files again: a language was picked, or the app started. */
    public static void reload() { loaded.clear(); }

    /** A file name that is a language: letters, digits, '-' and '_' then .txt, not the template. */
    static boolean isLanguageFile(String name) {
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".txt")) return false;
        if (name.equalsIgnoreCase(TEMPLATE) || name.equalsIgnoreCase(README)) return false;
        String code = name.substring(0, name.length() - 4);
        return !code.isEmpty() && !code.equalsIgnoreCase("en") && code.matches("[A-Za-z0-9_-]{1,40}");
    }

    /** The languages in the folder (codes = file names without .txt), sorted by their names. English is not in it. */
    public static List<String> available() {
        List<String> out = new ArrayList<>();
        java.io.File d = dir;
        java.io.File[] fs = d == null ? null : d.listFiles();
        if (fs != null) for (java.io.File f : fs)
            if (f.isFile() && isLanguageFile(f.getName())) out.add(f.getName().substring(0, f.getName().length() - 4));
        java.util.Collections.sort(out, (x, y) -> name(x).compareToIgnoreCase(name(y)));
        return out;
    }

    /** The code as it is spelled in the folder ("FA" finds fa.txt), or null if there is no such file. */
    public static String find(String code) {
        if (code == null) return null;
        String c = code.trim();
        if (c.endsWith(".txt")) c = c.substring(0, c.length() - 4);
        for (String a : available()) if (a.equalsIgnoreCase(c)) return a;
        for (String a : available()) if (name(a).equalsIgnoreCase(c)) return a;
        return null;
    }

    /** True when that language has a file now ("en" always). */
    public static boolean has(String code) {
        if (code == null || code.isEmpty() || "en".equals(code)) return true;
        java.io.File d = dir;
        return d != null && new java.io.File(d, code + ".txt").isFile();
    }

    static Lang lang(String code) {
        if (code == null || code.isEmpty() || "en".equals(code)) return null;
        java.io.File d = dir;
        if (d == null) return null;
        java.io.File f = new java.io.File(d, code + ".txt");
        Lang l = loaded.get(code);
        if (l != null) {
            // checked at most every few seconds, so an edited file needs no restart either
            long now = System.currentTimeMillis();
            if (now - l.checkedAt < 5000) return l;
            l.checkedAt = now;
            if (f.lastModified() == l.modified && f.length() == l.length) return l;
        }
        if (!f.isFile()) { loaded.remove(code); return null; }
        l = new Lang(code, f.lastModified(), f.length(), parse(f));
        l.checkedAt = System.currentTimeMillis();
        loaded.put(code, l);
        return l;
    }

    /** key = text lines; '#' lines and blank lines are skipped; \n, \t, \\ escapes. */
    static Map<String, String> parse(java.io.File f) {
        Map<String, String> m = new HashMap<>();
        try (InputStream in = new java.io.FileInputStream(f)) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String l;
            boolean first = true;
            while ((l = br.readLine()) != null) {
                if (first && l.startsWith("\uFEFF")) l = l.substring(1);
                first = false;
                String t = l.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                int eq = t.indexOf('=');
                if (eq <= 0) continue;
                String k = t.substring(0, eq).trim();
                String v = unescape(t.substring(eq + 1).trim());
                if (!k.isEmpty() && !v.isEmpty()) m.put(k, v);
            }
        } catch (Exception ignored) { }
        return m;
    }

    /** A language's own name: its file's language.name, else the code. */
    public static String name(String code) {
        if (code == null || code.isEmpty() || "en".equals(code)) return "English";
        Lang l = lang(code);
        String n = l == null ? null : l.entries.get("language.name");
        return n == null || n.trim().isEmpty() ? code : n.trim();
    }

    /** Right to left: the file's language.direction (rtl/ltr), else by the code (Arabic, Persian, Urdu, Hebrew...). */
    public static boolean rtl(String code) {
        if (code == null || code.isEmpty() || "en".equals(code)) return false;
        Lang l = lang(code);
        String d = l == null ? null : l.entries.get("language.direction");
        if (d != null) {
            if (d.trim().equalsIgnoreCase("rtl")) return true;
            if (d.trim().equalsIgnoreCase("ltr")) return false;
        }
        String c = code.toLowerCase(Locale.ROOT);
        int k = c.indexOf('-');
        if (k < 0) k = c.indexOf('_');
        if (k > 0) c = c.substring(0, k);
        switch (c) {
            case "ar": case "fa": case "ur": case "he": case "iw": case "ps": case "sd": case "ug":
            case "yi": case "dv": case "ckb": case "ku": return true;
            default: return false;
        }
    }

    /** An app screen's text: the file's app.KEY when its placeholders are the English's; else null (English). */
    public static String app(String code, String key, String english) {
        Lang l = lang(code);
        if (l == null) return null;
        String v = l.entries.get("app." + key);
        if (v == null) return null;
        if (english != null && !sameFormat(english, v)) return null;
        return v;
    }

    static final Pattern FMT = Pattern.compile("%(\\d+\\$)?[-#+ 0,(<]*\\d*(\\.\\d+)?([a-zA-Z%])");

    /** Android's %1$s, %d... placeholders: the same ones (any order). */
    public static boolean sameFormat(String en, String tr) {
        return formats(en).equals(formats(tr)) && braces(en).equals(braces(tr));
    }

    static List<String> formats(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = FMT.matcher(s);
        int auto = 0;
        while (m.find()) {
            String conv = m.group(3);
            if (conv.equals("%") || conv.equals("n")) continue;
            String pos = m.group(1) != null ? m.group(1) : (++auto) + "$";
            out.add(pos + conv.toLowerCase(Locale.ROOT));
        }
        java.util.Collections.sort(out);
        return out;
    }

    /** {0}, {1}... placeholders, sorted. */
    public static List<String> braces(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = PH.matcher(s);
        while (m.find()) out.add(m.group());
        java.util.Collections.sort(out);
        return out;
    }

    /** The key of a bot or app-code line in the files: msg. and 10 hex digits of the English's SHA-1,
     *  so a key stays the same as long as its English does. */
    public static String key(String english) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest(english.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder("msg.");
            for (int i = 0; i < 5; i++) b.append(String.format("%02x", h[i] & 0xff));
            return b.toString();
        } catch (Exception e) {
            return "msg." + Integer.toHexString(english.hashCode());
        }
    }

    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t").replace("\r", "");
    }

    /** The English template: every app screen string (appStrings: resource name -> English) and every
     *  bot message, one "key = text" line each with the English above it. */
    public static String template(String version, Map<String, String> appStrings) {
        loadEnglish();
        StringBuilder b = new StringBuilder();
        b.append("# Parekoy translation template (English), Parekoy ").append(version).append("\n")
         .append("# Parekoy writes this file again each time it starts, so don't translate in this file itself.\n")
         .append("#\n")
         .append("# How to make a translation:\n")
         .append("# 1. Copy this file in the same folder (Parekoy/language) and name the copy after your language,\n")
         .append("#    for example fa.txt (Persian), es.txt (Spanish), fil.txt (Filipino). Save it as UTF-8 text.\n")
         .append("# 2. Change language.name below to your language's own name, and language.direction to rtl\n")
         .append("#    for a right-to-left language (Persian, Arabic, Urdu, Hebrew), else ltr.\n")
         .append("# 3. Translate the text after the = sign on each line. Don't change anything before the = sign.\n")
         .append("#    The # line above each one shows the English.\n")
         .append("# 4. Keep the placeholders as they are: %1$s, %2$d, %s, %d in app.* lines, {0}, {1} in msg.* lines.\n")
         .append("#    A line whose placeholders are not the same as the English is shown in English.\n")
         .append("# 5. \\n is a new line. A line you delete or leave empty after = is shown in English.\n")
         .append("#    Lines starting with # are notes and are skipped.\n")
         .append("# 6. In Parekoy: More options, Language, for the app's screens; Edit server, Bot language,\n")
         .append("#    or the cl command, for what the bot says on a server. Parekoy reads the file again when\n")
         .append("#    you pick the language and when it starts, so no new app is needed.\n")
         .append("# app.* lines are the app's screens; msg.* lines are what the bot says and other app text,\n")
         .append("# including the Merge Server and Listen screens, dialogs, notifications and the Log screen.\n")
         .append("# en.txt in this folder has the same English with no notes, one line per text.\n")
         .append("\n")
         .append("language.name = English\n")
         .append("language.direction = ltr\n");
        if (appStrings != null && !appStrings.isEmpty()) {
            b.append("\n# ---------------------------------------------------------------- App screens\n");
            List<String> keys = new ArrayList<>(appStrings.keySet());
            java.util.Collections.sort(keys);
            for (String k : keys) {
                String en = escape(appStrings.get(k));
                b.append("\n# ").append(en).append("\napp.").append(k).append(" = ").append(en).append("\n");
            }
        }
        b.append("\n# ---------------------------------------------------------------- Bot messages and other app text\n");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String en : enLines) {
            if (en.trim().isEmpty() || !seen.add(en)) continue;
            String e = escape(en);
            b.append("\n# ").append(e).append("\n").append(key(en)).append(" = ").append(e).append("\n");
        }
        return b.toString();
    }

    /** 1.9.2: first line of the en.txt Parekoy writes; a file without it is someone's own. */
    public static final String ENGLISH_MARK = "# Parekoy English (built in)";
    public static final String ENGLISH = "en.txt";

    /**
     * 1.9.2: every text the app and the bot can show, in English, as key = text lines: the whole
     * English set in one file for translators (template.txt has the same keys with notes).
     */
    public static String english(String version, Map<String, String> appStrings) {
        loadEnglish();
        StringBuilder b = new StringBuilder();
        b.append(ENGLISH_MARK).append(", every text in Parekoy ").append(version).append("\n")
         .append("# Parekoy writes this file again when it starts and after each update; changes made here are lost.\n")
         .append("# To translate, copy template.txt (or this file) to a new name such as id.txt and follow the\n")
         .append("# steps at the top of template.txt. English is built in, so this file isn't a language to pick.\n")
         .append("\nlanguage.name = English\nlanguage.direction = ltr\n\n");
        if (appStrings != null && !appStrings.isEmpty()) {
            List<String> keys = new ArrayList<>(appStrings.keySet());
            java.util.Collections.sort(keys);
            for (String k : keys) b.append("app.").append(k).append(" = ").append(escape(appStrings.get(k))).append("\n");
            b.append("\n");
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String en : enLines) {
            if (en.trim().isEmpty() || !seen.add(en)) continue;
            b.append(key(en)).append(" = ").append(escape(en)).append("\n");
        }
        return b.toString();
    }

    /** 1.9.2: true when en.txt in the folder may be written: missing, or one Parekoy wrote. */
    static boolean englishIsOurs(java.io.File f) {
        if (!f.exists()) return true;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(f), StandardCharsets.UTF_8))) {
            String first = r.readLine();
            if (first != null && first.startsWith("\uFEFF")) first = first.substring(1);
            return first != null && first.startsWith(ENGLISH_MARK);
        } catch (Exception e) {
            return false;
        }
    }

    /** Writes the template (and a short README) into the folder when they are missing or out of date. */
    public static void writeTemplate(java.io.File d, String version, Map<String, String> appStrings) {
        if (d == null) return;
        try {
            if (!d.isDirectory() && !d.mkdirs()) return;
            writeIfChanged(new java.io.File(d, TEMPLATE), template(version, appStrings));
            java.io.File en = new java.io.File(d, ENGLISH);
            if (englishIsOurs(en)) writeIfChanged(en, english(version, appStrings));
            writeIfChanged(new java.io.File(d, README),
                    "Parekoy language folder\n\n"
                    + "Parekoy has English built in. Put translation files in this folder, one per language,\n"
                    + "named after the language: fa.txt, es.txt, fil.txt and so on.\n"
                    + "To make one, copy template.txt, rename the copy, and follow the steps at the top of it.\n"
                    + "en.txt has every English text in one file, written again by Parekoy after each update.\n"
                    + "Then pick the language in Parekoy: More options, Language (the app), and Edit server,\n"
                    + "Bot language, or the cl command (the bot).\n"
                    + "Anything a file doesn't translate is shown in English.\n");
        } catch (Exception ignored) { }
    }

    static void writeIfChanged(java.io.File f, String text) throws java.io.IOException {
        byte[] want = text.getBytes(StandardCharsets.UTF_8);
        if (f.isFile() && f.length() == want.length) {
            byte[] have = Compat.readAllBytes(f); // 2.6: java.nio.file is not on Android 7
            if (java.util.Arrays.equals(have, want)) return;
        }
        java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
        try (java.io.OutputStream o = new java.io.FileOutputStream(tmp)) { o.write(want); }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
    }


    static final class Tpl {
        final String en;
        final Pattern re;        // null when the line has no {n}
        final int[] order;       // group i -> placeholder number
        final int literal;       // letters outside placeholders: the more, the better the match
        Tpl(String en) {
            this.en = en;
            Matcher m = PH.matcher(en);
            StringBuilder r = new StringBuilder("^");
            List<Integer> ord = new ArrayList<>();
            int last = 0, lit = 0;
            while (m.find()) {
                String part = en.substring(last, m.start());
                lit += letters(part);
                r.append(Pattern.quote(part)).append("(.+?)");
                ord.add(Integer.parseInt(m.group(1)));
                last = m.end();
            }
            String tail = en.substring(last);
            lit += letters(tail);
            r.append(Pattern.quote(tail)).append("$");
            this.literal = lit;
            this.order = new int[ord.size()];
            for (int i = 0; i < ord.size(); i++) order[i] = ord.get(i);
            this.re = ord.isEmpty() ? null : Pattern.compile(r.toString(), Pattern.DOTALL);
        }
    }

    static final Pattern PH = Pattern.compile("\\{(\\d+)\\}");

    static int letters(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++;
        return n;
    }

    private static volatile List<String> enLines;
    private static volatile Map<String, Integer> exact;     // template without {n} -> line
    private static volatile Map<String, List<Integer>> byStart;  // first 2 chars -> templates with {n}
    private static volatile List<Integer> startsWithPh;
    private static volatile List<Tpl> tpls;

    static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
            } else b.append(c);
        }
        return b.toString();
    }

    static List<String> readLines(String name) {
        List<String> out = new ArrayList<>();
        try (InputStream in = I18n.class.getResourceAsStream("/com/parekoy/bot/i18n/" + name)) {
            if (in == null) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String l;
            while ((l = br.readLine()) != null) out.add(unescape(l));
        } catch (Exception e) {
            return null;
        }
        return out;
    }

    private static synchronized void loadEnglish() {
        if (enLines != null) return;
        List<String> en = readLines("en.txt");
        if (en == null) en = new ArrayList<>();
        Map<String, Integer> ex = new HashMap<>();
        Map<String, List<Integer>> bs = new HashMap<>();
        List<Integer> ph = new ArrayList<>();
        List<Tpl> t = new ArrayList<>(en.size());
        for (int i = 0; i < en.size(); i++) {
            Tpl p = new Tpl(en.get(i));
            t.add(p);
            if (p.re == null) { ex.put(p.en, i); continue; }
            if (p.en.startsWith("{")) { ph.add(i); continue; }
            String k = p.en.length() >= 2 && p.en.charAt(1) != '{' ? p.en.substring(0, 2) : p.en.substring(0, 1);
            List<Integer> l = bs.get(k);
            if (l == null) bs.put(k, l = new ArrayList<>());
            l.add(i);
        }
        tpls = t;
        exact = ex;
        byStart = bs;
        startsWithPh = ph;
        enLines = en;
    }

    /** The translated bot/code-built lines of a language, aligned with en.txt (null = English). */
    static String[] table(String code) {
        Lang l = lang(code);
        if (l == null) return null;
        String[] t = l.table;
        if (t != null) return t;
        loadEnglish();
        t = new String[enLines.size()];
        for (int i = 0; i < t.length; i++) {
            String en = enLines.get(i);
            String v = l.entries.get(key(en));
            // the same {n} placeholders as the English, else English
            if (v != null && braces(en).equals(braces(v))) t[i] = v;
        }
        l.table = t;
        return t;
    }

    static int size() { loadEnglish(); return enLines.size(); }

    // ------------------------------------------------------------------ translating

    /** A whole message (any number of lines) in language code. English, "" or null: unchanged. */
    public static String tr(String text, String code) { return tr(text, code, true); }

    /** marks: add direction marks for right-to-left languages (TeamTalk chat has no layout direction;
     *  app screens do, so they pass false). */
    public static String tr(String text, String code, boolean marks) {
        if (text == null) return null;
        if (text.startsWith(RAW)) return text.substring(RAW.length());
        if (code == null || code.isEmpty() || "en".equals(code)) return text.replace(RAW, "");
        if (text.indexOf(RAW) >= 0) {
            // RAW in the middle ("Lyrics for X:\n" + RAW + lyrics): translate the part before it
            int k = text.indexOf(RAW);
            return tr(text.substring(0, k), code, marks) + text.substring(k + RAW.length()).replace(RAW, "");
        }
        String[] t = table(code);
        if (t == null) return text.replace(RAW, "");
        boolean rtl = marks && rtl(code);
        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) out.append('\n');
            String l = lines[i];
            String r = line(l, t, rtl, 0);
            out.append(r == null ? l : r);
        }
        return out.toString();
    }

    /**
     * 1.9.2: an English template with {0}, {1} placeholders, in that language: the file's line
     * for the template's key with the values put in, else the English with the values. A line
     * whose placeholders aren't the English's is not used. A value that is itself a whole known
     * line (a channel name, a reason) is translated too.
     */
    public static String fmt(String code, String template, Object... args) {
        String target = template;
        Lang l = lang(code);
        boolean rtl = false;
        if (l != null) {
            String v = l.entries.get(key(template));
            if (v != null && !v.trim().isEmpty() && sameFormat(template, v)) { target = v; rtl = rtl(code); }
        }
        String[] t = l == null ? null : table(code);
        StringBuilder r = new StringBuilder(target.length() + 32);
        if (rtl) r.append(RLM);
        Matcher m = PH.matcher(target);
        int last = 0;
        while (m.find()) {
            r.append(target, last, m.start());
            int n = Integer.parseInt(m.group(1));
            String v = args != null && n < args.length && args[n] != null ? String.valueOf(args[n]) : "";
            if (t != null) {
                loadEnglish();
                String sv = sub(v, t);
                if (sv != null) v = sv;
            }
            r.append(v);
            if (rtl && hasLtr(v)) r.append(RLM);
            last = m.end();
        }
        r.append(target.substring(last));
        return r.toString();
    }

    /** One line, or null when it isn't a line the bot knows (or has no translation). */
    static String line(String l, String[] t, boolean rtl, int depth) {
        if (l.isEmpty() || letters(l) == 0) return null;
        String core = l;
        // a leading space or two is kept as it is (indented help lines)
        int lead = 0;
        while (lead < core.length() && core.charAt(lead) == ' ') lead++;
        String pre = core.substring(0, lead);
        core = core.substring(lead);
        Integer ex = exact.get(core);
        if (ex != null) {
            String s = t[ex];
            return s == null ? null : pre + (rtl ? RLM + s : s);
        }
        Tpl best = null;
        Matcher bestM = null;
        int bestIdx = -1;
        List<Integer> cands = new ArrayList<>();
        if (core.length() >= 2) {
            List<Integer> a = byStart.get(core.substring(0, 2));
            if (a != null) cands.addAll(a);
        }
        List<Integer> b = byStart.get(core.substring(0, 1));
        if (b != null) cands.addAll(b);
        cands.addAll(startsWithPh);
        for (int i : cands) {
            Tpl p = tpls.get(i);
            if (t[i] == null) continue;
            if (best != null && p.literal <= best.literal) continue;
            // a template that is mostly placeholders could match anything (an AI answer): skip
            if (p.literal < 6) continue;
            Matcher m = p.re.matcher(core);
            if (m.matches()) { best = p; bestM = m; bestIdx = i; }
        }
        if (best == null) return null;
        String[] vals = new String[best.order.length + 8];
        for (int g = 0; g < best.order.length; g++) {
            int n = best.order[g];
            if (n >= vals.length) vals = java.util.Arrays.copyOf(vals, n + 1);
            String v = bestM.group(g + 1);
            // a part that is itself a whole bot message (a reason, an error) is translated too
            if (depth == 0 && letters(v) >= 8) {
                String sub = sub(v, t);
                if (sub != null) v = sub;
            }
            vals[n] = v;
        }
        String target = t[bestIdx];
        StringBuilder r = new StringBuilder(pre);
        if (rtl) r.append(RLM);
        Matcher m = PH.matcher(target);
        int last = 0;
        while (m.find()) {
            r.append(target, last, m.start());
            int n = Integer.parseInt(m.group(1));
            String v = n < vals.length && vals[n] != null ? vals[n] : "";
            r.append(v);
            // keeps a Latin song title or command from pulling the punctuation after it to the left
            if (rtl && hasLtr(v)) r.append(RLM);
            last = m.end();
        }
        r.append(target.substring(last));
        return r.toString();
    }

    /** Only exact lines and well-anchored templates count for a part inside another message. */
    private static String sub(String v, String[] t) {
        Integer ex = exact.get(v);
        if (ex != null) return t[ex];
        return null;
    }

    static boolean hasLtr(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                byte d = Character.getDirectionality(c);
                if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return true;
            }
        }
        return false;
    }
}
