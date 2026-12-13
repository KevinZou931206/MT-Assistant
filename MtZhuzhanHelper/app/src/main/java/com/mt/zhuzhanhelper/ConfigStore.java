package com.mt.zhuzhanhelper;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ConfigStore {
    private static final String PREF_NAME = "mt_zhuzhan_config";
    private static final String KEY_TARGETS = "targets_json";
    private static final String KEY_MIN_MEDALS = "min_medals";
    private static final String KEY_MAX_ROLLS = "max_rolls_per_slot";

    public static final String GAME_PACKAGE = "com.locojoy.immt_a_chs.doudouwan";
    public static final String GAME_ACTIVITY = "com.locojoy.IamMT";

    // 场外助战官方 17 项完整属性列表（按官方上限表完整录入）
    public static final String[] ALL_ATTRS = new String[] {
            "生命",
            "物理防御", "法术防御", "暴击", "韧性", "物伤", "法伤", "物理抗性", "法术抗性",
            "命中", "闪避", "治疗",
            "暴击伤害", "受疗效果", "物理穿透", "法术穿透", "免伤"
    };

    /** 将历史配置中的旧属性别名归一化为官方 17 项标准名 */
    public static String normalizeStoredAttr(String attr) {
        if (attr == null) return "生命";
        String s = attr.trim();
        if ("被治疗".equals(s) || "受疗".equals(s)) return "受疗效果";
        if ("物伤加成".equals(s) || "物理伤害".equals(s)) return "物伤";
        if ("法伤加成".equals(s) || "法术伤害".equals(s)) return "法伤";
        if ("攻击".equals(s)) return "物伤";
        return s;
    }

    /** 场外助战（场外激活）各属性官方基准最大值 */
    public static int getAttrMaxValue(String attr) {
        if (attr == null) return 0;
        switch (normalizeStoredAttr(attr)) {
            case "生命":
                return 9999;
            case "暴击伤害":
            case "受疗效果":
            case "物理穿透":
            case "法术穿透":
            case "免伤":
                return 4999;
            case "物理防御":
            case "法术防御":
            case "暴击":
            case "韧性":
            case "物伤":
            case "法伤":
            case "物理抗性":
            case "法术抗性":
                return 1999;
            case "命中":
            case "闪避":
            case "治疗":
                return 1499;
            default:
                return 0;
        }
    }

    /** 按百分比档位计算对应属性的目标基准数值（严格不超过官方最大值） */
    public static int calcValueByPercent(String attr, int pct) {
        int max = getAttrMaxValue(attr);
        if (max <= 0) return 0;
        if (pct >= 100) return max;
        if (pct <= 0) return 0;
        return Math.min(max, (int) Math.round(max * (pct / 100.0)));
    }

    public static class SlotTarget {
        public int slot; // 1..6
        public String hero;
        public List<String> aliases;
        public String attr;
        public int minValue;
        public boolean enabled;

        public SlotTarget(int slot, String hero, List<String> aliases, String attr, int minValue, boolean enabled) {
            this.slot = slot;
            this.hero = hero;
            this.aliases = aliases;
            this.attr = attr;
            this.minValue = minValue;
            this.enabled = enabled;
        }

        public List<String> getAllNames() {
            List<String> list = new ArrayList<>();
            if (hero != null && !hero.trim().isEmpty()) {
                String h = hero.trim();
                list.add(h);
                // 历史缓存可能含旧英雄或子串推导的别名。只信任完整英雄名对应的已知组。
                for (SlotTarget known : getDefaultTargets()) {
                    if (known.hero.equals(h)) {
                        for (String alias : known.aliases) {
                            if (!list.contains(alias)) list.add(alias);
                        }
                        break;
                    }
                }
            }
            return list;
        }

    }

    static int parseNumber(String value, int min, int max) {
        String token = value == null ? "" : value.trim();
        if (token.isEmpty() || !token.matches("[0-9]+")) return -1;
        try {
            int n = Integer.parseInt(token);
            return n >= min && n <= max ? n : -1;
        } catch (NumberFormatException overflow) {
            return -1;
        }
    }

    public static List<SlotTarget> getDefaultTargets() {
        List<SlotTarget> list = new ArrayList<>();
        list.add(new SlotTarget(1, "泰兰妲", Arrays.asList("泰兰妲", "泰兰德", "泰兰姐", "泰兰坦", "泰兰"), "生命", 9900, true));
        list.add(new SlotTarget(2, "阿莱克斯", Arrays.asList("阿莱克斯", "阿菜克斯", "阿莱克"), "生命", 9900, true));
        list.add(new SlotTarget(3, "乌瑟尔", Arrays.asList("乌瑟尔", "鸟瑟尔", "马瑟尔", "瑟尔"), "生命", 9900, true));
        list.add(new SlotTarget(4, "深渊怒吼", Arrays.asList("深渊怒吼", "深洲怒吼", "深渊怒"), "物理穿透", 4900, true));
        list.add(new SlotTarget(5, "铜须", Arrays.asList("铜须", "钢须", "铜顺", "铜颁"), "暴击", 1900, true));
        list.add(new SlotTarget(6, "死亡之翼", Arrays.asList("死亡之翼", "死亡之", "亡之翼"), "物理穿透", 4900, true));
        return list;
    }

    public static List<SlotTarget> loadTargets(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return decodeTargets(sp.getString(KEY_TARGETS, null));
    }

    static List<SlotTarget> decodeTargets(String raw) {
        if (raw == null) return getDefaultTargets();
        try {
            JSONArray arr = new JSONArray(raw);
            if (arr.length() != 6) throw new IllegalArgumentException("需要六个槽位");
            List<SlotTarget> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (parseNumber(String.valueOf(o.get("slot")), 1, 6) != i + 1 || o.isNull("hero") || o.isNull("attr")) {
                    throw new IllegalArgumentException("槽位配置异常");
                }
                String hero = o.getString("hero").trim();
                String attr = normalizeStoredAttr(o.getString("attr"));
                int min = parseNumber(String.valueOf(o.get("minValue")), 1, getAttrMaxValue(attr));
                if (hero.isEmpty() || min < 1) throw new IllegalArgumentException("英雄或目标值无效");
                list.add(new SlotTarget(i + 1, hero, null, attr, min, o.optBoolean("enabled", false)));
            }
            return list;
        } catch (Exception invalid) {
            List<SlotTarget> safe = getDefaultTargets();
            for (SlotTarget t : safe) t.enabled = false;
            return safe;
        }
    }

    public static void saveTargets(Context ctx, List<SlotTarget> targets) {
        try {
            JSONArray arr = new JSONArray();
            for (SlotTarget t : targets) {
                JSONObject o = new JSONObject();
                o.put("slot", t.slot);
                o.put("hero", t.hero);
                JSONArray aArr = new JSONArray();
                for (String a : t.getAllNames()) aArr.put(a);
                o.put("aliases", aArr);
                o.put("attr", t.attr);
                o.put("minValue", t.minValue);
                o.put("enabled", t.enabled);
                arr.put(o);
            }
            ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_TARGETS, arr.toString())
                    .apply();
        } catch (org.json.JSONException invalid) {
            throw new IllegalArgumentException("无法保存助战配置", invalid);
        }
    }

    public static int loadMinMedals(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_MIN_MEDALS, 50);
    }

    public static void saveMinMedals(Context ctx, int minMedals) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_MIN_MEDALS, Math.max(0, minMedals))
                .apply();
    }

    public static int loadMaxRollsPerSlot(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_MAX_ROLLS, 0);
    }

    public static void saveMaxRollsPerSlot(Context ctx, int maxRolls) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_MAX_ROLLS, Math.max(0, maxRolls))
                .apply();
    }
}
