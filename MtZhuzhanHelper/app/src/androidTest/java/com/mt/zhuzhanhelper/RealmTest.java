package com.mt.zhuzhanhelper;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/** 仅回放秘境购买、未翻牌及已翻牌地图，不执行手势。 */
@RunWith(AndroidJUnit4.class)
public class RealmTest {
    private OcrHelper ocr;
    private PetRunner pet;

    @Before public void open() {
        ocr = new OcrHelper();
        pet = new PetRunner(InstrumentationRegistry.getInstrumentation().getTargetContext(), null);
    }

    @After public void close() { ocr.close(); }

    @Test public void purchaseIsNotAnExistingMap() throws Exception {
        RootController.RawFrame f = ReplayTest.load("qa5-m005.png", 175);
        assertFalse(PetRunner.isRealmMap(f, ocr));
        assertTrue(pet.isRealmPanel(f, ocr));
        assertEquals(ReplayTest.expectedCount("tickets"), pet.readTickets(f, ocr));
        assertEquals(500, pet.readFivePrice(f, ocr));
        assertEquals(ReplayTest.expectedCount("freeUses"), pet.readFreeUses(f, ocr));
        assertEquals(0, PetRunner.realmPigCount(f));
    }

    private void checkMap(String name, int pigs, int cards) throws Exception {
        RootController.RawFrame f = ReplayTest.load(name, 175);
        assertEquals(name, pigs, PetRunner.realmPigCount(f));
        assertEquals(name, cards, PetRunner.realmCardCount(f));
        assertTrue(name, PetRunner.realmSkipChecked(f));
        assertFalse(name, pet.isRealmPanel(f, ocr));
        if (!PetRunner.isRealmMap(f, ocr)) {
            StringBuilder details = new StringBuilder(name).append(" 原整行=")
                    .append(ocr.recognizeRegion(f, 140, 1190, 575, 85, 2, 0).joined);
            for (int scale : new int[]{1, 2, 3}) {
                for (int mode : new int[]{0, 2}) {
                    details.append(" [").append(scale).append("×").append(mode).append("] ")
                            .append(ocr.recognizeRegion(f, 417, 1221, 96, 43, scale, mode).joined)
                            .append('/').append(ocr.recognizeRegion(f, 572, 1219, 128, 43, scale, mode).joined)
                            .append('/').append(ocr.recognizeRegion(f, 18, 1219, 128, 43, scale, mode).joined);
                }
            }
            fail(details.toString());
        }
    }

    @Test public void unrevealedMapIsRecognizedAcrossFrames() throws Exception {
        checkMap("qa5-m007.png", 5, 0);
        checkMap("qa5-realmRun.png", 5, 0);
    }

    @Test public void revealedRedSnakesAreNotPigs() throws Exception {
        checkMap("qa5-firstPig.png", 0, 5);
        RootController.RawFrame f = ReplayTest.load("qa5-firstPig.png", 175);
        // 模拟确认框压暗底栏，底部文字仍可被 OCR 读到时也不能点穿。
        for (int i = 1200 * 720 * 4; i < f.rgba.length; i += 4) {
            for (int c = 0; c < 3; c++) f.rgba[i+c] = (byte) ((f.rgba[i+c] & 255) / 3);
        }
        assertFalse(PetRunner.isRealmMap(f, ocr));
    }

    @Test public void rulesOverlayBlocksControlsBehindIt() throws Exception {
        RootController.RawFrame rules = ReplayTest.load("qa5-realmRule.png", 175);
        assertFalse(PetRunner.isRealmMap(rules, ocr));
        assertFalse(pet.isRealmPanel(rules, ocr));
        assertFalse(PetRunner.realmSkipChecked(rules));
        assertEquals(0, PetRunner.realmPigCount(rules));
        assertEquals(0, PetRunner.realmCardCount(rules));
    }

    @Test public void sweepRequiresKnownCardsOrExposedTerrainAtEverySpot() throws Exception {
        RootController.RawFrame toast = ReplayTest.load("qa5-pfexpanded.png", 175);
        RootController.RawFrame full = ReplayTest.load("qa5-pfb001.png", 175);
        RootController.RawFrame remaining = ReplayTest.load("qa5-pfbafter.png", 175);
        assertEquals("提示盖住右上方头像，不能当作空位", -1, PetRunner.realmCardMask(toast));
        assertEquals(31, PetRunner.realmCardMask(full));
        assertEquals(29, PetRunner.realmCardMask(remaining));
        assertTrue(PetRunner.isRealmMap(remaining, ocr));
        assertTrue(PetRunner.realmSkipChecked(remaining));
        assertEquals(4, PetRunner.realmCardCount(remaining));
        assertEquals(1, PetRunner.removedCards(31, 29));
        assertEquals(4, PetRunner.removedCards(29, 0));
        assertEquals(-1, PetRunner.removedCards(29, 29));
        assertEquals(-1, PetRunner.removedCards(29, 7));
        assertEquals(-1, PetRunner.removedCards(29, -1));
        for (int y = 200; y < 310; y++) {
            java.util.Arrays.fill(remaining.rgba, (y * 720 + 462) * 4, (y * 720 + 572) * 4, (byte) 0);
        }
        assertEquals(-1, PetRunner.realmCardMask(remaining));
    }

    private void checkDialog(String file, PetRunner.RealmDialog expected) throws Exception {
        RootController.RawFrame f = ReplayTest.load(file, 175);
        PetRunner.RealmDialog actual = PetRunner.realmDialog(f, ocr);
        if (expected != actual) {
            fail(file + " 预期=" + expected + " 实际=" + actual
                    + " 结算=" + ocr.recognizeRegion(f, 246, 272, 226, 58, 2, 0).joined
                    + " 满包=" + ocr.recognizeRegion(f, 213, 351, 291, 60, 2, 0).joined
                    + " 关闭=" + ocr.recognizeRegion(f, 490, 562, 130, 49, 2, 0).joined
                    + " 确定=" + ocr.recognizeRegion(f, 286, 798, 138, 50, 2, 0).joined
                    + " 明细=" + ocr.recognizeRegion(f, 106, 346, 496, 121, 2, 0).joined);
        }
        assertFalse(file, PetRunner.isRealmMap(f, ocr));
    }

    @Test public void fullBagAloneDoesNotMeanSettlement() throws Exception {
        checkDialog("qa5-pflook.png", PetRunner.RealmDialog.FULL);
    }

    @Test public void settlementRequiresVisibleRewards() throws Exception {
        checkDialog("qa5-pfbsettled.png", PetRunner.RealmDialog.RESULT);
    }

    @Test public void onlyVerifiedCoverCanBeClosed() throws Exception {
        checkDialog("qa5-pfbresult.png", PetRunner.RealmDialog.COVERED);
        RootController.RawFrame blocked = ReplayTest.load("qa5-pfbresult.png", 175);
        for (int y = 562; y < 611; y++) {
            java.util.Arrays.fill(blocked.rgba, (y * 720 + 490) * 4, (y * 720 + 620) * 4, (byte) 0);
        }
        assertEquals(PetRunner.RealmDialog.UNKNOWN, PetRunner.realmDialog(blocked, ocr));
    }

    @Test public void waitForExperienceAndBothRewardIconsThenConfirmOnlyOnce() throws Exception {
        RootController.RawFrame loading = ReplayTest.load("qa5-rh010.png", 175);
        RootController.RawFrame first = ReplayTest.load("qa5-rh011.png", 175);
        RootController.RawFrame stable = ReplayTest.load("qa5-rhresult.png", 175);
        assertEquals(0, PetRunner.realmExperience(loading, ocr));
        assertEquals(6000, PetRunner.realmExperience(first, ocr));
        assertEquals(PetRunner.RealmDialog.LOADING, PetRunner.realmDialog(loading, ocr));
        assertEquals(PetRunner.RealmDialog.RESULT, PetRunner.realmDialog(first, ocr));
        assertEquals(PetRunner.RealmDialog.RESULT, PetRunner.realmDialog(stable, ocr));
        PetRunner.SettlementWait wait = new PetRunner.SettlementWait();
        assertEquals(PetRunner.SettlementAction.WAIT, wait.observe(loading, PetRunner.RealmDialog.LOADING));
        assertEquals(PetRunner.SettlementAction.WAIT, wait.observe(first, PetRunner.RealmDialog.RESULT));
        assertEquals(PetRunner.SettlementAction.CONFIRM, wait.observe(stable, PetRunner.RealmDialog.RESULT));
        assertEquals(PetRunner.SettlementAction.STOP, wait.observe(stable, PetRunner.RealmDialog.RESULT));

        // 保留非零经验，单独去掉图标。反过来保留图标，单独还原经验0。
        for (int y = 500; y < 584; y++) {
            System.arraycopy(loading.rgba, (y * 720 + 212) * 4, first.rgba, (y * 720 + 212) * 4, 82 * 4);
        }
        assertEquals(PetRunner.RealmDialog.LOADING, PetRunner.realmDialog(first, ocr));
        for (int y = 379; y < 413; y++) {
            System.arraycopy(loading.rgba, (y * 720 + 107) * 4, stable.rgba, (y * 720 + 107) * 4, 178 * 4);
        }
        assertEquals(PetRunner.RealmDialog.LOADING, PetRunner.realmDialog(stable, ocr));
    }

    @Test public void screenOrRewardSourceChangeStopsWaiting() throws Exception {
        RootController.RawFrame first = ReplayTest.load("qa5-rh011.png", 175);
        RootController.RawFrame different = ReplayTest.load("qa5-pfbsettled.png", 175);
        PetRunner.SettlementWait wait = new PetRunner.SettlementWait();
        assertEquals(PetRunner.SettlementAction.WAIT, wait.observe(first, PetRunner.RealmDialog.RESULT));
        assertEquals(PetRunner.SettlementAction.STOP, wait.observe(different, PetRunner.RealmDialog.RESULT));
        wait = new PetRunner.SettlementWait();
        assertEquals(PetRunner.SettlementAction.WAIT, wait.observe(first, PetRunner.RealmDialog.RESULT));
        assertEquals(PetRunner.SettlementAction.STOP, wait.observe(
                ReplayTest.load("qa5-rhfinish.png", 175), PetRunner.RealmDialog.NONE));
    }

    @Test public void automaticPanelReturnAfterFourCardsEndsThisTask() throws Exception {
        RootController.RawFrame map = ReplayTest.load("qa5-rh009.png", 175);
        RootController.RawFrame finish = ReplayTest.load("qa5-rhfinish.png", 175);
        assertEquals(29, PetRunner.realmCardMask(map));
        assertTrue(PetRunner.isRealmMap(map, ocr));
        assertTrue(pet.isRealmPanel(finish, ocr));
        int initialTickets = ReplayTest.expectedCount("tickets");
        assertTrue("购买前至少应有 500 券", initialTickets >= 500);
        assertEquals(initialTickets - 500, pet.readTickets(finish, ocr));
        assertEquals(PetRunner.RealmResult.SETTLED_STOP,
                PetRunner.returnedToPanel(PetRunner.realmCardMask(map), false));
        assertEquals(PetRunner.RealmResult.SETTLED_STOP, PetRunner.returnedToPanel(29, true));
    }

    @Test public void accountWarningMustNotBeConfirmed() throws Exception {
        RootController.RawFrame block = ReplayTest.load("qa5-gameBlock.png", 175);
        assertTrue(ocr.recognizeRegion(block, 94, 427, 530, 119, 2, 0).joined,
                PetRunner.isGameBlock(block, ocr));
        assertFalse(PetRunner.isGameBlock(ReplayTest.load("qa5-rh011.png", 175), ocr));
        assertFalse(PetRunner.isGameBlock(ReplayTest.load("qa5-pflook.png", 175), ocr));
    }

    @Test public void sendsAtMostOneOfEachRequestPerRound() {
        PetRunner.RealmRound fresh = new PetRunner.RealmRound();
        assertTrue(fresh.requestDraw());
        assertFalse(fresh.requestDraw());
        assertFalse(fresh.requestSweep());
        fresh.seeMap();
        assertTrue(fresh.requestReveal());
        assertFalse(fresh.requestReveal());
        assertTrue(fresh.requestSweep());
        assertFalse(fresh.requestSweep());
        assertFalse(fresh.requestDraw());
        PetRunner.RealmRound resumed = new PetRunner.RealmRound();
        resumed.seeMap();
        assertFalse(resumed.requestDraw());
        assertTrue(resumed.requestSweep());
        assertFalse(resumed.requestReveal());
        assertFalse(resumed.requestSweep());
    }
}
