package com.matrix.env;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * Cross-process config channel (fallback only).
 *
 * The module runs inside the TARGET app's process (e.g. TikTok),
 * under a different UID from this app. The primary channel is now
 * the LSPosed daemon-side Remote File (see RemoteFileStore), which
 * bypasses Android 11+ package visibility. This provider is the
 * second attempt: it serves the same matrix over Binder. It can fail
 * when the target app cannot see this app (Android 11+ package
 * visibility — proved for TikTok on 2026-11-30), in which case the
 * module falls through to the (empty) assets/matrix.json.
 *
 * It used to also receive the module's "load report" for the home
 * screen. That was removed: the reverse call is blocked by exactly
 * the same package visibility, so the UI always showed "暂无记录"
 * even when the module worked. See ModuleStatus for what the UI
 * shows instead.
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
                SharedPreferences prefs = ConfigStore.prefs(ctx);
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
