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

    /** True once MODE_WORLD_READABLE has been observed to work. */
    private static Boolean sharedMode = null;
    private static boolean migrated = false;

    /**
     * The preferences file, LSPosed-style.
     *
     * Per the LSPosed wiki ("New XSharedPreferences", API 93+): the
     * framework hooks ContextImpl so that getSharedPreferences() in
     * MODE_WORLD_READABLE returns a world-readable file in a
     * daemon-managed location, which XSharedPreferences in a target
     * app can read. MODE_PRIVATE (what we used before) is NEVER
     * shared — that was the bug: the module in TikTok's process could
     * not read it, on Android 17 or any other version.
     *
     * If the hook is not active (LSPosed off), MODE_WORLD_READABLE
     * throws SecurityException on stock Android, so fall back to
     * MODE_PRIVATE instead of crashing.
     */
    public static synchronized SharedPreferences prefs(Context context) {
        SharedPreferences sp;
        try {
            sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE);
            sharedMode = Boolean.TRUE;
        } catch (Exception e) {
            sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            sharedMode = Boolean.FALSE;
        }
        migrateIfNeeded(context, sp);
        return sp;
    }

    /** True if the shared (world-readable) mode is in effect. */
    public static boolean isSharedMode() {
        return sharedMode != null && sharedMode;
    }

    /** One-time: copy entries saved earlier in the MODE_PRIVATE file
     * into the shared file, so existing configs are not lost. */
    private static void migrateIfNeeded(Context context, SharedPreferences target) {
        if (migrated) return;
        migrated = true;
        try {
            if (target.getAll().isEmpty()) {
                SharedPreferences old = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                if (!old.getAll().isEmpty()) {
                    SharedPreferences.Editor ed = target.edit();
                    for (Map.Entry<String, ?> e : old.getAll().entrySet()) {
                        Object v = e.getValue();
                        if (v instanceof String) ed.putString(e.getKey(), (String) v);
                        else if (v instanceof Boolean) ed.putBoolean(e.getKey(), (Boolean) v);
                        else if (v instanceof Integer) ed.putInt(e.getKey(), (Integer) v);
                        else if (v instanceof Long) ed.putLong(e.getKey(), (Long) v);
                        else if (v instanceof Float) ed.putFloat(e.getKey(), (Float) v);
                    }
                    ed.commit();
                }
            }
        } catch (Exception ignored) {}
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
            // commit() (sync) so the file exists before we chmod it below.
            prefs(context)
                    .edit()
                    .putString(KEY_JSON, json)
                    .commit();
            makeWorldReadable(context);
            // Mirror into the LSPosed daemon store (Remote Preferences):
            // the migrated module reads the matrix from there. Best
            // effort — a no-op until the service is connected.
            RemoteStore.putMatrix(context, json);
        } catch (Exception ignored) {}
    }

    /**
     * Best-effort: make the prefs file world-readable so the old
     * XSharedPreferences path can work on devices where it is allowed.
     * On newer Android SELinux usually still blocks it; the
     * ContentProvider is the reliable channel. Failures are ignored.
     */
    public static void makeWorldReadable(Context context) {
        try {
            java.io.File prefsFile = new java.io.File(
                    context.getFilesDir().getParent() + "/shared_prefs/" + PREFS_NAME + ".xml");
            prefsFile.setReadable(true, false);
            java.io.File sharedPrefsDir = prefsFile.getParentFile();
            if (sharedPrefsDir != null) sharedPrefsDir.setExecutable(true, false);
            java.io.File dataDir = context.getFilesDir().getParentFile();
            if (dataDir != null) dataDir.setExecutable(true, false);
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
