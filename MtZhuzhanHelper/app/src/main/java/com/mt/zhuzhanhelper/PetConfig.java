package com.mt.zhuzhanhelper;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 秘境宠物配置、1级极品属性评估引擎与自动简写命名器（按游戏 12 字节宽度上限：数字占 1，汉字占 2，
 * 可完整生成如「378暴闪韧命」「369韧法命免」「满暴韧物命防」「满法四伤」「物四伤韧闪」）。
 * 按 1 级宠物的属性数值和组合筛选：
 * - 378 / 369 = 物理防御 + 法术防御（227+151=378，227+142=369；物防>法防为高物抗，反之为高法抗）
 * - 8 大核心副属性简写：暴(暴击)、疗(治疗，不含受疗效果)、免(免伤)、韧(韧性)、闪(闪避)、法(法术伤害)、物(物理伤害)、命(命中)
 * - 三大毕业体系：① 378/369 双防+4有效副属性 ② 满X副Y...双抗 ③ 物世界/法世界 四伤输出宠
 */
public class PetConfig {
    private static final String PREF_NAME = "mt_pet_secret_config_v2";

    public static final int ACTION_FULL_LOOP = 0;      // 野兽足迹「购买五次」+ 满包识宠/改名保护/安全出售循环
    public static final int ACTION_SCAN_AND_SELL = 1;  // 仅识宠改名保护 + 安全出售垃圾宠（不抽秘境）
    public static final int ACTION_SCAN_ONLY = 2;      // 仅识宠改名保护（不出售，方便手动核对）
    public static final int ACTION_PROTECT_NAMED = 3;  // 一键给背包里已有命名极品宠(369/378/满)加「卡牌保护」
    public static final int ACTION_PRUNE_PROTECTED = 4;// 复检已保护 1 级宠（不符毕业口径自动解锁并批量出售）
    public static final int ACTION_OPEN_CHEST_LOOP = 5;// 开道具「宠物自选包」刷指定宠物 + 满包识宠/改名保护/出售循环

    public static final String[] ACTION_LABELS = {
            "秘境五连抽 + 满包识宠/改名保护/出售循环",
            "仅清理背包（识宠改名保护 + 安全出售）",
            "仅识宠改名保护（先不自动出售）",
            "一键给已有极品宠加「卡牌保护」防误卖",
            "复检已保护1级宠（不符毕业口径解锁并出售）",
            "开道具宠物自选包刷指定宠 + 满包清理循环"
    };

    // 道具背包「宠物自选包」官方完整列表与内部网格宠物顺序（实机逐一核验）
    public static final String[] CHEST_SERIES_NAMES = {
            "狂暴系宠物自选包",
            "狡诈系宠物自选包",
            "防御系宠物自选包"
    };
    public static final String[] CHEST_SERIES_IDS = {
            "15080731",
            "15080730",
            "15080732"
    };
    public static final String[][] CHEST_PET_NAMES = {
            {"库肯", "孙悟空", "旺财", "穷奇", "青龙", "骐骥"},
            {"日斑蝰蛇", "祥龙", "锦鲤", "招财", "锦毛鼠", "金蛇"},
            {"鬼脚蟹", "姜饼人", "瑞凤", "金钱龟", "白鹿", "金牛宝宝", "玉兔"}
    };

    // 玩家明确定义的 8 大核心有效副属性（注意：「疗」仅对应「治疗」，不含「受疗效果」）
    public static final Map<String, String> CORE_SUB_SHORT = new LinkedHashMap<>();
    static {
        CORE_SUB_SHORT.put("暴击", "暴");
        CORE_SUB_SHORT.put("韧性", "韧");
        CORE_SUB_SHORT.put("闪避", "闪");
        CORE_SUB_SHORT.put("法术伤害", "法");
        CORE_SUB_SHORT.put("物理伤害", "物");
        CORE_SUB_SHORT.put("治疗", "疗");
        CORE_SUB_SHORT.put("命中", "命");
        CORE_SUB_SHORT.put("免伤", "免");
    }

    // 命名简写字序（例如 暴闪韧免 / 暴韧法免 / 暴物命免 / 韧闪法免）
    public static final List<String> CORE_SUB_ORDER = Arrays.asList(
            "暴击", "闪避", "韧性", "物理伤害", "法术伤害", "治疗", "命中", "免伤"
    );

    public int runAction = ACTION_SCAN_ONLY;
    public int maxLoops = 30;                 // 秘境/开箱最大循环轮数 (0=不限)
    public int minTickets = 1000;             // 最低保留宠物召唤券
    public boolean useEagleFirst = false;     // 先用完免费鹰眼术再用野兽足迹
    public int chestSeriesIdx = 2;            // 宠物自选包系别索引: 0=狂暴系, 1=狡诈系, 2=防御系
    public int chestPetIdx = 4;               // 目标宠物在该自选包中的网格索引 (如 防御系#4=白鹿)

    // 1 级宠物「9 级满值」与「1 级副值」官方精确常数（来源：豆豆MT 宠物攻略 0~9 级属性表）
    // 防御/免伤组：0级=142, 1级(副)=151, ..., 8级=218, 9级(满)=227
    // 常规属性组：0级=71,  1级(副)=75,  ..., 8级=109, 9级(满)=113
    // 穿透属性组：0级=35,  1级(副)=37,  ..., 8级=54,  9级(满)=56
    public static final int LV1_DEF_MAX9 = 227;
    public static final int LV1_DEF_SUB1 = 151;
    public static final int LV1_NORMAL_MAX9 = 113;
    public static final int LV1_NORMAL_SUB1 = 75;
    public static final int LV1_PEN_MAX9 = 56;
    public static final int LV1_PEN_SUB1 = 37;

    // 保留规则（默认严格毕业口径：要么 369+ 双防+免伤，要么满法/满物带命中四伤）
    public boolean keepDualDef = true;          // 规则1：双防合计达标；实测 369 也可能为 151 + 218
    public int minDualDef = 369;                // 默认 369（仅匹配 369 & 378）
    public int dualDefMinGoodSubs = 4;          // 双防宠至少具备的核心副属性条数（4=零废词条全毕业）
    public boolean dualDefRequireDr = true;     // 双防宠强制要求带「免伤(免)」（严格按毕业口径）
    public boolean keepFourDmg = true;          // 规则2：物世界/法世界 四伤输出极品（物四伤 / 法四伤）
    public boolean requireMaxMainDmg = true;    // 严格要求 9 级满主伤(=113)
    public boolean requireHitForFourDmg = true; // 严格要求四伤带「命中(命)」
    public boolean keepMaxSingleDef = false;    // 规则3：满单属性(=113) + 双抗/防御（严格毕业口径默认关闭）
    public boolean keepFourSurvive = false;     // 规则4：四生存全齐（严格毕业口径默认关闭）

    // 达标后操作
    public boolean autoRename = true;
    public boolean autoProtect = true;
    public boolean autoSellTrash = false;

    public static class PetEvalResult {
        public boolean keep;
        public String reason = "";
        public String suggestedName = "";
        public String statsSummary = "";
        public String series = "";
        public String qualityTag = "";
    }

    public static PetConfig load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        // 缺省项使用新默认值，读取时不覆盖旧版用户已保存的保留条件。
        PetConfig c = new PetConfig();
        c.runAction = sp.getInt("run_action", c.runAction);
        c.maxLoops = sp.getInt("max_loops", 30);
        c.minTickets = sp.getInt("min_tickets", 1000);
        c.useEagleFirst = sp.getBoolean("use_eagle_first", false);
        c.chestSeriesIdx = sp.getInt("chest_series_idx", c.chestSeriesIdx);
        c.chestPetIdx = sp.getInt("chest_pet_idx", c.chestPetIdx);

        c.keepDualDef = sp.getBoolean("keep_dual_def", true);
        c.minDualDef = sp.getInt("min_dual_def", 369);
        c.dualDefMinGoodSubs = sp.getInt("dual_def_min_subs", 4);
        c.dualDefRequireDr = sp.getBoolean("dual_def_req_dr", true);
        c.keepFourDmg = sp.getBoolean("keep_four_dmg", true);
        c.requireMaxMainDmg = sp.getBoolean("req_max_main_dmg", true);
        c.requireHitForFourDmg = sp.getBoolean("req_hit_four_dmg", true);
        c.keepMaxSingleDef = sp.getBoolean("keep_max_single_def", false);
        c.keepFourSurvive = sp.getBoolean("keep_four_survive", false);

        c.autoRename = sp.getBoolean("auto_rename", true);
        c.autoProtect = sp.getBoolean("auto_protect", true);
        c.autoSellTrash = sp.getBoolean("auto_sell_trash", c.autoSellTrash);
        c.validateSettings();
        return c;
    }

    void validateSettings() {
        boolean badChest = chestSeriesIdx < 0 || chestSeriesIdx >= CHEST_PET_NAMES.length
                || chestPetIdx < 0 || chestPetIdx >= CHEST_PET_NAMES[chestSeriesIdx].length;
        if (runAction < 0 || runAction >= ACTION_LABELS.length || maxLoops < 0
                || minTickets < 0 || (runAction == ACTION_OPEN_CHEST_LOOP && badChest)) {
            runAction = ACTION_SCAN_ONLY;
            autoSellTrash = false;
        }
        if (badChest) {
            chestSeriesIdx = 2;
            chestPetIdx = 4;
        }
        maxLoops = maxLoops < 0 ? 30 : Math.min(999, maxLoops);
        if (minTickets < 0) minTickets = 1000;
        if (minDualDef < 200 || minDualDef > 500 || dualDefMinGoodSubs < 0 || dualDefMinGoodSubs > 4) {
            autoSellTrash = false;
            minDualDef = 369;
            dualDefMinGoodSubs = 4;
        }
        // 规则全部关闭或仅启用不可能达到的双防值时，不允许整包解锁/出售。
        if (!(keepDualDef && minDualDef <= 378) && !keepFourDmg && !keepMaxSingleDef && !keepFourSurvive) {
            autoSellTrash = false;
        }
    }

    public static void save(Context ctx, PetConfig c) {
        c.validateSettings();
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putInt("run_action", c.runAction)
                .putInt("max_loops", Math.max(0, Math.min(999, c.maxLoops)))
                .putInt("min_tickets", Math.max(0, c.minTickets))
                .putBoolean("use_eagle_first", c.useEagleFirst)
                .putInt("chest_series_idx", Math.max(0, Math.min(CHEST_SERIES_NAMES.length - 1, c.chestSeriesIdx)))
                .putInt("chest_pet_idx", Math.max(0, c.chestPetIdx))
                .putBoolean("keep_dual_def", c.keepDualDef)
                .putInt("min_dual_def", Math.max(200, Math.min(500, c.minDualDef)))
                .putInt("dual_def_min_subs", Math.max(0, Math.min(4, c.dualDefMinGoodSubs)))
                .putBoolean("dual_def_req_dr", c.dualDefRequireDr)
                .putBoolean("keep_four_dmg", c.keepFourDmg)
                .putBoolean("req_max_main_dmg", c.requireMaxMainDmg)
                .putBoolean("req_hit_four_dmg", c.requireHitForFourDmg)
                .putBoolean("keep_max_single_def", c.keepMaxSingleDef)
                .putBoolean("keep_four_survive", c.keepFourSurvive)
                .putBoolean("auto_rename", c.autoRename)
                .putBoolean("auto_protect", c.autoProtect)
                .putBoolean("auto_sell_trash", c.autoSellTrash)
                .putBoolean("strict_grad_v169", true)
                .apply();
    }

    /**
     * 规范化宠物属性名称（兼容常见 OCR 错字如「物理仿害」「法术伤仿害」；严格区分「受疗效果」与「治疗」）。
     */
    public static String normalizePetAttr(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("\\s+", "").replace("：", "").replace(":", "");
        if (s.contains("生命")) return "生命";
        if (s.contains("攻击")) return "攻击";
        if (s.contains("物理防御") || s.contains("物防") || (s.contains("物") && s.contains("防御"))) return "物理防御";
        if (s.contains("法术防御") || s.contains("法防") || (s.contains("法") && s.contains("防御"))) return "法术防御";
        if (s.matches("暴击[伤仿]{1,2}[害書]") || s.equals("暴伤")) return "暴击伤害";
        if (s.equals("暴击")) return "暴击";
        if (s.contains("韧性") || s.contains("初性")) return "韧性";
        if (s.contains("闪避") || s.contains("闪过")) return "闪避";
        if (s.contains("命中")) return "命中";
        if (s.contains("免伤") || s.contains("免仿")) return "免伤";
        if (s.matches("物[理埋]{1,2}[伤仿]{1,2}[害書]")) return "物理伤害";
        if (s.matches("法术[伤仿]{1,2}[害書]")) return "法术伤害";
        if (s.matches("物[理埋]{1,2}穿透")) return "物理穿透";
        if (s.contains("法术穿透")) return "法术穿透";
        if (s.contains("受疗") || s.contains("被治疗")) return "受疗效果";
        if (s.contains("治疗")) return "治疗";
        if (s.matches("物[理埋]{1,2}[抗坑]性")) return "物理抗性";
        if (s.matches("法术[抗坑]性")) return "法术抗性";
        if (s.contains("控制")) return "控制抗性";
        return s;
    }

    /**
     * 清理宠物名字前后因左侧系别圆标误识别带出的符号（如 ")白鹿" / "D鬼脚蟹" / ")369韧法命免"）。
     */
    public static String cleanPetName(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("\\s+", "");
        s = s.replaceAll("^[)）(（DOo·.,，。|!I\\[\\]]+", "");
        s = s.replaceAll("[)）(（·.,，。|!\\[\\]]+$", "");
        // 常见宠物原名 OCR 纠偏（如「玉兔」常被 MLKit 识成「玉免」，含「免」字会触发防误卖白名单而反复取消勾选！）
        if ("玉免".equals(s) || "王免".equals(s) || "王兔".equals(s)) s = "玉兔";
        else if ("金线龟".equals(s)) s = "金钱龟";
        return s;
    }

    public static String normalizeSeries(String raw) {
        if (raw == null) return "";
        if (raw.contains("防御")) return "防御系";
        if (raw.contains("狡诈")) return "狡诈系";
        if (raw.contains("狂暴")) return "狂暴系";
        if (raw.contains("激励")) return "激励系";
        return "";
    }

    /**
     * 判断一个宠物名字是否已经是玩家/脚本自定义的极品命名（绝不可被当成未鉴定新宠，也绝不可被自动出售！）。
     */
    public static boolean isCustomKeeperName(String name) {
        String s = cleanPetName(name);
        if (s.isEmpty()) return false;
        if (s.matches(".*\\d+.*")) return true; // 含 369 / 378 / 999 等数字
        if (s.contains("满") || s.contains("四伤") || s.contains("世界") || s.contains("极品")) return true;
        String[] statChars = {"暴", "韧", "闪", "免", "命", "防", "物", "法", "疗", "穿"};
        int hits = 0;
        for (String ch : statChars) {
            if (s.contains(ch)) hits++;
        }
        return hits >= 2;
    }

    /**
     * 仅接受项目文档中已核对的原名。不能用“若干汉字”推断玩家没有改名。
     */
    public static boolean isSafeDefaultTrashName(String name) {
        for (String[] series : CHEST_PET_NAMES) {
            for (String original : series) {
                if (original.equals(name)) return true;
            }
        }
        return false;
    }

    static boolean matchesDefaultName(String rowName, String detailName) {
        return isSafeDefaultTrashName(detailName) && detailName.equals(rowName);
    }

    // 实测六项随机属性可以分布在多个等级，例如 2+2+1+5，不限于攻略举例的 9+1。
    private static final int[] DEFENSE_VALUES = {142, 151, 161, 170, 180, 189, 199, 208, 218, 227};
    private static final int[] NORMAL_VALUES = {71, 75, 80, 85, 90, 94, 99, 104, 109, 113};
    private static final int[] PENETRATION_VALUES = {35, 37, 40, 42, 45, 47, 49, 52, 54, 56};

    static boolean hasValidLevelOneStats(Map<String, Integer> stats) {
        if (stats == null || stats.size() != 8 || getVal(stats, "生命") <= 0 || getVal(stats, "攻击") <= 0) {
            return false;
        }
        int total = 0;
        for (String key : stats.keySet()) {
            if ("生命".equals(key) || "攻击".equals(key)) continue;
            int[] values;
            if ("物理防御".equals(key) || "法术防御".equals(key) || "免伤".equals(key)) {
                values = DEFENSE_VALUES;
            } else if ("物理穿透".equals(key) || "法术穿透".equals(key)) {
                values = PENETRATION_VALUES;
            } else if (CORE_SUB_SHORT.containsKey(key) || "暴击伤害".equals(key)
                    || "受疗效果".equals(key) || "控制抗性".equals(key)) {
                values = NORMAL_VALUES;
            } else {
                return false;
            }
            int level = Arrays.binarySearch(values, getVal(stats, key));
            if (level < 0) return false;
            total += level;
        }
        return total == 10;
    }

    // 解锁与出售还需核对原名、系别及实测的固定属性。未核实的系别只做识别。
    static boolean verifiedForRemoval(String name, String series, Map<String, Integer> stats) {
        if (!hasValidLevelOneStats(stats)) return false;
        int hp = getVal(stats, "生命"), attack = getVal(stats, "攻击");
        if ("狂暴系".equals(series) && hp == 785 && attack == 388) {
            return Arrays.asList(CHEST_PET_NAMES[0]).contains(name);
        }
        if ("防御系".equals(series) && hp == 1506 && attack == 202) {
            return Arrays.asList(CHEST_PET_NAMES[2]).contains(name);
        }
        return false;
    }

    public static PetEvalResult evaluatePet(Map<String, Integer> stats, PetConfig cfg) {
        return evaluatePet(stats, "", cfg);
    }

    /**
     * 依据 1 级宠物详情卡解析出的属性表与系别评估是否保留，并按游戏 12 字节宽度生成简写名字。
     */
    public static PetEvalResult evaluatePet(Map<String, Integer> stats, String series, PetConfig cfg) {
        PetEvalResult res = new PetEvalResult();
        res.series = normalizeSeries(series);
        if (stats == null || stats.isEmpty()) {
            res.keep = false;
            res.reason = "属性未解析";
            return res;
        }

        StringBuilder sum = new StringBuilder();
        for (Map.Entry<String, Integer> e : stats.entrySet()) {
            if (sum.length() > 0) sum.append(' ');
            sum.append(e.getKey()).append(':').append(e.getValue());
        }
        res.statsSummary = sum.toString();

        int pDef = getVal(stats, "物理防御");
        int mDef = getVal(stats, "法术防御");
        int dualDef = (pDef > 0 && mDef > 0) ? (pDef + mDef) : 0;
        String defBias = "";
        if (dualDef > 0) {
            if (pDef > mDef) defBias = "高物抗";
            else if (mDef > pDef) defBias = "高法抗";
            else defBias = "双抗";
        }

        int crit = getVal(stats, "暴击");
        int critDmg = getVal(stats, "暴击伤害");
        int ten = getVal(stats, "韧性");
        int dodge = getVal(stats, "闪避");
        int hit = getVal(stats, "命中");
        int dr = getVal(stats, "免伤");
        int pDmg = getVal(stats, "物理伤害");
        int mDmg = getVal(stats, "法术伤害");
        int pPen = getVal(stats, "物理穿透");
        int mPen = getVal(stats, "法术穿透");
        int heal = getVal(stats, "治疗"); // 严格对应「治疗」，不含受疗效果

        // 统计 8 大核心有效副属性，严格按官方 0~9 级数值表识别「9级满值(=113 / 免伤=227)」与「1级副值(=75 / 免伤=151)」
        List<String> coreSubChars = new ArrayList<>();
        String maxSingleChar = "";
        int maxSingleVal = 0;
        String subHighChar = "";
        for (String k : CORE_SUB_ORDER) {
            int v = getVal(stats, k);
            if (v <= 0) continue;
            String sh = CORE_SUB_SHORT.get(k);
            if (sh != null && !coreSubChars.contains(sh)) {
                coreSubChars.add(sh);
            }
            if ("免伤".equals(k)) {
                if (v == LV1_DEF_MAX9 && v > maxSingleVal) { // 9级满免伤=227（8级218不是满值！）
                    maxSingleVal = v;
                    maxSingleChar = "免";
                } else if (v == LV1_DEF_SUB1 && subHighChar.isEmpty()) { // 1级副免伤=151
                    subHighChar = "免";
                }
            } else {
                if (v == LV1_NORMAL_MAX9 && v > maxSingleVal) { // 9级满值=113（7级104/8级109都不是满值！）
                    maxSingleVal = v;
                    maxSingleChar = sh != null ? sh : "";
                } else if (v == LV1_NORMAL_SUB1 && subHighChar.isEmpty()) { // 1级副值=75
                    subHighChar = sh != null ? sh : "";
                }
            }
        }

        // 规则 1：物世界 / 法世界 四伤输出极品（严格毕业口径：9级满主伤=113 + 带命中；同时具备双四伤时优先按满主伤113命名）
        if (cfg.keepFourDmg) {
            boolean isMagic4 = mDmg > 0 && mPen > 0 && crit > 0 && critDmg > 0;
            boolean isPhys4 = pDmg > 0 && pPen > 0 && crit > 0 && critDmg > 0;
            boolean hitOk = !cfg.requireHitForFourDmg || hit > 0;
            boolean preferPhys = isPhys4 && (!isMagic4 || (pDmg == LV1_NORMAL_MAX9 && mDmg != LV1_NORMAL_MAX9));
            if (isMagic4 && !preferPhys && hitOk && (!cfg.requireMaxMainDmg || mDmg == LV1_NORMAL_MAX9)) {
                res.keep = true;
                String extra = buildWorldExtra(dodge, ten, hit, dr, maxSingleChar);
                if (mDmg == LV1_NORMAL_MAX9) {
                    res.reason = "满法四伤(113)" + (extra.isEmpty() ? "" : ("|" + extra));
                    res.suggestedName = trim12Width("满法四伤" + extra);
                } else {
                    res.reason = "法世界" + (extra.isEmpty() ? "" : ("|" + extra));
                    res.suggestedName = trim12Width("法四伤" + extra);
                }
                if (hit > 0 && (ten > 0 || dodge > 0)) res.qualityTag = "法世界(" + extra + ")";
                return res;
            }
            if (isPhys4 && hitOk && (!cfg.requireMaxMainDmg || pDmg == LV1_NORMAL_MAX9)) {
                res.keep = true;
                String extra = buildWorldExtra(dodge, ten, hit, dr, maxSingleChar);
                if (pDmg == LV1_NORMAL_MAX9) {
                    res.reason = "满物四伤(113)" + (extra.isEmpty() ? "" : ("|" + extra));
                    res.suggestedName = trim12Width("满物四伤" + extra);
                } else {
                    res.reason = "物世界" + (extra.isEmpty() ? "" : ("|" + extra));
                    res.suggestedName = trim12Width("物四伤" + extra);
                }
                if ((ten > 0 && dodge > 0) || (hit > 0 && dodge > 0) || (hit > 0 && ten > 0) || dodge == LV1_NORMAL_MAX9) {
                    res.qualityTag = "物世界(" + extra + ")";
                }
                return res;
            }
        }

        // 按双防总和保留，同为 369 的实测 151+218 不能被当作普通宠出售。
        if (cfg.keepDualDef && dualDef >= cfg.minDualDef
                && coreSubChars.size() >= cfg.dualDefMinGoodSubs
                && (!cfg.dualDefRequireDr || dr > 0)) {
            res.keep = true;
            String subJoined = joinList(coreSubChars);
            res.reason = "双防" + dualDef + subJoined + "(" + defBias + ")";
            res.suggestedName = trim12Width(dualDef + subJoined);
            res.qualityTag = matchDualDefTag(res.series, subJoined, defBias);
            return res;
        }

        // 规则 3：9 级满单属性(=113) + 双抗/防御极品
        if (cfg.keepMaxSingleDef && !maxSingleChar.isEmpty() && !"免".equals(maxSingleChar)) {
            boolean hasDualDef = dualDef > 0;
            boolean hasSingleDef = (pDef >= 142 || mDef >= 142);
            if ((hasDualDef && coreSubChars.size() >= 3) || (hasSingleDef && coreSubChars.size() >= 4)) {
                res.keep = true;
                StringBuilder rest = new StringBuilder();
                if (!subHighChar.isEmpty() && !subHighChar.equals(maxSingleChar)) {
                    rest.append(subHighChar);
                }
                for (String ch : coreSubChars) {
                    if (ch.equals(maxSingleChar) || ch.equals(subHighChar)) continue;
                    rest.append(ch);
                }
                String subPart = !subHighChar.isEmpty() && !subHighChar.equals(maxSingleChar)
                        ? ("副" + subHighChar) : "";
                res.reason = "满" + maxSingleChar + subPart + "(" + maxSingleVal + ")" + (hasDualDef ? "双抗" : "+防");
                res.suggestedName = trim12Width("满" + maxSingleChar + rest + "防");
                if (hasDualDef && dr > 0 && coreSubChars.size() == 4) {
                    res.qualityTag = "满" + maxSingleChar + subPart + "双抗";
                }
                return res;
            }
        }

        // 规则 4：四生存词条全齐必留（暴击 + 闪避 + 韧性 + 免伤）
        if (cfg.keepFourSurvive && crit > 0 && ten > 0 && dodge > 0 && dr > 0) {
            res.keep = true;
            res.reason = dualDef > 0 ? ("双防" + dualDef + "+暴闪韧免") : "暴闪韧免四生存";
            String prefix = dualDef >= 280 ? String.valueOf(dualDef) : (pDef > 0 || mDef > 0 ? "防" : "");
            res.suggestedName = trim12Width(prefix + "暴闪韧免");
            return res;
        }

        res.keep = false;
        if (dualDef >= cfg.minDualDef) {
            if (cfg.dualDefRequireDr && dr <= 0) {
                res.reason = "双防" + dualDef + "但无免伤";
            } else {
                res.reason = "双防" + dualDef + "但有效副属性仅" + coreSubChars.size() + "条(" + joinList(coreSubChars) + ")";
            }
        } else if (dualDef > 0) {
            res.reason = "双防" + dualDef + "未达标";
        } else {
            res.reason = "普通属性";
        }
        return res;
    }

    private static String buildWorldExtra(int dodge, int ten, int hit, int dr, String maxChar) {
        StringBuilder sb = new StringBuilder();
        if ("闪".equals(maxChar)) sb.append("满闪");
        else {
            if (hit > 0) sb.append("命");
            if (ten > 0) sb.append("韧");
            if (dodge > 0) sb.append("闪");
            if (dr > 0 && sb.length() < 2) sb.append("免");
        }
        return sb.toString();
    }

    private static String matchDualDefTag(String series, String subJoined, String defBias) {
        if (!subJoined.contains("免") || subJoined.length() < 4) return "";
        if (subJoined.contains("暴") && subJoined.contains("闪") && subJoined.contains("韧")) return "毕业表:傻馒/落雁/国足/大德/铜须/大小姐/红龙/闭月/泰奶";
        if (subJoined.contains("韧") && subJoined.contains("闪") && subJoined.contains("法")) return "毕业表:乌瑟尔/老陈/暗牧";
        if (subJoined.contains("暴") && subJoined.contains("韧") && subJoined.contains("法")) return "毕业表:乌瑟尔/老陈/绿龙";
        if (subJoined.contains("暴") && subJoined.contains("疗") && subJoined.contains("韧")) return "毕业表:维伦";
        if (subJoined.contains("暴") && subJoined.contains("物") && subJoined.contains("韧")) return "毕业表:老陈/铜须/雷克萨/玛维";
        if (subJoined.contains("韧") && subJoined.contains("闪") && subJoined.contains("物")) return "毕业表:落雁/铜须";
        if (subJoined.contains("法") && subJoined.contains("命") && subJoined.contains("韧")) return "毕业表:安度因/麦迪文/大小姐/大妈/艾萨拉/基尔加丹";
        if (subJoined.contains("暴") && subJoined.contains("法") && subJoined.contains("命")) return "毕业表:麦迪文/阿克蒙德/沃金/绿龙/蓝龙/冰女/大大姐";
        if (subJoined.contains("暴") && subJoined.contains("物") && subJoined.contains("命")) return "毕业表:小黑/黑龙/雷克萨/玛维";
        if (subJoined.contains("暴") && subJoined.contains("命") && subJoined.contains("韧")) return "毕业表:双牛/斧王/雷克萨/玛维";
        if (subJoined.contains("物") && subJoined.contains("命") && subJoined.contains("韧")) return "毕业表:多余#148";
        return "";
    }

    private static String joinList(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) sb.append(s);
        return sb.toString();
    }

    private static int getVal(Map<String, Integer> stats, String key) {
        Integer v = stats.get(key);
        return v != null ? v : 0;
    }

    /**
     * 游戏改名上限为「最多 6 个汉字」(12 字节宽度：ASCII 数字/字母占 1 单位，汉字占 2 单位)。
     * 这样「378暴闪韧命」(3+8=11<=12) 与「满暴韧物命防」(12<=12) 都能完整写入不截断！
     */
    public static String trim12Width(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        int width = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int w = (c <= 127) ? 1 : 2;
            if (width + w > 12) break;
            out.append(c);
            width += w;
        }
        return out.toString();
    }
}
