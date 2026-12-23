package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.4: ah / ahangify, Ahangify (ahangify.com) with the user's account.
 *
 * How the site works (read from its own pages and app.js, November 2026):
 *  - Search is open to everyone: GET /app-api/search?value=... gives tracks (id, title, performer,
 *    duration).
 *  - The full song is GET /app-api/tracks/{id}/file, which answers {"file": url} only when signed
 *    in; without an account it's 401 "Unauthenticated." Ahangify itself is free: there's no
 *    subscription on the site, only an account.
 *  - Signing in is Laravel's login form: GET /login gives a _token and cookies, then POST /login
 *    with username (or email), password and remember=1. A wrong login goes back to /login with
 *    "These credentials do not match our records." The account stays signed in by cookies
 *    (the session cookie and Laravel's long-lived remember_web cookie). Telegram, Google and Apple
 *    sign-ins are done in a browser; such accounts need a password set on the site first.
 *  - Songs are on cloud.ahangify.com.
 *  1.7 (the "song isn't on Ahangify any more" bug, read again from app.js):
 *  - The site's player asks GET /app-api/tracks/{id}/file?url=<the track's url>, where url is the
 *    track's own file path from its details (GET /app-api/tracks/{id}, "url": "tracks/<id>/0/x.mp3",
 *    with "file_status": 1). 1.4 left out ?url=, and Ahangify answers that with 404.
 *  - A track with no url yet is saved first: POST /app-api/tracks/{id}/file gives {"url"} or starts
 *    the work; then /app-api/tracks/details?ids[]=<id>&no_relation=1 is asked every 5 seconds until
 *    it has a url (file_status -1 means Ahangify has no file for it).
 *  - Results with a number for an id (type "_audio") aren't songs on Ahangify yet, only files it
 *    can fetch: POST /app-api/audios/{id} gives {"audio": the new track}, or GET /app-api/audios/{id}
 *    is asked every 5 seconds until it does ("status" below 0 means it failed).
 *  1.8.1 (the tester's 404 with a real account, "has no file for this song"):
 *  - The site's player takes a track's url from GET /app-api/tracks/details?ids[]=<id> (signed-in
 *    only), not from the public GET /app-api/tracks/{id} that 1.7 used. It asks for the file with
 *    that url, and only asks Ahangify to save the file (POST .../file) when the track has no url;
 *    the site treats a 403 or 404 there as "no file". 1.7 answered a 404 for the file by asking to
 *    save it, which a song that already has a file answers with 404 too. Now the url comes from the
 *    same details the player uses, a 404 for the file fetches the details again and retries with the
 *    newest url, and only then asks to save it.
 *  - Every request sends the X-JS-APP-VERSION header the site's own code sends (2.10.14 now). When
 *    Ahangify answers 418 ("Ahangify has been updated"), the new number is read from its app.js and
 *    the request is sent again.
 *  - A number id (type "_audio") often turns into a song that was already in the results; prepared
 *    ids are remembered, so the "try another copy" fallback doesn't try the same file twice.
 *  - Each request goes in ahangify_debug.log in the Parekoy folder: method, path, status and the
 *    start of the answer, with cookies, tokens and signed links masked.
 * The cookies are saved on the phone (AhangifyStore) and refreshed from every answer. When the
 * site says the sign-in has run out, it signs in again once with the saved username and password.
 */
public final class Ahangify {

    public static final String SITE = "https://ahangify.com";
    static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";
    private static final Pattern SONG = Pattern.compile("^https?://(?:www\\.)?ahangify\\.com/songs/([0-9a-fA-F]{16,32}|[0-9]{1,12})\\b.*", Pattern.CASE_INSENSITIVE);

    /** What's saved: the username (or email), the password, and the cookies. */
    public static final class Account {
        public String user = "", pass = "", name = "";
        public final Map<String, String> cookies = new LinkedHashMap<>();
        public boolean signedIn() { return !cookies.isEmpty(); }
    }

    /** One search result. */
    public static final class Result {
        public String id, title, performer;
        public int duration;
        /** 1.7: not a song on Ahangify yet (a number id, type "_audio"); Ahangify prepares it first. */
        public boolean audio;
        public String url() { return SITE + "/songs/" + id; }
        public String display() { return performer == null || performer.isEmpty() ? title : performer + " - " + title; }
    }

    private static volatile Account account = new Account();
    /** Called after the cookies or the login change, to save them on the phone. */
    public static volatile java.util.function.Consumer<Account> saver = a -> { };

    private Ahangify() { }

    public static Account account() { return account; }

    public static void setAccount(Account a) { account = a == null ? new Account() : a; }

    public static boolean signedIn() { return account.signedIn(); }

    /** The Ahangify song id in an ahangify.com/songs/... link, or null. */
    public static String songId(String q) {
        if (q == null) return null;
        Matcher m = SONG.matcher(q.trim());
        return m.matches() ? m.group(1) : null;
    }

    // ------------------------------------------------------------------ sign in and out

    /** Signs in with a username (or email) and password. Returns the account name on success;
     *  throws with the site's own reason otherwise. Saves the login on success. */
    public static synchronized String signIn(String user, String pass) throws Exception {
        if (user == null || user.trim().isEmpty() || pass == null || pass.isEmpty())
            throw new Exception("enter the Ahangify username (or email) and password");
        Account a = new Account();
        a.user = user.trim();
        a.pass = pass;
        Resp page = req("GET", SITE + "/login", null, a, false);
        Matcher m = Pattern.compile("name=\"_token\" value=\"([^\"]+)\"").matcher(page.body);
        if (!m.find()) throw new Exception("Ahangify's sign-in page has changed (no form found)");
        String form = "_token=" + enc(m.group(1)) + "&url=" + enc(SITE) + "&username=" + enc(a.user)
                + "&password=" + enc(a.pass) + "&remember=1";
        Resp r = req("POST", SITE + "/login", form, a, false);
        String loc = r.location == null ? "" : r.location;
        if (r.code == 419) throw new Exception("Ahangify refused the sign-in (page expired); try again");
        if (r.code == 429) throw new Exception("too many sign-in tries; wait a minute and try again");
        if (loc.replaceAll("/+$", "").endsWith("/login") || r.code == 200 || r.code == 422) {
            // the error is shown on the login page it sends us back to
            Resp back = req("GET", SITE + "/login", null, a, false);
            String why = firstMatch(back.body, ">\\s*([^<>]*(?:credentials|Too many login attempts|incorrect|not match)[^<>]*)<");
            throw new Exception(why != null ? "Ahangify says: " + why.trim() : "Ahangify didn't accept that username and password");
        }
        String name = profileName(a);
        if (name == null) throw new Exception("signed in, but Ahangify still says the account isn't signed in");
        a.name = name;
        account = a;
        saver.accept(a);
        return name;
    }

    /** Uses cookies from a cookies.txt (for accounts made with Telegram, Google or Apple). */
    public static synchronized String useCookies(Map<String, String> cookies) throws Exception {
        Account a = new Account();
        a.cookies.putAll(cookies);
        String name = profileName(a);
        if (name == null) throw new Exception("those cookies aren't signed in to Ahangify (sign in on ahangify.com in the browser, then export cookies.txt again)");
        a.name = name;
        account = a;
        saver.accept(a);
        return name;
    }

    /** Sign out: tells the site, then forgets the login on the phone. */
    public static synchronized void signOut() {
        Account a = account;
        try { if (a.signedIn()) req("GET", SITE + "/logout", null, a, false); } catch (Exception ignored) { }
        account = new Account();
        saver.accept(account);
    }

    /** The account's name if these cookies are signed in, else null. */
    static String profileName(Account a) throws Exception {
        Resp r = req("GET", SITE + "/app-api/profile", null, a, true);
        if (r.code == 401 || r.code == 419) return null;
        if (r.code != 200) throw new Exception("Ahangify answered " + r.code);
        Object o;
        try { o = Json.parse(r.body); } catch (Exception e) { return null; }
        if (!(o instanceof Map)) return null;
        Map<?, ?> m = (Map<?, ?>) o;
        Object u = m.get("user") instanceof Map ? m.get("user") : m;
        Map<?, ?> um = (Map<?, ?>) u;
        for (String k : new String[]{"username", "name", "email", "id"}) {
            Object v = um.get(k);
            if (v != null && !String.valueOf(v).isEmpty()) return String.valueOf(v);
        }
        return "your account";
    }

    // ------------------------------------------------------------------ search and play

    public static List<Result> search(String words) throws Exception {
        Resp r = reqNet("GET", SITE + "/app-api/search?value=" + enc(words), null, account);
        if (r.code != 200) throw new Exception(why(r.code, "Ahangify search"));
        Object o = Json.parse(r.body);
        List<Result> out = new ArrayList<>();
        if (!(o instanceof Map)) return out;
        Object tracks = ((Map<?, ?>) o).get("tracks");
        if (!(tracks instanceof List)) return out;
        for (Object t : (List<?>) tracks) {
            if (!(t instanceof Map)) continue;
            Map<?, ?> m = (Map<?, ?>) t;
            Result x = new Result();
            x.id = str(m.get("id"));
            x.title = str(m.get("title"));
            x.performer = str(m.get("performer"));
            Object d = m.get("duration");
            x.duration = d instanceof Number ? ((Number) d).intValue() : 0;
            if (x.id.isEmpty() || x.title.isEmpty()) continue;
            x.audio = x.id.matches("[0-9]{1,12}") || "_audio".equals(str(m.get("type")));
            if (m.get("searchable") instanceof Boolean && !((Boolean) m.get("searchable"))) continue;
            out.add(x);
        }
        return out;
    }

    /** The full song for an ahangify.com/songs/<id> link. Needs the account. */
    public static Track resolve(Platform pf, String link) throws Exception {
        return resolve(pf, link, null);
    }

    /** 1.8.1: number ids already turned into songs (number id to song id), and the song id each
     *  link really played or tried last (so the fallback can skip the same file). */
    static final Map<String, String> prepared = new java.util.concurrent.ConcurrentHashMap<>();
    static final Map<String, String> lastTried = new java.util.concurrent.ConcurrentHashMap<>();

    /** The song id a result turns into, when known (its own id for a song). */
    public static String knownSongId(String id) {
        if (id == null) return null;
        String p = prepared.get(id);
        return p != null ? p : (id.matches("[0-9]{1,12}") ? null : id);
    }

    /** 1.8.1: skip holds the song ids already tried for this search; a copy that turns out to be one
     *  of them fails at once with SAME_FILE instead of trying the same file again. */
    public static final String SAME_FILE = "this copy is the same file as one already tried";

    public static Track resolve(Platform pf, String link, java.util.Set<String> skip) throws Exception {
        String id = songId(link);
        if (id == null) throw new Exception("not an Ahangify song link");
        if (!signedIn()) throw new Exception(NEED_ACCOUNT);
        long t0 = System.currentTimeMillis();
        Track t = new Track();
        t.userAgent = UA;
        t.webpageUrl = link;
        t.query = link;
        t.source = "Ahangify";
        // 1.7: a number id isn't a song on Ahangify yet; ask Ahangify to prepare it, as its site does
        if (id.matches("[0-9]{1,12}")) {
            String num = id;
            String real = prepared.get(id);
            if (real == null) {
                real = prepareAudio(pf, id);
                prepared.put(id, real);
            }
            if (pf != null) pf.log("Ahangify: file " + id + " is now song " + real);
            id = real;
            lastTried.put(num, id);
            if (skip != null && skip.contains(id)) throw new Exception(SAME_FILE);
        }
        lastTried.put(songId(link), id);
        Map<?, ?> info = details(id);
        if (info != null) {
            String title = str(info.get("title")), perf = str(info.get("performer"));
            if (!title.isEmpty()) t.title = perf.isEmpty() ? title : perf + " - " + title;
            if (info.get("duration") instanceof Number) t.duration = ((Number) info.get("duration")).doubleValue();
        }
        t.streamUrl = fileUrl(pf, id, info);
        if (t.title == null || t.title.isEmpty()) t.title = "Ahangify song";
        t.lookupMs = System.currentTimeMillis() - t0;
        t.resolvedAt = System.currentTimeMillis();
        return t;
    }

    public static final String NEED_ACCOUNT = "Ahangify needs an account for full songs. Add one on the phone in More options, Ahangify account.";

    /** Seconds to wait for Ahangify to prepare a file (the site waits 60 to 120). Lower in the tests. */
    public static volatile int prepareWaitS = 90, pollS = 5;

    /** The song's details (title, performer, duration, url, file_status, market), or null.
     *  1.8.1: url and file_status come from the signed-in details the site's player uses. */
    static Map<?, ?> details(String id) {
        Map<?, ?> pub = publicDetails(id), pl = playerDetails(id);
        if (pl == null) return pub;
        if (pub == null) return pl;
        Map<Object, Object> m = new LinkedHashMap<>(pub);
        for (String k : new String[]{"url", "file_status", "market", "searchable"})
            if (pl.containsKey(k)) m.put(k, pl.get(k));
        if (!str(pub.get("url")).equals(str(pl.get("url"))))
            debugNote("details of " + id + ": the player's url differs from the public one (" + str(pub.get("url")) + " vs " + str(pl.get("url")) + "); using the player's");
        return m;
    }

    /** GET /app-api/tracks/details?ids[]=<id>: what the site's player reads (signed-in only). */
    static Map<?, ?> playerDetails(String id) {
        try {
            Resp d = reqNet("GET", SITE + "/app-api/tracks/details?ids%5B%5D=" + enc(id), null, account);
            if (d.code != 200) return null;
            Object a = safeJson(d.body);
            if (a instanceof List) {
                for (Object o : (List<?>) a)
                    if (o instanceof Map && id.equals(str(((Map<?, ?>) o).get("id")))) return (Map<?, ?>) o;
                if (!((List<?>) a).isEmpty() && ((List<?>) a).get(0) instanceof Map) return (Map<?, ?>) ((List<?>) a).get(0);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    static Map<?, ?> publicDetails(String id) {
        try {
            Resp d = reqNet("GET", SITE + "/app-api/tracks/" + id, null, account);
            if (d.code != 200) return null;
            Object o = Json.parse(d.body);
            Map<?, ?> m = o instanceof Map ? (Map<?, ?>) o : null;
            if (m != null && m.get("track") instanceof Map) m = (Map<?, ?>) m.get("track");
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The signed link to the full song, the way Ahangify's own player gets it (1.7):
     * GET /app-api/tracks/{id}/file?url=<the track's url>. A track with no url yet is saved
     * first (POST /app-api/tracks/{id}/file, then its details until the url is there).
     * On "Unauthenticated" it signs in again once with the saved login.
     */
    static String fileUrl(Platform pf, String id, Map<?, ?> info) throws Exception {
        String path = info == null ? "" : str(info.get("url"));
        String fs = info == null ? "" : str(info.get("file_status"));
        boolean irOnly = info != null && info.get("market") instanceof Map
                && Boolean.TRUE.equals(((Map<?, ?>) info.get("market")).get("ir_only"));
        if (path.isEmpty() && fs.startsWith("-"))
            throw new Exception("Ahangify has no file for this copy of the song (Ahangify marks it as unavailable)");
        boolean saved = false, signedAgain = false, refreshed = false;
        for (int attempt = 0; attempt < 6; attempt++) {
            if (path.isEmpty() && !saved) {
                path = saveFile(pf, id);
                saved = true;
            }
            String url = SITE + "/app-api/tracks/" + id + "/file" + (path.isEmpty() ? "" : "?url=" + enc(path));
            Resp r = reqNet("GET", url, null, account);
            if (r.code == 200) {
                Object o = safeJson(r.body);
                String f = o instanceof Map ? str(((Map<?, ?>) o).get("file")) : "";
                if (f.isEmpty() || !f.startsWith("http")) throw new Exception("Ahangify answered, but gave no file link for this song");
                checkFile(pf, f);
                return f;
            }
            if (r.code == 401 || r.code == 419) {
                if (signedAgain) throw new Exception("Ahangify still says the account isn't signed in. Sign in again on the phone in More options, Ahangify account.");
                reSignIn(pf);
                signedAgain = true;
                continue;
            }
            if (r.code == 404 && !refreshed) {
                // 1.8.1: the url may be old; read it again from the details the site's player uses
                refreshed = true;
                Map<?, ?> d = playerDetails(id);
                String p2 = d == null ? "" : str(d.get("url"));
                if (pf != null) pf.log("Ahangify: file of " + id + " answered 404; the player's details give url " + (p2.isEmpty() ? "(none)" : p2));
                if (d != null && p2.isEmpty() && str(d.get("file_status")).startsWith("-"))
                    throw new Exception("Ahangify has no file for this copy of the song (Ahangify marks it as unavailable)");
                if (!p2.isEmpty() && !p2.equals(path)) { path = p2; continue; }
                if (d != null && p2.isEmpty() && !saved) { path = ""; continue; } // no url: save it, as the site does
            }
            if (r.code == 404 && !saved) {
                // last try: ask Ahangify to save the song's file again
                saved = true;
                String p3 = "";
                try { p3 = saveFile(pf, id); } catch (Exception e) { if (pf != null) pf.log("Ahangify: asking to prepare " + id + " again: " + e.getMessage()); }
                if (!p3.isEmpty() && !p3.equals(path)) { path = p3; continue; }
            }
            if (pf != null) pf.log("Ahangify: " + url + " answered " + r.code + " " + shortBody(r.body));
            if (r.code == 403 && irOnly) throw new Exception("Ahangify only plays this song for listeners in Iran (403)");
            if (r.code == 403) throw new Exception("Ahangify refused the file for this copy of the song (403)");
            if (r.code == 404) throw new Exception("Ahangify couldn't find the file for this copy of the song (404)");
            throw new Exception(why(r.code, "Ahangify"));
        }
        throw new Exception("Ahangify didn't give the file for this song");
    }

    /** POST /app-api/tracks/{id}/file: asks Ahangify to save the song's file. Returns its url
     *  (empty when Ahangify gave none). Waits for it like the site does. */
    static String saveFile(Platform pf, String id) throws Exception {
        Resp r = reqNet("POST", SITE + "/app-api/tracks/" + id + "/file", "", account);
        if (r.code == 401 || r.code == 419) { reSignIn(pf); r = reqNet("POST", SITE + "/app-api/tracks/" + id + "/file", "", account); }
        if (r.code == 403 || r.code == 404) throw new Exception("Ahangify has no file for this copy of the song (it answered " + r.code + " when asked to prepare it)");
        if (r.code == 429) throw new Exception("Ahangify says too many songs were asked for at once; wait a minute and try again (429)");
        if (r.code / 100 != 2) throw new Exception(why(r.code, "Ahangify"));
        Object o = safeJson(r.body);
        String u = o instanceof Map ? str(((Map<?, ?>) o).get("url")) : "";
        if (!u.isEmpty()) return u;
        if (pf != null) pf.log("Ahangify: preparing the file of " + id);
        long end = System.currentTimeMillis() + prepareWaitS * 1000L;
        while (System.currentTimeMillis() < end) {
            Thread.sleep(pollS * 1000L);
            Resp d = reqNet("GET", SITE + "/app-api/tracks/details?ids%5B%5D=" + enc(id) + "&no_relation=1", null, account);
            if (d.code != 200) continue;
            Object a = safeJson(d.body);
            Object first = a instanceof List && !((List<?>) a).isEmpty() ? ((List<?>) a).get(0) : null;
            if (!(first instanceof Map)) continue;
            String url = str(((Map<?, ?>) first).get("url"));
            if (!url.isEmpty()) return url;
            if (str(((Map<?, ?>) first).get("file_status")).startsWith("-"))
                throw new Exception("Ahangify tried to prepare this song, but has no file for it");
        }
        throw new Exception("Ahangify took too long to prepare this song; try again in a minute");
    }

    /** POST /app-api/audios/{id}: a number id (type "_audio") becomes a song on Ahangify first.
     *  Returns the new song's id. */
    static String prepareAudio(Platform pf, String id) throws Exception {
        Resp r = reqNet("POST", SITE + "/app-api/audios/" + id, "", account);
        if (r.code == 401 || r.code == 419) { reSignIn(pf); r = reqNet("POST", SITE + "/app-api/audios/" + id, "", account); }
        if (r.code == 404) throw new Exception("Ahangify can't prepare this copy of the song (404)");
        if (r.code == 429) throw new Exception("Ahangify is already preparing another song for this account; wait a minute and try again (429)");
        if (r.code / 100 != 2) throw new Exception(why(r.code, "Ahangify"));
        String got = audioId(safeJson(r.body));
        if (got != null) return got;
        if (pf != null) pf.log("Ahangify: preparing file " + id + " (this can take a while)");
        long end = System.currentTimeMillis() + prepareWaitS * 1000L;
        while (System.currentTimeMillis() < end) {
            Thread.sleep(pollS * 1000L);
            Resp d = reqNet("GET", SITE + "/app-api/audios/" + id, null, account);
            if (d.code == 404) throw new Exception("Ahangify can't prepare this copy of the song (404)");
            if (d.code != 200) continue;
            Object o = safeJson(d.body);
            got = audioId(o);
            if (got != null) return got;
            if (o instanceof Map && str(((Map<?, ?>) o).get("status")).startsWith("-"))
                throw new Exception("Ahangify tried to prepare this copy of the song and failed");
        }
        throw new Exception("Ahangify took too long to prepare this song; try again in a minute");
    }

    private static String audioId(Object o) {
        Object a = o instanceof Map ? ((Map<?, ?>) o).get("audio") : null;
        if (!(a instanceof Map)) return null;
        String id = str(((Map<?, ?>) a).get("id"));
        return id.isEmpty() ? null : id;
    }

    /** A quick look at the file link (its first bytes), so a refused file says why instead of
     *  failing later inside the player. Network trouble here is only logged. */
    static void checkFile(Platform pf, String f) throws Exception {
        if (base != null && !f.startsWith("http")) return;
        int code;
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(f).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Range", "bytes=0-1");
            code = c.getResponseCode();
            c.disconnect();
        } catch (Exception e) {
            if (pf != null) pf.log("Ahangify: couldn't check the file link: " + e);
            return;
        }
        if (code == 403) throw new Exception("Ahangify's file server refused the song's file (403); it may only send files to Iran");
        if (code == 404 || code == 410) throw new Exception("Ahangify gave a file link that doesn't work any more (" + code + ")");
        if (code >= 400 && pf != null) pf.log("Ahangify: the file link answered " + code);
    }

    private static void reSignIn(Platform pf) throws Exception {
        Account a = account;
        if (a.user.isEmpty() || a.pass.isEmpty())
            throw new Exception("the Ahangify sign-in has run out. Sign in again on the phone in More options, Ahangify account.");
        if (pf != null) pf.log("Ahangify: the sign-in ran out; signing in again");
        try { signIn(a.user, a.pass); } catch (Exception e) {
            throw new Exception("the Ahangify sign-in ran out and signing in again failed: " + e.getMessage());
        }
    }

    /** What an error code means, in plain words. */
    static String why(int code, String who) {
        if (code == 429) return who + " says too many requests; wait a minute and try again (429)";
        if (code == 403) return who + " refused this (403); it may only work from Iran, or not for this account";
        if (code == 451) return who + " blocks this from the bot's country (451)";
        if (code >= 500) return who + "'s server had a problem (" + code + "); try again later";
        return who + " answered " + code;
    }

    /** req() with network trouble said honestly. */
    static Resp reqNet(String method, String url, String form, Account a) throws Exception {
        try {
            Resp r = req(method, url, form, a, true);
            if (r.code == 418) throw new Exception("Ahangify says it has been updated and the bot can't keep up with the change yet (418)");
            return r;
        } catch (java.net.SocketTimeoutException e) {
            throw new Exception("Ahangify couldn't be reached (no answer in time; it may be slow or blocked from here)");
        } catch (java.net.UnknownHostException e) {
            throw new Exception("Ahangify couldn't be reached (the phone can't find ahangify.com; check the internet)");
        } catch (java.io.IOException e) {
            throw new Exception("Ahangify couldn't be reached (" + e.getMessage() + ")");
        }
    }

    private static Object safeJson(String b) {
        try { return Json.parse(b); } catch (Exception e) { return null; }
    }

    private static String shortBody(String b) {
        if (b == null) return "";
        b = b.replaceAll("\\s+", " ");
        return b.length() > 160 ? b.substring(0, 160) : b;
    }

    // ------------------------------------------------------------------ http with the cookies

    static final class Resp { int code; String body = ""; String location; }

    /** Overridable for the tests (a local stand-in for the site). */
    public static volatile String base = null;

    // ------------------------------------------------------------------ 1.8.1: the site's app version

    /** The X-JS-APP-VERSION the site's own code sends on every request. */
    static volatile String appVersion = "2.10.14";
    private static volatile long versionReadAt;

    /** Reads the version again from the site's app.js (after a 418). True when it changed. */
    static synchronized boolean refreshAppVersion() {
        if (System.currentTimeMillis() - versionReadAt < 60000) return false;
        versionReadAt = System.currentTimeMillis();
        try {
            Resp home = req0("GET", SITE + "/", null, new Account(), false);
            String js = firstMatch(home.body, "src=\"(/[A-Za-z0-9_/\\-]*app\\.js(?:\\?id=[0-9a-zA-Z]+)?)\"");
            if (js == null) js = "/appAssets/js/app.js";
            Resp app = req0("GET", SITE + js, null, new Account(), false);
            String v = firstMatch(app.body, "X-JS-APP-VERSION\"\\]\\s*=\\s*\"([^\"]+)\"");
            debugNote("app version on the site: " + v + " (was " + appVersion + ")");
            if (v == null || v.equals(appVersion)) return false;
            appVersion = v;
            return true;
        } catch (Exception e) {
            debugNote("couldn't read the site's app version: " + e);
            return false;
        }
    }

    // ------------------------------------------------------------------ 1.8.1: ahangify_debug.log

    /** The Parekoy folder; null (tests, or no folder) writes nothing. */
    public static volatile java.io.File debugDir;
    private static final Object DEBUG_LOCK = new Object();

    static void debugNote(String line) {
        java.io.File dir = debugDir;
        if (dir == null) return;
        synchronized (DEBUG_LOCK) {
            try {
                java.io.File f = new java.io.File(dir, "ahangify_debug.log");
                if (f.length() > 512 * 1024) {
                    java.io.File old = new java.io.File(dir, "ahangify_debug.old.log");
                    old.delete();
                    f.renameTo(old);
                }
                String ts = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new java.util.Date());
                try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(f, true), StandardCharsets.UTF_8)) {
                    w.write(ts + "  " + mask(line) + "\n");
                }
            } catch (Exception ignored) { }
        }
    }

    /** Cookies, tokens, passwords and signed links never go in the log. */
    static String mask(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ");
        // signed file links: keep the host and path, hide the signature
        t = t.replaceAll("(https?:\\\\?/\\\\?/[^\"'\\s?]+)\\?[^\"'\\s]*", "$1?***");
        t = t.replaceAll("(?i)(\"?(?:password|pass|_token|token|access_token|api_token|remember_token|xsrf[-_]token|cookie|session|signature|secret)\"?\\s*[:=]\\s*\"?)[^\"&;,\\s}]+", "$1***");
        t = t.replaceAll("eyJ[A-Za-z0-9_\\-+/=%]{16,}", "***");
        t = t.replaceAll("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}", "***@***");
        t = t.replaceAll("(?i)(\"(?:phone|mobile|email)\"\\s*:\\s*\")[^\"]*", "$1***");
        return t;
    }

    private static String cookieNames(Account a) {
        if (a.cookies.isEmpty()) return "no cookies";
        StringBuilder b = new StringBuilder();
        for (String k : a.cookies.keySet()) {
            if (b.length() > 0) b.append(",");
            b.append(k.startsWith("remember_web") ? "remember_web" : k);
        }
        return a.cookies.size() + " cookies: " + b;
    }

    private static void debugReq(String method, String url, Account a, int code, String body, long ms) {
        if (debugDir == null) return;
        String path = url.replace(SITE, "");
        if (base != null) path = path.replace(base, "");
        if (path.startsWith("/login") || path.startsWith("/logout")) path = path.replaceAll("\\?.*", "");
        String acct = a == account ? (a.signedIn() ? "account (" + cookieNames(a) + ")" : "no account") : "sign-in check (" + cookieNames(a) + ")";
        debugNote(method + " " + path + " -> " + (code == 0 ? "no answer" : String.valueOf(code)) + " in " + ms + " ms, " + acct
                + (body == null || body.isEmpty() ? "" : ": " + shortBody(body.startsWith("<") ? "(a web page)" : body)));
    }

    static Resp req(String method, String url, String form, Account a, boolean json) throws Exception {
        long t0 = System.currentTimeMillis();
        try {
            Resp r = req0(method, url, form, a, json);
            debugReq(method, url, a, r.code, json || r.code >= 400 ? r.body : "", System.currentTimeMillis() - t0);
            if (r.code == 418 && refreshAppVersion()) { // 1.8.1: Ahangify was updated; send it again with its new number
                t0 = System.currentTimeMillis();
                r = req0(method, url, form, a, json);
                debugReq(method, url, a, r.code, json || r.code >= 400 ? r.body : "", System.currentTimeMillis() - t0);
            }
            return r;
        } catch (Exception e) {
            debugReq(method, url, a, 0, e.toString(), System.currentTimeMillis() - t0);
            throw e;
        }
    }

    private static Resp req0(String method, String url, String form, Account a, boolean json) throws Exception {
        if (base != null) url = url.replace(SITE, base);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Referer", SITE + "/");
        c.setRequestProperty("X-JS-APP-VERSION", appVersion); // 1.8.1: the site's own code sends it
        if (json) {
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
        } else {
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml");
        }
        String ck = cookieHeader(a);
        if (!ck.isEmpty()) c.setRequestProperty("Cookie", ck);
        String xsrf = a.cookies.get("XSRF-TOKEN");
        if (xsrf != null && json) c.setRequestProperty("X-XSRF-TOKEN", java.net.URLDecoder.decode(xsrf, "UTF-8"));
        if (form != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setRequestProperty("Origin", SITE);
            try (OutputStream o = c.getOutputStream()) { o.write(form.getBytes(StandardCharsets.UTF_8)); }
        }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        r.location = c.getHeaderField("Location");
        boolean changed = false;
        Map<String, List<String>> h = c.getHeaderFields();
        for (Map.Entry<String, List<String>> e : h.entrySet()) {
            if (e.getKey() == null || !e.getKey().equalsIgnoreCase("Set-Cookie")) continue;
            for (String sc : e.getValue()) changed |= takeCookie(a, sc);
        }
        InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) {
            try (InputStream is = in) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) > 0 && b.size() < 4_000_000) b.write(buf, 0, n);
                r.body = b.toString("UTF-8");
            }
        }
        c.disconnect();
        // a signed-in account's cookies change on every answer (Laravel); keep the newest
        if (changed && a == account && a.signedIn()) saver.accept(a);
        return r;
    }

    private static boolean takeCookie(Account a, String sc) {
        String[] parts = sc.split(";");
        int eq = parts[0].indexOf('=');
        if (eq <= 0) return false;
        String name = parts[0].substring(0, eq).trim(), value = parts[0].substring(eq + 1).trim();
        boolean gone = value.isEmpty() || value.equalsIgnoreCase("deleted");
        for (String p : parts) {
            String pl = p.trim().toLowerCase(Locale.ROOT);
            if (pl.startsWith("max-age=") && pl.substring(8).trim().startsWith("-") || pl.equals("max-age=0")) gone = true;
            if (pl.startsWith("expires=") && pl.contains("1970")) gone = true;
        }
        if (gone) return a.cookies.remove(name) != null;
        String old = a.cookies.put(name, value);
        return !value.equals(old);
    }

    private static String cookieHeader(Account a) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : a.cookies.entrySet()) {
            if (b.length() > 0) b.append("; ");
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    /** Ahangify's cookies in a Netscape cookies.txt, or an empty map. */
    public static Map<String, String> cookiesFromTxt(String txt) {
        Map<String, String> m = new LinkedHashMap<>();
        if (txt == null) return m;
        for (String line : txt.split("\r?\n")) {
            String l = line.startsWith("#HttpOnly_") ? line.substring(10) : line;
            if (l.startsWith("#") || l.trim().isEmpty()) continue;
            String[] f = l.split("\t");
            if (f.length < 7) continue;
            String dom = f[0].toLowerCase(Locale.ROOT);
            if (dom.startsWith(".")) dom = dom.substring(1);
            if (dom.equals("ahangify.com") || dom.endsWith(".ahangify.com")) m.put(f[5], f[6]);
        }
        return m;
    }

    private static String firstMatch(String s, String re) {
        Matcher m = Pattern.compile(re, Pattern.CASE_INSENSITIVE).matcher(s == null ? "" : s);
        return m.find() ? m.group(1) : null;
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }

    /** Saving: the cookies as "name=value" lines (the password is saved by the app, not here). */
    public static String cookiesToText(Account a) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : a.cookies.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        return b.toString();
    }

    public static void cookiesFromText(Account a, String s) {
        if (s == null) return;
        for (String l : s.split("\n")) {
            int eq = l.indexOf('=');
            if (eq > 0) a.cookies.put(l.substring(0, eq), l.substring(eq + 1));
        }
    }
}
