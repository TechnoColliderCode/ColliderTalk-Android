package com.parekoy.bot;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 0.9: the song a video is, by name, so autoplay doesn't play another upload of a song that
 * already played (its lyric video, audio upload, Topic track or a reupload). It follows the
 * Python 3.3 DJ master list (dj_song_parts / dj_track_keys): the title is folded, bracketed
 * notes, feat. credits and video words (official, lyrics, audio, 4K ...) are taken out, and the
 * song is remembered as "s:song name" and "w:the same words in any order". A song counts as
 * played when ANY key matches.
 *
 * Python's DJ list knows each DJ's artists; autoplay doesn't, so the uploader's channel name
 * stands in for the artist ("Ezra Band", "EzraBandVEVO", "Ezra Band - Topic").
 */
public final class SongKey {
    private SongKey() { }

    private static final Pattern BRACKETS = Pattern.compile("[(\\[{\u3010\u300c][^)\\]}\u3011\u300d]*[)\\]}\u3011\u300d]");
    private static final Pattern SPLIT = Pattern.compile("\\s+[-\u2013\u2014|~\u2022/]\\s+|\\s*[|\u2013\u2014~\u2022]\\s*|\\s+-|-\\s+|:\\s+");
    private static final Pattern FEAT = Pattern.compile("\\b(?:ft|feat|featuring)\\b\\.?.*$");
    // Python _DJ_NOISE_RE: words that describe a VIDEO, not the song.
    private static final Pattern NOISE = Pattern.compile(
            "(?<![a-z0-9])(?:official|music\\s+video|lyric\\s+video|lyrics?|audio|video|"
            + "visuali[sz]er|visuals|hd|hq|4k|8k|uhd|1080p|720p|remaster(?:ed)?|mv|m\\s+v|"
            + "explicit|letra|vevo|topic|with\\s+lyrics|w\\s+lyrics|"
            + "performance\\s+video|text\\s+performance\\s+film|official\\s+mv)(?![a-z0-9])");
    private static final Pattern YEAR = Pattern.compile("\\b(?:19|20)\\d\\d\\b");
    // Python _DJ_VERSION_WORDS: a part made only of these is a version note, not a name.
    private static final Set<String> VERSION = new java.util.HashSet<>(java.util.Arrays.asList(
            "official", "music", "video", "lyric", "lyrics", "audio", "visualizer", "visualiser",
            "hd", "hq", "4k", "8k", "uhd", "remaster", "remastered", "mv", "explicit", "clean",
            "letra", "version", "acoustic", "remix", "radio", "edit", "extended", "live",
            "stripped", "demo", "mono", "stereo", "unplugged", "session", "performance",
            "original", "vevo", "topic", "new", "full", "song", "with", "w", "film", "text",
            "visuals", "the", "and", "tagalog", "english", "ep", "single", "1080p", "720p"));
    private static final Set<String> CONNECTORS = new java.util.HashSet<>(java.util.Arrays.asList(
            "and", "x", "ft", "feat", "featuring", "with", "vs", "the"));

    /** Python _dj_fold: accents off, lower case, & as "and". */
    static String fold(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFKD);
        n = n.replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT).replace("&", " and ");
    }

    /** Python _dj_norm: only a-z and 0-9, single spaces. */
    static String norm(String s) {
        return fold(s).replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** The artist a channel name stands for: "Ezra Band - Topic", "EzraBandVEVO", "Ezra Band Official". */
    static String artistOf(String channel) {
        if (channel == null) return "";
        String c = channel.replaceAll("(?i)\\s+-\\s+topic\\s*$", "").replaceAll("(?i)vevo$", "");
        c = norm(c).replaceAll("\\s+(?:official|music|tv|channel)$", "").trim();
        return c;
    }

    private static String compact(String s) { return s.replace(" ", ""); }

    // ---------------------------------------------------------------- 0.15: the artist, for autoplay variety

    private static final Pattern ARTIST_SPLIT = Pattern.compile("\\s+[-\u2013\u2014|~\u2022]\\s+|\\s*[|\u2013\u2014\u2022]\\s*");
    private static final Pattern MORE_ARTISTS = Pattern.compile("\\s+(?:ft|feat|featuring|x|vs|with)\\b\\.?.*$|\\s*[,&+/].*$");

    /** A channel name as an artist key, with Topic, VEVO, Official, Music, TV and Channel taken off. */
    static String channelArtist(String channel) {
        String c = artistOf(channel);
        String prev;
        do { prev = c; c = c.replaceAll("\\s+(?:official|music|tv|channel|records|ph)$", "").trim(); } while (!c.equals(prev));
        return onlyVersionWords(c) ? "" : c;   // "Lyrics PH", "Official Music": not an artist
    }

    /** One artist name, lower case, a-z 0-9 and single spaces: the first of "A feat. B", "A x B", "A, B & C". */
    static String cleanArtist(String s) {
        String a = BRACKETS.matcher(s == null ? "" : s).replaceAll(" ");
        a = fold(a).replace(" and ", " & ");
        a = MORE_ARTISTS.matcher(a.trim()).replaceAll("");
        return norm(a);
    }

    private static final Pattern BY_ARTIST = Pattern.compile("(?i)\\s+by\\s+(.+)$");

    /**
     * 0.15: who a Mix entry is by, as a key for comparing ("ed sheeran", "ben and ben").
     * The channel's artist when the channel is named in the title (or the title has no dash).
     * Otherwise an "A - B" title can be "Artist - Song" or "Song - Artist", so the key holds
     * both sides, "a|b", and {@link #sameArtist} matches either side. "Song by Artist" gives the artist.
     */
    public static String artist(String title, String channel) {
        String ch = channelArtist(channel);
        String t = title == null ? "" : title;
        String nt = norm(BRACKETS.matcher(t).replaceAll(" "));
        if (!ch.isEmpty() && (" " + nt + " ").contains(" " + ch + " ")) return ch;
        String[] parts = ARTIST_SPLIT.split(t, 3);
        if (parts.length >= 2) {
            String left = cleanArtist(parts[0]), right = cleanArtist(parts[1]);
            boolean lok = !left.isEmpty() && !onlyVersionWords(left), rok = !right.isEmpty() && !onlyVersionWords(right);
            if (!ch.isEmpty() && (sameArtist(left, ch) || sameArtist(right, ch))) return ch;
            if (lok && rok) return left + "|" + right;
            if (lok) return left;
            if (rok) return right;
        }
        java.util.regex.Matcher m = BY_ARTIST.matcher(BRACKETS.matcher(t).replaceAll(" ").trim());
        if (m.find()) {
            String by = cleanArtist(m.group(1));
            if (!by.isEmpty() && !onlyVersionWords(by)) return by;
        }
        return ch;
    }

    /** 0.15: the same artist: equal keys, or one inside the other as whole words ("ed sheeran" in
     *  "ed sheeran official"). A key \"a|b\" (see {@link #artist}) matches when either side does. */
    public static boolean sameArtist(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        if (a.indexOf('|') >= 0 || b.indexOf('|') >= 0) {
            for (String x : a.split("\\|")) for (String y : b.split("\\|")) if (sameOne(x, y)) return true;
            return false;
        }
        return sameOne(a, b);
    }

    private static boolean sameOne(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b) || compact(a).equals(compact(b))) return true;
        String s = a.length() <= b.length() ? a : b, l = s == a ? b : a;
        if (compact(s).length() < 4) return false;
        return (" " + l + " ").contains(" " + s + " ");
    }

    private static boolean onlyVersionWords(String s) {
        for (String w : s.split(" ")) if (!w.isEmpty() && !VERSION.contains(w)) return false;
        return true;
    }

    /** Every key for this title (the channel may be empty). */
    public static List<String> keys(String title, String channel) {
        List<String> out = new ArrayList<>();
        if (title == null || title.trim().isEmpty()) return out;
        String artist = artistOf(channel);
        String t = fold(title).replace("\u201c", "\"").replace("\u201d", "\"").replace("\u2019", "'");
        t = BRACKETS.matcher(t).replaceAll(" ");
        List<String> segs = new ArrayList<>();
        for (String x : SPLIT.split(t)) if (!norm(x).isEmpty()) segs.add(x);
        boolean single = segs.size() == 1;
        boolean artistSeen = false;
        String artistWords = artist;   // the artist as the title spells it ("ezra band" for EzraBandVEVO)
        List<String> parts = new ArrayList<>();
        for (String seg : segs) {
            String s = norm(FEAT.matcher(seg).replaceAll(" "));
            if (s.isEmpty()) continue;
            if (!artist.isEmpty()) {
                s = s.replaceAll("\\s*\\bby\\s+" + Pattern.quote(artist) + "\\b.*$", "").trim();
                String cs = compact(NOISE.matcher(s).replaceAll(" ").trim());
                if (cs.equals(compact(artist))) {   // a part that is only the artist
                    artistSeen = true;
                    artistWords = NOISE.matcher(s).replaceAll(" ").trim();
                    continue;
                }
                if (single) {   // 'ezra band walang iba' / 'walang iba ezra band'
                    String s0 = s;
                    s = s.replaceAll("^(?:" + Pattern.quote(artist) + ")\\s+(?:x\\s+)?(?=\\S)", "");
                    s = s.replaceAll("(?<=\\S)\\s+(?:" + Pattern.quote(artist) + ")$", "");
                    if (!s.equals(s0)) artistSeen = true;
                }
            }
            String s2 = String.join(" ", NOISE.matcher(s).replaceAll(" ").trim().split("\\s+")).trim();
            if (s2.isEmpty() || onlyVersionWords(s2)) continue;
            String s3 = String.join(" ", YEAR.matcher(s2).replaceAll(" ").trim().split("\\s+")).trim();
            s = !s3.isEmpty() && !onlyVersionWords(s3) ? s3 : s2;
            if (!s.isEmpty() && !CONNECTORS.contains(s)) parts.add(s);
        }
        if (parts.isEmpty()) return out;
        // Python: s:<song> when the name is long enough to be its own (6 letters or two words).
        // With two parts and no known artist, either one could be the artist's name, so only the
        // words-in-any-order key is kept for those.
        String first = parts.get(0);
        if (parts.size() == 1 && (first.length() >= 6 || first.split(" ").length >= 2)) out.add("s:" + first);
        // Python w:<words>: the same words in any order (the artist's too, when it's known).
        Set<String> words = new TreeSet<>();
        for (String p : parts) for (String w : p.split(" ")) if (!w.isEmpty() && !CONNECTORS.contains(w)) words.add(w);
        if (!artist.isEmpty() && (artistSeen || parts.size() == 1))
            for (String w : artistWords.split(" ")) if (!w.isEmpty() && !CONNECTORS.contains(w)) words.add(w);
        if (words.size() >= 2) out.add("w:" + String.join(" ", words));
        return out;
    }

    public static List<String> keys(String title) { return keys(title, ""); }

    /** True when any key of this title is in the set. */
    public static boolean matches(String title, String channel, Collection<String> played) {
        if (played == null || played.isEmpty()) return false;
        for (String k : keys(title, channel)) if (played.contains(k)) return true;
        return false;
    }

    public static boolean matches(String title, Collection<String> played) { return matches(title, "", played); }

    /** For the log: which key matched. */
    public static String matchedKey(String title, String channel, Collection<String> played) {
        for (String k : keys(title, channel)) if (played.contains(k)) return k;
        return null;
    }

    public static Set<String> keySet(String title, String channel) { return new LinkedHashSet<>(keys(title, channel)); }
}
