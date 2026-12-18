package com.racso.player;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists recent targets (SAF file, SAF folder, or web URL) and lightweight player preferences.
 */
final class RecentsStore {

    private static final String PREFS_NAME = "racso_player_state";
    private static final String KEY_RECENTS = "recents_v1";
    private static final String KEY_ORIENTATION = "orientation_mode";
    private static final int MAX_RECENTS = 8;

    static final String TYPE_FILE = "file";
    static final String TYPE_FOLDER = "folder";
    static final String TYPE_URL = "url";

    static final class RecentEntry {
        final String type;
        final String target;
        final String entryPath; // non-null for folder entries
        final String title;
        final String subtitle;
        final long openedAt;

        RecentEntry(String type, String target, String entryPath, String title, String subtitle, long openedAt) {
            this.type = type;
            this.target = target;
            this.entryPath = entryPath;
            this.title = title;
            this.subtitle = subtitle;
            this.openedAt = openedAt;
        }
    }

    private final SharedPreferences prefs;

    RecentsStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    List<RecentEntry> loadRecents() {
        List<RecentEntry> out = new ArrayList<RecentEntry>();
        String raw = prefs.getString(KEY_RECENTS, null);
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && out.size() < MAX_RECENTS; i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                String type = obj.optString("type", "");
                String target = obj.optString("target", "");
                String entryPath = obj.optString("entryPath", "");
                String title = obj.optString("title", "");
                String subtitle = obj.optString("subtitle", "");
                long openedAt = obj.optLong("openedAt", System.currentTimeMillis());

                if (target.isEmpty()) {
                    continue;
                }
                if (TYPE_URL.equals(type)) {
                    TargetValidator.UrlResult checked = TargetValidator.validateWebUrl(target);
                    if (!checked.ok) {
                        continue;
                    }
                    target = checked.url;
                } else if (!TYPE_FILE.equals(type) && !TYPE_FOLDER.equals(type)) {
                    continue;
                }

                if (containsKey(out, type, target, entryPath)) {
                    continue;
                }
                out.add(new RecentEntry(
                        type,
                        target,
                        entryPath.isEmpty() ? null : entryPath,
                        title.isEmpty() ? target : title,
                        subtitle.isEmpty() ? target : subtitle,
                        openedAt
                ));
            }
        } catch (JSONException ignored) {
            // Corrupted storage falls back cleanly to empty list.
        }
        return out;
    }

    void record(RecentEntry entry) {
        if (entry == null || entry.target == null || entry.target.isEmpty()) {
            return;
        }
        List<RecentEntry> current = loadRecents();
        List<RecentEntry> next = new ArrayList<RecentEntry>();
        next.add(entry);
        for (int i = 0; i < current.size() && next.size() < MAX_RECENTS; i++) {
            RecentEntry item = current.get(i);
            if (!sameKey(item, entry.type, entry.target, entry.entryPath)) {
                next.add(item);
            }
        }
        saveRecents(next);
    }

    void remove(RecentEntry entry) {
        if (entry == null) {
            return;
        }
        List<RecentEntry> current = loadRecents();
        List<RecentEntry> next = new ArrayList<RecentEntry>();
        for (int i = 0; i < current.size(); i++) {
            RecentEntry item = current.get(i);
            if (!sameKey(item, entry.type, entry.target, entry.entryPath)) {
                next.add(item);
            }
        }
        saveRecents(next);
    }

    void clearRecents() {
        prefs.edit().remove(KEY_RECENTS).apply();
    }

    int getOrientationMode() {
        return prefs.getInt(KEY_ORIENTATION, 0);
    }

    void setOrientationMode(int mode) {
        prefs.edit().putInt(KEY_ORIENTATION, mode).apply();
    }

    private void saveRecents(List<RecentEntry> list) {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < list.size() && i < MAX_RECENTS; i++) {
            RecentEntry e = list.get(i);
            JSONObject obj = new JSONObject();
            try {
                obj.put("type", e.type);
                obj.put("target", e.target);
                if (e.entryPath != null) {
                    obj.put("entryPath", e.entryPath);
                }
                obj.put("title", e.title);
                obj.put("subtitle", e.subtitle);
                obj.put("openedAt", e.openedAt);
                arr.put(obj);
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString(KEY_RECENTS, arr.toString()).apply();
    }

    private static boolean containsKey(List<RecentEntry> list, String type, String target, String entryPath) {
        for (int i = 0; i < list.size(); i++) {
            if (sameKey(list.get(i), type, target, entryPath)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameKey(RecentEntry a, String type, String target, String entryPath) {
        if (!a.type.equals(type) || !a.target.equals(target)) {
            return false;
        }
        String ap = a.entryPath == null ? "" : a.entryPath;
        String bp = entryPath == null ? "" : entryPath;
        return ap.equals(bp);
    }
}
