package com.mt.zhuzhanhelper;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.*;

public class DailySafetyTest {
    @Test public void taskIdsAndSelectedLevelsAreValid() {
        Set<String> ids = new HashSet<>();
        int mirrors = 0;
        for (DailyConfig.DailyTaskDef task : DailyConfig.ALL_TASKS) {
            assertTrue(ids.add(task.id));
            if (task.id.startsWith("mirror_")) mirrors += task.levels.size();
            if (task.levels.isEmpty()) {
                assertNull(DailyConfig.validLevel(task, "无此关卡"));
            } else {
                assertEquals(task.levels.get(0), DailyConfig.validLevel(task, "旧版关卡"));
                for (String level : task.levels) assertEquals(level, DailyConfig.validLevel(task, level));
            }
        }
        assertEquals(79, mirrors);
        assertEquals(25, ids.size());
        assertEquals(12, new HashSet<>(DailyConfig.GUILD_DUNGEONS).size());
    }

    @Test public void configurationBoundsAlsoApplyWhenReadingLegacyValues() {
        assertEquals(0, DailyConfig.clampResets(-1));
        assertEquals(8, DailyConfig.clampResets(1000));
        assertEquals(3, DailyConfig.clampResets(3));
        assertEquals(DailyConfig.MODE_ZHUZHAN, DailyConfig.validMode(99));
        assertEquals(DailyConfig.MODE_PET_SECRET, DailyConfig.validMode(3));
    }

    @Test public void gameDayChangesAtFourEvenAtYearBoundary() {
        Calendar local = Calendar.getInstance(TimeZone.getTimeZone("Asia/Hong_Kong"));
        local.set(2027, Calendar.JANUARY, 1, 3, 59, 59);
        assertEquals("20261231", DailyConfig.gameDayKey(local));
        local.add(Calendar.SECOND, 1);
        assertEquals("20270101", DailyConfig.gameDayKey(local));
        local.set(2028, Calendar.MARCH, 1, 0, 0, 0);
        assertEquals("20280229", DailyConfig.gameDayKey(local));
    }

    @Test public void restrictedActivitiesHaveAnOvernightWindow() {
        assertFalse(DailyRunner.isClosedHour(2));
        assertTrue(DailyRunner.isClosedHour(3));
        assertTrue(DailyRunner.isClosedHour(9));
        assertFalse(DailyRunner.isClosedHour(10));
        assertFalse(DailyRunner.isClosedHour(23));
    }

    @Test public void countParsingDistinguishesExhaustedFromUnreadable() {
        assertEquals(5, DailyRunner.parseRemainCount("剩余进攻次数： 5"));
        assertEquals(0, DailyRunner.parseRemainCount("今日剩余0次"));
        assertEquals(1, DailyRunner.parseGuildRemainCount("剩余进攻次数:l"));
        assertEquals(0, DailyRunner.parseGuildRemainCount("剩余进攻次数:O"));
        assertEquals(-1, DailyRunner.parseRemainCount("关闭剩余：17小时"));
        assertEquals(-1, DailyRunner.parseRemainCount("剩余次数:"));
        assertEquals(-1, DailyRunner.parseRemainCount("剩余次数:999999999999999"));
        assertEquals(-1, DailyRunner.parseRemainCount(null));
        assertTrue(DailyRunner.isAttemptsExhausted("扫荡次数不足"));
        assertFalse(DailyRunner.isAttemptsExhausted("体力不足"));
        assertFalse(DailyRunner.isAttemptsExhausted("挑战次数尚未用尽"));
    }

    @Test public void stageSelectionHonorsDifficultyAndTrialNumber() {
        assertTrue(DailyRunner.matchesDifficulty("元能精华(困准)", "困难"));
        assertFalse(DailyRunner.matchesDifficulty("元能精华（简单）", "困难"));
        assertTrue(DailyRunner.matchesDifficulty("英雄（黑）III", "黑三"));
        assertTrue(DailyRunner.matchesDifficulty("英雄（黑）Ⅲ", "黑三"));
        assertFalse(DailyRunner.matchesDifficulty("英雄（黑）II体力:3", "黑三"));
        assertFalse(DailyRunner.matchesDifficulty("英雄（黑）I", "黑三"));
    }

    @Test public void genericConfirmationNeverApprovesSpending() {
        for (String text : Arrays.asList("确认召唤，消耗50符石", "体力不足", "购买体力", "使用药水", "出售", "兑换")) {
            assertTrue(text, DailyRunner.isResourcePrompt(text));
        }
        assertFalse(DailyRunner.isResourcePrompt("获得战利品"));
        assertTrue(DailyRunner.canDismissDialog("确认扫荡本章"));
        assertFalse(DailyRunner.canDismissDialog("确认扫荡本章，消耗10符石"));
        assertFalse(DailyRunner.canDismissDialog("提示 | 确认"));
        assertFalse(DailyRunner.allowStaminaPurchase(false, "是否购买体力"));
        assertFalse(DailyRunner.allowStaminaPurchase(true, "体力不足"));
        assertFalse(DailyRunner.allowStaminaPurchase(true, "购买体力药水"));
        assertFalse(DailyRunner.allowStaminaPurchase(true, "自动购买体力"));
        assertFalse(DailyRunner.allowStaminaPurchase(true, "购买体力，符石不足，请充值"));
        assertTrue(DailyRunner.allowStaminaPurchase(true, "是否购买体力"));
    }

    @Test public void freeSummoningRequiresPositiveReadableCount() {
        assertTrue(DailyRunner.hasFreeSummon("免費 × 8"));
        assertTrue(DailyRunner.hasFreeSummon("免费次数：3次"));
        assertFalse(DailyRunner.hasFreeSummon("免费×0"));
        assertFalse(DailyRunner.hasFreeSummon("免费次数:0/5"));
        assertFalse(DailyRunner.hasFreeSummon("免费"));
        assertFalse(DailyRunner.hasFreeSummon("消耗符石，免费×5"));
    }

    @Test public void energySweepRequiresSpecificStageAndButton() {
        assertTrue(DailyRunner.isEnergyStage("33-4 女祭司埃苏尔", "扫荡"));
        assertFalse(DailyRunner.isEnergyStage("33-4", "挑战"));
        assertFalse(DailyRunner.isEnergyStage("女祭司", "扫荡"));
        assertFalse(DailyRunner.isEnergyStage("33-3", "扫荡"));
        assertFalse(DailyRunner.isEnergyStage("33-40", "扫荡"));
        assertFalse(DailyRunner.isEnergyStage("33-3女祭司埃苏尔", "扫荡"));
        assertFalse(DailyRunner.isEnergyStage("133-4", "扫荡"));
    }

    @Test public void retryOnlyUsesAnEnabledGoldButtonWithinLimit() {
        assertTrue(DailyRunner.canGoldRetry(true, "金币挑战", 1, true, 11));
        assertFalse(DailyRunner.canGoldRetry(false, "金币挑战", 1, true, 0));
        assertFalse(DailyRunner.canGoldRetry(true, "金币挑战", -1, true, 0));
        assertFalse(DailyRunner.canGoldRetry(true, "金币挑战", 1, true, 12));
        assertFalse(DailyRunner.canGoldRetry(true, "金币挑战", 0, true, 1));
        assertFalse(DailyRunner.canGoldRetry(true, "金币挑战", 1, false, 1));
        assertFalse(DailyRunner.canGoldRetry(true, "符石挑战", 1, true, 1));
        assertFalse(DailyRunner.canGoldRetry(true, "继续挑战", -1, true, 1));
    }

    @Test public void lastCrusadeResetIsSavedForTomorrow() {
        assertFalse(DailyRunner.reserveCrusadeChapter(0, 0, 0));
        assertFalse(DailyRunner.reserveCrusadeChapter(1, 2, 1));
        assertTrue(DailyRunner.reserveCrusadeChapter(1, 2, 0));
        assertTrue(DailyRunner.reserveCrusadeChapter(2, 2, 1));
    }

    private static RootController.RawFrame frame() {
        return new RootController.RawFrame(720, 1280, new byte[720 * 1280 * 4]);
    }

    private static void paint(RootController.RawFrame frame, int x, int y, int width, int height, int r, int g, int b) {
        for (int j = y; j < y + height; j++) {
            for (int i = x; i < x + width; i++) {
                int offset = 4 * (j * frame.width + i);
                frame.rgba[offset] = (byte) r;
                frame.rgba[offset + 1] = (byte) g;
                frame.rgba[offset + 2] = (byte) b;
            }
        }
    }

    @Test public void sweepOptionsHandleCheckedDisabledLockedAndIncompleteFrames() {
        RootController.RawFrame f = frame();
        int[] point = {308, 875};
        assertEquals(-1, DailyRunner.checkboxState(f, point));
        assertFalse(DailyRunner.optionMatches(-1, false));
        assertFalse(DailyRunner.optionMatches(-1, true));
        paint(f, 293, 860, 30, 30, 80, 40, 10);
        assertEquals(0, DailyRunner.checkboxState(f, point));
        paint(f, 300, 870, 12, 12, 50, 210, 20);
        assertEquals(1, DailyRunner.checkboxState(f, point));
        assertFalse(DailyRunner.optionMatches(1, false));
        assertFalse(DailyRunner.optionMatches(0, true));
        paint(f, 300, 870, 12, 12, 185, 185, 185);
        assertEquals(2, DailyRunner.checkboxState(f, point));
        assertTrue(DailyRunner.optionMatches(2, false));
    }

    @Test public void listMovementDetectionIgnoresTimersOutsideTitleArea() {
        RootController.RawFrame previous = frame(), next = frame();
        paint(next, 500, 300, 100, 100, 255, 255, 255);
        assertTrue(DailyRunner.sameListLayout(previous, next));
        paint(next, 60, 450, 240, 40, 255, 255, 255);
        assertFalse(DailyRunner.sameListLayout(previous, next));
        assertFalse(DailyRunner.sameListLayout(previous, new RootController.RawFrame(1, 1, new byte[4])));
    }

    @Test public void aVisibleTabDoesNotProveItIsSelected() {
        RootController.RawFrame f = frame();
        paint(f, 35, 150, 90, 60, 145, 92, 55);
        paint(f, 175, 150, 90, 60, 145, 75, 56);
        assertFalse(DailyRunner.isDungeonTabSelected(f, 80));
        assertTrue(DailyRunner.isDungeonTabSelected(f, 220));
        assertFalse(DailyRunner.isDungeonTabSelected(f, 360));
    }
}
