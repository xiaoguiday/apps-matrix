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
 * The module reads this same file fresh through MatrixProvider
 * (ContentProvider) on every target-app load, so adding or editing a
 * config in the UI takes effect on the next restart of the target
 * app — no rebuild, no daemon store, no MODE_WORLD_READABLE. The
 * local prefs are MODE_PRIVATE; nothing here needs to be
 * world-readable, and there is no deprecated LSPosed mechanism
 * involved at all.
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
            // The module reads this same prefs file fresh through
            // MatrixProvider on every target-app load, so a save here
            // takes effect on the next restart of the target app.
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
