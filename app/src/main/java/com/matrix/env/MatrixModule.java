package com.matrix.env;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Modern LibXposed module (API 101).
 *
 * Entry is declared in META-INF/xposed/java_init.list, config in
 * META-INF/xposed/module.prop — no legacy <meta-data> tags, no
 * xposed_init, no New XSharedPreferences, no MODE_WORLD_READABLE.
 * LSPosed 2.2.0 flags New XSharedPreferences (xposedsharedprefs) as
 * deprecated and will remove it in 2.3.0, so this module does not use
 * it at all.
 *
 * Config delivery: the module reads the matrix from the LSPosed
 * daemon-side Remote File (see RemoteFileStore) every time a target
 * app loads, so adding or editing a config in the UI takes effect on
 * the next restart of the target app — no rebuild. Remote Files are
 * the modern, non-deprecated replacement for MODE_WORLD_READABLE
 * that bypasses Android 11+ package visibility: the ContentProvider
 * channel is blocked from TikTok (proved 2026-11-30: module
 * enabled, TikTok ticked, 10 reboots, forceQueryable set, still no
 * effect), so the provider is only a fallback now, then the baked-in
 * assets file (empty {} by the user's requirement). This is NOT
 * Remote Preferences (rejected by the user); it is a file the module
 * reads, like the original assets file but dynamic.
 */
public class MatrixModule extends XposedModule {

    private static final String TAG = "AppsMatrix";

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        String packageName = param.getPackageName();
        ClassLoader cl = param.getClassLoader();
        log(Log.INFO, TAG, "onPackageReady for " + packageName);

        JSONObject matrix = loadMatrixFor(packageName);
        // Explicit, greppable verdict in the LSPosed log. The UI cannot
        // know whether we loaded (the reverse ContentProvider channel
        // is blocked by Android 11+ package visibility, and API 101
        // offers no replacement), so THIS is where to check. Search
        // the LSPosed module log for "AppsMatrix".
        if (matrix == null) {
            log(Log.WARN, TAG, "LOAD FAIL pkg=" + packageName
                    + " (no config) [" + lastDiag + "]");
            return;
        }
        log(Log.INFO, TAG, "LOAD OK pkg=" + packageName
                + " source=" + lastSource + " [" + lastDiag + "]");

        // Enforce the configured per-app locale at the earliest
        // target-process entry point. The system_server hook is the
        // primary path; this is the fallback when the module is not
        // scoped into system_server.
        applyAppLocaleEarly(matrix);

        // Hook TelephonyManager in this app's process
        hookMethod(cl, "getSimOperator", matrix, "sim_operator");
        hookMethod(cl, "getSimOperatorName", matrix, "sim_operator_name");
        hookMethod(cl, "getSimCountryIso", matrix, "sim_country");
        hookMethod(cl, "getNetworkOperator", matrix, "network_operator");
        hookMethod(cl, "getNetworkOperatorName", matrix, "network_operator_name");
        hookMethod(cl, "getNetworkCountryIso", matrix, "network_country");

        // Hook Locale
        hookLocale(cl, matrix);

        // Hook TimeZone
        hookTimeZone(cl, matrix);

        hookLocaleList(cl, matrix);
        // Fixed UI strings are switched by the app's per-app locale.
        hookAttachBaseContext(cl, matrix);

        log(Log.INFO, TAG, "HOOKS OK pkg=" + packageName);
    }

    @Override
    public void onSystemServerStarting(
            XposedModuleInterface.SystemServerStartingParam param) {
        log(Log.INFO, TAG, "onSystemServerStarting");
        hookSystemLocaleManager(param.getClassLoader());
    }

    /**
     * The Application of the process this module is running in.
     * (AndroidAppHelper is not in the modern API either, so use
     * reflection on ActivityThread instead — the standard way.)
     */
    private static Context currentApplication() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method m = at.getMethod("currentApplication");
            Context app = (Context) m.invoke(null);
            if (app != null) return app;
            // Fallback: ActivityThread.currentActivityThread().getApplication()
            java.lang.reflect.Method m2 = at.getMethod("currentActivityThread");
            Object thread = m2.invoke(null);
            if (thread != null) {
                java.lang.reflect.Method m3 = thread.getClass().getMethod("getApplication");
                return (Context) m3.invoke(thread);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * A Context for talking to our provider. Prefer the Application;
     * if onPackageReady runs before it exists, the ActivityThread
     * system context works just as well for ContentResolver.call().
     * Without this, a null Application would silently break both the
     * config fetch and the load report.
     */
    private static Context anyContext() {
        Context app = currentApplication();
        if (app != null) return app;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            if (thread != null) {
                return (Context) thread.getClass().getMethod("getSystemContext").invoke(thread);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    // Diagnostic: which config source was used for the last lookup, and
    // what each source returned. Written to the LSPosed log only.
    private String lastSource = "none";
    private String lastDiag = "";

    // No load reporting to the UI any more. The old reportLoaded()
    // used ContentResolver.call() into our own ContentProvider, but a
    // hooked app (e.g. TikTok) cannot see this app on Android 11+, so
    // the report never arrived and the UI always showed "暂无记录"
    // even while spoofing worked. libxposed API 101 has no writable
    // reverse channel (remote prefs/files are read-only here), so the
    // honest replacement is the LOAD OK / LOAD FAIL line in the
    // framework log plus the UI's own provable status (ModuleStatus).

    private JSONObject loadMatrixFor(String packageName) {
        lastSource = "none";
        StringBuilder diag = new StringBuilder();

        // 1. Remote Files FIRST: read the matrix file from the LSPosed
        // daemon. This bypasses Android 11+ package visibility, which
        // blocks the ContentProvider from TikTok (proved 2026-11-30:
        // module enabled, TikTok ticked, 10 reboots, forceQueryable
        // set, still no effect). The UI mirrors the local config into
        // this file on every save, so it always holds the latest.
        // If the UI has saved anything, it is authoritative: a package
        // missing from it means "no spoofing", so return null.
        // Needs no Context — openRemoteFile is a framework call, so
        // it works even before the target app's Application exists.
        try {
            ParcelFileDescriptor pfd = openRemoteFile(RemoteFileStore.FILE_NAME);
            if (pfd == null) {
                diag.append("remotefile:null;");
            } else {
                java.io.InputStream in =
                        new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                java.io.ByteArrayOutputStream baos =
                        new java.io.ByteArrayOutputStream();
                byte[] tmp = new byte[1024];
                int len;
                while ((len = in.read(tmp)) != -1) {
                    baos.write(tmp, 0, len);
                }
                in.close();
                String json = new String(baos.toByteArray(), "UTF-8");
                if (json.length() == 0) {
                    diag.append("remotefile:empty;");
                } else {
                    JSONObject root = new JSONObject(json);
                    if (root.has(packageName)) {
                        lastSource = "remotefile";
                        diag.append("remotefile:found;");
                        lastDiag = diag.toString();
                        return root.getJSONObject(packageName);
                    }
                    diag.append("remotefile:no-pkg;");
                    lastDiag = diag.toString();
                    return null;
                }
            }
        } catch (java.io.FileNotFoundException e) {
            diag.append("remotefile:notfound;");
        } catch (Throwable t) {
            diag.append("remotefile:error;");
            log(Log.WARN, TAG, "remote file read failed: " + t.getMessage());
        }

        // 2. ContentProvider (second attempt): ask this app's exported
        // provider for the matrix over Binder. May fail when the target
        // app cannot see this app (Android 11+ package visibility).
        try {
            Context appCtx = anyContext();
            if (appCtx == null) {
                diag.append("provider:no-ctx;");
            } else {
                Bundle result = appCtx.getContentResolver().call(
                        Uri.parse("content://" + MatrixProvider.AUTHORITY),
                        MatrixProvider.METHOD_GET_MATRIX, null, null);
                if (result == null) {
                    diag.append("provider:null;");
                } else {
                    String json = result.getString(MatrixProvider.KEY_MATRIX_JSON, null);
                    if (json == null || json.length() == 0) {
                        diag.append("provider:empty;");
                    } else {
                        JSONObject root = new JSONObject(json);
                        if (root.has(packageName)) {
                            lastSource = "provider";
                            diag.append("provider:found;");
                            lastDiag = diag.toString();
                            return root.getJSONObject(packageName);
                        }
                        diag.append("provider:no-pkg;");
                        lastDiag = diag.toString();
                        return null;
                    }
                }
            }
        } catch (Throwable t) {
            diag.append("provider:error;");
            log(Log.WARN, TAG, "provider read failed: " + t.getMessage());
        }

        // 3. Fallback: baked-in assets/matrix.json (first launch, or UI never opened).
        // The classloader reads assets/matrix.json from this module's
        // own APK. It is empty ({}) by the user's requirement, so it
        // normally finds nothing.
        try {
            // assets/ lives in the APK's zip, NOT on the ClassLoader
            // classpath. getResourceAsStream("assets/matrix.json")
            // always returns null on Android. Read it straight from
            // the module APK path supplied by the framework instead.
            String apk = getModuleApplicationInfo().sourceDir;
            java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apk);
            java.util.zip.ZipEntry entry = zip.getEntry("assets/matrix.json");
            java.io.InputStream is = (entry == null) ? null : zip.getInputStream(entry);
            if (is == null) {
                diag.append("assets:missing;");
                log(Log.WARN, TAG, "matrix.json not found in module APK");
            } else {
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                byte[] tmp = new byte[1024];
                int len;
                while ((len = is.read(tmp)) != -1) {
                    baos.write(tmp, 0, len);
                }
                is.close();
                zip.close();
                byte[] buf = baos.toByteArray();

                JSONObject root = new JSONObject(new String(buf, "UTF-8"));
                if (root.has(packageName)) {
                    lastSource = "assets";
                    diag.append("assets:found;");
                    lastDiag = diag.toString();
                    return root.getJSONObject(packageName);
                }
                diag.append("assets:empty;");
            }
        } catch (Throwable t) {
            diag.append("assets:error;");
            log(Log.WARN, TAG, "config error: " + t.getMessage());
        }
        lastDiag = diag.toString();
        log(Log.INFO, TAG, "no config for " + packageName + " [" + lastDiag + "]");
        return null;
    }

    // system_server-side locale enforcement. When the module is
    // scoped into the system framework, LocaleManagerService is made
    // to answer with the configured per-app locale before a target
    // process binds, mirroring how a system language change reaches
    // apps: the process starts under the right Configuration instead
    // of being corrected after start.
    private volatile long systemLocaleCacheAtMs = 0;
    private volatile Map<String, android.os.LocaleList> systemLocaleCache =
            new HashMap<>();

    private android.os.LocaleList configuredLocaleListForSystem(String packageName) {
        if (packageName == null) return null;
        long now = System.currentTimeMillis();
        if (now - systemLocaleCacheAtMs > 1000) {
            refreshSystemLocaleCache(now);
        }
        return systemLocaleCache.get(packageName);
    }

    private synchronized void refreshSystemLocaleCache(long now) {
        if (now - systemLocaleCacheAtMs <= 1000) return;
        systemLocaleCacheAtMs = now;
        try {
            JSONObject root = readRemoteMatrixRoot();
            if (root == null) return;
            Map<String, android.os.LocaleList> next = new HashMap<>();
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                JSONObject cfg = root.optJSONObject(pkg);
                if (cfg == null) continue;
                String language = cfg.optString("locale_language", "");
                String country = cfg.optString("locale_country", "");
                if (language.length() == 0) continue;
                Locale locale = country.length() == 0
                        ? new Locale(language)
                        : new Locale(language, country);
                next.put(pkg, new android.os.LocaleList(locale));
            }
            systemLocaleCache = next;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "system locale cache refresh fail: " + t.getMessage());
        }
    }

    private JSONObject readRemoteMatrixRoot() {
        try {
            ParcelFileDescriptor pfd = openRemoteFile(RemoteFileStore.FILE_NAME);
            if (pfd == null) return null;
            java.io.InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            byte[] tmp = new byte[1024];
            int len;
            while ((len = in.read(tmp)) != -1) {
                baos.write(tmp, 0, len);
            }
            in.close();
            String json = new String(baos.toByteArray(), "UTF-8");
            if (json.length() == 0) return null;
            return new JSONObject(json);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "system remote matrix read fail: " + t.getMessage());
            return null;
        }
    }

    private static String firstStringArg(Object[] args) {
        if (args == null) return null;
        for (Object arg : args) {
            if (arg instanceof String) return (String) arg;
        }
        return null;
    }

    private void hookSystemLocaleManager(ClassLoader cl) {
        try {
            Class<?> svc = Class.forName(
                    "com.android.server.locales.LocaleManagerService", true, cl);
            int n = 0;
            for (Method m : svc.getDeclaredMethods()) {
                String name = m.getName();
                if (name.equals("getApplicationLocales")) {
                    hook(m).intercept(chain -> {
                        String pkg = firstStringArg(chain.getArgs().toArray(new Object[0]));
                        android.os.LocaleList configured =
                                configuredLocaleListForSystem(pkg);
                        if (configured != null) return configured;
                        return chain.proceed();
                    });
                    n++;
                } else if (name.equals("setApplicationLocales")) {
                    hook(m).intercept(chain -> {
                        Object[] args = chain.getArgs().toArray(new Object[0]);
                        String pkg = firstStringArg(args);
                        android.os.LocaleList configured =
                                configuredLocaleListForSystem(pkg);
                        if (configured == null || args == null) {
                            return chain.proceed();
                        }
                        Object[] next = args.clone();
                        boolean changed = false;
                        for (int i = 0; i < next.length; i++) {
                            if (next[i] instanceof android.os.LocaleList) {
                                next[i] = configured;
                                changed = true;
                            }
                        }
                        if (!changed) return chain.proceed();
                        log(Log.INFO, TAG, "SYSTEM APP LOCALE SET " + pkg
                                + " -> " + configured);
                        return chain.proceed(next);
                    });
                    n++;
                }
            }
            log(Log.INFO, TAG, "hooked LocaleManagerService x" + n);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "system locale hook fail: " + t.getMessage());
        }
    }

    /** Hook a TelephonyManager getter (no-arg + int-subscriptionId overloads). */
    private void hookMethod(ClassLoader cl, final String methodName,
                            final JSONObject matrix, final String configKey) {
        final String value = matrix.optString(configKey, null);
        if (value == null) return;
        hookMethodOverload(cl, methodName, null, value);
        hookMethodOverload(cl, methodName, new Class<?>[]{int.class}, value);
    }

    private void hookMethodOverload(ClassLoader cl, final String methodName,
                                    final Class<?>[] params, final String value) {
        try {
            Class<?> tm = Class.forName("android.telephony.TelephonyManager", true, cl);
            Method m = (params == null)
                    ? tm.getDeclaredMethod(methodName)
                    : tm.getDeclaredMethod(methodName, params);
            // Replace the return value outright; the original is never called.
            hook(m).intercept(chain -> value);
            log(Log.INFO, TAG, methodName + " -> " + value);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "hook fail " + methodName + ": " + t.getMessage());
        }
    }

    // Per-app locale is applied once per process.
    private volatile boolean appLocaleApplied = false;

    private static Locale spoofedLocale(JSONObject matrix) throws Exception {
        return new Locale(matrix.getString("locale_language"),
                matrix.getString("locale_country"));
    }

    /**
     * Fixed/baked-in UI strings follow Android 13+ per-app locales,
     * which system_server pushes to the process as an override
     * Configuration. In-process locale getters and resource rewrites do
     * not reach them (verified on Android 17 / Meta FBT strings).
     *
     * The module config is the source of truth. The system_server
     * hook normally makes the process bind under the configured
     * locale; this target-process path is the fallback and therefore
     * updates the per-app locale whenever it differs from the
     * config. The previous "only when empty" rule deadlocked after
     * the module's own first write.
     */
    private void applyAppLocaleEarly(JSONObject matrix) {
        try {
            Context ctx = anyContext();
            if (ctx == null) {
                log(Log.WARN, TAG, "APP LOCALE EARLY SKIP: no context");
                return;
            }
            Locale spoofed = spoofedLocale(matrix);
            applyAppLocale(ctx, spoofed, new android.os.LocaleList(spoofed));
        } catch (Throwable t) {
            log(Log.WARN, TAG, "APP LOCALE EARLY FAIL: " + t);
        }
    }

    private static boolean sameLocale(android.os.LocaleList real, Locale spoofed) {
        if (real == null || real.isEmpty()) return false;
        Locale current = real.get(0);
        if (current == null) return false;
        return current.getLanguage().equalsIgnoreCase(spoofed.getLanguage())
                && current.getCountry().equalsIgnoreCase(spoofed.getCountry());
    }

    private void applyAppLocale(Context ctx, Locale spoofed,
                                android.os.LocaleList list) {
        if (appLocaleApplied) return;
        try {
            Object lm = ctx.getSystemService("locale");
            if (lm == null) {
                log(Log.WARN, TAG, "APP LOCALE FAIL: no LocaleManager");
                return;
            }
            Class<?> k = lm.getClass();
            Object real = k.getMethod("getApplicationLocales").invoke(lm);
            if (real instanceof android.os.LocaleList
                    && sameLocale((android.os.LocaleList) real, spoofed)) {
                appLocaleApplied = true;
                log(Log.INFO, TAG, "APP LOCALE KEEP (already set): " + real);
                return;
            }
            String currentTags = (real instanceof android.os.LocaleList)
                    ? ((android.os.LocaleList) real).toLanguageTags() : "";
            k.getMethod("setApplicationLocales", android.os.LocaleList.class)
                    .invoke(lm, list);
            appLocaleApplied = true;
            log(Log.INFO, TAG, "APP LOCALE SET " + currentTags + " -> " + spoofed);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "APP LOCALE FAIL: " + t);
        }
    }

    /** attachBaseContext: first moment a real Context exists. */
    private void hookAttachBaseContext(ClassLoader cl, final JSONObject matrix) {
        try {
            final Locale spoofed = spoofedLocale(matrix);
            final android.os.LocaleList list = new android.os.LocaleList(spoofed);
            Class<?> cw = Class.forName("android.content.ContextWrapper", true, cl);
            Method ab = cw.getDeclaredMethod("attachBaseContext", Context.class);
            hook(ab).intercept(chain -> {
                Object r = chain.proceed();
                try {
                    Object base = chain.getArg(0);
                    if (base instanceof Context) {
                        applyAppLocale((Context) base, spoofed, list);
                    }
                } catch (Throwable ignored) {}
                return r;
            });
            log(Log.INFO, TAG, "hooked attachBaseContext (app locale)");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "attachBaseContext hook fail: " + t.getMessage());
        }
    }

    private void hookLocale(ClassLoader cl, final JSONObject matrix) {
        try {
            final Locale spoofed = spoofedLocale(matrix);
            // Both overloads: getDefault() and getDefault(Category).
            Class<?> localeClass = Class.forName("java.util.Locale", true, cl);
            int n = 0;
            for (Method m : localeClass.getDeclaredMethods()) {
                if (m.getName().equals("getDefault")) {
                    hook(m).intercept(chain -> spoofed);
                    n++;
                }
            }
            log(Log.INFO, TAG, "hooked Locale.getDefault x" + n + " -> " + spoofed);

            // WebView / RN / browser_engine read raw system props.
            try {
                Class<?> sp = Class.forName("android.os.SystemProperties", true, cl);
                for (Method m : sp.getDeclaredMethods()) {
                    if (!m.getName().equals("get")) continue;
                    Class<?>[] ps = m.getParameterTypes();
                    if (ps.length == 0 || ps[0] != String.class) continue;
                    hook(m).intercept(chain -> {
                        try {
                            Object keyObj = chain.getArg(0);
                            String key = keyObj instanceof String ? (String) keyObj : "";
                            if (key.equals("persist.sys.locale")
                                    || key.equals("ro.product.locale")) {
                                return spoofed.toLanguageTag();
                            }
                            if (key.endsWith(".language")) return spoofed.getLanguage();
                            if (key.endsWith(".country") || key.endsWith(".region")) {
                                return spoofed.getCountry();
                            }
                        } catch (Throwable ignored) {}
                        return chain.proceed();
                    });
                }
                log(Log.INFO, TAG, "hooked SystemProperties locale keys");
            } catch (Throwable t) {
                log(Log.WARN, TAG, "sysprops hook fail: " + t.getMessage());
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "locale hook fail: " + t.getMessage());
        }
    }

    private void hookLocaleList(ClassLoader cl, final JSONObject matrix) {
        try {
            final android.os.LocaleList spoofedList =
                    new android.os.LocaleList(spoofedLocale(matrix));
            Class<?> listClass = Class.forName("android.os.LocaleList", true, cl);
            int n = 0;
            for (Method m : listClass.getDeclaredMethods()) {
                if (m.getName().equals("getDefault")
                        || m.getName().equals("getAdjustedDefault")) {
                    hook(m).intercept(chain -> spoofedList);
                    n++;
                }
            }
            log(Log.INFO, TAG, "hooked LocaleList x" + n);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "localelist hook fail: " + t.getMessage());
        }
    }

    private void hookTimeZone(ClassLoader cl, final JSONObject matrix) {
        try {
            final String tz = matrix.getString("timezone");
            final TimeZone spoofedTz = TimeZone.getTimeZone(tz);
            Class<?> tzClass = Class.forName("java.util.TimeZone", true, cl);
            Method m = tzClass.getDeclaredMethod("getDefault");
            hook(m).intercept(chain -> spoofedTz);
            log(Log.INFO, TAG, "hooked TimeZone -> " + tz);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "timezone hook fail: " + t.getMessage());
        }
    }
}
