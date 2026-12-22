package com.technocollider.collidertalk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * Imports the desktop ColliderTalk files (servers.json, settings.json) or a combined file
 * with { "servers": [...], ...settings... } into the Android app.
 */
public class SettingsImport {

    public static class Result {
        public int serversAdded = 0;
        public int serversUpdated = 0;
        public boolean settingsApplied = false;
        public boolean ok = false;
        public String error = "";
    }

    public static Result applyText(ServerStore store, SettingsStore settings, String text) {
        Result r = new Result();
        String t = text == null ? "" : text.trim();
        if (t.startsWith("\uFEFF")) {
            t = t.substring(1).trim();
        }
        try {
            if (t.startsWith("[")) {
                importServers(store, new JSONArray(t), r);
                r.ok = true;
            } else if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                JSONArray servers = o.optJSONArray("servers");
                if (servers != null) {
                    importServers(store, servers, r);
                }
                if (o.has("display_name") || o.has("output_volume") || o.has("user_audio")
                        || o.has("auto_join_channel") || o.has("mic_enabled")) {
                    settings.applyJson(o);
                    settings.save();
                    r.settingsApplied = true;
                }
                if (servers == null && !r.settingsApplied) {
                    r.error = "No ColliderTalk settings found in this file.";
                    return r;
                }
                r.ok = true;
            } else {
                r.error = "This is not a ColliderTalk JSON file.";
                return r;
            }
        } catch (Exception e) {
            r.error = "Could not read file: " + e.getMessage();
        }
        return r;
    }

    private static void importServers(ServerStore store, JSONArray arr, Result r) {
        List<ServerStore.ServerEntry> list = store.load();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String host = o.optString("host", "").trim();
            if (host.isEmpty()) {
                continue;
            }
            String name = o.optString("name", "").trim();
            int tcp = o.optInt("tcp_port", o.optInt("tcpPort", 10333));
            int udp = o.optInt("udp_port", o.optInt("udpPort", tcp));
            String username = o.optString("username", "");
            String password = o.optString("password", "");
            String channel = o.optString("channel", "");
            boolean encrypted = o.optBoolean("encrypted", false);

            ServerStore.ServerEntry match = null;
            for (ServerStore.ServerEntry e : list) {
                if (e.host.equalsIgnoreCase(host) && e.tcpPort == tcp
                        && e.username.equalsIgnoreCase(username)) {
                    match = e;
                    break;
                }
            }
            if (match != null) {
                match.name = name.isEmpty() ? host : name;
                match.udpPort = udp;
                match.password = password;
                match.channel = channel;
                match.encrypted = encrypted;
                r.serversUpdated++;
            } else {
                ServerStore.ServerEntry e = new ServerStore.ServerEntry();
                e.name = name.isEmpty() ? host : name;
                e.host = host;
                e.tcpPort = tcp;
                e.udpPort = udp;
                e.username = username;
                e.password = password;
                e.channel = channel;
                e.encrypted = encrypted;
                list.add(e);
                r.serversAdded++;
            }
        }
        store.save(list);
    }
}
