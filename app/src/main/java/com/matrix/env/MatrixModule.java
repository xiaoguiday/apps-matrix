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
            return (Context) m.invoke(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private JSONObject loadMatrixFor(String packageName) {
        // 1. ContentProvider first (authoritative): the module runs in
        // the target app's process, so it asks this app's exported
        // provider for the matrix over Binder. This is the channel that
        // actually works across UIDs. If the UI has saved anything, it
        // is authoritative: a package missing from it means
        // "no spoofing", so return null.
        try {
            Context appCtx = currentApplication();
            if (appCtx != null) {
                Bundle result = appCtx.getContentResolver().call(
                        Uri.parse("content://" + MatrixProvider.AUTHORITY),
                        MatrixProvider.METHOD_GET_MATRIX, null, null);
                if (result != null) {
                    String json = result.getString(MatrixProvider.KEY_MATRIX_JSON, null);
                    if (json != null && json.length() > 0) {
                        JSONObject root = new JSONObject(json);
                        if (root.has(packageName)) {
                            return root.getJSONObject(packageName);
                        }
                        return null;
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": provider read failed: " + t.getMessage());
        }

        // 2. UI-saved config via XSharedPreferences: MainActivity writes
        // the whole matrix as JSON into SharedPreferences ("matrix_prefs"
        // / "matrix_json"). NOTE: this reads the prefs file directly and
        // fails on modern Android when the file is MODE_PRIVATE, which
        // is why the provider above is tried first. Kept as fallback.
        try {
            XSharedPreferences prefs = new XSharedPreferences("com.matrix.env", "matrix_prefs");
            prefs.reload();
            String json = prefs.getString("matrix_json", null);
            if (json != null && json.length() > 0) {
                JSONObject root = new JSONObject(json);
                if (root.has(packageName)) {
                    return root.getJSONObject(packageName);
                }
                return null;
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": XSharedPreferences read failed: " + t.getMessage());
        }

        // 3. Fallback: baked-in assets/matrix.json (first launch, or UI never opened).
        try {
            // Read from module's own APK assets via classloader
            java.io.InputStream is = getClass().getClassLoader().getResourceAsStream("assets/matrix.json");
            if (is == null) {
                XposedBridge.log(TAG + ": matrix.json not found in classloader resources");
                return null;
            }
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
                return root.getJSONObject(packageName);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": config error: " + t.getMessage());
        }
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
