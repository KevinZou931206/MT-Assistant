package com.mt.zhuzhanhelper;

import android.content.Context;
import android.graphics.Rect;
import android.os.Environment;
import android.os.SystemClock;

import com.google.mlkit.vision.text.Text;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 每日日常一条龙 + 独立工会能量引擎（免 ROOT / ROOT 双模通用，基于 720x1280 归一化视口 + MLKit 中文 OCR）。
 */
public class DailyRunner {
    private static final int[] LOGIN_ENTER = {360, 1110};
    private static final int[] NOTICE_CLOSE = {356, 950};
    private static final int[] NAV_HOME = {60, 1225};
    private static final int[] NAV_DUNGEON = {180, 1225};
    private static final int[] TAB_NORMAL = {80, 180};
    private static final int[] TAB_ELITE = {220, 180};
    private static final int[] TAB_HERO = {360, 180};
    private static final int[] TAB_ACTIVITY = {490, 180};
    private static final int[] AUTO_SWEEP_BTN = {645, 180}; // 精英/英雄页右上角绿色「自动」
    private static final int[] AUTO_DLG_BUY_STAMINA_CB = {308, 875};
    private static final int[] AUTO_DLG_POTION_CB = {602, 875};
    private static final int[] AUTO_DLG_START_BTN = {178, 1080};
    private static final int[] AUTO_DLG_CANCEL_BTN = {535, 1080};

    private static final int[] NORMAL33_SWEEP_BTN = {435, 430}; // 33-4女祭司埃苏尔「扫荡」
    private static final int[] SWEEP_100_BTN = {360, 588};
    private static final int[] SWEEP_CANCEL_BTN = {550, 588};

    private static final int[] BACK_BTN = {670, 174};
    private static final int[] HOME_GUILD = {115, 935};
    private static final int[] GUILD_DUNGEON_TAB = {490, 180};
    private static final int[] GUILD_TEAM_SUBTAB = {80, 275};
    private static final int[] GUILD_GOLD_RETRY_BTN = {360, 535};
    private static final int[] GUILD_RETRY_CANCEL_BTN = {545, 535};
    private static final int[] GUILD_WAVE_FIGHT_BTN = {360, 585}; // 公会团本多波次(当前战斗:4/6)中央「战斗」双斧按钮
    private static final int[] FRIEND_SKIP_BTN = {645, 180};
    private static final int[] FRIEND_FIRST_ROW = {360, 300};
    private static final int[] START_BATTLE_BTN = {360, 1018};
    private static final int[] BATTLE_SPEED_BTN = {52, 1240};
    private static final int[] VICTORY_DISMISS_PT = {360, 900};
    private static final int[] BATTLE_SKIP_BTN = {642, 1237};
    private static final int[] CRUSADE_SWEEP_BTN = {75, 1092};
    private static final int[] CRUSADE_RESET_BTN = {645, 1162};
    private static final int[] SUMMON_START_BTN = {360, 930};      // 「召唤之门 稀有材料」按钮
    private static final int[] SUMMON_AUTO_ORANGE_BTN = {357, 855}; // 绿色「自动召橙」
    private static final int[] SUMMON_CONFIRM_BTN = {533, 989};     // 「确认」/「首领狩猎」
    private static final int[] SUMMON_ACTION_MID_BTN = {360, 989};  // 「准备出战」/「领取」
    private static final int[] SUMMON_DLG_CANCEL_BTN = {505, 589};  // 弹窗取消按钮

    private static final int[] STAGE_EXHAUSTED = {-2, -2};
    private static final int MAX_NETWORK_RESTARTS = 3;
    private static final int MAX_FREE_BATCHES = 8000 / 100;
    private static final int MIN_LIST_Y = 250;
    private static final int MAX_LIST_Y = 860;

    private static final Pattern PAT_REMAIN = Pattern.compile("(?<!关闭)剩余(?:[^\\d:：|]{0,5}次数)?[:：]?(\\d+)");
    private static final Pattern PAT_BLACK_III = Pattern.compile("黑\\)?(?:[il|1]{3}|ⅲ|川|3|三)(?![il|1\\d])");
    private static final Pattern PAT_FLOOR = Pattern.compile("第(\\d{1,6})层");
    private static final Pattern PAT_WAVE_RATIO = Pattern.compile("(?<!\\d)([1-9]\\d{0,2})/([1-9]\\d{0,2})(?!\\d)");
    private static final Pattern PAT_FREE_SUMMON = Pattern.compile("免费(?:次数)?[:x×*]?[1-9]\\d*(?:次|/\\d+)?$");

    private final Context context;
    private final ZhuzhanRunner.Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Thread workerThread;
    private File currentLogFile;
    private int networkRestarts;
    private String runDay;
    private boolean taskConfirmed;
    private String activeLevel;
    private Map<String, Boolean> activeGuildRaids;

    private boolean skipDoneToday = true;
    private boolean allowPotion = false;
    private boolean autoBuyStamina = false;
    private boolean autoSpeed4 = true;
    private boolean skipFriend = true;
    private int crusadeResets = 0;

    public DailyRunner(Context context, ZhuzhanRunner.Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean isRunning() {
        // 停止请求发出后，旧任务释放控制器前仍占用设备。
        return workerThread != null;
    }

    public synchronized void stop() {
        running.set(false);
        if (workerThread != null) {
            workerThread.interrupt();
        }
    }

    public void startDaily() {
        start(false);
    }

    public void startGuildEnergy() {
        start(true);
    }

    private synchronized void start(boolean energyOnly) {
        if (workerThread != null) return;
        running.set(true);
        workerThread = new Thread(() -> runInternal(energyOnly), energyOnly ? "GuildEnergyRunner" : "DailyRunner");
        listener.onStateChanged(true);
        workerThread.start();
    }

    private void checkRunning() throws InterruptedException {
        if (!running.get() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private void checkGameDay() throws InterruptedException {
        checkRunning();
        if (!runDay.equals(DailyConfig.getGameDayKey())) {
            throw new IllegalStateException("已跨过凌晨 4 点，请重新开始任务");
        }
    }

    private void recordResult(String taskId, boolean confirmed, String summary) throws InterruptedException {
        // 与设置页的保存操作互斥，防止刚改过的关卡被旧任务写回“已完成”。
        synchronized (DailyConfig.class) {
            checkGameDay();
            if (confirmed && ((activeLevel != null && !activeLevel.equals(DailyConfig.loadSelectedLevels(context).get(taskId)))
                    || ("guild".equals(taskId) && !DailyConfig.loadGuildDungeonFlags(context).equals(activeGuildRaids))
                    || ("crusade".equals(taskId) && crusadeResets != DailyConfig.loadCrusadeResets(context)))) {
                confirmed = false;
                summary += "（设置已更改，未标记完成）";
            }
            DailyConfig.recordTaskResult(context, taskId, confirmed, summary);
            taskConfirmed = confirmed;
        }
    }

    private void tap(DeviceController ctrl, int x, int y) throws Exception {
        checkGameDay();
        ctrl.tap(x, y);
    }

    private File resolveLogDir() {
        File legacyDir = new File(Environment.getExternalStorageDirectory(), "MTZhuzhanLogs");
        if ((legacyDir.exists() || legacyDir.mkdirs()) && legacyDir.canWrite()) {
            return legacyDir;
        }
        File appDir = context.getExternalFilesDir("MTZhuzhanLogs");
        if (appDir != null && (appDir.exists() || appDir.mkdirs())) {
            return appDir;
        }
        File fallback = new File(context.getCacheDir(), "MTZhuzhanLogs");
        if (!fallback.exists()) fallback.mkdirs();
        return fallback;
    }

    private void runInternal(boolean guildEnergyOnly) {
        DeviceController ctrl = null;
        OcrHelper ocr = null;
        try {
            checkRunning();
            networkRestarts = 0;
            runDay = DailyConfig.getGameDayKey();
            currentLogFile = null;
            File logDir = resolveLogDir();
            String runTs = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            currentLogFile = new File(logDir, (guildEnergyOnly ? "energy_" : "daily_") + runTs + ".log");
            long startMs = SystemClock.elapsedRealtime();
            Map<String, Boolean> flags = DailyConfig.loadTaskFlags(context);
            int selectedCount = Collections.frequency(flags.values(), Boolean.TRUE);
            if (!guildEnergyOnly && selectedCount == 0) {
                log("未勾选任何日常任务，已停止。");
                setStatus("未勾选日常项");
                return;
            }
            NonRootController nonRoot = new NonRootController(context);
            if (nonRoot.openSession()) {
                ctrl = nonRoot;
                log((guildEnergyOnly ? "工会能量" : "日常模式") + "已启用 " + ctrl.getModeLabel());
            } else {
                RootController rootCtrl = new RootController(context);
                if (rootCtrl.openSession()) {
                    ctrl = rootCtrl;
                    log((guildEnergyOnly ? "工会能量" : "日常模式") + "已启用 " + ctrl.getModeLabel());
                    Thread.sleep(2200);
                } else {
                    log("权限未就绪：请先开启「无障碍服务」并授予「录屏权限」。");
                    setStatus("请先开启无障碍与录屏");
                    return;
                }
            }

            ocr = new OcrHelper();
            skipDoneToday = DailyConfig.loadSkipDoneToday(context);
            allowPotion = DailyConfig.loadAllowPotion(context);
            autoBuyStamina = DailyConfig.loadAutoBuyStamina(context);
            autoSpeed4 = DailyConfig.loadAutoSpeed4(context);
            skipFriend = DailyConfig.loadSkipFriend(context);
            crusadeResets = DailyConfig.loadCrusadeResets(context);

            checkGameDay();
            if (guildEnergyOnly) {
                boolean complete = runGuildEnergy334(ctrl, ocr);
                checkRunning();
                long sec = (SystemClock.elapsedRealtime() - startMs) / 1000;
                log("=== 工会能量执行结束，耗时 " + sec + " 秒 ===");
                setStatus(complete ? ("工会能量完成 (" + sec + "s)") : "工会能量未完成，查看日志");
                return;
            }

            Map<String, String> levels = DailyConfig.loadSelectedLevels(context);
            int unconfirmed = 0;
            boolean attempted = false;

            log("=== 开始执行每日日常 (已选 " + selectedCount + " / " + DailyConfig.ALL_TASKS.size() + " 项) ===");
            for (DailyConfig.DailyTaskDef task : DailyConfig.ALL_TASKS) {
                checkGameDay();
                if (!Boolean.TRUE.equals(flags.get(task.id))) continue;

                if (skipDoneToday && DailyConfig.isTaskDoneToday(context, task.id)) {
                    log("⏭ 跳过今天已完成任务: " + task.title);
                    continue;
                }
                if (task.restrictedWindow && isInClosedWindow3to10()) {
                    log("⏭ 当前处于 03:00~10:00 关闭时段，跳过: " + task.title);
                    recordResult(task.id, false, "未到开放时段(10:00~02:59)");
                    unconfirmed++;
                    continue;
                }

                activeLevel = levels.get(task.id);
                attempted = true;
                taskConfirmed = false;
                executeSingleDailyTask(ctrl, ocr, task, activeLevel);
                if (!taskConfirmed) unconfirmed++;
            }

            checkRunning();
            if (attempted) goHome(ctrl, ocr);
            checkRunning();
            long sec = (SystemClock.elapsedRealtime() - startMs) / 1000;
            String result = unconfirmed == 0 ? "日常已完成" : ("日常结束，" + unconfirmed + " 项未确认完成");
            log("=== " + result + "，总耗时 " + sec + " 秒 ===");
            setStatus(result + " (" + sec + "s)");
        } catch (InterruptedException ie) {
            log("任务已停止。");
            setStatus("已停止");
        } catch (Exception e) {
            log("运行异常: " + e.getMessage());
            setStatus("异常: " + e.getMessage());
        } finally {
            try {
                if (ctrl != null) ctrl.close();
            } finally {
                try {
                    if (ocr != null) ocr.close();
                } finally {
                    synchronized (this) {
                        running.set(false);
                        workerThread = null;
                        listener.onStateChanged(false);
                    }
                }
            }
        }
    }

    private static boolean isInClosedWindow3to10() {
        return isClosedHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
    }

    static boolean isClosedHour(int hour) {
        return hour >= 3 && hour < 10;
    }

    private void executeSingleDailyTask(DeviceController ctrl, OcrHelper ocr,
                                        DailyConfig.DailyTaskDef task, String targetLevel) throws Exception {
        switch (task.id) {
            case "elite_sweep":
                runAutoSweepTab(ctrl, ocr, task.id, "精英副本扫荡", false);
                break;
            case "hero_sweep":
                runAutoSweepTab(ctrl, ocr, task.id, "英雄副本扫荡", true);
                break;
            case "summon":
                runSummonGate(ctrl, ocr);
                break;
            case "crusade":
                runCrusade(ctrl, ocr);
                break;
            case "nianshou":
                runTargetedActivity(ctrl, ocr, task.id, "年兽贺新年", null, 16, "年兽贺新年", "年兽");
                break;
            case "guangming":
                runTargetedActivity(ctrl, ocr, task.id, "光明游侠碎片", null, 14, "光明游侠碎片", "光明游侠");
                break;
            case "festival":
                runTargetedActivity(ctrl, ocr, task.id, "节日祝福", null, 8, "节日祝福");
                break;
            case "world_boss":
                runTargetedActivity(ctrl, ocr, task.id, "世界BOSS", null, 5, "世界boss", "世界BOSS");
                break;
            case "mirror_a":
                runTargetedActivity(ctrl, ocr, task.id, "映像大厅a座", targetLevel, 10, "映像大厅a座", "映像大厅a", "大厅a座");
                break;
            case "mirror_b":
                runTargetedActivity(ctrl, ocr, task.id, "映像大厅b座", targetLevel, 10, "映像大厅b座", "映像大厅b", "大厅b座");
                break;
            case "mirror_c":
                runTargetedActivity(ctrl, ocr, task.id, "映像大厅c座", targetLevel, 10, "映像大厅c座", "映像大厅c", "大厅c座");
                break;
            case "mirror_d":
                runTargetedActivity(ctrl, ocr, task.id, "映像大厅d座", targetLevel, 10, "映像大厅d座", "映像大厅d", "大厅d座");
                break;
            case "spirit":
                runTargetedActivity(ctrl, ocr, task.id, "英灵殿堂", targetLevel, 10, "英灵殿堂", "黑金卡材料", "英灵殿", "殿堂-黑金");
                break;
            case "outland":
                runTargetedActivity(ctrl, ocr, task.id, "外域古战场", targetLevel, 10, "外域古战场", "魔改材料");
                break;
            case "material":
                runTargetedActivity(ctrl, ocr, task.id, "材料副本", targetLevel, 12, "材料副本", "进化材料");
                break;
            case "artifact":
                runTargetedActivity(ctrl, ocr, task.id, "神器降临", targetLevel, 10, "神器降临", "神器材料");
                break;
            case "rune":
                runTargetedActivity(ctrl, ocr, task.id, "符文能量", null, 10, "符文能量");
                break;
            case "element":
                runTargetedActivity(ctrl, ocr, task.id, "元能材料自选", targetLevel, 10, "元能材料自选", "元能材料", "材料自选", "元部料自选");
                break;
            case "four_beasts":
                runFourBeasts(ctrl, ocr);
                break;
            case "endless":
                runTargetedActivity(ctrl, ocr, task.id, "无尽的试炼", null, 10, "无尽的试炼", "无尽");
                break;
            case "mercenary":
                runTargetedActivity(ctrl, ocr, task.id, "佣兵天下", null, 10, "佣兵天下");
                break;
            case "random_trial":
                runTargetedActivity(ctrl, ocr, task.id, "随机英雄试炼", targetLevel, 10, "随机英雄试炼", "随机英雄");
                break;
            case "black_tower":
                runTower(ctrl, ocr, task.id, "黑石塔推塔", "黑石塔");
                break;
            case "dragon_tower":
                runTower(ctrl, ocr, task.id, "青龙塔推塔", "青龙塔");
                break;
            case "guild":
                runGuildChecklist(ctrl, ocr);
                break;
            default:
                log("跳过未知任务: " + task.id);
                break;
        }
    }

    // ==================== 独立任务：工会能量（普通 33-4 扫100次） ====================
    private boolean runGuildEnergy334(DeviceController ctrl, OcrHelper ocr) throws Exception {
        log("=== 开始工会能量 (普通33-4 女祭司埃苏尔 · 按游戏余次核算) ===");
        setStatus("工会能量: 进入普通33-4...");
        if (!ensureDungeonTab(ctrl, ocr, TAB_NORMAL, "普通")) {
            log("⚠ 未确认进入普通副本，停止工会能量");
            return false;
        }
        for (int i = 0; i < 3 && running.get(); i++) {
            ctrl.swipe(360, 360, 360, 960, 280);
            Thread.sleep(300);
        }
        Thread.sleep(400);
        RootController.RawFrame chapters = stableListFrame(ctrl);
        String chapter = ocr.recognizeRegion(chapters, 50, 245, 450, 105, 2, 0).joined;
        if (!chapter.contains("第三十三章") && !chapter.contains("巨岩之核")) {
            log("⚠ 未识别到第三十三章，停止工会能量");
            return false;
        }
        requireUnchangedList(ctrl, chapters);
        tap(ctrl, 360, 300);
        Thread.sleep(1100);

        // 每次都重新验证关卡和弹窗，结果页未退出时禁止进入下一批。
        EnergyRound round = new EnergyRound();
        // 每批最多走两次关卡校验（先补体力再扫荡），最后再核对一次余次。
        for (int check = 0; check <= MAX_FREE_BATCHES * 2; check++) {
            checkGameDay();
            RootController.RawFrame list = stableListFrame(ctrl);
            String name = ocr.recognizeRegion(list, 50, 340, 380, 120, 2, 0).joined;
            String button = ocr.recognizeRegion(list, 365, 395, 150, 75, 2, 0).joined;
            if (!isEnergyStage(name, button)) {
                log("⚠ 未确认 33-4 女祭司埃苏尔及扫荡按钮，停止工会能量");
                return false;
            }
            requireUnchangedList(ctrl, list);
            tap(ctrl, NORMAL33_SWEEP_BTN[0], NORMAL33_SWEEP_BTN[1]);
            Thread.sleep(900);
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                return false;
            }
            if (!hasEnergySweepButton(f, ocr)) {
                log("⚠ 未确认「扫100次」按钮，停止工会能量");
                return false;
            }
            int remaining = energyRemaining(f, ocr);
            if (remaining < 0 || checkboxState(f, new int[]{156, 503}) != 0
                    || checkboxState(f, new int[]{156, 440}) != 2) {
                log("⚠ 无法核实今日余次或免费扫荡选项，已停止");
                return false;
            }
            log("工会能量：今日扫荡剩余 " + remaining + " 次");
            if (round.finalRead && !isStableEnergyPanel(f, ctrl.captureScreen(), ocr, remaining)) {
                log("⚠ 最终余次或按钮不稳定，停止核对，未再次扫荡");
                return false;
            }
            int previous = round.before;
            boolean full = round.bought && previous == remaining
                    && fullEnergy(list, ocr) && fullEnergy(f, ocr);
            if (!round.verify(remaining, full)) {
                log(round.finalRead ? "⚠ 刷新后仍有可用余次，终止本轮，未再次扫荡"
                        : "⚠ 上一批余次未减少且未确认仅补充体力，停止扫荡");
                return false;
            }
            if (round.resumed) {
                log("0 符石补充后体力 900/900，33-4 余次不变，本批只执行一次扫荡");
            } else if (previous >= 0) {
                log("已确认第 " + round.completed + " 批，实际扣除 " + (previous - remaining)
                        + " 次，本轮累计 " + round.consumed + " 次");
            }
            if (FrameAnalyzer.regionDiffRatio(f, ctrl.captureScreen(), 90, 350, 540, 265) != 0) {
                log("⚠ 扫荡弹窗已变化，停止工会能量");
                return false;
            }
            if (remaining < 100) {
                log(remaining == 0 ? "✔ 今日扫荡次数已用完" : "✔ 余次不足 100，保留剩余次数");
                tap(ctrl, SWEEP_CANCEL_BTN[0], SWEEP_CANCEL_BTN[1]);
                return true;
            }
            // 上限后只核对最后一次的余量，禁止继续扫荡。
            if (round.completed >= MAX_FREE_BATCHES) break;
            if (!isBrownButtonEnabled(f, 315, 570, 405, 606)) {
                log("⚠ 仍有余次但「扫100次」不可用，停止工会能量");
                return false;
            }
            int batch = round.completed + 1;
            log("工会能量：第 " + batch + " 批" + (round.resumed ? "补充后" : "") + "点击「扫100次」");
            setStatus("工会能量: 第" + batch + "批，余" + remaining + "次");
            tap(ctrl, SWEEP_100_BTN[0], SWEEP_100_BTN[1]);
            Thread.sleep(1400);

            boolean returned = false;
            boolean exhaustedNotice = false;
            for (int w = 0; w < 15; w++) {
                checkRunning();
                RootController.RawFrame cur = ctrl.captureScreen();
                if (FrameAnalyzer.isNetworkErrorDialog(cur)) {
                    handleNetworkError(ctrl, ocr);
                    return false;
                }
                String mid = readMidDialogText(cur, ocr);
                if (isStaminaPrompt(mid)) {
                    if (!round.canBuy()) {
                        log("⚠ 本批已补充过体力，禁止再次购买，停止扫荡");
                        return false;
                    }
                    if (!confirmStaminaPurchase(ctrl, ocr, cur, mid)) return false;
                    round.bought = true;
                    Thread.sleep(1000);
                    continue;
                }
                // 耗尽提示可能浮在扫荡面板上方，此时面板仍显示扣次前的数值。
                if (hasEnergyExhaustionNotice(cur, ocr)) {
                    exhaustedNotice = true;
                    break;
                }
                if (isAttemptsExhausted(mid)) {
                    if (!dismissDialogIfPresent(ctrl, ocr, cur)) {
                        log("⚠ 次数提示未能核实，停止扫荡");
                        return false;
                    }
                    round.finalRead = true;
                    returned = true;
                    Thread.sleep(800);
                    break;
                }
                if (dismissDialogIfPresent(ctrl, ocr, cur)) {
                    Thread.sleep(700);
                    continue;
                }
                String row = ocr.recognizeRegion(cur, 50, 340, 380, 120, 2, 0).joined;
                if ((row.contains("33-4") || row.contains("埃苏尔")) && !mid.contains("100次")) {
                    returned = true;
                    break;
                }
                Thread.sleep(700);
            }
            if (!returned) {
                // 只允许取消已核实的旧面板，再经循环入口复核关卡和最新余次。禁止重新消费。
                RootController.RawFrame old = ctrl.captureScreen();
                Thread.sleep(350);
                RootController.RawFrame stable = ctrl.captureScreen();
                if (!isStableEnergyPanel(old, stable, ocr, remaining)) {
                    log("⚠ 等待返回 33-4 列表时未核实原面板，停止扫荡");
                    return false;
                }
                if (FrameAnalyzer.regionDiffRatio(stable, ctrl.captureScreen(), 76, 302, 570, 330) != 0) {
                    log("⚠ 关闭前扫荡面板变化，停止核对");
                    return false;
                }
                round.finalRead = true;
                log((exhaustedNotice ? "检测到扫荡次数耗尽提示" : "扫荡后原面板仍停留")
                        + "，关闭旧面板，仅重新核对余次");
                tap(ctrl, SWEEP_CANCEL_BTN[0], SWEEP_CANCEL_BTN[1]);
                Thread.sleep(850);
            }
        }
        log("已到单次运行的 80 批上限，停止扫荡");
        return false;
    }

    static boolean isEnergyStage(String name, String button) {
        Matcher number = Pattern.compile("(?<![0-9])([0-9]+-[0-9]+)(?![0-9])").matcher(name);
        boolean target = number.find() ? "33-4".equals(number.group(1)) && !number.find()
                : name.contains("女祭司埃苏尔");
        return target && button.contains("扫荡");
    }

    static boolean energyProgress(int before, int after) {
        return before <= 8000 && after >= 0 && after < before;
    }

    // 状态只属于本次运行。只有余次下降才结算一批，并恢复下一批的补充资格。
    static final class EnergyRound {
        int before = -1;
        int completed;
        int consumed;
        boolean bought;
        boolean resumed;
        boolean finalRead;

        boolean canBuy() {
            return !finalRead && !bought && !resumed;
        }

        boolean verify(int remaining, boolean full) {
            if (remaining < 0 || remaining > 8000 || (finalRead && remaining >= 100)) return false;
            if (before >= 0) {
                if (energyProgress(before, remaining)) {
                    consumed += before - remaining;
                    completed++;
                    resumed = false;
                } else if (bought && !resumed && before == remaining && full) {
                    resumed = true;
                } else {
                    return false;
                }
            }
            bought = false;
            before = remaining;
            return true;
        }
    }

    static boolean fullEnergy(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        return "900/900".equals(energyGauge(frame, ocr));
    }

    static String energyGauge(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        boolean upsideDownEmpty = false;
        for (int scale : new int[]{3, 2, 4}) {
            String value = ocr.recognizeRegion(frame, 575, 40, 102, 38, scale, 7).joined;
            // ML Kit 对单行读数有时会倒转方向。仅互证空体力，绝不将倒置数字作为满体力授权。
            if ("006/0".equals(value)) upsideDownEmpty = true;
            if (upsideDownEmpty && "O/900".equals(value)) return "0/900";
            // 白字完整读数一旦可辨立即采用。非满值不能换倍率再试到满值。
            if (value.matches("(0|[1-9][0-9]{0,2})/900")) return value;
        }
        return "";
    }

    static boolean hasEnergyExhaustionNotice(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        return "扫荡次数已耗尽".equals(ocr.recognizeRegion(f, 194, 142, 332, 71, 3, 0).joined);
    }

    static boolean isStableEnergyPanel(RootController.RawFrame first, RootController.RawFrame last,
                                       OcrHelper ocr, int expected) throws Exception {
        if (expected < 0 || FrameAnalyzer.isNetworkErrorDialog(first) || FrameAnalyzer.isNetworkErrorDialog(last)
                || FrameAnalyzer.regionDiffRatio(first, last, 76, 302, 570, 330) != 0) return false;
        return "扫荡".equals(ocr.recognizeRegion(last, 280, 302, 154, 68, 3, 0).joined)
                && "取消".equals(ocr.recognizeRegion(last, 472, 548, 153, 78, 2, 0).joined)
                && hasEnergySweepButton(last, ocr) && energyRemaining(last, ocr) == expected
                && checkboxState(last, new int[]{156, 503}) == 0
                && checkboxState(last, new int[]{156, 440}) == 2;
    }

    static boolean hasEnergySweepButton(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        return "扫100次".equals(ocr.recognizeRegion(f, 270, 550, 180, 80, 2, 0).joined)
                || "扫100次".equals(ocr.recognizeRegion(f, 270, 550, 180, 80, 2, 2).joined);
    }

    private static final Pattern ENERGY_COUNT = Pattern.compile("^今日扫荡次[数數]:?(0|[1-9][0-9]{0,3})$");

    static int energyRemaining(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 不同余次的字距会让 OCR 切换简繁体。整行原色和白字分离交叉验证，数字冲突不扫荡。
        int count = -1;
        int matches = 0;
        for (int pass = 0; pass < 6; pass++) {
            int scale = 2 + pass / 2;
            String line;
            if (pass < 4) {
                line = ocr.recognizeRegion(f, 106, 365, 268, 53, scale, pass % 2 == 0 ? 0 : 7).joined;
            } else {
                // 整行中的「次数:」偶尔被读成「次教:」或「次数.」。分区再读，保留原判断标准。
                String label = ocr.recognizeRegion(f, 112, 370, 175, 48, 2, 0).joined;
                if (!label.matches("今日扫荡次[数數]:")) return -1;
                String digits = ocr.recognizeRegion(f, 286, 370, 76, 42, pass - 2, 7).joined;
                if (!digits.matches("[0-9]{1,4}")) continue;
                line = label + digits;
            }
            Matcher m = ENERGY_COUNT.matcher(line);
            if (!m.matches()) continue;
            int candidate = Integer.parseInt(m.group(1));
            if (candidate > 8000 || (count >= 0 && count != candidate)) return -1;
            count = candidate;
            if (++matches == 2) return count;
        }
        return -1;
    }

    // ==================== 精英 / 英雄副本自动扫荡 ====================
    private void runAutoSweepTab(DeviceController ctrl, OcrHelper ocr, String taskId,
                                 String title, boolean isHero) throws Exception {
        log("--- [日常] " + title + " ---");
        setStatus("日常: " + title);
        int[] tab = isHero ? TAB_HERO : TAB_ELITE;
        if (!ensureDungeonTab(ctrl, ocr, tab, isHero ? "英雄" : "精英")) {
            log("⚠ 未能确认进入「副本 -> " + (isHero ? "英雄" : "精英") + "」页面，跳过 " + title);
            recordResult(taskId, false, "未能进入副本标签页");
            return;
        }
        RootController.RawFrame f;

        // 点击右上角绿色「自动」按钮
        tap(ctrl, AUTO_SWEEP_BTN[0], AUTO_SWEEP_BTN[1]);
        Thread.sleep(1100);

        f = ctrl.captureScreen();
        OcrHelper.OcrResultBox startBox = ocr.recognizeRegion(f, 80, 1030, 220, 95, 2, 0);
        if (!startBox.joined.contains("开始扫荡")) {
            log("未检测到「开始扫荡」弹窗，跳过 " + title);
            recordResult(taskId, false, "未打开自动扫荡弹窗");
            return;
        }

        // 检查「所需体力: 0」说明当前筛选条件今日已扫完
        OcrHelper.OcrResultBox reqBox = ocr.recognizeRegion(f, 380, 775, 290, 65, 2, 0);
        if (reqBox.joined.contains("所需体力:0") || reqBox.joined.contains("所需体力0")) {
            log("✔ " + title + " 所需体力为 0（今日已扫完）");
            tap(ctrl, AUTO_DLG_CANCEL_BTN[0], AUTO_DLG_CANCEL_BTN[1]);
            Thread.sleep(700);
            recordResult(taskId, true, "今日已扫完");
            return;
        }

        // 游戏会记住上次勾选状态。双向同步后必须以新截图复核，禁止使用旧帧直接开始。
        f = syncSweepOption(ctrl, ocr, f, AUTO_DLG_BUY_STAMINA_CB, autoBuyStamina);
        syncSweepOption(ctrl, ocr, f, AUTO_DLG_POTION_CB, allowPotion);
        RootController.RawFrame verified = ctrl.captureScreen();
        if (!hasSweepOptions(verified, ocr)
                || autoBuyStamina != DailyConfig.loadAutoBuyStamina(context)
                || allowPotion != DailyConfig.loadAllowPotion(context)
                || !optionMatches(checkboxState(verified, AUTO_DLG_BUY_STAMINA_CB), autoBuyStamina)
                || !optionMatches(checkboxState(verified, AUTO_DLG_POTION_CB), allowPotion)) {
            recordResult(taskId, false, "体力购买或药水选项未能复核");
            throw new IllegalStateException("扫荡选项与设置不一致，未开始扫荡");
        }

        log(title + ": 点击「开始扫荡」...");
        checkGameDay();
        tap(ctrl, AUTO_DLG_START_BTN[0], AUTO_DLG_START_BTN[1]);
        Thread.sleep(1500);

        // 等待扫荡完成（最长 90 秒）
        long t0 = SystemClock.elapsedRealtime();
        while (running.get() && (SystemClock.elapsedRealtime() - t0) < 90_000L) {
            RootController.RawFrame cur = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(cur)) {
                handleNetworkError(ctrl, ocr);
                recordResult(taskId, false, "扫荡中网络异常");
                return;
            }
            if (dismissDialogIfPresent(ctrl, ocr, cur)) {
                Thread.sleep(800);
                continue;
            }
            OcrHelper.OcrResultBox navHome = ocr.recognizeRegion(cur, 10, 1230, 115, 48, 2, 2);
            OcrHelper.OcrResultBox stillDlg = ocr.recognizeRegion(cur, 80, 1030, 220, 95, 2, 0);
            if (navHome.joined.contains("主页") && !stillDlg.joined.contains("开始扫荡")
                    && isOnDungeonTabsPage(cur, ocr)) {
                log("✔ " + title + " 执行完成");
                recordResult(taskId, true, "自动扫荡完成");
                return;
            }
            Thread.sleep(1200);
        }
        checkRunning();
        recordResult(taskId, false, "等待扫荡结束超时");
        throw new IllegalStateException("等待扫荡结束超时，未继续操作");
    }

    boolean hasSweepOptions(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        if (!ocr.recognizeRegion(frame, 80, 1030, 220, 95, 2, 0).joined.contains("开始扫荡")) return false;
        String labels = ocr.recognizeRegion(frame, 45, 830, 630, 95, 2, 0).joined;
        if (!labels.contains("购买") || !labels.contains("药水")) {
            labels += ocr.recognizeRegion(frame, 45, 830, 630, 95, 2, 2).joined;
        }
        return labels.contains("购买") && labels.contains("药水");
    }

    private RootController.RawFrame syncSweepOption(DeviceController ctrl, OcrHelper ocr,
                                                     RootController.RawFrame frame, int[] box, boolean desired)
            throws Exception {
        int state = checkboxState(frame, box);
        if (optionMatches(state, desired)) return frame;
        if (state < 0 || !hasSweepOptions(frame, ocr)) {
            throw new IllegalStateException("无法确认扫荡开关，未开始扫荡");
        }
        checkGameDay();
        tap(ctrl, box[0], box[1]);
        Thread.sleep(450);
        return ctrl.captureScreen();
    }

    static boolean optionMatches(int state, boolean enabled) {
        // 选项代表允许消耗。游戏锁住的选项不会消耗，不能尝试点击解锁。
        return state == 2 || state == (enabled ? 1 : 0);
    }

    // ==================== 召唤之门（有免费次数自动召橙 -> 不献祭直接狩猎 -> 领取战利品 -> 打完今日次数） ====================
    // 左侧「首领献祭」与右侧「首领狩猎」只差两个字，禁止合并整行后匹配片段。
    static String summonRightAction(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        for (int pass = 0; pass < 4; pass++) {
            int scale = pass == 2 ? 3 : pass == 3 ? 1 : 2;
            String text = ocr.recognizeRegion(frame, 418, 961, 232, 56, scale, pass == 1 ? 2 : 0).joined;
            if (isResourcePrompt(text) || text.contains("献祭")) return "";
            if ("首领狩猎".equals(text) || "确认".equals(text)) return text;
        }
        return "";
    }

    static boolean isHuntAction(String right, int remaining) {
        return remaining > 0 && "首领狩猎".equals(right);
    }

    static int parseHuntCount(String text) {
        String normalized = OcrHelper.normalize(text);
        if (!normalized.matches("剩余狩猎次数:?[0-9]{1,2}")) return -1;
        return parseRemainCount(normalized);
    }

    static int summonRemaining(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 数字与标签颜色不同，整行漏掉数字时再分离绿色数字；单独的数字不作为次数耗尽依据。
        boolean label = false;
        for (int pass = 0; pass < 4; pass++) {
            // 真机画面放大后“次数”可能读成“次教”，先保留原始清晰度。
            String row = ocr.recognizeRegion(f, 440, 1051, 245, 54,
                    pass == 0 ? 1 : pass == 3 ? 3 : 2, pass == 2 ? 2 : 0).joined;
            int remaining = parseHuntCount(row);
            if (remaining >= 0) return remaining;
            label |= row.contains("剩余狩猎次数");
        }
        if (!label) return -1;
        String digits = ocr.recognizeRegion(f, 632, 1054, 54, 48, 3, 4).joined;
        return digits.matches("[1-9][0-9]?") ? Integer.parseInt(digits) : -1;
    }

    private static String summonCenterAction(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        for (int mode : new int[]{0, 2}) {
            String action = ocr.recognizeRegion(frame, 247, 955, 226, 68, 2, mode).joined;
            if ("准备出战".equals(action) || "领取".equals(action) || "领取战利品".equals(action)) return action;
        }
        return "";
    }

    private static boolean summonLabel(RootController.RawFrame frame, OcrHelper ocr, int x, int y,
                                       int width, int height, String expected) throws Exception {
        for (int pass = 0; pass < 5; pass++) {
            int scale = pass == 0 ? 1 : pass == 4 ? 3 : 2;
            int mode = pass == 2 ? 2 : pass == 3 ? 1 : 0;
            String text = ocr.recognizeRegion(frame, x, y, width, height, scale, mode).joined;
            if (expected.equals(text)) return true;
            if (isResourcePrompt(text)) return false;
        }
        return false;
    }

    static boolean canConfirmSummonLoot(RootController.RawFrame frame, OcrHelper ocr, boolean sent)
            throws Exception {
        // 该弹窗的标题位于参考坐标 y=220，比通用对话框识别区高。底层仍能看到「领取」。
        return !sent && !FrameAnalyzer.isNetworkErrorDialog(frame)
                && summonLabel(frame, ocr, 223, 192, 274, 62, "战利品一览")
                && summonLabel(frame, ocr, 277, 625, 166, 50, "确定");
    }

    static int summonPortalRemaining(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        if (FrameAnalyzer.isNetworkErrorDialog(frame)) return -1;
        // 回到传送门时，两个按钮词分别是白字和黄字，按各自区域复核。
        if (!summonLabel(frame, ocr, 362, 903, 165, 55, "稀有材料")) return -1;
        if (!summonLabel(frame, ocr, 198, 903, 164, 55, "召唤之门")
                && !summonLabel(frame, ocr, 92, 302, 173, 52, "召唤之门")) return -1;
        return summonRemaining(frame, ocr);
    }

    private void waitForSummonClaim(DeviceController ctrl, OcrHelper ocr, int expectedRemaining)
            throws Exception {
        boolean sent = false;
        for (int attempt = 0; attempt < 8; attempt++) {
            Thread.sleep(attempt == 0 ? 950 : 500);
            checkGameDay();
            RootController.RawFrame frame = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(frame) || isResourcePrompt(readMidDialogText(frame, ocr))) {
                throw new IllegalStateException("召唤之门领取时出现断线或资源提示，已停止");
            }
            if (canConfirmSummonLoot(frame, ocr, sent)) {
                RootController.RawFrame latest = ctrl.captureScreen();
                if (!canConfirmSummonLoot(latest, ocr, false)
                        || isResourcePrompt(readMidDialogText(latest, ocr))) {
                    throw new IllegalStateException("召唤之门战利品弹窗已变化，未点击");
                }
                log("召唤之门：核对「战利品一览」，点击「确定」");
                sent = true;
                tap(ctrl, 360, 650);
                continue;
            }
            int remaining = summonPortalRemaining(frame, ocr);
            if (remaining < 0) continue;
            if (remaining != expectedRemaining) {
                throw new IllegalStateException("召唤之门领取后剩余次数异常，已停止");
            }
            log("召唤之门：已返回传送门，核实剩余狩猎次数 " + remaining);
            return;
        }
        throw new IllegalStateException("召唤之门领取后未确认传送门及次数，未重复操作");
    }

    private void runSummonGate(DeviceController ctrl, OcrHelper ocr) throws Exception {
        log("--- [日常] 召唤之门 ---");
        setStatus("日常: 召唤之门");
        if (!findAndEnterActivity(ctrl, ocr, "召唤之门", "召唤", "稀有材料", "之门")) {
            log("⚠ 未找到「召唤之门」，跳过");
            recordResult("summon", false, "未找到或未开启");
            return;
        }

        int hunted = 0;
        boolean completed = false;
        int idleLoops = 0;
        boolean autoPending = false;
        boolean confirmPending = false;
        long rollingSince = 0;
        int huntStartedAt = -1;
        boolean portalPending = false;

        for (int step = 0; step < 50 && running.get(); step++) {
            checkGameDay();
            Thread.sleep(750);
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                if (!findAndEnterActivity(ctrl, ocr, "召唤之门", "召唤", "稀有材料", "之门")) break;
                continue;
            }

            // 1) 处理可能存在的弹窗（确认锁定首领 / 稀有品质勿重召 / 符石保护 / 首领未满级确认狩猎 / 战利品确定）
            String midDlg = readMidDialogText(f, ocr);
            if (isResourcePrompt(midDlg)) {
                throw new IllegalStateException("召唤之门出现资源消耗提示，已停止");
            }
            if (midDlg.contains("无法重新召唤") || midDlg.contains("确认召唤")) {
                log("召唤之门：确认锁定当前橙色首领");
                if (!dismissDialogIfPresent(ctrl, ocr, f)) break;
                Thread.sleep(1000);
                idleLoops = 0;
                continue;
            }
            if (midDlg.contains("稀有品质")) {
                // 只取消重召。等待新画面核实右侧按钮，不能直接连点确认。
                if (!ocr.recognizeRegion(f, 411, 550, 185, 82, 2, 0).joined.contains("取消")) {
                    throw new IllegalStateException("召唤之门未确认取消重召按钮");
                }
                log("召唤之门：取消稀有首领重召，重新识别首领");
                tap(ctrl, SUMMON_DLG_CANCEL_BTN[0], SUMMON_DLG_CANCEL_BTN[1]);
                autoPending = true;
                Thread.sleep(650);
                continue;
            }
            if (midDlg.contains("开始狩猎") || midDlg.contains("未到达最大值")) {
                log("召唤之门：不献祭，确认直接开始狩猎");
                if (!dismissDialogIfPresent(ctrl, ocr, f)) break;
                Thread.sleep(1000);
                idleLoops = 0;
                continue;
            }
            if (dismissDialogIfPresent(ctrl, ocr, f)) {
                Thread.sleep(850);
                idleLoops = 0;
                continue;
            }

            // 2) 分别读取狩猎次数、右侧和中间按钮，不能将左侧按钮文字用于右侧操作。
            int rem = summonRemaining(f, ocr);

            // 读取底部操作按钮区文字
            OcrHelper.OcrResultBox portalBtn = ocr.recognizeRegion(f, 150, 885, 420, 95, 2, 0);
            OcrHelper.OcrResultBox autoOrangeBtn = ocr.recognizeRegion(f, 240, 815, 240, 80, 2, 0);
            OcrHelper.OcrResultBox bottomBtns = ocr.recognizeRegion(f, 60, 945, 600, 95, 2, 0);
            String right = summonRightAction(f, ocr);
            String center = right.isEmpty() ? summonCenterAction(f, ocr) : "";
            if (isResourcePrompt(bottomBtns.joined)) {
                throw new IllegalStateException("召唤之门按钮涉及资源消耗，已停止");
            }

            // 状态 E：首领已击败 -> 点击「领取」
            if (center.startsWith("领取")) {
                // 狩猎次数在进入准备出战页时已扣除，领取后须与本页一致。
                if (rem < 0 || (huntStartedAt > 0 && rem != huntStartedAt - 1)) {
                    throw new IllegalStateException("召唤之门领取前剩余次数未确认，已停止");
                }
                log("召唤之门：点击「领取」战利品 (剩余狩猎:" + rem + ")");
                setStatus("日常: 召唤之门 领取战利品");
                tap(ctrl, SUMMON_ACTION_MID_BTN[0], SUMMON_ACTION_MID_BTN[1]);
                waitForSummonClaim(ctrl, ocr, rem);
                hunted++;
                autoPending = false;
                confirmPending = false;
                rollingSince = 0;
                huntStartedAt = -1;
                portalPending = false;
                idleLoops = 0;
                continue;
            }

            // 状态 D：已开启狩猎 -> 点击「准备出战」进入战斗
            if ("准备出战".equals(center)) {
                log("召唤之门：点击「准备出战」 #" + (hunted + 1) + " (剩余:" + (rem >= 0 ? rem : "?") + ")");
                setStatus("日常: 召唤之门 狩猎 #" + (hunted + 1));
                tap(ctrl, SUMMON_ACTION_MID_BTN[0], SUMMON_ACTION_MID_BTN[1]);
                Thread.sleep(1100);
                int res = enterAndWaitBattle(ctrl, ocr, "召唤之门");
                if (res != 1) {
                    log("⚠ 召唤之门战斗失败或结果未确认，停止剩余狩猎");
                    break;
                }
                idleLoops = 0;
                continue;
            }

            // 状态 C：已确认橙色首领 -> 点击「首领狩猎」（跳过献祭）
            if (isHuntAction(right, rem)) {
                if (huntStartedAt != -1) {
                    throw new IllegalStateException("未确认上次狩猎或领取结果，已停止");
                }
                RootController.RawFrame verified = ctrl.captureScreen();
                if (FrameAnalyzer.isNetworkErrorDialog(verified) || summonRemaining(verified, ocr) != rem
                        || !isHuntAction(summonRightAction(verified, ocr), rem)
                        || isResourcePrompt(readMidDialogText(verified, ocr))) {
                    throw new IllegalStateException("召唤之门狩猎按钮或次数变化，已停止");
                }
                huntStartedAt = rem;
                portalPending = false;
                log("召唤之门：点击「首领狩猎」（不献祭，剩余 " + rem + " 次）");
                setStatus("日常: 召唤之门 开启狩猎");
                tap(ctrl, SUMMON_CONFIRM_BTN[0], SUMMON_CONFIRM_BTN[1]);
                Thread.sleep(1000);
                RootController.RawFrame afterHunt = ctrl.captureScreen();
                String hDlg = readMidDialogText(afterHunt, ocr);
                if (hDlg.contains("开始狩猎") || hDlg.contains("未到达最大值")) {
                    if (!dismissDialogIfPresent(ctrl, ocr, afterHunt)) break;
                    Thread.sleep(1000);
                }
                idleLoops = 0;
                continue;
            }

            // 状态 B：只按当前画面判断。自动按钮消失不代表已进入狩猎，也不能据此补点。
            if (autoOrangeBtn.joined.contains("停止召唤")) {
                autoPending = true;
                if (rollingSince == 0) rollingSince = SystemClock.elapsedRealtime();
                if (SystemClock.elapsedRealtime() - rollingSince >= 45_000L) {
                    throw new IllegalStateException("召唤之门自动召橙超时，请手动核实");
                }
                continue;
            }
            if (autoOrangeBtn.joined.contains("自动召橙") || bottomBtns.joined.contains("重新召唤")) {
                if (huntStartedAt != -1 || confirmPending) {
                    throw new IllegalStateException("召唤之门上次操作未确认，未重复召唤");
                }
                if ("确认".equals(right) && isSummonBossOrange(f)) {
                    log("召唤之门：已识别橙色首领，点击「确认」");
                    confirmPending = true;
                    tap(ctrl, SUMMON_CONFIRM_BTN[0], SUMMON_CONFIRM_BTN[1]);
                    Thread.sleep(1000);
                } else if (autoPending) {
                    if (++idleLoops >= 4) throw new IllegalStateException("未确认自动召橙结果，未重复召唤");
                    continue;
                } else {
                    String free = ocr.recognizeRegion(f, 80, 880, 250, 65, 2, 0).joined;
                    if (!hasFreeSummon(free) || !autoOrangeBtn.joined.contains("自动召橙")) {
                        log("召唤之门：未确认有免费次数或橙色首领，停止本项");
                        break;
                    }
                    log("召唤之门：检测到「" + free + "」，点击「自动召橙」");
                    setStatus("日常: 召唤之门 自动召橙");
                    autoPending = true;
                    rollingSince = SystemClock.elapsedRealtime();
                    tap(ctrl, SUMMON_AUTO_ORANGE_BTN[0], SUMMON_AUTO_ORANGE_BTN[1]);
                }
                idleLoops = 0;
                continue;
            }

            // 状态 A：待召唤传送门页（「召唤之门 稀有材料」按钮）
            if (portalBtn.joined.contains("召唤之门") || portalBtn.joined.contains("稀有材料")) {
                if (rem < 0) {
                    if (++idleLoops >= 4) throw new IllegalStateException("召唤之门剩余狩猎次数未识别，已停止");
                    continue;
                }
                if (portalPending || huntStartedAt != -1 || autoPending || confirmPending) {
                    throw new IllegalStateException("召唤之门未确认前次召唤或狩猎结果，已停止");
                }
                if (rem == 0) {
                    RootController.RawFrame last = ctrl.captureScreen();
                    if (summonRemaining(last, ocr) != 0 || FrameAnalyzer.isNetworkErrorDialog(last)
                            || isResourcePrompt(readMidDialogText(last, ocr))) {
                        throw new IllegalStateException("召唤之门未能复核次数耗尽，已停止");
                    }
                    log("✔ 召唤之门今日狩猎次数已全部用完 (本次完成 " + hunted + " 次)");
                    completed = true;
                    break;
                }
                log("召唤之门：点击「召唤之门 稀有材料」(剩余狩猎:" + (rem >= 0 ? rem : "?") + ")");
                setStatus("日常: 召唤之门 召唤首领");
                portalPending = true;
                tap(ctrl, SUMMON_START_BTN[0], SUMMON_START_BTN[1]);
                Thread.sleep(1200);
                idleLoops = 0;
                continue;
            }

            idleLoops++;
            if (idleLoops >= 4) {
                recordResult("summon", false, "状态未识别，本次确认领取" + hunted + "次");
                throw new IllegalStateException("召唤之门未识别到可操作状态，按钮=" + bottomBtns.joined
                        + "，右侧=" + right + "，剩余=" + rem);
            }
        }

        recordResult("summon", completed,
                completed ? ("已完成(本次" + hunted + "次)") : ("本次完成" + hunted + "次"));
        if (!completed && (portalPending || huntStartedAt != -1 || autoPending || confirmPending)) {
            throw new IllegalStateException("召唤之门操作结果尚未确认，已保留现场");
        }
        RootController.RawFrame endF = ctrl.captureScreen();
        if (FrameAnalyzer.isHeroSelectBackButtonVisible(endF)) {
            tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(700);
        }
    }

    static boolean hasFreeSummon(String text) {
        String norm = OcrHelper.normalize(text).replace('X', 'x').replace('費', '费');
        return !isResourcePrompt(norm) && !norm.contains("不足") && PAT_FREE_SUMMON.matcher(norm).find();
    }

    // ==================== 十字军试炼 ====================
    private void runCrusade(DeviceController ctrl, OcrHelper ocr) throws Exception {
        log("--- [日常] 十字军试炼 ---");
        setStatus("日常: 十字军试炼");
        if (!findAndEnterActivity(ctrl, ocr, "十字军试炼", "十字军")) {
            recordResult("crusade", false, "未找到或未开启");
            return;
        }
        int resetsDone = 0;
        int pendingBefore = -1;
        boolean completed = false;
        boolean swept = false;
        // 每次重置必须先观察到剩余次数减少，才允许继续。末次保留开启状态供次日扫荡。
        for (int round = 0; round < 8 + 4 * crusadeResets; round++) {
            checkGameDay();
            Thread.sleep(700);
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                if (!findAndEnterActivity(ctrl, ocr, "十字军试炼", "十字军")) break;
                continue;
            }
            if (dismissDialogIfPresent(ctrl, ocr, f)) {
                Thread.sleep(600);
                continue;
            }

            String botBar = ocr.recognizeRegion(f, 150, 1135, 320, 65, 2, 0).joined;
            int remResets = parseRemainCount(botBar);
            String sweep = ocr.recognizeRegion(f, 5, 1055, 160, 75, 2, 0).joined;
            if (pendingBefore >= 0) {
                if (remResets != pendingBefore - 1) continue;
                resetsDone++;
                pendingBefore = -1;
                if (reserveCrusadeChapter(resetsDone, crusadeResets, remResets)) {
                    log("十字军试炼：末次重置已确认，保留本章供明日扫荡");
                    completed = true;
                    break;
                }
                // 中间轮需要扫荡后才能再重置。
                swept = false;
            }
            if (sweep.contains("扫荡")) {
                log("十字军试炼：点击「扫荡本章」...");
                tap(ctrl, CRUSADE_SWEEP_BTN[0], CRUSADE_SWEEP_BTN[1]);
                Thread.sleep(1200);
                RootController.RawFrame after = ctrl.captureScreen();
                if (dismissDialogIfPresent(ctrl, ocr, after)) Thread.sleep(1000);
                swept = true;
                continue;
            }
            String reset = ocr.recognizeRegion(f, 550, 1120, 165, 90, 2, 0).joined;
            boolean canReset = reset.contains("重新开始") || reset.contains("重置");
            if (!canReset && remResets < 0) continue;
            if (resetsDone < crusadeResets && remResets > 0 && canReset && (swept || resetsDone == 0)) {
                log("十字军试炼：点击「重新开始」(剩余重置:" + remResets + ")");
                tap(ctrl, CRUSADE_RESET_BTN[0], CRUSADE_RESET_BTN[1]);
                pendingBefore = remResets;
                Thread.sleep(1000);
                continue;
            }
            if (remResets == 0 || (resetsDone == crusadeResets && (swept || canReset))) {
                completed = true;
                break;
            }
        }
        recordResult("crusade", completed, (completed ? "完成" : "未确认完成") + "(已重置" + resetsDone + "次)");
        if (FrameAnalyzer.isHeroSelectBackButtonVisible(ctrl.captureScreen())) {
            tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(800);
        }
    }

    static boolean reserveCrusadeChapter(int resetsDone, int requested, int remaining) {
        return resetsDone > 0 && (resetsDone >= requested || remaining == 0);
    }

    // ==================== 爬塔（黑石塔 / 青龙塔） ====================
    private void runTower(DeviceController ctrl, OcrHelper ocr, String taskId, String name, String... keywords) throws Exception {
        log("--- [日常] " + name + " ---");
        setStatus("日常: " + name);
        if (!findAndEnterActivity(ctrl, ocr, keywords)) {
            recordResult(taskId, false, "未找到或未开启");
            return;
        }
        int climbed = 0;
        int idleAttempts = 0;
        for (int step = 0; step < 20 && running.get(); step++) {
            Thread.sleep(700);
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                if (!findAndEnterActivity(ctrl, ocr, keywords)) return;
                continue;
            }
            if (dismissDialogIfPresent(ctrl, ocr, f)) {
                Thread.sleep(600);
                continue;
            }
            List<FloorSpot> floors = findTowerFloors(f, ocr);
            if (floors.isEmpty()) {
                idleAttempts++;
                if (idleAttempts >= 2) break;
                ctrl.swipe(360, 420, 360, 880, 450);
                Thread.sleep(700);
                continue;
            }
            FloorSpot target = pickActiveTowerFloor(f, floors);
            if (target == null) {
                if (idleAttempts == 0) {
                    idleAttempts++;
                    ctrl.swipe(360, 420, 360, 880, 450);
                    Thread.sleep(700);
                    continue;
                }
                break;
            }
            log(name + ": 挑战第" + target.floorNum + "层");
            setStatus("日常: " + name + " 第" + target.floorNum + "层");
            tap(ctrl, target.tapX, target.tapY);
            Thread.sleep(1100);
            int res = enterAndWaitBattle(ctrl, ocr, name + "第" + target.floorNum + "层");
            if (res == 1) {
                climbed++;
                idleAttempts = 0;
            } else if (res == -1) {
                log(name + " 第" + target.floorNum + "层战败，停止继续爬塔");
                recordResult(taskId, false, "第" + target.floorNum + "层战败(已通" + climbed + "层)");
                tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                Thread.sleep(700);
                return;
            } else {
                idleAttempts++;
                if (idleAttempts >= 2) break;
                ctrl.swipe(360, 420, 360, 880, 450);
                Thread.sleep(700);
            }
        }
        checkRunning();
        log(name + " 结束 (共通关 " + climbed + " 层)");
        recordResult(taskId, climbed > 0, climbed > 0 ? "通关" + climbed + "层" : "未确认可攻打层");
        if (FrameAnalyzer.isHeroSelectBackButtonVisible(ctrl.captureScreen())) {
            tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(700);
        }
    }

    private static class FloorSpot {
        final int floorNum, tapX, tapY;
        FloorSpot(int floorNum, int tapX, int tapY) {
            this.floorNum = floorNum; this.tapX = tapX; this.tapY = tapY;
        }
    }

    private List<FloorSpot> findTowerFloors(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        List<FloorSpot> list = new ArrayList<>();
        OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, 80, 220, 560, 780, 2, 0);
        if (box.rawText == null) return list;
        for (Text.TextBlock block : box.rawText.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Matcher m = PAT_FLOOR.matcher(OcrHelper.normalize(line.getText()));
                if (m.find() && line.getBoundingBox() != null) {
                    Rect r = line.getBoundingBox();
                    list.add(new FloorSpot(Integer.parseInt(m.group(1)), 80 + r.centerX() / 2, Math.max(240, 220 + r.centerY() / 2 - 55)));
                }
            }
        }
        Collections.sort(list, (a, b) -> Integer.compare(a.floorNum, b.floorNum));
        return list;
    }

    private FloorSpot pickActiveTowerFloor(RootController.RawFrame f, List<FloorSpot> floors) {
        FloorSpot best = null;
        int bestScore = 0;
        int fw = f.width;
        byte[] px = f.rgba;
        for (FloorSpot fl : floors) {
            int x0 = Math.max(0, fl.tapX - 38), x1 = Math.min(fw - 1, fl.tapX + 38);
            int y0 = Math.max(210, fl.tapY - 95), y1 = Math.max(y0 + 10, fl.tapY - 38);
            int score = 0;
            for (int y = y0; y <= y1; y += 2) {
                int off = y * fw * 4;
                for (int x = x0; x <= x1; x += 2) {
                    int i = off + x * 4;
                    int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                    if ((r > 215 && g > 215 && b > 205) || (r > 220 && g > 160 && b < 90)) score++;
                }
            }
            if (score > bestScore) { bestScore = score; best = fl; }
        }
        return bestScore >= 25 ? best : null;
    }

    // ==================== 四圣兽（I / II / III / IV 共 4 关各打 1 次，先下滑复位防止第 1 关顶部被裁剪） ====================
    private void runFourBeasts(DeviceController ctrl, OcrHelper ocr) throws Exception {
        log("--- [日常] 四圣兽 (I~IV) ---");
        setStatus("日常: 四圣兽 (I~IV)");
        if (!findAndEnterActivity(ctrl, ocr, "四圣兽")) {
            recordResult("four_beasts", false, "未找到或未开启");
            return;
        }
        // 实机进入「四圣兽」时第 1 行「四圣兽I」的「开启中」可能贴近顶边被裁剪，先轻轻下滑复位确保 I~IV 完整可见
        ctrl.swipe(360, 420, 360, 920, 320);
        Thread.sleep(550);
        boolean completed = runInnerStageLoop(ctrl, ocr, "四圣兽", null, 8);
        recordResult("four_beasts", completed,
                completed ? "已完成 I~IV(v2)" : "未打完/已跳过");
        RootController.RawFrame f = ctrl.captureScreen();
        if (FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
            tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(700);
        }
    }

    // ==================== 定向子关卡活动副本（映像/英灵/外域/材料/神器/元能/黑三等） ====================
    private void runTargetedActivity(DeviceController ctrl, OcrHelper ocr, String taskId,
                                     String displayName, String targetLevel, int maxRuns,
                                     String... entryKeywords) throws Exception {
        String label = (targetLevel != null && !targetLevel.isEmpty())
                ? (displayName + " [" + targetLevel + "]") : displayName;
        log("--- [日常] " + label + " ---");
        setStatus("日常: " + label);
        if (!findAndEnterActivity(ctrl, ocr, entryKeywords)) {
            recordResult(taskId, false, "未找到或未开启");
            return;
        }
        boolean completed = runInnerStageLoop(ctrl, ocr, label, targetLevel, maxRuns);
        String doneMsg = "已完成 " + (targetLevel != null ? targetLevel : "已清");
        if ("guangming".equals(taskId)) doneMsg += "(v2)";
        recordResult(taskId, completed,
                completed ? doneMsg : "未打完/已跳过");
        RootController.RawFrame f = ctrl.captureScreen();
        if (FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
            tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(700);
        }
    }

    private boolean runInnerStageLoop(DeviceController ctrl, OcrHelper ocr, String displayName,
                                      String targetLevel, int maxRuns) throws Exception {
        int done = 0;
        boolean purchased = false;
        int expectedRemain = -1;
        String limited = "光明游侠碎片".equals(displayName) ? "光明游侠传"
                : "年兽贺新年".equals(displayName) ? "年兽送福" : null;
        for (int iter = 0; iter < maxRuns; iter++) {
            checkGameDay();
            Thread.sleep(700);
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                return false;
            }
            if (dismissDialogIfPresent(ctrl, ocr, f)) {
                Thread.sleep(600);
                continue;
            }

            int globalRemain;
            if (limited != null) {
                // 两个限时活动的次数只出现在唯一的卡片上，灰色卡片仍会显示“开启中”。
                f = stableListFrame(ctrl);
                globalRemain = limitedAttempts(f, ocr, limited);
                if (globalRemain < 0 || (expectedRemain >= 0 && globalRemain != expectedRemain)) {
                    log("⚠ " + displayName + " 未核实卡片余次，未再次挑战");
                    return false;
                }
                if (globalRemain == 0) {
                    RootController.RawFrame verified = ctrl.captureScreen();
                    if (!sameListLayout(f, verified) || limitedAttempts(verified, ocr, limited) != 0) return false;
                }
            } else {
                globalRemain = readStageRemain(f, ocr);
            }
            if (globalRemain == 0 || (limited == null && globalRemain < 0 && expectedRemain == 0)) {
                log("✔ " + displayName + " 已用完进攻次数 (本次完成 " + done + " 次)");
                return true;
            }
            if (globalRemain > 0) expectedRemain = globalRemain;

            int[] stagePt;
            boolean sweep = false;
            if (limited != null) {
                stagePt = new int[]{320, 322};
            } else if (targetLevel != null && !targetLevel.isEmpty()) {
                stagePt = findTargetStageOnScreenOrScroll(ctrl, ocr, targetLevel, true);
                f = ctrl.captureScreen();
            } else {
                stagePt = findSweepableRow(f, ocr);
                sweep = stagePt != null;
                if (!sweep) stagePt = findPlayableStageRow(f, ocr, "四圣兽".equals(displayName));
            }
            if (stagePt == STAGE_EXHAUSTED) {
                if (targetLevel == null && globalRemain > 0) {
                    log("⚠ " + displayName + " 剩余次数与关卡识别冲突");
                    return false;
                }
                log("✔ " + displayName + " 目标关卡今日剩余次数为 0 (本次完成 " + done + " 次)");
                return true;
            }
            if (stagePt == null) {
                log("⚠ " + displayName + " 未识别到可操作关卡，未确认次数耗尽");
                return false;
            }

            if (!sweep && limited == null) {
                String rowRight = ocr.recognizeRegion(f, 360, Math.max(210, stagePt[1] - 55), 175, 115, 2, 0).joined;
                sweep = rowRight.contains("扫荡");
                if (sweep) stagePt[0] = 435;
            }
            // 年兽等活动在关卡卡片内部显示余次，右下角并无计数。
            // 仅用于日志和阻止重复进攻，不能凭推算的余次确认完成。
            int visibleRemain = globalRemain;
            if (globalRemain < 0 && !sweep) {
                visibleRemain = cardRemaining(f, ocr, stagePt[1]);
                if (visibleRemain == 0) {
                    log("⚠ " + displayName + " 卡片余次为 0，与入口判定不一致，未挑战");
                    return false;
                }
            }
            log(displayName + ": " + (sweep ? "扫荡" : "进入挑战") + " #" + (done + 1)
                    + " (剩余:" + (visibleRemain >= 0 ? visibleRemain : "?") + ")");
            setStatus("日常: " + displayName + " #" + (done + 1));
            requireUnchangedList(ctrl, f);
            tap(ctrl, stagePt[0], stagePt[1]);
            Thread.sleep(1100);
            RootController.RawFrame after = ctrl.captureScreen();
            String dlg = readMidDialogText(after, ocr);
            if (isStaminaPrompt(dlg)) {
                if (purchased || !confirmStaminaPurchase(ctrl, ocr, after, dlg)) {
                    throw new IllegalStateException("体力不足或重复购买提示，停止 " + displayName);
                }
                purchased = true;
                Thread.sleep(800);
                continue;
            }
            if (isAttemptsExhausted(dlg)) {
                dismissDialogIfPresent(ctrl, ocr, after);
                log("✔ " + displayName + " 今日次数已用完");
                return true;
            }
            if (sweep) {
                dismissDialogIfPresent(ctrl, ocr, after);
                // 确认弹窗不代表扫荡已经执行，下一轮从关卡页重新读取次数。
                expectedRemain = -1;
                continue;
            }

            int res = enterAndWaitBattle(ctrl, ocr, displayName);
            if (res != 1) {
                log("⚠ " + displayName + (res == -1 ? " 战斗失败" : " 未确认战斗结果"));
                return false;
            }
            done++;
            purchased = false;
            if (expectedRemain > 0) expectedRemain--;
        }
        checkRunning();
        return expectedRemain == 0 || readStageRemain(ctrl.captureScreen(), ocr) == 0;
    }

    static int limitedAttempts(RootController.RawFrame frame, OcrHelper ocr, String stage) throws Exception {
        // 子关卡的四个页签都呈棕色，验证完整副本顶栏与蓝色返回，再核对实际关卡名。
        if (!FrameAnalyzer.isHeroSelectBackButtonVisible(frame) || !isOnDungeonTabsPage(frame, ocr)
                || FrameAnalyzer.isNetworkErrorDialog(frame)) return -1;
        for (int scale : new int[]{1, 2, 3}) {
            String name = ocr.recognizeRegion(frame, 64, 294, 274, 48, scale, 0).joined;
            if (name.equals(stage)) return cardRemaining(frame, ocr, 331);
        }
        return -1;
    }

    static int cardRemaining(RootController.RawFrame f, OcrHelper ocr, int centerY) throws Exception {
        if (centerY < 235 || centerY > 1035) return -1;
        for (int scale : new int[]{2, 3}) {
            String text = ocr.recognizeRegion(f, 70, centerY + 17, 229, 39, scale, 0).joined;
            if (text.matches("今日剩余:?[0-9]{1,3}次")) return parseRemainCount(text);
        }
        return -1;
    }

    private int readStageRemain(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        int count = parseRemainCount(ocr.recognizeRegion(frame, 440, 1045, 275, 70, 2, 0).joined);
        if (count < 0) count = parseGuildRemainCount(ocr.recognizeRegion(frame, 420, 1040, 295, 80, 2, 2).joined);
        return count;
    }

    /**
     * 在当前副本子关卡列表里精准匹配用户选定的具体关卡名（支持「困难」「简单」难度匹配，必要时上下滚动查找）。
     */
    private int[] findTargetStageOnScreenOrScroll(DeviceController ctrl, OcrHelper ocr,
                                                  String targetLevel, boolean resetToTopFirst) throws Exception {
        // 解析基础名 + 难度词（例如 "战神殿堂（困难）" -> base="战神殿堂", diff="困难"；"英雄（黑）III · 黑三" -> base="黑", diff="黑三"）
        String norm = targetLevel.replace("（", "(").replace("）", ")").replace("·", "").trim();
        String diff = "";
        String base;
        if (norm.contains("黑三") || norm.contains("(黑)III")) {
            base = "黑";
            diff = "黑三";
        } else {
            if (norm.contains("困难")) diff = "困难";
            else if (norm.contains("简单")) diff = "简单";
            else if (norm.contains("英雄")) diff = "英雄";
            base = norm.replace("(困难)", "").replace("(简单)", "").trim();
            if (base.isEmpty()) base = norm;
        }

        RootController.RawFrame current = stableListFrame(ctrl);
        int[] hit = findStageLineInFrame(current, ocr, base, diff);
        if (hit != null && hit[1] <= MAX_LIST_Y) {
            requireUnchangedList(ctrl, current);
            return hit;
        }
        if (hit == null && resetToTopFirst) {
            for (int i = 0; i < 4 && running.get(); i++) {
                ctrl.swipe(360, 360, 360, 980, 260);
                Thread.sleep(320);
            }
            current = stableListFrame(ctrl);
        }

        int same = 0;
        for (int page = 0; page < 24 && running.get(); page++) {
            hit = findStageLineInFrame(current, ocr, base, diff);
            if (hit != null && (hit[1] <= MAX_LIST_Y || same >= 1)) {
                requireUnchangedList(ctrl, current);
                return hit;
            }
            if (same >= 2) break;
            ctrl.heldDrag(360, 840, 360, 500, 550, 180);
            RootController.RawFrame next = stableListFrame(ctrl);
            same = sameListLayout(current, next) ? same + 1 : 0;
            current = next;
        }
        return null;
    }

    int[] findStageLineInFrame(RootController.RawFrame f, OcrHelper ocr, String base, String diff) throws Exception {
        // 先用 scale=1 原彩（对 720p 大字号关卡标题更快更稳），再以 scale=2 原彩和 mode=4 鲜绿字分离兜底（解决元能困难绿字漏识）
        int[] pt = scanStageLines(f, ocr, base, diff, 1, 0);
        if (pt != null) return pt;
        pt = scanStageLines(f, ocr, base, diff, 2, 0);
        if (pt != null) return pt;
        if ("困难".equals(diff)) {
            pt = scanStageLines(f, ocr, base, diff, 1, 6);
            if (pt != null) return pt;
        }
        pt = scanStageLines(f, ocr, base, diff, 2, 4);
        if (pt != null) return pt;
        return scanStageLines(f, ocr, base, diff, 2, 2);
    }

    private int[] scanStageLines(RootController.RawFrame f, OcrHelper ocr, String base, String diff, int scale, int mode) throws Exception {
        // 安全防误触：若仍在结算页则绝不把结算副标题当成关卡行
        OcrHelper.OcrResultBox vicCheck = ocr.recognizeRegion(f, 180, 145, 360, 110, 1, 0);
        if (vicCheck.joined.contains("战斗胜利") || vicCheck.joined.contains("战斗失败")) return null;

        OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, 35, 225, 520, 825, scale, mode);
        if (box.rawText == null) return null;
        int pad = (mode == 0) ? 0 : 20;
        String baseClean = base.replace(".", "").replace(" ", "").toLowerCase(Locale.ROOT);
        String diffLower = diff.toLowerCase(Locale.ROOT);
        for (Text.TextBlock block : box.rawText.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                String t = OcrHelper.normalize(line.getText()).replace("（", "(").replace("）", ")").toLowerCase(Locale.ROOT);
                String tClean = t.replace(".", "").replace("·", "");
                if (tClean.contains("未开启")) continue;
                boolean baseMatched = tClean.contains(baseClean);
                if ("傻馒".equals(baseClean) && (tClean.contains("哀木") || tClean.contains("哀术"))) continue;
                if (!baseMatched && "劣人".equals(baseClean)) {
                    // OCR 偶发将「劣人」误识为「列人/烈人/劣入/劣心中」
                    baseMatched = tClean.contains("列人") || tClean.contains("烈人")
                            || tClean.contains("劣入") || (tClean.contains("劣") && tClean.contains("心中"));
                }
                if (!baseMatched) continue;
                Rect r = line.getBoundingBox();
                if (r == null) continue;
                int leftX = 35 + (r.left - pad) / scale;
                int cy = 225 + (r.centerY() - pad) / scale;
                // 真实关卡列表标题必在左侧 (leftX < 280)，排除结算页右侧副标题 (leftX ≈ 400)
                if (leftX > 280 || cy < MIN_LIST_Y || cy > 1020) continue;
                if ("黑三".equals(diffLower)) {
                    // OCR 会漏掉 III，甚至把 II 识别成川。必须同时核对同一行的全名和三根笔画。
                    if (!tClean.contains("英雄(黑)") || !hasBlackThreeBars(f, cy)) continue;
                } else if (!matchesDifficulty(t, diffLower)) continue;

                // 检查该行剩余次数是否为 0（若明确剩余0次，返回 STAGE_EXHAUSTED 而非误报未找到）
                OcrHelper.OcrResultBox rowTxt = ocr.recognizeRegion(f, 35, Math.max(215, cy - 55), 620, 115, 2, 0);
                if (rowTxt.joined.contains("未开启")) continue;
                if (parseRemainCount(rowTxt.joined) == 0) {
                    return STAGE_EXHAUSTED;
                }
                String stageName = "黑三".equals(diffLower) ? "英雄（黑）III · 已核实三根竖笔" : line.getText().trim();
                log("命中目标关卡「" + stageName + "」(y=" + cy + ")");
                return new int[]{300, cy};
            }
        }
        return null;
    }

    // ==================== 公会副本（按 12 项精确勾选列表执行：打完各层上/中/下 + 金币挑战） ====================
    private void runGuildChecklist(DeviceController ctrl, OcrHelper ocr) throws Exception {
        log("--- [日常] 公会副本 ---");
        setStatus("日常: 公会副本");
        activeGuildRaids = DailyConfig.loadGuildDungeonFlags(context);
        List<String> selectedRaids = new ArrayList<>();
        for (String name : DailyConfig.GUILD_DUNGEONS) {
            if (Boolean.TRUE.equals(activeGuildRaids.get(name))) selectedRaids.add(name);
        }
        if (selectedRaids.isEmpty()) {
            log("公会副本未勾选任何具体团本，跳过");
            recordResult("guild", false, "未勾选具体团本");
            return;
        }

        if (!ensureGuildTeamListPage(ctrl, ocr)) {
            log("⚠ 未能进入公会团队副本页面，跳过公会副本");
            recordResult("guild", false, "未能进入公会副本页");
            return;
        }

        int checkedRaids = 0;
        int totalFights = 0;
        for (String raidName : selectedRaids) {
            if (!running.get()) break;
            log("公会副本：检查「" + raidName + "」...");
            setStatus("日常: 公会-" + raidName);
            boolean raidDone = false;
            int raidFights = 0;
            boolean[] triedEndable = new boolean[5];

            for (int floorStep = 0; floorStep < 6 && running.get(); floorStep++) {
                if (!ensureGuildTeamListPage(ctrl, ocr)) break;
                int[] pt = findGuildRaidAndTap(ctrl, ocr, raidName);
                if (pt == null) {
                    log("未找到或未开启公会副本: " + raidName);
                    break;
                }
                RootController.RawFrame inner = ctrl.captureScreen();
                if (!FrameAnalyzer.isHeroSelectBackButtonVisible(inner)) {
                    log("⚠ 未成功进入「" + raidName + "」内页");
                    break;
                }

                GuildFloorsInfo floorInfo = findGuildPlayableRows(inner, ocr, triedEndable);
                if (floorInfo.playableYs.isEmpty()) {
                    if (floorInfo.totalCards == 0 || floorInfo.unknown) {
                        log("⚠ 公会-" + raidName + " 层数或剩余次数未识别完整，未记录完成");
                        break;
                    }
                    log("✔ 公会-" + raidName + " 今日可攻打层已全部完成 (" + floorInfo.debug + ", 本次打 " + raidFights + " 场)");
                    tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                    Thread.sleep(850);
                    raidDone = true;
                    break;
                }

                int tapY = floorInfo.playableYs.get(0);
                int slotIdx = floorInfo.playableSlots.get(0);
                boolean endableRow = floorInfo.playableEndable.get(0);
                if (endableRow && slotIdx >= 0 && slotIdx < triedEndable.length) {
                    triedEndable[slotIdx] = true;
                }
                log("公会-" + raidName + ": 攻打" + (endableRow ? "可结束层" : "可挑战层")
                        + " (L" + (slotIdx + 1) + ", y=" + tapY + ", " + floorInfo.debug + ")");
                // 刻意点击左侧 x=220，远离右侧 x=595 的「结束副本」按钮，绝不误触团本开关
                requireUnchangedList(ctrl, inner);
                tap(ctrl, 220, tapY);
                Thread.sleep(1100);

                RootController.RawFrame afterTap = ctrl.captureScreen();
                String tapDlg = readMidDialogText(afterTap, ocr);
                if (tapDlg.contains("次数") && (tapDlg.contains("用完") || tapDlg.contains("不足") || tapDlg.contains("上限"))) {
                    dismissDialogIfPresent(ctrl, ocr, afterTap);
                    log("✔ 公会-" + raidName + " 提示次数已用完");
                    if (endableRow) {
                        Thread.sleep(600);
                        continue;
                    }
                    tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                    Thread.sleep(800);
                    raidDone = true;
                    break;
                }

                // 检查副本信息页「准备出战」：若已变灰或点击后提示次数用完，说明该层今日已打过，安全退出不卡死
                OcrHelper.OcrResultBox prepBtn = ocr.recognizeRegion(afterTap, 180, 945, 360, 95, 2, 0);
                if (prepBtn.joined.contains("准备出战")) {
                    if (!isBrownButtonEnabled(afterTap, 270, 965, 450, 1010)) {
                        log("✔ 公会-" + raidName + " L" + (slotIdx + 1) + "「准备出战」已灰（今日已打过）");
                        tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                        Thread.sleep(800);
                        continue;
                    }
                    tap(ctrl, SUMMON_ACTION_MID_BTN[0], SUMMON_ACTION_MID_BTN[1]);
                    Thread.sleep(1050);
                    RootController.RawFrame afterPrep = ctrl.captureScreen();
                    String prepDlg = readMidDialogText(afterPrep, ocr);
                    if (prepDlg.contains("次数") && (prepDlg.contains("用完") || prepDlg.contains("不足") || prepDlg.contains("上限"))) {
                        dismissDialogIfPresent(ctrl, ocr, afterPrep);
                        log("✔ 公会-" + raidName + " L" + (slotIdx + 1) + " 提示今日次数已用完");
                        Thread.sleep(500);
                        tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                        Thread.sleep(800);
                        continue;
                    }
                }

                // 进入「开始战斗」-> 循环「金币挑战」-> 战利品结算（结算后自动返回团队副本总表）
                int res = enterAndWaitBattle(ctrl, ocr, "公会-" + raidName, true);
                if (res == 1) {
                    raidFights++;
                    totalFights++;
                    triedEndable[slotIdx] = true;
                    if (floorInfo.totalCards <= 1 && floorInfo.playableYs.size() <= 1) {
                        log("✔ 公会-" + raidName + " 所有可打层已完成 (本次打 " + raidFights + " 场)");
                        raidDone = true;
                        break;
                    }
                } else {
                    log("⚠ 公会-" + raidName + " 未能进入战斗，跳过余下层");
                    break;
                }
            }
            if (raidDone) checkedRaids++;
        }

        boolean allCompleted = (checkedRaids == selectedRaids.size());
        log("=== 公会副本结束：完成 " + checkedRaids + "/" + selectedRaids.size() + " 个团本，共打 " + totalFights + " 场 ===");
        recordResult("guild", allCompleted,
                "团本v2 完成" + checkedRaids + "/" + selectedRaids.size() + " 共" + totalFights + "场");
    }

    private boolean ensureGuildTeamListPage(DeviceController ctrl, OcrHelper ocr) throws Exception {
        ensureInGame(ctrl, ocr);
        for (int attempt = 0; attempt < 6 && running.get(); attempt++) {
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                continue;
            }
            if (dismissDialogIfPresent(ctrl, ocr, f)) {
                Thread.sleep(700);
                continue;
            }
            // 若残留在战斗胜利结算页，先点击关闭结算
            OcrHelper.OcrResultBox vicChk = ocr.recognizeRegion(f, 60, 420, 500, 300, 1, 0);
            if (vicChk.joined.contains("获得金币") || vicChk.joined.contains("获得战利品")) {
                tap(ctrl, VICTORY_DISMISS_PT[0], VICTORY_DISMISS_PT[1]);
                Thread.sleep(900);
                continue;
            }
            // 若在团本内页或副本信息页，先点右上角蓝色返回退回团队副本总表
            if (FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
                tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                Thread.sleep(850);
                continue;
            }
            OcrHelper.OcrResultBox topTabs = ocr.recognizeRegion(f, 5, 145, 560, 75, 2, 0);
            if (topTabs.joined.contains("公会副本") || (topTabs.joined.contains("公会") && topTabs.joined.contains("成员"))) {
                OcrHelper.OcrResultBox subTabs = ocr.recognizeRegion(f, 5, 240, 360, 70, 2, 0);
                if (!subTabs.joined.contains("团队副本")) {
                    tap(ctrl, GUILD_DUNGEON_TAB[0], GUILD_DUNGEON_TAB[1]);
                    Thread.sleep(1100);
                    continue;
                }
                tap(ctrl, GUILD_TEAM_SUBTAB[0], GUILD_TEAM_SUBTAB[1]);
                Thread.sleep(800);
                return true;
            }
            // 回到主页第一页再点「公会」，之后循环校验确认真正进入「公会副本 -> 团队副本」
            goHome(ctrl, ocr);
            RootController.RawFrame hf = ctrl.captureScreen();
            OcrHelper.OcrResultBox guildIcon = ocr.recognizeRegion(hf, 30, 880, 180, 120, 2, 0);
            if (!guildIcon.joined.contains("公会")) {
                // 若在主页第 2 页，向右滑动回第 1 页
                ctrl.swipe(160, 760, 560, 760, 350);
                Thread.sleep(600);
                hf = ctrl.captureScreen();
                if (!ocr.recognizeRegion(hf, 30, 880, 180, 120, 2, 0).joined.contains("公会")) continue;
            }
            tap(ctrl, HOME_GUILD[0], HOME_GUILD[1]);
            Thread.sleep(1400);
        }
        return false;
    }

    private static class GuildFloorsInfo {
        final int totalCards;
        final boolean unknown;
        final List<Integer> playableYs;
        final List<Integer> playableSlots;
        final List<Boolean> playableEndable;
        final String debug;

        GuildFloorsInfo(int totalCards, boolean unknown, List<Integer> playableYs, List<Integer> playableSlots,
                        List<Boolean> playableEndable, String debug) {
            this.totalCards = totalCards;
            this.unknown = unknown;
            this.playableYs = playableYs;
            this.playableSlots = playableSlots;
            this.playableEndable = playableEndable;
            this.debug = debug;
        }
    }

    /**
     * 像素检测公会副本内页第 slot 层 (0..4, 步长 120px) 是否存在副本卡片（实测有卡 warm=184~198，无卡 warm=0）。
     */
    private boolean hasGuildFloorCard(RootController.RawFrame f, int slot) {
        int fw = f.width;
        int fh = f.height;
        byte[] px = f.rgba;
        int topY = 315 + slot * 120;
        if (topY + 95 >= fh) return false;
        int warm = 0;
        for (int y = topY + 12; y <= topY + 90; y += 6) {
            int off = y * fw * 4;
            for (int x = 70; x <= 350; x += 12) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, b = px[i + 2] & 0xFF;
                if (r > 105 && (r - b) > 28) warm++;
            }
        }
        return warm >= 60;
    }

    /**
     * 逐层精准扫描公会副本内页（每层独立裁剪小区域 + 白色字提取 mode=2 优先，再以原彩 mode=0 兜底），
     * 使用合并后的 joined 文本并修正 :I/:l/:| -> :1，彻底消除大区域扫描丢行和漏打上/下层问题。
     */
    private GuildFloorsInfo findGuildPlayableRows(RootController.RawFrame f, OcrHelper ocr,
                                                  boolean[] triedEndable) throws Exception {
        List<Integer> ys = new ArrayList<>();
        List<Integer> slots = new ArrayList<>();
        List<Boolean> endables = new ArrayList<>();
        StringBuilder dbg = new StringBuilder();
        int totalCards = 0;
        boolean unknown = false;
        for (int slot = 0; slot < 5; slot++) {
            if (!hasGuildFloorCard(f, slot)) break;
            totalCards++;
            int topY = 315 + slot * 120;
            int centerY = topY + 55;
            // 先用 mode=2（白字高对比度提取）识别「剩余进攻次数:X」，再用 mode=0（原彩）兜底
            OcrHelper.OcrResultBox b2 = ocr.recognizeRegion(f, 415, topY + 46, 280, 64, 2, 2);
            int rem = parseGuildRemainCount(b2.joined);
            String rawUsed = b2.joined;
            if (rem < 0) {
                OcrHelper.OcrResultBox b0 = ocr.recognizeRegion(f, 415, topY + 46, 280, 64, 2, 0);
                rem = parseGuildRemainCount(b0.joined);
                if (!b0.joined.isEmpty()) rawUsed = b0.joined;
            }
            if (dbg.length() > 0) dbg.append(',');
            dbg.append("L").append(slot + 1).append('=').append(rem);
            if (rem > 0) {
                ys.add(centerY);
                slots.add(slot);
                endables.add(false);
            } else if (rem == -1) {
                OcrHelper.OcrResultBox leftSt = ocr.recognizeRegion(f, 45, topY, 190, 58, 2, 0);
                boolean isEndable = leftSt.joined.contains("可结束") || leftSt.joined.contains("结束")
                        || rawUsed.contains("结束副本");
                if (isEndable) {
                    dbg.append("(可结束)");
                    if (triedEndable == null || slot >= triedEndable.length || !triedEndable[slot]) {
                        ys.add(centerY);
                        slots.add(slot);
                        endables.add(true);
                    }
                } else if (!leftSt.joined.contains("未开启")
                        && (rawUsed.contains("次数") || rawUsed.contains("剩余"))
                        && !rawUsed.endsWith("0") && !rawUsed.contains(":0")) {
                    ys.add(centerY);
                    slots.add(slot);
                    endables.add(false);
                } else if (!leftSt.joined.contains("未开启") && !rawUsed.endsWith("0")
                        && !rawUsed.contains(":0") && (triedEndable == null || !triedEndable[slot])) {
                    unknown = true;
                }
            }
        }
        return new GuildFloorsInfo(totalCards, unknown, ys, slots, endables, dbg.length() > 0 ? dbg.toString() : "0层");
    }

    static int parseGuildRemainCount(String text) {
        if (text == null || text.isEmpty()) return -1;
        String norm = OcrHelper.normalize(text)
                .replaceAll("[:;][Il|i](?=[^0-9]|$)", ":1")
                .replaceAll("次数[Il|i](?=[^0-9]|$)", "次数:1")
                .replaceAll("[:;][oO](?=[^0-9]|$)", ":0");
        return parseRemainCount(norm);
    }

    // 标准画布下，英雄(黑) 右侧 I/II/III 的每根竖笔约宽 5 px，中心间距为 9~10 px。
    static boolean hasBlackThreeBars(RootController.RawFrame f, int cy) {
        if (!FrameAnalyzer.isReferenceFrame(f) || cy < MIN_LIST_Y || cy > 1020) return false;
        int strokes = 0;
        int width = 0;
        for (int x = 219; x <= 256; x++) {
            int ink = 0;
            for (int y = cy - 10; y <= cy + 10; y++) {
                int pos = (y * f.width + x) * 4;
                if ((f.rgba[pos] & 255) < 50 && (f.rgba[pos + 1] & 255) < 50
                        && (f.rgba[pos + 2] & 255) < 50) ink++;
            }
            if (ink >= 17) {
                width++;
            } else if (width > 0) {
                if (width < 3 || width > 7 || Math.abs(x - width / 2 - (225 + 9 * strokes)) > 3) return false;
                strokes++;
                width = 0;
            }
        }
        return strokes == 3 && width == 0;
    }

    static boolean matchesDifficulty(String lineLower, String diffLower) {
        if (diffLower == null || diffLower.isEmpty()) return true;
        if ("困难".equals(diffLower)) {
            if (lineLower.contains("简单") || lineLower.contains("简")) return false;
            return lineLower.contains("困难") || lineLower.contains("困") || lineLower.contains("国难")
                    || lineLower.contains("团难") || lineLower.contains("因难") || lineLower.contains("回难")
                    || lineLower.contains("因准") || lineLower.contains("国准") || lineLower.contains("团准");
        }
        if ("简单".equals(diffLower)) {
            if (lineLower.contains("困难") || lineLower.contains("困")) return false;
            return lineLower.contains("简单") || lineLower.contains("简") || lineLower.contains("筒单");
        }
        if ("黑三".equals(diffLower)) {
            return PAT_BLACK_III.matcher(OcrHelper.normalize(lineLower).toLowerCase(Locale.ROOT)).find();
        }
        return lineLower.contains(diffLower);
    }

    private int[] findGuildRaidAndTap(DeviceController ctrl, OcrHelper ocr, String raidName) throws Exception {
        // 先在当前屏找，找不到再回顶部用零惯性拖拽扫描 12 个团本
        String key = raidName.replace("（", "(").replace("）", ")").toLowerCase(Locale.ROOT);
        String keyNoParen = key.replace("(", "").replace(")", "");
        RootController.RawFrame initial = stableListFrame(ctrl);
        int curHit = matchGuildRaidInFrame(initial, ocr, key, keyNoParen, MAX_LIST_Y);
        if (curHit == -2) return null;
        if (curHit > 0) {
            log("进入公会副本「" + raidName + "」(y=" + curHit + ")");
            return tapActivityAndVerifyEntered(ctrl, initial, curHit) ? new int[]{320, curHit} : null;
        }

        for (int i = 0; i < 4 && running.get(); i++) {
            ctrl.swipe(360, 400, 360, 960, 260);
            Thread.sleep(320);
        }
        int same = 0;
        RootController.RawFrame f = stableListFrame(ctrl);
        for (int page = 0; page < 12 && running.get(); page++) {
            int hitY = matchGuildRaidInFrame(f, ocr, key, keyNoParen, same >= 1 ? 1095 : MAX_LIST_Y);
            if (hitY == -2) return null;
            if (hitY <= 0 && same >= 1 && key.contains("虚空要塞")) {
                // 最底行被遮挡时，须同时确认滚动已到底和鱼人神殿锚点。
                int murlocY = matchGuildRaidInFrame(f, ocr, "鱼人神殿", "鱼人神殿", 1020);
                if (murlocY > 820) {
                    hitY = Math.min(1045, murlocY + 102);
                    log("通过鱼人神殿锚点定位「虚空要塞」(y=" + hitY + ")");
                }
            }
            if (hitY > 0) {
                log("进入公会副本「" + raidName + "」(y=" + hitY + ")");
                return tapActivityAndVerifyEntered(ctrl, f, hitY) ? new int[]{320, hitY} : null;
            }
            if (same >= 2) break;
            ctrl.heldDrag(360, 840, 360, 520, 550, 180);
            RootController.RawFrame next = stableListFrame(ctrl);
            same = sameListLayout(f, next) ? same + 1 : 0;
            f = next;
        }
        return null;
    }

    private int matchGuildRaidInFrame(RootController.RawFrame f, OcrHelper ocr,
                                      String key, String keyNoParen, int maxY) throws Exception {
        int[][] passes = {{1, 0}, {2, 0}, {2, 2}};
        for (int[] p : passes) {
            int scale = p[0], mode = p[1];
            int pad = (mode == 0) ? 0 : 20;
            OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, 40, 310, 490, 815, scale, mode);
            if (box.rawText == null) continue;
            for (Text.TextBlock block : box.rawText.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    String t = OcrHelper.normalize(line.getText()).replace("（", "(").replace("）", ")").toLowerCase(Locale.ROOT);
                    String tNoParen = t.replace("(", "").replace(")", "");
                    boolean matched = t.contains(key) || tNoParen.contains(keyNoParen);
                    if (!matched && key.contains("深渊领主")) {
                        matched = t.contains("深渊领主") || t.contains("深渊领") || t.contains("领主巢") || t.contains("领主巣");
                    }
                    if (matched && line.getBoundingBox() != null) {
                        int cy = 310 + (line.getBoundingBox().centerY() - pad) / scale;
                        if (cy < 320 || cy > maxY) continue;
                        OcrHelper.OcrResultBox st = ocr.recognizeRegion(f, 45, Math.max(305, cy - 60), 180, 60, 2, 0);
                        if (st.joined.contains("未开启")) return -2;
                        return cy;
                    }
                }
            }
        }
        return -1;
    }

    // ==================== 通用战斗进入、X9倍速/跳过、公会金币续战与结算等待 ====================
    private int enterAndWaitBattle(DeviceController ctrl, OcrHelper ocr, String tag) throws Exception {
        return enterAndWaitBattle(ctrl, ocr, tag, false);
    }

    private int enterAndWaitBattle(DeviceController ctrl, OcrHelper ocr, String tag, boolean isGuildRaid) throws Exception {
        boolean battleEntered = false;
        for (int prep = 0; prep < 8 && running.get(); prep++) {
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                return 0;
            }
            // 公会副本 / 首领副本信息页先点「准备出战」
            OcrHelper.OcrResultBox prepBtn = ocr.recognizeRegion(f, 180, 945, 360, 95, 2, 0);
            if (prepBtn.joined.contains("准备出战")) {
                tap(ctrl, SUMMON_ACTION_MID_BTN[0], SUMMON_ACTION_MID_BTN[1]);
                Thread.sleep(1100);
                continue;
            }
            OcrHelper.OcrResultBox topLeft = ocr.recognizeRegion(f, 5, 150, 180, 60, 2, 0);
            OcrHelper.OcrResultBox topRight = ocr.recognizeRegion(f, 560, 150, 155, 65, 2, 0);
            if (topLeft.joined.contains("选择好友") || topRight.joined.contains("跳过")) {
                tap(ctrl, skipFriend ? FRIEND_SKIP_BTN[0] : FRIEND_FIRST_ROW[0],
                        skipFriend ? FRIEND_SKIP_BTN[1] : FRIEND_FIRST_ROW[1]);
                Thread.sleep(1000);
                continue;
            }
            OcrHelper.OcrResultBox startBtn = ocr.recognizeRegion(f, 200, 975, 320, 90, 2, 0);
            if (startBtn.joined.contains("开始战斗") || startBtn.joined.contains("进入战斗")) {
                tap(ctrl, START_BATTLE_BTN[0], START_BATTLE_BTN[1]);
                Thread.sleep(1600);
                battleEntered = true;
                break;
            }
            if (isInBattleScreen(f, ocr)) {
                battleEntered = true;
                break;
            }
            Thread.sleep(500);
        }
        if (!battleEntered) return 0;

        long battleStart = SystemClock.elapsedRealtime();
        long absoluteStart = battleStart;
        boolean seenBattleScene = false;
        boolean skipSent = false;
        int speedCheckTicks = 0;
        int goldRetries = 0;
        boolean goldPending = false;
        WaveGate waves = new WaveGate();
        while (running.get() && SystemClock.elapsedRealtime() - battleStart < 180_000L
                && SystemClock.elapsedRealtime() - absoluteStart < 600_000L) {
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                return 0;
            }

            // 30 回合结束弹窗包含「符石挑战 / 金币挑战 / 取消」，仅允许点击已复核的中间金币按钮。
            OcrHelper.OcrResultBox retryDlg = ocr.recognizeRegion(f, 110, 225, 500, 430, 2, 0);
            if (retryDlg.joined.contains("挑战次数尚未用尽")) {
                seenBattleScene = true;
                tap(ctrl, SUMMON_DLG_CANCEL_BTN[0], SUMMON_DLG_CANCEL_BTN[1]);
                Thread.sleep(700);
                continue;
            }
            if (retryDlg.joined.contains("继续挑战") || retryDlg.joined.contains("金币挑战")) {
                seenBattleScene = true;
                if (goldPending) throw new IllegalStateException("金币挑战结果未确认，未重复续战");
                int retryRem = parseRemainCount(retryDlg.joined);
                String goldLabel = ocr.recognizeRegion(f, 267, 492, 185, 85, 2, 0).joined;
                if (!goldLabel.contains("金币挑战")) {
                    goldLabel += ocr.recognizeRegion(f, 267, 492, 185, 85, 2, 2).joined;
                }
                if (canGoldRetry(isGuildRaid, goldLabel, retryRem, isBrownButtonEnabled(f, 300, 515, 420, 555), goldRetries)) {
                    goldPending = true;
                    goldRetries++;
                    log(tag + ": 点击「金币挑战」续战 #" + goldRetries + (retryRem > 0 ? " (剩余:" + retryRem + ")" : ""));
                    tap(ctrl, GUILD_GOLD_RETRY_BTN[0], GUILD_GOLD_RETRY_BTN[1]);
                    battleStart = SystemClock.elapsedRealtime();
                    Thread.sleep(1500);
                    continue;
                } else {
                    log(tag + ": 未确认可用的金币挑战，点击「取消」结算");
                    tap(ctrl, GUILD_RETRY_CANCEL_BTN[0], GUILD_RETRY_CANCEL_BTN[1]);
                    Thread.sleep(1200);
                    continue;
                }
            }

            if (goldPending && isInBattleScreen(f, ocr)) goldPending = false;

            // 必须出现中央双斧。标题早于按钮出现，且同一波的标点和字形可能变化。
            String waveText = null;
            if (hasWaveButton(f)) waveText = detectWaveBattlePrompt(f, ocr);
            else waves.buttonGone();
            if (waves.canStart(waveText)) {
                seenBattleScene = true;
                // 若当前倍速低于 X9/X12，先校准高倍速再开打
                if (autoSpeed4 && speedCheckTicks < 8 && FrameAnalyzer.hasBattleSpeedButton(f)
                        && !FrameAnalyzer.isBattleSpeedHigh(f)) {
                    calibrateBattleSpeed(ctrl);
                    speedCheckTicks = 8;
                }
                // X9/X12 可能已自动开战，复核相同波次后用最新帧再检查一次按钮。
                checkGameDay();
                if (waveText.equals(detectWaveBattlePrompt(ctrl.captureScreen(), ocr))
                        && hasWaveButton(ctrl.captureScreen())) {
                    tap(ctrl, GUILD_WAVE_FIGHT_BTN[0], GUILD_WAVE_FIGHT_BTN[1]);
                    waves.started(waveText);
                    log(tag + ": 多波次推进(" + waveText + ")，点击中央「战斗」");
                    battleStart = SystemClock.elapsedRealtime();
                    // 不固定等待 1.5 秒，避免错过高倍速下两波之间的按钮消失帧。
                    for (int i = 0; i < 5; i++) {
                        Thread.sleep(200);
                        checkGameDay();
                        if (!hasWaveButton(ctrl.captureScreen())) {
                            waves.buttonGone();
                            break;
                        }
                    }
                }
                continue;
            }

            // 检查是否到达结算页：使用 scale=2 读取中间清晰白字「获得金币/获得经验/获得声望/等级/获得战利品」+ 顶部金字「战斗胜利」+ 右下「再次挑战」
            OcrHelper.OcrResultBox statsBox = ocr.recognizeRegion(f, 60, 420, 500, 300, 2, 0);
            OcrHelper.OcrResultBox titleBox = ocr.recognizeRegion(f, 160, 145, 400, 120, 1, 0);
            OcrHelper.OcrResultBox retryBtn = ocr.recognizeRegion(f, 500, 1170, 210, 90, 1, 0);
            String combined = statsBox.joined + "|" + titleBox.joined + "|" + retryBtn.joined;

            boolean isVictory = combined.contains("获得金币") || combined.contains("获得金")
                    || combined.contains("获得经验") || combined.contains("获得声望")
                    || combined.contains("获得战利品") || combined.contains("战利品")
                    || combined.contains("战斗胜利") || combined.contains("再次挑战")
                    || combined.contains("胜利")
                    || (statsBox.joined.contains("等级") && (statsBox.joined.contains("金币") || statsBox.joined.contains("200")));
            if (!isVictory) {
                // 兜底：公会结算等场景可能无「获得经验/再次挑战」，用 mode=1 提取顶部橙金艺术字「战斗胜利」
                OcrHelper.OcrResultBox titleGold = ocr.recognizeRegion(f, 160, 145, 400, 120, 2, 1);
                if (titleGold.joined.contains("战斗胜利") || titleGold.joined.contains("胜利")) {
                    isVictory = true;
                }
            }
            if (isVictory && !combined.contains("失败") && !combined.contains("提升战力")) {
                log("✔ " + tag + (isGuildRaid ? " 本层结算完成" : " 战斗胜利"));
                Thread.sleep(900);
                for (int d = 0; d < 6 && running.get(); d++) {
                    tap(ctrl, VICTORY_DISMISS_PT[0], VICTORY_DISMISS_PT[1]);
                    Thread.sleep(950);
                    RootController.RawFrame after = ctrl.captureScreen();
                    OcrHelper.OcrResultBox sChk = ocr.recognizeRegion(after, 60, 420, 500, 300, 2, 0);
                    OcrHelper.OcrResultBox tChk = ocr.recognizeRegion(after, 160, 145, 400, 120, 1, 0);
                    OcrHelper.OcrResultBox navChk = ocr.recognizeRegion(after, 10, 1230, 115, 48, 2, 2);
                    boolean stillVic = sChk.joined.contains("获得金币") || sChk.joined.contains("获得金")
                            || sChk.joined.contains("获得经验") || sChk.joined.contains("获得声望")
                            || sChk.joined.contains("获得战利品") || sChk.joined.contains("战利品")
                            || tChk.joined.contains("战斗胜利") || tChk.joined.contains("战斗失败");
                    if (!stillVic && (navChk.joined.contains("主页") || FrameAnalyzer.isHeroSelectBackButtonVisible(after))) {
                        break;
                    }
                }
                return 1;
            }
            if (combined.contains("战斗失败") || combined.contains("失败") || combined.contains("提升战力")) {
                boolean treatAsDone = isGuildRaid;
                log((treatAsDone ? "✔ " : "✘ ") + tag + (treatAsDone ? " 本场攻打结束" : " 战斗失败"));
                Thread.sleep(900);
                for (int d = 0; d < 4 && running.get(); d++) {
                    tap(ctrl, VICTORY_DISMISS_PT[0], VICTORY_DISMISS_PT[1]);
                    Thread.sleep(950);
                    RootController.RawFrame after = ctrl.captureScreen();
                    OcrHelper.OcrResultBox navChk = ocr.recognizeRegion(after, 10, 1230, 115, 48, 2, 2);
                    if (navChk.joined.contains("主页") || FrameAnalyzer.isHeroSelectBackButtonVisible(after)) break;
                }
                return treatAsDone ? 1 : -1;
            }
            if (!seenBattleScene && (isInBattleScreen(f, ocr) || FrameAnalyzer.hasBattleSpeedButton(f))) {
                seenBattleScene = true;
            }
            OcrHelper.OcrResultBox navHome = ocr.recognizeRegion(f, 10, 1230, 115, 48, 2, 2);
            if (navHome.joined.contains("主页")) {
                if (seenBattleScene) return 1;
                if (SystemClock.elapsedRealtime() - battleStart >= 6000L) return 0;
                // 刚点完「开始战斗」加载战斗场景前底栏「主页」尚未消失，绝不能误判战斗已结束！
                OcrHelper.OcrResultBox stillStart = ocr.recognizeRegion(f, 200, 975, 320, 90, 2, 0);
                if (stillStart.joined.contains("开始战斗") || stillStart.joined.contains("进入战斗")) {
                    tap(ctrl, START_BATTLE_BTN[0], START_BATTLE_BTN[1]);
                }
                Thread.sleep(900);
                continue;
            }

            // 一场战斗最多发出一次跳过手势。按钮可能在动画和结算期间继续显示。
            if (battleSkipAvailable(f, skipSent)) {
                OcrHelper.OcrResultBox roundChk = ocr.recognizeRegion(f, 520, 5, 195, 65, 2, 0);
                if (roundChk.joined.contains("回合")) {
                    OcrHelper.OcrResultBox skipBtnBox = ocr.recognizeRegion(f, 570, 1210, 145, 58, 1, 0);
                    if ("跳过".equals(skipBtnBox.joined) && battleSkipAvailable(ctrl.captureScreen(), skipSent)) {
                        log("战斗加速：检测到可用「跳过」按钮，直接跳过战斗");
                        skipSent = true;
                        tap(ctrl, BATTLE_SKIP_BTN[0], BATTLE_SKIP_BTN[1]);
                        Thread.sleep(1200);
                        continue;
                    }
                }
            }

            // 战斗中基于像素精准检测左下角倍速图标，未达 X9/X12 时连续切换至高倍速
            if (autoSpeed4 && speedCheckTicks < 8 && FrameAnalyzer.hasBattleSpeedButton(f)) {
                if (!FrameAnalyzer.isBattleSpeedHigh(f)) {
                    calibrateBattleSpeed(ctrl);
                }
                speedCheckTicks = 8; // 本场已校准至高倍速
            }
            Thread.sleep(1000);
        }
        checkRunning();
        throw new IllegalStateException(tag + " 战斗等待超时，停止后续操作");
    }

    static boolean battleSkipAvailable(RootController.RawFrame frame, boolean sent) {
        if (sent || !FrameAnalyzer.isReferenceFrame(frame)) return false;
        // 灰底禁用时文字仍为亮黄，会拉高整块 R-B 均值。只计棕色底纹，排除黄字。
        int brown = 0, total = 0;
        for (int y = 1222; y <= 1252; y += 2) {
            for (int x = 588; x <= 696; x += 2) {
                int p = (y * frame.width + x) * 4;
                int r = frame.rgba[p] & 255;
                int g = frame.rgba[p + 1] & 255;
                int b = frame.rgba[p + 2] & 255;
                if (r - b > 50 && r - g > 20) brown++;
                total++;
            }
        }
        return brown * 3 >= total;
    }

    static boolean canGoldRetry(boolean guildRaid, String centerLabel, int remaining, boolean enabled, int retries) {
        return guildRaid && remaining > 0 && enabled && retries < 12 && centerLabel.contains("金币挑战")
                && !centerLabel.contains("符石");
    }

    private void calibrateBattleSpeed(DeviceController ctrl) throws Exception {
        log("战斗加速：切换高倍速 X9/X12...");
        for (int sTap = 0; sTap < 6 && running.get(); sTap++) {
            tap(ctrl, BATTLE_SPEED_BTN[0], BATTLE_SPEED_BTN[1]);
            Thread.sleep(380);
            RootController.RawFrame sf = ctrl.captureScreen();
            if (!FrameAnalyzer.hasBattleSpeedButton(sf) || FrameAnalyzer.isBattleSpeedHigh(sf)) {
                break;
            }
        }
    }

    static final class WaveGate {
        private int lastIndex;
        private int total;
        private boolean waitingForClear;

        boolean canStart(String ratio) {
            if (waitingForClear || ratio == null) return false;
            Matcher m = PAT_WAVE_RATIO.matcher(ratio);
            if (!m.matches()) return false;
            int index = Integer.parseInt(m.group(1));
            int count = Integer.parseInt(m.group(2));
            return index <= count && index > lastIndex && (total == 0 || count == total);
        }

        void started(String ratio) {
            int slash = ratio.indexOf('/');
            lastIndex = Integer.parseInt(ratio.substring(0, slash));
            total = Integer.parseInt(ratio.substring(slash + 1));
            waitingForClear = true;
        }

        void buttonGone() {
            waitingForClear = false;
        }
    }

    static String waveRatio(String label) {
        String text = OcrHelper.normalize(label).replace('／', '/');
        if (text.contains("回") || text.contains("合")) return null;
        Matcher m = PAT_WAVE_RATIO.matcher(text);
        if (!m.find() || Integer.parseInt(m.group(1)) > Integer.parseInt(m.group(2))) return null;
        String ratio = m.group();
        return m.find() ? null : ratio;
    }

    static boolean hasWaveButton(RootController.RawFrame frame) {
        if (!FrameAnalyzer.isReferenceFrame(frame) || FrameAnalyzer.isNetworkErrorDialog(frame)) return false;
        // 720×1280 参考画布。左右两边均须出现银色斧刃、红色光晕和下方金色字。
        // 真机有按钮时两侧分别约 330、310、410 个样本，空场和卡片入场时至少一项接近零。
        for (int left : new int[]{270, 362}) {
            int silver = 0, red = 0, gold = 0;
            for (int y = 501; y <= 659; y += 2) {
                for (int x = left; x < left + 88; x += 2) {
                    int p = (y * frame.width + x) * 4;
                    int r = frame.rgba[p] & 255;
                    int g = frame.rgba[p + 1] & 255;
                    int b = frame.rgba[p + 2] & 255;
                    if (y <= 587) {
                        if (r > 128 && b > 105 && Math.abs(r - b) <= 42 && Math.abs(g - r) <= 34) silver++;
                        if (r > 145 && r - g > 90 && b < 75) red++;
                    } else if (r > 195 && g > 90 && b < 86 && g - b > 55) {
                        gold++;
                    }
                }
            }
            if (silver < 150 || red < 130 || gold < 190) return false;
        }
        return true;
    }

    static String detectWaveBattlePrompt(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        if (!hasWaveButton(f)) return null;
        for (int mode : new int[]{0, 2}) {
            String title = ocr.recognizeRegion(f, 470, 5, 248, 68, 2, mode).joined;
            if (title.contains("回") || title.contains("合")) return null;
            String ratio = waveRatio(title);
            if (ratio == null) continue;
            if (title.contains("当前战") || title.contains("战斗:") || title.contains("斗:")) return ratio;
            if (!ratio.endsWith("/30") && FrameAnalyzer.hasBattleSpeedButton(f)) {
                String bottom = ocr.recognizeRegion(f, 380, 1200, 330, 75, 2, 0).joined;
                if (bottom.contains("免战") || bottom.contains("普通")) return ratio;
            }
        }
        return null;
    }

    private boolean isInBattleScreen(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        OcrHelper.OcrResultBox roundBox = ocr.recognizeRegion(f, 470, 5, 248, 68, 2, 0);
        if (roundBox.joined.contains("回合") || roundBox.joined.contains("当前战")) return true;
        OcrHelper.OcrResultBox botRight = ocr.recognizeRegion(f, 380, 1200, 330, 75, 2, 0);
        return botRight.joined.contains("免战") || botRight.joined.contains("普通");
    }

    // ==================== 辅助扫描 & 颜色校验 ====================
    private int[] findSweepableRow(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        OcrHelper.OcrResultBox sweepCols = ocr.recognizeRegion(f, 360, 220, 175, 820, 2, 0);
        if (sweepCols.rawText == null) return null;
        List<int[]> sweepBtns = new ArrayList<>();
        for (Text.TextBlock block : sweepCols.rawText.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (OcrHelper.normalize(line.getText()).contains("扫荡") && line.getBoundingBox() != null) {
                    Rect r = line.getBoundingBox();
                    sweepBtns.add(new int[]{360 + r.centerX() / 2, 220 + r.centerY() / 2});
                }
            }
        }
        Collections.sort(sweepBtns, (a, b) -> Integer.compare(a[1], b[1]));
        for (int[] btn : sweepBtns) {
            OcrHelper.OcrResultBox rowTxt = ocr.recognizeRegion(f, 35, Math.max(210, btn[1] - 85), 330, 130, 2, 0);
            if (parseRemainCount(rowTxt.joined) != 0) return btn;
        }
        return null;
    }

    private int[] findPlayableStageRow(RootController.RawFrame f, OcrHelper ocr, boolean fourBeasts) throws Exception {
        OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, 35, 225, 480, 815, 2, 0);
        if (box.rawText == null) return null;

        // 优先方案 1：直接匹配各关卡卡片上的白字「今日剩余N次 / 剩余N次」（最稳定，完全不受绿色「开启中」被误识为「那自中」影响！）
        List<int[]> remainCards = new ArrayList<>();
        for (Text.TextBlock block : box.rawText.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (line.getBoundingBox() == null) continue;
                String t = OcrHelper.normalize(line.getText())
                        .replaceAll("剩余[:：]?[Il|i]次", "剩余1次")
                        .replaceAll("剩余[:：]?[oO]次", "剩余0次");
                int rem = parseRemainCount(t);
                int cy = 225 + line.getBoundingBox().centerY() / 2;
                if (cy < 235 || cy > 1020) continue;
                if (rem >= 0 && (t.contains("剩余") || t.contains("今日"))) {
                    remainCards.add(new int[]{cy, rem});
                } else if (rem == -1 && (t.contains("今日剩余") || t.contains("剩余")) && !t.contains("0")) {
                    // OCR 偶发漏掉数字 1（如「今日剩余次」）：校验卡片背景是否为亮棕色（未耗尽，耗尽卡为灰色）
                    if (isBrownButtonEnabled(f, 360, Math.max(225, cy - 60), 580, Math.max(245, cy - 15))) {
                        remainCards.add(new int[]{cy, 1});
                    }
                }
            }
        }
        if (!remainCards.isEmpty()) {
            Collections.sort(remainCards, (a, b) -> Integer.compare(a[0], b[0]));
            for (int[] c : remainCards) {
                if (c[1] > 0) {
                    // 「今日剩余N次」在卡片偏底部，往上偏移 35px 正中卡片中心
                    return new int[]{320, Math.max(255, c[0] - 35)};
                }
            }
            // 四圣兽 I..IV 需全数确认，不能因其中一张卡片的剩余次数字样漏识而提前结束。
            if (!fourBeasts || remainCards.size() >= 4) return STAGE_EXHAUSTED;
        }

        // 方案 2（无单卡剩余次数的副本，如符文能量1/2、世界BOSS）：识别「开启中」及其常见 OCR 变体，或关卡标题关键字
        List<Integer> openYs = new ArrayList<>();
        List<Integer> titleYs = new ArrayList<>();
        for (Text.TextBlock block : box.rawText.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (line.getBoundingBox() == null) continue;
                String t = OcrHelper.normalize(line.getText());
                if (t.contains("木桩") || t.contains("木柱") || t.contains("本桩")) continue;
                int cy = 225 + line.getBoundingBox().centerY() / 2;
                if (t.contains("未开启") || t.contains("已关闭")) continue;
                if (t.contains("开启中") || t.equals("开启") || t.contains("那自中") || t.contains("买自中") || t.contains("开自中")) {
                    openYs.add(cy);
                } else if (t.contains("符文能量") || t.contains("能量1") || t.contains("能量2")
                        || t.contains("年兽") || t.contains("光明游侠") || t.contains("节日祝福")
                        || t.contains("四圣兽") || t.contains("无尽") || t.contains("佣兵")
                        || t.contains("世界") || t.contains("蓝龙") || t.contains("红龙") || t.contains("黑龙")) {
                    if (cy >= 240 && cy <= 980) titleYs.add(cy);
                }
            }
        }
        Collections.sort(openYs);
        for (int oy : openYs) {
            OcrHelper.OcrResultBox rowTxt = ocr.recognizeRegion(f, 35, Math.max(215, oy - 10), 640, 130, 2, 0);
            int rem = parseRemainCount(rowTxt.joined);
            if (rem == 0 || rowTxt.joined.contains("未开启")) continue;
            return new int[]{320, Math.min(1010, oy + 45)};
        }
        Collections.sort(titleYs);
        for (int ty : titleYs) {
            OcrHelper.OcrResultBox rowTxt = ocr.recognizeRegion(f, 35, Math.max(215, ty - 55), 640, 125, 2, 0);
            int rem = parseRemainCount(rowTxt.joined);
            if (rem == 0 || rowTxt.joined.contains("未开启")) continue;
            return new int[]{320, Math.min(1010, ty)};
        }
        return null;
    }

    /**
     * 通过召唤之门首领立绘底部边框像素精准判定是否已是橙色品质（实测紫框 orange=0，橙框 orange=104）。
     */
    private boolean isSummonBossOrange(RootController.RawFrame f) {
        int fw = f.width;
        byte[] px = f.rgba;
        int orangeCnt = 0;
        for (int y = 658; y <= 678; y += 2) {
            int off = y * fw * 4;
            for (int x = 85; x <= 265; x += 3) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                if (r > 190 && g > 80 && g < 195 && b < 65) orangeCnt++;
            }
        }
        return orangeCnt >= 35;
    }

    private boolean isBrownButtonEnabled(RootController.RawFrame f, int x0, int y0, int x1, int y1) {
        int fw = f.width;
        byte[] px = f.rgba;
        long rSum = 0, bSum = 0;
        int n = 0;
        for (int y = y0; y <= y1; y += 2) {
            int off = y * fw * 4;
            for (int x = x0; x <= x1; x += 2) {
                int i = off + x * 4;
                rSum += (px[i] & 0xFF);
                bSum += (px[i + 2] & 0xFF);
                n++;
            }
        }
        if (n == 0) return false;
        return ((rSum / n) - (bSum / n)) >= 35;
    }

    // -1 未能确认，0 关闭，1 绿色对勾，2 白色锁。锁定时点选可能引发解锁提示。
    static int checkboxState(RootController.RawFrame f, int[] point) {
        if (!FrameAnalyzer.isReferenceFrame(f)) return -1;
        int cx = point[0], cy = point[1];
        if (cx < 14 || cy < 14 || cx + 14 >= f.width || cy + 14 >= f.height) return -1;
        int fw = f.width;
        byte[] px = f.rgba;
        int greenCnt = 0;
        int whiteCnt = 0;
        int visible = 0;
        for (int y = cy - 14; y <= cy + 14; y += 2) {
            int off = y * fw * 4;
            for (int x = cx - 14; x <= cx + 14; x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                if (r > 40 || g > 40 || b > 40) visible++;
                if (g > 150 && g - r > 40 && g - b > 40) greenCnt++;
                if (r > 150 && g > 150 && b > 150) whiteCnt++;
            }
        }
        if (greenCnt >= 10) return 1;
        if (greenCnt > 0 || visible < 100) return -1;
        if (whiteCnt >= 25 && whiteCnt <= 90) return 2;
        return whiteCnt <= 5 ? 0 : -1;
    }

    // 只比较列表内左侧标题和卡片边框，排除顶部悬浮窗、倒计时及底部战斗动画。
    static boolean sameListLayout(RootController.RawFrame a, RootController.RawFrame b) {
        return FrameAnalyzer.isReferenceFrame(a) && FrameAnalyzer.isReferenceFrame(b)
                && FrameAnalyzer.regionDiffRatio(a, b, 45, 250, 380, 800) <= 0.01;
    }

    private RootController.RawFrame stableListFrame(DeviceController ctrl) throws Exception {
        RootController.RawFrame previous = ctrl.captureScreen();
        int stable = 0;
        // 部分设备连续滑动超过 2.4 秒。只延长等待，不改变判稳阈值。
        for (int i = 0; i < 40; i++) {
            checkRunning();
            Thread.sleep(160);
            RootController.RawFrame current = ctrl.captureScreen();
            stable = sameListLayout(previous, current) ? stable + 1 : 0;
            if (stable >= 2) return current;
            previous = current;
        }
        throw new IllegalStateException("列表仍在滚动，已停止以免点错关卡");
    }

    private void requireUnchangedList(DeviceController ctrl, RootController.RawFrame matched) throws Exception {
        checkGameDay();
        if (!sameListLayout(matched, ctrl.captureScreen())) {
            throw new IllegalStateException("识别后列表位置变化，已停止以免点错关卡");
        }
    }

    private boolean findAndEnterActivity(DeviceController ctrl, OcrHelper ocr, String... keywords) throws Exception {
        // 先严格确认在「副本 -> 活动」列表页（绝不误点主页顶栏「活动」礼盒）；先扫当前屏，未命中再回顶部做零惯性逐段扫描
        if (!ensureActivityListPage(ctrl, ocr)) {
            return false;
        }
        RootController.RawFrame f = stableListFrame(ctrl);
        int hitY = matchActivityInFrame(f, ocr, MAX_LIST_Y, keywords);
        if (hitY == -2) return false;
        if (hitY > 0) return tapActivityAndVerifyEntered(ctrl, f, hitY);

        // 快速复位到列表顶部，只有停止滚动后才识别坐标。
        for (int i = 0; i < 6 && running.get(); i++) {
            OcrHelper.OcrResultBox probe = ocr.recognizeRegion(f, 40, 225, 420, 320, 1, 0);
            if (probe.joined.contains("召唤") || probe.joined.contains("稀有材料")
                    || (probe.joined.contains("十字军") && probe.joined.contains("宠物秘境"))) break;
            ctrl.swipe(360, 350, 360, 960, 300);
            Thread.sleep(600);
            RootController.RawFrame next = stableListFrame(ctrl);
            boolean top = sameListLayout(f, next);
            f = next;
            if (top) break;
        }
        int same = 0;
        for (int page = 0; page < 24 && running.get(); page++) {
            // 只有到达底部且无法继续移动时才允许匹配最底几行。
            hitY = matchActivityInFrame(f, ocr, same >= 1 ? 1035 : MAX_LIST_Y, keywords);
            if (hitY == -2) return false;
            if (hitY < 0 && page == 0 && "召唤之门".equals(keywords[0])) {
                int crusadeY = matchActivityInFrame(f, ocr, 540, "十字军试炼", "十字军");
                if (crusadeY >= 380) hitY = Math.max(270, crusadeY - 142);
            }
            if (hitY > 0) return tapActivityAndVerifyEntered(ctrl, f, hitY);
            if (same >= 2) break;
            ctrl.heldDrag(360, 840, 360, 500, 550, 180);
            RootController.RawFrame next = stableListFrame(ctrl);
            same = sameListLayout(f, next) ? same + 1 : 0;
            f = next;
        }
        log("未找到活动「" + keywords[0] + "」");
        return false;
    }

    private boolean tapActivityAndVerifyEntered(DeviceController ctrl, RootController.RawFrame matched, int hitY)
            throws Exception {
        requireUnchangedList(ctrl, matched);
        tap(ctrl, 320, Math.max(260, Math.min(1045, hitY)));
        // 加载较慢时仅等待，不在已经切换的页面补点旧位置。
        for (int i = 0; i < 3; i++) {
            Thread.sleep(i == 0 ? 1100 : 500);
            if (FrameAnalyzer.isHeroSelectBackButtonVisible(ctrl.captureScreen())) return true;
        }
        return false;
    }

    // 返回 >0 为可点击的 Y 坐标，-2 为明确「未开启」，-1 为当前屏未命中
    int matchActivityInFrame(RootController.RawFrame f, OcrHelper ocr, int maxY, String... keywords) throws Exception {
        int res = scanActivityInFrame(f, ocr, 1, 0, maxY, keywords);
        if (res != -1) return res;
        res = scanActivityInFrame(f, ocr, 2, 0, maxY, keywords);
        if (res != -1) return res;
        // 鲜绿字分离 (符文能量副本/元能材料自选/青龙塔) & 红橙字分离 (四圣兽)
        res = scanActivityInFrame(f, ocr, 2, 4, maxY, keywords);
        if (res != -1) return res;
        res = scanActivityInFrame(f, ocr, 2, 5, maxY, keywords);
        if (res != -1) return res;
        return scanActivityInFrame(f, ocr, 2, 2, maxY, keywords);
    }

    private int scanActivityInFrame(RootController.RawFrame f, OcrHelper ocr, int scale, int mode, int maxY, String... keywords) throws Exception {
        OcrHelper.OcrResultBox listBox = ocr.recognizeRegion(f, 35, 225, 500, 845, scale, mode);
        if (listBox.rawText == null) return -1;
        int pad = (mode == 0) ? 0 : 20;
        for (Text.TextBlock block : listBox.rawText.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                String t = OcrHelper.normalize(line.getText()).toLowerCase(Locale.ROOT);
                // 严禁匹配任何「木桩测试」条目（如蓝龙/黑龙/红龙/杜克恩等木桩）
                if (t.contains("木桩") || t.contains("木柱") || t.contains("本桩")) continue;
                for (String kw : keywords) {
                    if (t.contains(kw.toLowerCase(Locale.ROOT)) && line.getBoundingBox() != null) {
                        int cy = 225 + (line.getBoundingBox().centerY() - pad) / scale;
                        // 仅在安全中上部区域 (240..maxY) 点击活动行；贴近底边(>880)的行在游戏内易误点到下方错位项，继续滚一行上移到中部再点
                        if (cy < MIN_LIST_Y || cy > maxY) continue;
                        OcrHelper.OcrResultBox statusBox = ocr.recognizeRegion(
                                f, 35, Math.max(215, cy - 68), 420, 120, 2, 0);
                        if (statusBox.joined.contains("木桩") || statusBox.joined.contains("木柱") || statusBox.joined.contains("本桩")) {
                            continue;
                        }
                        if (statusBox.joined.contains("未开启")) {
                            log("活动「" + kw + "」当前未开启，跳过");
                            return -2;
                        }
                        log("定位到活动「" + line.getText().trim() + "」(y=" + cy + ")");
                        return cy;
                    }
                }
            }
        }
        return -1;
    }

    private static boolean isOnDungeonTabsPage(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 副本顶栏严格校验：同时看到「普通/精英/英雄」和「活动」，且绝不能出现主页顶栏的「团队/聊天/邮件」
        OcrHelper.OcrResultBox tabs = ocr.recognizeRegion(f, 10, 145, 560, 75, 2, 0);
        String t = tabs.joined != null ? tabs.joined : "";
        if (t.contains("团队") || t.contains("聊天") || t.contains("邮件")) {
            return false;
        }
        if ((t.contains("普通") || t.contains("精英") || t.contains("英雄")) && t.contains("活动")) {
            return true;
        }
        OcrHelper.OcrResultBox tabsW = ocr.recognizeRegion(f, 10, 145, 560, 75, 2, 2);
        String tw = tabsW.joined != null ? tabsW.joined : "";
        if (tw.contains("团队") || tw.contains("聊天") || tw.contains("邮件")) {
            return false;
        }
        return (tw.contains("普通") || tw.contains("精英") || tw.contains("英雄")) && tw.contains("活动");
    }

    private boolean ensureActivityListPage(DeviceController ctrl, OcrHelper ocr) throws Exception {
        return ensureDungeonTab(ctrl, ocr, TAB_ACTIVITY, "活动");
    }

    // 普通、精英、英雄、活动共用标题栏，不能仅凭 OCR 出现标签文字判定已切换。
    // 720x1280 样本中选中页红色底纹平均 R-G 约 70、G-B 约 19；未选中分别为 52、37。
    static boolean isDungeonTabSelected(RootController.RawFrame f, int centerX) {
        if (!FrameAnalyzer.isReferenceFrame(f) || centerX < 45 || centerX > f.width - 45) return false;
        int rg = 0, gb = 0, n = 0;
        for (int y = 150; y < 210; y += 2) {
            for (int x = centerX - 45; x < centerX + 45; x += 2) {
                int pos = (y * f.width + x) * 4;
                int g = f.rgba[pos + 1] & 255;
                rg += (f.rgba[pos] & 255) - g;
                gb += g - (f.rgba[pos + 2] & 255);
                n++;
            }
        }
        return rg > 61 * n && gb < 28 * n;
    }

    /**
     * 严格校验进入「副本」页（顶部出现 普通/精英/英雄/活动 标签栏）后，才点击目标标签。
     * 彻底杜绝底栏「副本」未点中或加载慢时，TAB_ACTIVITY(490,180) 误点到主页同坐标的「活动」礼盒图标！
     */
    private boolean ensureDungeonTab(DeviceController ctrl, OcrHelper ocr, int[] targetTab, String tabName) throws Exception {
        ensureInGame(ctrl, ocr);
        for (int attempt = 0; attempt < 6 && running.get(); attempt++) {
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                continue;
            }
            if (FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
                tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                Thread.sleep(850);
                f = ctrl.captureScreen();
            }
            if (isOnDungeonTabsPage(f, ocr)) {
                tap(ctrl, targetTab[0], targetTab[1]);
                Thread.sleep(850);
                RootController.RawFrame afterTab = ctrl.captureScreen();
                if (isOnDungeonTabsPage(afterTab, ocr) && isDungeonTabSelected(afterTab, targetTab[0])) {
                    return true;
                }
                continue;
            }
            // 若当前误处于主页「活动」礼盒弹窗（最强英雄伴您冒险 / 累计登录），点击底部「关闭」(360, 1190) 退出再切「副本」
            OcrHelper.OcrResultBox body = ocr.recognizeRegion(f, 40, 225, 480, 260, 1, 0);
            if (body.joined.contains("最强英雄") || body.joined.contains("累计登录") || body.joined.contains("精彩活动")) {
                log("检测到误入主页「活动」礼盒页，先关闭弹窗并切回底栏「副本」...");
                tap(ctrl, 360, 1190);
                Thread.sleep(800);
                continue;
            }
            if (!ocr.recognizeRegion(f, 10, 1230, 115, 48, 2, 2).joined.contains("主页")) continue;
            // 点击底栏「副本」并轮询等待副本顶栏真正加载出来（最长等 2.4 秒）
            tap(ctrl, NAV_DUNGEON[0], NAV_DUNGEON[1]);
            boolean loaded = false;
            for (int w = 0; w < 4 && running.get(); w++) {
                Thread.sleep(600);
                RootController.RawFrame cur = ctrl.captureScreen();
                if (FrameAnalyzer.isHeroSelectBackButtonVisible(cur)) {
                    tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
                    Thread.sleep(750);
                    cur = ctrl.captureScreen();
                }
                if (isOnDungeonTabsPage(cur, ocr)) {
                    loaded = true;
                    break;
                }
            }
            if (loaded) {
                tap(ctrl, targetTab[0], targetTab[1]);
                Thread.sleep(850);
                RootController.RawFrame afterTab = ctrl.captureScreen();
                if (isOnDungeonTabsPage(afterTab, ocr) && isDungeonTabSelected(afterTab, targetTab[0])) {
                    return true;
                }
            }
        }
        log("⚠ 未能确认进入「副本 -> " + tabName + "」页面，放弃点击顶栏以防误触主页图标");
        return false;
    }

    private void goHome(DeviceController ctrl, OcrHelper ocr) throws Exception {
        ensureInGame(ctrl, ocr);
        RootController.RawFrame f = ctrl.captureScreen();
        if (FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
            tap(ctrl, BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(600);
            f = ctrl.captureScreen();
        }
        if (!ocr.recognizeRegion(f, 10, 1230, 115, 48, 2, 2).joined.contains("主页")) return;
        tap(ctrl, NAV_HOME[0], NAV_HOME[1]);
        Thread.sleep(900);
    }

    private void ensureInGame(DeviceController ctrl, OcrHelper ocr) throws Exception {
        for (int step = 0; step < 20 && running.get(); step++) {
            String focus = ctrl.getFocusedWindow();
            boolean needLaunch = (!ctrl.isNonRootMode() && (focus == null || !focus.contains(ConfigStore.GAME_PACKAGE)))
                    || (ctrl.isNonRootMode() && focus != null && !focus.isEmpty() && !focus.contains(ConfigStore.GAME_PACKAGE));
            if (needLaunch) {
                log("正在拉起 豆豆mt...");
                ctrl.launchGame();
                Thread.sleep(3500);
                continue;
            }
            RootController.RawFrame f = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                handleNetworkError(ctrl, ocr);
                continue;
            }
            String st = ocr.detectPageState(f);
            if ("LOGIN".equals(st)) {
                tap(ctrl, LOGIN_ENTER[0], LOGIN_ENTER[1]);
                Thread.sleep(3500);
                continue;
            }
            if ("NOTICE".equals(st)) {
                tap(ctrl, NOTICE_CLOSE[0], NOTICE_CLOSE[1]);
                Thread.sleep(1100);
                continue;
            }
            // 若当前滞留在未结束的战斗画面（如多波次「当前战斗: X/Y」），先自动打完退出再切页面，防止误点倍速/打乱站位
            if (FrameAnalyzer.hasBattleSpeedButton(f) && isInBattleScreen(f, ocr)) {
                log("检测到当前处于进行中战斗画面，自动续打完成当前战斗...");
                if (enterAndWaitBattle(ctrl, ocr, "续打战斗") == 0) {
                    throw new IllegalStateException("未能确认当前战斗结果，已停止");
                }
                continue;
            }
            if ("ZHUZHAN_POPUP".equals(st)) {
                throw new IllegalStateException("助战结果尚未处理，请先确认或关闭弹窗");
            }
            if ("UNKNOWN".equals(st) && tryCloseKnownModal(ctrl, ocr, f)) {
                Thread.sleep(800);
                continue;
            }
            if ("HOME".equals(st) || "INGAME_OTHER".equals(st) || "ZHUZHAN".equals(st)
                    || "HERO_SELECT".equals(st)) {
                return;
            }
            Thread.sleep(1200);
        }
        checkRunning();
        throw new IllegalStateException("等待进入游戏超时，未继续操作");
    }

    private boolean tryCloseKnownModal(DeviceController ctrl, OcrHelper ocr, RootController.RawFrame f)
            throws Exception {
        // 我的队伍、活动礼盒在底部中间，聊天、宠物详情在右侧。仅点击完整的「关闭」。
        for (int x : new int[]{360, 515}) {
            String label = ocr.recognizeRegion(f, x - 65, 1150, 130, 90, 2, 0).joined;
            if ("关闭".equals(label)) {
                tap(ctrl, x, 1190);
                return true;
            }
        }
        return false;
    }

    private void handleNetworkError(DeviceController ctrl, OcrHelper ocr) throws Exception {
        checkRunning();
        if (++networkRestarts > MAX_NETWORK_RESTARTS) {
            throw new IllegalStateException("断线重连 3 次仍未恢复，已停止");
        }
        log("检测到网络断线弹窗，尝试自动重连恢复 (" + networkRestarts + "/" + MAX_NETWORK_RESTARTS + ")");
        setStatus("断线重连中...");
        ctrl.forceRestartGame();
        // 由外层有界导航循环重新识别页面，避免持续断网时递归重启。
    }

    static boolean isAttemptsExhausted(String text) {
        return !text.contains("未用") && text.contains("次数") && (text.contains("用完") || text.contains("用尽")
                || text.contains("次数不足") || text.contains("次数已达上限"));
    }

    static boolean isStaminaPrompt(String text) {
        text = staminaWords(text);
        return text.contains("体力不足") || text.contains("购买体力") || text.contains("体力不够");
    }

    static boolean isResourcePrompt(String text) {
        return isStaminaPrompt(text) || text.contains("购买") || text.contains("充值")
                || text.contains("符石") || text.contains("消耗") || text.contains("花费")
                || text.contains("药水") || text.contains("出售") || text.contains("兑换")
                || text.contains("支付") || text.contains("钻石") || text.contains("花掉");
    }

    static boolean allowStaminaPurchase(boolean enabled, String text) {
        return enabled && text.contains("购买体力") && !text.contains("自动购买")
                && !text.contains("充值") && !text.contains("药水") && !text.contains("符石不足")
                && !text.contains("出售") && !text.contains("兑换") && !text.contains("次数不足");
    }

    private boolean confirmStaminaPurchase(DeviceController ctrl, OcrHelper ocr,
                                           RootController.RawFrame frame, String text) throws Exception {
        if (!autoBuyStamina || !DailyConfig.loadAutoBuyStamina(context)) {
            log("体力不足，未开启自动购买体力");
            return false;
        }
        int offers = freeStaminaOffers(frame, ocr);
        if (offers == 0) {
            log("今日购买体力次数已耗尽");
            return false;
        }
        int[] pt = offers > 0 ? staminaBuyPoint(frame, ocr) : null;
        if (pt == null || !isStaminaPrompt(text)
                || !isBrownButtonEnabled(frame, 315, 585, 405, 615)
                || FrameAnalyzer.regionDiffRatio(frame, ctrl.captureScreen(), 90, 362, 540, 263) != 0
                || !DailyConfig.loadAutoBuyStamina(context)) {
            log("⚠ 未能核实 0 符石补充 900 体力及购买按钮，未购买");
            return false;
        }
        log("体力不足，按设置购买 900 体力，0 符石，购买前剩余 " + offers + " 次");
        tap(ctrl, pt[0], pt[1]);
        // 购买动作只发一次，旧提示滞留时等新画面，绝不重复点击。
        for (int i = 0; i < 12; i++) {
            Thread.sleep(500);
            checkGameDay();
            RootController.RawFrame after = ctrl.captureScreen();
            if (FrameAnalyzer.isNetworkErrorDialog(after)) break;
            if (FrameAnalyzer.regionDiffRatio(frame, after, 90, 362, 540, 263) < 0.1) continue;
            String next = staminaWords(readMidDialogText(after, ocr));
            if (!isStaminaPrompt(next) && !isResourcePrompt(next)) return true;
        }
        log("⚠ 购买结果未确认，已停止，请核对体力和购买次数");
        return false;
    }

    // 仅限体力购买弹窗。不能把形近的 O 当作 0，也不移除金额内部的标点。
    private static String staminaWords(String text) {
        return text.replace("体カ", "体力").replace("休力", "体力").replace("花費", "花费");
    }

    static int parseFreeStamina(String description, String quota) {
        String statement = staminaWords(description).replace(" | ", "");
        if (!statement.matches("^[\"“]?您的体力不足[,，]?现在花费0符石即可在现有体力基础上再获得900体力[.。]?[\"”]?$")) return -1;
        Matcher m = Pattern.compile("^您今天还可以购买(0|[1-9][0-9]{0,2})次$").matcher(quota);
        return m.matches() ? Integer.parseInt(m.group(1)) : -1;
    }

    static int freeStaminaOffers(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        if (!"体力不足".equals(staminaWords(ocr.recognizeRegion(frame, 250, 361, 208, 56, 2, 0).joined))) return -1;
        // 真机 2 倍整行将「购买400次」读作「购买00次」。先改倍率，再单独识别右端。
        String quota = "";
        for (int scale : new int[]{3, 2, 1}) {
            String row = ocr.recognizeRegion(frame, 170, 520, 375, 38, scale, 0).joined;
            if (!row.startsWith("您今天还可以购买") || !row.endsWith("次")) continue;
            quota = row;
            if (row.matches("您今天还可以购买(0|[1-9][0-9]{0,2})次")) break;
        }
        if (quota.isEmpty()) return -1;
        if (!quota.matches("您今天还可以购买(0|[1-9][0-9]{0,2})次")) {
            String tail = ocr.recognizeRegion(frame, 400, 520, 110, 38, 3, 0).joined;
            if (tail.matches("买(0|[1-9][0-9]{0,2})次")) {
                quota = "您今天还可以购" + tail;
            } else if (quota.matches("您今天还可以购买00次")) {
                // 仅用三位完整读数替代缺首位的「00」，不能猜首位。
                String digits = ocr.recognizeRegion(frame, 428, 520, 49, 38, 3, 0).joined;
                if (!digits.matches("[1-9]00")) return -1;
                quota = "您今天还可以购买" + digits + "次";
            } else return -1;
        }
        for (int scale : new int[]{2, 3}) {
            String description = ocr.recognizeRegion(frame, 96, 430, 526, 83, scale, 0).joined;
            int count = parseFreeStamina(description, quota);
            if (count >= 0) return count;
        }
        return -1;
    }

    // 只在真机弹窗中间的按钮内定位「购买」，排除左侧药水及右侧取消。
    static int[] staminaBuyPoint(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        OcrHelper.OcrResultBox button = ocr.recognizeRegion(frame, 287, 571, 150, 58, 2, 0);
        if (!"购买".equals(button.joined)) return null;
        Rect bounds = new Rect();
        for (Text.TextBlock block : button.rawText.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (line.getBoundingBox() == null) return null;
                bounds.union(line.getBoundingBox());
            }
        }
        if (bounds.isEmpty()) return null;
        return new int[]{287 + bounds.centerX() / 2, 571 + bounds.centerY() / 2};
    }

    static boolean canDismissDialog(String text) {
        if (isResourcePrompt(text)) return false;
        return isAttemptsExhausted(text) || text.contains("获得") || text.contains("战利品")
                || text.contains("领取") || text.contains("奖励") || text.contains("完成")
                || text.contains("扫荡") || text.contains("重新开始") || text.contains("重置")
                || text.contains("无法重新召唤") || text.contains("确认召唤")
                || text.contains("开始狩猎") || text.contains("未到达最大值");
    }

    private boolean dismissDialogIfPresent(DeviceController ctrl, OcrHelper ocr, RootController.RawFrame f) throws Exception {
        int[] pt = ocr.findDialogButton(f, 80, 420, 560, 460);
        if (pt != null) {
            String text = readMidDialogText(f, ocr);
            if (!canDismissDialog(text)) {
                throw new IllegalStateException("弹窗内容不明确或涉及消耗，已停止，请手动核对");
            }
            checkGameDay();
            tap(ctrl, pt[0], pt[1]);
            return true;
        }
        return false;
    }

    private String readMidDialogText(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        OcrHelper.OcrResultBox mid = ocr.recognizeRegion(f, 80, 380, 560, 360, 2, 0);
        return mid.joined != null ? mid.joined : "";
    }

    static int parseRemainCount(String text) {
        if (text == null || text.isEmpty()) return -1;
        Matcher m = PAT_REMAIN.matcher(OcrHelper.normalize(text));
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        return -1;
    }

    private void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String full = "[" + ts + "] " + msg;
        listener.onLog(full);
        appendLogFile(full);
    }

    private synchronized void appendLogFile(String line) {
        if (currentLogFile == null) return;
        try (OutputStreamWriter osw = new OutputStreamWriter(
                new FileOutputStream(currentLogFile, true), StandardCharsets.UTF_8)) {
            osw.write(line);
            osw.write('\n');
        } catch (Exception ignored) {}
    }

    private void setStatus(String s) {
        listener.onStatus(s);
    }
}
