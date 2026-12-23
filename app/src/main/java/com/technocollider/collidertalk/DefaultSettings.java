package com.technocollider.collidertalk;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.List;

/**
 * Installs the settings that come from the ColliderTalk desktop client.
 * default_settings.json is placed in the APK assets at build time and is applied once
 * on the first start of the app.
 */
public class DefaultSettings {

    private static final String ASSET = "default_settings.json";
    private static final String PREFS = "collidertalk_defaults";
    private static final String KEY_INSTALLED = "installed";
    private static final String KEY_VERSION = "defaults_version";
    /** Raise this number to import the Windows settings again after new keys are added. */
    private static final int DEFAULTS_VERSION = 2;

    public static class Result {
        public int serversAdded = 0;
        public int serversUpdated = 0;
        public boolean settingsApplied = false;
        public boolean ok = false;
        public String error = "";
    }

    public static void installIfNeeded(Context ctx, ServerStore store, SettingsStore settings) {
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getInt(KEY_VERSION, 0) >= DEFAULTS_VERSION) {
            return;
        }
        String text = null;
        try (InputStream in = ctx.getAssets().open(ASSET);
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            text = sb.toString();
        } catch (Exception ignored) {
            // This build has no default settings.
        }
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        Result r = applyText(store, settings, text);
        if (r.ok) {
            prefs.edit().putInt(KEY_VERSION, DEFAULTS_VERSION)
                    .putBoolean(KEY_INSTALLED, true).apply();
        }
    }

    /** Reads the desktop servers.json / settings.json format, or a combined file. */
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
                    r.error = "No ColliderTalk settings found.";
                    return r;
                }
                r.ok = true;
            } else {
                r.error = "This is not a ColliderTalk JSON file.";
                return r;
            }
        } catch (Exception e) {
            r.error = "Could not read settings: " + e.getMessage();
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
