package com.matrix.env;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import io.github.libxposed.service.XposedService;

/**
 * Config delivery through the LSPosed daemon's Remote Files.
 *
 * The module runs inside the TARGET app's process (e.g. TikTok),
 * under a different UID. The ContentProvider channel is blocked
 * from TikTok by Android 11+ package visibility — proved on
 * 2026-11-30: module enabled, TikTok ticked, phone rebooted 10
 * times, forceQueryable set, still no effect. Remote Files go
 * through the LSPosed daemon instead, so they bypass package
 * visibility entirely. This is the other modern, non-deprecated
 * replacement for MODE_WORLD_READABLE (the first one, Remote
 * Preferences, was rejected by the user). It is a file the module
 * reads, like the original assets file, but dynamic: no rebuild.
 *
 * The config still lives in the app's own private SharedPreferences
 * (see ConfigStore); this file is only a mirror that the module
 * reads. The UI writes the mirror on every save, and re-syncs it
 * whenever the service connects or the app is opened, so the file
 * always matches the local config. The module reads the file fresh
 * on every target-app load, so adding or editing a config takes
 * effect on the next restart of the target app.
 *
 * File name has no dot or slash: Remote Files names must not
 * contain '/', '.' or '..'.
 */
public class RemoteFileStore {
    public static final String FILE_NAME = "matrix";
    private static final String TAG = "AppsMatrix";

    public static boolean isAvailable() {
        return App.service != null;
    }

    /** Write the whole matrix JSON into the daemon-side file. */
    public static boolean putMatrix(Context ctx, String json) {
        XposedService service = App.service;
        if (service == null || json == null) {
            // A failed delivery must be visible on the home screen —
            // silently skipping it is what made the old status useless.
            ModuleStatus.recordSync(ctx, false, "服务未连接", 0);
            return false;
        }
        try {
            ParcelFileDescriptor pfd = service.openRemoteFile(FILE_NAME);
            if (pfd == null) {
                ModuleStatus.recordSync(ctx, false, "openRemoteFile 返回 null", 0);
                return false;
            }
            // AutoCloseOutputStream extends FileOutputStream, so we can
            // reach the underlying channel. TRUNCATE FIRST: the daemon
            // opens remote files for read-write without truncating, so
            // writing a shorter JSON over a longer one leaves trailing
            // garbage and the module's new JSONObject(json) throws ->
            // "app cannot read config". Always start from byte 0.
            ParcelFileDescriptor.AutoCloseOutputStream out =
                    new ParcelFileDescriptor.AutoCloseOutputStream(pfd);
            try {
                out.getChannel().truncate(0);
                out.write(json.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            ModuleStatus.recordSync(ctx, true, null, countPackages(json));
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "remote file write failed: " + t.getMessage());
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

    /** Push the current local matrix into the daemon-side file. */
    public static void syncFromLocal(Context ctx) {
        if (!isAvailable()) return;
        try {
            String json = ConfigStore.loadRawJson(ctx);
            if (json != null) putMatrix(ctx, json);
        } catch (Throwable ignored) {}
    }
}
