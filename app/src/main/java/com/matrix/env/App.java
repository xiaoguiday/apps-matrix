package com.matrix.env;

import android.app.Application;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Holds the LSPosed framework service binder.
 *
 * The service is how the UI writes the matrix into the LSPosed daemon
 * store (Remote Preferences) — the modern replacement for New
 * XSharedPreferences, which LSPosed 2.2.0 flags as deprecated and plans
 * to remove in 2.3.0. When the service is connected, the current local
 * matrix is pushed into the daemon store so the module can read it
 * from there (see MatrixModule / RemoteStore).
 */
public class App extends Application implements XposedServiceHelper.OnServiceListener {

    private static volatile XposedService service = null;

    public static XposedService getService() {
        return service;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            XposedServiceHelper.registerListener(this);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onServiceBind(XposedService svc) {
        service = svc;
        // Push the current local matrix into the daemon store now that
        // the channel is open (best-effort, background thread).
        new Thread(() -> RemoteStore.syncFromLocal(App.this)).start();
    }

    @Override
    public void onServiceDied(XposedService svc) {
        if (service == svc) service = null;
    }
}
