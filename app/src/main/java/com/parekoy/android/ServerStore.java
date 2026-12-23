package com.parekoy.android;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** Saved servers, kept on the phone in the app's private settings. */
public final class ServerStore {
    private static final String PREFS = "parekoy";
    private static final String KEY = "servers";

    private ServerStore() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized List<ServerProfile> load(Context c) {
        List<ServerProfile> out = new ArrayList<>();
        JSONArray a;
        try {
            a = new JSONArray(prefs(c).getString(KEY, "[]"));
        } catch (JSONException e) {
            // 1.9.17 fix: the whole list used to be thrown away here, and the next put() or delete()
            // then saved the empty list, so one damaged entry wiped every saved server. Nothing is
            // dropped now unless it is really unreadable, and one bad entry never hides the others.
            return out;
        }
        for (int i = 0; i < a.length(); i++) {
            try { out.add(ServerProfile.fromJson(a.getJSONObject(i))); }
            catch (JSONException ignored) { }
        }
        return out;
    }

    private static void save(Context c, List<ServerProfile> list) {
        JSONArray a = new JSONArray();
        for (ServerProfile p : list) {
            // 1.9.22: one try around the whole loop meant the first profile that could not be
            // written also dropped every profile after it, silently. Skip only the bad one.
            try { a.put(p.toJson()); } catch (Exception ignored) { }
        }
        prefs(c).edit().putString(KEY, a.toString()).apply();
    }

    public static synchronized ServerProfile get(Context c, String id) {
        for (ServerProfile p : load(c)) if (p.id.equals(id)) return p;
        return null;
    }

    /** Adds the server, or replaces the saved one with the same id. */
    public static synchronized void put(Context c, ServerProfile p) {
        List<ServerProfile> list = load(c);
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(p.id)) { list.set(i, p); replaced = true; break; }
        }
        if (!replaced) list.add(p);
        save(c, list);
    }

    public static synchronized void delete(Context c, String id) {
        List<ServerProfile> list = load(c);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id.equals(id)) list.remove(i);
        save(c, list);
    }
}
