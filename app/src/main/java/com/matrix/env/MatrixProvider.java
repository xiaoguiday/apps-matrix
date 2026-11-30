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
