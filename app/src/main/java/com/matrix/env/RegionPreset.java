package com.matrix.env;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Default region presets. Picking one fills all fields self-consistently
 * (carrier + locale + timezone from the same region), so the profile
 * does not leak a mismatched identity.
 *
 * Carrier codes verified 2026-11-30:
 * - Taiwan: Chunghwa 46692 (operational), FarEasTone 46601, Taiwan Mobile 46697
 * - Hong Kong: CSL 45400, 3HK 45403, SmarTone 45406, CMHK 45412
 * - Singapore: Singtel 52501, M1 52503, StarHub 52505
 * - Japan: NTT Docomo 44010, SoftBank 44020
 * - China / US / UK: as in the original README.
 */
public class RegionPreset {
    public final String name;
    public final String simOperator;
    public final String simOperatorName;
    public final String simCountry;
    public final String networkOperator;
    public final String networkOperatorName;
    public final String networkCountry;
    public final String localeLanguage;
    public final String localeCountry;
    public final String timezone;

    public RegionPreset(String name,
                        String simOperator, String simOperatorName, String simCountry,
                        String networkOperator, String networkOperatorName, String networkCountry,
                        String localeLanguage, String localeCountry, String timezone) {
        this.name = name;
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

    @Override
    public String toString() {
        return name;
    }

    /** Short summary for the manage-presets list. */
    public String summaryForManage() {
        return simOperatorName + " · " + localeLanguage + "_" + localeCountry + " · " + timezone;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", name);
            o.put("sim_operator", simOperator);
            o.put("sim_operator_name", simOperatorName);
            o.put("sim_country", simCountry);
            o.put("network_operator", networkOperator);
            o.put("network_operator_name", networkOperatorName);
            o.put("network_country", networkCountry);
            o.put("locale_language", localeLanguage);
            o.put("locale_country", localeCountry);
            o.put("timezone", timezone);
        } catch (Exception ignored) {}
        return o;
    }

    public static RegionPreset fromJson(JSONObject o) {
        return new RegionPreset(
                o.optString("name", ""),
                o.optString("sim_operator", ""),
                o.optString("sim_operator_name", ""),
                o.optString("sim_country", ""),
                o.optString("network_operator", ""),
                o.optString("network_operator_name", ""),
                o.optString("network_country", ""),
                o.optString("locale_language", ""),
                o.optString("locale_country", ""),
                o.optString("timezone", ""));
    }

    public static List<RegionPreset> all() {
        List<RegionPreset> list = new ArrayList<>();

        // ---- 中国 ----
        list.add(new RegionPreset("中国 · 中国移动 · 上海",
                "46000", "CMCC", "cn",
                "46000", "中国移动", "cn",
                "zh", "CN", "Asia/Shanghai"));
        list.add(new RegionPreset("中国 · 中国联通 · 上海",
                "46001", "CUCC", "cn",
                "46001", "中国联通", "cn",
                "zh", "CN", "Asia/Shanghai"));
        list.add(new RegionPreset("中国 · 中国电信 · 上海",
                "46003", "CTCC", "cn",
                "46003", "中国电信", "cn",
                "zh", "CN", "Asia/Shanghai"));

        // ---- 台湾 ----
        list.add(new RegionPreset("台湾 · 中华电信 · 台北",
                "46692", "Chunghwa Telecom", "tw",
                "46692", "中华电信", "tw",
                "zh", "TW", "Asia/Taipei"));
        list.add(new RegionPreset("台湾 · 远传电信 · 台北",
                "46601", "FarEasTone", "tw",
                "46601", "远传电信", "tw",
                "zh", "TW", "Asia/Taipei"));
        list.add(new RegionPreset("台湾 · 台湾大哥大 · 台北",
                "46697", "Taiwan Mobile", "tw",
                "46697", "台湾大哥大", "tw",
                "zh", "TW", "Asia/Taipei"));

        // ---- 日本 ----
        list.add(new RegionPreset("日本 · NTT Docomo · 东京",
                "44010", "NTT Docomo", "jp",
                "44010", "NTT Docomo", "jp",
                "ja", "JP", "Asia/Tokyo"));
        list.add(new RegionPreset("日本 · SoftBank · 东京",
                "44020", "SoftBank", "jp",
                "44020", "SoftBank", "jp",
                "ja", "JP", "Asia/Tokyo"));

        // ---- 香港 ----
        list.add(new RegionPreset("香港 · CSL · 香港",
                "45400", "CSL", "hk",
                "45400", "CSL", "hk",
                "zh", "HK", "Asia/Hong_Kong"));
        list.add(new RegionPreset("香港 · 3HK · 香港",
                "45403", "3", "hk",
                "45403", "3HK", "hk",
                "zh", "HK", "Asia/Hong_Kong"));
        list.add(new RegionPreset("香港 · SmarTone · 香港",
                "45406", "SmarTone", "hk",
                "45406", "SmarTone", "hk",
                "zh", "HK", "Asia/Hong_Kong"));
        list.add(new RegionPreset("香港 · 中国移动香港 · 香港",
                "45412", "CMHK", "hk",
                "45412", "中国移动香港", "hk",
                "zh", "HK", "Asia/Hong_Kong"));

        // ---- 新加坡 ----
        list.add(new RegionPreset("新加坡 · Singtel · 新加坡",
                "52501", "Singtel", "sg",
                "52501", "Singtel", "sg",
                "en", "SG", "Asia/Singapore"));
        list.add(new RegionPreset("新加坡 · StarHub · 新加坡",
                "52505", "StarHub", "sg",
                "52505", "StarHub", "sg",
                "en", "SG", "Asia/Singapore"));
        list.add(new RegionPreset("新加坡 · M1 · 新加坡",
                "52503", "M1", "sg",
                "52503", "M1", "sg",
                "en", "SG", "Asia/Singapore"));

        // ---- 美国 ----
        list.add(new RegionPreset("美国 · T-Mobile · 纽约",
                "310260", "T-Mobile", "us",
                "310260", "T-Mobile", "us",
                "en", "US", "America/New_York"));
        list.add(new RegionPreset("美国 · T-Mobile · 洛杉矶",
                "310260", "T-Mobile", "us",
                "310260", "T-Mobile", "us",
                "en", "US", "America/Los_Angeles"));
        list.add(new RegionPreset("美国 · AT&T · 纽约",
                "310410", "AT&T", "us",
                "310410", "AT&T", "us",
                "en", "US", "America/New_York"));
        list.add(new RegionPreset("美国 · Verizon · 纽约",
                "311480", "Verizon", "us",
                "311480", "Verizon", "us",
                "en", "US", "America/New_York"));

        // ---- 英国（保留） ----
        list.add(new RegionPreset("英国 · EE · 伦敦",
                "23430", "EE", "gb",
                "23430", "EE", "gb",
                "en", "GB", "Europe/London"));
        return list;
    }
}
