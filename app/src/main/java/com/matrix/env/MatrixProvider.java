package com.matrix.env;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * Cross-process config channel.
 *
 * The Xposed module runs inside the TARGET app's process (e.g. TikTok),
 * under a different UID from this app. ConfigStore keeps the matrix in
 * SharedPreferences with MODE_PRIVATE, so XSharedPreferences (which
 * reads the prefs file directly) cannot open that file from another
 * UID: on modern Android the app data dir is 0700 and SELinux
 * categories block it too. That is why a config saved in the UI never
 * reached the target app, and the module silently fell back to the
 * empty assets/matrix.json — no hooks, no effect.
 *
 * This provider runs in THIS app's process and serves the matrix over
 * Binder (ContentResolver.call), which works across UIDs. It is
 * exported with no permission because it only exposes the user's own
 * spoofing config, not private data.
 */
public class MatrixProvider extends ContentProvider {
    public static final String AUTHORITY = "com.matrix.env.provider";
    public static final String METHOD_GET_MATRIX = "getMatrix";
    public static final String KEY_MATRIX_JSON = "matrix_json";
    // Module load reporting: the module (running in a target app's
    // process) reports each load so the UI can show whether it actually
    // got into that app — the only way to tell "scope wrong" apart from
    // "config wrong" without reading LSPosed logs.
    public static final String METHOD_REPORT_LOADED = "reportLoaded";
    public static final String METHOD_GET_STATUS = "getStatus";
    public static final String KEY_STATUS = "status";
    public static final String KEY_LAST_LOADED = "last_loaded";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (METHOD_GET_MATRIX.equals(method)) {
            Bundle out = new Bundle();
            try {
                Context ctx = getContext();
                SharedPreferences prefs = ctx.getSharedPreferences(
                        ConfigStore.PREFS_NAME, Context.MODE_PRIVATE);
                String json = prefs.getString(ConfigStore.KEY_JSON, null);
                out.putString(KEY_MATRIX_JSON, json == null ? "" : json);
            } catch (Throwable ignored) {
                out.putString(KEY_MATRIX_JSON, "");
            }
            return out;
        }
        if (METHOD_REPORT_LOADED.equals(method)) {
            try {
                Context ctx = getContext();
                SharedPreferences prefs = ctx.getSharedPreferences(
                        ConfigStore.PREFS_NAME, Context.MODE_PRIVATE);
                org.json.JSONObject loads = new org.json.JSONObject(
                        prefs.getString(KEY_LAST_LOADED, "{}"));
                org.json.JSONObject entry = new org.json.JSONObject();
                entry.put("time", System.currentTimeMillis());
                entry.put("has_config", extras != null && extras.getBoolean("has_config", false));
                if (extras != null) {
                    entry.put("source", extras.getString("source", "none"));
                    entry.put("diag", extras.getString("diag", ""));
                }
                loads.put(arg == null ? "" : arg, entry);
                prefs.edit().putString(KEY_LAST_LOADED, loads.toString()).apply();
            } catch (Throwable ignored) {}
            return new Bundle();
        }
        if (METHOD_GET_STATUS.equals(method)) {
            Bundle out = new Bundle();
            try {
                Context ctx = getContext();
                SharedPreferences prefs = ctx.getSharedPreferences(
                        ConfigStore.PREFS_NAME, Context.MODE_PRIVATE);
                out.putString(KEY_STATUS, prefs.getString(KEY_LAST_LOADED, "{}"));
            } catch (Throwable ignored) {
                out.putString(KEY_STATUS, "{}");
            }
            return out;
        }
        return super.call(method, arg, extras);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        return 0;
    }
}
