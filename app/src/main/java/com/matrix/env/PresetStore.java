package com.matrix.env;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Stores user-defined region presets in the same SharedPreferences
 * file as the configs ("matrix_prefs", key "custom_presets_json").
 *
 * Built-in presets live in RegionPreset.all(). Custom ones are
 * appended after them in the region picker, and survive app restarts
 * because they are saved here, not in memory.
 */
public class PresetStore {
    public static final String KEY_CUSTOM_PRESETS = "custom_presets_json";

    public static List<RegionPreset> loadCustom(Context context) {
        List<RegionPreset> out = new ArrayList<>();
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    ConfigStore.PREFS_NAME, Context.MODE_PRIVATE);
            String json = prefs.getString(KEY_CUSTOM_PRESETS, null);
            if (json == null || json.length() == 0) return out;
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                out.add(RegionPreset.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void saveCustom(Context context, List<RegionPreset> custom) {
        try {
            JSONArray arr = new JSONArray();
            for (RegionPreset p : custom) {
                arr.put(p.toJson());
            }
            context.getSharedPreferences(ConfigStore.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_CUSTOM_PRESETS, arr.toString())
                    .apply();
        } catch (Exception ignored) {}
    }

    /** All presets shown in the picker: built-in first, then custom. */
    public static List<RegionPreset> loadAll(Context context) {
        List<RegionPreset> all = new ArrayList<>(RegionPreset.all());
        all.addAll(loadCustom(context));
        return all;
    }

    public static void addCustom(Context context, RegionPreset preset) {
        List<RegionPreset> custom = loadCustom(context);
        // Replace a custom preset with the same name instead of duplicating it.
        for (int i = 0; i < custom.size(); i++) {
            if (custom.get(i).name.equals(preset.name)) {
                custom.set(i, preset);
                saveCustom(context, custom);
                return;
            }
        }
        custom.add(preset);
        saveCustom(context, custom);
    }

    public static void deleteCustom(Context context, String name) {
        List<RegionPreset> custom = loadCustom(context);
        for (int i = 0; i < custom.size(); i++) {
            if (custom.get(i).name.equals(name)) {
                custom.remove(i);
                break;
            }
        }
        saveCustom(context, custom);
    }
}
