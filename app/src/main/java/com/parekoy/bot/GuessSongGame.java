package com.parekoy.bot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Session state and no-repeat selection for Guess the Song. */
final class GuessSongGame {
    static final long ROUND_MS = 20_000L;
    static final int WIN_SCORE = 10;

    static final class Round {
        final String id, title, channel;
        final long sessionGeneration, generation;
        Round(String id, String title, String channel, long sessionGeneration, long generation) {
            this.id = id; this.title = title; this.channel = channel;
            this.sessionGeneration = sessionGeneration; this.generation = generation;
        }
    }

    private final Random random;
    private final Set<String> playedIds = new LinkedHashSet<>();
    private final Set<String> playedKeys = new LinkedHashSet<>();
    private final Map<String, Integer> scores = new LinkedHashMap<>();
    private boolean active;
    private long generation;
    private long nextRoundToken;
    private Round current;

    GuessSongGame() { this(new Random()); }
    GuessSongGame(Random random) { this.random = random; }

    synchronized long start() {
        active = true;
        generation++;
        current = null;
        playedIds.clear();
        playedKeys.clear();
        scores.clear();
        return generation;
    }

    synchronized void stop() {
        active = false;
        generation++;
        current = null;
    }

    synchronized boolean active() { return active; }
    synchronized long generation() { return generation; }
    synchronized Round current() { return current; }
    synchronized int playedCount() { return playedIds.size(); }
    synchronized Map<String, Integer> scores() { return new LinkedHashMap<>(scores); }

    /** Picks and reserves a fresh song for this session. Rechecks both video ID and song identity. */
    synchronized Round choose(List<YouTube.MixEntry> candidates, long expectedGeneration) {
        if (!active || generation != expectedGeneration || candidates == null || candidates.isEmpty()) return null;
        List<YouTube.MixEntry> fresh = new ArrayList<>();
        for (YouTube.MixEntry entry : candidates) {
            if (entry == null || entry.id == null || !entry.id.matches("[\\w-]{11}") || entry.duration < 22) continue;
            if (playedIds.contains(entry.id) || SongKey.matches(entry.title, entry.channel, playedKeys)
                    || titleIdentityMatchesPlayed(entry.title)) continue;
            fresh.add(entry);
        }
        if (fresh.isEmpty()) return null;
        YouTube.MixEntry picked = fresh.get(random.nextInt(fresh.size()));
        playedIds.add(picked.id);
        playedKeys.addAll(SongKey.keys(picked.title, picked.channel));
        current = new Round(picked.id, picked.title, picked.channel, generation, ++nextRoundToken);
        return current;
    }

    private boolean titleIdentityMatchesPlayed(String title) {
        Set<String> candidates = SongKey.keySet(title, "");
        if (candidates.isEmpty()) return false;
        for (String existing : playedKeys) {
            if (candidates.contains(existing)) return true;
            for (String candidate : candidates) {
                if (candidate.startsWith("s:") && existing.startsWith("s:")
                        && candidate.substring(2).equals(existing.substring(2))) return true;
            }
        }
        return false;
    }

    /** Correct title answers require a meaningful normalized title match, not a substring. */
    synchronized String correctGuess(String guess, String playerName, long expectedGeneration) {
        if (!active || current == null || generation != expectedGeneration || !matchesTitle(guess, current.title)) return null;
        String name = playerName == null || playerName.trim().isEmpty() ? "Someone" : playerName.trim();
        int score = scores.getOrDefault(name, 0) + 1;
        scores.put(name, score);
        return score >= WIN_SCORE ? name : "";
    }

    synchronized void finishRound(long expectedGeneration) {
        if (active && generation == expectedGeneration) current = null;
    }

    static boolean matchesTitle(String guess, String title) {
        String g = cleanTitle(guess), t = cleanTitle(title);
        if (g.isEmpty() || t.isEmpty()) return false;
        if (g.equals(t)) return true;
        if (g.length() >= 4 && t.contains(g)) return true;
        // YouTube titles commonly use "Artist - Song". Accept the complete song side as well.
        String[] pieces = t.split("\\s+[-–—|]\\s+", 3);
        if (pieces.length == 2) {
            String left = cleanTitle(pieces[0]), right = cleanTitle(pieces[1]);
            if (g.equals(left) || g.equals(right)) return true;
            return g.length() >= 4 && (left.contains(g) || right.contains(g));
        }
        return false;
    }

    private static String cleanTitle(String value) {
        if (value == null) return "";
        String s = value.trim().toLowerCase(java.util.Locale.ROOT);
        s = s.replaceAll("\\([^)]*(official|music video|lyrics?|audio|visualizer|vevo|topic|hd|4k|remaster)[^)]*\\)", " ");
        s = s.replaceAll("\\[[^]]*(official|music video|lyrics?|audio|visualizer|vevo|topic|hd|4k|remaster)[^]]*]", " ");
        s = s.replaceAll("(?i)\\b(official|music video|lyrics?|audio|visualizer|vevo|topic|hd|4k|remastered)\\b", " ");
        s = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
        return s.replaceAll("[^a-z0-9]+", " ").trim().replaceAll("\\s+", " ");
    }

    synchronized String answerLine() { return current==null?"":"The answer was "+current.title+"."; }

    synchronized String scoreboard() {
        if (scores.isEmpty()) return "No points yet.";
        StringBuilder b = new StringBuilder("Scoreboard:");
        for (Map.Entry<String, Integer> e : scores.entrySet())
            b.append("\n").append(e.getKey()).append(": ").append(e.getValue());
        return b.toString();
    }
}
