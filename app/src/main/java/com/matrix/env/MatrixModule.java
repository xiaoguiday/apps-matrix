package com.matrix.env;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MatrixModule implements IXposedHookLoadPackage {

    private static final String TAG = "AppsMatrix";
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        XposedBridge.log(TAG + ": handleLoadPackage called for " + lpparam.packageName);
        // Load config
        JSONObject matrix = loadMatrixFor(lpparam.packageName);
        // Report every load (even without a config) so the UI can show
        // whether the module actually got into this app's process.
        reportLoaded(lpparam.packageName, matrix != null);
        if (matrix == null) {
            XposedBridge.log(TAG + ": no matrix for " + lpparam.packageName + ", skipping");
            return;
        }

        XposedBridge.log(TAG + ": hooking " + lpparam.packageName);

        // Hook TelephonyManager in this app's process
        hookMethod(lpparam, "getSimOperator", matrix, "sim_operator");
        hookMethod(lpparam, "getSimOperatorName", matrix, "sim_operator_name");
        hookMethod(lpparam, "getSimCountryIso", matrix, "sim_country");
        hookMethod(lpparam, "getNetworkOperator", matrix, "network_operator");
        hookMethod(lpparam, "getNetworkOperatorName", matrix, "network_operator_name");
        hookMethod(lpparam, "getNetworkCountryIso", matrix, "network_country");

        // Hook Locale
        hookLocale(lpparam, matrix);

        // Hook TimeZone
        hookTimeZone(lpparam, matrix);

        // Hook Resources / LocaleList: apps (TikTok included) read their
        // UI language from Resources.getConfiguration(), NOT from
        // Locale.getDefault(). Without these hooks the language never
        // visibly changes even when the config is delivered.
        hookResources(lpparam, matrix);
        hookLocaleList(lpparam, matrix);

        XposedBridge.log(TAG + ": all hooks installed for " + lpparam.packageName);
    }

    /**
     * The Application of the process this module is running in.
     * (AndroidAppHelper is not in Xposed API 82, so use reflection on
     * ActivityThread instead — the standard way in Xposed modules.)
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
     * if handleLoadPackage runs before it exists, the ActivityThread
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
    // what each source returned. Reported to the UI so the user can see
    // exactly which link in the config path is broken.
    private String lastSource = "none";
    private String lastDiag = "";

    /** Tell the UI (via MatrixProvider) that this module loaded into a process. */
    private void reportLoaded(String packageName, boolean hasConfig) {
        try {
            Context appCtx = anyContext();
            if (appCtx == null) return;
            Bundle extras = new Bundle();
            extras.putBoolean("has_config", hasConfig);
            extras.putString("source", lastSource);
            extras.putString("diag", lastDiag);
            appCtx.getContentResolver().call(
                    Uri.parse("content://" + MatrixProvider.AUTHORITY),
                    MatrixProvider.METHOD_REPORT_LOADED, packageName, extras);
        } catch (Throwable ignored) {}
    }

    private JSONObject loadMatrixFor(String packageName) {
        lastSource = "none";
        StringBuilder diag = new StringBuilder();

        // 1. XSharedPreferences FIRST — the official LSPosed path.
        // The app saves matrix_prefs in MODE_WORLD_READABLE, so the
        // framework redirects the file to a daemon-managed location
        // this process can read (LSPosed wiki, "New XSharedPreferences",
        // API 93+; our xposedminversion is 93). This used to be second
        // because the app saved MODE_PRIVATE, which is never shared.
        // If the UI has saved anything, it is authoritative: a package
        // missing from it means "no spoofing", so return null.
        try {
            XSharedPreferences prefs = new XSharedPreferences("com.matrix.env", "matrix_prefs");
            prefs.reload();
            String json = prefs.getString("matrix_json", null);
            if (json == null || json.length() == 0) {
                diag.append("xshared:empty;");
            } else {
                JSONObject root = new JSONObject(json);
                if (root.has(packageName)) {
                    lastSource = "xshared";
                    diag.append("xshared:found;");
                    lastDiag = diag.toString();
                    return root.getJSONObject(packageName);
                }
                diag.append("xshared:no-pkg;");
                lastDiag = diag.toString();
                return null;
            }
        } catch (Throwable t) {
            diag.append("xshared:error;");
            XposedBridge.log(TAG + ": XSharedPreferences read failed: " + t.getMessage());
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
            XposedBridge.log(TAG + ": provider read failed: " + t.getMessage());
        }

        // 3. Fallback: baked-in assets/matrix.json (first launch, or UI never opened).
        // This is the ORIGINAL developer's path, unchanged: the classloader
        // reads assets/matrix.json from this module's own APK. It is empty
        // ({}) by the user's requirement, so it normally finds nothing.
        try {
            // Read from module's own APK assets via classloader
            java.io.InputStream is = getClass().getClassLoader().getResourceAsStream("assets/matrix.json");
            if (is == null) {
                diag.append("assets:missing;");
                XposedBridge.log(TAG + ": matrix.json not found in classloader resources");
            } else {
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                byte[] tmp = new byte[1024];
                int len;
                while ((len = is.read(tmp)) != -1) {
                    baos.write(tmp, 0, len);
                }
                is.close();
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
            XposedBridge.log(TAG + ": config error: " + t.getMessage());
        }
        lastDiag = diag.toString();
        XposedBridge.log(TAG + ": no config for " + packageName + " [" + lastDiag + "]");
        return null;
    }

    private void hookMethod(XC_LoadPackage.LoadPackageParam lpparam,
                            final String methodName, final JSONObject matrix, final String configKey) {
        // Hook no-arg overload
        try {
            XposedHelpers.findAndHookMethod(
                "android.telephony.TelephonyManager",
                lpparam.classLoader,
                methodName,
                new XC_MethodHook() {
                    @Override
                    public void afterHookedMethod(MethodHookParam param) {
                        try {
                            String val = matrix.getString(configKey);
                            param.setResult(val);
                            XposedBridge.log(TAG + ": " + methodName + " -> " + val);
                        } catch (Throwable ignored) {}
                    }
                }
            );
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": hook fail " + methodName + ": " + t.getMessage());
        }

        // Hook int-subscriptionId overload
        try {
            XposedHelpers.findAndHookMethod(
                "android.telephony.TelephonyManager",
                lpparam.classLoader,
                methodName,
                int.class,
                new XC_MethodHook() {
                    @Override
                    public void afterHookedMethod(MethodHookParam param) {
                        try {
                            String val = matrix.getString(configKey);
                            param.setResult(val);
                        } catch (Throwable ignored) {}
                    }
                }
            );
        } catch (Throwable ignored) {}
    }

    private void hookLocale(XC_LoadPackage.LoadPackageParam lpparam, final JSONObject matrix) {
        try {
            final String lang = matrix.getString("locale_language");
            final String country = matrix.getString("locale_country");
            final Locale spoofed = new Locale(lang, country);

            XposedHelpers.findAndHookMethod(
                "java.util.Locale",
                lpparam.classLoader,
                "getDefault",
                new XC_MethodHook() {
                    @Override
                    public void afterHookedMethod(MethodHookParam param) {
                        param.setResult(spoofed);
                    }
                }
            );
            XposedBridge.log(TAG + ": hooked Locale -> " + spoofed);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": locale hook fail: " + t.getMessage());
        }
    }

    private void hookResources(XC_LoadPackage.LoadPackageParam lpparam, final JSONObject matrix) {
        try {
            final String lang = matrix.getString("locale_language");
            final String country = matrix.getString("locale_country");
            final Locale spoofed = new Locale(lang, country);

            XposedHelpers.findAndHookMethod(
                "android.content.res.Resources",
                lpparam.classLoader,
                "getConfiguration",
                new XC_MethodHook() {
                    @Override
                    public void afterHookedMethod(MethodHookParam param) {
                        try {
                            android.content.res.Configuration cfg =
                                    (android.content.res.Configuration) param.getResult();
                            if (cfg != null) {
                                // Return a copy, never mutate the shared object.
                                android.content.res.Configuration copy =
                                        new android.content.res.Configuration(cfg);
                                copy.setLocale(spoofed);
                                param.setResult(copy);
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            );
            XposedBridge.log(TAG + ": hooked Resources.getConfiguration -> " + spoofed);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": resources hook fail: " + t.getMessage());
        }
    }

    private void hookLocaleList(XC_LoadPackage.LoadPackageParam lpparam, final JSONObject matrix) {
        try {
            final String lang = matrix.getString("locale_language");
            final String country = matrix.getString("locale_country");
            final android.os.LocaleList spoofedList =
                    new android.os.LocaleList(new Locale(lang, country));

            XposedHelpers.findAndHookMethod(
                "android.os.LocaleList",
                lpparam.classLoader,
                "getDefault",
                new XC_MethodHook() {
                    @Override
                    public void afterHookedMethod(MethodHookParam param) {
                        param.setResult(spoofedList);
                    }
                }
            );
            XposedBridge.log(TAG + ": hooked LocaleList.getDefault");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": localelist hook fail: " + t.getMessage());
        }
    }

    private void hookTimeZone(XC_LoadPackage.LoadPackageParam lpparam, final JSONObject matrix) {
        try {
            final String tz = matrix.getString("timezone");
            final TimeZone spoofedTz = TimeZone.getTimeZone(tz);

            XposedHelpers.findAndHookMethod(
                "java.util.TimeZone",
                lpparam.classLoader,
                "getDefault",
                new XC_MethodHook() {
                    @Override
                    public void afterHookedMethod(MethodHookParam param) {
                        param.setResult(spoofedTz);
                    }
                }
            );
            XposedBridge.log(TAG + ": hooked TimeZone -> " + tz);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": timezone hook fail: " + t.getMessage());
        }
    }
}
