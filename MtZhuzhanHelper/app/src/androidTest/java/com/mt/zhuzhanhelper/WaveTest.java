package com.mt.zhuzhanhelper;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** 只回放真实多波次战斗画面，不创建游戏控制会话。 */
@RunWith(AndroidJUnit4.class)
public class WaveTest {
    @Test public void crossedAxesAreReady() throws Exception {
        RootController.RawFrame frame = ReplayTest.load("qa5-n131.png", 175);
        assertTrue(DailyRunner.hasWaveButton(frame));
        OcrHelper ocr = new OcrHelper();
        try {
            assertEquals("1/3", DailyRunner.detectWaveBattlePrompt(frame, ocr));
        } finally {
            ocr.close();
        }
    }

    @Test public void roundsAndTransitionsDoNotHaveReadyButton() throws Exception {
        OcrHelper ocr = new OcrHelper();
        try {
            for (String file : new String[]{"qa5-n133.png", "qa5-n135.png", "qa5-n137.png"}) {
                RootController.RawFrame frame = ReplayTest.load(file, 175);
                assertFalse(file, DailyRunner.hasWaveButton(frame));
                assertNull(file, DailyRunner.detectWaveBattlePrompt(frame, ocr));
            }
        } finally {
            ocr.close();
        }
    }

    @Test public void onlyOneTapPerWaveAcrossOcrChanges() {
        DailyRunner.WaveGate gate = new DailyRunner.WaveGate();
        String first = DailyRunner.waveRatio("当前战斗1/3,");
        assertEquals("1/3", first);
        assertTrue(gate.canStart(first));
        gate.started(first);
        assertFalse(gate.canStart(DailyRunner.waveRatio("当前战斗：1/3")));
        assertFalse(gate.canStart(DailyRunner.waveRatio("当前战導23")));
        assertFalse(gate.canStart(DailyRunner.waveRatio("当前战斗28")));
        assertFalse(gate.canStart("2/3"));
        gate.buttonGone();
        assertFalse(gate.canStart(DailyRunner.waveRatio("当前战斗1/3")));
        assertFalse(gate.canStart(DailyRunner.waveRatio("回合:1/30")));
        assertFalse(gate.canStart(DailyRunner.waveRatio("当前战斗:4/3")));
        assertFalse(gate.canStart("2/8"));
        String second = DailyRunner.waveRatio("当前战料,2/3");
        assertEquals("2/3", second);
        assertTrue(gate.canStart(second));
        gate.started(second);
        gate.buttonGone();
        assertFalse(gate.canStart(first));
        assertFalse(gate.canStart(second));
        assertTrue(gate.canStart("3/3"));
    }
}
