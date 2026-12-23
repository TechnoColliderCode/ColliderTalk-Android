package com.parekoy.bot;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dk.bearware.Channel;
import dk.bearware.TeamTalkBase;
import dk.bearware.User;

/**
 * 0.15: Python 3.3's banned-word filter and jail (yt_streamer.pyw: _load_filter_words,
 * _contains_filter_word, _kick_and_warn, _ensure_jail_channel, _send_to_jail,
 * _send_to_jail_manual, _jail_monitor_loop, _recheck_jail_on_login, _check_permaban_on_login,
 * _guard_jail_visitors, _release_from_jail, _edit_jail_sentence, _maybe_cleanup_jail_channel),
 * with the same messages, sentences and timings. Python runs these in threads with sleeps;
 * here everything runs on the bot's event loop, and the waits are timers ({@link #tick}).
 */
final class Jail {

    interface Host {
        TeamTalkBase tt();
        void log(String s);
        void sendPrivate(int uid, String text);
        void sendChannelTo(int cid, String text);
        /** The bot's own name as others see it (Python _my_bot_name). */
        String botName();
        /** The client name this app logs in with, for Python's _is_same_kind_bot. */
        String clientName();
        /** The Parekoy folder (the one with the playlist folder in it). */
        File parekoyDir();
        /** 0.20: the shared Parekoy folder in the phone's storage (null on Linux). */
        default File sharedDir() { return null; }
        /** 0.20: false when the app may not use the shared folder (no All files access). */
        default boolean storageAccess() { return true; }
    }

    /** One minute of a sentence in ms. 60000 like Python; the Linux tests make it shorter. */
    static final long MINUTE_MS = Long.getLong("parekoy.jail.minutems", 60000L);

    private static final class Entry {
        long until; String nick; int uid; int origChannel;
    }

    private final Host h;
    private List<String> filterWords = new ArrayList<>();
    private String filterFile = "";
    /** 0.20: what the last load found, for the log and the filter command. */
    private String filterStatus = "not loaded yet.";
    private String filterStamp = "";
    private long nextFilterCheck = 0;
    private final LinkedHashMap<String, Entry> jailed = new LinkedHashMap<>();
    private final Map<String, Integer> offenseCount = new HashMap<>();
    private final Set<String> permabanned = new HashSet<>();
    private final Map<Integer, Integer> userLastChannel = new HashMap<>();
    private int jailChannelId = 0;
    private boolean jailChannelBotCreated = false;
    /** 0.15: the bot's own jail channel, about to be removed (see maybeCleanup). */
    private int deletingCid = 0;
    /** A "jail" channel the bot asked the server to make; jobs wait for it (Python sleeps 1 s). */
    private long creatingSince = 0;
    private long nextMonitor = 0;

    /** Something that needs the jail channel: it runs once the channel exists. */
    private interface Job { void run(int jailCid); void noChannel(); }
    private final List<Job> waiting = new ArrayList<>();
    private static final class Timed { final long at; final Runnable r; Timed(long a, Runnable x) { at = a; r = x; } }
    private final List<Timed> timers = new ArrayList<>();

    Jail(Host h) { this.h = h; }

    private TeamTalkBase tt() { return h.tt(); }
    private static long now() { return System.currentTimeMillis(); }
    private void later(long ms, Runnable r) { timers.add(new Timed(now() + ms, r)); }

    // ------------------------------------------------------------------ the filter

    /**
     * Python _load_filter_words: one word or phrase per line, lower-cased, blank lines and lines
     * starting with # skipped, and several entries on one line split at commas. Python reads
     * filtermessages.txt next to the program; on Android it's filter.txt in the Parekoy folder
     * (next to the playlist folder), and filtermessages.txt there works too. No file: no banned
     * words, so nobody is jailed or kicked (like Python).
     *
     * 0.20 (the filter did nothing on a phone): the name is matched without case and with a
     * doubled ".txt" ("Filter.txt", "filter.txt.txt" from a PC that hides extensions), the file
     * may also sit inside the playlist folder, UTF-8 with or without a BOM, UTF-16 (Notepad's
     * "Unicode") and other text is read, and every load says in the log how many words came
     * from which file, or why none did. The file is checked every few seconds and loaded again
     * when it changes, so an edit works without restarting the bot. Admins can type filter.
     */
    void loadFilter() { loadFilter("loaded"); }

    private void loadFilter(String verb) {
        List<String> words = new ArrayList<>();
        File f = findFilterFile();
        filterStamp = stamp(f);
        if (f == null) {
            filterWords = words;
            filterFile = "";
            filterStatus = noFileReason();
            h.log("Filter: " + filterStatus);
            return;
        }
        try {
            String text = decode(Compat.readAllBytes(f));
            for (String line : text.split("\r\n|\r|\n")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                for (String entry : line.split(",")) {
                    String w = entry.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
                    if (!w.isEmpty() && !words.contains(w)) words.add(w);
                }
            }
            filterWords = words;
            filterFile = f.getAbsolutePath();
            filterStatus = words.size() + " banned word(s)/phrase(s) " + verb + " from " + filterFile + ".";
            if (words.isEmpty()) filterStatus += " The file has no words in it (blank lines and lines starting with # are skipped).";
            h.log("Filter: " + filterStatus);
        } catch (Exception e) {
            filterWords = words;
            filterFile = f.getAbsolutePath();
            String why = e.getMessage() == null ? e.toString() : e.getMessage();
            filterStatus = "can't read " + filterFile + " (" + why + ")."
                    + (h.storageAccess() ? "" : " Allow All files access for Parekoy in the phone's settings.");
            h.log("Filter: error loading " + f.getName() + " \u2014 " + filterStatus);
        }
    }

    /** The folders the filter file may be in: the Parekoy folder first, then its playlist folder. */
    private List<File> filterDirs() {
        List<File> dirs = new ArrayList<>();
        File dir = h.parekoyDir();
        if (dir != null) { dirs.add(dir); dirs.add(new File(dir, "playlist")); }
        File shared = h.sharedDir();
        if (shared != null && (dir == null || !shared.getAbsoluteFile().equals(dir.getAbsoluteFile()))) {
            dirs.add(shared); dirs.add(new File(shared, "playlist"));
        }
        return dirs;
    }

    /** "filter", "filtermessages" (also "filter messages", "filter_messages"), any case, with
     *  one or more ".txt" (or none); 0 = filter.txt exactly, higher = a looser match, -1 = no. */
    static int filterNameRank(String name) {
        if (name.equals("filter.txt")) return 0;
        if (name.equals("filtermessages.txt")) return 1;
        String n = name.trim().toLowerCase(java.util.Locale.ROOT);
        while (n.endsWith(".txt")) n = n.substring(0, n.length() - 4).trim();
        if (n.equals("filter")) return 2;
        if (n.replaceAll("[\\s_-]", "").equals("filtermessages")) return 3;
        return -1;
    }

    private File findFilterFile() {
        for (File d : filterDirs()) {
            File best = null;
            int bestRank = 99;
            File[] list = d.listFiles();
            if (list != null) {
                for (File f : list) {
                    int r = filterNameRank(f.getName());
                    if (r >= 0 && r < bestRank && f.isFile()) { best = f; bestRank = r; }
                }
            } else {
                // a folder we may not list (Android storage rules): try the plain names
                for (String n : new String[]{"filter.txt", "filtermessages.txt"}) {
                    File f = new File(d, n);
                    if (f.isFile()) { best = f; break; }
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    private String noFileReason() {
        File dir = h.parekoyDir();
        String where = dir == null ? "the Parekoy folder" : dir.getAbsolutePath();
        String s = "no filter.txt found in " + where + ", so no words are banned and nobody is jailed for a message.";
        File shared = h.sharedDir();
        if (!h.storageAccess() && shared != null)
            s += " The app isn't allowed to use " + shared.getAbsolutePath()
                    + ": allow All files access for Parekoy (the app shows a button for it), then put filter.txt there.";
        else
            s += " Put filter.txt next to the playlist folder, one word or phrase per line.";
        return s;
    }

    private static String stamp(File f) {
        return f == null ? "" : f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length();
    }

    /** Text in UTF-8 (with or without a BOM), UTF-16 with a BOM or without one (Notepad's
     *  "Unicode"), else Windows-1252. Python reads UTF-8 only. */
    static String decode(byte[] b) {
        int n = b.length;
        if (n >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF)
            return new String(b, 3, n - 3, StandardCharsets.UTF_8);
        if (n >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE)
            return new String(b, 2, n - 2, StandardCharsets.UTF_16LE);
        if (n >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF)
            return new String(b, 2, n - 2, StandardCharsets.UTF_16BE);
        int zeroOdd = 0, zeroEven = 0;
        for (int i = 0; i < n; i++) if (b[i] == 0) { if ((i & 1) == 1) zeroOdd++; else zeroEven++; }
        if (n >= 4 && zeroOdd > n / 4 && zeroEven == 0) return new String(b, StandardCharsets.UTF_16LE);
        if (n >= 4 && zeroEven > n / 4 && zeroOdd == 0) return new String(b, StandardCharsets.UTF_16BE);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return new String(b, java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    /** Every 5 seconds: the filter file is loaded again when it was added, changed or removed. */
    private void watchFilter(long n) {
        if (n < nextFilterCheck || "not loaded yet.".equals(filterStatus)) return; // the login loads it first
        nextFilterCheck = n + 5000;
        String st = stamp(findFilterFile());
        if (!st.equals(filterStamp)) loadFilter("loaded again");
    }

    /** What the filter command says to an admin. */
    String filterReport(boolean reload) {
        if (reload) loadFilter("loaded");
        StringBuilder sb = new StringBuilder("Filter: ").append(filterStatus);
        if (!filterWords.isEmpty()) {
            sb.append(" Checked: channel messages in the bot's channel, private messages to the bot, and user and nick names when people log in or join.");
            if (!canJail()) sb.append(" Warning: the bot's account isn't an admin and can't move users, so it can't put anyone in jail on this server.");
        }
        return sb.toString();
    }

    private boolean canJail() {
        try {
            dk.bearware.UserAccount ua = new dk.bearware.UserAccount();
            if (!tt().getMyUserAccount(ua)) return true;
            return (ua.uUserType & dk.bearware.UserType.USERTYPE_ADMIN) != 0
                    || (ua.uUserRights & dk.bearware.UserRight.USERRIGHT_MOVE_USERS) != 0;
        } catch (Throwable e) {
            return true;
        }
    }

    int wordCount() { return filterWords.size(); }

    /** Python _contains_filter_word: the first banned word found inside the text (lower case), or null. */
    String containsFilterWord(String text) {
        if (filterWords.isEmpty() || text == null || text.isEmpty()) return null;
        String low = text.toLowerCase(java.util.Locale.ROOT);
        for (String w : filterWords) if (low.contains(w)) return w;
        return null;
    }

    // ------------------------------------------------------------------ helpers

    private User user(int uid) {
        User u = new User();
        try { if (uid > 0 && tt().getUser(uid, u)) return u; } catch (Throwable ignored) { }
        return null;
    }

    /** Python _get_nickname. */
    private String nickname(int uid) {
        User u = user(uid);
        if (u != null) {
            if (u.szNickname != null && !u.szNickname.trim().isEmpty()) return u.szNickname;
            if (u.szUsername != null && !u.szUsername.trim().isEmpty()) return u.szUsername;
        }
        return "User " + uid;
    }

    /** Python _get_jail_key: the username, else "nick:" + nickname, else "uid:" + id. */
    private String key(int uid) {
        User u = user(uid);
        if (u != null) {
            String un = u.szUsername == null ? "" : u.szUsername.trim();
            if (!un.isEmpty()) return un;
            String nk = u.szNickname == null ? "" : u.szNickname.trim();
            if (!nk.isEmpty()) return "nick:" + nk;
        }
        return "uid:" + uid;
    }

    /** Python _is_same_kind_bot: another copy of this bot (the same client name). */
    boolean isSameKindBot(int uid) {
        User u = user(uid);
        if (u == null || uid == tt().getMyUserID()) return false;
        String cn = u.szClientName == null ? "" : u.szClientName.trim();
        return !cn.isEmpty() && cn.equalsIgnoreCase(h.clientName());
    }

    private boolean channelExists(int cid) {
        if (cid <= 0) return false;
        Channel c = new Channel();
        try { return tt().getChannel(cid, c) && c.nChannelID == cid; } catch (Throwable e) { return false; }
    }

    int jailChannelId() { return jailChannelId; }

    /** True while this user (by their lasting identity) is serving a sentence. */
    boolean isJailed(int uid) { return jailed.containsKey(key(uid)); }

    // ------------------------------------------------------------------ the jail channel

    /**
     * Python _ensure_jail_channel: an existing channel named "jail" (any case) is used and never
     * deleted; else the bot makes "/jail" (max 200 users) and deletes it when the last prisoner
     * is out. The job runs once the channel exists; when it can't be made, noChannel() runs
     * (Python then falls back to the old kick).
     */
    private void withJail(Job job) {
        if (jailChannelId != 0) {
            if (channelExists(jailChannelId)) { job.run(jailChannelId); return; }
            jailChannelId = 0;
            jailChannelBotCreated = false;
        }
        // 0.15 fix: while the bot's own "/jail" is being made, wait for it. Looking for an
        // existing channel then found the new one too, so the job ran twice (double message).
        if (creatingSince != 0) { waiting.add(job); return; }
        try {
            dk.bearware.IntPtr cnt = new dk.bearware.IntPtr();
            Channel[] chans = null;
            if (tt().getServerChannels(null, cnt) && cnt.value > 0) {
                chans = new Channel[cnt.value];
                for (int i = 0; i < chans.length; i++) chans[i] = new Channel();
                if (!tt().getServerChannels(chans, cnt)) chans = null;
            }
            if (chans != null) for (Channel c : chans) {
                if (c == null || c.nChannelID == 0) continue;
                String name = c.szName == null ? "" : c.szName.trim().toLowerCase(java.util.Locale.ROOT);
                if (name.equals("jail") && c.nChannelID == deletingCid) {
                    // the bot's own jail, needed again before it was removed: keep it, still the bot's
                    deletingCid = 0;
                    jailChannelId = c.nChannelID;
                    jailChannelBotCreated = true;
                    job.run(jailChannelId);
                    return;
                }
                if (name.equals("jail")) {
                    jailChannelId = c.nChannelID;
                    jailChannelBotCreated = false;
                    h.log("Jail: using the existing 'jail' channel (ID " + c.nChannelID + ") \u2014 it won't be deleted.");
                    job.run(jailChannelId);
                    return;
                }
            }
        } catch (Throwable e) {
            h.log("Jail: error while looking for an existing channel \u2014 " + e.getMessage());
        }
        waiting.add(job);
        if (creatingSince != 0) return;
        try {
            int root = tt().getRootChannelID();
            Channel chan = new Channel();
            chan.nParentID = root;
            chan.szName = "jail";
            chan.nMaxUsers = 200;
            // Not in Python (its tt.Channel() has no codec): the root channel's audio codec,
            // which some servers need before they make a channel.
            Channel rc = new Channel();
            if (tt().getChannel(root, rc)) chan.audiocodec = rc.audiocodec;
            int res = tt().doMakeChannel(chan);
            h.log("Jail: created a new 'jail' channel (cmd id " + res + ").");
            if (res <= 0) { failWaiting(); return; }
            creatingSince = now();
        } catch (Throwable e) {
            h.log("Jail: error creating the jail channel \u2014 " + e.getMessage());
            failWaiting();
        }
    }

    private void failWaiting() {
        creatingSince = 0;
        List<Job> w = new ArrayList<>(waiting);
        waiting.clear();
        for (Job j : w) j.noChannel();
    }

    /** Python waits 1 s after making the channel; here jobs wait up to 5 s for "/jail" to appear. */
    private void checkCreated() {
        if (creatingSince == 0) return;
        int cid = 0;
        try { cid = tt().getChannelIDFromPath("/jail"); } catch (Throwable ignored) { }
        if (cid > 0) {
            creatingSince = 0;
            jailChannelId = cid;
            jailChannelBotCreated = true;
            h.log("Jail: new jail channel confirmed \u2014 ID " + cid + ".");
            List<Job> w = new ArrayList<>(waiting);
            waiting.clear();
            for (Job j : w) j.run(cid);
        } else if (now() - creatingSince > 5000) {
            failWaiting();
        }
    }

    /** Python _maybe_cleanup_jail_channel. */
    private void maybeCleanup() {
        if (jailChannelId == 0 || !jailChannelBotCreated || !jailed.isEmpty()) return;
        int cid = jailChannelId;
        jailChannelId = 0;
        jailChannelBotCreated = false;
        deletingCid = cid;
        // 0.15: the channel the bot makes isn't permanent, so the server removes it by itself
        // once the last prisoner has left it. Wait a moment so the move out is done, and only
        // remove it if it's still there (no "Channel not found" error). The log is Python's.
        later(1000, () -> {
            if (deletingCid != cid) return;   // the jail was needed again meanwhile
            deletingCid = 0;
            try {
                if (channelExists(cid)) tt().doRemoveChannel(cid);
                h.log("Jail: deleted the jail channel the bot created (ID " + cid + ") \u2014 no prisoners left.");
            } catch (Throwable e) {
                h.log("Jail: error deleting the channel \u2014 " + e.getMessage());
            }
        });
    }

    /** 0.15 fix: users already being kicked. Log in and the channel join both check the name and the ban, so one kick, one message. */
    private final Set<Integer> kicking = new HashSet<>();
    /** 0.15 fix: users being put back after logging in, so the login and the join don't both move them and warn twice. */
    private final Set<Integer> puttingBack = new HashSet<>();

    // ------------------------------------------------------------------ kick (names, fallback)

    /** Python _kick_and_warn (0.5 s between the warning and the kick). */
    void kickAndWarn(int uid, int channelId, String reasonLabel) {
        if (!kicking.add(uid)) return;
        String nick = nickname(uid);
        if (channelId > 0) h.sendChannelTo(channelId, nick + " has been kicked for using a banned word.");
        h.sendPrivate(uid, "You have been kicked for using a banned word.");
        later(500, () -> {
            try {
                tt().doKickUser(uid, 0);
                h.log("Filter: kicked user " + nick + " (ID " + uid + ") \u2014 matched: " + reasonLabel);
            } catch (Throwable e) {
                h.log("Filter: kick error for user " + uid + " \u2014 " + e.getMessage());
            }
        });
    }

    // ------------------------------------------------------------------ sentences

    /** Python _send_to_jail: 1st offense 5 min, 2nd 10 min, 3rd kicked and banned until the bot restarts. */
    void sendToJail(int uid, String reasonLabel) {
        String nick = nickname(uid);
        String key = key(uid);
        User u0 = user(uid);
        int orig = u0 != null ? u0.nChannelID : 0;
        withJail(new Job() {
            public void noChannel() {
                h.log("Jail: can't create/find the jail channel \u2014 falling back to the old kick.");
                kickAndWarn(uid, 0, reasonLabel);
            }
            public void run(int jailCid) {
                if (orig > 0 && orig != jailCid)
                    h.sendChannelTo(orig, "\uD83D\uDD12 " + nick + " has been sent to jail for a banned word (" + reasonLabel + ").");
                Entry already = jailed.get(key);
                if (already != null) {
                    already.uid = uid;
                    try {
                        tt().doMoveUser(uid, jailCid);
                        h.sendPrivate(uid, "You really think you can fool me? Wait for the right time before you come back. Fuck you.");
                        h.log("Jail: " + nick + " (ID " + uid + ") tried to send a message again while jailed \u2014 put back.");
                    } catch (Throwable e) {
                        h.log("Jail: move-back error for " + nick + " \u2014 " + e.getMessage());
                    }
                    return;
                }
                int warn = offenseCount.getOrDefault(key, 0) + 1;
                offenseCount.put(key, warn);
                long duration;
                String msg;
                if (warn == 1) {
                    duration = 5 * MINUTE_MS;
                    msg = "\u26A0 You have been sent to jail for using a banned word (" + reasonLabel + "). This is your first warning \u2014 you will be released in 5 minutes.";
                } else if (warn == 2) {
                    duration = 10 * MINUTE_MS;
                    msg = "\u26A0 You have been sent to jail again for using a banned word (" + reasonLabel + "). This is your second warning \u2014 you will be released in 10 minutes.";
                } else {
                    permabanned.add(key);
                    h.sendPrivate(uid, "\u26D4 You have used a banned word for the third time. You are now being permanently "
                            + "removed from this server. Logging back in won't help \u2014 you're not welcome back "
                            + "until this bot restarts, and that's not happening because of you.");
                    offenseCount.remove(key);
                    later(500, () -> {
                        try {
                            tt().doKickUser(uid, 0);
                            h.log("Jail: " + nick + " (ID " + uid + ") was kicked from the server \u2014 third banned-word offense. "
                                    + "Permanently banned until the bot restarts.");
                        } catch (Throwable e) {
                            h.log("Jail: kick error for " + nick + " \u2014 " + e.getMessage());
                        }
                        maybeCleanup();
                    });
                    return;
                }
                Entry e = new Entry();
                e.until = now() + duration; e.nick = nick; e.uid = uid; e.origChannel = orig;
                jailed.put(key, e);
                try {
                    tt().doMoveUser(uid, jailCid);
                    h.log("Jail: put " + nick + " (ID " + uid + ") in jail \u2014 " + reasonLabel + ", warning #" + warn + ".");
                } catch (Throwable ex) {
                    h.log("Jail: move error for " + nick + " \u2014 " + ex.getMessage());
                }
                h.sendPrivate(uid, msg);
            }
        });
    }

    interface Reply { void say(String s); }

    /** Python _send_to_jail_manual (the Server Browser's Manual Jail; here the jail command). */
    void sendToJailManual(int uid, int minutes, String customReason, Reply done) {
        String nick = nickname(uid);
        String key = key(uid);
        String botName = h.botName();
        String reason = customReason == null ? "" : customReason.trim();
        int mins = Math.max(1, minutes);
        User u0 = user(uid);
        int orig = u0 != null ? u0.nChannelID : 0;
        String reasonLabel = "Manual jail (admin)";
        withJail(new Job() {
            public void noChannel() {
                h.log("Jail: can't create/find the jail channel \u2014 falling back to the old kick.");
                kickAndWarn(uid, 0, reasonLabel);
                done.say("Could not create/find the jail channel.");
            }
            public void run(int jailCid) {
                if (orig > 0 && orig != jailCid) {
                    String announce = "\uD83D\uDD12 " + nick + " has been sent to jail by " + botName + " for " + mins + " minute(s).";
                    if (!reason.isEmpty()) announce += " Reason: " + reason;
                    h.sendChannelTo(orig, announce);
                }
                Entry e = new Entry();
                e.until = now() + mins * MINUTE_MS; e.nick = nick; e.uid = uid; e.origChannel = orig;
                jailed.put(key, e);
                try {
                    tt().doMoveUser(uid, jailCid);
                    h.log("Jail: manual jail for " + nick + " (ID " + uid + ") \u2014 " + mins + " minutes (" + reasonLabel + ").");
                } catch (Throwable ex) {
                    h.log("Jail: move error for " + nick + " \u2014 " + ex.getMessage());
                    done.say(String.valueOf(ex.getMessage()));
                    return;
                }
                String pm = "\u26A0 You are being manually jailed by " + botName + ". You will be released in " + mins + " minute(s).";
                if (!reason.isEmpty()) pm += "\nReason: " + reason;
                h.sendPrivate(uid, pm);
                done.say(nick + " is in jail for " + mins + " minute(s).");
            }
        });
    }

    /** Python _release_from_jail. Returns null when done, else Python's error text. */
    String release(String key, String reason) {
        Entry e = jailed.remove(key);
        if (e == null) return key + ": not currently in jail.";
        String nick = e.nick == null || e.nick.isEmpty() ? key : e.nick;
        String r = reason == null ? "" : reason.trim();
        if (e.uid != 0) {
            boolean movedBack = false;
            if (e.origChannel > 0 && channelExists(e.origChannel)) {
                try { tt().doMoveUser(e.uid, e.origChannel); movedBack = true; }
                catch (Throwable me) { h.log("Jail: release move-back error for " + nick + " \u2014 " + me.getMessage()); }
            }
            String pm = movedBack
                    ? "\u2705 You have been released from jail early by an admin. You have been returned to your previous channel."
                    : "\u2705 You have been released from jail early by an admin.";
            if (!r.isEmpty()) pm += "\nReason: " + r;
            h.sendPrivate(e.uid, pm);
        }
        h.log("Jail: released " + nick + " early (manual release from the context menu, admin).");
        maybeCleanup();
        return null;
    }

    /** Python _edit_jail_sentence. Returns Python's message for the admin. */
    String edit(String key, int deltaMinutes, String reason) {
        String r = reason == null ? "" : reason.trim();
        Entry e = jailed.get(key);
        if (e == null) return key + ": not currently in jail.";
        e.until += deltaMinutes * MINUTE_MS;
        String nick = e.nick == null || e.nick.isEmpty() ? key : e.nick;
        long n = now();
        if (e.until <= n) {
            String err = release(key, r);
            return err != null ? err : nick;
        }
        long remaining = (e.until - n) * 60000L / MINUTE_MS / 1000L;
        long mins = remaining / 60, secs = remaining % 60;
        String actionWord = deltaMinutes > 0 ? "extended" : "reduced";
        String actionPhrase = deltaMinutes > 0 ? "increased" : "decreased";
        int abs = Math.abs(deltaMinutes);
        h.log("Jail: " + nick + "'s sentence was " + actionWord + " by " + abs + " minutes (reason: "
                + (r.isEmpty() ? "(none)" : r) + "). Remaining now: " + mins + "m " + secs + "s.");
        if (e.uid != 0)
            h.sendPrivate(e.uid, "\u26A0 An admin has " + actionPhrase + " your jail time by " + abs + " minute(s).\n"
                    + "Reason: " + r + "\n" + "Time remaining: " + mins + " minute(s) " + secs + " second(s).");
        return nick + ": " + mins + "m " + secs + "s remaining.";
    }

    /** Everyone serving a sentence, as "nick (key): Xm Ys left" lines (the Release checklist). */
    List<String> list() {
        List<String> out = new ArrayList<>();
        long n = now();
        for (Map.Entry<String, Entry> me : jailed.entrySet()) {
            long left = Math.max(0, (me.getValue().until - n) * 60000L / MINUTE_MS / 1000L);
            out.add(me.getValue().nick + " (" + me.getKey() + "): " + (left / 60) + "m " + (left % 60) + "s left");
        }
        return out;
    }

    /** 0.21 Release checklist (Python _ctx_open_release_dialog): {key, "nick (~Xm Ys left)"}. */
    List<String[]> entries() {
        List<String[]> out = new ArrayList<>();
        long n = now();
        for (Map.Entry<String, Entry> me : jailed.entrySet()) {
            long left = Math.max(0, (me.getValue().until - n) * 60000L / MINUTE_MS / 1000L);
            String nick = me.getValue().nick == null || me.getValue().nick.isEmpty() ? me.getKey() : me.getValue().nick;
            out.add(new String[]{me.getKey(), nick + " (~" + (left / 60) + "m " + (left % 60) + "s left)"});
        }
        return out;
    }

    /** The jail key of a prisoner whose nickname or key is name (case ignored), or null. */
    String findKey(String name) {
        String n = name.trim();
        for (Map.Entry<String, Entry> me : jailed.entrySet())
            if (me.getKey().equalsIgnoreCase(n) || (me.getValue().nick != null && me.getValue().nick.equalsIgnoreCase(n))) return me.getKey();
        return null;
    }

    /** The jail key of an online user (used by the jail command's name lookup). */
    String keyOf(int uid) { return key(uid); }

    // ------------------------------------------------------------------ log in / join

    /** Python _check_permaban_on_login (0.3 s before the kick). */
    private boolean checkPermaban(int uid) {
        String key = key(uid);
        if (!permabanned.contains(key)) return false;
        if (!kicking.add(uid)) return true;
        String nick = nickname(uid);
        h.sendPrivate(uid, "You left already. Did you really think you could just walk back in? "
                + "I told you \u2014 you can't come back. Well... unless you send some GCash first. "
                + "But judging by you, you probably don't even have money for that. Ha ha ha.");
        later(300, () -> {
            try {
                tt().doKickUser(uid, 0);
                h.log("Jail: permaban \u2014 " + nick + " (ID " + uid + ") came back, so they were kicked again right away. "
                        + "They stay banned until the bot restarts.");
            } catch (Throwable e) {
                h.log("Jail: permaban check error \u2014 " + e.getMessage());
            }
        });
        return true;
    }

    /** Python _recheck_jail_on_login (on log in and on every channel join). True when being kicked. */
    private boolean recheck(int uid) {
        if (checkPermaban(uid)) return true;
        String key = key(uid);
        Entry e = jailed.get(key);
        if (e == null || now() >= e.until) return false;
        e.uid = uid;
        // Not in Python (as in the NVGT port): a prisoner the bot just moved into the jail isn't
        // moved again or told "logging out won't help" (Python sends that right after jailing).
        User u = user(uid);
        if (u != null && jailChannelId > 0 && u.nChannelID == jailChannelId) return false;
        String nick = e.nick == null || e.nick.isEmpty() ? nickname(uid) : e.nick;
        if (!puttingBack.add(uid)) {
            // Already put back and warned a moment ago (log in, then the client joins a channel):
            // move them back without a second message.
            if (jailChannelId > 0 && u != null && u.nChannelID != jailChannelId) {
                try { tt().doMoveUser(uid, jailChannelId); } catch (Throwable ignored) { }
            }
            return false;
        }
        later(3000, () -> puttingBack.remove(uid));
        withJail(new Job() {
            public void noChannel() { }
            public void run(int jailCid) {
                Entry e2 = jailed.get(key);
                if (e2 == null) return;
                try {
                    tt().doMoveUser(uid, jailCid);
                    long left = Math.max(0, e2.until - now()) * 60000L / MINUTE_MS;
                    long remainingMin = Math.max(1, left / 60000L + 1);
                    h.sendPrivate(uid, "\u26A0 You are still serving jail time (~" + remainingMin + " min left). "
                            + "Logging out and back in won't get you out early.");
                    h.log("Jail: " + nick + " (ID " + uid + ") came back while still sentenced \u2014 put back in jail right away.");
                } catch (Throwable ex) {
                    h.log("Jail: error re-checking jail on login \u2014 " + ex.getMessage());
                }
            }
        });
        return false;
    }

    /** Python _guard_jail_visitors: someone not sentenced who enters the jail goes back where they came from. */
    private void guardVisitors(int uid, int chanId, int prevChanId) {
        int jailCid = jailChannelId;
        if (jailCid == 0 || chanId != jailCid) return;
        if (jailed.containsKey(key(uid))) return;
        int ret = prevChanId;
        if (ret == 0 || ret == jailCid) ret = tt().getRootChannelID();
        User u = user(uid);
        String nick = u != null && u.szNickname != null ? u.szNickname : "";
        if (ret > 0) {
            try { tt().doMoveUser(uid, ret); }
            catch (Throwable me) { h.log("Jail visitor: move-back error for " + nick + " (ID " + uid + ") \u2014 " + me.getMessage()); }
        }
        h.sendPrivate(uid, "Are you out of your mind? You haven't done anything wrong \u2014 why "
                + "would you go there? This jail doesn't accept visitors. If you "
                + "really want to join them, go commit an offense first. Crazy.");
        h.log("Jail: sent visitor " + nick + " (ID " + uid + ") back \u2014 they're not sentenced.");
    }

    /** CLIENTEVENT_CMD_USER_LOGGEDIN: a banned username or nickname is kicked, else the jail is checked again. */
    void onUserLoggedIn(User u) {
        if (u == null || u.nUserID <= 0 || u.nUserID == tt().getMyUserID()) return;
        String w = containsFilterWord(u.szUsername);
        if (w == null) w = containsFilterWord(u.szNickname);
        if (w != null) { kickAndWarn(u.nUserID, 0, "username/nickname: '" + w + "'"); return; }
        recheck(u.nUserID);
    }

    /** CLIENTEVENT_CMD_USER_JOINED: the same, with the warning in that channel, then the visitor guard. */
    void onUserJoined(User u) {
        if (u == null || u.nUserID <= 0) return;
        Integer p = userLastChannel.get(u.nUserID);
        int prev = p == null ? 0 : p;
        if (u.nChannelID > 0) userLastChannel.put(u.nUserID, u.nChannelID);
        if (u.nUserID == tt().getMyUserID()) return;
        String w = containsFilterWord(u.szUsername);
        if (w == null) w = containsFilterWord(u.szNickname);
        if (w != null) { kickAndWarn(u.nUserID, u.nChannelID, "username/nickname: '" + w + "'"); return; }
        if (recheck(u.nUserID)) return;
        if (u.nChannelID > 0) guardVisitors(u.nUserID, u.nChannelID, prev);
    }

    void onUserLoggedOut(User u) { if (u != null) userLastChannel.remove(u.nUserID); }

    /**
     * A channel or private message: a banned word sends the sender to jail (Python skips other
     * copies of this bot). True when the message was caught and mustn't be handled as a command.
     */
    boolean onMessage(int fromId, String text, boolean channel) {
        if (fromId <= 0 || fromId == tt().getMyUserID()) return false;
        if (filterWords.isEmpty()) return false;
        if (isSameKindBot(fromId)) return false;
        String w = containsFilterWord(text);
        if (w == null) return false;
        sendToJail(fromId, (channel ? "channel message: '" : "private message: '") + w + "'");
        return true;
    }

    // ------------------------------------------------------------------ every loop

    /** Timers, the new channel, and Python's _jail_monitor_loop every 2 seconds. */
    void tick() {
        long n = now();
        watchFilter(n);
        if (!timers.isEmpty()) {
            List<Timed> due = new ArrayList<>();
            for (Iterator<Timed> it = timers.iterator(); it.hasNext(); ) { Timed t = it.next(); if (t.at <= n) { due.add(t); it.remove(); } }
            for (Timed t : due) try { t.r.run(); } catch (Throwable e) { h.log("Jail timer error: " + e); }
        }
        checkCreated();
        if (n < nextMonitor) return;
        nextMonitor = n + 2000;
        if (jailed.isEmpty()) return;
        int jailCid = jailChannelId;
        for (String key : new ArrayList<>(jailed.keySet())) {
            Entry e = jailed.get(key);
            if (e == null) continue;
            int uid = e.uid;
            if (n >= e.until) {
                String nick = e.nick != null && !e.nick.isEmpty() ? e.nick : (uid != 0 ? nickname(uid) : key);
                jailed.remove(key);
                if (uid != 0) {
                    boolean movedBack = false;
                    if (e.origChannel > 0 && channelExists(e.origChannel)) {
                        try { tt().doMoveUser(uid, e.origChannel); movedBack = true; }
                        catch (Throwable me) { h.log("Jail: error sending " + nick + " back to their previous channel \u2014 " + me.getMessage()); }
                    }
                    h.sendPrivate(uid, movedBack
                            ? "\u2705 Your time in jail is over. You have been returned to your previous channel. Please follow the rules."
                            : "\u2705 Your time in jail is over. You may now move freely. Please follow the rules.");
                }
                h.log("Jail: released " + nick + " \u2014 sentence is over.");
                maybeCleanup();
                continue;
            }
            if (jailCid != 0 && uid != 0) {
                User u = user(uid);
                int cur = u != null ? u.nChannelID : 0;
                if (cur != 0 && cur != jailCid) {
                    try {
                        tt().doMoveUser(uid, jailCid);
                        h.sendPrivate(uid, "You really think you can fool me? Wait for the right time before you come back. Fuck you.");
                        h.log("Jail: " + e.nick + " (ID " + uid + ") tried to escape \u2014 put back in jail.");
                    } catch (Throwable ex) {
                        h.log("Jail monitor: check/move error for " + key + " \u2014 " + ex.getMessage());
                    }
                }
            }
        }
    }

    /** After a disconnect: waiting jobs and timers are dropped (the jail channel is checked again when next needed). */
    void onDisconnected() {
        creatingSince = 0;
        waiting.clear();
        timers.clear();
        userLastChannel.clear();
        kicking.clear();
        puttingBack.clear();
        deletingCid = 0;
    }
}
