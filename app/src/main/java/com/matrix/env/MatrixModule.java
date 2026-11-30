package com.matrix.env;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.Locale;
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

        // Hook Resources / LocaleList: apps (TikTok included) read their
        // UI language from Resources.getConfiguration(), NOT from
        // Locale.getDefault(). Without these hooks the language never
        // visibly changes even when the config is delivered.
        hookResources(cl, matrix);
        hookLocaleList(cl, matrix);

        log(Log.INFO, TAG, "HOOKS OK pkg=" + packageName);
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

    // The REAL device locale, captured BEFORE any hook is installed.
    // It lets us tell "the system default" apart from "the app
    // explicitly selected a language". The latter must keep priority:
    // we never touch LocaleManager / AppCompatDelegate / per-app
    // locales, and we skip any Configuration that is not the device
    // default (i.e. one the app deliberately overrode).
    private static volatile Locale deviceLocale = null;
    private volatile boolean resourcesApplied = false;
    // Lets applyAppLocale() read the REAL application locales instead
    // of the spoofed value our own getApplicationLocales() hook returns.
    private static final ThreadLocal<Boolean> bypassAppLocales =
            new ThreadLocal<>();

    private static Locale spoofedLocale(JSONObject matrix) throws Exception {
        return new Locale(matrix.getString("locale_language"),
                matrix.getString("locale_country"));
    }

    /** True only when cfg still carries the untouched device default. */
    private static boolean isDeviceDefault(android.content.res.Configuration cfg) {
        if (cfg == null || deviceLocale == null) return false;
        try {
            android.os.LocaleList list = cfg.getLocales();
            if (list == null || list.isEmpty()) return false;
            Locale first = list.get(0);
            return first != null
                    && first.getLanguage().equalsIgnoreCase(deviceLocale.getLanguage())
                    && first.getCountry().equalsIgnoreCase(deviceLocale.getCountry());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Write the spoofed locale into a Configuration IN PLACE. */
    private static void applyLocale(android.content.res.Configuration cfg,
                                    Locale spoofed, android.os.LocaleList list) {
        if (cfg == null) return;
        try {
            // setLocales() also refreshes the deprecated .locale field,
            // which a lot of legacy/FB code still reads directly.
            cfg.setLocales(list);
        } catch (Throwable t) {
            try { cfg.setLocale(spoofed); } catch (Throwable ignored) {}
        }
    }

    /** Replace arg0 of a hooked call with a spoofed Configuration copy. */
    private Object proceedWithLocale(
            io.github.libxposed.api.XposedInterface.Chain chain,
            Locale spoofed, android.os.LocaleList list) throws Throwable {
        try {
            Object a0 = chain.getArg(0);
            if (a0 instanceof android.content.res.Configuration
                    && isDeviceDefault((android.content.res.Configuration) a0)) {
                android.content.res.Configuration c =
                        new android.content.res.Configuration(
                                (android.content.res.Configuration) a0);
                applyLocale(c, spoofed, list);
                Object[] args = chain.getArgs().toArray();
                args[0] = c;
                return chain.proceed(args);
            }
        } catch (Throwable ignored) {}
        return chain.proceed();
    }

    /** Replace EVERY Configuration argument of a framework config call. */
    private Object proceedWithSpoofedConfigs(
            io.github.libxposed.api.XposedInterface.Chain chain,
            Locale spoofed, android.os.LocaleList list) throws Throwable {
        try {
            Object[] args = chain.getArgs().toArray();
            boolean changed = false;
            for (int i = 0; i < args.length; i++) {
                Object a = args[i];
                if (a instanceof android.content.res.Configuration
                        && isDeviceDefault((android.content.res.Configuration) a)) {
                    android.content.res.Configuration c =
                            new android.content.res.Configuration(
                                    (android.content.res.Configuration) a);
                    applyLocale(c, spoofed, list);
                    args[i] = c;
                    changed = true;
                }
            }
            if (changed) return chain.proceed(args);
        } catch (Throwable ignored) {}
        return chain.proceed();
    }

    /**
     * Hook the paths system_server uses to PUSH an override
     * Configuration into this process. A per-app locale works this way
     * and does switch the fixed UI strings (proved on-device); hooking
     * only Java getters inside the process cannot reproduce it, because
     * FBT/Bloks read the pushed Configuration, not our mutated object.
     * We still skip any Configuration that is not the device default,
     * so a language the app selected itself keeps priority.
     */
    private void hookConfigDelivery(ClassLoader cl, final Locale spoofed,
                                    final android.os.LocaleList list) {
        String[] classes = {
                "android.app.ActivityThread",
                "android.app.ResourcesManager",
                "android.content.res.ResourcesImpl",
                "android.app.ContextImpl",
        };
        String[] names = {
                "handleConfigurationChanged",
                "updatePendingConfiguration",
                "applyConfigurationToResourcesLocked",
                "applyConfigurationToResources",
                "updateConfiguration",
                "createConfigurationContext",
        };
        int total = 0;
        for (String cn : classes) {
            try {
                Class<?> k = Class.forName(cn, true, cl);
                int n = 0;
                for (Method m : k.getDeclaredMethods()) {
                    boolean nameHit = false;
                    for (String want : names) {
                        if (m.getName().equals(want)) { nameHit = true; break; }
                    }
                    if (!nameHit) continue;
                    boolean hasCfg = false;
                    for (Class<?> p : m.getParameterTypes()) {
                        if (p == android.content.res.Configuration.class) {
                            hasCfg = true; break;
                        }
                    }
                    if (!hasCfg) continue;
                    hook(m).intercept(chain ->
                            proceedWithSpoofedConfigs(chain, spoofed, list));
                    n++;
                }
                total += n;
                log(Log.INFO, TAG, "CFG HOOKS " + cn + " x" + n);
            } catch (Throwable t) {
                log(Log.WARN, TAG, "cfg hooks fail " + cn + ": " + t.getMessage());
            }
        }
        log(Log.INFO, TAG, "CFG HOOKS total=" + total);
        hookLocaleManager(cl, list);
    }

    /**
     * App-level language (API 33 LocaleManager). When nothing was set
     * explicitly the framework returns an EMPTY list and the app falls
     * back to the device language — which is exactly why a system
     * per-app locale switches fixed UI strings while in-process hooks
     * do not. Return the spoofed list in that case. If the app or the
     * user DID choose a language, keep theirs: app choice wins.
     */
    private void hookLocaleManager(ClassLoader cl,
                                   final android.os.LocaleList list) {
        try {
            Class<?> lm = Class.forName("android.app.LocaleManager", true, cl);
            int n = 0;
            for (Method m : lm.getDeclaredMethods()) {
                if (!m.getName().equals("getApplicationLocales")) continue;
                if (m.getReturnType() != android.os.LocaleList.class) continue;
                hook(m).intercept(chain -> {
                    if (Boolean.TRUE.equals(bypassAppLocales.get())) {
                        return chain.proceed();
                    }
                    try {
                        Object real = chain.proceed();
                        if (real instanceof android.os.LocaleList
                                && !((android.os.LocaleList) real).isEmpty()) {
                            return real;   // explicit app/user language wins
                        }
                    } catch (Throwable ignored) {}
                    return list;
                });
                n++;
            }
            log(Log.INFO, TAG, "LM HOOKS getApplicationLocales x" + n);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "LM HOOKS FAIL: " + t.getMessage());
        }
    }

    /**
     * The only channel PROVEN on-device to switch this app's fixed UI
     * strings: Android 13+ per-app locales. Setting it from inside the
     * target process makes the module self-contained — no adb, no root,
     * no manual per-app setting — and it persists across restarts.
     * We write ONLY when nothing was set explicitly, so a language the
     * user or the app itself chose keeps priority.
     */
    private void applyAppLocale(Context ctx, Locale spoofed,
                                android.os.LocaleList list) {
        try {
            Object lm = ctx.getSystemService("locale");
            if (lm == null) {
                log(Log.WARN, TAG, "APP LOCALE FAIL: no LocaleManager");
                return;
            }
            Class<?> k = lm.getClass();
            Object real;
            bypassAppLocales.set(Boolean.TRUE);
            try {
                real = k.getMethod("getApplicationLocales").invoke(lm);
            } finally {
                bypassAppLocales.remove();
            }
            if (real instanceof android.os.LocaleList
                    && !((android.os.LocaleList) real).isEmpty()) {
                log(Log.INFO, TAG, "APP LOCALE KEEP (explicit): " + real);
                return;
            }
            k.getMethod("setApplicationLocales", android.os.LocaleList.class)
                    .invoke(lm, list);
            log(Log.INFO, TAG, "APP LOCALE SET -> " + spoofed);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "APP LOCALE FAIL: " + t);
        }
    }

    /** Push the spoofed Configuration down into AssetManager once. */
    private void applyToResources(Context ctx, Locale spoofed,
                                  android.os.LocaleList list) {
        if (ctx == null || resourcesApplied) return;
        try {
            // Do this FIRST: system_server will push an override
            // Configuration back into the process, which is what the
            // FBT/Bloks string tables actually read.
            applyAppLocale(ctx, spoofed, list);
            android.content.res.Resources res = ctx.getResources();
            if (res == null) return;
            android.content.res.Configuration cfg =
                    new android.content.res.Configuration(res.getConfiguration());
            applyLocale(cfg, spoofed, list);
            res.updateConfiguration(cfg, res.getDisplayMetrics());

            // Resources.getSystem() is a separate global instance; FBT
            // and other i18n tables often read its Configuration.
            try {
                android.content.res.Resources sys =
                        android.content.res.Resources.getSystem();
                android.content.res.Configuration sc =
                        new android.content.res.Configuration(sys.getConfiguration());
                applyLocale(sc, spoofed, list);
                sys.updateConfiguration(sc, sys.getDisplayMetrics());
            } catch (Throwable ignored) {}

            // The initial Configuration was pushed BEFORE the module's
            // hooks existed. Re-run the framework's own delivery path
            // once so every ResourcesImpl is rebuilt on the spoofed
            // locale — equivalent to a per-app locale, but in-process.
            // Signature differs by Android release, so match ANY
            // handleConfigurationChanged that takes a Configuration.
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object thread = at.getMethod("currentActivityThread").invoke(null);
                if (thread == null) {
                    log(Log.WARN, TAG, "CFG PUSH FAIL: no ActivityThread");
                } else {
                    boolean pushed = false;
                    StringBuilder seen = new StringBuilder();
                    for (Method m : at.getDeclaredMethods()) {
                        if (!m.getName().equals("handleConfigurationChanged")) continue;
                        Class<?>[] ps = m.getParameterTypes();
                        seen.append(m.getName()).append("(");
                        for (Class<?> p : ps) seen.append(p.getSimpleName()).append(",");
                        seen.append(") ");
                        int idx = -1;
                        for (int i = 0; i < ps.length; i++) {
                            if (ps[i] == android.content.res.Configuration.class) {
                                idx = i; break;
                            }
                        }
                        if (idx < 0) continue;
                        Object[] callArgs = new Object[ps.length];
                        for (int i = 0; i < ps.length; i++) {
                            if (i == idx) {
                                callArgs[i] = new android.content.res.Configuration(cfg);
                            } else if (ps[i] == boolean.class) callArgs[i] = false;
                            else if (ps[i] == int.class) callArgs[i] = 0;
                            else if (ps[i] == long.class) callArgs[i] = 0L;
                            else callArgs[i] = null;
                        }
                        m.setAccessible(true);
                        m.invoke(thread, callArgs);
                        log(Log.INFO, TAG, "CFG PUSH OK args=" + ps.length
                                + " sig=" + seen.toString().trim());
                        pushed = true;
                        break;
                    }
                    if (!pushed) {
                        log(Log.WARN, TAG, "CFG PUSH FAIL: no matching method; saw "
                                + seen.toString().trim());
                    }
                }
            } catch (Throwable t) {
                log(Log.WARN, TAG, "CFG PUSH FAIL: " + t);
            }

            resourcesApplied = true;
            log(Log.INFO, TAG, "RES APPLIED -> " + spoofed
                    + " (AssetManager now resolves "
                    + spoofed.getLanguage() + " resources)");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "RES FAIL: " + t.getMessage());
        }
    }

    private void hookLocale(ClassLoader cl, final JSONObject matrix) {
        try {
            final Locale spoofed = spoofedLocale(matrix);
            if (deviceLocale == null) {
                try { deviceLocale = Locale.getDefault(); }
                catch (Throwable t) { deviceLocale = Locale.SIMPLIFIED_CHINESE; }
            }

            // Cover BOTH overloads: getDefault() and
            // getDefault(Locale.Category) (FORMAT/DISPLAY drive dates,
            // numbers and relative-time strings).
            Class<?> localeClass = Class.forName("java.util.Locale", true, cl);
            int n = 0;
            for (Method m : localeClass.getDeclaredMethods()) {
                if (m.getName().equals("getDefault")) {
                    hook(m).intercept(chain -> spoofed);
                    n++;
                }
            }
            log(Log.INFO, TAG, "hooked Locale.getDefault x" + n + " -> " + spoofed);

            // WebView / RN / split_browser_engine read raw system props.
            try {
                Class<?> sp = Class.forName("android.os.SystemProperties", true, cl);
                for (Method m : sp.getDeclaredMethods()) {
                    if (!m.getName().equals("get")) continue;
                    Class<?>[] ps = m.getParameterTypes();
                    if (ps.length == 0 || ps[0] != String.class) continue;
                    hook(m).intercept(chain -> {
                        try {
                            Object k = chain.getArg(0);
                            String key = k instanceof String ? (String) k : "";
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

    private void hookResources(ClassLoader cl, final JSONObject matrix) {
        try {
            final Locale spoofed = spoofedLocale(matrix);
            final android.os.LocaleList spoofedList =
                    new android.os.LocaleList(spoofed);

            Class<?> resClass = Class.forName("android.content.res.Resources", true, cl);

            // 1) getConfiguration(): mutate the SHARED Configuration in
            // place instead of returning a copy. A copy only fooled code
            // that called the getter; anything that cached the object,
            // read .locale / .getLocales() directly, or relied on the
            // AssetManager (which selects values-zh-rCN resources) still
            // saw Chinese -> the "fixed UI strings stay Chinese" half.
            Method gc = resClass.getDeclaredMethod("getConfiguration");
            hook(gc).intercept(chain -> {
                Object r = chain.proceed();
                if (r instanceof android.content.res.Configuration) {
                    android.content.res.Configuration cfg =
                            (android.content.res.Configuration) r;
                    if (isDeviceDefault(cfg)) applyLocale(cfg, spoofed, spoofedList);
                }
                return r;
            });

            // 2) updateConfiguration(): keep AssetManager on the spoofed
            // locale whenever the framework or the app re-applies a
            // configuration. This is the call that actually switches
            // values-zh-rCN -> values.
            try {
                Method uc = resClass.getDeclaredMethod("updateConfiguration",
                        android.content.res.Configuration.class,
                        android.util.DisplayMetrics.class);
                hook(uc).intercept(chain ->
                        proceedWithLocale(chain, spoofed, spoofedList));
            } catch (Throwable ignored) {}

            // 2b) ResourcesImpl.updateConfiguration(...) is the hidden
            // path Android 12+ actually uses internally. Signature varies
            // by release, so match by name + first parameter type.
            try {
                Class<?> impl = Class.forName("android.content.res.ResourcesImpl", true, cl);
                int ni = 0;
                for (Method mm : impl.getDeclaredMethods()) {
                    if (!mm.getName().equals("updateConfiguration")) continue;
                    Class<?>[] ps = mm.getParameterTypes();
                    if (ps.length == 0
                            || ps[0] != android.content.res.Configuration.class) continue;
                    hook(mm).intercept(chain ->
                            proceedWithLocale(chain, spoofed, spoofedList));
                    ni++;
                }
                log(Log.INFO, TAG, "hooked ResourcesImpl.updateConfiguration x" + ni);
            } catch (Throwable t) {
                log(Log.WARN, TAG, "resourcesimpl hook fail: " + t.getMessage());
            }

            // 3) attachBaseContext(): the first moment a real Context
            // exists. Push the config into AssetManager once, otherwise
            // nothing changes until Android happens to re-apply config.
            try {
                Class<?> cw = Class.forName("android.content.ContextWrapper", true, cl);
                Method ab = cw.getDeclaredMethod("attachBaseContext", Context.class);
                hook(ab).intercept(chain -> {
                    Object r = chain.proceed();
                    try {
                        Object base = chain.getArg(0);
                        if (base instanceof Context) {
                            applyToResources((Context) base, spoofed, spoofedList);
                        }
                    } catch (Throwable ignored) {}
                    return r;
                });
            } catch (Throwable t) {
                log(Log.WARN, TAG, "attachBaseContext hook fail: " + t.getMessage());
            }

            // 4) The framework's config-delivery path (the one a
            // system per-app locale uses). Without this the fixed UI
            // strings keep the device language no matter what we do
            // to the Java getters inside this process.
            hookConfigDelivery(cl, spoofed, spoofedList);

            log(Log.INFO, TAG, "hooked Resources.getConfiguration -> " + spoofed
                    + " (in-place + AssetManager)");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "resources hook fail: " + t.getMessage());
        }
    }

    private void hookLocaleList(ClassLoader cl, final JSONObject matrix) {
        try {
            final android.os.LocaleList spoofedList =
                    new android.os.LocaleList(spoofedLocale(matrix));

            // getAdjustedDefault() is a SEPARATE static used by the
            // framework, WebView/Chromium and resource fallback. Hooking
            // only getDefault() leaves it returning the real zh-CN list.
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
