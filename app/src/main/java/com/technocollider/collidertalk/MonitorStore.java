package com.technocollider.collidertalk;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Saves TTCom monitors and the direct-message history on the phone. */
public class MonitorStore {

    public static final String[] EVENT_KEYS = {
            "user_login", "user_logout", "user_join_channel", "user_leave_channel",
            "private_message", "channel_message", "mention", "broadcast",
            "connection_lost", "connection_restored", "kicked"
    };

    public static final String[] EVENT_LABELS = {
            "Someone logs in", "Someone logs out", "Someone joins a channel",
            "Someone leaves a channel", "Private message", "Channel message",
            "Someone mentions the monitor", "Broadcast message", "Connection lost",
            "Connection restored", "Someone was kicked"
    };

    public static class Monitor {
        public String id = UUID.randomUUID().toString().replace("-", "");
        public String name = "Monitor";
        public String host = "";
        public int tcpPort = 10333;
        public int udpPort = 10333;
        public String username = "";
        public String password = "";
        public String channel = "";
        public String channelPassword = "";
        public String nickname = "";
        public int statusMode = 0;
        public String statusMsg = "";
        public boolean encrypted = false;
        public boolean autoLogin = false;
        public String serverId = "";
        public final Map<String, Boolean> events = defaultEvents();

        public String title() {
            return name == null || name.trim().isEmpty() ? host : name.trim();
        }

        public String nick() {
            if (nickname != null && !nickname.trim().isEmpty()) {
                return nickname.trim();
            }
            if (name != null && !name.trim().isEmpty()) {
                return name.trim();
            }
            return "Monitor";
        }

        public boolean eventOn(String key) {
            Boolean b = events.get(key);
            return b == null || b;
        }
    }

    public static class DmMessage {
        public String sender;
        public String message;
        public boolean me;
        public long ts;
    }

    private static final String PREFS = "collidertalk_monitors";
    private static final String KEY_MONITORS = "monitors";
    private static final String KEY_DM = "dm_history";

    private static Map<String, Boolean> defaultEvents() {
        Map<String, Boolean> m = new LinkedHashMap<>();
        for (String k : EVENT_KEYS) {
            m.put(k, true);
        }
        return m;
    }

    private final SharedPreferences prefs;

    public MonitorStore(Context ctx) {
        prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Monitor> load() {
        List<Monitor> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(KEY_MONITORS, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                out.add(fromJson(o));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void save(List<Monitor> list) {
        JSONArray a = new JSONArray();
        for (Monitor m : list) {
            try {
                a.put(toJson(m));
            } catch (Exception ignored) {
            }
        }
        prefs.edit().putString(KEY_MONITORS, a.toString()).apply();
    }

    public Monitor get(String id) {
        for (Monitor m : load()) {
            if (m.id.equals(id)) {
                return m;
            }
        }
        return null;
    }

    public void put(Monitor m) {
        List<Monitor> list = load();
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(m.id)) {
                list.set(i, m);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            list.add(m);
        }
        save(list);
    }

    public void delete(String id) {
        List<Monitor> list = load();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(id)) {
                list.remove(i);
            }
        }
        save(list);
    }

    private static JSONObject toJson(Monitor m) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", m.id);
        o.put("name", m.name);
        o.put("host", m.host);
        o.put("tcp_port", m.tcpPort);
        o.put("udp_port", m.udpPort);
        o.put("username", m.username);
        o.put("password", m.password);
        o.put("channel", m.channel);
        o.put("channel_password", m.channelPassword);
        o.put("nickname", m.nickname);
        o.put("status_mode", m.statusMode);
        o.put("status_msg", m.statusMsg);
        o.put("encrypted", m.encrypted);
        o.put("auto_login", m.autoLogin);
        o.put("server_id", m.serverId);
        JSONObject ev = new JSONObject();
        for (Map.Entry<String, Boolean> e : m.events.entrySet()) {
            ev.put(e.getKey(), e.getValue());
        }
        o.put("events", ev);
        return o;
    }

    private static Monitor fromJson(JSONObject o) {
        Monitor m = new Monitor();
        m.id = o.optString("id", m.id);
        m.name = o.optString("name", "Monitor");
        m.host = o.optString("host", "");
        m.tcpPort = o.optInt("tcp_port", 10333);
        m.udpPort = o.optInt("udp_port", m.tcpPort);
        m.username = o.optString("username", "");
        m.password = o.optString("password", "");
        m.channel = o.optString("channel", "");
        m.channelPassword = o.optString("channel_password", "");
        m.nickname = o.optString("nickname", "");
        m.statusMode = o.optInt("status_mode", 0);
        m.statusMsg = o.optString("status_msg", "");
        m.encrypted = o.optBoolean("encrypted", false);
        m.autoLogin = o.optBoolean("auto_login", false);
        m.serverId = o.optString("server_id", "");
        JSONObject ev = o.optJSONObject("events");
        if (ev != null) {
            Iterator<String> it = ev.keys();
            while (it.hasNext()) {
                String k = it.next();
                m.events.put(k, ev.optBoolean(k, true));
            }
        }
        return m;
    }

    // ---- Direct message history ----

    /** One chat in the Direct Messages list: the last message of a contact. */
    public static class Conversation {
        public String monitorId;
        public String username;
        public String name;
        public String lastMessage;
        public boolean lastMe;
        public long ts;
    }

    /** All saved chats, newest first. */
    public List<Conversation> conversations() {
        List<Conversation> out = new ArrayList<>();
        try {
            JSONObject all = new JSONObject(prefs.getString(KEY_DM, "{}"));
            Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String key = it.next();
                JSONArray a = all.optJSONArray(key);
                if (a == null || a.length() == 0) {
                    continue;
                }
                int sep = key.indexOf("::");
                if (sep < 0) {
                    continue;
                }
                JSONObject last = a.optJSONObject(a.length() - 1);
                if (last == null) {
                    continue;
                }
                Conversation c = new Conversation();
                c.monitorId = key.substring(0, sep);
                c.username = key.substring(sep + 2);
                c.lastMessage = last.optString("message", "");
                c.lastMe = last.optBoolean("me", false);
                c.ts = last.optLong("ts", 0);
                for (int i = a.length() - 1; i >= 0; i--) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null && !o.optBoolean("me", false)) {
                        String s = o.optString("sender", "");
                        if (!s.isEmpty()) {
                            c.name = s;
                            break;
                        }
                    }
                }
                out.add(c);
            }
        } catch (Exception ignored) {
        }
        Collections.sort(out, (x, y) -> Long.compare(y.ts, x.ts));
        return out;
    }

    public static String contactKey(String monitorId, String username) {
        return monitorId + "::" + (username == null ? "" : username.trim().toLowerCase(java.util.Locale.ROOT));
    }

    public List<DmMessage> loadConversation(String monitorId, String username) {
        List<DmMessage> out = new ArrayList<>();
        try {
            JSONObject all = new JSONObject(prefs.getString(KEY_DM, "{}"));
            JSONArray a = all.optJSONArray(contactKey(monitorId, username));
            if (a != null) {
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    DmMessage d = new DmMessage();
                    d.sender = o.optString("sender", "");
                    d.message = o.optString("message", "");
                    d.me = o.optBoolean("me", false);
                    d.ts = o.optLong("ts", 0);
                    out.add(d);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void addDmMessage(String monitorId, String username, DmMessage d) {
        try {
            JSONObject all = new JSONObject(prefs.getString(KEY_DM, "{}"));
            String key = contactKey(monitorId, username);
            JSONArray a = all.optJSONArray(key);
            if (a == null) {
                a = new JSONArray();
            }
            JSONObject o = new JSONObject();
            o.put("sender", d.sender == null ? "" : d.sender);
            o.put("message", d.message == null ? "" : d.message);
            o.put("me", d.me);
            o.put("ts", d.ts);
            a.put(o);
            while (a.length() > 300) {
                a = removeFirst(a);
            }
            all.put(key, a);
            prefs.edit().putString(KEY_DM, all.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static JSONArray removeFirst(JSONArray a) throws Exception {
        JSONArray out = new JSONArray();
        for (int i = 1; i < a.length(); i++) {
            out.put(a.get(i));
        }
        return out;
    }
}
