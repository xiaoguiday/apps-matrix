package com.matrix.env;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.service.XposedService;

/**
 * Home-screen status that only reports things the UI can actually prove.
 *
 * The old "最近一次加载" line was read from MatrixProvider: the module
 * (inside the TARGET app's process) reported each load over Binder.
 * That reverse channel is blocked by Android 11+ package visibility
 * for targets such as TikTok, so the line always said "暂无记录" even
 * when the module had loaded and the spoofing was working. libxposed
 * API 101 has no usable reverse channel: XposedInterface only offers
 * a one-way log(), and getRemotePreferences()/openRemoteFile() are
 * read-only in hooked apps. So a "did the module load?" indicator
 * cannot be built honestly from this process.
 *
 * Instead we report, with an explicit success/failure verdict:
 *   1. Config delivery  — did the UI successfully write to the daemon?
 *   2. Framework channel — is the service bound and does it support
 *      remote capability (PROP_CAP_REMOTE)?
 *   3. Scope             — are all configured packages actually ticked
 *      in LSPosed (getScope())? This is the most common real failure.
 *   4. Module load       — honestly marked "cannot be determined
 *      automatically", with the exact way to verify it.
 *
 * No emoji, no guessing, no "暂无记录" that looks like a failure.
 */
public class ModuleStatus {
    private static final String TAG = "AppsMatrix";

    private static final String KEY_SYNC_TIME = "last_sync_time";
    private static final String KEY_SYNC_OK = "last_sync_ok";
    private static final String KEY_SYNC_ERROR = "last_sync_error";
    private static final String KEY_SYNC_PKGS = "last_sync_pkgs";

    /** Record the outcome of a config push. Called by whichever store the branch uses. */
    public static void recordSync(Context ctx, boolean ok, String error, int pkgCount) {
        try {
            ConfigStore.prefs(ctx).edit()
                    .putLong(KEY_SYNC_TIME, System.currentTimeMillis())
                    .putBoolean(KEY_SYNC_OK, ok)
                    .putString(KEY_SYNC_ERROR, error == null ? "" : error)
                    .putInt(KEY_SYNC_PKGS, pkgCount)
                    .commit();
        } catch (Throwable t) {
            Log.w(TAG, "record sync failed: " + t.getMessage());
        }
    }

    /**
     * Build the whole status block. configPkgs are the packages the
     * user has configured (non-empty when called).
     */
    public static String build(Context ctx, List<String> configPkgs) {
        StringBuilder sb = new StringBuilder("模块状态：\n");
        XposedService service = App.service;

        // ---- 1. Framework service + remote capability ----
        boolean remoteCapable = false;
        String channelVerdict;
        if (service == null) {
            channelVerdict = "失败：LSPosed 服务未连接（模块需在管理器里启用，并勾选自身）";
        } else {
            try {
                remoteCapable = (service.getFrameworkProperties()
                        & XposedService.PROP_CAP_REMOTE) != 0;
                channelVerdict = remoteCapable
                        ? "成功：已连接，框架支持远程配置"
                        : "失败：框架不支持远程配置（PROP_CAP_REMOTE 缺失）";
            } catch (Throwable t) {
                channelVerdict = "失败：框架能力查询异常（" + t.getClass().getSimpleName() + "）";
            }
        }

        // ---- 2. Config delivery (the one thing we can prove end-to-end) ----
        SharedPreferences prefs = ConfigStore.prefs(ctx);
        long t = prefs.getLong(KEY_SYNC_TIME, 0);
        boolean ok = prefs.getBoolean(KEY_SYNC_OK, false);
        String err = prefs.getString(KEY_SYNC_ERROR, "");
        int pkgs = prefs.getInt(KEY_SYNC_PKGS, 0);
        String deliveryVerdict;
        if (service == null) {
            deliveryVerdict = "失败：配置未下发（服务未连接）";
        } else if (!remoteCapable && t == 0) {
            deliveryVerdict = "失败：配置无法下发（框架不支持远程配置）";
        } else if (t == 0) {
            deliveryVerdict = "待确认：尚未同步，保存一次配置或重开本页";
        } else if (ok) {
            deliveryVerdict = "成功：配置已下发 "
                    + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                            .format(new java.util.Date(t))
                    + "（" + pkgs + " 个应用）";
        } else {
            deliveryVerdict = "失败：配置下发失败"
                    + (err == null || err.length() == 0 ? "" : "（" + err + "）");
        }

        // ---- 3. Scope: a real, decidable cause of "module does nothing" ----
        String scopeVerdict;
        if (service == null) {
            scopeVerdict = "未知：服务未连接";
        } else {
            try {
                List<String> scope = service.getScope();
                if (scope == null || scope.isEmpty()) {
                    scopeVerdict = "失败：作用域为空（LSPosed 里还没勾选任何 App）";
                } else {
                    List<String> missing = new ArrayList<>();
                    for (String pkg : configPkgs) {
                        if (!scope.contains(pkg)) missing.add(pkg);
                    }
                    if (missing.isEmpty()) {
                        scopeVerdict = "成功：已勾选（" + configPkgs.size() + "/"
                                + configPkgs.size() + " 个配置目标）";
                    } else {
                        scopeVerdict = "失败：未勾选 " + join(missing)
                                + "（在 LSPosed 作用域里勾上并重启该 App）";
                    }
                }
            } catch (Throwable e) {
                scopeVerdict = "未知：作用域查询失败（" + e.getClass().getSimpleName() + "）";
            }
        }

        sb.append("配置下发：").append(deliveryVerdict).append("\n");
        sb.append("框架通道：").append(channelVerdict).append("\n");
        sb.append("作用域：").append(scopeVerdict).append("\n");
        sb.append("模块加载：无法自动判定 —— 看目标 App 表现，或 LSPosed 日志搜 AppsMatrix");
        sb.append("（LOAD OK / LOAD FAIL）");
        return sb.toString();
    }

    private static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(items.get(i));
            if (i == 2 && items.size() > 3) {
                sb.append(" 等 ").append(items.size()).append(" 个");
                break;
            }
        }
        return sb.toString();
    }
}
