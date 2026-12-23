package com.parekoy.bot;

import dk.bearware.AudioBlock;
import dk.bearware.AudioFormat;
import dk.bearware.Channel;
import dk.bearware.ClientEvent;
import dk.bearware.Constants;
import dk.bearware.IntPtr;
import dk.bearware.SoundDeviceConstants;
import dk.bearware.StreamType;
import dk.bearware.Subscription;
import dk.bearware.TTMessage;
import dk.bearware.TeamTalkBase;
import dk.bearware.TextMessage;
import dk.bearware.TextMsgType;
import dk.bearware.User;
import dk.bearware.UserState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * 0.21: the extras from Python's menu (Listen Mode, Mic Talk-Through, Full Server View and
 * Merge Server), copied from yt_streamer.pyw. One per bot. The screens call these from the UI
 * thread; everything that touches TeamTalk runs on the bot's own thread.
 */
public final class Premium {

    /** Where the channel's sound goes in Listen Mode (the phone's speaker on Android). */
    public interface PcmSink { void pcm(byte[] le16, int channels, int sampleRate, float gain); }

    /** The Full Server View screen, while it is open. */
    public interface Watcher {
        void serverChanged();
        void pm(String line);
    }

    /** Python's _announce: the operator's screen reader, when "Announce user activity" is on. */
    public interface Announcer { void announce(String text); }

    public interface Result { void done(boolean ok, String message); }

    public static final class Node {
        public final boolean channel;
        public final int id, depth;
        public final String label, name;
        Node(boolean channel, int id, int depth, String label, String name) {
            this.channel = channel; this.id = id; this.depth = depth; this.label = label; this.name = name;
        }
        @Override public String toString() { return label; }
    }

    private final ParekoyBot bot;

    Premium(ParekoyBot bot) { this.bot = bot; }

    // ------------------------------------------------------------------ Listen Mode

    private volatile boolean listenOn;
    private volatile PcmSink listenSink;
    private boolean audioOn;                // bot thread only
    private volatile long blocks;

    public boolean listenOn() { return listenOn; }
    public long audioBlocks() { return blocks; }

    /** Python enable_listen_mode / disable_listen_mode. Returns null, or why it can't. */
    public String setListen(boolean on, PcmSink sink) {
        if (on && bridgeTo != null)
            return "This server is in a Merge Server bridge right now. Stop the bridge first.";
        listenSink = on ? sink : null;
        listenOn = on;
        if (on) startPump(); else listenMix.clear();
        bot.postTask(this::syncAudio);
        bot.pfRef().log(on ? "Listen mode: ON (channel audio goes to this phone's speaker, volume " + bot.volume() + ")"
                : "Listen mode: OFF");
        return null;
    }

    // each person in the bot's channel, buffered on their own and mixed here (TeamTalk's own mixed
    // stream also has the bot's music in it, which Python's speaker output never had)
    private final java.util.concurrent.ConcurrentHashMap<Integer, LiveMix> listenMix = new java.util.concurrent.ConcurrentHashMap<>();
    private Thread pump;

    private synchronized void startPump() {
        if (pump != null && pump.isAlive()) return;
        pump = new Thread(() -> {
            long st = System.currentTimeMillis();
            for (long k = 0; listenOn; k++) {
                int frames = Player.SAMPLE_RATE / 50;          // 20 ms
                byte[] out = new byte[frames * Player.CHANNELS * 2];
                int got = 0;
                for (LiveMix m : listenMix.values()) got += m.mixInto(out, frames);
                PcmSink s = listenSink;
                if (got > 0 && s != null) {
                    // 1.9.30: Listen Mode follows the stream volume, so one volume drives both.
                    try { s.pcm(out, Player.CHANNELS, Player.SAMPLE_RATE, Player.gainFor(bot.volume())); }
                    catch (Throwable e) { bot.pfRef().log("Listen: speaker error: " + e); }
                }
                long w = st + (k + 1) * 20L - System.currentTimeMillis();
                if (w < -1000) { st = System.currentTimeMillis(); k = -1; w = 0; }
                if (w > 0) try { Thread.sleep(w); } catch (InterruptedException e) { return; }
            }
        }, "listen-pump");
        pump.setDaemon(true);
        pump.start();
    }

    // ------------------------------------------------------------------ Mic Talk-Through

    public final LiveMix mic = new LiveMix("mic");
    private volatile int micGainUi = 100;

    public int micGain() { return micGainUi; }

    /** Python set_mic_talk_gain (0-500 %, 100 = no change), applied live. */
    public void setMicGain(int ui) {
        micGainUi = Math.max(0, Math.min(500, ui));
        mic.setGain(LiveMix.micGain(micGainUi));
    }

    /** Python enable_mic_talkthrough / disable_mic_talkthrough. The app feeds mic.write(). */
    public void setMic(boolean on) {
        mic.setGain(LiveMix.micGain(micGainUi));
        mic.setOn(on);
        Player p = bot.playerRef();
        if (on) { p.addLive(mic); p.liveWoke(); } else p.removeLive(mic);
        bot.pfRef().log(on ? "Mic Talk-Through: ON (gain " + micGainUi + "%)" : "Mic Talk-Through: OFF");
    }

    /** Called by the mic reader with each block it records. */
    public void micPcm(short[] pcm, int n, int channels) {
        boolean was = mic.active();
        mic.write(pcm, n, channels);
        if (!was) bot.playerRef().liveWoke();
    }

    // ------------------------------------------------------------------ Merge Server (bridge)

    private volatile Premium bridgeTo;
    // this server's people, as they go out on the other server (on the other bot's player)
    private final java.util.concurrent.ConcurrentHashMap<Integer, LiveMix> bridgeOut = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile Player bridgePlayer;
    /** Where a new Start Bridge begins. 20 (Python's BRIDGE_DEFAULT_VOLUME) is 0.256 on the volume
     *  curve, about 12 dB below the source, so a fresh bridge played quieter than the server it came
     *  from. 32 is the closest the integer curve gets to unity, and bridgeGainFor() makes it exact. */
    public static final int BRIDGE_DEFAULT_VOLUME = 32;
    // 0.22: per bridge, like Python (both sides always hold the same values)
    private volatile int bridgeVol = BRIDGE_DEFAULT_VOLUME;   // Python's _listen_output_volume of a bridged bot
    private volatile boolean bridgeMuted;                      // Python bridge_muted (both directions)
    /** 2.5: this side only. Set, the people on this server are not heard on the other one, while
     *  the bridge stays up and the other direction keeps playing. Silence, not an attenuation. */
    private volatile boolean bridgeOutMuted;
    private volatile int premuteVol = BRIDGE_DEFAULT_VOLUME;   // Python _bridge_premute_volume

    public boolean bridged() { return bridgeTo != null; }
    /** Python get_bridge_volume: the bridged bot's volume (1 while muted, as Python sets it). */
    public int bridgeVolume() { return bridgeTo == null ? BRIDGE_DEFAULT_VOLUME : (bridgeMuted ? 1 : bridgeVol); }
    public boolean bridgeMuted() { return bridgeTo != null && bridgeMuted; }

    /** Python BotManager.start_bridge: two-way, each side's channel goes out on the other server.
     *  Returns null when bridged, else Python's reason. */
    public static String startBridge(ParekoyBot a, ParekoyBot b) {
        if (a == null || b == null || a == b) return "Select TWO different servers.";
        if (!a.isRunning() || !b.isRunning())
            return "Both servers must be CONNECTED (Running) before merging/bridging.";
        Premium pa = a.premium, pb = b.premium;
        if (pa.bridgeTo != null || pb.bridgeTo != null)
            return "One of the servers is already bridged to another server. Unbridge that one first.";
        if (pa.listenOn || pb.listenOn)
            return "One of the servers is in Listen Mode (personal headphones) \u2014 "
                    + "turn that off first before bridging, since they share the same slot.";
        for (Premium p : new Premium[]{pa, pb}) {
            p.bridgeVol = BRIDGE_DEFAULT_VOLUME;
            p.premuteVol = BRIDGE_DEFAULT_VOLUME;
            p.bridgeMuted = false;
            p.bridgeOutMuted = false;
        }
        pa.bridgePlayer = b.playerRef();
        pb.bridgePlayer = a.playerRef();
        pa.bridgeTo = pb;
        pb.bridgeTo = pa;
        for (Premium p : new Premium[]{pa, pb}) p.bot.postTask(p::syncAudio);
        String line = "Server Bridge (Merge Server) ENABLED between '" + a.cfgName() + "' and '" + b.cfgName() + "'.";
        a.pfRef().log(line);
        b.pfRef().log(line);
        return null;
    }

    /** Python's success message for Start Bridge. */
    public static String bridgedMessage(ParekoyBot a, ParekoyBot b) {
        return "'" + a.cfgName() + "' and '" + b.cfgName() + "' have been merged/bridged.";
    }

    /** Python stop_bridge: null when removed, else "There's no active bridge here." */
    public String stopBridge() {
        Premium other = bridgeTo;
        if (other == null) return "There's no active bridge here.";
        for (Premium p : new Premium[]{this, other}) {
            p.bridgeTo = null;
            p.bridgeMuted = false;
            p.bridgeOutMuted = false;
            p.bridgeVol = BRIDGE_DEFAULT_VOLUME;
            p.premuteVol = BRIDGE_DEFAULT_VOLUME;
            p.dropBridgeOut();
            p.bot.postTask(p::syncAudio);
        }
        bot.pfRef().log("Server Bridge (Merge Server) DISABLED.");
        return null;
    }

    public String bridgePartnerName() { Premium o = bridgeTo; return o == null ? "" : o.bot.cfgName(); }
    public ParekoyBot bridgePartner() { Premium o = bridgeTo; return o == null ? null : o.bot; }

    /** Python set_bridge_volume (1-100, same scale as Listen volume), both sides of this bridge.
     *  While muted it only becomes the volume Unmute goes back to (the bridge stays silent). */
    public String setBridgeVolume(int ui) {
        Premium other = bridgeTo;
        if (other == null) return "There's no active bridge here.";
        int v = Math.max(1, Math.min(100, ui));
        for (Premium p : new Premium[]{this, other}) {
            if (p.bridgeMuted) p.premuteVol = v; else p.bridgeVol = v;
            p.applyBridgeGain();
        }
        return null;
    }

    /** Python toggle_bridge_mute: both directions silent (or back), the bridge stays up. */
    public String toggleBridgeMute() {
        Premium other = bridgeTo;
        if (other == null) return "There's no active bridge here.";
        boolean now = !bridgeMuted;
        for (Premium p : new Premium[]{this, other}) {
            if (now) { p.premuteVol = p.bridgeVol; }
            else { p.bridgeVol = p.premuteVol; }
            p.bridgeMuted = now;
            p.applyBridgeGain();
        }
        bot.pfRef().log("Server Bridge (Merge Server) " + (now ? "MUTED" : "UNMUTED") + ".");
        return null;
    }

    /** The gain a bridge applies at this volume. The curve is LiveMix's listen volume, divided by
     *  its value at the default, so a brand new bridge is exactly unity: the music arriving on the
     *  other server is at the same level as the source instead of about 12 dB down. Every other
     *  volume keeps the same curve, only shifted by that one constant, so the slider feels the same. */
    static float bridgeGainFor(int vol) {
        return LiveMix.listenGain(vol) / LiveMix.listenGain(BRIDGE_DEFAULT_VOLUME);
    }

    /** The gain with a mute in the way: exactly zero, not a small number, so a muted direction is
     *  silent rather than merely quiet. */
    static float bridgeGainFor(int vol, boolean muted) {
        return muted ? 0f : bridgeGainFor(vol);
    }

    /** 2.5: mute just this side's direction. The people on this server stop being heard on the
     *  other one; the bridge stays up and the other direction plays as it was. The volume and its
     *  saved value are untouched, so unmuting comes back at the same level. */
    public String setBridgeOutMuted(boolean muted) {
        if (bridgeTo == null) return "There's no active bridge here.";
        bridgeOutMuted = muted;
        applyBridgeGain();
        return null;
    }

    public boolean bridgeOutMuted() { return bridgeTo != null && bridgeOutMuted; }

    private float bridgeGain() { return bridgeGainFor(bridgeVol, bridgeMuted || bridgeOutMuted); }

    private void applyBridgeGain() {
        float g = bridgeGain();
        for (LiveMix m : bridgeOut.values()) m.setGain(g);
    }

    private void dropBridgeOut() {
        Player pl = bridgePlayer;
        for (LiveMix m : bridgeOut.values()) { m.setOn(false); if (pl != null) pl.removeLive(m); }
        bridgeOut.clear();
    }

    private void dropUser(int uid) {
        listenMix.remove(uid);
        LiveMix m = bridgeOut.remove(uid);
        Player pl = bridgePlayer;
        if (m != null) { m.setOn(false); if (pl != null) pl.removeLive(m); }
    }

    // ------------------------------------------------------------------ audio from the channel

    private final Set<Integer> hearing = new HashSet<>();   // bot thread: people whose sound we get

    /** Bot thread: receive the sound of each person in the bot's channel while Listen Mode or a bridge needs it. */
    void syncAudio() {
        TeamTalkBase tt = bot.ttRef();
        if (tt == null) return;
        boolean need = (listenOn || bridgeTo != null || gemini != null) && bot.loggedIn();
        try {
            if (need && !audioOn) {
                // the virtual device: TeamTalk decodes for us, and nothing plays on its own
                // 2.7: opening or closing this device is serialized with insertAudioBlock, so the
                // audio queue can never be fed while the device underneath it is being rebuilt
                boolean opened;
                synchronized (bot.audioGate) {
                    opened = tt.initSoundOutputDevice(SoundDeviceConstants.TT_SOUNDDEVICE_ID_TEAMTALK_VIRTUAL);
                }
                if (!opened)
                    bot.pfRef().log("Channel audio: could not open TeamTalk's virtual sound output (may already be open)");
                audioOn = true;
                bot.pfRef().log("Channel audio on");
            } else if (!need && audioOn) {
                for (int uid : hearing) tt.enableAudioBlockEvent(uid, StreamType.STREAMTYPE_VOICE, false);
                hearing.clear();
                synchronized (bot.audioGate) { tt.closeSoundOutputDevice(); }
                audioOn = false;
                listenMix.clear();
                dropBridgeOut();
                bot.pfRef().log("Channel audio off");
                return;
            }
            if (!audioOn) return;
            int mine = tt.getMyChannelID(), me = bot.myId();
            Set<Integer> want = new HashSet<>();
            if (mine > 0) for (User u : users(tt)) if (u.nChannelID == mine && u.nUserID != me) want.add(u.nUserID);
            AudioFormat fmt = new AudioFormat();
            fmt.nAudioFmt = dk.bearware.AudioFileFormat.AFF_WAVE_FORMAT;
            fmt.nSampleRate = Player.SAMPLE_RATE;
            fmt.nChannels = Player.CHANNELS;
            for (int uid : want) if (!hearing.contains(uid)) {
                boolean ok = tt.enableAudioBlockEvent(uid, StreamType.STREAMTYPE_VOICE, fmt, true);
                if (!ok) ok = tt.enableAudioBlockEvent(uid, StreamType.STREAMTYPE_VOICE, true);
                if (ok) hearing.add(uid);
            }
            for (Integer uid : new ArrayList<>(hearing)) if (!want.contains(uid)) {
                tt.enableAudioBlockEvent(uid, StreamType.STREAMTYPE_VOICE, false);
                hearing.remove(uid);
                dropUser(uid);
                GeminiLive g = gemini;
                if (g != null) g.userGone(uid);
            }
        } catch (Throwable e) {
            bot.pfRef().log("Channel audio: " + e);
        }
    }

    /** 1.8: the Gemini voice chat that gets the channel's voices (null when none). */
    volatile GeminiLive gemini;
    private final Map<Integer, String> gemNicks = new java.util.concurrent.ConcurrentHashMap<>();

    /** 1.8: bot thread, as the bot stops: TeamTalk's channel audio off before TeamTalk is closed. */
    void closeAudio() {
        if (!audioOn) return;
        TeamTalkBase tt = bot.ttRef();
        try {
            for (int uid : hearing) tt.enableAudioBlockEvent(uid, StreamType.STREAMTYPE_VOICE, false);
            synchronized (bot.audioGate) { tt.closeSoundOutputDevice(); }
        } catch (Throwable ignored) { }
        hearing.clear();
        audioOn = false;
    }

    void setGemini(GeminiLive g) {
        gemini = g;
        gemNicks.clear();
        bot.postTask(this::syncAudio);
    }

    /** A nickname changed: Gemini gets the new one. */
    void forgetNick(int uid) { gemNicks.remove(uid); }

    private void onAudioBlock(TTMessage m) {
        TeamTalkBase tt = bot.ttRef();
        AudioBlock ab = tt.acquireUserAudioBlock(StreamType.STREAMTYPE_VOICE, m.nSource);
        if (ab == null || ab.lpRawAudio == null) return;
        int uid = m.nSource;
        if (uid == bot.myId() || uid == Constants.TT_MUXED_USERID || uid == Constants.TT_LOCAL_USERID) return;
        blocks++;
        GeminiLive g = gemini;
        if (g != null) {
            // 1.8: everyone in the bot's channel is heard by Gemini
            String n = gemNicks.get(uid);
            if (n == null) { n = nick(uid, "User " + uid); gemNicks.put(uid, n); }
            g.userAudio(uid, n, ab.lpRawAudio, ab.nChannels, ab.nSampleRate);
        }
        if (listenOn) {
            LiveMix lm = listenMix.computeIfAbsent(uid, k -> { LiveMix x = new LiveMix("listen-" + k); x.setOn(true); return x; });
            lm.writeBytes(ab.lpRawAudio, ab.nChannels, ab.nSampleRate);
        }
        Player pl = bridgePlayer;
        if (bridgeTo != null && pl != null) {
            LiveMix bm = bridgeOut.computeIfAbsent(uid, k -> {
                LiveMix x = new LiveMix("bridge-" + k);
                x.setGain(bridgeGain());
                x.setOn(true);
                pl.addLive(x);
                return x;
            });
            boolean was = bm.active();
            bm.writeBytes(ab.lpRawAudio, ab.nChannels, ab.nSampleRate);
            if (!was) pl.liveWoke();
        }
    }

    // ------------------------------------------------------------------ events

    private final CopyOnWriteArrayList<Watcher> watchers = new CopyOnWriteArrayList<>();
    private final Map<Integer, Integer> lastChan = new HashMap<>();
    private final Map<Integer, Result> pending = new HashMap<>();
    public static volatile Announcer announcer;
    public volatile boolean announceEvents;

    public void addWatcher(Watcher w) { watchers.addIfAbsent(w); }
    public void removeWatcher(Watcher w) { watchers.remove(w); }

    private void changed() { for (Watcher w : watchers) try { w.serverChanged(); } catch (Throwable ignored) { } }

    private void announce(String text) {
        if (!announceEvents) return;
        Announcer a = announcer;
        if (a != null) try { a.announce(text); } catch (Throwable ignored) { }
    }

    /** Bot thread, every event, before the bot's own handling. */
    void onEvent(TTMessage m) {
        switch (m.nClientEvent) {
            case ClientEvent.CLIENTEVENT_USER_AUDIOBLOCK:
                onAudioBlock(m);
                return;
            case ClientEvent.CLIENTEVENT_CON_LOST:
            case ClientEvent.CLIENTEVENT_CON_FAILED:
            case ClientEvent.CLIENTEVENT_CMD_MYSELF_KICKED:
            case ClientEvent.CLIENTEVENT_CMD_MYSELF_LOGGEDOUT:
                if (audioOn) {
                    try { synchronized (bot.audioGate) { bot.ttRef().closeSoundOutputDevice(); } } catch (Throwable ignored) { }
                    audioOn = false;
                }
                hearing.clear();
                listenMix.clear();
                dropBridgeOut();
                lastChan.clear();
                failPending("Not connected.");
                changed();
                return;
            case ClientEvent.CLIENTEVENT_CMD_MYSELF_LOGGEDIN:
                bot.postTask(this::syncAudio);
                changed();
                return;
            case ClientEvent.CLIENTEVENT_CMD_SUCCESS: {
                Result r = pending.remove(m.nSource);
                if (r != null) r.done(true, "ok");
                return;
            }
            case ClientEvent.CLIENTEVENT_CMD_ERROR: {
                Result r = pending.remove(m.nSource);
                if (r != null) r.done(false, m.clienterrormsg != null
                        ? "Server rejected it (Code " + m.clienterrormsg.nErrorNo + "): " + m.clienterrormsg.szErrorMsg
                        : "Server rejected it.");
                return;
            }
            case ClientEvent.CLIENTEVENT_CMD_USER_TEXTMSG: {
                TextMessage t = m.textmessage;
                if (t == null || t.nFromUserID == bot.myId()) return;
                String who = t.szFromUsername == null || t.szFromUsername.isEmpty() ? "User " + t.nFromUserID : t.szFromUsername;
                String content = t.szMessage == null ? "" : t.szMessage;
                if (t.nMsgType == TextMsgType.MSGTYPE_USER) {
                    announce("Private message from " + who + ": " + content);
                    recordPm(true, t.nFromUserID, nick(t.nFromUserID, who), content);
                } else if (t.nMsgType == TextMsgType.MSGTYPE_CHANNEL) {
                    announce("Channel message from " + who + ": " + content);
                }
                return;
            }
            case ClientEvent.CLIENTEVENT_CMD_USER_LOGGEDIN:
                if (m.user != null && m.user.nUserID != bot.myId()) announce(display(m.user) + " has logged in");
                changed();
                return;
            case ClientEvent.CLIENTEVENT_CMD_USER_LOGGEDOUT:
                if (m.user != null) {
                    lastChan.remove(m.user.nUserID);
                    voiceOff.remove(m.user.nUserID);
                    if (m.user.nUserID != bot.myId()) announce(display(m.user) + " has logged out");
                    if (audioOn) bot.postTask(this::syncAudio);
                }
                changed();
                return;
            case ClientEvent.CLIENTEVENT_CMD_USER_JOINED:
                if (m.user != null) {
                    Integer prev = lastChan.put(m.user.nUserID, m.user.nChannelID);
                    if (m.user.nUserID != bot.myId()) {
                        String nn = chanName(m.user.nChannelID);
                        if (prev != null && prev != 0 && prev != m.user.nChannelID)
                            announce(display(m.user) + " has left the channel and joined " + nn);
                        else if (prev == null || prev == 0)
                            announce(display(m.user) + " has joined " + nn);
                    }
                    if (audioOn) bot.postTask(this::syncAudio);
                }
                changed();
                return;
            case ClientEvent.CLIENTEVENT_CMD_USER_LEFT:
                if (audioOn) bot.postTask(this::syncAudio);
                changed();
                return;
            case ClientEvent.CLIENTEVENT_CMD_USER_UPDATE:
            case ClientEvent.CLIENTEVENT_USER_STATECHANGE:
            case ClientEvent.CLIENTEVENT_CMD_CHANNEL_NEW:
            case ClientEvent.CLIENTEVENT_CMD_CHANNEL_UPDATE:
            case ClientEvent.CLIENTEVENT_CMD_CHANNEL_REMOVE:
                changed();
                return;
            default:
        }
    }

    private void failPending(String why) {
        List<Result> l = new ArrayList<>(pending.values());
        pending.clear();
        for (Result r : l) r.done(false, why);
    }

    private void track(int cmd, Result r) {
        if (r == null) return;
        if (cmd <= 0) { r.done(false, "The command could not be sent (not connected?)."); return; }
        pending.put(cmd, r);
    }

    private String display(User u) {
        String n = u.szNickname != null && !u.szNickname.isEmpty() ? u.szNickname : u.szUsername;
        return n == null || n.isEmpty() ? "User " + u.nUserID : n;
    }

    private String nick(int uid, String fallback) {
        User u = new User();
        try { if (bot.ttRef().getUser(uid, u)) return display(u); } catch (Throwable ignored) { }
        return fallback;
    }

    private String chanName(int cid) {
        Channel c = new Channel();
        try {
            if (bot.ttRef().getChannel(cid, c)) {
                if (c.szName != null && !c.szName.isEmpty()) return c.szName;
                if (cid == bot.ttRef().getRootChannelID()) return serverName(bot.ttRef());
            }
        } catch (Throwable ignored) { }
        return "channel " + cid;
    }

    // ------------------------------------------------------------------ PM log (Python _pm_log)

    private final List<String> pmLog = new ArrayList<>();

    private void recordPm(boolean in, int uid, String name, String text) {
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
        String who = name == null || name.isEmpty() ? "User " + uid : name;
        String line = in ? "[" + ts + "] " + who + " \u2192 You (PM): " + text : "[" + ts + "] You \u2192 " + who + ": " + text;
        synchronized (pmLog) { pmLog.add(line); while (pmLog.size() > 500) pmLog.remove(0); }
        for (Watcher w : watchers) try { w.pm(line); } catch (Throwable ignored) { }
    }

    /** The last 100 lines, like Python's _load_pm_history. */
    public List<String> pmHistory() {
        synchronized (pmLog) { return new ArrayList<>(pmLog.subList(Math.max(0, pmLog.size() - 100), pmLog.size())); }
    }

    // ------------------------------------------------------------------ Full Server View

    private <T> T onBot(java.util.concurrent.Callable<T> c, T fallback) {
        FutureTask<T> f = new FutureTask<>(c);
        bot.postTask(f);
        try { return f.get(3, TimeUnit.SECONDS); } catch (Throwable e) { return fallback; }
    }

    private static User[] users(TeamTalkBase tt) {
        IntPtr n = new IntPtr();
        if (!tt.getServerUsers(null, n) || n.value <= 0) return new User[0];
        User[] u = new User[n.value];
        for (int i = 0; i < u.length; i++) u[i] = new User();
        if (!tt.getServerUsers(u, n)) return new User[0];
        return Arrays.copyOf(u, Math.min(u.length, n.value));
    }

    private static Channel[] channels(TeamTalkBase tt) {
        IntPtr n = new IntPtr();
        if (!tt.getServerChannels(null, n) || n.value <= 0) return new Channel[0];
        Channel[] c = new Channel[n.value];
        for (int i = 0; i < c.length; i++) c[i] = new Channel();
        if (!tt.getServerChannels(c, n)) return new Channel[0];
        return Arrays.copyOf(c, Math.min(c.length, n.value));
    }

    /** Python _user_label. */
    static String userLabel(User u) {
        String name = u.szNickname != null && !u.szNickname.isEmpty() ? u.szNickname
                : (u.szUsername != null && !u.szUsername.isEmpty() ? u.szUsername : "User " + u.nUserID);
        boolean talking = (u.uUserState & UserState.USERSTATE_VOICE) != 0;
        boolean muted = (u.uUserState & UserState.USERSTATE_MUTE_VOICE) != 0;
        List<String> parts = new ArrayList<>();
        parts.add(talking ? "\uD83D\uDDE3\uFE0F Talking" : "\uD83D\uDD08 Not speaking");
        if (muted) parts.add("\uD83D\uDD07 Muted");
        if (u.szStatusMsg != null && !u.szStatusMsg.isEmpty()) parts.add("MSG: " + u.szStatusMsg);
        return name + "  [" + String.join(" | ", parts) + "]";
    }

    /** The channel tree, channels first then their users, in Python's order (by name). */
    public List<Node> tree() {
        return onBot(() -> {
            TeamTalkBase tt = bot.ttRef();
            List<Node> out = new ArrayList<>();
            if (tt == null || !bot.loggedIn()) return out;
            Channel[] chans = channels(tt);
            User[] us = users(tt);
            int root = tt.getRootChannelID();
            int mine = tt.getMyChannelID();
            Map<Integer, List<Channel>> kids = new HashMap<>();
            for (Channel c : chans) kids.computeIfAbsent(c.nParentID, k -> new ArrayList<>()).add(c);
            for (List<Channel> l : kids.values()) l.sort((x, y) -> String.valueOf(x.szName).compareToIgnoreCase(String.valueOf(y.szName)));
            Map<Integer, List<User>> inChan = new HashMap<>();
            for (User u : us) if (u.nChannelID > 0) inChan.computeIfAbsent(u.nChannelID, k -> new ArrayList<>()).add(u);
            for (List<User> l : inChan.values()) l.sort((x, y) -> display(x).compareToIgnoreCase(display(y)));
            Channel rc = null;
            for (Channel c : chans) if (c.nChannelID == root) rc = c;
            if (rc != null) addChannel(out, rc, 0, root, mine, kids, inChan, tt);
            return out;
        }, new ArrayList<>());
    }

    private void addChannel(List<Node> out, Channel c, int depth, int root, int mine, Map<Integer, List<Channel>> kids,
                            Map<Integer, List<User>> inChan, TeamTalkBase tt) {
        String name = c.szName == null || c.szName.isEmpty() ? (c.nChannelID == root ? serverName(tt) : "(no name)") : c.szName;
        String label = c.nChannelID == mine ? "\uD83E\uDD16 " + name + " (bot is here)" : name;
        out.add(new Node(true, c.nChannelID, depth, label, name));
        for (User u : inChan.getOrDefault(c.nChannelID, new ArrayList<>()))
            out.add(new Node(false, u.nUserID, depth + 1, userLabel(u), display(u)));
        for (Channel k : kids.getOrDefault(c.nChannelID, new ArrayList<>()))
            if (k.nChannelID != c.nChannelID) addChannel(out, k, depth + 1, root, mine, kids, inChan, tt);
    }

    private static String serverName(TeamTalkBase tt) {
        try {
            dk.bearware.ServerProperties sp = new dk.bearware.ServerProperties();
            if (tt.getServerProperties(sp) && sp.szServerName != null && !sp.szServerName.isEmpty()) return sp.szServerName;
        } catch (Throwable ignored) { }
        return "(no name)";
    }

    /** Channel paths for Python's "Move to Another Channel..." list: {id, path}. */
    public List<String[]> channelPaths() {
        return onBot(() -> {
            List<String[]> out = new ArrayList<>();
            TeamTalkBase tt = bot.ttRef();
            if (tt == null) return out;
            for (Channel c : channels(tt)) {
                String p = tt.getChannelPath(c.nChannelID);
                out.add(new String[]{String.valueOf(c.nChannelID), p == null || p.isEmpty() ? "#" + c.nChannelID : p});
            }
            out.sort((a, b) -> a[1].compareToIgnoreCase(b[1]));
            return out;
        }, new ArrayList<>());
    }

    public boolean channelHasPassword(int cid) {
        return onBot(() -> { Channel c = new Channel(); return bot.ttRef().getChannel(cid, c) && c.bPassword; }, false);
    }

    /** "Join This Channel". */
    public void join(int cid, String password, Result r) {
        bot.postTask(() -> {
            // 1.9.22: while the bot was reconnecting this threw inside the bot loop, so the menu
            // just closed and nothing was said. Say it instead.
            if (!bot.loggedIn()) { if (r != null) r.done(false, "Not connected."); return; }
            int cmd;
            try { cmd = bot.ttRef().doJoinChannelByID(cid, password == null ? "" : password); }
            catch (Throwable e) { if (r != null) r.done(false, "Could not join that channel: " + e); return; }
            bot.pfRef().log("Server Browser: bot is joining channel #" + cid);
            bot.pinChannel(cid);
            track(cmd, r);
        });
    }

    public boolean isFollowing(int uid) { return bot.followingUid() == uid && uid != 0; }

    /** Follow This User / Stop Following. */
    public void toggleFollow(int uid, Result r) {
        bot.postTask(() -> { String s = bot.toggleFollowFromPanel(uid); if (r != null) r.done(true, s); });
    }

    public void move(int uid, int cid, Result r) {
        bot.postTask(() -> {
            if (!bot.loggedIn()) { if (r != null) r.done(false, "Not connected."); return; }   // 1.9.22, as in join
            int cmd;
            try { cmd = bot.ttRef().doMoveUser(uid, cid); }
            catch (Throwable e) { if (r != null) r.done(false, "Could not move that user: " + e); return; }
            bot.pfRef().log("Server Browser: moved " + nick(uid, "User " + uid) + " to channel #" + cid + " (context menu).");
            track(cmd, r);
        });
    }

    public void kickFromChannel(int uid, Result r) {
        bot.postTask(() -> {
            User u = new User();
            if (!bot.ttRef().getUser(uid, u) || u.nChannelID <= 0) { if (r != null) r.done(false, "That user is not in a channel."); return; }
            int cmd = bot.ttRef().doKickUser(uid, u.nChannelID);
            bot.pfRef().log("Server Browser: kicked " + display(u) + " from channel #" + u.nChannelID + " (context menu).");
            track(cmd, r);
        });
    }

    public void kickFromServer(int uid, Result r) {
        bot.postTask(() -> {
            String n = nick(uid, "User " + uid);
            int cmd = bot.ttRef().doKickUser(uid, 0);
            bot.pfRef().log("Server Browser: kicked " + n + " from the WHOLE SERVER (context menu).");
            track(cmd, r);
        });
    }

    /** Manual Jail / Release > Jail... */
    public void jail(int uid, int minutes, String reason, Result r) {
        bot.postTask(() -> {
            if (uid == bot.myId()) { r.done(false, "I can't jail myself."); return; }
            bot.jailRef().sendToJailManual(uid, minutes, reason == null ? "" : reason, s -> r.done(true, s));
        });
    }

    /** Everyone in jail: {key, "nick (~Xm Ys left)"}. */
    public List<String[]> jailed() { return onBot(() -> bot.jailRef().entries(), new ArrayList<>()); }

    public void release(String key, Result r) {
        bot.postTask(() -> { String err = bot.jailRef().release(key, ""); r.done(err == null, err == null ? "Released." : err); });
    }

    public void editJail(String key, int delta, String reason, Result r) {
        bot.postTask(() -> { String s = bot.jailRef().edit(key, delta, reason); r.done(true, s); });
    }

    private final Set<Integer> voiceOff = new HashSet<>();

    public boolean voiceUnsubscribed(int uid) { synchronized (voiceOff) { return voiceOff.contains(uid); } }

    /** Python toggle_voice_unsubscribe: stop hearing them (or hear them again). */
    public void toggleVoice(int uid, Result r) {
        bot.postTask(() -> {
            TeamTalkBase tt = bot.ttRef();
            boolean off;
            synchronized (voiceOff) { off = voiceOff.contains(uid); }
            int cmd = off ? tt.doSubscribe(uid, Subscription.SUBSCRIBE_VOICE) : tt.doUnsubscribe(uid, Subscription.SUBSCRIBE_VOICE);
            if (cmd > 0) synchronized (voiceOff) { if (off) voiceOff.remove(uid); else voiceOff.add(uid); }
            String n = nick(uid, "User " + uid);
            bot.pfRef().log("Server Browser: " + (off ? "subscribed to" : "unsubscribed from") + " " + n + "'s voice.");
            track(cmd, (ok, msg) -> r.done(ok, ok ? (off ? "You can hear " + n + " again." : "You won't hear " + n + " anymore.") : msg));
        });
    }

    /** Python _find_user_id_by_name: nickname or username, exact first, then the start of a name. */
    private int findUser(String name) {
        String n = name.trim().toLowerCase(java.util.Locale.ROOT);
        User[] us = users(bot.ttRef());
        for (User u : us) if (n.equals(lc(u.szNickname)) || n.equals(lc(u.szUsername))) return u.nUserID;
        for (User u : us) if (lc(u.szNickname).startsWith(n) || lc(u.szUsername).startsWith(n)) return u.nUserID;
        for (User u : us) if (lc(u.szNickname).contains(n) || lc(u.szUsername).contains(n)) return u.nUserID;
        return 0;
    }

    private static String lc(String s) { return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT); }

    /** The PM box: to a user, or (blank To) to the bot's channel. */
    public void sendPm(String to, String text, Result r) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return;
        bot.postTask(() -> {
            TeamTalkBase tt = bot.ttRef();
            if (tt == null || !bot.loggedIn()) { r.done(false, "Not connected."); return; }
            if (to == null || to.trim().isEmpty()) {
                int ch = tt.getMyChannelID();
                if (ch <= 0) { r.done(false, "The bot is not in a channel."); return; }
                bot.sendText(TextMsgType.MSGTYPE_CHANNEL, 0, ch, t);
                r.done(true, "ok");
                return;
            }
            int uid = findUser(to);
            if (uid == 0) { r.done(false, "Could not find an online user matching '" + to.trim() + "'."); return; }
            bot.sendText(TextMsgType.MSGTYPE_USER, uid, 0, t);
            recordPm(false, uid, nick(uid, to.trim()), t);
            r.done(true, "ok");
        });
    }

    public String botDisplayName() {
        return onBot(() -> nick(bot.myId(), bot.cfgName()), bot.cfgName());
    }

    /** Python send_broadcast_message: to the whole server, as the bot. */
    public void broadcast(String text, Result r) {
        bot.postTask(() -> {
            TeamTalkBase tt = bot.ttRef();
            if (tt == null || !bot.loggedIn()) { r.done(false, "Not connected."); return; }
            TextMessage msg = new TextMessage();
            msg.nMsgType = TextMsgType.MSGTYPE_BROADCAST;
            msg.szMessage = text;
            msg.bMore = false;
            track(tt.doTextMessage(msg), r);
        });
    }

    /** Upload File...: always to the bot's own channel; the copy is deleted afterwards. */
    public void upload(java.io.File f, Result r) {
        bot.postTask(() -> bot.uploadFromPanel(f, r));
    }
}
