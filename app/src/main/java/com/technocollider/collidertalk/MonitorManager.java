package com.technocollider.collidertalk;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.text.TextUtils;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import dk.bearware.Channel;
import dk.bearware.ClientErrorMsg;
import dk.bearware.TeamTalk5;
import dk.bearware.TeamTalkBase;
import dk.bearware.TextMessage;
import dk.bearware.TextMsgType;
import dk.bearware.User;
import dk.bearware.UserAccount;
import dk.bearware.events.ClientEventListener;
import dk.bearware.events.TeamTalkEventHandler;

/**
 * The TTCom monitor feature, ported from the Windows ColliderTalk.
 * A monitor is a silent TeamTalk login (client name "ColliderTalk Monitor") that watches
 * one server: who logs in, who joins channels, and the messages. Direct Messages on the
 * home screen go through these monitors.
 */
public class MonitorManager {

    public interface Listener {
        /** A monitor changed state, a user came or left, or a log line was added. */
        void onMonitorsChanged();

        /** A private message arrived on a monitor. */
        void onMonitorDm(String monitorId, String monitorName, String username,
                         String displayName, String text);
    }

    public static class OnlineUser {
        public String monitorId;
        public String monitorName;
        public String host;
        public int tcpPort;
        public int userId;
        public String username;
        public String nickname;
        public String channel;
        public String displayName;
    }

    private static MonitorManager instance;

    private final Context app;
    private final MonitorStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread;
    private final Handler worker;
    private final Map<String, Mon> running = new HashMap<>();
    private final Set<String> pausedByCall = new HashSet<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private boolean autoStarted = false;

    public static synchronized MonitorManager get(Context c) {
        if (instance == null) {
            instance = new MonitorManager(c.getApplicationContext());
        }
        return instance;
    }

    private MonitorManager(Context app) {
        this.app = app;
        this.store = new MonitorStore(app);
        thread = new HandlerThread("ttcom-monitors");
        thread.start();
        worker = new Handler(thread.getLooper());
        try {
            TeamTalk5.loadLibrary();
            if (!TextUtils.isEmpty(BuildConfig.TEAMTALK_REG_NAME)
                    && !TextUtils.isEmpty(BuildConfig.TEAMTALK_REG_KEY)) {
                TeamTalk5.setLicenseInformation(
                        BuildConfig.TEAMTALK_REG_NAME, BuildConfig.TEAMTALK_REG_KEY);
            }
        } catch (Throwable ignored) {
        }
    }

    public MonitorStore store() {
        return store;
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) {
            listeners.add(l);
        }
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void notifyChanged() {
        main.post(() -> {
            for (Listener l : listeners) {
                l.onMonitorsChanged();
            }
        });
    }

    private void notifyDm(String monitorId, String monitorName, String username,
                          String displayName, String text) {
        main.post(() -> {
            for (Listener l : listeners) {
                l.onMonitorDm(monitorId, monitorName, username, displayName, text);
            }
        });
    }

    /** Starts monitors that had Auto-Login on. Called once when the app opens. */
    public void autoStart() {
        synchronized (this) {
            if (autoStarted) {
                return;
            }
            autoStarted = true;
        }
        for (MonitorStore.Monitor m : store.load()) {
            if (m.autoLogin && !TextUtils.isEmpty(m.host)) {
                start(m.id);
            }
        }
    }

    public void start(String id) {
        MonitorStore.Monitor m = store.get(id);
        if (m == null || TextUtils.isEmpty(m.host)) {
            return;
        }
        synchronized (this) {
            Mon existing = running.get(id);
            if (existing != null) {
                existing.shouldRun = true;
                return;
            }
            Mon mon = new Mon(m);
            running.put(id, mon);
            worker.post(mon::connect);
        }
        notifyChanged();
    }

    public void stop(String id) {
        Mon mon;
        synchronized (this) {
            mon = running.remove(id);
            pausedByCall.remove(id);
        }
        if (mon != null) {
            mon.shouldRun = false;
            worker.post(mon::shutdown);
        }
        notifyChanged();
    }

    public void restart(String id) {
        stop(id);
        start(id);
    }

    public boolean isRunning(String id) {
        synchronized (this) {
            return running.containsKey(id) || pausedByCall.contains(id);
        }
    }

    /**
     * Pauses monitors that use the same server and account as the call the user just
     * joined. Many servers allow only one login per username.
     */
    public List<String> pauseConflicts(String host, int tcpPort, String username) {
        List<String> paused = new ArrayList<>();
        if (TextUtils.isEmpty(host) || TextUtils.isEmpty(username)) {
            return paused;
        }
        for (MonitorStore.Monitor m : store.load()) {
            Mon mon;
            synchronized (this) {
                mon = running.get(m.id);
            }
            if (mon == null) {
                continue;
            }
            if (m.username == null || !m.username.equalsIgnoreCase(username)) {
                continue;
            }
            if (m.host == null || !m.host.trim().equalsIgnoreCase(host.trim())) {
                continue;
            }
            if (m.tcpPort != tcpPort) {
                continue;
            }
            synchronized (this) {
                running.remove(m.id);
                pausedByCall.add(m.id);
            }
            mon.shouldRun = false;
            worker.post(mon::shutdown);
            paused.add(m.title());
        }
        if (!paused.isEmpty()) {
            notifyChanged();
        }
        return paused;
    }

    /** Starts again the monitors that were paused while the call was connected. */
    public void resumePaused() {
        List<String> ids;
        synchronized (this) {
            ids = new ArrayList<>(pausedByCall);
            pausedByCall.clear();
        }
        for (String id : ids) {
            start(id);
        }
    }

    public String state(String id) {
        Mon mon;
        synchronized (this) {
            if (pausedByCall.contains(id)) {
                return "Paused (same account as your call)";
            }
            mon = running.get(id);
        }
        if (mon == null) {
            return "Not running";
        }
        return mon.state == null ? "Connecting..." : mon.state;
    }

    public List<String> logLines(String id) {
        Mon mon;
        synchronized (this) {
            mon = running.get(id);
        }
        if (mon == null) {
            List<String> l = new ArrayList<>();
            l.add("Not running");
            return l;
        }
        return mon.log;
    }

    /** Users seen by all online monitors, sorted by display name. */
    public List<OnlineUser> users() {
        List<Mon> list;
        synchronized (this) {
            list = new ArrayList<>(running.values());
        }
        List<OnlineUser> out = new ArrayList<>();
        for (Mon mon : list) {
            TeamTalkBase tt = mon.client;
            if (!mon.online || tt == null) {
                continue;
            }
            int myId;
            try {
                myId = tt.getMyUserID();
            } catch (Throwable t) {
                continue;
            }
            for (User u : new ArrayList<>(mon.users.values())) {
                if (u.nUserID == myId) {
                    continue;
                }
                OnlineUser ou = new OnlineUser();
                ou.monitorId = mon.m.id;
                ou.monitorName = mon.m.title();
                ou.host = mon.m.host;
                ou.tcpPort = mon.m.tcpPort;
                ou.userId = u.nUserID;
                ou.username = u.szUsername == null ? "" : u.szUsername;
                ou.nickname = u.szNickname == null ? "" : u.szNickname;
                ou.displayName = displayName(u);
                Channel c = mon.channels.get(u.nChannelID);
                ou.channel = c != null && c.szName != null ? c.szName : "";
                out.add(ou);
            }
        }
        Collections.sort(out, (a, b) ->
                a.displayName.toLowerCase(Locale.ROOT)
                        .compareTo(b.displayName.toLowerCase(Locale.ROOT)));
        return out;
    }

    public OnlineUser findUser(String monitorId, String username) {
        if (username == null) {
            return null;
        }
        for (OnlineUser u : users()) {
            if (u.monitorId.equals(monitorId) && username.equalsIgnoreCase(u.username)) {
                return u;
            }
        }
        return null;
    }

    /** Sends a direct message through the monitor that sees the user. */
    public boolean sendDm(String monitorId, int userId, String username, String text) {
        Mon mon;
        synchronized (this) {
            mon = running.get(monitorId);
        }
        if (mon == null || !mon.online || mon.client == null || !mon.loggedIn) {
            return false;
        }
        TextMessage msg = new TextMessage();
        msg.nMsgType = TextMsgType.MSGTYPE_USER;
        msg.nToUserID = userId;
        msg.szMessage = text;
        int cmdid;
        try {
            cmdid = mon.client.doTextMessage(msg);
        } catch (Throwable t) {
            return false;
        }
        if (cmdid <= 0) {
            return false;
        }
        MonitorStore.DmMessage d = new MonitorStore.DmMessage();
        d.sender = "You";
        d.message = text;
        d.me = true;
        d.ts = System.currentTimeMillis();
        store.addDmMessage(monitorId, username, d);
        return true;
    }

    private static String displayName(User u) {
        if (!TextUtils.isEmpty(u.szNickname)) {
            return u.szNickname;
        }
        if (!TextUtils.isEmpty(u.szUsername)) {
            return u.szUsername;
        }
        return "#" + u.nUserID;
    }

    private void kick(String id) {
        Mon mon;
        synchronized (this) {
            mon = running.remove(id);
        }
        if (mon != null) {
            mon.shouldRun = false;
            worker.post(mon::shutdown);
        }
        notifyChanged();
    }

    /** One running monitor. All TeamTalk calls run on the monitor worker thread. */
    private final class Mon implements
            ClientEventListener.OnConnectSuccessListener,
            ClientEventListener.OnConnectFailedListener,
            ClientEventListener.OnConnectionLostListener,
            ClientEventListener.OnCmdMyselfLoggedInListener,
            ClientEventListener.OnCmdMyselfLoggedOutListener,
            ClientEventListener.OnCmdUserLoggedInListener,
            ClientEventListener.OnCmdUserLoggedOutListener,
            ClientEventListener.OnCmdUserUpdateListener,
            ClientEventListener.OnCmdUserJoinedChannelListener,
            ClientEventListener.OnCmdUserLeftChannelListener,
            ClientEventListener.OnCmdUserTextMessageListener,
            ClientEventListener.OnCmdChannelNewListener,
            ClientEventListener.OnCmdChannelUpdateListener,
            ClientEventListener.OnCmdChannelRemoveListener,
            ClientEventListener.OnCmdErrorListener {

        final MonitorStore.Monitor m;
        final java.util.concurrent.ConcurrentHashMap<Integer, User> users =
                new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.ConcurrentHashMap<Integer, Channel> channels =
                new java.util.concurrent.ConcurrentHashMap<>();
        final List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.US);
        TeamTalkBase client;
        TeamTalkEventHandler handler;
        volatile boolean shouldRun = true;
        volatile boolean online = false;
        volatile boolean loggedIn = false;
        volatile String state = "Not running";
        boolean joined = false;
        boolean hadOnline = false;
        Runnable poller;
        Runnable retry;

        Mon(MonitorStore.Monitor m) {
            this.m = m;
        }

        void addLog(String text) {
            log.add(time.format(new Date()) + " " + text);
            while (log.size() > 200) {
                log.remove(0);
            }
            notifyChanged();
        }

        void setState(String s) {
            state = s;
            notifyChanged();
        }

        boolean ev(String key) {
            return m.eventOn(key);
        }

        void connect() {
            if (!shouldRun) {
                return;
            }
            cleanupClient();
            setState("Connecting...");
            try {
                client = new TeamTalk5();
                handler = new TeamTalkEventHandler();
                handler.registerOnConnectSuccessListener(this, true);
                handler.registerOnConnectFailedListener(this, true);
                handler.registerOnConnectionLostListener(this, true);
                handler.registerOnCmdMyselfLoggedIn(this, true);
                handler.registerOnCmdMyselfLoggedOut(this, true);
                handler.registerOnCmdUserLoggedIn(this, true);
                handler.registerOnCmdUserLoggedOut(this, true);
                handler.registerOnCmdUserUpdate(this, true);
                handler.registerOnCmdUserJoinedChannel(this, true);
                handler.registerOnCmdUserLeftChannel(this, true);
                handler.registerOnCmdUserTextMessage(this, true);
                handler.registerOnCmdChannelNew(this, true);
                handler.registerOnCmdChannelUpdate(this, true);
                handler.registerOnCmdChannelRemove(this, true);
                handler.registerOnCmdError(this, true);
                poller = new Runnable() {
                    @Override
                    public void run() {
                        if (client == null) {
                            return;
                        }
                        try {
                            if (handler != null) {
                                while (handler.processEvent(client, 0)) {
                                    // drain queued TeamTalk events
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        if (client != null && shouldRun) {
                            worker.postDelayed(this, 100);
                        }
                    }
                };
                worker.post(poller);
                if (!client.connect(m.host.trim(), m.tcpPort, m.udpPort, 0, 0, m.encrypted)) {
                    addLog("Could not start the connection to " + m.host);
                    setState("Waiting to retry...");
                    scheduleRetry(10000);
                }
            } catch (Throwable t) {
                addLog("Connection error: " + t.getMessage());
                setState("Waiting to retry...");
                scheduleRetry(10000);
            }
        }

        void cleanupClient() {
            if (handler != null) {
                try {
                    handler.unregisterListener(this);
                } catch (Throwable ignored) {
                }
                handler = null;
            }
            if (client != null) {
                try {
                    client.disconnect();
                    client.closeTeamTalk();
                } catch (Throwable ignored) {
                }
                client = null;
            }
            poller = null;
            loggedIn = false;
            joined = false;
        }

        void scheduleRetry(long ms) {
            if (!shouldRun) {
                return;
            }
            if (retry != null) {
                worker.removeCallbacks(retry);
            }
            retry = () -> {
                if (shouldRun) {
                    connect();
                }
            };
            worker.postDelayed(retry, ms);
        }

        void shutdown() {
            shouldRun = false;
            if (retry != null) {
                worker.removeCallbacks(retry);
                retry = null;
            }
            boolean wasOnline = online;
            online = false;
            cleanupClient();
            if (wasOnline) {
                addLog("Monitor stopped");
            }
            notifyChanged();
        }

        String name() {
            return m.title();
        }

        void joinChannel() {
            if (client == null) {
                return;
            }
            int chanId = 0;
            String path = m.channel == null ? "" : m.channel.trim();
            if (!path.isEmpty()) {
                try {
                    chanId = client.getChannelIDFromPath(path);
                } catch (Throwable ignored) {
                }
                if (chanId <= 0) {
                    String want = path.toLowerCase(Locale.ROOT).replace("/", "");
                    for (Channel c : channels.values()) {
                        if (c.szName != null
                                && c.szName.toLowerCase(Locale.ROOT).contains(want)) {
                            chanId = c.nChannelID;
                            break;
                        }
                    }
                }
            }
            if (chanId <= 0) {
                chanId = client.getRootChannelID();
            }
            if (chanId > 0) {
                client.doJoinChannelByID(chanId,
                        m.channelPassword == null ? "" : m.channelPassword);
            }
        }

        @Override
        public void onConnectSuccess() {
            setState("Logging in...");
            String nick = m.nick();
            int cmdid = client.doLoginEx(nick, m.username == null ? "" : m.username,
                    m.password == null ? "" : m.password, "ColliderTalk Monitor");
            if (cmdid < 0) {
                addLog("Login could not start");
                setState("Waiting to retry...");
                scheduleRetry(15000);
            }
        }

        @Override
        public void onConnectFailed() {
            addLog("Connection to " + m.host + " failed");
            setState("Waiting to retry...");
            scheduleRetry(10000);
        }

        @Override
        public void onConnectionLost() {
            if (hadOnline && ev("connection_lost")) {
                addLog(name() + ": connection to " + m.host + " was lost");
            }
            online = false;
            loggedIn = false;
            joined = false;
            users.clear();
            setState("Waiting to retry...");
            notifyChanged();
            cleanupClient();
            scheduleRetry(5000);
        }

        @Override
        public void onCmdMyselfLoggedIn(int myUserId, UserAccount account) {
            loggedIn = true;
            online = true;
            try {
                client.doChangeStatus(m.statusMode,
                        m.statusMsg == null ? "" : m.statusMsg);
            } catch (Throwable ignored) {
            }
            if (ev("user_login")) {
                addLog(m.nick() + " logged in to " + name());
            }
            if (hadOnline && ev("connection_restored")) {
                addLog(name() + ": back online at " + m.host);
            }
            hadOnline = true;
            setState("Online");
            joinChannel();
            notifyChanged();
        }

        @Override
        public void onCmdMyselfLoggedOut() {
            loggedIn = false;
            online = false;
            setState("Waiting to retry...");
            notifyChanged();
        }

        private String display(User u) {
            return MonitorManager.displayName(u);
        }

        private String channelName(int id) {
            Channel c = channels.get(id);
            return c != null && c.szName != null ? c.szName : "#" + id;
        }

        @Override
        public void onCmdUserLoggedIn(User user) {
            users.put(user.nUserID, user);
            boolean me = client != null && user.nUserID == client.getMyUserID();
            if (!me && ev("user_login")) {
                addLog(display(user) + " logged in to " + name());
            }
            if (me) {
                joinChannel();
            }
            notifyChanged();
        }

        @Override
        public void onCmdUserLoggedOut(User user) {
            users.remove(user.nUserID);
            boolean me = client != null && user.nUserID == client.getMyUserID();
            if (!me && ev("user_logout")) {
                addLog(display(user) + " logged out of " + name());
            }
            notifyChanged();
        }

        @Override
        public void onCmdUserUpdate(User user) {
            users.put(user.nUserID, user);
            notifyChanged();
        }

        @Override
        public void onCmdUserJoinedChannel(User user) {
            users.put(user.nUserID, user);
            boolean me = client != null && user.nUserID == client.getMyUserID();
            if (me) {
                if (!joined) {
                    joined = true;
                    notifyChanged();
                }
                return;
            }
            if (ev("user_join_channel")) {
                addLog(display(user) + " joined " + channelName(user.nChannelID)
                        + " on " + name());
            }
            notifyChanged();
        }

        @Override
        public void onCmdUserLeftChannel(int channelId, User user) {
            users.put(user.nUserID, user);
            boolean me = client != null && user.nUserID == client.getMyUserID();
            if (!me && ev("user_leave_channel")) {
                addLog(display(user) + " left a channel on " + name());
            }
            notifyChanged();
        }

        @Override
        public void onCmdUserTextMessage(TextMessage msg) {
            if (msg == null || msg.szMessage == null) {
                return;
            }
            String text = msg.szMessage;
            User u = users.get(msg.nFromUserID);
            boolean me = client != null && msg.nFromUserID == client.getMyUserID();
            String senderName = me ? "You" : (u != null ? display(u) : msg.szFromUsername);
            String senderUsername = u != null ? u.szUsername : msg.szFromUsername;
            if (msg.nMsgType == TextMsgType.MSGTYPE_USER) {
                String mention = m.nick().toLowerCase(Locale.ROOT);
                boolean isMention = !me && text.toLowerCase(Locale.ROOT).contains(mention);
                if (!me) {
                    MonitorStore.DmMessage d = new MonitorStore.DmMessage();
                    d.sender = senderName == null || senderName.isEmpty() ? senderUsername : senderName;
                    d.message = text;
                    d.me = false;
                    d.ts = System.currentTimeMillis();
                    store.addDmMessage(m.id, senderUsername == null ? "" : senderUsername, d);
                    if (isMention && ev("mention")) {
                        addLog(senderName + " mentioned you on " + name() + ": " + text);
                    } else if (ev("private_message")) {
                        addLog(senderName + " -> you: " + text);
                    }
                    notifyDm(m.id, m.title(), senderUsername == null ? "" : senderUsername,
                            senderName == null ? "" : senderName, text);
                }
            } else if (msg.nMsgType == TextMsgType.MSGTYPE_BROADCAST) {
                if (!me && ev("broadcast")) {
                    addLog(senderName + " (broadcast): " + text);
                }
            } else if (!me) {
                String mention = m.nick().toLowerCase(Locale.ROOT);
                boolean isMention = text.toLowerCase(Locale.ROOT).contains(mention);
                if (isMention && ev("mention")) {
                    addLog(senderName + " mentioned you on " + name() + ": " + text);
                } else if (ev("channel_message")) {
                    addLog(senderName + ": " + text);
                }
            }
            notifyChanged();
        }

        @Override
        public void onCmdChannelNew(Channel channel) {
            channels.put(channel.nChannelID, channel);
        }

        @Override
        public void onCmdChannelUpdate(Channel channel) {
            channels.put(channel.nChannelID, channel);
        }

        @Override
        public void onCmdChannelRemove(Channel channel) {
            channels.remove(channel.nChannelID);
        }

        @Override
        public void onCmdError(int cmdId, ClientErrorMsg errmsg) {
            String text = errmsg != null && errmsg.szErrorMsg != null
                    ? errmsg.szErrorMsg : "unknown error";
            addLog(name() + ": server error: " + text);
            if (!loggedIn && client != null) {
                addLog(name() + ": the server refused the monitor login (" + text + ")");
                setState("Login refused - retrying...");
                scheduleRetry(300000);
            }
        }
    }
}
