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
 * The Xposed module reads the same prefs via XSharedPreferences, so
 * edits in the UI take effect after the target app restarts — no
 * recompile, no rebuild.
 *
 * No preset app configs: assets/matrix.json is now empty ({}) and
 * loadAll() does NOT import anything on first launch. After install
 * the list is empty — the user must pick an installed app, choose a
 * region, and save it themselves.
 */
public class ConfigStore {
    public static final String PREFS_NAME = "matrix_prefs";
    public static final String KEY_JSON = "matrix_json";

    public static Map<String, MatrixConfig> loadAll(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String json = prefs.getString(KEY_JSON, null);
        if (json == null || json.length() == 0) {
            return new LinkedHashMap<>();
        }
        return parse(json);
    }

    public static void saveAll(Context context, Map<String, MatrixConfig> all) {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, MatrixConfig> e : all.entrySet()) {
                root.put(e.getKey(), e.getValue().toJson());
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_JSON, root.toString())
                    .apply();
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
