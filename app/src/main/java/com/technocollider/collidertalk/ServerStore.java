package com.technocollider.collidertalk;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Saves the user's TeamTalk servers on the device. */
public class ServerStore {

    public static class ServerEntry {
        public String id = "";
        public String name = "";
        public String host = "";
        public int tcpPort = 10333;
        public int udpPort = 10333;
        public String username = "";
        public String password = "";
        public String channel = "";
        public String nickname = "";
        public boolean encrypted = false;
        public String lastConnected = "";
    }

    private static final String PREFS = "collidertalk_servers";
    private static final String KEY = "servers";
    private final SharedPreferences prefs;

    public ServerStore(Context ctx) {
        prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<ServerEntry> load() {
        List<ServerEntry> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                ServerEntry e = new ServerEntry();
                e.id = o.optString("id", "");
                e.name = o.optString("name", "");
                e.host = o.optString("host", "");
                e.tcpPort = o.optInt("tcpPort", 10333);
                e.udpPort = o.optInt("udpPort", e.tcpPort);
                e.username = o.optString("username", "");
                e.password = o.optString("password", "");
                e.channel = o.optString("channel", "");
                e.nickname = o.optString("nickname", "");
                e.encrypted = o.optBoolean("encrypted", false);
                e.lastConnected = o.optString("lastConnected", "");
                list.add(e);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public void save(List<ServerEntry> list) {
        JSONArray arr = new JSONArray();
        try {
            for (ServerEntry e : list) {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("name", e.name);
                o.put("host", e.host);
                o.put("tcpPort", e.tcpPort);
                o.put("udpPort", e.udpPort);
                o.put("username", e.username);
                o.put("password", e.password);
                o.put("channel", e.channel);
                o.put("nickname", e.nickname);
                o.put("encrypted", e.encrypted);
                o.put("lastConnected", e.lastConnected);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs.edit().putString(KEY, arr.toString()).apply();
    }

    public void add(ServerEntry e) {
        if (e.id == null || e.id.isEmpty()) {
            e.id = UUID.randomUUID().toString();
        }
        List<ServerEntry> list = load();
        list.add(e);
        save(list);
    }

    public void update(ServerEntry e) {
        List<ServerEntry> list = load();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(e.id)) {
                list.set(i, e);
                break;
            }
        }
        save(list);
    }

    public void remove(String id) {
        List<ServerEntry> list = load();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(id)) {
                list.remove(i);
            }
        }
        save(list);
    }

    public void touch(String id) {
        List<ServerEntry> list = load();
        String now = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(new Date());
        for (ServerEntry e : list) {
            if (e.id.equals(id)) {
                e.lastConnected = now;
            }
        }
        save(list);
    }
}
