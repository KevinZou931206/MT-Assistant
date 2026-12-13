package com.mt.zhuzhanhelper;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.*;

/** 仅从测试 APK 的本地截图回放真实 ML Kit 识别，不创建控制会话、不启动任何任务。 */
@RunWith(AndroidJUnit4.class)
public class ReplayTest {
    private static final String TAG = "MTReplay";
    private static final int WIDTH = 720;
    private static final int HEIGHT = 1280;
    private static final int ROW_TOLERANCE = 25;
    private OcrHelper ocr;
    private ZhuzhanRunner assist;
    private DailyRunner daily;
    private PetRunner pet;

    @Before public void setUp() {
        ocr = new OcrHelper();
        ZhuzhanRunner.Listener listener = new ZhuzhanRunner.Listener() {
            @Override public void onLog(String msg) { Log.i(TAG, msg); }
            @Override public void onStatus(String status) { Log.i(TAG, status); }
            @Override public void onStateChanged(boolean running) { assertFalse(running); }
        };
        assist = new ZhuzhanRunner(InstrumentationRegistry.getInstrumentation().getTargetContext(), listener);
        daily = new DailyRunner(InstrumentationRegistry.getInstrumentation().getTargetContext(), listener);
        pet = new PetRunner(InstrumentationRegistry.getInstrumentation().getTargetContext(), listener);
    }

    @After public void close() {
        if (ocr != null) ocr.close();
    }

    static RootController.RawFrame load(String file, int offsetY) throws IOException {
        AssetManager assets = InstrumentationRegistry.getInstrumentation().getContext().getAssets();
        String[] names = assets.list("");
        Assume.assumeTrue("未提供回放截图 " + file, names != null && Arrays.asList(names).contains(file));
        Bitmap bitmap;
        try (InputStream in = assets.open(file)) {
            bitmap = BitmapFactory.decodeStream(in);
        }
        assertNotNull("无法解码 " + file, bitmap);
        int[] pixels = new int[WIDTH * HEIGHT];
        try {
            assertEquals(file, WIDTH, bitmap.getWidth());
            assertEquals(file, offsetY == 0 ? HEIGHT : 1560, bitmap.getHeight());
            bitmap.getPixels(pixels, 0, WIDTH, 0, offsetY, WIDTH, HEIGHT);
        } finally {
            bitmap.recycle();
        }
        byte[] rgba = new byte[pixels.length * 4];
        int offset = 0;
        for (int pixel : pixels) {
            rgba[offset++] = (byte) (pixel >>> 16);
            rgba[offset++] = (byte) (pixel >>> 8);
            rgba[offset++] = (byte) pixel;
            rgba[offset++] = (byte) (pixel >>> 24);
        }
        return new RootController.RawFrame(WIDTH, HEIGHT, rgba);
    }

    // 先 load 截图，再读同批次期望。无截图可跳过，已提供截图却缺少期望则测试失败。
    // 本地 .local/replay-expected.properties 为 UTF-8，仅打入 androidTest。
    private static String expected(String key) throws IOException {
        AssetManager assets = InstrumentationRegistry.getInstrumentation().getContext().getAssets();
        Properties values = new Properties();
        try (InputStreamReader in = new InputStreamReader(
                assets.open("replay-expected.properties"), StandardCharsets.UTF_8)) {
            values.load(in);
        }
        String value = values.getProperty(key, "").trim();
        assertFalse("缺少回放期望 " + key, value.isEmpty());
        return value;
    }

    static int expectedCount(String key) throws IOException {
        String text = expected(key);
        assertTrue("回放期望必须为非负整数 " + key, text.matches("[0-9]+"));
        return Integer.parseInt(text);
    }

    // slot1 至 slot6、roll 均按 英雄,属性,基准值,实际值 提供。数值不能由待测识别器生成。
    private static void assertActivation(String result, String key, OcrHelper.ActivationInfo info)
            throws IOException {
        String[] fields = expected(key).split(",", -1);
        assertEquals(key, 4, fields.length);
        assertFalse(key, fields[0].trim().isEmpty());
        assertFalse(key, fields[1].trim().isEmpty());
        assertEquals(result, fields[0], info.hero);
        assertEquals(result, fields[1], info.attr);
        assertEquals(result, Integer.parseInt(fields[2]), info.baseVal);
        assertEquals(result, Integer.parseInt(fields[3]), info.effVal);
        assertEquals(result, 50, info.pct);
        assertTrue(result, info.consistent);
    }

    private void assertActivity(String file, int expectedY, String... keywords) throws Exception {
        RootController.RawFrame frame = load(file, 175);
        int y = daily.matchActivityInFrame(frame, ocr, 1035, keywords);
        String result = file + " " + keywords[0] + " y=" + y;
        Log.i(TAG, result);
        assertTrue(result, DailyRunner.isDungeonTabSelected(frame, 490));
        if (expectedY == -1) assertEquals(result, -1, y);
        else assertTrue(result, Math.abs(y - expectedY) <= ROW_TOLERANCE);
    }

    private void assertStage(String file, String stage, int expectedY) throws Exception {
        int[] point = daily.findStageLineInFrame(load(file, 175), ocr, stage, "");
        String result = file + " " + stage + " " + Arrays.toString(point);
        Log.i(TAG, result);
        assertNotNull(result, point);
        assertEquals(result, 2, point.length);
        assertEquals(result, 300, point[0]);
        assertTrue(result, Math.abs(point[1] - expectedY) <= ROW_TOLERANCE);
    }

    @Test public void randomTrialNearBottom() throws Exception {
        assertActivity("end2.png", 934, "随机英雄试炼", "随机英雄");
    }

    @Test public void normalHeroTrialIsNotRandomTrial() throws Exception {
        assertActivity("events.png", -1, "随机英雄试炼", "随机英雄");
    }

    @Test public void hallOfHeroes() throws Exception {
        assertActivity("materials1.png", 333, "英灵殿堂", "黑金卡材料", "英灵殿", "殿堂-黑金");
    }

    @Test public void goldHallDifficulty() throws Exception {
        int[] point = daily.findStageLineInFrame(load("qa5-u109.png", 175), ocr, "潜行者殿堂", "困难");
        assertNotNull(point);
        assertEquals(300, point[0]);
        assertTrue(Math.abs(point[1] - 383) <= ROW_TOLERANCE);
        assertNull(daily.findStageLineInFrame(load("qa5-u094.png", 175), ocr, "潜行者殿堂", "困难"));
    }

    @Test public void blackThirdStage() throws Exception {
        RootController.RawFrame list = load("qa5-hei1.png", 175);
        assertFalse(DailyRunner.hasBlackThreeBars(list, 342));
        assertFalse(DailyRunner.hasBlackThreeBars(list, 486));
        assertTrue(DailyRunner.hasBlackThreeBars(list, 630));
        int[] point = daily.findStageLineInFrame(list, ocr, "黑", "黑三");
        assertNotNull(point);
        assertEquals(300, point[0]);
        assertTrue(Math.abs(point[1] - 630) <= ROW_TOLERANCE);
        assertNull(daily.findStageLineInFrame(load("qa5-hei2.png", 175), ocr, "黑", "黑三"));
    }

    @Test public void dailyCardShowsItsOwnAttempts() throws Exception {
        RootController.RawFrame first = load("qa5-k004.png", 175);
        RootController.RawFrame exhausted = load("qa5-u000.png", 175);
        assertEquals(0, DailyRunner.limitedAttempts(exhausted, ocr, "光明游侠传"));
        assertEquals(-1, DailyRunner.limitedAttempts(exhausted, ocr, "年兽送福"));
        assertEquals(10, DailyRunner.limitedAttempts(load("qa5-n115.png", 175), ocr, "光明游侠传"));
        assertEquals(11, DailyRunner.limitedAttempts(first, ocr, "年兽送福"));
        assertEquals(11, DailyRunner.cardRemaining(first, ocr, 331));
        assertEquals(3, DailyRunner.cardRemaining(load("qa5-n035.png", 175), ocr, 331));
        assertEquals(1, DailyRunner.cardRemaining(load("qa5-n084.png", 175), ocr, 331));
        assertEquals(0, DailyRunner.cardRemaining(load("qa5-n107.png", 175), ocr, 331));
        assertEquals(10, DailyRunner.cardRemaining(load("qa5-n115.png", 175), ocr, 331));
        assertEquals(-1, DailyRunner.cardRemaining(first, ocr, 502));
        assertEquals(-1, DailyRunner.cardRemaining(load("qa5-j006.png", 175), ocr, 331));
    }

    @Test public void druidStage() throws Exception {
        assertStage("hallb1.png", "神棍德", 394);
    }

    @Test public void stonePackStage() throws Exception {
        assertStage("materials3.png", "原石礼包", 630);
    }

    private static DeviceController oneCapture(RootController.RawFrame frame) {
        int[] count = {0};
        return (DeviceController) Proxy.newProxyInstance(DeviceController.class.getClassLoader(),
                new Class<?>[]{DeviceController.class}, (proxy, method, args) -> {
                    assertEquals("禁止额外操作", "captureScreen", method.getName());
                    assertEquals("只能取一帧", 1, ++count[0]);
                    return frame;
                });
    }

    private static OcrHelper.ActivationInfo shortReading() throws IOException {
        // 模拟一次简称漏读，只有再次核对整张截图才能确认。
        int life = expectedCount("life");
        return OcrHelper.parseActivation(Arrays.asList(
                "场外激活:可为泰兰增加生命" + life / 2, "生命+" + life + "X加成比例50%(已满)"));
    }

    @Test public void savedTyrande() throws Exception {
        RootController.RawFrame frame = load("live181-tyrande.png", 175);
        assertTrue(ZhuzhanRunner.matchesSlot(frame, 1, false));
        ConfigStore.SlotTarget target = ConfigStore.getDefaultTargets().get(0);
        target.minValue = 9899;
        OcrHelper.ActivationInfo normal = ocr.readActivation(frame, 155, 740, 500, 115, false);
        OcrHelper.ActivationInfo strict = ocr.readActivation(frame, 155, 740, 500, 115, true);
        Log.i(TAG, "普通 " + normal.rawText + "，高精度 " + strict.rawText);
        assertEquals("泰兰妲", normal.hero);
        assertTrue(OcrHelper.evaluateTarget(
                assist.confirmSavedName(oneCapture(frame), ocr, frame, target, strict), target).isHit);
        OcrHelper.ActivationInfo first = shortReading();
        assertTrue(OcrHelper.evaluateTarget(first, target).isSuspect);
        OcrHelper.ActivationInfo saved = assist.confirmSavedName(
                oneCapture(load("live181-tyrande.png", 175)), ocr, frame, target, first);
        assertTrue(saved.rawText, OcrHelper.evaluateTarget(saved, target).isHit);
        assertEquals("泰兰妲", saved.hero);
        int life = expectedCount("life");
        assertEquals(life, saved.baseVal);
        assertEquals(life / 2, saved.effVal);
        assertEquals(50, saved.pct);
    }

    @Test public void savedNameCheckStopsOnChangedScreen() throws Exception {
        RootController.RawFrame frame = load("live181-tyrande.png", 175);
        ConfigStore.SlotTarget target = ConfigStore.getDefaultTargets().get(0);
        for (String file : new String[]{"助战页-2.png", "重置激活.png", "助战页-1.png"}) {
            DeviceController changed = oneCapture(load(file, 0));
            assertThrows(file, IllegalStateException.class,
                    () -> assist.confirmSavedName(changed, ocr, frame, target, shortReading()));
        }
        assist.stop();
        assertThrows(InterruptedException.class,
                () -> assist.confirmSavedName(oneCapture(frame), ocr, frame, target, shortReading()));
    }

    private void assertSlot(int slot) throws Exception {
        String file = "助战页-" + slot + ".png";
        RootController.RawFrame frame = load(file, 0);
        int selected = FrameAnalyzer.getSelectedSlot(frame);
        OcrHelper.ActivationInfo info = ocr.readActivation(frame, 155, 740, 500, 115, true);
        int medals = ocr.readMedals(frame);
        String result = file + " 选中=" + selected + " 英雄=" + info.hero + " 属性=" + info.attr
                + "+" + info.baseVal + " 实际=" + info.effVal + " 比例=" + info.pct
                + "% 一致=" + info.consistent + " 勋章=" + medals + " OCR=" + info.rawText;
        Log.i(TAG, result);
        assertEquals(result, slot, selected);
        assertActivation(result, "slot" + slot, info);
        assertEquals(result, expectedCount("medals"), medals);
    }

    @Test public void slot1() throws Exception { assertSlot(1); }
    @Test public void slot2() throws Exception { assertSlot(2); }
    @Test public void slot3() throws Exception { assertSlot(3); }
    @Test public void slot4() throws Exception { assertSlot(4); }
    @Test public void slot5() throws Exception { assertSlot(5); }
    @Test public void slot6() throws Exception { assertSlot(6); }

    private void assertResetDialog(String file, boolean waiting) throws Exception {
        RootController.RawFrame frame = load(file, 0);
        OcrHelper.ActivationInfo info = ocr.readActivation(frame, 85, 405, 550, 100, false);
        int medals = ocr.readMedals(frame);
        boolean save = FrameAnalyzer.isSaveButtonEnabled(frame);
        String result = file + " 等待=" + info.waiting + " 可保存=" + save
                + " 勋章=" + medals + " OCR=" + info.rawText;
        Log.i(TAG, result);
        assertTrue(result, FrameAnalyzer.isPopupOpen(frame));
        assertEquals(result, 1, FrameAnalyzer.getSelectedSlot(frame));
        int balance = expectedCount("medals");
        assertTrue("重置前至少需要 5 枚勋章", balance >= 5);
        assertEquals(result, waiting ? balance : balance - 5, medals);
        assertEquals(result, waiting, info.waiting);
        assertEquals(result, !waiting, save);
        if (!waiting) assertActivation(result, "roll", info);
    }

    @Test public void beforeRoll() throws Exception { assertResetDialog("重置激活.png", true); }
    @Test public void afterRoll() throws Exception { assertResetDialog("继续重置.png", false); }

    private void assertDungeonTab(String file, int expectedX) throws Exception {
        RootController.RawFrame frame = load(file, 175);
        for (int x : new int[]{80, 220, 360, 490}) {
            boolean selected = DailyRunner.isDungeonTabSelected(frame, x);
            String result = file + " x=" + x + " 选中=" + selected;
            Log.i(TAG, result);
            assertEquals(result, x == expectedX, selected);
        }
        assertFalse(file, daily.hasSweepOptions(frame, ocr));
    }

    @Test public void normalTab() throws Exception { assertDungeonTab("normal.png", 80); }
    @Test public void eliteTab() throws Exception { assertDungeonTab("elite.png", 220); }

    @Test public void eliteAutoDialog() throws Exception {
        RootController.RawFrame frame = load("eliteauto.png", 175);
        boolean hasOptions = daily.hasSweepOptions(frame, ocr);
        int buy = DailyRunner.checkboxState(frame, new int[]{308, 875});
        int potion = DailyRunner.checkboxState(frame, new int[]{602, 875});
        String result = "eliteauto.png 扫荡选项=" + hasOptions + " 购买=" + buy + " 药水=" + potion;
        Log.i(TAG, result);
        assertTrue(result, hasOptions);
        assertEquals(result, 1, buy);
        assertEquals(result, 2, potion);
        assertFalse(result, DailyRunner.optionMatches(buy, false));
        assertTrue(result, DailyRunner.optionMatches(potion, false));
    }

    @Test public void petEntryTab() throws Exception {
        RootController.RawFrame frame = load("petentry.png", 175);
        assertTrue(pet.hasPetTabs(frame, ocr));
        assertFalse(pet.isPetBag(frame, ocr));
    }

    @Test public void petSplitTab() throws Exception {
        RootController.RawFrame frame = load("petsplit.png", 175);
        assertTrue(pet.hasPetTabs(frame, ocr));
        assertFalse(pet.isPetSellPage(frame, ocr));
    }

    @Test public void petBag() throws Exception {
        RootController.RawFrame frame = load("petbag.png", 175);
        int[] page = pet.readPageInfo(frame, ocr);
        Log.i(TAG, "petbag.png " + Arrays.toString(page));
        assertTrue(pet.isPetBag(frame, ocr));
        assertArrayEquals(new int[]{1, 9}, page);
    }

    @Test public void petSalePreselectionSpansPages() throws Exception {
        RootController.RawFrame frame = load("petsell.png", 175);
        int[] page = pet.readPageInfo(frame, ocr);
        int count = pet.selectedCount(frame, ocr);
        Log.i(TAG, "petsell.png " + Arrays.toString(page) + " 已选=" + count);
        assertTrue(pet.isPetSellPage(frame, ocr));
        assertArrayEquals(new int[]{6, 6}, page);
        assertEquals(20, count);
        List<PetRunner.SellRowItem> rows = pet.detectSellRows(frame, ocr, 0);
        assertEquals(4, rows.size());
        for (int i = 0; i < rows.size(); i++) {
            PetRunner.SellRowItem row = rows.get(i);
            Log.i(TAG, "petsell.png " + row.name + " y=" + row.cy + " 勾选=" + row.checked);
            String check = "y=" + row.cy + " 同偏旁=" + PetRunner.matchingHorseRadicals(frame, row.cy)
                    + " 原彩=" + ocr.recognizeRegion(frame, 192, row.cy - 44, 220, 46, 2, 0).joined
                    + " 复核=" + ocr.recognizeRegion(frame, 193, row.cy - 38, 215, 39, 3, 0).joined
                    + " 复核2=" + ocr.recognizeRegion(frame, 192, row.cy - 41, 218, 41, 2, 0).joined;
            assertEquals(check, "骐骥", row.name);
            assertEquals(370 + 124 * i, row.cy, 3);
            assertTrue(row.checked);
            assertFalse(row.locked);
        }
        assertFalse(PetRunner.canConfirmSale(count, rows.size()));
    }

    private void assertPet(String file, boolean named) throws Exception {
        RootController.RawFrame frame = load(file, 175);
        String name = pet.readDetailPetName(frame, ocr);
        String series = pet.readPetSeries(frame, ocr);
        int level = pet.readDetailPetLevel(frame, ocr);
        int locked = pet.readProtection(frame, ocr);
        Map<String, Integer> stats = pet.parsePetDetailStats(frame, ocr);
        String result = file + " " + name + " " + series + " Lv." + level + " 锁=" + locked + " " + stats;
        Log.i(TAG, result);
        assertTrue(result, pet.isPetDetailModalOpen(frame, ocr));
        assertEquals(result, 1, level);
        assertEquals(result, named ? 1 : 0, locked);
        assertEquals(result, named ? expected("petName") : "骐骥", name);
        assertEquals(result, named ? "防御系" : "狂暴系", series);
        String[] keys = named
                ? new String[]{"生命", "攻击", "物理防御", "法术防御", "韧性", "闪避", "法术伤害", "免伤"}
                : new String[]{"生命", "攻击", "物理防御", "韧性", "闪避", "物理穿透", "免伤", "控制抗性"};
        int[] values = named ? new int[]{1506, 202, 151, 218, 71, 71, 71, 151}
                : new int[]{785, 388, 142, 71, 80, 37, 189, 80};
        for (int i = 0; i < keys.length; i++) {
            assertEquals(result, Integer.valueOf(values[i]), stats.get(keys[i]));
        }
        assertTrue(result, PetConfig.hasValidLevelOneStats(stats));
        PetConfig.PetEvalResult evaluation = PetConfig.evaluatePet(stats, series, new PetConfig());
        assertEquals(result, named, evaluation.keep);
        assertEquals(result, !named, PetConfig.verifiedForRemoval(name, series, stats));
    }

    @Test public void namedProtectedPet() throws Exception { assertPet("petdetail.png", true); }
    @Test public void unnamedWildPet() throws Exception { assertPet("petwild.png", false); }

    @Test public void petRealmBalanceAndPrice() throws Exception {
        RootController.RawFrame frame = load("realm.png", 175);
        int tickets = pet.readTickets(frame, ocr);
        int free = pet.readFreeUses(frame, ocr);
        int price = pet.readFivePrice(frame, ocr);
        String result = "realm.png 召唤券=" + tickets + " 鹰眼术=" + free + " 五连价格=" + price;
        boolean panel = pet.isRealmPanel(frame, ocr);
        int expectedTickets = expectedCount("tickets");
        if (!panel || tickets != expectedTickets) {
            for (int mode : new int[]{0, 2, 4}) {
                result += " mode=" + mode
                        + " x2=" + ocr.recognizeRegion(frame, 550, 536, 113, 34, 2, mode).joined
                        + " x3=" + ocr.recognizeRegion(frame, 550, 536, 113, 34, 3, mode).joined
                        + " x4=" + ocr.recognizeRegion(frame, 550, 536, 113, 34, 4, mode).joined
                        + " 宽=" + ocr.recognizeRegion(frame, 512, 535, 158, 36, 2, mode).joined
                        + " 五次=" + ocr.recognizeRegion(frame, 443, 690, 131, 48, 2, mode).joined
                        + " 保底=" + ocr.recognizeRegion(frame, 356, 501, 299, 37, 2, mode).joined;
            }
        }
        Log.i(TAG, result);
        assertTrue(result, panel);
        assertEquals(result, expectedTickets, tickets);
        assertEquals(result, expectedCount("freeUses"), free);
        assertEquals(result, 500, price);
    }
}
