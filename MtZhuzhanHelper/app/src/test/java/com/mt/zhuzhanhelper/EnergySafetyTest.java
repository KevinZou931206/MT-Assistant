package com.mt.zhuzhanhelper;

import org.junit.Test;
import static org.junit.Assert.*;

public class EnergySafetyTest {
    @Test public void onlyExactZeroPriceAndPositiveQuota() {
        String offer = "您的体力不足,现在花费0符石即可在现有体力基础上再获得900体力";
        String quota = "您今天还可以购买400次";
        assertEquals(400, DailyRunner.parseFreeStamina(offer, quota));
        assertEquals(400, DailyRunner.parseFreeStamina(
                "\"您的体力不足,现在花费0符石即可在现有 | 体カ基础上再获得900休力.\"", quota));
        assertEquals(-1, DailyRunner.parseFreeStamina(offer, "您今天还可以购买00次"));
        assertEquals(-1, DailyRunner.parseFreeStamina(offer.replace("900", "9.00"), quota));
        assertEquals(0, DailyRunner.parseFreeStamina(offer, quota.replace("400", "0")));
        assertEquals(-1, DailyRunner.parseFreeStamina(offer.replace("0符石", "10符石"), quota));
        assertEquals(-1, DailyRunner.parseFreeStamina(offer.replace("0符石", "O符石"), quota));
        assertEquals(-1, DailyRunner.parseFreeStamina(offer.replace("900", "9000"), quota));
        assertEquals(-1, DailyRunner.parseFreeStamina(offer, "购买体力"));
    }

    @Test public void variableBatchesUseOnlyObservedDecreases() {
        DailyRunner.EnergyRound run = new DailyRunner.EnergyRound();
        assertTrue(run.verify(7550, false));
        assertTrue(run.verify(7470, false));
        assertEquals(80, run.consumed);
        run.bought = true;
        assertTrue(run.verify(7470, true));
        assertEquals(80, run.consumed);
        assertTrue(run.verify(7320, false));
        assertEquals(230, run.consumed);
        assertEquals(2, run.completed);
        assertFalse(run.verify(7320, false));
        assertEquals(230, run.consumed);
    }

    @Test public void finalReadCannotAuthorizeAnotherSweepOrRefill() {
        DailyRunner.EnergyRound round = new DailyRunner.EnergyRound();
        assertTrue(round.verify(120, false));
        round.finalRead = true;
        assertFalse(round.canBuy());
        assertFalse(round.verify(120, true));
        assertFalse(round.verify(100, false));
        assertEquals(0, round.completed);
        assertTrue(round.verify(0, false));
        assertEquals(1, round.completed);
        assertEquals(120, round.consumed);
        assertFalse(round.canBuy());
    }

    @Test public void stopWhenCounterDoesNotDecrease() {
        assertTrue(DailyRunner.energyProgress(8000, 7850));
        assertTrue(DailyRunner.energyProgress(100, 0));
        assertFalse(DailyRunner.energyProgress(7850, 7850));
        assertFalse(DailyRunner.energyProgress(7850, 8000));
        assertFalse(DailyRunner.energyProgress(500, -1));
    }

    @Test public void zeroCostRefillDoesNotCountAsSweepOrAllowASecondPurchase() {
        DailyRunner.EnergyRound state = new DailyRunner.EnergyRound();
        assertTrue(state.verify(7850, false));
        assertTrue(state.verify(7700, false));
        assertEquals(1, state.completed);
        assertTrue(state.canBuy());
        state.bought = true;
        assertTrue(state.verify(7700, true));
        assertEquals(1, state.completed);
        assertFalse(state.canBuy());
        assertFalse(state.verify(7700, true));
        assertTrue(state.verify(7550, false));
        assertEquals(2, state.completed);
        assertTrue(state.canBuy());
    }

    @Test public void automaticSweepCountsOnceAndUnknownResultsStop() {
        DailyRunner.EnergyRound state = new DailyRunner.EnergyRound();
        assertTrue(state.verify(7700, false));
        assertFalse(state.verify(7700, true));
        state.bought = true;
        assertFalse(state.verify(7700, false));
        assertFalse(state.verify(-1, true));
        assertFalse(state.verify(7850, true));
        assertTrue(state.verify(7550, true));
        assertEquals(1, state.completed);
        assertTrue(state.canBuy());
        assertFalse(state.verify(7550, true));
    }
}
