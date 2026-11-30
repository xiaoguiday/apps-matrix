package com.matrix.env;

import android.app.Application;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Application subclass that connects to the LSPosed daemon service.
 *
 * The service client is how the UI writes the config into the
 * daemon-side Remote File (see RemoteFileStore). The framework binds
 * the service lazily; onServiceBind fires once it is connected, and
 * onServiceDied fires if the daemon restarts. This class does no
 * hooking — it only owns the service connection.
 *
 * This is NOT Remote Preferences (which the user rejected). Remote
 * Files are the other modern, non-deprecated replacement for
 * MODE_WORLD_READABLE: the config is a file the module reads, like
 * the original assets file but dynamic.
 */
public class App extends Application implements XposedServiceHelper.OnServiceListener {
    public static volatile XposedService service;

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override
    public void onServiceBind(XposedService service) {
        App.service = service;
        // Push the current local matrix into the daemon-side file so
        // the module sees it even if a save happened while the
        // service was down.
        new Thread(() -> RemoteFileStore.syncFromLocal(this)).start();
    }

    @Override
    public void onServiceDied(XposedService service) {
        if (App.service == service) App.service = null;
    }
}
