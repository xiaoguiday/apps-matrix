package com.matrix.env;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;

import org.json.JSONObject;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Launcher UI for AppsMatrix.
 *
 * Flow the user asked for:
 *   1. Pick an already-installed app from a list.
 *   2. Pick a default region preset (China / Taiwan / Japan /
 *      Hong Kong / Singapore / US …) or a custom preset you saved.
 *      The preset fills carrier + locale + timezone consistently.
 *   3. The profile is saved to SharedPreferences. Edit / delete it
 *      later from the list, or import / export the whole matrix as JSON.
 *
 * IMPORTANT: a newly installed app has NO default config. Nothing is
 * auto-assigned. It is only spoofed after you pick it here, choose a
 * region (or a custom region), and save. MatrixModule returns null
 * for apps with no saved profile, so they run unmodified.
 *
 * No recompile is needed: MatrixModule reads the saved matrix from
 * this app's exported MatrixProvider (ContentResolver.call), and the
 * target app only needs a restart. The module also reports each load
 * back through the provider, shown above as "模块状态".
 */
public class MainActivity extends Activity {

    private Map<String, MatrixConfig> configs = new LinkedHashMap<>();
    private List<MatrixConfig> configList = new ArrayList<>();
    private ConfigAdapter adapter;
    private ListView listView;
    private TextView tvEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        listView = findViewById(R.id.list_configs);
        tvEmpty = findViewById(R.id.tv_empty);
        adapter = new ConfigAdapter();
        listView.setAdapter(adapter);

        findViewById(R.id.btn_add_app).setOnClickListener(v -> showInstalledAppPicker());
        findViewById(R.id.btn_add_manual).setOnClickListener(v -> showEditDialog(null));
        findViewById(R.id.btn_custom_preset).setOnClickListener(v -> showCustomPresetDialog(null, null));
        findViewById(R.id.btn_manage_presets).setOnClickListener(v -> showManageCustomPresets());
        findViewById(R.id.btn_import).setOnClickListener(v -> showImportDialog());
        findViewById(R.id.btn_export).setOnClickListener(v -> showExportDialog());
        findViewById(R.id.btn_reset).setOnClickListener(v -> showResetDialog());

        reload();
    }

    private void reload() {
        configs = ConfigStore.loadAll(this);
        configList = new ArrayList<>(configs.values());
        adapter.notifyDataSetChanged();
        tvEmpty.setVisibility(configList.isEmpty() ? View.VISIBLE : View.GONE);
        refreshStatus();
    }

    /**
     * Show whether the module actually loaded into each configured app.
     * The module reports every load to MatrixProvider; without this the
     * user cannot tell "LSPosed scope wrong" from "config wrong".
     */
    private void refreshStatus() {
        TextView tvStatus = findViewById(R.id.tv_status);
        if (tvStatus == null) return;
        if (configList.isEmpty()) {
            tvStatus.setText("模块状态：还没有配置");
            return;
        }
        try {
            Bundle result = getContentResolver().call(
                    Uri.parse("content://" + MatrixProvider.AUTHORITY),
                    MatrixProvider.METHOD_GET_STATUS, null, null);
            String json = result != null
                    ? result.getString(MatrixProvider.KEY_STATUS, "{}") : "{}";
            JSONObject loads = new JSONObject(json == null ? "{}" : json);
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                    "HH:mm", java.util.Locale.getDefault());
            StringBuilder sb = new StringBuilder("模块状态：\n");
            for (MatrixConfig c : configList) {
                if (loads.has(c.packageName)) {
                    JSONObject e = loads.getJSONObject(c.packageName);
                    sb.append("• ").append(c.label).append("：已加载")
                            .append(e.optBoolean("has_config", false) ? "，有配置" : "，无配置")
                            .append("，来源 ").append(e.optString("source", "none"))
                            .append("，")
                            .append(fmt.format(new java.util.Date(e.optLong("time", 0))))
                            .append("\n");
                    String diag = e.optString("diag", "");
                    if (!diag.isEmpty()) {
                        sb.append("  诊断：").append(diag).append("\n");
                    }
                } else {
                    // No report arrived. The report itself travels over
                    // the provider, which Android 11+ package visibility
                    // can block — so "no report" does NOT prove the
                    // module is absent. Verify by visible effect instead.
                    sb.append("• ").append(c.label)
                            .append("：未收到加载回传，请直接看 TikTok 界面语言是否已变\n");
                }
            }
            // Most recent load of ANY package: if the module only ever
            // loads into e.g. "android", this line shows it — proving
            // the module runs but the target app is not in its scope.
            String newestPkg = null;
            long newestTime = 0;
            java.util.Iterator<String> keys = loads.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                long t = loads.getJSONObject(pkg).optLong("time", 0);
                if (t > newestTime) {
                    newestTime = t;
                    newestPkg = pkg;
                }
            }
            if (newestPkg != null) {
                sb.append("最近一次加载：").append(newestPkg).append("，")
                        .append(fmt.format(new java.util.Date(newestTime)))
                        .append("\n");
            }
            sb.append("配置通道：")
                    .append(ConfigStore.isSharedMode()
                            ? "共享模式（LSPosed 可读）"
                            : "私有模式（LSPosed 可能读不到）");
            tvStatus.setText(sb.toString().trim());
        } catch (Exception e) {
            tvStatus.setText("模块状态：读取失败");
        }
    }

    private void saveAndReload() {
        ConfigStore.saveAll(this, configs);
        reload();
        Toast.makeText(this, "已保存，重启目标 App 后生效", Toast.LENGTH_SHORT).show();
    }

    // ---- 1. Pick an installed app ----

    private static class InstalledApp {
        final String label;
        final String packageName;
        InstalledApp(String label, String packageName) {
            this.label = label;
            this.packageName = packageName;
        }
        @Override public String toString() {
            return label + "\n" + packageName;
        }
    }

    private void showInstalledAppPicker() {
        PackageManager pm = getPackageManager();
        List<InstalledApp> apps = new ArrayList<>();
        // Primary: all installed apps. Requires QUERY_ALL_PACKAGES on
        // Android 11+ (declared in the manifest); without it this list
        // comes back empty, which was the reported bug.
        try {
            List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            for (ApplicationInfo info : installed) {
                // User apps only, but keep updated system apps (e.g. a
                // preinstalled app the user updated): skip pure system
                // apps, skip ourselves.
                boolean isSystem = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                boolean isUpdatedSystem = (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                if (isSystem && !isUpdatedSystem) continue;
                if (info.packageName.equals(getPackageName())) continue;
                String label = String.valueOf(pm.getApplicationLabel(info));
                apps.add(new InstalledApp(label, info.packageName));
            }
        } catch (Exception ignored) {}
        // Fallback: if package visibility still returns nothing, list
        // launchable apps via the MAIN/LAUNCHER intent (covered by the
        // <queries> element in the manifest).
        if (apps.isEmpty()) {
            try {
                android.content.Intent launcher = new android.content.Intent(
                        android.content.Intent.ACTION_MAIN);
                launcher.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
                List<android.content.pm.ResolveInfo> resolved =
                        pm.queryIntentActivities(launcher, 0);
                for (android.content.pm.ResolveInfo ri : resolved) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName())) continue;
                    String label = String.valueOf(ri.loadLabel(pm));
                    boolean exists = false;
                    for (InstalledApp a : apps) {
                        if (a.packageName.equals(pkg)) { exists = true; break; }
                    }
                    if (!exists) apps.add(new InstalledApp(label, pkg));
                }
            } catch (Exception ignored) {}
        }
        Collections.sort(apps, (a, b) -> a.label.compareToIgnoreCase(b.label));
        if (apps.isEmpty()) {
            Toast.makeText(this, "没有找到已安装的用户应用：请确认已授予查看已安装应用权限", Toast.LENGTH_LONG).show();
            return;
        }

        // Hide apps that already have a profile, so the list stays useful.
        // (They can still be edited from the main list.)
        List<InstalledApp> unconfigured = new ArrayList<>();
        for (InstalledApp app : apps) {
            if (!configs.containsKey(app.packageName)) unconfigured.add(app);
        }
        final List<InstalledApp> shown = unconfigured.isEmpty() ? apps : unconfigured;

        ArrayAdapter<InstalledApp> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, shown);
        new AlertDialog.Builder(this)
                .setTitle(unconfigured.isEmpty()
                        ? "选择已安装应用（都已有配置，可编辑）"
                        : "选择已安装应用")
                .setAdapter(adapter, (dialog, which) -> {
                    InstalledApp app = shown.get(which);
                    if (configs.containsKey(app.packageName)) {
                        showEditDialog(configs.get(app.packageName));
                    } else {
                        showRegionPicker(app);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---- 2. Pick a default region preset ----
    // No default is assigned to a new app. The user must pick a region
    // here and save; cancelling leaves the app with no profile.

    private void showRegionPicker(final InstalledApp app) {
        final List<RegionPreset> presets = PresetStore.loadAll(this);
        ArrayAdapter<RegionPreset> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, presets);
        new AlertDialog.Builder(this)
                .setTitle("给 " + app.label + " 选默认地区")
                .setAdapter(adapter, (dialog, which) -> {
                    RegionPreset preset = presets.get(which);
                    MatrixConfig config = MatrixConfig.fromPreset(
                            app.packageName, app.label, preset);
                    configs.put(app.packageName, config);
                    saveAndReload();
                    // Offer a quick fine-tune right after creation.
                    showEditDialog(config);
                })
                .setNeutralButton("自定义地区…", (dialog, which) -> showCustomPresetDialog(null, app))
                .setNegativeButton("取消", null)
                .show();
    }

    // ---- Custom region presets: create, save, manage ----

    private void showCustomPresetDialog(final RegionPreset existing, final InstalledApp targetApp) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_preset, null);
        final EditText etName = view.findViewById(R.id.et_preset_name);
        final EditText etSimOp = view.findViewById(R.id.et_preset_sim_operator);
        final EditText etSimOpName = view.findViewById(R.id.et_preset_sim_operator_name);
        final EditText etSimCountry = view.findViewById(R.id.et_preset_sim_country);
        final EditText etNetOp = view.findViewById(R.id.et_preset_network_operator);
        final EditText etNetOpName = view.findViewById(R.id.et_preset_network_operator_name);
        final EditText etNetCountry = view.findViewById(R.id.et_preset_network_country);
        final EditText etLang = view.findViewById(R.id.et_preset_locale_language);
        final EditText etLocaleCountry = view.findViewById(R.id.et_preset_locale_country);
        final EditText etTz = view.findViewById(R.id.et_preset_timezone);

        if (existing != null) {
            etName.setText(existing.name);
            etSimOp.setText(existing.simOperator);
            etSimOpName.setText(existing.simOperatorName);
            etSimCountry.setText(existing.simCountry);
            etNetOp.setText(existing.networkOperator);
            etNetOpName.setText(existing.networkOperatorName);
            etNetCountry.setText(existing.networkCountry);
            etLang.setText(existing.localeLanguage);
            etLocaleCountry.setText(existing.localeCountry);
            etTz.setText(existing.timezone);
        }

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "自定义地区" : "编辑自定义地区")
                .setView(view)
                .setPositiveButton("保存", (dialog, which) -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "预设名不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    RegionPreset preset = new RegionPreset(
                            name,
                            etSimOp.getText().toString().trim(),
                            etSimOpName.getText().toString().trim(),
                            etSimCountry.getText().toString().trim(),
                            etNetOp.getText().toString().trim(),
                            etNetOpName.getText().toString().trim(),
                            etNetCountry.getText().toString().trim(),
                            etLang.getText().toString().trim(),
                            etLocaleCountry.getText().toString().trim(),
                            etTz.getText().toString().trim());
                    PresetStore.addCustom(this, preset);
                    Toast.makeText(this, "地区已保存，下次选地区时可以直接用", Toast.LENGTH_SHORT).show();
                    // If we came from picking a region for an app, apply it now.
                    if (targetApp != null) {
                        MatrixConfig config = MatrixConfig.fromPreset(
                                targetApp.packageName, targetApp.label, preset);
                        configs.put(targetApp.packageName, config);
                        saveAndReload();
                        showEditDialog(config);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showManageCustomPresets() {
        // Bug fix: this used to list ONLY custom presets, so with no
        // custom preset saved it showed nothing (toast + return).
        // Now it lists ALL presets: built-in first, then custom.
        final List<RegionPreset> all = PresetStore.loadAll(this);
        final List<RegionPreset> custom = PresetStore.loadCustom(this);
        final List<String> display = new ArrayList<>();
        for (RegionPreset p : all) {
            boolean isCustom = false;
            for (RegionPreset c : custom) {
                if (c.name.equals(p.name)) { isCustom = true; break; }
            }
            display.add(p.name + (isCustom ? "（自定义，可删）" : "（内置）")
                    + "\n" + p.simOperatorName + " · "
                    + p.localeLanguage + "_" + p.localeCountry
                    + " · " + p.timezone);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, display);
        new AlertDialog.Builder(this)
                .setTitle("地区预设（共 " + all.size() + " 个，点自定义可删除）")
                .setAdapter(adapter, (dialog, which) -> {
                    final RegionPreset preset = all.get(which);
                    boolean isCustom = false;
                    for (RegionPreset c : custom) {
                        if (c.name.equals(preset.name)) { isCustom = true; break; }
                    }
                    if (!isCustom) {
                        Toast.makeText(this,
                                "内置预设不能删除：" + preset.name
                                        + "（" + preset.summaryForManage() + "）",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    new AlertDialog.Builder(this)
                            .setTitle("删除自定义地区")
                            .setMessage("删除「" + preset.name + "」？已用它生成的 App 配置不受影响。")
                            .setPositiveButton("删除", (d, w) -> {
                                PresetStore.deleteCustom(this, preset.name);
                                Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
                            })
                            .setNegativeButton("取消", null)
                            .show();
                })
                .setPositiveButton("新建自定义", (dialog, which) -> showCustomPresetDialog(null, null))
                .setNegativeButton("关闭", null)
                .show();
    }

    // ---- Edit / add manually ----

    private void showEditDialog(final MatrixConfig existing) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_edit, null);
        final EditText etPackage = view.findViewById(R.id.et_package);
        final EditText etLabel = view.findViewById(R.id.et_label);
        final EditText etSimOp = view.findViewById(R.id.et_sim_operator);
        final EditText etSimOpName = view.findViewById(R.id.et_sim_operator_name);
        final EditText etSimCountry = view.findViewById(R.id.et_sim_country);
        final EditText etNetOp = view.findViewById(R.id.et_network_operator);
        final EditText etNetOpName = view.findViewById(R.id.et_network_operator_name);
        final EditText etNetCountry = view.findViewById(R.id.et_network_country);
        final EditText etLang = view.findViewById(R.id.et_locale_language);
        final EditText etLocaleCountry = view.findViewById(R.id.et_locale_country);
        final EditText etTz = view.findViewById(R.id.et_timezone);

        // One-click preset inside the manual-add / edit dialog: pick a
        // region (built-in + custom) and fill all fields at once.
        // This was missing before, so manual add had no preset entry.
        Button btnPickPreset = view.findViewById(R.id.btn_pick_preset);
        if (btnPickPreset != null) {
            // Editing an already-added config: the top button is
            // "预设一键修改" (one tap swaps the whole region).
            // Adding a new config: it stays "一键选地区预设".
            btnPickPreset.setText(existing != null ? "预设一键修改" : "一键选地区预设");
            btnPickPreset.setOnClickListener(v -> {
                final List<RegionPreset> presets = PresetStore.loadAll(this);
                ArrayAdapter<RegionPreset> presetAdapter = new ArrayAdapter<>(
                        this, android.R.layout.simple_list_item_1, presets);
                new AlertDialog.Builder(this)
                        .setTitle(existing != null ? "预设一键修改" : "一键选地区预设")
                        .setAdapter(presetAdapter, (d2, which) -> {
                            RegionPreset p = presets.get(which);
                            etSimOp.setText(p.simOperator);
                            etSimOpName.setText(p.simOperatorName);
                            etSimCountry.setText(p.simCountry);
                            etNetOp.setText(p.networkOperator);
                            etNetOpName.setText(p.networkOperatorName);
                            etNetCountry.setText(p.networkCountry);
                            etLang.setText(p.localeLanguage);
                            etLocaleCountry.setText(p.localeCountry);
                            etTz.setText(p.timezone);
                            Toast.makeText(this, (existing != null ? "已修改为：" : "已填入：") + p.name, Toast.LENGTH_SHORT).show();
                        })
                        .setNeutralButton("自定义地区…", (d2, w2) -> showCustomPresetDialog(null, null))
                        .setNegativeButton("取消", null)
                        .show();
            });
        }

        if (existing != null) {
            etPackage.setText(existing.packageName);
            etPackage.setEnabled(false);
            etLabel.setText(existing.label);
            etSimOp.setText(existing.simOperator);
            etSimOpName.setText(existing.simOperatorName);
            etSimCountry.setText(existing.simCountry);
            etNetOp.setText(existing.networkOperator);
            etNetOpName.setText(existing.networkOperatorName);
            etNetCountry.setText(existing.networkCountry);
            etLang.setText(existing.localeLanguage);
            etLocaleCountry.setText(existing.localeCountry);
            etTz.setText(existing.timezone);
        }

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "手动添加配置" : "编辑配置")
                .setView(view)
                .setPositiveButton("保存", (dialog, which) -> {
                    String pkg = etPackage.getText().toString().trim();
                    if (pkg.isEmpty()) {
                        Toast.makeText(this, "包名不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    MatrixConfig c = new MatrixConfig(
                            pkg,
                            etLabel.getText().toString().trim(),
                            etSimOp.getText().toString().trim(),
                            etSimOpName.getText().toString().trim(),
                            etSimCountry.getText().toString().trim(),
                            etNetOp.getText().toString().trim(),
                            etNetOpName.getText().toString().trim(),
                            etNetCountry.getText().toString().trim(),
                            etLang.getText().toString().trim(),
                            etLocaleCountry.getText().toString().trim(),
                            etTz.getText().toString().trim());
                    if (c.label.isEmpty()) c.label = pkg;
                    configs.put(pkg, c);
                    saveAndReload();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---- Import / export / reset ----

    private void showImportDialog() {
        final EditText input = new EditText(this);
        input.setHint("粘贴 matrix.json 内容");
        input.setMinLines(6);
        new AlertDialog.Builder(this)
                .setTitle("导入 JSON")
                .setView(input)
                .setPositiveButton("导入", (dialog, which) -> {
                    String text = input.getText().toString().trim();
                    if (text.isEmpty()) return;
                    if (ConfigStore.importJsonString(this, text)) {
                        reload();
                        Toast.makeText(this, "导入成功", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "导入失败：JSON 格式不对", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showExportDialog() {
        final String json = ConfigStore.toJsonString(configs);
        final EditText output = new EditText(this);
        output.setText(json);
        output.setMinLines(6);
        new AlertDialog.Builder(this)
                .setTitle("导出 JSON（已可复制）")
                .setView(output)
                .setPositiveButton("复制", (dialog, which) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("matrix.json", json));
                        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showResetDialog() {
        new AlertDialog.Builder(this)
                .setTitle("清空全部配置")
                .setMessage("将删除所有 App 的伪装配置，安装后就是空的，需要重新选 App、选地区、保存。自定义地区预设不会被删除。确定吗？")
                .setPositiveButton("清空", (dialog, which) -> {
                    // Only remove the app configs, NOT the custom presets.
                    // There are no built-in app configs to restore.
                    ConfigStore.prefs(MainActivity.this)
                            .edit().remove(ConfigStore.KEY_JSON).apply();
                    reload();
                    Toast.makeText(this, "已清空，安装后需自己设置", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---- List adapter ----

    private class ConfigAdapter extends BaseAdapter {
        @Override public int getCount() { return configList.size(); }
        @Override public Object getItem(int position) { return configList.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(MainActivity.this)
                        .inflate(R.layout.item_config, parent, false);
            }
            final MatrixConfig c = configList.get(position);
            TextView tvLabel = convertView.findViewById(R.id.tv_label);
            TextView tvPackage = convertView.findViewById(R.id.tv_package);
            TextView tvSummary = convertView.findViewById(R.id.tv_summary);
            Button btnEdit = convertView.findViewById(R.id.btn_edit);
            Button btnDelete = convertView.findViewById(R.id.btn_delete);

            tvLabel.setText(c.label);
            tvPackage.setText(c.packageName);
            tvSummary.setText(c.summary());
            btnEdit.setOnClickListener(v -> showEditDialog(c));
            btnDelete.setOnClickListener(v -> new AlertDialog.Builder(MainActivity.this)
                    .setTitle("删除配置")
                    .setMessage("删除 " + c.label + "（" + c.packageName + "）的伪装配置？")
                    .setPositiveButton("删除", (d, w) -> {
                        configs.remove(c.packageName);
                        saveAndReload();
                    })
                    .setNegativeButton("取消", null)
                    .show());
            return convertView;
        }
    }
}
