package com.matrix.env;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import io.github.libxposed.service.XposedService;

/**
 * Config delivery through the LSPosed framework's Remote Preferences.
 *
 * This is the framework-native replacement for New XSharedPreferences
 * (xposedsharedprefs + MODE_WORLD_READABLE), which LSPosed 2.2.0 marks
 * deprecated and plans to remove in 2.3.0. The libxposed API docs say
 * explicitly: "For configuration updates, use getRemotePreferences()
 * and OnSharedPreferenceChangeListener".
 *
 * How it works:
 *   - UI process:  XposedService.getRemotePreferences(group) is WRITABLE.
 *   - Hook process: XposedInterface.getRemotePreferences(group) is read-only
 *                   (see MatrixModule.loadMatrixFor).
 * Both sides talk to the LSPosed daemon, so Android 11+ package
 * visibility never gets in the way (the ContentProvider channel that
 * TikTok cannot see is only a fallback now).
 *
 * Unlike a remote FILE, this is a real KV store managed by the daemon:
 * there is no stream to truncate, no partial-write / stale-tail JSON,
 * and no JSON encoding of a file name. commit() is synchronous across
 * the binder so the next target-app start sees the new value.
 *
 * The whole matrix is kept as one String under KEY_JSON so the existing
 * ConfigStore / MatrixConfig JSON model stays unchanged.
 */
public class RemotePrefStore {
    /** Group name shared by the UI side and the module side. */
    public static final String GROUP = "matrix";
    public static final String KEY_JSON = "matrix_json";

    private static final String TAG = "AppsMatrix";

    public static boolean isAvailable() {
        return App.service != null;
    }

    /** Mirror the whole matrix JSON into daemon-side remote preferences. */
    public static boolean putMatrix(Context ctx, String json) {
        XposedService service = App.service;
        if (service == null || json == null) {
            // A failed delivery must be visible on the home screen —
            // silently skipping it is what made the old status useless.
            ModuleStatus.recordSync(ctx, false, "服务未连接", 0);
            return false;
        }
        try {
            SharedPreferences prefs = service.getRemotePreferences(GROUP);
            // commit() (not apply()): the write must be durable before
            // the target app is restarted.
            boolean ok = prefs.edit().putString(KEY_JSON, json).commit();
            ModuleStatus.recordSync(ctx, ok,
                    ok ? null : "commit 返回 false", countPackages(json));
            return ok;
        } catch (Throwable t) {
            // ServiceException / UnsupportedOperationException on older
            // frameworks without remote capability — keep the app usable.
            Log.w(TAG, "remote prefs write failed: " + t.getMessage());
            ModuleStatus.recordSync(ctx, false,
                    t.getClass().getSimpleName() + ": " + t.getMessage(), 0);
            return false;
        }
    }

    private static int countPackages(String json) {
        try {
            return new org.json.JSONObject(json).length();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** Push the current local matrix into remote preferences. */
    public static void syncFromLocal(Context ctx) {
        if (!isAvailable()) return;
        try {
            String json = ConfigStore.loadRawJson(ctx);
            // An explicit "{}" matters: it clears any stale config in
            // the daemon when the user deletes every app entry.
            putMatrix(ctx, json == null ? "{}" : json);
        } catch (Throwable ignored) {}
    }
}
