package com.mt.zhuzhanhelper;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/** 从真机样本复核工会能量，不创建控制会话。 */
@RunWith(AndroidJUnit4.class)
public class EnergyTest {
    private OcrHelper ocr;

    @Before public void open() { ocr = new OcrHelper(); }
    @After public void close() { ocr.close(); }

    @Test public void verifyRemainingAfterThirdSweep() throws Exception {
        RootController.RawFrame remaining = ReplayTest.load("qa5-ehnow.png", 175);
        assertEquals(7550, DailyRunner.energyRemaining(remaining, ocr));
        assertTrue(DailyRunner.hasEnergySweepButton(remaining, ocr));
        assertEquals(0, DailyRunner.checkboxState(remaining, new int[]{156, 503}));
        assertEquals(2, DailyRunner.checkboxState(remaining, new int[]{156, 440}));
        assertEquals(-1, DailyRunner.energyRemaining(ReplayTest.load("qa5-eh011.png", 175), ocr));
        assertEquals(-1, DailyRunner.energyRemaining(ReplayTest.load("qa5-ef014.png", 175), ocr));
    }

    @Test public void countersWithDistinctAmountsAndDamagedSeparators() throws Exception {
        String[] files = {"qa5-ek000.png", "qa5-ek013.png", "qa5-en011.png", "qa5-e3270.png"};
        int[] expected = {7470, 7320, 6420, 3270};
        for (int i = 0; i < files.length; i++) {
            assertEquals(files[i], expected[i], DailyRunner.energyRemaining(ReplayTest.load(files[i], 175), ocr));
        }
    }

    @Test public void lastSweepNeedsFreshCounter() throws Exception {
        RootController.RawFrame before = ReplayTest.load("qa5-tf026.png", 175);
        RootController.RawFrame notice = ReplayTest.load("qa5-tf034.png", 175);
        RootController.RawFrame stale = ReplayTest.load("qa5-energyDone187.png", 175);
        RootController.RawFrame refreshed = ReplayTest.load("qa5-energyReopen.png", 175);
        assertFalse(DailyRunner.hasEnergyExhaustionNotice(before, ocr));
        assertTrue(DailyRunner.hasEnergyExhaustionNotice(notice, ocr));
        assertEquals(120, DailyRunner.energyRemaining(notice, ocr));
        DailyRunner.EnergyRound round = new DailyRunner.EnergyRound();
        assertTrue(round.verify(DailyRunner.energyRemaining(before, ocr), false));
        assertTrue("old panel", DailyRunner.isStableEnergyPanel(notice, stale, ocr, round.before));
        round.finalRead = true;
        assertFalse(round.canBuy());
        assertFalse(round.verify(DailyRunner.energyRemaining(stale, ocr), true));
        assertFalse(DailyRunner.isStableEnergyPanel(stale, refreshed, ocr, 120));
        assertFalse(DailyRunner.isStableEnergyPanel(stale, stale, ocr, 0));
        assertEquals(0, DailyRunner.energyRemaining(refreshed, ocr));
        assertTrue("new panel", DailyRunner.isStableEnergyPanel(refreshed, refreshed, ocr, 0));
        assertTrue(round.verify(DailyRunner.energyRemaining(refreshed, ocr), false));
        assertEquals(1, round.completed);
        assertEquals(120, round.consumed);
        assertFalse(DailyRunner.isStableEnergyPanel(ReplayTest.load("qa5-ef014.png", 175), stale, ocr, 120));
    }

    @Test public void stageAndSweepCounters() throws Exception {
        RootController.RawFrame stage = ReplayTest.load("qa5-g004.png", 175);
        assertTrue(DailyRunner.isEnergyStage(ocr.recognizeRegion(stage, 50, 340, 380, 120, 2, 0).joined,
                ocr.recognizeRegion(stage, 365, 395, 150, 75, 2, 0).joined));
        assertEquals(-1, DailyRunner.energyRemaining(stage, ocr));
        RootController.RawFrame first = ReplayTest.load("qa5-g005.png", 175);
        RootController.RawFrame second = ReplayTest.load("qa5-g012.png", 175);
        int before = DailyRunner.energyRemaining(first, ocr);
        int after = DailyRunner.energyRemaining(second, ocr);
        for (RootController.RawFrame frame : new RootController.RawFrame[]{first, second}) {
            assertTrue(ocr.recognizeRegion(frame, 270, 550, 180, 80, 2, 0).joined + " / "
                    + ocr.recognizeRegion(frame, 270, 550, 180, 80, 2, 2).joined,
                    DailyRunner.hasEnergySweepButton(frame, ocr));
        }
        assertFalse(DailyRunner.hasEnergySweepButton(stage, ocr));
        assertEquals(ocr.recognizeRegion(first, 106, 365, 268, 53, 2, 0).joined, 8000, before);
        assertEquals(ocr.recognizeRegion(second, 106, 365, 268, 53, 2, 0).joined, 7850, after);
        assertEquals(0, DailyRunner.checkboxState(first, new int[]{156, 503}));
        assertEquals(2, DailyRunner.checkboxState(first, new int[]{156, 440}));
        assertEquals(150, before - after);
    }

    @Test public void refillRestoresStaminaWithoutUsingSweepAttempts() throws Exception {
        DailyRunner.EnergyRound state = new DailyRunner.EnergyRound();
        RootController.RawFrame first = ReplayTest.load("qa5-ef006.png", 175);
        RootController.RawFrame empty = ReplayTest.load("qa5-ef013.png", 175);
        RootController.RawFrame offer = ReplayTest.load("qa5-ef014.png", 175);
        RootController.RawFrame list = ReplayTest.load("qa5-ef016.png", 175);
        RootController.RawFrame full = ReplayTest.load("qa5-efcurrent.png", 175);
        assertEquals(energyReadings(first), "853/900", DailyRunner.energyGauge(first, ocr));
        assertEquals(energyReadings(empty), "0/900", DailyRunner.energyGauge(empty, ocr));
        assertFalse(DailyRunner.fullEnergy(first, ocr));
        assertFalse(DailyRunner.fullEnergy(empty, ocr));
        assertEquals(7850, DailyRunner.energyRemaining(first, ocr));
        assertTrue(state.verify(7850, false));
        assertEquals(7700, DailyRunner.energyRemaining(empty, ocr));
        assertTrue(state.verify(7700, false));
        assertEquals(400, DailyRunner.freeStaminaOffers(offer, ocr));
        assertNotNull(DailyRunner.staminaBuyPoint(offer, ocr));
        state.bought = true;
        assertTrue(DailyRunner.isEnergyStage(ocr.recognizeRegion(list, 50, 340, 380, 120, 2, 0).joined,
                ocr.recognizeRegion(list, 365, 395, 150, 75, 2, 0).joined));
        for (RootController.RawFrame frame : new RootController.RawFrame[]{list, full}) {
            assertTrue(energyReadings(frame), DailyRunner.fullEnergy(frame, ocr));
        }
        assertTrue(DailyRunner.hasEnergySweepButton(full, ocr));
        assertEquals(7700, DailyRunner.energyRemaining(full, ocr));
        assertTrue(state.verify(7700, true));
        assertEquals(1, state.completed);
        assertFalse(state.canBuy());
        assertFalse(state.verify(7700, true));
    }

    private String energyReadings(RootController.RawFrame frame) throws Exception {
        return ocr.recognizeRegion(frame, 575, 40, 102, 38, 3, 7).joined + " / "
                + ocr.recognizeRegion(frame, 575, 40, 102, 38, 2, 7).joined + " / "
                + ocr.recognizeRegion(frame, 575, 40, 102, 38, 4, 7).joined;
    }

    @Test public void onlyFreeStaminaCenterButton() throws Exception {
        RootController.RawFrame prompt = ReplayTest.load("qa5-g013.png", 175);
        String raw = ocr.recognizeRegion(prompt, 250, 361, 208, 56, 2, 0).joined + " / "
                + ocr.recognizeRegion(prompt, 96, 430, 526, 83, 2, 0).joined + " / "
                + ocr.recognizeRegion(prompt, 96, 430, 526, 83, 3, 0).joined + " / "
                + ocr.recognizeRegion(prompt, 170, 520, 375, 38, 2, 0).joined + " / "
                + ocr.recognizeRegion(prompt, 170, 520, 375, 38, 3, 0).joined + " / "
                + ocr.recognizeRegion(prompt, 400, 520, 110, 38, 3, 0).joined + " / "
                + ocr.recognizeRegion(prompt, 428, 520, 49, 38, 3, 0).joined;
        assertEquals(raw, 400, DailyRunner.freeStaminaOffers(prompt, ocr));
        int[] point = DailyRunner.staminaBuyPoint(prompt, ocr);
        assertNotNull(ocr.recognizeRegion(prompt, 287, 571, 150, 58, 2, 0).joined, point);
        assertTrue(point[0] > 315 && point[0] < 405 && point[1] > 580 && point[1] < 620);
        assertEquals(-1, DailyRunner.freeStaminaOffers(ReplayTest.load("qa5-g012.png", 175), ocr));
    }
}
