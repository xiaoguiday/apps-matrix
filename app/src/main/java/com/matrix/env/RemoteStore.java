package com.matrix.env;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.libxposed.service.XposedService;

/**
 * The LSPosed daemon store (Remote Preferences) for the matrix.
 *
 * LSPosed 2.2.0 flags New XSharedPreferences as deprecated and will
 * remove it in 2.3.0, so the matrix must live in the daemon store
 * instead. The UI keeps its local SharedPreferences as the source of
 * truth and mirrors every save into the daemon store; the migrated
 * module reads the daemon store (see MatrixModule).
 *
 * Group "matrix_prefs", key "matrix_json" — same names as the local
 * prefs, so the module code barely changes.
 */
public class RemoteStore {
    public static final String GROUP = "matrix_prefs";
    public static final String KEY_JSON = "matrix_json";

    /** True if the LSPosed service is connected (remote store usable). */
    public static boolean isAvailable() {
        return App.getService() != null;
    }

    /** Write the matrix JSON into the daemon store (best-effort). */
    public static void putMatrix(Context context, String json) {
        try {
            XposedService svc = App.getService();
            if (svc == null || json == null) return;
            SharedPreferences prefs = svc.getRemotePreferences(GROUP);
            prefs.edit().putString(KEY_JSON, json).commit();
        } catch (Throwable ignored) {}
    }

    /** Copy the locally saved matrix into the daemon store (best-effort). */
    public static void syncFromLocal(Context context) {
        try {
            String json = ConfigStore.loadRawJson(context);
            if (json != null && json.length() > 0) putMatrix(context, json);
        } catch (Throwable ignored) {}
    }

    /** Read the matrix JSON back from the daemon store, or null. */
    public static String loadMatrixJson() {
        try {
            XposedService svc = App.getService();
            if (svc == null) return null;
            return svc.getRemotePreferences(GROUP).getString(KEY_JSON, null);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
