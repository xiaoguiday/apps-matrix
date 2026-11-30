package com.matrix.env;

import org.json.JSONObject;

/**
 * One per-app spoof profile. Field names match the keys in
 * assets/matrix.json so old configs keep working.
 */
public class MatrixConfig {
    public String packageName;
    public String label;
    public String simOperator;
    public String simOperatorName;
    public String simCountry;
    public String networkOperator;
    public String networkOperatorName;
    public String networkCountry;
    public String localeLanguage;
    public String localeCountry;
    public String timezone;

    public MatrixConfig() {}

    public MatrixConfig(String packageName, String label,
                        String simOperator, String simOperatorName, String simCountry,
                        String networkOperator, String networkOperatorName, String networkCountry,
                        String localeLanguage, String localeCountry, String timezone) {
        this.packageName = packageName;
        this.label = label;
        this.simOperator = simOperator;
        this.simOperatorName = simOperatorName;
        this.simCountry = simCountry;
        this.networkOperator = networkOperator;
        this.networkOperatorName = networkOperatorName;
        this.networkCountry = networkCountry;
        this.localeLanguage = localeLanguage;
        this.localeCountry = localeCountry;
        this.timezone = timezone;
    }

    /** Build from a RegionPreset for an installed app. */
    public static MatrixConfig fromPreset(String packageName, String label, RegionPreset preset) {
        return new MatrixConfig(
                packageName, label,
                preset.simOperator, preset.simOperatorName, preset.simCountry,
                preset.networkOperator, preset.networkOperatorName, preset.networkCountry,
                preset.localeLanguage, preset.localeCountry, preset.timezone);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("label", label == null ? "" : label);
            o.put("sim_operator", simOperator == null ? "" : simOperator);
            o.put("sim_operator_name", simOperatorName == null ? "" : simOperatorName);
            o.put("sim_country", simCountry == null ? "" : simCountry);
            o.put("network_operator", networkOperator == null ? "" : networkOperator);
            o.put("network_operator_name", networkOperatorName == null ? "" : networkOperatorName);
            o.put("network_country", networkCountry == null ? "" : networkCountry);
            o.put("locale_language", localeLanguage == null ? "" : localeLanguage);
            o.put("locale_country", localeCountry == null ? "" : localeCountry);
            o.put("timezone", timezone == null ? "" : timezone);
        } catch (Exception ignored) {}
        return o;
    }

    public static MatrixConfig fromJson(String packageName, JSONObject o) {
        MatrixConfig c = new MatrixConfig();
        c.packageName = packageName;
        c.label = o.optString("label", packageName);
        c.simOperator = o.optString("sim_operator", "");
        c.simOperatorName = o.optString("sim_operator_name", "");
        c.simCountry = o.optString("sim_country", "");
        c.networkOperator = o.optString("network_operator", "");
        c.networkOperatorName = o.optString("network_operator_name", "");
        c.networkCountry = o.optString("network_country", "");
        c.localeLanguage = o.optString("locale_language", "");
        c.localeCountry = o.optString("locale_country", "");
        c.timezone = o.optString("timezone", "");
        return c;
    }

    /** One-line summary for the list, e.g. "T-Mobile · en_US · America/New_York". */
    public String summary() {
        return simOperatorName + " · " + localeLanguage + "_" + localeCountry + " · " + timezone;
    }
}
