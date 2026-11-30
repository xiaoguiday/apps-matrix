package com.matrix.env;

import android.app.Application;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Application subclass that connects to the LSPosed daemon service.
 *
 * The service client is how the UI writes the config into the
 * framework's Remote Preferences (see RemotePrefStore). The framework
 * binds the service lazily; onServiceBind fires once it is connected,
 * and onServiceDied fires if the daemon restarts. This class does no
 * hooking — it only owns the service connection.
 *
 * Remote Preferences are the official, non-deprecated replacement for
 * New XSharedPreferences (MODE_WORLD_READABLE), which LSPosed 2.2.0
 * warns about and removes in 2.3.0.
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
        // Push the current local matrix into remote preferences so the
        // module sees it even if a save happened while the service was
        // down.
        new Thread(() -> RemotePrefStore.syncFromLocal(this)).start();
    }

    @Override
    public void onServiceDied(XposedService service) {
        if (App.service == service) App.service = null;
    }
}
