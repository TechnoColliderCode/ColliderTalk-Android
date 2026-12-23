package com.parekoy.android;

import com.parekoy.bot.BotConfig;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/** One saved server, with everything needed to start the bot on it. */
public class ServerProfile {
    /** 2 since 0.5 (empty Channel box by default). */
    static final int SCHEMA = 2;
    public String id = UUID.randomUUID().toString();
    public String name = "";
    public String host = "";
    public int tcpPort = 10333;
    public int udpPort = 10333;
    public boolean encrypted = false;
    public String nickname = "Parekoy";
    public String username = "";
    public String password = "";
    /** Empty: auto follow (the bot goes where the people are). "/" is the root channel.
     *  Versions 0.1 to 0.4 filled this box with "/" by themselves and also turned an empty box
     *  into "/" when the bot started, so auto follow never came on (fixed in 0.5). */
    public String channel = "";
    public String channelPassword = "";
    public int volume = 40;
    /** 0.9: xf, the seconds songs overlap (Python crossfade_seconds, 10 by default, 0 = off). */
    public double crossfade = 10;
    /** TeamTalk gender: 0 man, 256 woman, 4096 neutral. */
    public int gender = 4096;
    /** un: autoplay related songs when the queue runs out (saved when the user toggles it). */
    public boolean autoplay = false;
    /** 0.17 ytm / yt: search songs on YouTube Music (saved when the user switches). */
    public boolean ytm = false;
    /** 0.19 k (minutes, 0 off) and tm (Bot Clock voice pack), saved when changed. */
    public int timeAnnounce = 0;
    public int timePack = 0;
    /** Bot admins, comma-separated usernames or nicknames (Python's "Bot Admins" box).
     *  Only they can use st, lock, unlock and rs. */
    public String admins = "";
    /** Custom status set with st (saved, like Python). Empty: no status while nothing plays. */
    public String status = "";
    /** 1.4, Python's "MOTD:" box: a welcome message sent to the bot's channel as
     *  "Welcome <name>, <MOTD>" when someone comes into the bot's channel (once per person per run). Empty: off. */
    public String motd = "";
    /** 1.9: the bot's language on this server, "" = the app's (the phone's unless picked in More options). */
    public String language = "";
    /** 1.9.1, cm / "Send replies to the channel". */
    public boolean channelReplies = false;

    /** Python: admins_raw.split(','), each trimmed, empty ones dropped. */
    public static java.util.List<String> adminList(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        for (String a : raw.split(",")) if (!a.trim().isEmpty()) out.add(a.trim());
        return out;
    }

    public String title() {
        return name.trim().isEmpty() ? host : name.trim();
    }

    public String address() {
        return host + ":" + tcpPort + (udpPort != tcpPort ? "/" + udpPort : "");
    }

    public BotConfig toConfig() {
        BotConfig c = new BotConfig();
        c.host = host.trim();
        c.tcpPort = tcpPort;
        c.udpPort = udpPort;
        c.encrypted = encrypted;
        c.nickname = nickname.trim().isEmpty() ? "Parekoy" : nickname.trim();
        c.username = username;
        c.password = password;
        // Keep an empty box empty: that is what turns auto follow on. (0.4 changed it to "/" here,
        // which is why auto follow never worked on a phone.)
        c.channel = channel == null ? "" : channel.trim();
        c.channelPassword = channelPassword;
        c.volume = volume;
        c.crossfade = crossfade;
        c.statusMode = gender;
        c.autoplay = autoplay;
        c.ytm = ytm;
        c.timeAnnounce = timeAnnounce;
        c.timePack = timePack;
        c.admins = adminList(admins);
        c.status = status == null ? "" : status;
        c.motd = motd == null ? "" : motd;
        c.language = language == null ? "" : language;   // 1.9
        c.channelReplies = channelReplies;                 // 1.9.1
        return c;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("host", host);
        o.put("tcpPort", tcpPort);
        o.put("udpPort", udpPort);
        o.put("encrypted", encrypted);
        o.put("nickname", nickname);
        o.put("username", username);
        o.put("password", password);
        o.put("channel", channel);
        o.put("channelPassword", channelPassword);
        o.put("volume", volume);
        o.put("crossfade", crossfade);
        o.put("gender", gender);
        o.put("autoplay", autoplay);
        o.put("ytm", ytm);
        o.put("timeAnnounce", timeAnnounce);
        o.put("timePack", timePack);
        o.put("admins", admins);
        o.put("status", status);
        o.put("motd", motd);
        o.put("language", language == null ? "" : language);
        o.put("channel_replies", channelReplies);
        o.put("schema", SCHEMA);
        return o;
    }

    public static ServerProfile fromJson(JSONObject o) {
        ServerProfile p = new ServerProfile();
        p.id = o.optString("id", p.id);
        p.name = o.optString("name", "");
        p.host = o.optString("host", "");
        p.tcpPort = o.optInt("tcpPort", 10333);
        p.udpPort = o.optInt("udpPort", p.tcpPort);
        p.encrypted = o.optBoolean("encrypted", false);
        p.nickname = o.optString("nickname", "Parekoy");
        p.username = o.optString("username", "");
        p.password = o.optString("password", "");
        p.channel = o.optString("channel", "");
        // Saved by 0.1 to 0.4: "/" there was the form's own default, not something the user typed,
        // so it becomes empty (auto follow), the way the Python bot treats an empty autojoin.
        if (o.optInt("schema", 1) < 2 && p.channel.trim().equals("/")) p.channel = "";
        p.channelPassword = o.optString("channelPassword", "");
        p.volume = o.optInt("volume", 40);
        p.crossfade = o.optDouble("crossfade", 10);   // servers saved by 0.8 start at Python's 10 s
        p.gender = o.optInt("gender", 4096);
        p.autoplay = o.optBoolean("autoplay", false);
        p.ytm = o.optBoolean("ytm", false);
        p.timeAnnounce = o.optInt("timeAnnounce", 0);
        p.timePack = o.optInt("timePack", 0);
        p.admins = o.optString("admins", "");
        p.status = o.optString("status", "");
        p.motd = o.optString("motd", "");   // 1.4; servers saved before 1.4 have none (off)
        p.language = o.optString("language", "");   // 1.9; "" = the app's language
        p.channelReplies = o.optBoolean("channel_replies", false);   // 1.9.1
        return p;
    }
}
