package com.mt.zhuzhanhelper;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import com.mt.zhuzhanhelper.RootController.RawFrame;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class ZhuzhanRunner {
    public interface Listener {
        void onLog(String msg);
        void onStatus(String statusLine);
        void onStateChanged(boolean running);
    }

    private static final int[] LOGIN_ENTER = {360, 1110};
    private static final int[] NOTICE_CLOSE = {356, 950};
    private static final int[] HOME_NAV = {60, 1225};
    private static final int[] HOME_ZHUZHAN = {446, 920};
    private static final int[][] SLOT_CENTERS = {
            {105, 320}, {207, 320}, {309, 320},
            {411, 320}, {513, 320}, {615, 320}
    };
    private static final int[] RESET_ACTIVATE_BTN = {130, 970};
    private static final int[] POPUP_SAVE_BTN = {232, 620};
    private static final int[] POPUP_CONTINUE_BTN = {472, 620};
    private static final int[] POPUP_CLOSE_BTN = {648, 348};
    private static final int[] HERO_SELECT_BACK_BTN = {670, 174};

    private final Context context;
    private final Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Thread workerThread;
    private volatile boolean stopRequested;
    private static final int ROLL_COST = 5;
    private File currentLogFile;
    private int restartCount = 0;
    private static final int MAX_AUTO_RESTARTS = 20;

    public ZhuzhanRunner(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean isRunning() {
        return running.get();
    }

    public synchronized void stop() {
        stopRequested = true;
        if (workerThread != null) workerThread.interrupt();
    }

    public void startCheckOnly() {
        start(true);
    }

    public void startFarming() {
        start(false);
    }

    private synchronized void start(boolean checkOnly) {
        if (!running.compareAndSet(false, true)) return;
        stopRequested = false;
        workerThread = new Thread(() -> runInternal(checkOnly), checkOnly ? "ZhuzhanCheck" : "ZhuzhanFarm");
        listener.onStateChanged(true);
        workerThread.start();
    }

    private void checkActive() throws InterruptedException {
        if (stopRequested || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private void tap(DeviceController device, int[] point) throws Exception {
        checkActive();
        device.tap(point[0], point[1]);
    }

    private RawFrame capture(DeviceController device) throws Exception {
        checkActive();
        RawFrame f = device.captureScreen();
        checkActive();
        if (!FrameAnalyzer.isReferenceFrame(f)) throw new IllegalStateException("截图不是有效的 720×1280 游戏画布");
        return f;
    }

    static boolean canSpend(int medals, int reserve) {
        return reserve >= 0 && medals >= ROLL_COST && medals - ROLL_COST >= reserve;
    }

    static boolean isExpectedDebit(int before, int after) {
        return after >= 0 && before >= ROLL_COST && before - after == ROLL_COST;
    }

    static boolean matchesSlot(RawFrame frame, int slot, boolean popup) {
        return slot >= 1 && slot <= SLOT_CENTERS.length && FrameAnalyzer.getSelectedSlot(frame) == slot
                && !FrameAnalyzer.isNetworkErrorDialog(frame) && FrameAnalyzer.isPopupOpen(frame) == popup;
    }

    private static void requireSlot(RawFrame frame, int slot, boolean popup) {
        if (!matchesSlot(frame, slot, popup)) {
            throw new IllegalStateException("槽" + slot + "或弹窗已变化，请检查当前画面");
        }
    }

    // OCR、日志及提示音期间用户可能已经切换槽位或手动刷新。用新帧核对关键区域。
    private void tapVerified(DeviceController device, RawFrame previous, int slot, int[] point) throws Exception {
        RawFrame current = capture(device);
        boolean popup = point != RESET_ACTIVATE_BTN;
        requireSlot(current, slot, popup);
        if (FrameAnalyzer.regionDiffRatio(previous, current, 520, 1070, 200, 38) > 0.001
                || FrameAnalyzer.regionDiffRatio(previous, current, 155, 740, 500, 115) > 0.001
                || (popup && FrameAnalyzer.regionDiffRatio(previous, current, 85, 405, 550, 245) > 0.001)
                || (point == POPUP_CONTINUE_BTN && !FrameAnalyzer.canContinueRoll(current))
                || (point == POPUP_SAVE_BTN && !FrameAnalyzer.isSaveButtonEnabled(current))) {
            throw new IllegalStateException("槽" + slot + "勋章、属性或按钮已变化，暂停保护");
        }
        tap(device, point);
    }

    private static boolean sameResult(OcrHelper.ActivationInfo a, OcrHelper.ActivationInfo b) {
        return a.consistent && b.consistent && a.hero.equals(b.hero) && a.attr.equals(b.attr)
                && a.baseVal == b.baseVal && a.effVal == b.effVal && a.pct == b.pct;
    }

    private static boolean needsSavedNameCheck(OcrHelper.ActivationInfo first, ConfigStore.SlotTarget target) {
        if (!first.consistent || first.waiting || first.hero.isEmpty()) return false;
        String name = target.hero.trim();
        return first.hero.length() < name.length() && name.startsWith(first.hero)
                && target.getAllNames().contains(first.hero)
                && OcrHelper.evaluateTarget(first, target).isSuspect;
    }

    static boolean canConfirmSavedHit(OcrHelper.ActivationInfo first, OcrHelper.ActivationInfo second,
                                      ConfigStore.SlotTarget target) {
        return needsSavedNameCheck(first, target) && !second.waiting
                && second.hero.equals(target.hero.trim()) && OcrHelper.evaluateTarget(second, target).isHit
                && first.attr.equals(second.attr) && first.baseVal == second.baseVal
                && first.effVal == second.effVal && first.pct == second.pct;
    }

    // 只读已保存区域。若不能确认，返回原疑似结果，让调用方暂停，不能改用新读数去重置。
    OcrHelper.ActivationInfo confirmSavedName(DeviceController device, OcrHelper ocr, RawFrame frame,
                                              ConfigStore.SlotTarget target,
                                              OcrHelper.ActivationInfo first) throws Exception {
        checkActive();
        if (!needsSavedNameCheck(first, target)) return first;
        requireSlot(frame, target.slot, false);
        RawFrame fresh = capture(device);
        requireSlot(fresh, target.slot, false);
        if (FrameAnalyzer.regionDiffRatio(frame, fresh, 155, 740, 500, 115) > 0.001) {
            throw new IllegalStateException("已保存属性画面发生变化，暂停复核");
        }
        OcrHelper.ActivationInfo second = ocr.readSavedAt2x(fresh);
        checkActive();
        boolean confirmed = canConfirmSavedHit(first, second, target);
        log("槽" + target.slot + "已保存英雄复核：" + first.hero + " → " + second.hero
                + (confirmed ? "，全名与属性已确认" : "，未确认，保留现场"));
        return confirmed ? second : first;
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

    private void runInternal(boolean checkOnly) {
        DeviceController ctrl = null;
        OcrHelper ocr = null;
        currentLogFile = null;
        try {
            checkActive();
            File logDir = resolveLogDir();
            String runTs = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
            currentLogFile = new File(logDir, "run_" + runTs + ".log");
            restartCount = 0;
            // 优先使用真机免 ROOT 模式（无障碍 + 录屏），未就绪时自动兼容模拟器 ROOT 模式
            NonRootController nonRoot = new NonRootController(context);
            if (nonRoot.openSession()) {
                ctrl = nonRoot;
                log("已启用 " + ctrl.getModeLabel());
            } else {
                RootController rootCtrl = new RootController(context);
                if (rootCtrl.openSession()) {
                    ctrl = rootCtrl;
                    log("已启用 " + ctrl.getModeLabel());
                    // 等待首次单次 ROOT 授权 Toast 淡出，避免遮挡底部勋章区（后续复用同一 su 管道，不再弹 Toast）
                    Thread.sleep(2200);
                } else {
                    rootCtrl.close();
                    boolean accOk = MtAccessibilityService.isServiceConnected();
                    boolean capOk = ScreenCaptureManager.getInstance().isReady();
                    if (!accOk && !capOk) {
                        log("免 ROOT 权限未就绪：请先在主界面开启「无障碍服务」并授予「录屏权限」（或模拟器开启 ROOT）。");
                        setStatus("请开启无障碍与录屏权限");
                    } else if (!accOk) {
                        log("无障碍服务未连接，请在系统「无障碍」中检查「MT助手·开源版」。");
                        setStatus("请开启无障碍服务");
                    } else {
                        log("未授予录屏权限：请点击主界面「授予录屏权限」后重试。");
                        setStatus("请授予录屏权限");
                    }
                    return;
                }
            }
            DeviceController root = ctrl;
            ocr = new OcrHelper();
            List<ConfigStore.SlotTarget> allTargets = ConfigStore.loadTargets(context);
            int minMedals = ConfigStore.loadMinMedals(context);
            int maxRolls = ConfigStore.loadMaxRollsPerSlot(context);

            List<ConfigStore.SlotTarget> active = new ArrayList<>();
            if (minMedals < 0 || maxRolls < 0) throw new IllegalArgumentException("助战配置无效");
            boolean[] seen = new boolean[7];
            for (ConfigStore.SlotTarget t : allTargets) {
                if (t.slot < 1 || t.slot > 6 || seen[t.slot]) throw new IllegalArgumentException("槽位重复或越界");
                seen[t.slot] = true;
                if (t.enabled) {
                    if (t.hero == null || t.hero.trim().isEmpty() || t.minValue <= 0
                            || t.minValue > ConfigStore.getAttrMaxValue(t.attr)) {
                        throw new IllegalArgumentException("槽" + t.slot + "英雄或目标值无效");
                    }
                    active.add(t);
                }
            }
            if (!checkOnly && active.isEmpty()) {
                log("没有勾选任何目标槽位，已停止。");
                setStatus("未勾选槽位");
                return;
            }

            setStatus("正在进入场外助战...");
            RawFrame frame = ensureZhuzhanPage(root, ocr);
            if (FrameAnalyzer.isPopupOpen(frame)) {
                OcrHelper.ActivationInfo pending = ocr.readActivation(frame, 85, 405, 550, 100, false);
                if (FrameAnalyzer.isSaveButtonEnabled(frame) || !pending.waiting) {
                    log("已有待处理的重置弹窗，请先手动确认，未关闭或修改。");
                    setStatus("请先处理已有弹窗");
                    return;
                }
                frame = closePopupIfOpen(root, frame);
            }

            if (checkOnly) {
                log("=== 只读检查当前 6 个槽位 ===");
                int medals = ocr.readMedals(frame);
                log("当前助战勋章: " + medals);
                for (ConfigStore.SlotTarget t : allTargets) {
                    checkActive();
                    RawFrame f = selectSlot(root, t.slot);
                    OcrHelper.ActivationInfo cur = ocr.readActivation(f, 155, 740, 500, 115, false);
                    OcrHelper.MatchEval ev = OcrHelper.evaluateTarget(cur, t);
                    String tag = ev.isHit ? "已达标" : (ev.isSuspect || cur.waiting ? "待复核" : "未达标");
                    log(String.format(Locale.CHINA, "槽%d: %s %s+%d (目标:%s %s>=%d) [%s]",
                            t.slot, cur.hero, cur.attr, cur.baseVal, t.hero, t.attr, t.minValue, tag));
                }
                checkActive();
                setStatus(medals < 0 ? "检查完成，勋章未识别" : "检查完成 (勋章:" + medals + ")");
                return;
            }

            int totalRolls = 0;
            int capped = 0;
            long startMs = System.currentTimeMillis();

            for (ConfigStore.SlotTarget target : active) {
                checkActive();
                int slot = target.slot;
                log(String.format(Locale.CHINA, "--- 开始槽位%d: 目标 %s %s>=%d ---",
                        slot, target.hero, target.attr, target.minValue));
                setStatus("槽" + slot + " 准备中...");

                frame = selectSlot(root, slot);

                int medals = ocr.readMedals(frame);

                OcrHelper.ActivationInfo saved = ocr.readActivation(frame, 155, 740, 500, 115, true);
                saved = confirmSavedName(root, ocr, frame, target, saved);
                OcrHelper.MatchEval savedEval = OcrHelper.evaluateTarget(saved, target);
                log(String.format(Locale.CHINA, "槽%d当前: %s %s+%d (勋章:%d)",
                        slot, saved.hero, saved.attr, saved.baseVal, medals));

                if (savedEval.isHit) {
                    log("槽位" + slot + "已达标，自动跳过！");
                    continue;
                }

                if (!saved.consistent || savedEval.isSuspect) {
                    log("槽" + slot + "已保存属性无法确认: " + saved.rawText);
                    setStatus("已保存属性待复核");
                    return;
                }
                if (!canSpend(medals, minMedals)) {
                    log("勋章余额不明或不足以支付 5 并保留 " + minMedals + "，停止。余额=" + medals);
                    setStatus("勋章不足或未识别");
                    return;
                }

                tapVerified(root, frame, slot, RESET_ACTIVATE_BTN);
                boolean popupReady = false;
                for (int w = 0; w < 20 && !stopRequested; w++) {
                    Thread.sleep(150);
                    frame = capture(root);
                    if (FrameAnalyzer.isPopupOpen(frame)) {
                        popupReady = true;
                        break;
                    }
                }
                checkActive();
                if (!popupReady) throw new IllegalStateException("槽" + slot + "重置弹窗未打开");
                requireSlot(frame, slot, true);

                OcrHelper.ActivationInfo previous = ocr.readActivation(frame, 85, 405, 550, 100, false);
                OcrHelper.MatchEval pre = OcrHelper.evaluateTarget(previous, target);
                if (pre.isHit || pre.isSuspect || previous.waiting == FrameAnalyzer.isSaveButtonEnabled(frame)) {
                    log("弹窗内已有待确认属性: " + previous.rawText + "，已暂停保护！");
                    setStatus("槽" + slot + " 弹窗待确认");
                    beepHit();
                    return;
                }

                int slotRolls = 0;
                long slotStart = System.currentTimeMillis();
                int lastMedals = ocr.readMedals(frame);
                if (lastMedals != medals) throw new IllegalStateException("弹窗前后勋章读数不一致");
                while (true) {
                    checkActive();
                    if (maxRolls > 0 && slotRolls >= maxRolls) {
                        log("槽位" + slot + "已达单槽上限(" + maxRolls + "次)，该槽未达标");
                        capped++;
                        closePopupIfOpen(root, frame);
                        break;
                    }
                    if (!canSpend(lastMedals, minMedals)) {
                        log("已停止：剩余勋章 " + lastMedals + "，需保留 " + minMedals);
                        setStatus("已到勋章保留量");
                        return;
                    }

                    // 一次点击只接受一次确定的扣费。超时或断线时不能推定未扣费并重试。
                    tapVerified(root, frame, slot, POPUP_CONTINUE_BTN);
                    frame = awaitDebit(root, ocr, slot, lastMedals);
                    lastMedals -= ROLL_COST;
                    slotRolls++;
                    totalRolls++;

                    OcrHelper.ActivationInfo parsed = ocr.readActivation(frame, 85, 405, 550, 100, false);
                    if (parsed.waiting || sameResult(previous, parsed) || !FrameAnalyzer.isSaveButtonEnabled(frame)) {
                        Thread.sleep(150);
                        frame = capture(root);
                        requireSlot(frame, slot, true);
                        parsed = ocr.readActivation(frame, 85, 405, 550, 100, true);
                        if (parsed.waiting || sameResult(previous, parsed) || !FrameAnalyzer.isSaveButtonEnabled(frame)
                                || ocr.readMedals(frame) != lastMedals) {
                            throw new IllegalStateException("扣费后未确认新属性，请手动检查");
                        }
                    }
                    previous = parsed;
                    OcrHelper.MatchEval eval = OcrHelper.evaluateTarget(parsed, target);

                    if (eval.isHit) {
                        RawFrame fresh = capture(root);
                        requireSlot(fresh, slot, true);
                        OcrHelper.ActivationInfo recheck = ocr.readActivation(fresh, 85, 405, 550, 100, true);
                        if (!sameResult(parsed, recheck) || ocr.readMedals(fresh) != lastMedals) {
                            eval.isHit = false;
                            eval.isSuspect = true;
                        }
                    }

                    double sec = Math.max(0.5, (System.currentTimeMillis() - slotStart) / 1000.0);
                    double rate = slotRolls / sec;
                    setStatus(String.format(Locale.CHINA, "槽%d #%d | %s %s+%d (%.1f次/s)",
                            slot, slotRolls, parsed.hero, parsed.attr, parsed.baseVal, rate));

                    if (eval.isHit) {
                        log(String.format(Locale.CHINA, "★★★ 槽%d 第%d次命中!! %s %s+%d (实际+%d) ★★★",
                                slot, slotRolls, parsed.hero, parsed.attr, parsed.baseVal, parsed.effVal));
                        beepHit();
                        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                        FrameAnalyzer.saveRawPng(frame, logDir, "hit_slot" + slot + "_" + parsed.baseVal + "_" + ts + ".png");

                        // 点击「保存属性」
                        tapVerified(root, frame, slot, POPUP_SAVE_BTN);
                        Thread.sleep(650);

                        RawFrame afterSave = capture(root);
                        // 不点击无上下文的“确定/重试”。保存后仍有待处理属性时保留现场。
                        if (matchesSlot(afterSave, slot, true) && !FrameAnalyzer.isSaveButtonEnabled(afterSave)
                                && ocr.readActivation(afterSave, 85, 405, 550, 100, false).waiting) {
                            afterSave = closePopupIfOpen(root, afterSave);
                        }
                        if (!matchesSlot(afterSave, slot, false)) {
                            log("保存操作尚未确认，已停止，请手动查看。");
                            setStatus("槽" + slot + " 保存待手动确认");
                            return;
                        }
                        OcrHelper.ActivationInfo verify = ocr.readActivation(afterSave, 155, 740, 500, 115, true);
                        verify = confirmSavedName(root, ocr, afterSave, target, verify);
                        OcrHelper.MatchEval verifyEv = OcrHelper.evaluateTarget(verify, target);

                        if (verifyEv.isHit && verify.baseVal == parsed.baseVal && verify.pct == parsed.pct) {
                            log(String.format(Locale.CHINA, "✔ 槽%d保存并复核成功: %s %s+%d (共%d次)",
                                    slot, verify.hero, verify.attr, verify.baseVal, slotRolls));
                            break;
                        } else {
                            FrameAnalyzer.saveRawPng(afterSave, logDir, "save_fail_slot" + slot + "_" + ts + ".png");
                            log("⚠ 保存后底部校验未通过(" + verify.rawText + ")，已暂停保护，请手动确认！");
                            setStatus("槽" + slot + " 保存待手动确认");
                            return;
                        }
                    } else if (eval.isSuspect) {
                        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                        FrameAnalyzer.saveRawPng(frame, logDir, "suspect_slot" + slot + "_" + ts + ".png");
                        log("⚠ 疑似命中但识别有歧义(" + parsed.rawText + ")，已暂停保护，请查看游戏！");
                        setStatus("槽" + slot + " 疑似命中(已暂停)");
                        beepHit();
                        return;
                    } else if (eval.heroOk && eval.attrOk) {
                        log(String.format(Locale.CHINA, "[槽%d #%d] 接近目标: %s %s+%d (目标>=%d, 勋章:%d)",
                                slot, slotRolls, parsed.hero, parsed.attr, parsed.baseVal, target.minValue, lastMedals));
                    } else if (eval.heroOk) {
                        log(String.format(Locale.CHINA, "[槽%d #%d] 命中英雄: %s %s+%d (勋章:%d)",
                                slot, slotRolls, parsed.hero, parsed.attr, parsed.baseVal, lastMedals));
                    } else {
                        String extra = (parsed.hero == null || parsed.hero.isEmpty()) ? (" raw=" + parsed.rawText) : "";
                        logFileOnly(String.format(Locale.CHINA, "[槽%d #%d] %s %s+%d (实际+%d, 勋章:%d)%s",
                                slot, slotRolls, parsed.hero, parsed.attr, parsed.baseVal, parsed.effVal, lastMedals, extra));
                    }

                    if (slotRolls % 50 == 0) log("槽" + slot + "已刷" + slotRolls + "次，剩余勋章: " + lastMedals);
                }
            }
            checkActive();
            long elapsedSec = (System.currentTimeMillis() - startMs) / 1000;
            String result = capped > 0 ? capped + " 个槽达到次数上限" : "全部达标";
            log(result + "，共刷新 " + totalRolls + " 次，耗时 " + elapsedSec + " 秒。");
            setStatus(result + " (共" + totalRolls + "次)");
        } catch (InterruptedException ie) {
            log("已停止运行。");
            setStatus("已停止");
        } catch (Exception e) {
            log("运行异常: " + e.getMessage());
            setStatus("异常: " + e.getMessage());
        } finally {
            try {
                if (ctrl != null) ctrl.close();
                if (ocr != null) ocr.close();
            } finally {
                synchronized (this) {
                    workerThread = null;
                    running.set(false);
                    listener.onStateChanged(false);
                }
            }
        }
    }

    private RawFrame awaitDebit(DeviceController root, OcrHelper ocr, int slot, int before) throws Exception {
        long start = System.nanoTime();
        while (System.nanoTime() - start < 5_000_000_000L) {
            Thread.sleep(100);
            RawFrame current = capture(root);
            requireSlot(current, slot, true);
            int balance = ocr.readMedals(current);
            if (balance < 0 || balance == before) continue;
            if (!isExpectedDebit(before, balance)) throw new IllegalStateException("勋章扣减异常，请手动检查");
            Thread.sleep(150);
            RawFrame stable = capture(root);
            requireSlot(stable, slot, true);
            if (ocr.readMedals(stable) == balance) return stable;
        }
        throw new IllegalStateException("未确认本次扣费，已停止，请手动检查");
    }

    private RawFrame ensureZhuzhanPage(DeviceController root, OcrHelper ocr) throws Exception {
        int unknownCount = 0;
        for (int step = 1; step <= 35 && !stopRequested; step++) {
            checkActive();
            String focus = root.getFocusedWindow();
            boolean needLaunch = (!root.isNonRootMode() && (focus == null || !focus.contains(ConfigStore.GAME_PACKAGE)))
                    || (root.isNonRootMode() && focus != null && !focus.isEmpty() && !focus.contains(ConfigStore.GAME_PACKAGE));
            if (needLaunch) {
                log("正在拉起 豆豆mt...");
                checkActive();
                root.launchGame();
                Thread.sleep(3500);
                continue;
            }
            RawFrame f = capture(root);
            String st = ocr.detectPageState(f);
            checkActive();
            switch (st) {
                case "NETWORK_ERROR":
                    restartCount++;
                    if (restartCount > MAX_AUTO_RESTARTS) {
                        throw new RuntimeException("自动重启次数超限，请检查网络");
                    }
                    log("检测到 Network Connect Error 断线弹窗，强退重启 豆豆mt (第" + restartCount + "次)...");
                    setStatus("断线重启游戏中(" + restartCount + ")...");
                    checkActive();
                    root.forceRestartGame();
                    unknownCount = 0;
                    break;
                case "ZHUZHAN":
                case "ZHUZHAN_POPUP":
                    return f;
                case "HERO_SELECT":
                    log("检测到选择英雄页，点击右上角蓝色返回...");
                    tap(root, HERO_SELECT_BACK_BTN);
                    Thread.sleep(700);
                    unknownCount = 0;
                    break;
                case "LOGIN":
                    log("检测到登录页，点击进入游戏...");
                    tap(root, LOGIN_ENTER);
                    Thread.sleep(3500);
                    unknownCount = 0;
                    break;
                case "NOTICE":
                    log("检测到公告页，点击关闭...");
                    tap(root, NOTICE_CLOSE);
                    Thread.sleep(1200);
                    unknownCount = 0;
                    break;
                case "HOME":
                    log("检测到首页，点击场外助战...");
                    tap(root, HOME_ZHUZHAN);
                    Thread.sleep(1500);
                    unknownCount = 0;
                    break;
                case "INGAME_OTHER":
                    log("检测到游戏其他页，返回主页...");
                    tap(root, HOME_NAV);
                    Thread.sleep(1200);
                    unknownCount = 0;
                    break;
                default:
                    unknownCount++;
                    if (unknownCount >= 8) {
                        throw new IllegalStateException("页面无法识别，已停止");
                    } else {
                        Thread.sleep(1800);
                    }
                    break;
            }
        }
        checkActive();
        throw new RuntimeException("未能自动进入场外助战页面");
    }

    private RawFrame closePopupIfOpen(DeviceController root, RawFrame f) throws Exception {
        int slot = FrameAnalyzer.getSelectedSlot(f);
        if (FrameAnalyzer.isPopupOpen(f)) {
            tapVerified(root, f, slot, POPUP_CLOSE_BTN);
            for (int i = 0; i < 5; i++) {
                Thread.sleep(300);
                f = capture(root);
                if (matchesSlot(f, slot, false)) return f;
            }
            throw new IllegalStateException("无法确认弹窗已关闭");
        }
        return f;
    }

    private RawFrame selectSlot(DeviceController root, int slotNum) throws Exception {
        int[] pt = SLOT_CENTERS[slotNum - 1];
        boolean tapped = false;
        for (int i = 0; i < 8; i++) {
            RawFrame f = capture(root);
            if (matchesSlot(f, slotNum, false)) return f;
            int current = FrameAnalyzer.getSelectedSlot(f);
            if (!tapped && matchesSlot(f, current, false)) {
                tap(root, pt);
                tapped = true;
            }
            Thread.sleep(400);
        }
        throw new IllegalStateException("无法确认已选中槽位 " + slotNum);
    }

    private void beepHit() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
            new Handler(Looper.getMainLooper()).postDelayed(tg::release, 500);
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 300);
        } catch (Exception ignored) {
        }
    }

    private void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String full = "[" + ts + "] " + msg;
        listener.onLog(full);
        appendLogFile(full);
    }

    private void logFileOnly(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        appendLogFile("[" + ts + "] " + msg);
    }

    private synchronized void appendLogFile(String line) {
        if (currentLogFile == null) return;
        try (OutputStreamWriter osw = new OutputStreamWriter(
                new FileOutputStream(currentLogFile, true), StandardCharsets.UTF_8)) {
            osw.write(line);
            osw.write('\n');
        } catch (Exception ignored) {
        }
    }

    private void setStatus(String s) {
        listener.onStatus(s);
    }
}
