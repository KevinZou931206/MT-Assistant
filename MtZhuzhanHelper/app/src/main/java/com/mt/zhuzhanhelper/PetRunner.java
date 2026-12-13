package com.mt.zhuzhanhelper;

import android.content.Context;
import android.os.Environment;

import com.google.mlkit.vision.text.Text;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 秘境宠物自动化引擎（免 ROOT / ROOT 双模通用，基于 720x1280 归一化视口）：
 * 1) 宠物秘境：野兽足迹「购买五次」（可选先用免费鹰眼术）-> 点小猪翻牌 -> 一键「扫荡」-> 满包自动触发清理；
 * 2) 背包识宠：自动识别未命名 1 级新宠 8 项属性 -> 达标自动简写改名(≤6字) + 自动点「卡牌保护」；
 * 3) 安全出售：铁律白名单校验（绝不出售任何已命名/含数字/高星/未核验宠物），核对「已选择数量」一致才点确定；
 * 4) 一键保护：支持将背包里已有的命名极品宠(369/378/满/四伤)批量加上「卡牌保护」。
 */
public class PetRunner {
    private static final int[] LOGIN_ENTER = {360, 1110};
    private static final int[] NOTICE_CLOSE = {356, 950};
    private static final int[] NAV_HOME = {60, 1225};
    private static final int[] NAV_DUNGEON = {180, 1225};
    private static final int[] TAB_ACTIVITY = {490, 180};
    private static final int[] BACK_BTN = {670, 174};

    // 主页 -> 宠物 & 道具宠物自选包
    private static final int[] HOME_PET = {115, 760};
    private static final int[] HOME_ITEM = {440, 590};
    private static final int[] ITEM_TOGGLE_VIEW = {505, 180};
    private static final int[] CHEST_SELECT_BTN = {189, 672};
    private static final int[] CHEST_CONFIRM_BTN = {532, 672};
    private static final int[] CHEST_USE_CONFIRM_BTN = {210, 1055};
    private static final int[] CHEST_BACK_BTN = {660, 255};
    private static final int[] CHEST_PREVIEW_CLOSE_BTN = {360, 1190};
    private static final int[][] CHEST_GRID_PTS = {
            {148, 388}, {289, 388}, {429, 388}, {570, 388},
            {148, 512}, {289, 512}, {429, 512}
    };
    private static final int[] PET_TAB_BAG = {215, 180};
    private static final int[] PET_TAB_SPLIT = {355, 180};
    private static final int[] PET_SELL_GREEN_BTN = {645, 180};

    // 宠物详情模态页 & 改名弹窗
    private static final int[] DETAIL_RENAME_QUILL = {115, 80};
    private static final int[] DETAIL_PROTECT_BTN = {206, 1190};
    private static final int[] DETAIL_CLOSE_BTN = {515, 1190};
    private static final int[] RENAME_EDIT_PT = {360, 370};
    private static final int[] RENAME_OK_BTN = {235, 490};
    private static final int[] RENAME_CANCEL_BTN = {485, 490};

    // 宠物出售页 & 出售确认弹窗
    private static final int[] SELL_CONFIRM_BTN = {640, 1188};
    private static final int[] SELL_MODAL_OK_BTN = {210, 1055};

    // 宠物秘境
    private static final int[] REALM_PANEL_BACK = {648, 260};
    private static final int[] REALM_EAGLE_USE = {210, 713};
    private static final int[] REALM_BEAST_BUY5 = {505, 713};
    private static final int[][] MAP_SPOTS = {{189, 349}, {517, 255}, {577, 554}, {166, 699}, {538, 845}};
    private static final int[] MAP_SKIP_CB = {182, 1237};
    private static final int[] MAP_SWEEP_BTN = {465, 1237};
    private static final int[] SWEEP_OK_BTN = {355, 822};
    private static final int[] BAG_FULL_CLOSE_BTN = {555, 587};
    private static final int[] BAG_FULL_SELL_BTN = {173, 587};
    private static final int[] RULES_CLOSE_BTN = {360, 860};

    private static final Pattern PAT_SLASH_PAIR = Pattern.compile("(\\d+)\\s*/\\s*(\\d+)");
    private static final Pattern PAT_DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern PAT_STAT_PAIR = Pattern.compile("([\\u4e00-\\u9fa5]{2,5})[:：]?[+＋]?(\\d{1,6})");

    private final Context context;
    private final ZhuzhanRunner.Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Thread workerThread;
    private OcrHelper sessionOcr;
    private File currentLogFile;

    private int totalSweeps = 0;
    private int totalChestsOpened = 0;
    private int totalInspected = 0;
    private int totalKept = 0;
    private int totalSold = 0;
    private int totalProtectedExisting = 0;
    private int totalPrunedUnlocked = 0;
    private final List<String> pendingPrune = new ArrayList<>();

    public PetRunner(Context context, ZhuzhanRunner.Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean isRunning() {
        // stop() 仅请求退出，旧线程清理结束前禁止启动其他任务。
        return workerThread != null;
    }

    public synchronized void stop() {
        running.set(false);
        if (workerThread != null) workerThread.interrupt();
    }

    public synchronized void start() {
        if (workerThread != null) return;
        running.set(true);
        workerThread = new Thread(this::runInternal, "PetSecretRunner");
        listener.onStateChanged(true);
        workerThread.start();
    }

    private void checkRunning() throws InterruptedException {
        if (!running.get() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private DeviceController active(DeviceController ctrl) throws InterruptedException {
        checkRunning();
        return ctrl;
    }

    private RootController.RawFrame capture(DeviceController ctrl) throws Exception {
        RootController.RawFrame frame = active(ctrl).captureScreen();
        if (!FrameAnalyzer.isReferenceFrame(frame)) {
            throw new SafetyStop("游戏画布尺寸异常");
        }
        if (sessionOcr != null && isGameBlock(frame, sessionOcr)) {
            throw new SafetyStop("游戏提示账号异地登录或服务器重启，请核对账号安全并手动处理，未点击确定");
        }
        return frame;
    }

    static boolean isGameBlock(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // “提示”位于主页按钮上层，底部导航仍可识别。先按深色正文区与白字筛选，再核实弹窗原文。
        int dark = 0, white = 0;
        for (int y = 423; y < 547; y += 4) {
            for (int x = 100; x < 612; x += 4) {
                int i = (y * f.width + x) * 4;
                int r = f.rgba[i] & 255, g = f.rgba[i + 1] & 255, b = f.rgba[i + 2] & 255;
                if (r < 75 && g < 75 && b < 75) dark++;
                if (r > 180 && g > 180 && b > 180) white++;
            }
        }
        if (dark < 1800 || white < 160) return false;
        for (int scale : new int[]{2, 1, 3}) {
            String text = ocr.recognizeRegion(f, 94, 427, 530, 119, scale, 0).joined
                    .replace('帳', '账').replace('帐', '账').replace('號', '号');
            if (text.contains("异地登录") || text.contains("服务器重启")
                    || (text.contains("账号安全") && text.contains("继续游戏"))) return true;
        }
        return false;
    }

    private static class SafetyStop extends Exception {
        SafetyStop(String reason) {
            super(reason);
        }
    }

    private File resolveLogDir() {
        File legacyDir = new File(Environment.getExternalStorageDirectory(), "MTZhuzhanLogs");
        if ((legacyDir.exists() || legacyDir.mkdirs()) && legacyDir.canWrite()) return legacyDir;
        File appDir = context.getExternalFilesDir("MTZhuzhanLogs");
        if (appDir != null && (appDir.exists() || appDir.mkdirs())) return appDir;
        File fallback = new File(context.getCacheDir(), "MTZhuzhanLogs");
        if (!fallback.exists()) fallback.mkdirs();
        return fallback;
    }

    private void runInternal() {
        DeviceController ctrl = null;
        OcrHelper ocr = null;
        currentLogFile = null;
        long startMs = System.currentTimeMillis();
        totalSweeps = 0;
        totalChestsOpened = 0;
        totalInspected = 0;
        totalKept = 0;
        totalSold = 0;
        totalProtectedExisting = 0;
        totalPrunedUnlocked = 0;
        pendingPrune.clear();

        try {
            checkRunning();
            String runTs = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            currentLogFile = new File(resolveLogDir(), "pet_" + runTs + ".log");
            NonRootController nonRoot = new NonRootController(context);
            if (nonRoot.openSession()) {
                ctrl = nonRoot;
                log("秘境宠物已启用 " + ctrl.getModeLabel());
            } else {
                nonRoot.close();
                checkRunning();
                RootController rootCtrl = new RootController(context);
                ctrl = rootCtrl;
                if (rootCtrl.openSession()) {
                    log("秘境宠物已启用 " + ctrl.getModeLabel());
                    Thread.sleep(2200);
                } else {
                    log("权限未就绪：请先开启「无障碍服务」并授予「录屏权限」。");
                    setStatus("请先开启无障碍与录屏");
                    return;
                }
            }

            ocr = new OcrHelper();
            sessionOcr = ocr;
            PetConfig cfg = PetConfig.load(context);
            ensureInGame(ctrl, ocr);
            if (!running.get()) return;

            String modeName = PetConfig.ACTION_LABELS[cfg.runAction];
            log("=== 启动秘境宠物：" + modeName + " ===");

            if (cfg.runAction == PetConfig.ACTION_PROTECT_NAMED) {
                processSellListUnified(ctrl, ocr, cfg, false, true, false);
            } else if (cfg.runAction == PetConfig.ACTION_SCAN_ONLY) {
                processSellListUnified(ctrl, ocr, cfg, false, false, false);
            } else if (cfg.runAction == PetConfig.ACTION_SCAN_AND_SELL) {
                processSellListUnified(ctrl, ocr, cfg, cfg.autoSellTrash, false, false);
            } else if (cfg.runAction == PetConfig.ACTION_PRUNE_PROTECTED) {
                pruneNonQualifyingProtectedPets(ctrl, ocr, cfg);
                if (running.get() && cfg.autoSellTrash && totalPrunedUnlocked > 0) {
                    processSellListUnified(ctrl, ocr, cfg, true, false, true);
                }
            } else if (cfg.runAction == PetConfig.ACTION_OPEN_CHEST_LOOP) {
                runPetChestLoop(ctrl, ocr, cfg);
            } else if (cfg.runAction == PetConfig.ACTION_FULL_LOOP) {
                runFullSecretRealmLoop(ctrl, ocr, cfg);
            } else {
                throw new SafetyStop("未知宠物模式");
            }

            long sec = (System.currentTimeMillis() - startMs) / 1000;
            String summary = String.format(Locale.US, "扫%d轮 鉴%d 留%d 卖%d", totalSweeps, totalInspected, totalKept, totalSold);
            if (cfg.runAction == PetConfig.ACTION_PROTECT_NAMED) {
                summary = "已加保护 " + totalProtectedExisting + " 只";
            } else if (cfg.runAction == PetConfig.ACTION_PRUNE_PROTECTED) {
                summary = String.format(Locale.US, "复检 留%d 解锁%d 卖%d", totalKept, totalPrunedUnlocked, totalSold);
            } else if (cfg.runAction == PetConfig.ACTION_OPEN_CHEST_LOOP) {
                summary = String.format(Locale.US, "开%d包 鉴%d 留%d 卖%d", totalChestsOpened, totalInspected, totalKept, totalSold);
            }
            log("=== 秘境宠物结束 (" + summary + ", 耗时 " + sec + "s) ===");
            setStatus(running.get() ? ("秘境完成: " + summary) : "秘境宠物已停止");
        } catch (InterruptedException ie) {
            log("秘境宠物已手动停止。");
            setStatus("秘境宠物已停止");
        } catch (SafetyStop stop) {
            log("安全停止：" + stop.getMessage());
            setStatus("已停止：" + stop.getMessage());
        } catch (Exception e) {
            log("运行异常: " + e.getMessage());
            setStatus("异常: " + e.getMessage());
        } finally {
            try {
                if (ctrl != null) ctrl.close();
            } finally {
                try {
                    sessionOcr = null;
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

    // ==================== 主循环：秘境五连抽 + 满包识宠/改名保护/安全出售 ====================
    static final class RealmRound {
        private boolean drawSent, mapSeen, revealSent, sweepSent;

        boolean requestDraw() {
            if (drawSent || mapSeen) return false;
            drawSent = true;
            return true;
        }

        void seeMap() { mapSeen = true; }

        boolean requestReveal() {
            if (!mapSeen || revealSent || sweepSent) return false;
            revealSent = true;
            return true;
        }

        boolean requestSweep() {
            if (!mapSeen || sweepSent) return false;
            sweepSent = true;
            return true;
        }
    }

    enum RealmResult { SETTLED, SETTLED_STOP, BAG_FULL }

    private void runFullSecretRealmLoop(DeviceController ctrl, OcrHelper ocr, PetConfig cfg) throws Exception {
        RealmRound round = new RealmRound();
        // 页面过渡、等待和清包均不计轮次。只有确认结算后才能新建下一轮请求。
        while (running.get() && (cfg.maxLoops == 0 || totalSweeps < cfg.maxLoops)) {
            if (!ensureInPetSecretRealm(ctrl, ocr, round)) throw new SafetyStop("未能进入宠物秘境");
            RealmResult result = doRealmStep(ctrl, ocr, cfg, round);
            if (result != RealmResult.BAG_FULL) {
                totalSweeps++;
                log("秘境：已核实第 " + totalSweeps + " 轮扫荡结算");
                setStatus("秘境: 第" + totalSweeps + "轮 (留" + totalKept + " 卖" + totalSold + ")");
                if (result == RealmResult.SETTLED_STOP) return;
                round = new RealmRound();
                continue;
            }
            log("宠物背包已满，进入出售列表核实宠物");
            setStatus("秘境: 出售页筛选清理中...");
            int beforeSold = totalSold;
            int beforeLocked = totalKept + totalProtectedExisting;
            processSellListUnified(ctrl, ocr, cfg, cfg.autoSellTrash, false, false);
            checkRunning();
            if (!cfg.autoSellTrash) throw new SafetyStop("已关闭自动出售，满包后停止，已结算 " + totalSweeps + " 轮");
            int deltaSold = totalSold - beforeSold;
            int deltaLocked = totalKept + totalProtectedExisting - beforeLocked;
            log("本轮清包完成：出售 " + deltaSold + " 只普通宠，新保护 " + deltaLocked + " 只极品宠");
            if (deltaSold <= 0) throw new SafetyStop("未售出普通宠，已结算 " + totalSweeps + " 轮");
        }
    }

    private RealmResult doRealmStep(DeviceController ctrl, OcrHelper ocr, PetConfig cfg,
                                     RealmRound round) throws Exception {
        boolean rulesClosed = false;
        for (int tick = 0; tick < 18; tick++) {
            Thread.sleep(650);
            RootController.RawFrame f = capture(ctrl);
            if (FrameAnalyzer.isNetworkErrorDialog(f)) throw new SafetyStop("秘境断线，请核对消耗，未重试");
            String mid = readMidDialogText(f, ocr);
            if (mid.contains("背包已满") || hasRealmFullTitle(f, ocr)) {
                if (realmDialog(f, ocr) != RealmDialog.FULL) {
                    throw new SafetyStop("满包提示可能遮挡上次结算，请核实后继续");
                }
                // 未提交扫荡，保留原来从满包弹窗进入出售列表的路径。
                enterSellFromFullDialog(ctrl, ocr, f);
                return RealmResult.BAG_FULL;
            }
            if (mid.contains("体力不足") || mid.contains("召唤券不足") || mid.contains("符石不足")) {
                throw new SafetyStop("秘境资源不足");
            }
            if (mid.contains("扫荡结算") || hasRealmSettlementTitle(f, ocr)) {
                throw new SafetyStop("发现上次扫荡结算，未计入本次任务");
            }
            if (isRealmMap(f, ocr)) {
                if (!round.mapSeen) log("秘境：已进入地图，本轮不再购买");
                round.seeMap();
                if (!realmSkipChecked(f)) {
                    if (!realmLabel(f, ocr, 202, 1221, 108, "跳过战斗")) {
                        throw new SafetyStop("地图未核实跳过战斗选项，未点击");
                    }
                    active(ctrl).tap(MAP_SKIP_CB[0], MAP_SKIP_CB[1]);
                    Thread.sleep(450);
                    f = capture(ctrl);
                    if (!isRealmMap(f, ocr) || !realmSkipChecked(f)) throw new SafetyStop("无法核实跳过战斗选项");
                }
                int pigs = realmPigCount(f), cards = realmCardCount(f);
                if (pigs == MAP_SPOTS.length && cards == 0) {
                    if (!round.requestReveal()) continue;
                    log("秘境：核实五只小猪，翻牌一次");
                    active(ctrl).tap(MAP_SPOTS[0][0], MAP_SPOTS[0][1]);
                    Thread.sleep(650);
                    continue;
                }
                int before = realmCardMask(f);
                if (pigs != 0 || before <= 0) continue;
                RootController.RawFrame latest = capture(ctrl);
                if (!isRealmMap(latest, ocr) || !realmSkipChecked(latest)
                        || realmPigCount(latest) != 0 || realmCardMask(latest) != before) {
                    throw new SafetyStop("扫荡前地图、跳过战斗或翻牌状态变化");
                }
                if (!round.requestSweep()) continue;
                log("秘境：已核实 " + cards + " 张待扫卡、跳过战斗及扫荡按钮，发送一次扫荡");
                active(ctrl).tap(MAP_SWEEP_BTN[0], MAP_SWEEP_BTN[1]);
                return awaitRealmSettlement(ctrl, ocr, before, round.drawSent);
            }
            if (round.mapSeen || round.drawSent) continue;
            if (mid.contains("鹰眼术使用一次") && ocr.recognizeRegion(f, 250, 825, 220, 80, 2, 0).joined.contains("关闭")) {
                if (rulesClosed) throw new SafetyStop("规则弹窗未关闭，未重复操作");
                rulesClosed = true;
                active(ctrl).tap(RULES_CLOSE_BTN[0], RULES_CLOSE_BTN[1]);
                continue;
            }
            if (!isRealmPanel(f, ocr)) continue;
            if (cfg.useEagleFirst) {
                int free = readFreeUses(f, ocr);
                if (free < 0) throw new SafetyStop("免费鹰眼术次数不明");
                if (free > 0) {
                    if (!ocr.recognizeRegion(f, 105, 675, 210, 72, 2, 0).joined.contains("使用")) {
                        throw new SafetyStop("未识别鹰眼术使用按钮");
                    }
                    RootController.RawFrame latest = capture(ctrl);
                    if (!isRealmPanel(latest, ocr) || readFreeUses(latest, ocr) != free
                            || !ocr.recognizeRegion(latest, 105, 675, 210, 72, 2, 0).joined.contains("使用")) {
                        throw new SafetyStop("使用前鹰眼术面板、次数或按钮变化");
                    }
                    if (!round.requestDraw()) throw new SafetyStop("本轮已请求探索");
                    log("秘境：免费鹰眼术剩余 " + free + " 次");
                    active(ctrl).tap(REALM_EAGLE_USE[0], REALM_EAGLE_USE[1]);
                    Thread.sleep(1100);
                    continue;
                }
            }
            int tickets = readTickets(f, ocr);
            if (tickets < 0) throw new SafetyStop("召唤券余额无法核实");
            if (readFivePrice(f, ocr) != 500) throw new SafetyStop("五连价格与预期不符");
            if (!canBuyFive(tickets, cfg.minTickets)) {
                throw new SafetyStop("召唤券 " + tickets + "，扣除 500 后低于保留线 " + cfg.minTickets);
            }
            RootController.RawFrame latest = capture(ctrl);
            if (!isRealmPanel(latest, ocr) || readTickets(latest, ocr) != tickets || readFivePrice(latest, ocr) != 500) {
                throw new SafetyStop("购买前秘境面板、余额或价格变化");
            }
            if (!round.requestDraw()) throw new SafetyStop("本轮已请求探索");
            log("秘境：野兽足迹购买五次，当前召唤券 " + tickets);
            active(ctrl).tap(REALM_BEAST_BUY5[0], REALM_BEAST_BUY5[1]);
            Thread.sleep(1200);
        }
        if (round.mapSeen) throw new SafetyStop("地图卡片或空位未核实，未扫荡，不重复购买");
        if (round.drawSent) throw new SafetyStop("请求探索后未确认地图，请核对消耗，不重复购买");
        throw new SafetyStop("未识别秘境页面，未完成扫荡");
    }

    enum RealmDialog { NONE, FULL, COVERED, LOADING, RESULT, UNKNOWN }

    private static boolean hasRealmSettlementTitle(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 标题中心 y=302，在旧的通用弹窗识别区上方。
        String title = ocr.recognizeRegion(f, 246, 272, 226, 58, 2, 0).joined;
        return "扫荡结算".equals(title.replace('掃', '扫').replace('蕩', '荡').replace('結', '结'));
    }

    private static boolean hasRealmFullTitle(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        String title = ocr.recognizeRegion(f, 213, 351, 291, 60, 2, 0).joined.replace('滿', '满');
        if ("宠物背包已满".equals(title)) return true;
        // 仅标题框可能读作“己滿”。改用宽区域第一行独立核实，不把“己”直接当“已”。
        if (!"宠物背包己满".equals(title)) return false;
        List<String> lines = ocr.recognizeRegion(f, 106, 346, 496, 121, 2, 0).lines;
        return !lines.isEmpty() && "宠物背包已满".equals(lines.get(0).replace('滿', '满'));
    }

    static RealmDialog realmDialog(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        boolean result = hasRealmSettlementTitle(f, ocr);
        boolean full = hasRealmFullTitle(f, ocr);
        if (!result && !full) return RealmDialog.NONE;
        boolean ok = "确定".equals(ocr.recognizeRegion(f, 286, 798, 138, 50, 2, 0).joined);
        if (full) {
            if (!"关闭".equals(ocr.recognizeRegion(f, 490, 562, 130, 49, 2, 0).joined)) return RealmDialog.UNKNOWN;
            if (result && ok && !hasRealmControls(f)) return RealmDialog.COVERED;
            if (!result && !ok) return RealmDialog.FULL;
            return RealmDialog.UNKNOWN;
        }
        if (!ok || hasRealmControls(f)) return RealmDialog.UNKNOWN;
        String detail = ocr.recognizeRegion(f, 106, 346, 496, 121, 2, 0).joined;
        if (!detail.contains("经验") || (!detail.contains("金币") && !detail.contains("声望"))) {
            return RealmDialog.UNKNOWN;
        }
        return realmExperience(f, ocr) > 0 && hasRewardIcon(f, 118) && hasRewardIcon(f, 216)
                ? RealmDialog.RESULT : RealmDialog.LOADING;
    }

    static int realmExperience(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        for (int scale : new int[]{2, 3, 1}) {
            String text = ocr.recognizeRegion(f, 105, 377, 185, 36, scale, 0).joined;
            if (text.matches("经验:?[0-9]{1,7}")) return parseCount(text);
        }
        return -1;
    }

    // 首条明细的宠物、道具两格都要有彩色内容，排除空底、边框与仅有数量的占位状态。
    private static boolean hasRewardIcon(RootController.RawFrame f, int left) {
        int colored = 0, bright = 0;
        for (int y = 505; y < 577; y += 2) {
            for (int x = left; x < left + 72; x += 2) {
                int i = (y * f.width + x) * 4;
                int r = f.rgba[i] & 255, g = f.rgba[i + 1] & 255, b = f.rgba[i + 2] & 255;
                int max = Math.max(r, Math.max(g, b));
                if (max >= 120 && max - Math.min(r, Math.min(g, b)) >= 40) colored++;
                if (r + g + b > 430) bright++;
            }
        }
        return colored >= 100 && bright >= 50;
    }

    enum SettlementAction { WAIT, CONFIRM, STOP }

    static final class SettlementWait {
        private RootController.RawFrame previous;
        private boolean previousReady, finished;

        SettlementAction observe(RootController.RawFrame current, RealmDialog state) {
            if (finished) return SettlementAction.STOP;
            if (state != RealmDialog.LOADING && state != RealmDialog.RESULT) {
                if (previous == null) return SettlementAction.WAIT;
                finished = true;
                return SettlementAction.STOP;
            }
            // 同一结算层的标题、第一条来源和按钮固定。加载中只有数值及奖励图变化，可以继续等待。
            if (previous != null && (FrameAnalyzer.regionDiffRatio(previous, current, 246, 272, 226, 58) > 0.01
                    || FrameAnalyzer.regionDiffRatio(previous, current, 106, 345, 482, 34) > 0.01
                    || FrameAnalyzer.regionDiffRatio(previous, current, 286, 798, 138, 50) > 0.01)) {
                finished = true;
                return SettlementAction.STOP;
            }
            if (previousReady && state == RealmDialog.RESULT
                    && FrameAnalyzer.regionDiffRatio(previous, current, 95, 275, 526, 577) <= 0.01
                    && FrameAnalyzer.regionDiffRatio(previous, current, 106, 379, 180, 34) <= 0.005
                    && FrameAnalyzer.regionDiffRatio(previous, current, 110, 496, 187, 89) <= 0.01) {
                finished = true;
                return SettlementAction.CONFIRM;
            }
            previous = current;
            previousReady = state == RealmDialog.RESULT;
            return SettlementAction.WAIT;
        }
    }

    static RealmResult returnedToPanel(int before, boolean purchasedHere) {
        // 续扫历史地图结束后不能重新购买。只有本次新请求的完整五张才可继续配置的下一轮。
        return purchasedHere && before == (1 << MAP_SPOTS.length) - 1
                ? RealmResult.SETTLED : RealmResult.SETTLED_STOP;
    }

    private RealmResult awaitRealmSettlement(DeviceController ctrl, OcrHelper ocr, int before,
                                             boolean purchasedHere) throws Exception {
        // 发出扫荡后只允许关闭已核实的满包遮挡，随后确认一次可见的结算。不进入出售、扩充或重新探索。
        boolean closed = false;
        SettlementWait settlement = new SettlementWait();
        for (int tick = 0; tick < 16; tick++) {
            Thread.sleep(650);
            RootController.RawFrame f = capture(ctrl);
            if (FrameAnalyzer.isNetworkErrorDialog(f)) throw new SafetyStop("扫荡后断线，请核对消耗");
            RealmDialog dialog = realmDialog(f, ocr);
            SettlementAction action = settlement.observe(f, dialog);
            if (action == SettlementAction.STOP) throw new SafetyStop("结算层或首项奖励来源变化，未点击确定");
            if (dialog == RealmDialog.FULL) {
                throw new SafetyStop("扫荡后宠物背包已满，未见结算，请清理背包后核实地图");
            }
            if (dialog == RealmDialog.COVERED) {
                if (closed) throw new SafetyStop("结算仍被满包提示遮挡，不重复关闭");
                if (realmDialog(capture(ctrl), ocr) != RealmDialog.COVERED) {
                    throw new SafetyStop("满包提示或下层结算变化，未点击");
                }
                log("秘境：满包遮挡扫荡结算，仅关闭上层提示");
                closed = true;
                active(ctrl).tap(BAG_FULL_CLOSE_BTN[0], BAG_FULL_CLOSE_BTN[1]);
                continue;
            }
            if (action == SettlementAction.WAIT) {
                if (dialog == RealmDialog.LOADING || dialog == RealmDialog.RESULT) continue;
                String mid = readMidDialogText(f, ocr);
                if (mid.contains("体力不足") || mid.contains("符石不足")) throw new SafetyStop("扫荡资源不足");
                continue;
            }
            log("秘境：连续两帧已核实非零经验、宠物及道具奖励和确定按钮");
            active(ctrl).tap(SWEEP_OK_BTN[0], SWEEP_OK_BTN[1]);
            Thread.sleep(1000);
            RootController.RawFrame after = capture(ctrl);
            if (isRealmMap(after, ocr)) {
                int remaining = realmCardMask(after);
                int removed = removedCards(before, remaining);
                RootController.RawFrame check = capture(ctrl);
                if (removed < 1 || !isRealmMap(check, ocr) || realmCardMask(check) != remaining) {
                    throw new SafetyStop("结算后卡片或空位变化不明，请核实地图，不重复扫荡");
                }
                if (remaining != 0) {
                    throw new SafetyStop("部分结算，已扫 " + removed + " 张，剩余 " + Integer.bitCount(remaining)
                            + " 张，请清理背包后继续当前地图");
                }
                log("秘境：本次消除 " + removed + " 张，五处空位已核实，不重新探索");
                return RealmResult.SETTLED_STOP;
            }
            if (!closed && isRealmPanel(after, ocr) && isRealmPanel(capture(ctrl), ocr)) {
                log("秘境：已结算 " + Integer.bitCount(before) + " 张并自动返回购买面板");
                return returnedToPanel(before, purchasedHere);
            }
            throw new SafetyStop("结算后页面不明，请检查剩余卡片，不重复扫荡");
        }
        throw new SafetyStop("已提交扫荡，未核实结算，不重复点击");
    }

    static boolean canBuyFive(int tickets, int reserve) {
        return tickets >= 500 && reserve >= 0 && tickets - 500 >= reserve;
    }

    static int parseCount(String raw) {
        if (raw == null || raw.indexOf('-') >= 0) return -1;
        Matcher m = PAT_DIGITS.matcher(raw);
        if (!m.find()) return -1;
        String number = m.group();
        if (m.find()) return -1;
        try {
            return Integer.parseInt(number);
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    int readTickets(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 票券图标右边界 x=547，金额笔画 y=544..564。上下两行有保底数字和购买按钮。
        // 同时核对原彩与绿字，不能把带杂字、相互矛盾的 OCR 当作可用余额。
        int green = ticketChannel(f, ocr, 4);
        int color = ticketChannel(f, ocr, 0);
        return green == color ? green : -1;
    }

    private int ticketChannel(RootController.RawFrame f, OcrHelper ocr, int mode) throws Exception {
        for (int scale : new int[]{3, 2}) {
            String raw = ocr.recognizeRegion(f, 550, 536, 113, 34, scale, mode).joined;
            if (raw.matches("[0-9]{1,7}")) return Integer.parseInt(raw);
        }
        return -1;
    }

    int readFreeUses(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        return readBalance(f, ocr, 230, 745, 84);
    }

    int readFivePrice(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        return readBalance(f, ocr, 502, 744, 90);
    }

    private int readBalance(RootController.RawFrame f, OcrHelper ocr, int x, int y, int w) throws Exception {
        int green = parseCount(ocr.recognizeRegion(f, x, y, w, 48, 2, 4).joined);
        int normal = parseCount(ocr.recognizeRegion(f, x, y, w, 48, 2, 0).joined);
        return green == normal ? green : -1;
    }

    boolean isRealmPanel(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 标题为金色艺术字。单独裁出两个购买按钮及保底文字，避免图标和价格干扰。
        String five = ocr.recognizeRegion(f, 443, 690, 131, 48, 2, 0).joined;
        if (!five.contains("购买五次")) {
            five = ocr.recognizeRegion(f, 443, 690, 131, 48, 2, 2).joined;
            if (!five.contains("购买五次")) return false;
        }
        String label = ocr.recognizeRegion(f, 356, 501, 299, 37, 2, 0).joined;
        if (label.contains("必得") && label.contains("宠物")) return true;
        return ocr.recognizeRegion(f, 443, 577, 131, 48, 2, 0).joined.contains("购买一次")
                && ocr.recognizeRegion(f, 114, 745, 184, 48, 2, 0).joined.contains("可用次数");
    }

    static boolean isRealmMap(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 确认窗口的遮罩下仍能读到按钮字。先核实扫荡按钮的明黄色字及上方蓝色返回键。
        return hasRealmControls(f) && !hasRealmFullTitle(f, ocr)
                && realmLabel(f, ocr, 417, 1221, 96, "扫荡")
                && realmLabel(f, ocr, 572, 1219, 128, "重新探索")
                && realmLabel(f, ocr, 18, 1219, 128, "查看规则");
    }

    private static boolean hasRealmControls(RootController.RawFrame f) {
        int yellow = 0, blue = 0;
        for (int y = 1227; y < 1259; y += 2) {
            for (int x = 432; x < 499; x += 2) {
                int i = (y * f.width + x) * 4;
                if ((f.rgba[i] & 255) > 186 && (f.rgba[i+1] & 255) > 152 && (f.rgba[i+2] & 255) < 100) yellow++;
            }
        }
        if (yellow < 35) return false;
        for (int y = 132; y < 207; y += 2) {
            for (int x = 625; x < 700; x += 2) {
                int i = (y * f.width + x) * 4;
                int b = f.rgba[i+2] & 255;
                if (b > 145 && b > (f.rgba[i] & 255) + 80 && b > (f.rgba[i+1] & 255) + 20) blue++;
            }
        }
        return blue >= 200;
    }

    private static boolean realmLabel(RootController.RawFrame f, OcrHelper ocr, int x, int y, int width,
                                      String expected) throws Exception {
        for (int scale : new int[]{2, 3, 1}) {
            if (expected.equals(ocr.recognizeRegion(f, x, y, width, 43, scale, 0).joined)
                    || expected.equals(ocr.recognizeRegion(f, x, y, width, 43, scale, 2).joined)) return true;
        }
        return false;
    }

    private void enterSellFromFullDialog(DeviceController ctrl, OcrHelper ocr, RootController.RawFrame f) throws Exception {
        if (!ocr.recognizeRegion(f, 80, 540, 210, 95, 2, 0).joined.contains("出售")) {
            throw new SafetyStop("背包已满，未识别宠物出售入口");
        }
        active(ctrl).tap(BAG_FULL_SELL_BTN[0], BAG_FULL_SELL_BTN[1]);
        Thread.sleep(1450);
    }

    // ==================== 道具宠物自选包定向刷宠 + 满包识宠/改名保护/出售循环 ====================
    private void runPetChestLoop(DeviceController ctrl, OcrHelper ocr, PetConfig cfg) throws Exception {
        int sIdx = Math.max(0, Math.min(PetConfig.CHEST_SERIES_NAMES.length - 1, cfg.chestSeriesIdx));
        String[] petList = PetConfig.CHEST_PET_NAMES[sIdx];
        int pIdx = Math.max(0, Math.min(petList.length - 1, cfg.chestPetIdx));
        String seriesName = PetConfig.CHEST_SERIES_NAMES[sIdx];
        String seriesId = PetConfig.CHEST_SERIES_IDS[sIdx];
        String targetPetName = petList[pIdx];
        int[] gridPt = CHEST_GRID_PTS[pIdx];
        int maxChests = cfg.maxLoops;

        log("📦 定向开包目标：「" + seriesName + "」 -> [" + targetPetName + "] (每包 20 只，上限 " + (cfg.maxLoops > 0 ? (maxChests + " 包") : "不限") + ")");
        while ((maxChests == 0 || totalChestsOpened < maxChests) && running.get()) {
            // 0) 若当前已弹出「宠物背包已满」（例如上次停在满包弹窗），直接秒跳出售页清包！
            RootController.RawFrame preF = capture(ctrl);
            if (isPetBagFullDialog(preF, ocr)) {
                if (!handleChestBagFullAndClean(ctrl, ocr, cfg, preF)) return;
                continue;
            }

            if (!ensureInItemBag(ctrl, ocr)) throw new SafetyStop("未能进入道具背包");
            int before = findAndTapPetChestUse(ctrl, ocr, seriesName, seriesId);

            // 1) 点「使用」后先检测是否直接弹出「宠物背包已满」（实测余位 < 20 时点使用会直接弹满包，不进神秘礼包！）
            RootController.RawFrame mf = awaitChestDialog(ctrl, ocr);
            if (isPetBagFullDialog(mf, ocr)) {
                if (!handleChestBagFullAndClean(ctrl, ocr, cfg, mf)) return;
                continue;
            }
            if (!isChestSelectionDialog(mf, ocr)) throw new SafetyStop("无法复核神秘礼包选择页");

            // 每个包都核对格位，不沿用上一包的画面。无法读出完整名称时绝不确认。
            active(ctrl).tap(gridPt[0], gridPt[1]);
            Thread.sleep(700);
            RootController.RawFrame preview = capture(ctrl);
            String previewName = PetConfig.cleanPetName(readDetailPetName(preview, ocr));
            if (!targetPetName.equals(previewName) || !isPetDetailModalOpen(preview, ocr)) {
                throw new SafetyStop("预览宠物「" + previewName + "」未匹配目标「" + targetPetName + "」");
            }
            active(ctrl).tap(CHEST_PREVIEW_CLOSE_BTN[0], CHEST_PREVIEW_CLOSE_BTN[1]);
            Thread.sleep(600);
            RootController.RawFrame returned = capture(ctrl);
            if (!isChestSelectionDialog(returned, ocr) || !samePortrait(mf, gridPt, returned, gridPt)) {
                throw new SafetyStop("未返回原礼包选择页");
            }

            active(ctrl).tap(CHEST_SELECT_BTN[0], CHEST_SELECT_BTN[1]);
            Thread.sleep(520);
            active(ctrl).tap(gridPt[0], gridPt[1]);
            Thread.sleep(520);
            RootController.RawFrame selected = capture(ctrl);
            if (!isSelectedChest(selected, pIdx, ocr) || !samePortrait(mf, gridPt, selected, gridPt)) {
                throw new SafetyStop("未核实礼包已选 1 项、目标头像及确定按钮");
            }

            // 「神秘礼包」确定后还会出现无宠物名称的「使用确认」。只允许逐层确认一次。
            active(ctrl).tap(CHEST_CONFIRM_BTN[0], CHEST_CONFIRM_BTN[1]);
            Thread.sleep(850);
            RootController.RawFrame use = capture(ctrl);
            if (!matchesUseConfirmation(selected, pIdx, use, ocr)) {
                throw new SafetyStop("未核实使用确认、目标头像及数量20，请检查背包");
            }
            RootController.RawFrame latest = capture(ctrl);
            if (FrameAnalyzer.regionDiffRatio(use, latest, 55, 165, 610, 930) > 0.005
                    || !matchesUseConfirmation(selected, pIdx, latest, ocr)) {
                throw new SafetyStop("使用确认内容变化，未继续确认");
            }
            log("已核实「" + previewName + "」预览、已选1项、使用确认头像及数量20，道具剩余 " + before);
            active(ctrl).tap(CHEST_USE_CONFIRM_BTN[0], CHEST_USE_CONFIRM_BTN[1]);
            verifyChestResult(ctrl, ocr, seriesName, seriesId, targetPetName, before);

            totalChestsOpened++;
            log("📦 已开第 " + totalChestsOpened + " 包「" + seriesName + "」-> [" + targetPetName + "] x20");
            setStatus("开自选包: 已开" + totalChestsOpened + "包 (留" + totalKept + " 卖" + totalSold + ")");

        }

        if (running.get() && totalChestsOpened > 0) {
            log("✔ 已完成设定 " + totalChestsOpened + " 包开启，前往「出售」页对最后一批宠物执行毕业筛选与清理...");
            processSellListUnified(ctrl, ocr, cfg, cfg.autoSellTrash, false, false);
        }
    }

    static boolean hasOneChestSelection(String text) {
        return text != null && text.replaceAll("\\s+", "").matches(".*已选(?:择)?[:：]?1(?:/1)?(?![0-9/]).*");
    }

    static boolean isChestSelectionDialog(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 使用确认会压暗背后的神秘礼包。ML Kit 原彩仍可能识别暗字，先确认金色标题在前景。
        int gold = 0;
        for (int y = 250; y < 303; y += 2) {
            for (int x = 270; x < 450; x += 2) {
                int i = (y * f.width + x) * 4;
                if ((f.rgba[i] & 255) > 200 && (f.rgba[i + 1] & 255) > 155 && (f.rgba[i + 2] & 255) < 100) gold++;
            }
        }
        return gold >= 80 && ocr.recognizeRegion(f, 180, 225, 360, 80, 2, 0).joined.contains("神秘礼包")
                && ocr.recognizeRegion(f, 95, 635, 195, 75, 2, 0).joined.contains("选择");
    }

    private RootController.RawFrame awaitChestDialog(DeviceController ctrl, OcrHelper ocr) throws Exception {
        for (int i = 0; i < 6; i++) {
            Thread.sleep(i == 0 ? 650 : 300);
            RootController.RawFrame f = capture(ctrl);
            if (isChestSelectionDialog(f, ocr) || isPetBagFullDialog(f, ocr)) return f;
        }
        throw new SafetyStop("点击使用后未识别神秘礼包选择页或满包提示，不重复点击");
    }

    static boolean isSelectedChest(RootController.RawFrame f, int index, OcrHelper ocr) throws Exception {
        if (index < 0 || index >= CHEST_GRID_PTS.length || !isChestSelectionDialog(f, ocr)
                || !hasOneChestSelection(ocr.recognizeRegion(f, 110, 565, 500, 75, 2, 0).joined)
                || !"确定".equals(ocr.recognizeRegion(f, 435, 635, 195, 75, 2, 0).joined)) return false;
        // 只有目标格应出现选中后的金色边框，避免只看到“已选1个”就确认。
        for (int i = 0; i < CHEST_GRID_PTS.length; i++) {
            int[] center = CHEST_GRID_PTS[i];
            int gold = 0;
            for (int y = -55; y <= 55; y++) {
                for (int x = -55; x <= 55; x++) {
                    if (Math.abs(x) < 51 && Math.abs(y) < 51) continue;
                    int offset = ((center[1] + y) * f.width + center[0] + x) * 4;
                    int r = f.rgba[offset] & 255, g = f.rgba[offset + 1] & 255, b = f.rgba[offset + 2] & 255;
                    if (r >= 220 && g >= 170 && r > b + 10) gold++;
                }
            }
            if ((i == index) != (gold >= 1000)) return false;
        }
        return true;
    }

    // 比较头像内部，排除选中边框和右下角的数量，避免不同宠物因同为紫框和“20”而匹配。
    private static boolean samePortrait(RootController.RawFrame a, int[] from,
                                        RootController.RawFrame b, int[] to) {
        int similar = 0, bright = 0;
        for (int y = -41; y < 25; y += 2) {
            for (int x = -42; x < 42; x += 2) {
                int i = ((from[1] + y) * a.width + from[0] + x) * 4;
                int j = ((to[1] + y) * b.width + to[0] + x) * 4;
                int diff = 0;
                for (int c = 0; c < 3; c++) diff += Math.abs((a.rgba[i+c] & 255) - (b.rgba[j+c] & 255));
                if (diff <= 60) similar++;
                if ((b.rgba[j] & 255) + (b.rgba[j+1] & 255) + (b.rgba[j+2] & 255) > 300) bright++;
            }
        }
        return similar >= 42 * 33 * 0.85 && bright >= 100;
    }

    static boolean matchesUseConfirmation(RootController.RawFrame selected, int index,
                                          RootController.RawFrame dialog, OcrHelper ocr) throws Exception {
        if (index < 0 || index >= CHEST_GRID_PTS.length) return false;
        int[] grid = CHEST_GRID_PTS[index];
        int[] icon = {119, 370};
        return samePortrait(selected, grid, dialog, icon)
                && isUseConfirmation(dialog, ocr) && onlyOneUseIcon(dialog)
                && "确定".equals(ocr.recognizeRegion(dialog, 117, 1028, 187, 56, 2, 0).joined)
                && "取消".equals(ocr.recognizeRegion(dialog, 435, 1028, 187, 56, 2, 0).joined)
                && "20".equals(ocr.recognizeRegion(selected, grid[0] - 24, grid[1] + 20, 78, 34, 3, 4).joined)
                && "20".equals(ocr.recognizeRegion(dialog, icon[0] - 24, icon[1] + 20, 78, 34, 3, 4).joined);
    }

    static boolean isUseConfirmation(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        return "使用确认".equals(ocr.recognizeRegion(f, 232, 167, 249, 60, 2, 0).joined);
    }

    // 确认框里只有左上格应有物品。其余格子被暗色遮罩覆盖，若出现第二个亮图标或提示则停止。
    private static boolean onlyOneUseIcon(RootController.RawFrame f) {
        for (int y = 300; y < 1010; y += 4) {
            for (int x = 50; x < 680; x += 4) {
                if (x < 180 && y < 435) continue;
                int i = (y * f.width + x) * 4;
                if ((f.rgba[i] & 255) + (f.rgba[i+1] & 255) + (f.rgba[i+2] & 255) > 250) return false;
            }
        }
        return true;
    }

    private void verifyChestResult(DeviceController ctrl, OcrHelper ocr, String seriesName, String seriesId,
                                   String targetPetName, int before) throws Exception {
        for (int i = 0; i < 5; i++) {
            Thread.sleep(i == 0 ? 1050 : 350);
            RootController.RawFrame f = capture(ctrl);
            if (isPetBagFullDialog(f, ocr)) throw new SafetyStop("开包确认后提示满包，请核对消耗");
            if (isUseConfirmation(f, ocr) || isChestSelectionDialog(f, ocr)) continue;
            String result = readMidDialogText(f, ocr);
            if (result.matches(".*获得.*" + Pattern.quote(targetPetName) + "[×xX*]?20(?![0-9]).*")) {
                int[] button = ocr.findDialogButton(f, 245, 580, 230, 530);
                if (button == null || Math.abs(button[0] - 360) > 45
                        || !"确定".equals(ocr.recognizeRegion(f, 275, button[1] - 30, 170, 60, 2, 0).joined)) {
                    throw new SafetyStop("已获得目标宠物，未识别居中确定按钮");
                }
                active(ctrl).tap(button[0], button[1]);
                Thread.sleep(750);
                return;
            }
            if (!isItemBagPage(f, ocr) || before <= 1) continue;
            ChestRow after = readChestRow(f, ocr, seriesName, seriesId);
            if (after == null || after.stock != before - 1) continue;
            RootController.RawFrame latest = capture(ctrl);
            if (sameChestRow(f, latest, after, readChestRow(latest, ocr, seriesName, seriesId))) {
                log("已核对「" + seriesName + "」数量 " + before + " → " + after.stock);
                return;
            }
        }
        throw new SafetyStop("已点击使用确认，未核实开包结果，请检查背包，不重复确认");
    }

    private boolean isPetBagFullDialog(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        String mid = readMidDialogText(f, ocr);
        OcrHelper.OcrResultBox lowMid = ocr.recognizeRegion(f, 80, 480, 560, 220, 2, 0);
        String s = mid + " " + lowMid.joined;
        return s.contains("宠物背包已满") || s.contains("背包已满")
                || s.contains("宠物上限") || s.contains("宠物已满")
                || s.contains("清理背包");
    }

    /**
     * 处理开自选包触发的「宠物背包已满」弹窗：直点弹窗「出售」秒跳出售页，严格筛选毕业宠并批量出售不达标宠。
     * 返回 true 表示清包成功可继续开下一轮；false 表示已停止（关闭自动出售或背包全满毕业宠）。
     */
    private boolean handleChestBagFullAndClean(DeviceController ctrl, OcrHelper ocr, PetConfig cfg,
                                               RootController.RawFrame dialogFrame) throws Exception {
        log("宠物背包已满！直点弹窗「出售」秒进出售页严格筛选毕业宠并清空不达标宠...");
        setStatus("开自选包: 满包筛选清理中...");
        enterSellFromFullDialog(ctrl, ocr, dialogFrame);
        int beforeSold = totalSold;
        int beforeKept = totalKept + totalProtectedExisting;
        processSellListUnified(ctrl, ocr, cfg, cfg.autoSellTrash, false, false);
        if (!running.get()) return false;
        if (!cfg.autoSellTrash) {
            log("已关闭自动出售，毕业宠已鉴定改名上锁，安全停止。");
            return false;
        }
        int deltaSold = totalSold - beforeSold;
        int deltaKept = (totalKept + totalProtectedExisting) - beforeKept;
        log("本轮清包完成：出售 " + deltaSold + " 只不达标宠，新保留 " + deltaKept + " 只毕业宠");
        if (deltaSold <= 0) {
            log("⚠ 本轮清包未售出任何宠物（背包可能已全为已保护毕业宠），已安全停止！");
            return false;
        }
        return true;
    }

    private boolean ensureInItemBag(DeviceController ctrl, OcrHelper ocr) throws Exception {
        ensureInGame(ctrl, ocr);
        for (int attempt = 0; attempt < 3 && running.get(); attempt++) {
            RootController.RawFrame cur = capture(ctrl);
            if (isUseConfirmation(cur, ocr)) {
                throw new SafetyStop("存在未完成的使用确认，无法核实来源，请手动检查");
            }
            if (isPetDetailModalOpen(cur, ocr)) {
                closePetDetailModal(ctrl, ocr);
                cur = capture(ctrl);
            }
            // 关闭可能残留的「神秘礼包」弹窗
            OcrHelper.OcrResultBox chestChk = ocr.recognizeRegion(cur, 180, 225, 360, 80, 2, 0);
            if (chestChk.joined.contains("神秘礼包")) {
                active(ctrl).tap(CHEST_BACK_BTN[0], CHEST_BACK_BTN[1]);
                Thread.sleep(700);
                cur = capture(ctrl);
            }
            if (isItemBagPage(cur, ocr)) {
                // 确保处于列表视图（列表视图右侧有「使用 / 全部领取」按钮；若处于九宫格视图则点「切换」）
                OcrHelper.OcrResultBox rightBtns = ocr.recognizeRegion(cur, 540, 240, 175, 810, 1, 0);
                if (!rightBtns.joined.contains("使用") && !rightBtns.joined.contains("领取")) {
                    active(ctrl).tap(ITEM_TOGGLE_VIEW[0], ITEM_TOGGLE_VIEW[1]);
                    Thread.sleep(900);
                }
                return true;
            }
            // 未知弹窗可能涉及购买或出售，不能点击通用确认键。
            exitPetSecretRealm(ctrl, ocr);
            active(ctrl).tap(NAV_HOME[0], NAV_HOME[1]);
            Thread.sleep(950);
            RootController.RawFrame hf = capture(ctrl);
            // 主页第 1 页「道具」文字位于 refY=620..670，「宠物」位于 780..830；用宽框 + mode=2 精准判断是否已在第 1 页
            OcrHelper.OcrResultBox homeP1 = ocr.recognizeRegion(hf, 340, 580, 195, 110, 2, 2);
            if (!homeP1.joined.contains("道具")) {
                OcrHelper.OcrResultBox homeP1b = ocr.recognizeRegion(hf, 340, 580, 195, 110, 2, 0);
                if (!homeP1b.joined.contains("道具")) {
                    active(ctrl).swipe(160, 760, 560, 760, 350);
                    Thread.sleep(750);
                }
            }
            if (!ocr.recognizeRegion(capture(ctrl), 340, 580, 195, 110, 2, 0).joined.contains("道具")) {
                throw new SafetyStop("未定位主页道具入口");
            }
            active(ctrl).tap(HOME_ITEM[0], HOME_ITEM[1]);
            Thread.sleep(1300);
        }
        return false;
    }

    private static boolean isItemBagPage(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        int[] modes = {2, 0};
        for (int mode : modes) {
            OcrHelper.OcrResultBox tab = ocr.recognizeRegion(f, 5, 145, 290, 72, 2, mode);
            OcrHelper.OcrResultBox tog = ocr.recognizeRegion(f, 435, 145, 275, 72, 2, mode);
            boolean hasTab = tab.joined.contains("道具");
            boolean hasTog = tog.joined.contains("切换") || tog.joined.contains("扩充");
            if (hasTab && hasTog) return true;
        }
        return false;
    }

    // 排除顶栏倒计时和底栏跑马灯。拖动结束不等于游戏内惯性滚动结束。
    static boolean stableItemList(RootController.RawFrame a, RootController.RawFrame b) {
        return FrameAnalyzer.regionDiffRatio(a, b, 145, 245, 545, 800) < 0.005;
    }

    private RootController.RawFrame awaitStableItemList(DeviceController ctrl, OcrHelper ocr) throws Exception {
        RootController.RawFrame prev = capture(ctrl);
        int stablePairs = 0;
        for (int attempt = 0; attempt < 16; attempt++) {
            Thread.sleep(180);
            RootController.RawFrame next = capture(ctrl);
            stablePairs = stableItemList(prev, next) ? stablePairs + 1 : 0;
            if (stablePairs >= 2) {
                if (!isItemBagPage(next, ocr)) throw new SafetyStop("等待道具列表时页面发生变化");
                return next;
            }
            prev = next;
        }
        throw new SafetyStop("道具列表仍在移动，不点击使用");
    }

    private int findAndTapPetChestUse(DeviceController ctrl, OcrHelper ocr, String seriesName, String seriesId) throws Exception {
        // 先确保在第 1 页（自选包通常排在第 1 页最顶部）
        RootController.RawFrame f = awaitStableItemList(ctrl, ocr);
        for (int back = 0; back < 8 && running.get(); back++) {
            int[] pi = readPageInfo(f, ocr);
            if (pi[0] <= 1) break;
            active(ctrl).swipe(100, 650, 620, 650, 240);
            Thread.sleep(850);
            f = awaitStableItemList(ctrl, ocr);
        }

        int knownTotalPages = 1;
        for (int page = 1; page <= 12 && running.get(); page++) {
            int[] pi = readPageInfo(f, ocr);
            if (pi[1] > knownTotalPages) knownTotalPages = pi[1];

            for (int scroll = 0; scroll <= 6 && running.get(); scroll++) {
                ChestRow row = readChestRow(f, ocr, seriesName, seriesId);
                if (row != null) {
                    RootController.RawFrame fresh = capture(ctrl);
                    ChestRow checked = readChestRow(fresh, ocr, seriesName, seriesId);
                    if (!sameChestRow(f, fresh, row, checked) || !stableItemList(fresh, capture(ctrl))) {
                        throw new SafetyStop("自选包所在行、数量或使用按钮变化，不点击使用");
                    }
                    active(ctrl).tap(620, checked.titleY + 54);
                    return checked.stock;
                }
                // 向下滚动寻找更多道具行
                if (scroll == 6) break;
                RootController.RawFrame prevF = f;
                active(ctrl).heldDrag(360, 820, 360, 560, 550, 260);
                Thread.sleep(600);
                f = awaitStableItemList(ctrl, ocr);
                if (stableItemList(prevF, f)) break;
            }

            if (page >= knownTotalPages) break;
            active(ctrl).swipe(620, 650, 100, 650, 240);
            Thread.sleep(1000);
            f = awaitStableItemList(ctrl, ocr);
        }
        checkRunning();
        throw new SafetyStop("未能定位并核实「" + seriesName + "」，请检查道具列表");
    }

    static final class ChestRow {
        final int titleY, stock;
        ChestRow(int titleY, int stock) {
            this.titleY = titleY;
            this.stock = stock;
        }
    }

    static boolean sameChestRow(RootController.RawFrame a, RootController.RawFrame b,
                                ChestRow first, ChestRow second) {
        return first != null && second != null && first.stock > 0 && first.stock == second.stock
                && Math.abs(first.titleY - second.titleY) <= 3 && stableItemList(a, b)
                && FrameAnalyzer.regionDiffRatio(a, b, 35, first.titleY - 17, 650, 116) < 0.005;
    }

    static ChestRow readChestRow(RootController.RawFrame f, OcrHelper ocr, String seriesName,
                                 String seriesId) throws Exception {
        // 同名说明行位于标题下方约45像素。用独立绿色编号锚定标题行，再核实同行名称和使用按钮。
        if (!isItemBagPage(f, ocr) || seriesId.isEmpty()) return null;
        for (int mode : new int[]{4, 0}) {
            OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, 475, 230, 220, 700, 1, mode);
            if (box.rawText == null) continue;
            for (Text.TextBlock block : box.rawText.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    if (line.getBoundingBox() == null) continue;
                    String txt = OcrHelper.normalize(line.getText());
                    if (!txt.matches(".*(?<![0-9])" + Pattern.quote(seriesId) + "(?![0-9]).*")) continue;
                    // 增强通道在识别前添加了 20 像素白边，坐标需还原。
                    int y = 230 + line.getBoundingBox().centerY() - (mode == 0 ? 0 : 20);
                    if (y < 250 || y + 54 > 860) continue;
                    if (!seriesName.equals(ocr.recognizeRegion(f, 150, y - 20, 305, 40, 2, 0).joined)
                            || !"使用".equals(ocr.recognizeRegion(f, 555, y + 26, 130, 56, 2, 0).joined)) {
                        throw new SafetyStop("自选包编号对应的标题或使用按钮不符");
                    }
                    for (int scale : new int[]{3, 2}) {
                        String raw = ocr.recognizeRegion(f, 78, y + 64, 66, 29, scale, 0).joined;
                        int stock = chestStock(f, y, raw);
                        if (stock > 0) return new ChestRow(y, stock);
                    }
                    throw new SafetyStop("未识别道具自选包数量");
                }
            }
        }
        return null;
    }

    // 图标右下角数字右对齐，字距约13像素。ML Kit 有时把整串 99 倒读为 66。
    // 从实际白色笔画定位基线，逐位验证环在上还是下。只接受原读数或完整倒转能解释的读数。
    static int chestStock(RootController.RawFrame f, int titleY, String raw) {
        if (!raw.matches("[1-9][0-9]{0,3}")) return -1;
        if (!raw.contains("6") && !raw.contains("9")) return Integer.parseInt(raw);
        StringBuilder upright = new StringBuilder(raw);
        for (int i = raw.length() - 1; i >= 0; i--) {
            if (raw.charAt(i) != '6' && raw.charAt(i) != '9') continue;
            int cx = 133 - 13 * (raw.length() - 1 - i);
            int base = titleY + 90;
            while (base > titleY + 80 && whiteSpan(f, cx, base) < 1) base--;
            if (base <= titleY + 80) return -1;
            int top = 0, bottom = 0;
            for (int d = 2; d <= 5; d++) {
                if (whiteSpan(f, cx, base - d - 8) >= 7) top++;
                if (whiteSpan(f, cx, base - d) >= 7) bottom++;
            }
            if (top >= 3 && bottom <= 1) upright.setCharAt(i, '9');
            else if (bottom >= 3 && top <= 1) upright.setCharAt(i, '6');
            else return -1;
        }
        if (raw.contentEquals(upright)) return Integer.parseInt(raw);
        if (!raw.matches("[69]+")) return -1;
        for (int i = 0; i < raw.length(); i++) {
            if (raw.charAt(i) == upright.charAt(raw.length() - 1 - i)) return -1;
        }
        return Integer.parseInt(upright.toString());
    }

    private static int whiteSpan(RootController.RawFrame f, int cx, int y) {
        int left = cx + 6, right = cx - 6;
        for (int x = cx - 6; x < cx + 6; x++) {
            int i = (f.width * y + x) * 4;
            if ((f.rgba[i] & 255) > 145 && (f.rgba[i + 1] & 255) > 145 && (f.rgba[i + 2] & 255) > 145) {
                left = Math.min(left, x);
                right = x;
            }
        }
        return right - left;
    }

    // ==================== 复检已保护 1 级宠（不符严格毕业口径自动取消保护，严防误碰高等级/已上阵宠！） ====================
    private void pruneNonQualifyingProtectedPets(DeviceController ctrl, OcrHelper ocr, PetConfig cfg) throws Exception {
        if (!enterPetBagTab(ctrl, ocr)) {
            throw new SafetyStop("未能进入宠物背包页");
        }
        if (!cfg.autoSellTrash) log("自动出售已关闭，本次仅复检，不解锁");
        log("=== 开始逐页复检「宠物」背包内所有已保护 1 级宠（高等级/已上阵宠绝对跳过） ===");

        // 确保从第 1 页开始扫描
        for (int back = 0; back < 15 && running.get(); back++) {
            RootController.RawFrame tf = capture(ctrl);
            int[] pi = readPageInfo(tf, ocr);
            if (pi[0] <= 1) break;
            active(ctrl).swipe(100, 650, 620, 650, 240);
            Thread.sleep(900);
        }
        Thread.sleep(500);

        int knownTotalPages = 1;
        int expectedPage = 1;
        for (int pageGuard = 0; pageGuard < 25 && running.get(); pageGuard++) {
            RootController.RawFrame topF = capture(ctrl);
            int[] pInfo = readPageInfo(topF, ocr);
            if (pInfo[1] > knownTotalPages) knownTotalPages = pInfo[1];
            if (pInfo[1] <= 1 && knownTotalPages > 1) {
                Thread.sleep(400);
                topF = capture(ctrl);
                pInfo = readPageInfo(topF, ocr);
                if (pInfo[1] > knownTotalPages) knownTotalPages = pInfo[1];
            }
            int curPage = (pInfo[1] > 1 || knownTotalPages <= 1) ? pInfo[0] : expectedPage;
            int totalPages = Math.max(knownTotalPages, pInfo[1]);
            expectedPage = curPage + 1;
            log("📖 复检宠物背包第 " + curPage + "/" + totalPages + " 页...");
            setStatus("复检已锁宠 " + curPage + "/" + totalPages + " (留" + totalKept + " 解锁" + totalPrunedUnlocked + ")");

            int prevBottomInspectedCy = -1;
            int[] prevSb = null;
            RootController.RawFrame prevFrame = null;
            RootController.RawFrame f = topF;

            for (int scroll = 0; scroll < 16 && running.get(); scroll++) {
                int[] curSb = measureScrollbarBounds(f);
                int dy = 0;
                int newRowMinCy = 0;
                if (scroll > 0 && prevFrame != null) {
                    int[] dyRes = measureVerticalScrollDelta(prevFrame, f, prevSb, curSb, scroll == 1);
                    dy = dyRes[0];
                    if (dy < 15) break;
                    newRowMinCy = prevBottomInspectedCy - dy + 55;
                }

                List<Integer> rowYs = findParchmentCardCenters(f, 315, 1075);
                List<Integer> targetYs = new ArrayList<>();
                for (int cy : rowYs) {
                    if (isSafeRow(cy) && cy > newRowMinCy) targetYs.add(cy);
                }
                if (scroll > 0 && !targetYs.isEmpty() && (targetYs.get(0) - newRowMinCy) > 155) {
                    Thread.sleep(500);
                    f = capture(ctrl);
                    List<Integer> retryYs = findParchmentCardCenters(f, 315, 1075);
                    List<Integer> retryTargets = new ArrayList<>();
                    for (int cy : retryYs) {
                        if (isSafeRow(cy) && cy > newRowMinCy) retryTargets.add(cy);
                    }
                    if (retryTargets.size() > targetYs.size()) targetYs = retryTargets;
                }

                int curBottomInspectedCy = (scroll > 0) ? (prevBottomInspectedCy - dy) : -1;
                for (int cy : targetYs) {
                    if (!running.get()) return;
                    curBottomInspectedCy = Math.max(curBottomInspectedCy, cy);

                    // 1) 未上锁的宠跳过（下一步进出售页统一鉴定清理）
                    if (!hasGoldenLockIcon(f, cy)) continue;

                    String rowName = readRowName(f, ocr, cy);
                    if (!PetConfig.isSafeDefaultTrashName(rowName)) continue;

                    // 3) 检查是否已上阵/队列中
                    OcrHelper.OcrResultBox rightInfo = ocr.recognizeRegion(f, 410, Math.max(310, cy - 55), 165, 105, 2, 0);
                    if (rightInfo.joined.contains("已上阵") || rightInfo.joined.contains("队列")) continue;

                    // 4) 点开详情卡做精确等级 + 8 属性终审
                    active(ctrl).tap(95, cy);
                    Thread.sleep(820);
                    RootController.RawFrame df = capture(ctrl);
                    if (!isPetDetailModalOpen(df, ocr)) throw new SafetyStop("未识别宠物详情");

                    int detailLv = readDetailPetLevel(df, ocr);
                    String detailName = readDetailPetName(df, ocr);
                    if (detailLv != 1 || !PetConfig.matchesDefaultName(rowName, detailName)) {
                        log("跳过等级或原名未核实的宠物「" + detailName + "」");
                        closePetDetailModal(ctrl, ocr);
                        continue;
                    }

                    Map<String, Integer> stats = parsePetDetailStats(df, ocr);
                    if (!PetConfig.hasValidLevelOneStats(stats)) {
                        log("⚠ 属性读取不完整(" + stats.size() + "条)，保守保留 [" + detailName + "]");
                        closePetDetailModal(ctrl, ocr);
                        continue;
                    }
                    String series = readPetSeries(df, ocr);
                    totalInspected++;
                    PetConfig.PetEvalResult ev = PetConfig.evaluatePet(stats, series, cfg);
                    String serTag = !ev.series.isEmpty() ? ("[" + ev.series + "]") : "";

                    if (ev.keep) {
                        totalKept++;
                        log("✔ 达标毕业宠保留 " + serTag + "[" + detailName + "] " + ev.reason + " (" + ev.statsSummary + ")");
                        closePetDetailModal(ctrl, ocr);
                    } else {
                        if (cfg.autoSellTrash && PetConfig.verifiedForRemoval(detailName, series, stats)
                                && setProtection(ctrl, ocr, false)) {
                            totalPrunedUnlocked++;
                            pendingPrune.add(petFingerprint(detailName, stats));
                            log("已解锁不达标原名宠「" + detailName + "」 " + ev.reason);
                        }
                        closePetDetailModal(ctrl, ocr);
                    }
                }

                prevBottomInspectedCy = curBottomInspectedCy;
                prevSb = curSb;
                prevFrame = capture(ctrl);
                active(ctrl).heldDrag(360, 820, 360, 610, 620, 350);
                Thread.sleep(750);
                f = capture(ctrl);
            }

            if (curPage >= totalPages) break;
            active(ctrl).swipe(620, 650, 100, 650, 240);
            Thread.sleep(1450);
        }

        log("✔ 已锁宠复检完成：保留毕业宠 " + totalKept + " 只，已取消保护不达标 1 级宠 " + totalPrunedUnlocked + " 只！");
    }

    private static String petFingerprint(String name, Map<String, Integer> stats) {
        return name + new java.util.TreeMap<>(stats);
    }

    static boolean isSafeRow(int cy) {
        return cy >= 350 && cy <= 860;
    }

    // ==================== 核心引擎：直接在「出售」列表逐只点头像鉴定 + 改名上锁 + 批量出售 ====================
    /**
     * 为什么直接在「出售」页筛选？
     * 1) 游戏「出售」页自动剔除所有已上锁(卡牌保护)与已上阵宠物，只显示未锁定的待处理宠物，效率提升 5~10 倍！
     * 2) 点击任意宠物左侧头像 (x=95, cy) 可直接弹出完整「宠物详情」卡，支持看 8 属性 + 改名 + 点「卡牌保护」；
     * 3) 出售前先清空游戏预勾选，再按完整属性、等级和原名逐只勾选，每次核对选中数。
     */
    private void processSellListUnified(DeviceController ctrl, OcrHelper ocr, PetConfig cfg,
                                        boolean allowSell, boolean protectNamedOnly, boolean pruneOnly) throws Exception {
        if (!enterPetSellPage(ctrl, ocr)) {
            throw new SafetyStop("未能进入宠物出售页");
        }
        String modeTag = protectNamedOnly ? "一键保护已有极品宠"
                : (pruneOnly ? "毕业复检批量出售不达标1级宠"
                : (allowSell ? "出售页识宠+改名保护+批量出售" : "出售页仅识宠改名保护(不出售)"));
        log("进入「出售」列表（自动排除已上锁宠），模式：" + modeTag);

        boolean restart = true;
        int maxBatches = 25;
        for (int batch = 0; batch < maxBatches && running.get(); batch++) {
            if (restart) rewindSellPages(ctrl, ocr);
            restart = true;
            if (allowSell) clearPreselection(ctrl, ocr);
            RootController.RawFrame topF = capture(ctrl);
            if (!isPetSellPage(topF, ocr)) throw new SafetyStop("已离开宠物出售页");
            int[] pInfo = readPageInfo(topF, ocr);
            int curPage = pInfo[0], totalPages = Math.max(1, pInfo[1]);
            List<SellRowItem> initialRows = detectSellRows(topF, ocr, 0);
            if (initialRows.isEmpty()) {
                log("✔ 出售列表已空（无更多未锁定宠物）");
                break;
            }
            setStatus((protectNamedOnly ? "加保护" : "出售页识宠")
                    + " " + curPage + "/" + totalPages + " (留" + totalKept + " 锁" + totalProtectedExisting + " 卖" + totalSold + ")");

            int verifiedTrashCount = 0;
            List<String> unselectedPrune = new ArrayList<>(pendingPrune);
            boolean needRefresh = false;
            int prevBottomInspectedCy = -1;
            int[] prevSb = null;
            RootController.RawFrame prevFrame = null;
            RootController.RawFrame f = topF;

            for (int scroll = 0; scroll < 16 && running.get(); scroll++) {
                int[] curSb = measureScrollbarBounds(f);
                int dy = 0;
                int expDy = -1;
                int newRowMinCy = 0;
                if (scroll > 0 && prevFrame != null) {
                    int[] dyRes = measureVerticalScrollDelta(prevFrame, f, prevSb, curSb, scroll == 1);
                    dy = dyRes[0];
                    expDy = dyRes[1];
                    if (dy < 15) {
                        break; // 已触底
                    }
                    // +55px 精准落在旧卡(prevBottomInspectedCy - dy)与下张未检卡(+124px)的正中间！
                    newRowMinCy = prevBottomInspectedCy - dy + 55;
                }

                List<SellRowItem> rows = (scroll == 0) ? initialRows : detectSellRows(f, ocr, newRowMinCy);
                // 若新屏首张卡与 minCy 间隔异常大 (>155px，正常约 65..125px)，说明中间可能被瞬态提示/动画遮挡了一张卡，静置重拍一次补全！
                if (scroll > 0 && !rows.isEmpty() && (rows.get(0).cy - newRowMinCy) > 155) {
                    Thread.sleep(500);
                    f = capture(ctrl);
                    List<SellRowItem> retryRows = detectSellRows(f, ocr, newRowMinCy);
                    if (retryRows.size() > rows.size()) {
                        rows = retryRows;
                    }
                }
                int curBottomInspectedCy = (scroll > 0) ? (prevBottomInspectedCy - dy) : -1;
                if (scroll == 0 || rows.size() > 0) {
                    StringBuilder cyList = new StringBuilder();
                    for (SellRowItem rr : rows) {
                        if (cyList.length() > 0) cyList.append(',');
                        cyList.append(rr.cy);
                    }
                    String sbStr = curSb != null ? (curSb[0] + ".." + curSb[1] + "(h=" + curSb[3] + ")") : "none";
                    String dyStr = expDy > 0 ? (dy + "(exp=" + expDy + ")") : String.valueOf(dy);
                    log("  [屏#" + scroll + "] dy=" + dyStr + " sb=" + sbStr + " minCy=" + newRowMinCy + " 检" + rows.size() + "只[" + cyList + "]");
                }
                for (SellRowItem r : rows) {
                    if (!running.get()) return;
                    if (r.cy <= newRowMinCy) continue;
                    curBottomInspectedCy = Math.max(curBottomInspectedCy, r.cy);

                    if (r.locked || r.checked && allowSell) continue;
                    if (protectNamedOnly && !PetConfig.isCustomKeeperName(r.name)) continue;

                    active(ctrl).tap(95, r.cy);
                    Thread.sleep(820);
                    RootController.RawFrame detail = capture(ctrl);
                    if (!isPetDetailModalOpen(detail, ocr)) {
                        throw new SafetyStop("未识别宠物详情，已取消本批操作");
                    }
                    String name = readDetailPetName(detail, ocr);
                    if (protectNamedOnly || !PetConfig.matchesDefaultName(r.name, name)) {
                        if (!pruneOnly && (protectNamedOnly || cfg.autoProtect) && PetConfig.isCustomKeeperName(name)
                                && setProtection(ctrl, ocr, true)) {
                            totalProtectedExisting++;
                            log("已保护已有命名宠「" + name + "」");
                            needRefresh = true;
                        }
                        closePetDetailModal(ctrl, ocr);
                        if (needRefresh) break;
                        continue;
                    }
                    int level = readDetailPetLevel(detail, ocr);
                    if (level != 1) {
                        if (!pruneOnly && level > 1 && cfg.autoProtect && setProtection(ctrl, ocr, true)) {
                            totalProtectedExisting++;
                            needRefresh = true;
                        }
                        closePetDetailModal(ctrl, ocr);
                        if (needRefresh) break;
                        continue;
                    }

                    Map<String, Integer> stats = parsePetDetailStats(detail, ocr);
                    if (!PetConfig.hasValidLevelOneStats(stats)) {
                        log("跳过属性不全或数值不符抽宠规则的「" + name + "」 " + stats);
                        closePetDetailModal(ctrl, ocr);
                        continue;
                    }
                    if (pruneOnly && !unselectedPrune.remove(petFingerprint(name, stats))) {
                        closePetDetailModal(ctrl, ocr);
                        continue;
                    }
                    totalInspected++;
                    PetConfig.PetEvalResult ev = PetConfig.evaluatePet(stats, readPetSeries(detail, ocr), cfg);
                    log("鉴定「" + name + "」 " + ev.reason + " " + ev.qualityTag + " " + ev.statsSummary);
                    if (ev.keep) {
                        totalKept++;
                        if (cfg.autoRename && !ev.suggestedName.isEmpty()) {
                            needRefresh = renamePetInDetail(ctrl, ocr, ev.suggestedName);
                        }
                        if (cfg.autoProtect && setProtection(ctrl, ocr, true)) needRefresh = true;
                        closePetDetailModal(ctrl, ocr);
                        // 改名、加锁可能导致游戏重排列表，旧行坐标与勾选数均作废。
                        if (needRefresh) break;
                        continue;
                    }
                    closePetDetailModal(ctrl, ocr);
                    if (!allowSell || !PetConfig.verifiedForRemoval(name, ev.series, stats)) continue;
                    selectVerifiedPet(ctrl, ocr, f, r, verifiedTrashCount);
                    verifiedTrashCount++;
                    if (verifiedTrashCount == 20) break;
                }
                if (needRefresh || verifiedTrashCount == 20) break;

                // 更新本屏实际最底已检卡位置；保留刚滚完且完全静止后截到的 curSb（避免点详情页期间绿条淡出失真）
                prevBottomInspectedCy = curBottomInspectedCy;
                prevSb = curSb;
                prevFrame = capture(ctrl);
                active(ctrl).heldDrag(360, 820, 360, 610, 620, 350);
                Thread.sleep(750);
                f = capture(ctrl);
            }

            if (needRefresh) {
                if (!reenterPetSellPage(ctrl, ocr)) throw new SafetyStop("宠物出售页刷新失败");
                continue;
            }
            if (allowSell && verifiedTrashCount > 0) {
                confirmSale(ctrl, ocr, verifiedTrashCount);
                if (pruneOnly) {
                    pendingPrune.clear();
                    pendingPrune.addAll(unselectedPrune);
                    if (pendingPrune.isEmpty()) break;
                }
                continue;
            }
            if (curPage >= totalPages) break;
            restart = false;
            active(ctrl).swipe(620, 650, 100, 650, 240);
            Thread.sleep(900);
        }

        if (isPetSellPage(capture(ctrl), ocr)) {
            active(ctrl).tap(BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(750);
        }
    }

    int selectedCount(RootController.RawFrame frame, OcrHelper ocr) throws Exception {
        int regular = parseCount(ocr.recognizeRegion(frame, 140, 1172, 155, 58, 2, 0).joined);
        int bright = parseCount(ocr.recognizeRegion(frame, 140, 1172, 155, 58, 2, 2).joined);
        if (regular < 0 || regular > 20 || regular != bright) throw new SafetyStop("出售勾选数无法核实");
        return regular;
    }

    // 实机进入时可能停在 6/6 并跨页预选 20 只，不能把当前页当作完整列表。
    private void rewindSellPages(DeviceController ctrl, OcrHelper ocr) throws Exception {
        for (int attempt = 0; attempt < 25; attempt++) {
            RootController.RawFrame frame = capture(ctrl);
            if (!isPetSellPage(frame, ocr)) throw new SafetyStop("未核实宠物出售页");
            int[] page = readPageInfo(frame, ocr);
            if (page[0] == 1) return;
            active(ctrl).swipe(100, 725, 650, 725, 310);
            Thread.sleep(900);
        }
        throw new SafetyStop("无法回到出售列表第一页");
    }

    /** 游戏进入出售页会预勾选最多 20 只。必须先归零，防止漏行和滚动重叠导致数量碰巧一致。 */
    private void clearPreselection(DeviceController ctrl, OcrHelper ocr) throws Exception {
        RootController.RawFrame frame = capture(ctrl);
        if (!isPetSellPage(frame, ocr)) throw new SafetyStop("未核实宠物出售页");
        int remaining = selectedCount(frame, ocr);
        if (remaining == 0) return;
        int scrolls = 0;
        int pages = 0;
        while (remaining > 0) {
            for (int cy : findParchmentCardCenters(frame, 315, 1075)) {
                if (!isCheckboxGreenChecked(frame, 632, cy)) continue;
                active(ctrl).tap(632, cy);
                Thread.sleep(320);
                frame = capture(ctrl);
                if (isCheckboxGreenChecked(frame, 632, cy) || selectedCount(frame, ocr) != remaining - 1) {
                    throw new SafetyStop("无法逐只清空游戏预勾选");
                }
                if (--remaining == 0) break;
            }
            if (remaining == 0) break;
            if (++scrolls > 16) {
                throw new SafetyStop("仍有未核实的预勾选");
            }
            RootController.RawFrame previous = frame;
            active(ctrl).heldDrag(360, 820, 360, 610, 620, 350);
            Thread.sleep(750);
            frame = capture(ctrl);
            if (!isPetSellPage(frame, ocr)) throw new SafetyStop("已离开宠物出售页");
            if (FrameAnalyzer.regionDiffRatio(previous, frame, 40, 315, 640, 720) < 0.01) {
                int[] page = readPageInfo(frame, ocr);
                if (page[0] >= page[1] || ++pages > 24) throw new SafetyStop("仍有未定位的预勾选");
                active(ctrl).swipe(620, 725, 100, 725, 310);
                Thread.sleep(900);
                frame = capture(ctrl);
                if (!isPetSellPage(frame, ocr) || readPageInfo(frame, ocr)[0] != page[0] + 1
                        || selectedCount(frame, ocr) != remaining) throw new SafetyStop("翻页后无法核实勾选状态");
                scrolls = 0;
            }
        }
        for (int i = 0; i < scrolls; i++) {
            active(ctrl).heldDrag(360, 440, 360, 800, 620, 350);
            Thread.sleep(600);
        }
        if (pages > 0) rewindSellPages(ctrl, ocr);
        if (selectedCount(capture(ctrl), ocr) != 0) throw new SafetyStop("预勾选尚未归零");
    }

    private void selectVerifiedPet(DeviceController ctrl, OcrHelper ocr, RootController.RawFrame list,
                                   SellRowItem row, int verified) throws Exception {
        RootController.RawFrame before = capture(ctrl);
        // 相邻行可能同名、同头像。复核技能图标和战力，避免关闭详情后错选其他宠物。
        if (!isPetSellPage(before, ocr) || selectedCount(before, ocr) != verified
                || FrameAnalyzer.regionDiffRatio(list, before, 155, row.cy + 4, 380, 44) > 0.02
                || !PetConfig.matchesDefaultName(row.name, readRowName(before, ocr, row.cy))
                || hasGoldenLockIcon(before, row.cy) || isCheckboxGreenChecked(before, 632, row.cy)) {
            throw new SafetyStop("返回出售列表后卡片或已选数量变化");
        }
        active(ctrl).tap(632, row.cy);
        Thread.sleep(350);
        RootController.RawFrame after = capture(ctrl);
        if (!isCheckboxGreenChecked(after, 632, row.cy) || selectedCount(after, ocr) != verified + 1) {
            throw new SafetyStop("无法确认指定宠物已勾选");
        }
    }

    static boolean canConfirmSale(int selected, int verified) {
        return verified > 0 && verified <= 20 && selected == verified;
    }

    private void confirmSale(DeviceController ctrl, OcrHelper ocr, int verified) throws Exception {
        RootController.RawFrame frame = capture(ctrl);
        if (!isPetSellPage(frame, ocr) || !canConfirmSale(selectedCount(frame, ocr), verified)
                || !ocr.recognizeRegion(frame, 553, 1145, 165, 105, 2, 0).joined.contains("确定")) {
            throw new SafetyStop("出售数量或确定按钮未核实");
        }
        active(ctrl).tap(SELL_CONFIRM_BTN[0], SELL_CONFIRM_BTN[1]);
        Thread.sleep(1000);
        RootController.RawFrame confirm = capture(ctrl);
        String title = ocr.recognizeRegion(confirm, 180, 165, 360, 90, 2, 0).joined;
        String ok = ocr.recognizeRegion(confirm, 100, 1010, 230, 85, 2, 0).joined;
        if (!title.contains("出售确认") || !ok.contains("确定")) throw new SafetyStop("未核实出售确认弹窗");
        active(ctrl).tap(SELL_MODAL_OK_BTN[0], SELL_MODAL_OK_BTN[1]);
        Thread.sleep(1600);
        RootController.RawFrame result = capture(ctrl);
        if (readMidDialogText(result, ocr).contains("出售成功")) {
            dismissDialogIfPresent(ctrl, ocr, result);
            Thread.sleep(800);
        } else if (!isPetSellPage(result, ocr)
                || ocr.recognizeRegion(result, 180, 165, 360, 90, 2, 0).joined.contains("出售确认")
                || FrameAnalyzer.regionDiffRatio(frame, result, 40, 315, 650, 750) < 0.02) {
            throw new SafetyStop("未核实出售结果，请检查背包");
        }
        totalSold += verified;
        log("本批出售 " + verified + " 只，累计 " + totalSold + " 只");
    }

    /**
     * 读取出售页最右侧亮绿色滚动条滑块 [minY, maxY, centerY, height]（x=706..718, refY=315..1065）；未显示时返回 null。
     */
    private int[] measureScrollbarBounds(RootController.RawFrame f) {
        if (f == null) return null;
        int fw = f.width, fh = f.height;
        byte[] px = f.rgba;
        int minY = 9999, maxY = -1;
        int yStart = Math.max(0, 315), yEnd = Math.min(fh - 1, 1065);
        for (int y = yStart; y <= yEnd; y += 2) {
            int off = y * fw * 4;
            boolean hit = false;
            for (int x = Math.max(0, fw - 14); x < fw - 1; x++) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                if (g > 105 && (g - r) > 22 && (g - b) > 22) {
                    hit = true;
                    break;
                }
            }
            if (hit) {
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            }
        }
        int h = maxY - minY;
        return (h > 30) ? new int[]{minY, maxY, (minY + maxY) / 2, h} : null;
    }

    /**
     * 基于右侧绿条精确比例公式 dy_est = dThumb * (710 / thumbHeight) 限定 ±48px 搜索窗口（严格小于单卡 124px 周期），
     * 再用左侧头像+技能图标纹理 SAD 精修至 ±1px；彻底消除连续同名同头像（白鹿/金钱龟/瑞凤）导致的周期错位跳行！
     * 返回 int[]{actualDy, expectedDy}。
     */
    private int[] measureVerticalScrollDelta(RootController.RawFrame prev, RootController.RawFrame cur,
                                             int[] prevSb, int[] curSb, boolean isFirstScroll) {
        if (prev == null || cur == null || prev.width != cur.width || prev.height != cur.height) {
            return new int[]{250, -1};
        }

        int fw = prev.width;
        byte[] p1 = prev.rgba, p2 = cur.rgba;
        // 采样区域覆盖左侧头像(45..155) + 独特双技能图标(155..270)，纵向覆盖 500..1025 (4 张卡)
        int patchY0 = 500, patchY1 = 1025;
        int x0 = 45, x1 = 270;

        // 先算 dy=0 的静止差异，真正触底时立刻返回 0
        long sadAt0 = Long.MAX_VALUE;
        {
            long sad = 0;
            int samples = 0;
            for (int y = patchY0; y <= patchY1; y += 6) {
                int off = y * fw * 4;
                for (int x = x0; x <= x1; x += 6) {
                    int i = off + x * 4;
                    sad += Math.abs((p1[i] & 0xFF) - (p2[i] & 0xFF))
                            + Math.abs((p1[i + 1] & 0xFF) - (p2[i + 1] & 0xFF))
                            + Math.abs((p1[i + 2] & 0xFF) - (p2[i + 2] & 0xFF));
                    samples += 3;
                }
            }
            if (samples > 0) sadAt0 = sad / samples;
        }
        if (sadAt0 <= 10) return new int[]{0, 0};

        // 实测校准：列表可视有效高度 710px，真实滑块高度 h≈216px -> 比例 710/216 = 3.287px/thumbPx（5 次实测最大误差仅 10px！）
        // 首次滚动前游戏画的是占位绿条（高度 406~646px），故 isFirstScroll 时直接用 curSb[0] - 319 作为精确滑块位移！
        int expectedDy = -1;
        if (curSb != null && curSb[3] >= 40) {
            if (isFirstScroll) {
                int dThumb = curSb[0] - 319;
                if (dThumb > 2) {
                    expectedDy = (int) Math.round(dThumb * (710.0 / curSb[3]));
                }
            } else if (prevSb != null && prevSb[3] >= 40 && Math.abs(prevSb[3] - curSb[3]) <= 25) {
                int dThumb = curSb[0] - prevSb[0];
                if (dThumb <= 2) {
                    if (sadAt0 <= 16) return new int[]{0, 0};
                } else {
                    expectedDy = (int) Math.round(dThumb * (710.0 / curSb[3]));
                }
            }
        }

        int minSearch, maxSearch;
        if (expectedDy > 0) {
            // 严格限制在 expectedDy ± 38px 内（总宽 76px << 单卡 124px），数学上彻底杜绝错配到上/下一张同名卡！
            minSearch = Math.max(12, expectedDy - 38);
            maxSearch = Math.min(580, expectedDy + 38);
        } else {
            minSearch = 180;
            maxSearch = 460;
        }

        int bestDy = (expectedDy > 0) ? expectedDy : 350;
        long bestSad = Long.MAX_VALUE;
        for (int dy = minSearch; dy <= maxSearch; dy += 4) {
            long sad = 0;
            int samples = 0;
            for (int y = patchY0; y <= patchY1; y += 6) {
                int y2 = y - dy;
                if (y2 < 318) continue;
                int off1 = y * fw * 4;
                int off2 = y2 * fw * 4;
                for (int x = x0; x <= x1; x += 6) {
                    int i1 = off1 + x * 4;
                    int i2 = off2 + x * 4;
                    sad += Math.abs((p1[i1] & 0xFF) - (p2[i2] & 0xFF))
                            + Math.abs((p1[i1 + 1] & 0xFF) - (p2[i2 + 1] & 0xFF))
                            + Math.abs((p1[i1 + 2] & 0xFF) - (p2[i2 + 2] & 0xFF));
                    samples += 3;
                }
            }
            if (samples == 0) continue;
            long avg = sad / samples;
            if (avg < bestSad) {
                bestSad = avg;
                bestDy = dy;
            }
        }
        if (bestSad > 35) return new int[]{(expectedDy > 0) ? expectedDy : 0, expectedDy};

        int refinedDy = bestDy;
        long refinedSad = bestSad;
        for (int dy = Math.max(minSearch, bestDy - 3); dy <= Math.min(maxSearch, bestDy + 3); dy++) {
            long sad = 0;
            int samples = 0;
            for (int y = patchY0; y <= patchY1; y += 4) {
                int y2 = y - dy;
                if (y2 < 318) continue;
                int off1 = y * fw * 4;
                int off2 = y2 * fw * 4;
                for (int x = x0; x <= x1; x += 5) {
                    int i1 = off1 + x * 4;
                    int i2 = off2 + x * 4;
                    sad += Math.abs((p1[i1] & 0xFF) - (p2[i2] & 0xFF))
                            + Math.abs((p1[i1 + 1] & 0xFF) - (p2[i2 + 1] & 0xFF))
                            + Math.abs((p1[i1 + 2] & 0xFF) - (p2[i2 + 2] & 0xFF));
                    samples += 3;
                }
            }
            if (samples > 0) {
                long avg = sad / samples;
                if (avg < refinedSad) {
                    refinedSad = avg;
                    refinedDy = dy;
                }
            }
        }
        return new int[]{refinedDy, expectedDy};
    }

    static int parseDetailLevel(String text) {
        if (text == null) return -1;
        String norm = text.replaceAll("\\s+", "").replaceFirst("(?i)^(?:等级|Lv)[:：.]?", "");
        if (!norm.matches("[1-9][0-9]{0,2}(?:/[1-9][0-9]{0,2})?")) return -1;
        String[] parts = norm.split("/");
        int level = Integer.parseInt(parts[0]);
        return parts.length == 1 || level <= Integer.parseInt(parts[1]) ? level : -1;
    }

    int readDetailPetLevel(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        int regular = parseDetailLevel(ocr.recognizeRegion(f, 470, 256, 195, 42, 2, 0).joined);
        int bright = parseDetailLevel(ocr.recognizeRegion(f, 470, 256, 195, 42, 2, 2).joined);
        return regular == bright ? regular : -1;
    }

    String readDetailPetName(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 半透明名字框会透出顶栏的金币数字，导致物种名被误读为自定义名称。
        // 优先用 mode=2 (高亮白/金字阈值 130..220) 将背后暗字彻底抹白，并收紧裁剪框至 (225, 56, 270, 58)！
        OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, 225, 56, 270, 58, 2, 2);
        String name = OcrHelper.normalize(box.joined);
        if (name.isEmpty()) {
            OcrHelper.OcrResultBox b2 = ocr.recognizeRegion(f, 225, 56, 270, 58, 2, 0);
            name = OcrHelper.normalize(b2.joined);
        }
        // 标题若混入金币或其他数字则保留原文。剥离后可能误把用户自定义名称当作物种原名。
        if (name.matches("(369|378)[暴韧初闪物法疗命免]{4}") && name.contains("初")) {
            // 仅在整张属性卡与简写完全吻合时纠正“初/韧”，结果始终是自定义名，不能进入出售路径。
            Map<String, Integer> stats = parsePetDetailStats(f, ocr);
            if (PetConfig.hasValidLevelOneStats(stats)) {
                String expected = PetConfig.evaluatePet(stats, new PetConfig()).suggestedName;
                if (expected.equals(name.replace('初', '韧'))) return expected;
            }
        }
        return name;
    }

    // ==================== 详情卡解析、改名与加锁 ====================
    boolean isPetDetailModalOpen(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        OcrHelper.OcrResultBox hdr = ocr.recognizeRegion(f, 55, 445, 220, 70, 2, 0);
        return hdr.joined.contains("加成属性");
    }

    String readPetSeries(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, 470, 298, 195, 38, 2, 0);
        return PetConfig.normalizeSeries(box.joined);
    }

    Map<String, Integer> parsePetDetailStats(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        Map<String, Integer> map = new LinkedHashMap<>();
        // 左列 (65..355, y=505..740) 和 右列 (355..665, y=505..740) 分列识别，彻底杜绝两列粘连错配！
        parseStatsColumn(f, ocr, 65, 505, 290, 235, map);
        parseStatsColumn(f, ocr, 355, 505, 310, 235, map);
        return map;
    }

    private void parseStatsColumn(RootController.RawFrame f, OcrHelper ocr, int x, int y, int w, int h,
                                  Map<String, Integer> out) throws Exception {
        OcrHelper.OcrResultBox box = ocr.recognizeRegion(f, x, y, w, h, 2, 0);
        int beforeSize = out.size();
        extractStatsFromBox(box, out);
        // 若原彩解析少于 4 条，用 mode=2 白字高亮补扫一次
        if (out.size() - beforeSize < 4) {
            OcrHelper.OcrResultBox b2 = ocr.recognizeRegion(f, x, y, w, h, 2, 2);
            extractStatsFromBox(b2, out);
        }
    }

    private void extractStatsFromBox(OcrHelper.OcrResultBox box, Map<String, Integer> out) {
        if (box == null) return;
        // 1) 优先按 Y 坐标合并同行分段文本（防止标签「暴击:」与右侧数值「75」间距过大被 MLKit 拆成两行）
        if (box.rawText != null) {
            List<Text.Line> allLines = new ArrayList<>();
            for (Text.TextBlock block : box.rawText.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    if (line.getBoundingBox() != null) allLines.add(line);
                }
            }
            Collections.sort(allLines, (a, b) -> Integer.compare(a.getBoundingBox().centerY(), b.getBoundingBox().centerY()));
            List<List<Text.Line>> rows = new ArrayList<>();
            for (Text.Line ln : allLines) {
                int cy = ln.getBoundingBox().centerY();
                if (!rows.isEmpty()) {
                    List<Text.Line> lastRow = rows.get(rows.size() - 1);
                    int refCy = lastRow.get(0).getBoundingBox().centerY();
                    if (Math.abs(cy - refCy) <= 28) {
                        lastRow.add(ln);
                        continue;
                    }
                }
                List<Text.Line> nr = new ArrayList<>();
                nr.add(ln);
                rows.add(nr);
            }
            for (List<Text.Line> r : rows) {
                Collections.sort(r, (a, b) -> Integer.compare(a.getBoundingBox().left, b.getBoundingBox().left));
                StringBuilder rowStr = new StringBuilder();
                for (Text.Line ln : r) rowStr.append(ln.getText());
                Matcher m = PAT_STAT_PAIR.matcher(OcrHelper.normalize(rowStr.toString()));
                if (m.find()) {
                    String k = PetConfig.normalizePetAttr(m.group(1));
                    mergeStat(out, k, Integer.parseInt(m.group(2)));
                }
            }
        }
        // 2) 兜底逐行匹配
        for (String line : box.lines) {
            Matcher m = PAT_STAT_PAIR.matcher(OcrHelper.normalize(line));
            if (m.find()) {
                String k = PetConfig.normalizePetAttr(m.group(1));
                mergeStat(out, k, Integer.parseInt(m.group(2)));
            }
        }
    }

    static void mergeStat(Map<String, Integer> stats, String key, int value) {
        if (key.isEmpty()) return;
        Integer existing = stats.get(key);
        stats.put(key, existing == null || existing == value ? value : -1);
    }

    private boolean renamePetInDetail(DeviceController ctrl, OcrHelper ocr, String newName) throws Exception {
        active(ctrl).tap(DETAIL_RENAME_QUILL[0], DETAIL_RENAME_QUILL[1]);
        Thread.sleep(750);
        RootController.RawFrame rf = capture(ctrl);
        OcrHelper.OcrResultBox title = ocr.recognizeRegion(rf, 200, 260, 320, 85, 2, 0);
        if (!title.joined.contains("改名")) {
            return false;
        }
        active(ctrl).tap(RENAME_EDIT_PT[0], RENAME_EDIT_PT[1]);
        Thread.sleep(600);
        boolean setOk = active(ctrl).inputText(newName);
        Thread.sleep(550);
        if (setOk) {
            active(ctrl).tap(RENAME_OK_BTN[0], RENAME_OK_BTN[1]);
            Thread.sleep(800);
            // 二次核验改名弹窗是否已关闭（防重名提示「请输入新的昵称」或输入法未收起导致卡住）
            RootController.RawFrame afterOk = capture(ctrl);
            OcrHelper.OcrResultBox chk = ocr.recognizeRegion(afterOk, 160, 255, 400, 200, 2, 0);
            if (chk.joined.contains("改名") || chk.joined.contains("最多6个字")) {
                active(ctrl).tap(RENAME_OK_BTN[0], RENAME_OK_BTN[1]);
                Thread.sleep(700);
                RootController.RawFrame afterOk2 = capture(ctrl);
                OcrHelper.OcrResultBox chk2 = ocr.recognizeRegion(afterOk2, 160, 255, 400, 200, 2, 0);
                if (chk2.joined.contains("改名") || chk2.joined.contains("最多6个字")) {
                    log("⚠ 改名弹窗未关闭（可能已同名），自动点取消并继续加保护");
                    active(ctrl).tap(RENAME_CANCEL_BTN[0], RENAME_CANCEL_BTN[1]);
                    Thread.sleep(600);
                    return false;
                }
            }
            if (!newName.equals(readDetailPetName(capture(ctrl), ocr))) {
                throw new SafetyStop("未核实改名结果，请检查宠物详情");
            }
            log("✏ 已自动改名为「" + newName + "」");
            return true;
        } else {
            log("⚠ 输入框未响应自动改名，取消改名弹窗（仍会执行卡牌保护）");
            active(ctrl).tap(RENAME_CANCEL_BTN[0], RENAME_CANCEL_BTN[1]);
            Thread.sleep(600);
            return false;
        }
    }

    /**
     * 安全关闭「宠物详情」模态卡：点击关闭后强制核验弹窗确实已消失（最多重试 3 次），
     * 彻底杜绝改名/保护后单次点击偶发丢失导致整页卡死在详情卡里的问题。
     */
    private void closePetDetailModal(DeviceController ctrl, OcrHelper ocr) throws Exception {
        for (int attempt = 0; attempt < 3 && running.get(); attempt++) {
            if (!ocr.recognizeRegion(capture(ctrl), 400, 1145, 240, 85, 2, 0).joined.contains("关闭")) {
                throw new SafetyStop("无法核实宠物详情关闭按钮");
            }
            active(ctrl).tap(DETAIL_CLOSE_BTN[0], DETAIL_CLOSE_BTN[1]);
            Thread.sleep(580);
            RootController.RawFrame chk = capture(ctrl);
            if (!isPetDetailModalOpen(chk, ocr)) return;
        }
        throw new SafetyStop("宠物详情未关闭");
    }

    static int protectionState(String button) {
        if ("卡牌保护".equals(button)) return 0;
        if ("取消保护".equals(button) || "解除保护".equals(button)) return 1;
        return -1;
    }

    int readProtection(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        if (!isPetDetailModalOpen(f, ocr)) return -1;
        return protectionState(ocr.recognizeRegion(f, 80, 1145, 255, 85, 2, 0).joined);
    }

    private boolean setProtection(DeviceController ctrl, OcrHelper ocr, boolean enable) throws Exception {
        int target = enable ? 1 : 0;
        int current = readProtection(capture(ctrl), ocr);
        if (current == target) return false;
        if (current < 0) throw new SafetyStop("无法核实卡牌保护按钮");
        // 保护和解除共用坐标。点击后只能等结果，不能重复点击。
        active(ctrl).tap(DETAIL_PROTECT_BTN[0], DETAIL_PROTECT_BTN[1]);
        for (int attempt = 0; attempt < 2; attempt++) {
            Thread.sleep(750);
            if (readProtection(capture(ctrl), ocr) == target) return true;
        }
        throw new SafetyStop("卡牌保护状态未核实");
    }

    // ==================== 列表行检测 ====================
    private String readRowName(RootController.RawFrame f, OcrHelper ocr, int cy) throws Exception {
        String name = OcrHelper.normalize(ocr.recognizeRegion(f, 192, cy - 44, 220, 46, 2, 0).joined);
        if (name.isEmpty()) {
            name = OcrHelper.normalize(ocr.recognizeRegion(f, 192, cy - 44, 220, 46, 2, 2).joined);
        }
        if ("琪骥".equals(name) || "骐骥".equals(name)) {
            // “琪骥”也可能是玩家命名。要求原图中两个偏旁均为相同的“马”，再分辨率复核。
            // 最终解锁/出售仍要求详情页独立读到完整原名“骐骥”，不在详情页套用此规则。
            if (!matchingHorseRadicals(f, cy)) return "琪骥".equals(name) ? name : "";
            // 暖棕色底框的红通道比亮字阈值还高，保留原色并收紧到文字区域。
            String second = ocr.recognizeRegion(f, 193, cy - 38, 215, 39, 3, 0).joined;
            if (!"骐骥".equals(second) && !"琪骥".equals(second)) {
                second = ocr.recognizeRegion(f, 192, cy - 41, 218, 41, 2, 0).joined;
            }
            if (!"骐骥".equals(second) && !"琪骥".equals(second)) return "";
            return "骐骥";
        }
        return name;
    }

    static boolean matchingHorseRadicals(RootController.RawFrame f, int cy) {
        if (!FrameAnalyzer.isReferenceFrame(f) || !isSafeRow(cy)) return false;
        // 同名列表样本两字相距 27~28 像素，马字旁是 11×29 的白色笔画，比较二值掩码交并比。
        for (int dx = 27; dx <= 28; dx++) {
            int both = 0, either = 0;
            for (int y = cy - 32; y <= cy - 4; y++) {
                for (int x = 198; x <= 208; x++) {
                    int offset = (y * f.width + x) * 4 + 2;
                    boolean left = (f.rgba[offset] & 255) > 166;
                    boolean right = (f.rgba[offset + dx * 4] & 255) > 166;
                    if (left || right) either++;
                    if (left && right) both++;
                }
            }
            if (either >= 90 && either <= 150 && both * 100 >= 65 * either) return true;
        }
        return false;
    }

    static class SellRowItem {
        int cy;
        String name = "";
        boolean checked;
        boolean locked;
    }

    List<SellRowItem> detectSellRows(RootController.RawFrame f, OcrHelper ocr, int minCy) throws Exception {
        List<SellRowItem> list = new ArrayList<>();
        // 出售页每张宠物卡是醒目的暖棕羊皮纸条（避免受中间「战力/金币」文字重叠干扰，直接用像素扫描定位每张卡片中心 Y）
        List<Integer> rowYs = findParchmentCardCenters(f, 315, 1075);
        for (int cy : rowYs) {
            if (!isSafeRow(cy) || cy <= minCy) continue;
            SellRowItem item = new SellRowItem();
            item.cy = cy;
            item.checked = isCheckboxGreenChecked(f, 632, Math.min(1045, cy));
            item.locked = hasGoldenLockIcon(f, cy);
            item.name = readRowName(f, ocr, cy);
            list.add(item);
        }
        return list;
    }

    /**
     * 通过扫描羊皮纸卡片横向暖棕像素带，精准定位列表中所有可见宠物卡片的中心 Y（720x1280 归一化坐标）。
     */
    private List<Integer> findParchmentCardCenters(RootController.RawFrame f, int yMin, int yMax) {
        List<Integer> centers = new ArrayList<>();
        int fw = f.width, fh = f.height;
        byte[] px = f.rgba;
        int yStart = Math.max(0, yMin), yEnd = Math.min(fh - 1, yMax);
        int spanStart = -1;
        for (int y = yStart; y <= yEnd; y += 2) {
            int off = y * fw * 4;
            int warm = 0;
            for (int x = 220; x <= 560; x += 8) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                if (r > 115 && g > 75 && (r - b) > 30) warm++;
            }
            boolean isCardRow = warm >= 18;
            if (isCardRow && spanStart < 0) {
                spanStart = y;
            } else if (!isCardRow && spanStart >= 0) {
                int spanH = y - spanStart;
                if (spanH >= 65 && spanH <= 145) {
                    int cy = (spanStart + y) / 2;
                    if (cy >= 340 && cy <= 1045) centers.add(cy);
                }
                spanStart = -1;
            }
        }
        if (spanStart >= 0) {
            int spanH = yEnd - spanStart;
            if (spanH >= 65 && spanH <= 145) {
                int cy = (spanStart + yEnd) / 2;
                if (cy >= 340 && cy <= 1045) centers.add(cy);
            }
        }
        return centers;
    }

    // ==================== 导航与像素/OCR 辅助 ====================
    private boolean ensureInPetSecretRealm(DeviceController ctrl, OcrHelper ocr, RealmRound round) throws Exception {
        ensureInGame(ctrl, ocr);
        RootController.RawFrame f = capture(ctrl);
        if (isPetDetailModalOpen(f, ocr)) {
            closePetDetailModal(ctrl, ocr);
            f = capture(ctrl);
        }
        if (isRealmMap(f, ocr)) {
            log("秘境：继续当前地图，不重新购买");
            round.seeMap();
            return true;
        }
        String mid = readMidDialogText(f, ocr);
        if (mid.contains("鹰眼术使用一次")) throw new SafetyStop("宠物秘境被规则弹窗遮挡");
        if (hasRealmControls(f) || mid.contains("扫荡结算") || hasRealmSettlementTitle(f, ocr)) {
            throw new SafetyStop("检测到未完成的地图或结算，未核实操作按钮");
        }
        if (isRealmPanel(f, ocr)) return true;

        // 从副本 -> 活动顶部进入「宠物秘境」
        if (FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
            active(ctrl).tap(BACK_BTN[0], BACK_BTN[1]);
            Thread.sleep(750);
        }
        active(ctrl).tap(NAV_DUNGEON[0], NAV_DUNGEON[1]);
        Thread.sleep(900);
        String tabs = ocr.recognizeRegion(capture(ctrl), 10, 145, 560, 75, 2, 0).joined;
        if (!tabs.contains("活动") || (!tabs.contains("普通") && !tabs.contains("精英") && !tabs.contains("英雄"))) {
            return false;
        }
        active(ctrl).tap(TAB_ACTIVITY[0], TAB_ACTIVITY[1]);
        Thread.sleep(850);
        for (int i = 0; i < 4 && running.get(); i++) {
            RootController.RawFrame top = capture(ctrl);
            OcrHelper.OcrResultBox probe = ocr.recognizeRegion(top, 40, 225, 420, 620, 1, 0);
            if (probe.joined.contains("宠物秘境") || probe.joined.contains("物秘境")) {
                break;
            }
            active(ctrl).swipe(360, 360, 360, 960, 280);
            Thread.sleep(500);
        }
        Thread.sleep(450);

        RootController.RawFrame actF = capture(ctrl);
        OcrHelper.OcrResultBox listBox = ocr.recognizeRegion(actF, 35, 225, 480, 660, 1, 0);
        int hitY = -1;
        if (listBox.rawText != null) {
            for (Text.TextBlock block : listBox.rawText.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    String t = OcrHelper.normalize(line.getText());
                    if ((t.contains("宠物秘境") || t.contains("物秘境")) && line.getBoundingBox() != null) {
                        hitY = 225 + line.getBoundingBox().centerY();
                        break;
                    }
                }
            }
        }
        if (hitY < 250 || hitY > 860) return false;
        active(ctrl).tap(320, hitY);
        Thread.sleep(1200);
        RootController.RawFrame realm = capture(ctrl);
        if (isRealmMap(realm, ocr)) {
            round.seeMap();
            log("秘境：副本入口已返回现有地图，不重新购买");
            return true;
        }
        return isRealmPanel(realm, ocr);
    }

    private void exitPetSecretRealm(DeviceController ctrl, OcrHelper ocr) throws Exception {
        for (int i = 0; i < 3 && running.get(); i++) {
            RootController.RawFrame f = capture(ctrl);
            OcrHelper.OcrResultBox navHome = ocr.recognizeRegion(f, 10, 1230, 115, 48, 2, 2);
            if (navHome.joined.contains("主页")) return;
            OcrHelper.OcrResultBox panelChk = ocr.recognizeRegion(f, 80, 290, 560, 490, 1, 0);
            if (panelChk.joined.contains("野兽足迹") || panelChk.joined.contains("鹰眼术")) {
                active(ctrl).tap(REALM_PANEL_BACK[0], REALM_PANEL_BACK[1]);
            } else if (FrameAnalyzer.isHeroSelectBackButtonVisible(f)) {
                active(ctrl).tap(BACK_BTN[0], BACK_BTN[1]);
            } else {
                throw new SafetyStop("未定位游戏返回或主页按钮");
            }
            Thread.sleep(850);
        }
    }

    private boolean enterPetBagTab(DeviceController ctrl, OcrHelper ocr) throws Exception {
        ensureInGame(ctrl, ocr);
        RootController.RawFrame cur = capture(ctrl);
        if (isPetDetailModalOpen(cur, ocr)) {
            closePetDetailModal(ctrl, ocr);
            cur = capture(ctrl);
        }
        if (isPetBag(cur, ocr)) {
            return true;
        }
        exitPetSecretRealm(ctrl, ocr);
        active(ctrl).tap(NAV_HOME[0], NAV_HOME[1]);
        Thread.sleep(850);
        RootController.RawFrame hf = capture(ctrl);
        OcrHelper.OcrResultBox petIcon = ocr.recognizeRegion(hf, 30, 710, 180, 120, 2, 0);
        if (!petIcon.joined.contains("宠物")) {
            active(ctrl).swipe(160, 760, 560, 760, 350);
            Thread.sleep(600);
        }
        if (!ocr.recognizeRegion(capture(ctrl), 30, 710, 180, 120, 2, 0).joined.contains("宠物")) return false;
        active(ctrl).tap(HOME_PET[0], HOME_PET[1]);
        Thread.sleep(1000);
        if (!hasPetTabs(capture(ctrl), ocr)) return false;
        active(ctrl).tap(PET_TAB_BAG[0], PET_TAB_BAG[1]);
        Thread.sleep(1250);
        return isPetBag(capture(ctrl), ocr);
    }

    boolean hasPetTabs(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        // 「拆分」在上阵/宠物页是第三签，在拆分页本身是第四签。
        String tabs = ocr.recognizeRegion(f, 5, 145, 560, 76, 2, 0).joined;
        return tabs.contains("宠物") && tabs.contains("拆分");
    }

    boolean isPetBag(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        return hasPetTabs(f, ocr)
                && ocr.recognizeRegion(f, 440, 260, 270, 62, 2, 0).joined.contains("筛选");
    }

    boolean isPetSellPage(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        String title = ocr.recognizeRegion(f, 5, 145, 165, 70, 2, 0).joined;
        if (!title.contains("出售")) return false;
        String bottom = ocr.recognizeRegion(f, 5, 1145, 325, 105, 2, 0).joined;
        return bottom.contains("已选") || bottom.contains("选择数量");
    }

    private boolean openSellFromSplitTab(DeviceController ctrl, OcrHelper ocr) throws Exception {
        RootController.RawFrame f = capture(ctrl);
        if (!hasPetTabs(f, ocr)
                || !ocr.recognizeRegion(f, 555, 145, 160, 76, 2, 0).joined.contains("出售")) return false;
        active(ctrl).tap(PET_SELL_GREEN_BTN[0], PET_SELL_GREEN_BTN[1]);
        Thread.sleep(1450);
        return isPetSellPage(capture(ctrl), ocr);
    }

    private boolean enterPetSellPage(DeviceController ctrl, OcrHelper ocr) throws Exception {
        ensureInGame(ctrl, ocr);
        if (isPetSellPage(capture(ctrl), ocr)) return true;
        if (!enterPetBagTab(ctrl, ocr)) return false;
        active(ctrl).tap(PET_TAB_SPLIT[0], PET_TAB_SPLIT[1]);
        Thread.sleep(900);
        return openSellFromSplitTab(ctrl, ocr);
    }

    private boolean reenterPetSellPage(DeviceController ctrl, OcrHelper ocr) throws Exception {
        if (!isPetSellPage(capture(ctrl), ocr)) return false;
        active(ctrl).tap(BACK_BTN[0], BACK_BTN[1]);
        Thread.sleep(750);
        return openSellFromSplitTab(ctrl, ocr) || enterPetSellPage(ctrl, ocr);
    }

    int[] readPageInfo(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        int[] modes = {2, 0};
        for (int mode : modes) {
            OcrHelper.OcrResultBox pg = ocr.recognizeRegion(f, 8, 1070, 140, 38, 2, mode);
            Matcher m = PAT_SLASH_PAIR.matcher(pg.joined.replaceAll("(?i)[Il|](?=/)", "1"));
            if (m.find()) {
                try {
                    return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
                } catch (Exception ignored) {}
            }
        }
        return new int[]{1, 1};
    }

    private boolean hasGoldenLockIcon(RootController.RawFrame f, int rowCy) {
        int fw = f.width, fh = f.height;
        byte[] px = f.rgba;
        int y0 = Math.max(0, rowCy - 45), y1 = Math.min(fh - 1, rowCy - 5);
        int gold = 0;
        for (int y = y0; y <= y1; y += 2) {
            int off = y * fw * 4;
            for (int x = 415; x <= 462; x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                if (r > 215 && g > 175 && b < 65) gold++;
            }
        }
        return gold >= 14;
    }

    static int realmPigCount(RootController.RawFrame f) {
        int pigs = 0;
        for (int[] spot : MAP_SPOTS) if (hasPinkPigAt(f, spot[0], spot[1])) pigs++;
        return pigs;
    }

    private static boolean hasPinkPigAt(RootController.RawFrame f, int cx, int cy) {
        // 已翻牌的红蛇也含大量粉色。必须同时存在粉色脸部与中央黑色鼻孔。
        int pink = 0, dark = 0;
        for (int y = -29; y <= 29; y += 2) {
            for (int x = -29; x <= 29; x += 2) {
                int i = ((cy + y) * f.width + cx + x) * 4;
                int r = f.rgba[i] & 255, g = f.rgba[i + 1] & 255, b = f.rgba[i + 2] & 255;
                if (r > 155 && r - g > 35 && b > 100 && b < 175 && b > g) pink++;
                if (Math.abs(x) <= 17 && Math.abs(y) <= 5 && r + g + b < 120) dark++;
            }
        }
        return pink >= 400 && dark >= 15;
    }

    private enum MapSpot { CARD, EMPTY, UNKNOWN }

    static int realmCardCount(RootController.RawFrame f) {
        int cards = 0;
        for (int[] spot : MAP_SPOTS) if (realmSpot(f, spot) == MapSpot.CARD) cards++;
        return cards;
    }

    // 位图保留具体格位，五个位置都明确才能比较。遮挡、动画、未翻牌均不算空位。
    static int realmCardMask(RootController.RawFrame f) {
        int mask = 0;
        for (int i = 0; i < MAP_SPOTS.length; i++) {
            MapSpot state = realmSpot(f, MAP_SPOTS[i]);
            if (state == MapSpot.UNKNOWN) return -1;
            if (state == MapSpot.CARD) mask |= 1 << i;
        }
        return mask;
    }

    private static MapSpot realmSpot(RootController.RawFrame f, int[] spot) {
        int gold = 0, white = 0, terrain = 0, dark = 0;
        int darkest = 765, brightest = 0;
        for (int y = -63; y <= 109; y += 2) {
            for (int x = -63; x <= 63; x += 2) {
                int i = ((spot[1] + y) * f.width + spot[0] + x) * 4;
                int r = f.rgba[i] & 255, g = f.rgba[i + 1] & 255, b = f.rgba[i + 2] & 255;
                if (y <= 63 && (Math.abs(x) > 46 || Math.abs(y) > 46)
                        && r >= 200 && g >= 140 && b < g - 30) gold++;
                if (y >= 69 && r > 190 && g > 190 && b > 190) white++;
                if (Math.abs(y) > 55 || Math.abs(x) > 55) continue;
                int light = r + g + b;
                darkest = Math.min(darkest, light);
                brightest = Math.max(brightest, light);
                if (light < 140) dark++;
                // 羊皮地图可有草地、山石与水面。实测右上空位 3136 个采样点全是地形颜色。
                if (r > 65 && g > 50 && r < 238 && g < 231 && b < 220
                        && b <= g + 26 && g <= r + 35 && r <= g + 95) terrain++;
            }
        }
        if (gold >= 150 && white >= 25) return MapSpot.CARD;
        if (gold < 50 && white < 12 && terrain >= 2948 && dark < 20 && brightest - darkest > 55) {
            return MapSpot.EMPTY;
        }
        return MapSpot.UNKNOWN;
    }

    static int removedCards(int before, int after) {
        if (before <= 0 || before >= (1 << MAP_SPOTS.length) || after < 0
                || (after & ~before) != 0 || before == after) return -1;
        return Integer.bitCount(before ^ after);
    }

    static boolean realmSkipChecked(RootController.RawFrame f) {
        return isCheckboxGreenChecked(f, MAP_SKIP_CB[0], MAP_SKIP_CB[1]);
    }

    private static boolean isCheckboxGreenChecked(RootController.RawFrame f, int cx, int cy) {
        int fw = f.width, fh = f.height;
        byte[] px = f.rgba;
        int greenCnt = 0;
        for (int y = Math.max(0, cy - 18); y <= Math.min(fh - 1, cy + 18); y += 2) {
            int off = y * fw * 4;
            for (int x = Math.max(0, cx - 18); x <= Math.min(fw - 1, cx + 18); x += 2) {
                int i = off + x * 4;
                int r = px[i] & 0xFF, g = px[i + 1] & 0xFF, b = px[i + 2] & 0xFF;
                if (g > 150 && g - r > 40 && g - b > 40) greenCnt++;
            }
        }
        return greenCnt >= 10;
    }

    private void ensureInGame(DeviceController ctrl, OcrHelper ocr) throws Exception {
        int reconnects = 0;
        for (int step = 0; step < 20 && running.get(); step++) {
            String focus = active(ctrl).getFocusedWindow();
            boolean needLaunch = (!ctrl.isNonRootMode() && (focus == null || !focus.contains(ConfigStore.GAME_PACKAGE)))
                    || (ctrl.isNonRootMode() && focus != null && !focus.isEmpty() && !focus.contains(ConfigStore.GAME_PACKAGE));
            if (needLaunch) {
                log("正在拉起 豆豆mt...");
                active(ctrl).launchGame();
                Thread.sleep(3500);
                continue;
            }
            RootController.RawFrame f = capture(ctrl);
            if (FrameAnalyzer.isNetworkErrorDialog(f)) {
                if (++reconnects > 2) throw new SafetyStop("网络重连失败");
                log("检测到网络断线弹窗，重连 " + reconnects + "/2");
                active(ctrl).forceRestartGame();
                continue;
            }
            if (isRealmMap(f, ocr)) return;
            String st = ocr.detectPageState(f);
            if ("LOGIN".equals(st)) {
                active(ctrl).tap(LOGIN_ENTER[0], LOGIN_ENTER[1]);
                Thread.sleep(3500);
                continue;
            }
            if ("NOTICE".equals(st)) {
                active(ctrl).tap(NOTICE_CLOSE[0], NOTICE_CLOSE[1]);
                Thread.sleep(1100);
                continue;
            }
            if (!"UNKNOWN".equals(st) || isPetSellPage(f, ocr) || isPetDetailModalOpen(f, ocr)
                    || isRealmPanel(f, ocr) || isPetBagFullDialog(f, ocr)) return;
            Thread.sleep(1100);
        }
        checkRunning();
        throw new SafetyStop("无法确认游戏页面");
    }

    private boolean dismissDialogIfPresent(DeviceController ctrl, OcrHelper ocr, RootController.RawFrame f) throws Exception {
        int[] pt = ocr.findDialogButton(f, 80, 420, 560, 680);
        if (pt != null) {
            active(ctrl).tap(pt[0], pt[1]);
            return true;
        }
        return false;
    }

    private String readMidDialogText(RootController.RawFrame f, OcrHelper ocr) throws Exception {
        OcrHelper.OcrResultBox mid = ocr.recognizeRegion(f, 80, 320, 560, 420, 2, 0);
        return mid.joined != null ? mid.joined : "";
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
