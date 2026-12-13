package com.mt.zhuzhanhelper;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import com.mt.zhuzhanhelper.OcrHelper.ActivationInfo;
import com.mt.zhuzhanhelper.OcrHelper.Fragment;
import com.mt.zhuzhanhelper.OcrHelper.MatchEval;
import com.mt.zhuzhanhelper.RootController.RawFrame;

import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.List;

public class ZhuzhanSafetyTest {
    private static MatchEval evaluate(String... lines) {
        return OcrHelper.evaluateTarget(OcrHelper.parseActivation(Arrays.asList(lines)),
                ConfigStore.getDefaultTargets().get(0));
    }

    @Test public void reserveAppliesToEveryDebitWithoutOverflow() {
        assertFalse(ZhuzhanRunner.canSpend(-1, 0));
        assertFalse(ZhuzhanRunner.canSpend(4, 0));
        assertFalse(ZhuzhanRunner.canSpend(50, 50));
        assertFalse(ZhuzhanRunner.canSpend(54, 50));
        assertTrue(ZhuzhanRunner.canSpend(55, 50));
        assertFalse(ZhuzhanRunner.canSpend(Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertFalse(ZhuzhanRunner.canSpend(25, -1));
        assertTrue(ZhuzhanRunner.isExpectedDebit(5, 0));
        assertTrue(ZhuzhanRunner.isExpectedDebit(123456, 123451));
        for (int after : new int[]{-1, 49, 51, 55, 60}) {
            assertFalse(ZhuzhanRunner.isExpectedDebit(55, after));
        }
    }

    @Test public void ambiguousMedalTextIsNotABalance() {
        assertEquals(123456, OcrHelper.parseMedals("助战勋章：123456"));
        assertEquals(0, OcrHelper.parseMedals("0"));
        for (String text : new String[]{"", "5|500", "1234567890", "勋章不足5", "-1", "1.5", "金币10000"}) {
            assertEquals(text, -1, OcrHelper.parseMedals(text));
        }
    }

    @Test public void fragmentsAreGroupedBeforeSortingLeftToRight() {
        // 0 与 20 以及 20 与 40 均邻近，但 0 和 40 不应属于同一行。
        List<Fragment> fragments = Arrays.asList(new Fragment(0, 40, "C"),
                new Fragment(20, 0, "B"), new Fragment(10, 20, "A"));
        assertEquals(Arrays.asList("AB", "C"), OcrHelper.mergeRows(fragments, 1));
    }

    @Test public void fullAliasMatchesWhileSubstringsOnlyRequireReview() {
        assertTrue(evaluate("场外激活：可為泰兰姐増加生命4950", "生命＋9901X加成比例50％").isHit);
        for (String hero : new String[]{"泰兰", "新泰兰妲", "泰兰公主"}) {
            MatchEval result = evaluate("可为" + hero + "增加生命4950", "生命+9901X50%");
            assertFalse(hero, result.isHit);
            assertTrue(hero, result.isSuspect);
        }
        assertFalse(evaluate("可为乌瑟尔增加生命4950", "生命+9901X50%", "泰兰妲").isHit);
        assertFalse(evaluate("可为泰兰妲增加生命4949", "生命+9899X50%").isHit);
    }

    private static ActivationInfo savedLife(String hero) {
        return OcrHelper.parseActivation(Arrays.asList(
                "场外激活:可为" + hero + "增加生命4953", "生命+9907X加成比例50%(已满)"));
    }

    @Test public void savedHitRequiresIndependentFullNameAfterKnownPrefix() {
        ConfigStore.SlotTarget target = ConfigStore.getDefaultTargets().get(0);
        ActivationInfo first = savedLife("泰兰");
        ActivationInfo second = savedLife("泰兰妲");
        assertTrue(OcrHelper.evaluateTarget(first, target).isSuspect);
        assertFalse(OcrHelper.evaluateTarget(first, target).isHit);
        assertTrue(ZhuzhanRunner.canConfirmSavedHit(first, second, target));
        assertFalse(OcrHelper.evaluateTarget(first, target).isHit);
        assertFalse(ZhuzhanRunner.canConfirmSavedHit(second, first, target));
        assertFalse(ZhuzhanRunner.canConfirmSavedHit(second, second, target));
    }

    @Test public void savedHitRejectsSubstringsSuffixesAndAliasOnlyRechecks() {
        ConfigStore.SlotTarget target = ConfigStore.getDefaultTargets().get(0);
        for (String hero : new String[]{"泰", "新泰兰妲", "泰兰公主", "泰兰姐", "乌瑟尔"}) {
            assertFalse(hero, ZhuzhanRunner.canConfirmSavedHit(savedLife(hero), savedLife("泰兰妲"), target));
        }
        for (String hero : new String[]{"泰兰", "泰兰姐", "泰兰德", "泰兰公主", "新泰兰妲", "乌瑟尔"}) {
            assertFalse(hero, ZhuzhanRunner.canConfirmSavedHit(savedLife("泰兰"), savedLife(hero), target));
        }
        ConfigStore.SlotTarget uther = ConfigStore.getDefaultTargets().get(2);
        assertTrue(OcrHelper.evaluateTarget(savedLife("瑟尔"), uther).isSuspect);
        assertFalse(ZhuzhanRunner.canConfirmSavedHit(savedLife("瑟尔"), savedLife("乌瑟尔"), uther));
    }

    @Test public void savedHitRejectsConflictingMissingOrInconsistentValues() {
        ConfigStore.SlotTarget target = ConfigStore.getDefaultTargets().get(0);
        ActivationInfo first = savedLife("泰兰");
        ActivationInfo second = savedLife("泰兰妲");
        // 9906 和 9907 在 50% 时都显示实际值 4953，仍须逐项核对。
        for (String[] lines : new String[][]{
                {"可为泰兰妲增加生命4953", "生命+9906X50%"},
                {"可为泰兰妲增加生命4854", "生命+9907X49%"},
                {"可为泰兰妲增加生命4954", "生命+9907X50%"},
                {"可为泰兰妲增加生命4953", "生命+9907"},
                {"可为泰兰妲增加物理穿透2499", "物理穿透+4999X50%"},
                {"请点击继续重置"}, {""}
        }) {
            ActivationInfo other = OcrHelper.parseActivation(Arrays.asList(lines));
            assertFalse(Arrays.toString(lines), ZhuzhanRunner.canConfirmSavedHit(first, other, target));
        }
        ActivationInfo invalid = OcrHelper.parseActivation(Arrays.asList(
                "可为泰兰增加物理穿透4953", "生命+9907X50%"));
        assertFalse(invalid.consistent);
        assertFalse(ZhuzhanRunner.canConfirmSavedHit(invalid, second, target));
        target.minValue = 9908;
        assertFalse(ZhuzhanRunner.canConfirmSavedHit(first, second, target));
    }

    @Test public void invalidOrConflictingReadingsNeverTriggerSave() {
        String[][] cases = {
                {"可为泰兰妲增加生命4950", "生命+9900"},
                {"可为泰兰妲增加生命5049", "生命+9900X51%"},
                {"可为泰兰妲增加生命5000", "生命+10000X50%"},
                {"可为泰兰妲增加生命4951", "生命+9900X50%"},
                {"可为泰兰妲增加物理穿透4950", "生命+9900X50%"},
                {"可为泰兰妲增加生命4950", "生命+4294967296X50%"},
                {"生命+9900X50%"}, {""}
        };
        for (String[] lines : cases) {
            MatchEval result = evaluate(lines);
            assertFalse(Arrays.toString(lines), result.isHit);
            assertTrue(Arrays.toString(lines), result.isSuspect);
        }
    }

    @Test public void eachOfficialCapIsInclusive() {
        assertEquals(17, ConfigStore.ALL_ATTRS.length);
        for (String attr : ConfigStore.ALL_ATTRS) {
            int max = ConfigStore.getAttrMaxValue(attr);
            String displayed = attr.equals("法伤") || attr.equals("物伤") ? attr + "加成" : attr;
            for (int base : new int[]{max, max + 1}) {
                ActivationInfo info = OcrHelper.parseActivation(Arrays.asList(
                        "可为铜须增加" + displayed + (base / 2), displayed + "+" + base + "X50%"));
                assertEquals(displayed, attr, info.attr);
                assertEquals(displayed, base == max, info.consistent);
            }
        }
    }

    @Test public void invalidOrBlankFrameDoesNotAuthorizeActions() {
        for (RawFrame f : new RawFrame[]{null, new RawFrame(720, 1280, new byte[4]),
                new RawFrame(720, 1280, new byte[720 * 1280 * 4])}) {
            assertFalse(FrameAnalyzer.isPopupOpen(f));
            assertFalse(FrameAnalyzer.isSaveButtonEnabled(f));
            assertFalse(FrameAnalyzer.isBattleSpeedHigh(f));
            assertFalse(ZhuzhanRunner.matchesSlot(f, 1, true));
            assertFalse(ZhuzhanRunner.matchesSlot(f, 0, false));
        }
    }

    @Test public void privateScreenshotFixturesMatchExpectedSlotAndPopup() throws Exception {
        File samples = new File("../../截图/助战");
        assumeTrue("本地截图不随代码分发", samples.isDirectory());
        for (int slot = 1; slot <= 6; slot++) {
            RawFrame f = read(new File(samples, "助战页-" + slot + ".png"));
            assertTrue(ZhuzhanRunner.matchesSlot(f, slot, false));
            assertFalse(FrameAnalyzer.isSaveButtonEnabled(f));
        }
        RawFrame waiting = read(new File(samples, "重置激活.png"));
        RawFrame result = read(new File(samples, "继续重置.png"));
        assertTrue(ZhuzhanRunner.matchesSlot(waiting, 1, true));
        assertTrue(ZhuzhanRunner.matchesSlot(result, 1, true));
        assertTrue(FrameAnalyzer.canContinueRoll(waiting));
        assertTrue(FrameAnalyzer.canContinueRoll(result));
        assertFalse(FrameAnalyzer.isSaveButtonEnabled(waiting));
        assertTrue(FrameAnalyzer.isSaveButtonEnabled(result));
        assertFalse(ZhuzhanRunner.matchesSlot(result, 2, true));

        for (int y = 600; y <= 606; y++) {
            Arrays.fill(result.rgba, (y * 720 + 420) * 4, (y * 720 + 515) * 4, (byte) 100);
        }
        assertTrue(FrameAnalyzer.isPopupOpen(result));
        assertFalse(FrameAnalyzer.canContinueRoll(result));
    }

    private static RawFrame read(File file) throws ReflectiveOperationException {
        // Android 编译时不提供 java.desktop，JVM 测试运行时由 JDK 解码 PNG。
        Object image = Class.forName("javax.imageio.ImageIO").getMethod("read", File.class).invoke(null, file);
        Class<?> type = image.getClass();
        int w = (int) type.getMethod("getWidth").invoke(image);
        int h = (int) type.getMethod("getHeight").invoke(image);
        int[] pixels = (int[]) type.getMethod("getRGB", int.class, int.class, int.class, int.class,
                int[].class, int.class, int.class).invoke(image, 0, 0, w, h, null, 0, w);
        byte[] rgba = new byte[w * h * 4];
        int pos = 0;
        for (int pixel : pixels) {
            rgba[pos++] = (byte) (pixel >> 16);
            rgba[pos++] = (byte) (pixel >> 8);
            rgba[pos++] = (byte) pixel;
            rgba[pos++] = (byte) 255;
        }
        return new RawFrame(w, h, rgba);
    }
}
