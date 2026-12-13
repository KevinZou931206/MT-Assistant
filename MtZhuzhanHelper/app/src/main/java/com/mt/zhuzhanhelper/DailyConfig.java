package com.mt.zhuzhanhelper;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 每日日常一条龙配置（完整 25 项普通日常 + 独立工会能量 + 具体子关卡自选 + 12 项公会副本多选 + 凌晨 4 点日界线完成记录）。
 */
public class DailyConfig {
    private static final String PREF_NAME = "mt_daily_config_v2";
    private static final String KEY_MODE = "active_run_mode"; // 0=助战, 1=日常, 2=工会能量, 3=秘境宠物
    private static final String KEY_SKIP_DONE_TODAY = "skip_done_today";
    private static final String KEY_ALLOW_POTION = "allow_stamina_potion";
    private static final String KEY_AUTO_BUY_STAMINA = "auto_buy_stamina";
    private static final String KEY_AUTO_SPEED4 = "daily_auto_speed4";
    private static final String KEY_SKIP_FRIEND = "daily_skip_friend";
    private static final String KEY_CRUSADE_RESETS = "daily_crusade_resets";
    private static final String KEY_RECORD_DAY = "record_day_key";

    public static final int MODE_ZHUZHAN = 0;
    public static final int MODE_DAILY = 1;
    public static final int MODE_GUILD_ENERGY = 2;
    public static final int MODE_PET_SECRET = 3;

    public static final String GROUP_DUNGEON = "副本活动";
    public static final String GROUP_GUILD_TOWER = "公会与推塔";

    public static class DailyTaskDef {
        public final String id;
        public final String group;
        public final String title;
        public final boolean defaultEnabled;
        public final boolean restrictedWindow; // true 表示仅 10:00~02:59 开放 (03:00~09:59 跳过)
        public final List<String> levels;      // 非空时支持用户下拉选择具体打哪一关

        public DailyTaskDef(String id, String group, String title, boolean defaultEnabled,
                            boolean restrictedWindow, List<String> levels) {
            this.id = id;
            this.group = group;
            this.title = title;
            this.defaultEnabled = defaultEnabled;
            this.restrictedWindow = restrictedWindow;
            this.levels = levels != null ? levels : new ArrayList<>();
        }
    }

    public static final List<String> GUILD_DUNGEONS = Arrays.asList(
            "公会奖励副本(上层)", "公会奖励副本(中层)", "公会奖励副本(下层)",
            "火焰之心", "祭坛外围", "祭坛大厅",
            "灵魂坟墓", "逆风城堡", "割颅者之眼",
            "深渊领主巢穴", "鱼人神殿", "虚空要塞"
    );

    public static final List<DailyTaskDef> ALL_TASKS = new ArrayList<>();
    static {
        // ===== 22 项副本活动（按游戏内列表从上到下顺序排列，减少往返滚动） =====
        ALL_TASKS.add(new DailyTaskDef("elite_sweep", GROUP_DUNGEON, "精英副本扫荡", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("hero_sweep", GROUP_DUNGEON, "英雄副本扫荡", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("summon", GROUP_DUNGEON, "召唤之门 (10:00~02:59)", true, true, null));
        ALL_TASKS.add(new DailyTaskDef("crusade", GROUP_DUNGEON, "十字军试炼", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("nianshou", GROUP_DUNGEON, "年兽贺新年 (限时)", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("guangming", GROUP_DUNGEON, "光明游侠碎片 (限时)", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("festival", GROUP_DUNGEON, "节日祝福 (限时)", true, false, null));

        ALL_TASKS.add(new DailyTaskDef("mirror_a", GROUP_DUNGEON, "映像大厅a座", true, false, Arrays.asList(
                "哀木梯", "大大姐", "大小姐", "女潜行者", "沐丝", "傻馒", "幽暗游侠",
                "圣光骑士团", "术士大妈", "巫尔丹", "女德", "五火球神教", "劣人", "闭月",
                "铜须", "傻馒.哀木涕", "萨鲁法尔", "伊瑞尔", "死亡之翼", "春"
        )));
        ALL_TASKS.add(new DailyTaskDef("mirror_b", GROUP_DUNGEON, "映像大厅b座", true, false, Arrays.asList(
                "炮姐", "地中海", "玛法里恩", "大小姐.暗夜男", "方砖", "冬", "野德新之助",
                "古伊尔", "会长", "神棍德", "徒弟", "黑暗旅者", "深渊怒吼", "呆呆",
                "小伙伴", "秋", "伊瑟拉", "发丝", "奥妮克希亚", "矮子猎"
        )));
        ALL_TASKS.add(new DailyTaskDef("mirror_c", GROUP_DUNGEON, "映像大厅c座", true, false, Arrays.asList(
                "卡德嘉", "暗夜男", "娘子", "桶牛", "尤迪安", "年年", "沉鱼",
                "光明游侠", "美屡", "达", "发丝.大妈", "泰兰妲", "小艾", "光明行者",
                "会长.地中海", "小八", "温雷萨", "玛里苟斯", "奈法利安", "范克里夫"
        )));
        ALL_TASKS.add(new DailyTaskDef("mirror_d", GROUP_DUNGEON, "映像大厅d座", true, false, Arrays.asList(
                "阿莱克斯", "五火球教主", "落雁", "冰雪女王", "劣人.呆呆", "莉莉", "潘",
                "夏", "沃金", "最初的伙伴", "国足骑骑", "血精灵法师", "羞花", "瓦雷拉",
                "老相好", "诺兹多姆", "娅娅", "奈姆希", "安度因"
        )));

        ALL_TASKS.add(new DailyTaskDef("spirit", GROUP_DUNGEON, "英灵殿堂", true, false, Arrays.asList(
                "战神殿堂（困难）", "圣骑士殿堂（困难）", "萨满殿堂（困难）", "狩猎殿堂（困难）", "潜行者殿堂（困难）",
                "德鲁伊殿堂（困难）", "大法师殿堂（困难）", "牧师殿堂（困难）", "术士殿堂（困难）", "武僧殿堂（困难）",
                "战神殿堂（简单）", "圣骑士殿堂（简单）", "萨满殿堂（简单）", "狩猎殿堂（简单）", "潜行者殿堂（简单）",
                "德鲁伊殿堂（简单）", "大法师殿堂（简单）", "牧师殿堂（简单）", "术士殿堂（简单）", "武僧殿堂（简单）"
        )));
        ALL_TASKS.add(new DailyTaskDef("outland", GROUP_DUNGEON, "外域古战场", true, false, Arrays.asList(
                "金精战场（困难）", "血精战场（困难）", "残盾战场（困难）", "金石战场（困难）", "魂石战场（困难）", "符箓战场（困难）",
                "金精战场（简单）", "血精战场（简单）", "残盾战场（简单）", "金石战场（简单）", "魂石战场（简单）", "符箓战场（简单）"
        )));
        ALL_TASKS.add(new DailyTaskDef("material", GROUP_DUNGEON, "材料副本", true, false, Arrays.asList(
                "天赋奥义", "万能碎片", "天赋之证", "灵魂之石", "泰坦之力", "连协之力",
                "源质晶石", "混沌宝珠", "神圣精华", "高级经验书", "元素概论", "原石礼包"
        )));
        ALL_TASKS.add(new DailyTaskDef("artifact", GROUP_DUNGEON, "神器降临", true, false, Arrays.asList(
                "星之海（困难）", "时光残骸（困难）", "神器晶体（困难）",
                "星之海（简单）", "时光残骸（简单）", "神器晶体（简单）"
        )));
        ALL_TASKS.add(new DailyTaskDef("rune", GROUP_DUNGEON, "符文能量", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("element", GROUP_DUNGEON, "元能材料自选", true, false, Arrays.asList(
                "元能之水（困难）", "元能之土（困难）", "元能之火（困难）", "元能空气（困难）", "元能精华（困难）",
                "元能生命（困难）", "元能魂魄（困难）",
                "元能之水（简单）", "元能之土（简单）", "元能之火（简单）", "元能空气（简单）", "元能精华（简单）",
                "元能生命（简单）", "元能魂魄（简单）"
        )));
        ALL_TASKS.add(new DailyTaskDef("four_beasts", GROUP_DUNGEON, "四圣兽 (I~IV)", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("endless", GROUP_DUNGEON, "无尽的试炼", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("mercenary", GROUP_DUNGEON, "佣兵天下", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("random_trial", GROUP_DUNGEON, "随机英雄试炼", true, false, Arrays.asList(
                "英雄（黑）III · 黑三"
        )));
        ALL_TASKS.add(new DailyTaskDef("world_boss", GROUP_DUNGEON, "世界BOSS (10:00~02:59)", true, true, null));

        // ===== 3 项公会与推塔 =====
        ALL_TASKS.add(new DailyTaskDef("black_tower", GROUP_GUILD_TOWER, "黑石塔推塔", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("dragon_tower", GROUP_GUILD_TOWER, "青龙塔推塔", true, false, null));
        ALL_TASKS.add(new DailyTaskDef("guild", GROUP_GUILD_TOWER, "公会副本 (下方自选具体团本)", true, false, null));
    }

    public static int loadActiveMode(Context ctx) {
        return validMode(ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_MODE, MODE_ZHUZHAN));
    }

    public static void saveActiveMode(Context ctx, int mode) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, validMode(mode)).apply();
    }

    static int validMode(int mode) {
        return mode >= MODE_ZHUZHAN && mode <= MODE_PET_SECRET ? mode : MODE_ZHUZHAN;
    }

    public static Map<String, Boolean> loadTaskFlags(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        Map<String, Boolean> map = new LinkedHashMap<>();
        for (DailyTaskDef d : ALL_TASKS) {
            map.put(d.id, sp.getBoolean("en_" + d.id, d.defaultEnabled));
        }
        return map;
    }

    public static void saveTaskFlags(Context ctx, Map<String, Boolean> flags) {
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit();
        for (DailyTaskDef d : ALL_TASKS) {
            Boolean v = flags.get(d.id);
            if (v != null) ed.putBoolean("en_" + d.id, v);
        }
        ed.apply();
    }

    public static Map<String, String> loadSelectedLevels(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        Map<String, String> map = new LinkedHashMap<>();
        for (DailyTaskDef d : ALL_TASKS) {
            if (!d.levels.isEmpty()) {
                map.put(d.id, validLevel(d, sp.getString("lvl_" + d.id, null)));
            }
        }
        return map;
    }

    static String validLevel(DailyTaskDef task, String value) {
        if (task.levels.isEmpty()) return null;
        return task.levels.contains(value) ? value : task.levels.get(0);
    }

    public static synchronized void saveSelectedLevels(Context ctx, Map<String, String> levels) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();
        for (DailyTaskDef d : ALL_TASKS) {
            String level = levels.get(d.id);
            if (level == null || !d.levels.contains(level)) continue;
            String key = "lvl_" + d.id;
            if (!level.equals(sp.getString(key, d.levels.get(0)))) {
                ed.remove("done_" + d.id);
            }
            ed.putString(key, level);
        }
        ed.apply();
    }

    public static Map<String, Boolean> loadGuildDungeonFlags(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        Map<String, Boolean> map = new LinkedHashMap<>();
        for (int i = 0; i < GUILD_DUNGEONS.size(); i++) {
            String name = GUILD_DUNGEONS.get(i);
            // 默认勾选前 3 个公会奖励副本
            map.put(name, sp.getBoolean("gd_" + i, i < 3));
        }
        return map;
    }

    public static synchronized void saveGuildDungeonFlags(Context ctx, Map<String, Boolean> flags) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        boolean changed = false;
        SharedPreferences.Editor ed = sp.edit();
        for (int i = 0; i < GUILD_DUNGEONS.size(); i++) {
            String name = GUILD_DUNGEONS.get(i);
            Boolean v = flags.get(name);
            if (v == null) continue;
            if (sp.getBoolean("gd_" + i, i < 3) != v) changed = true;
            ed.putBoolean("gd_" + i, v);
        }
        if (changed) {
            ed.remove("done_guild");
        }
        ed.apply();
    }

    public static boolean loadSkipDoneToday(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SKIP_DONE_TODAY, true);
    }

    public static void saveSkipDoneToday(Context ctx, boolean v) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SKIP_DONE_TODAY, v).apply();
    }

    public static boolean loadAllowPotion(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ALLOW_POTION, false);
    }

    public static void saveAllowPotion(Context ctx, boolean v) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_ALLOW_POTION, v).apply();
    }

    public static boolean loadAutoBuyStamina(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_BUY_STAMINA, false);
    }

    public static void saveAutoBuyStamina(Context ctx, boolean v) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_BUY_STAMINA, v).apply();
    }

    public static boolean loadAutoSpeed4(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_SPEED4, true);
    }

    public static void saveAutoSpeed4(Context ctx, boolean v) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_SPEED4, v).apply();
    }

    public static boolean loadSkipFriend(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SKIP_FRIEND, true);
    }

    public static void saveSkipFriend(Context ctx, boolean v) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SKIP_FRIEND, v).apply();
    }

    public static int loadCrusadeResets(Context ctx) {
        return clampResets(ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_CRUSADE_RESETS, 0));
    }

    static int clampResets(int n) {
        return Math.max(0, Math.min(8, n));
    }

    public static synchronized void saveCrusadeResets(Context ctx, int n) {
        int count = clampResets(n);
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();
        if (count != sp.getInt(KEY_CRUSADE_RESETS, 0)) ed.remove("done_crusade");
        ed.putInt(KEY_CRUSADE_RESETS, count).apply();
    }

    // 豆豆MT 副本凌晨 4:00 日界线：00:00~03:59 视为前一天
    public static String getGameDayKey() {
        return gameDayKey(Calendar.getInstance());
    }

    static String gameDayKey(Calendar now) {
        Calendar cal = (Calendar) now.clone();
        if (cal.get(Calendar.HOUR_OF_DAY) < 4) cal.add(Calendar.DATE, -1);
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd", Locale.US);
        format.setTimeZone(cal.getTimeZone());
        return format.format(cal.getTime());
    }

    public static boolean isTaskDoneToday(Context ctx, String taskId) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (!getGameDayKey().equals(sp.getString(KEY_RECORD_DAY, ""))) return false;
        if ("guild".equals(taskId)) {
            // 兼容升级：旧版未识别「准备出战」时可能把 0 战绩误记为已完成，新版记录含「团本v2」才跳过
            String rec = sp.getString("rec_guild", "");
            if (!rec.contains("团本v2")) return false;
        }
        if ("endless".equals(taskId) || "mercenary".equals(taskId)) {
            // 兼容升级：旧版因「开启中」OCR 漏识曾将无尽/佣兵误记为已完成，新版记录含「已清」才跳过
            String rec = sp.getString("rec_" + taskId, "");
            if (!rec.contains("已清")) return false;
        }
        if ("four_beasts".equals(taskId) || "guangming".equals(taskId)) {
            // 兼容升级：修复四圣兽IV的1/l误识及光明游侠贴底误点问题，新版记录含「v2」才跳过
            String rec = sp.getString("rec_" + taskId, "");
            if (!rec.contains("v2")) return false;
        }
        return sp.getBoolean("done_" + taskId, false);
    }

    public static synchronized void recordTaskResult(Context ctx, String taskId, boolean confirmedDone, String summary) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String today = getGameDayKey();
        SharedPreferences.Editor ed = sp.edit();
        if (!today.equals(sp.getString(KEY_RECORD_DAY, ""))) {
            // 新的一天（跨过凌晨 4:00），清空昨日记录
            for (DailyTaskDef d : ALL_TASKS) {
                ed.remove("done_" + d.id);
                ed.remove("rec_" + d.id);
            }
            ed.putString(KEY_RECORD_DAY, today);
        }
        ed.putBoolean("done_" + taskId, confirmedDone);
        String ts = new SimpleDateFormat("HH:mm", Locale.US).format(Calendar.getInstance().getTime());
        ed.putString("rec_" + taskId, "[" + ts + "] " + summary);
        ed.apply();
    }

    public static String formatTodayRecords(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String today = getGameDayKey();
        if (!today.equals(sp.getString(KEY_RECORD_DAY, ""))) {
            return "今日 (" + today + ") 暂无日常执行记录。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("日界线 ").append(today).append(" (凌晨4点重置):\n");
        int cnt = 0;
        for (DailyTaskDef d : ALL_TASKS) {
            String rec = sp.getString("rec_" + d.id, null);
            if (rec != null) {
                boolean done = isTaskDoneToday(ctx, d.id);
                sb.append(done ? "✓ " : "· ").append(d.title).append(" -> ").append(rec).append('\n');
                cnt++;
            }
        }
        if (cnt == 0) return "今日 (" + today + ") 暂无日常执行记录。";
        return sb.toString().trim();
    }

    public static synchronized void clearTodayRecords(Context ctx) {
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit();
        ed.remove(KEY_RECORD_DAY);
        for (DailyTaskDef d : ALL_TASKS) {
            ed.remove("done_" + d.id);
            ed.remove("rec_" + d.id);
        }
        ed.apply();
    }
}
