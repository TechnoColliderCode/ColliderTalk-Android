package com.parekoy.bot;

/** Server and bot settings, filled in from the app's form. */
public class BotConfig {
    public String host = "";
    public int tcpPort = 10333;
    public int udpPort = 10333;
    public boolean encrypted = false;
    public String nickname = "Parekoy";
    public String username = "";
    public String password = "";
    /** Channel path such as /Music/ ; / means the root channel. Empty turns on auto follow
     *  (the bot goes to the channel where people are), like Python's empty autojoin. */
    public String channel = "";
    public String channelPassword = "";
    /** Custom status (st <text>). Empty by default, like Python 3.3 (no "Ready" text). */
    public String status = "";
    /** 1.4, Python's per-server MOTD: "Welcome <name>, <MOTD>" in the bot's channel. Empty: off. */
    public String motd = "";
    /** 1.9: the language of the bot's messages for this server ("" = the app's setting, which is the phone's language unless the owner picked one). */
    public String language = "";
    /** 1.9.1, cm: replies to private requests go to the channel. */
    public boolean channelReplies = false;
    /** Bot admins: usernames or nicknames (Python's "Bot Admins" box). Only they can use
     *  st, lock, unlock and rs, and use the bot while it is locked. */
    public java.util.List<String> admins = new java.util.ArrayList<>();
    /** TeamTalk gender: 0 man, 256 woman, 4096 neutral. */
    public int statusMode = 4096;
    /** 0 to 250, same scale as the Parekoy bot (v 40 is the usual). */
    public int volume = 40;
    /** Even loudness (ffmpeg loudnorm), like the NVGT build's audio_leveling. */
    public boolean audioLeveling = true;
    /** 0.9, Python crossfade_seconds: how long songs overlap (xf sets it, 0 = off). Default 10. */
    public double crossfade = 10;
    /** un: keep playing related songs when the queue runs out. */
    public boolean autoplay = false;
    /** 1.1: what Platform.saveResume wrote last; played again once the bot is back in its channel. */
    public String resumeState = "";
    public String resumeQueue = "";
    /** 0.17, Python search_provider "ytm": songs are searched on YouTube Music (ytm / yt). */
    /** 0.19: k (minutes, 0 off) and tm (voice pack) for this server, as in Python. */
    public int timeAnnounce;
    public int timePack;
    public boolean ytm = false;
    /** Where the playlist JSON files are (Parekoy/playlist); empty: under workDir. */
    public String playlistDir = "";
    /** 0.20: the shared Parekoy folder on the phone, and whether the app may use it (for the filter's messages). */
    public String sharedDir = "";
    public boolean storageAccess = true;

    public String describe() {
        return host + ":" + tcpPort + (udpPort != tcpPort ? "/" + udpPort : "")
                + (encrypted ? " (encrypted)" : "") + ", nick " + nickname
                + ", channel " + (channel == null || channel.trim().isEmpty() ? "(empty: auto follow)" : channel);
    }
}
