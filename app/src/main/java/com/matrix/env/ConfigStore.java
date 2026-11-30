package com.matrix.env;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stores the editable matrix in SharedPreferences ("matrix_prefs",
 * key "matrix_json") instead of the baked-in assets file.
 *
 * The module reads the same matrix from the LSPosed framework's
 * Remote Preferences (see RemotePrefStore) — the UI mirrors every
 * save there. The local prefs are the UI's own store and are
 * MODE_PRIVATE: the old MODE_WORLD_READABLE + xposedsharedprefs
 * mechanism (New XSharedPreferences) is deprecated by LSPosed 2.2.0
 * and removed in 2.3.0, so nothing here needs to be world-readable.
 * Remote Preferences are the framework-native, non-deprecated
 * replacement. The ContentProvider is kept only as a fallback for
 * targets that can see this app; TikTok cannot (proved by 10 reboots
 * with the module enabled and TikTok ticked).
 *
 * No preset app configs: assets/matrix.json is now empty ({}) and
 * loadAll() does NOT import anything on first launch. After install
 * the list is empty — the user must pick an installed app, choose a
 * region, and save it themselves.
 */
public class ConfigStore {
    public static final String PREFS_NAME = "matrix_prefs";
    public static final String KEY_JSON = "matrix_json";

    /** The preferences file: plain MODE_PRIVATE. */
    public static synchronized SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static Map<String, MatrixConfig> loadAll(Context context) {
        SharedPreferences prefs = prefs(context);
        String json = prefs.getString(KEY_JSON, null);
        if (json == null || json.length() == 0) {
            return new LinkedHashMap<>();
        }
        return parse(json);
    }

    /** The raw matrix JSON string as saved locally, or null. */
    public static String loadRawJson(Context context) {
        try {
            return prefs(context).getString(KEY_JSON, null);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void saveAll(Context context, Map<String, MatrixConfig> all) {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, MatrixConfig> e : all.entrySet()) {
                root.put(e.getKey(), e.getValue().toJson());
            }
            String json = root.toString();
            prefs(context)
                    .edit()
                    .putString(KEY_JSON, json)
                    .commit();
            // Mirror into the framework's Remote Preferences: the
            // module reads the matrix from there (it bypasses the
            // package visibility that blocks the ContentProvider from
            // TikTok). Best effort — a no-op until the service is
            // connected; the sync also runs on app launch / service
            // bind, so the daemon value always catches up.
            RemotePrefStore.putMatrix(context, json);
        } catch (Exception ignored) {}
    }

    public static String toJsonString(Map<String, MatrixConfig> all) {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, MatrixConfig> e : all.entrySet()) {
                root.put(e.getKey(), e.getValue().toJson());
            }
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    /** Returns true on success, false if the text is not a valid matrix. */
    public static boolean importJsonString(Context context, String text) {
        try {
            // Must be valid JSON first; an empty object {} is valid and
            // means "clear all app configs".
            new JSONObject(text);
            Map<String, MatrixConfig> parsed = parse(text);
            saveAll(context, parsed);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Map<String, MatrixConfig> parse(String json) {
        Map<String, MatrixConfig> out = new LinkedHashMap<>();
        try {
            JSONObject root = new JSONObject(json);
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                out.put(pkg, MatrixConfig.fromJson(pkg, root.getJSONObject(pkg)));
            }
        } catch (Exception ignored) {}
        return out;
    }

}
