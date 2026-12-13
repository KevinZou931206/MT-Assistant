package com.mt.zhuzhanhelper;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Arrays;
import static org.junit.Assert.*;

/** 仅回放召唤之门截图，不启动控制会话。 */
@RunWith(AndroidJUnit4.class)
public class SummonTest {
    @Test public void huntButtonAndRemainingCount() throws Exception {
        RootController.RawFrame frame = ReplayTest.load("qa5-d000.png", 175);
        OcrHelper ocr = new OcrHelper();
        try {
            assertEquals("首领狩猎", DailyRunner.summonRightAction(frame, ocr));
            assertEquals(5, DailyRunner.summonRemaining(frame, ocr));
        } finally {
            ocr.close();
        }
    }

    @Test public void ambiguousOrPaidActionsNeverStartHunt() {
        assertFalse(DailyRunner.isHuntAction("首领献祭", 5));
        assertFalse(DailyRunner.isHuntAction("购买首领狩猎", 5));
        assertFalse(DailyRunner.isHuntAction("首领狩猎", -1));
        assertFalse(DailyRunner.isHuntAction("首领狩猎", 0));
        assertTrue(DailyRunner.isHuntAction("首领狩猎", 5));
        assertEquals(-1, DailyRunner.parseHuntCount("剩余召唤次数:5"));
        assertEquals(-1, DailyRunner.parseHuntCount("剩余狩猎次数:?"));
        assertEquals(0, DailyRunner.parseHuntCount("剩余狩猎次数：0"));
    }

    @Test public void lootRequiresTitleAndItsOwnConfirmButton() throws Exception {
        RootController.RawFrame loot = ReplayTest.load("qa5-j028.png", 175);
        OcrHelper ocr = new OcrHelper();
        try {
            assertTrue(DailyRunner.canConfirmSummonLoot(loot, ocr, false));
            assertFalse(DailyRunner.canConfirmSummonLoot(loot, ocr, true));
            assertFalse(DailyRunner.canConfirmSummonLoot(withoutRows(loot, 185, 260), ocr, false));
            assertFalse(DailyRunner.canConfirmSummonLoot(withoutRows(loot, 610, 690), ocr, false));
            assertEquals(-1, DailyRunner.summonPortalRemaining(loot, ocr));
        } finally {
            ocr.close();
        }
    }

    private static RootController.RawFrame withoutRows(RootController.RawFrame frame, int from, int to) {
        byte[] rgba = frame.rgba.clone();
        Arrays.fill(rgba, from * frame.width * 4, to * frame.width * 4, (byte) 0);
        return new RootController.RawFrame(frame.width, frame.height, rgba);
    }

    @Test public void huntPromptAndActionPagesAreNotLoot() throws Exception {
        OcrHelper ocr = new OcrHelper();
        try {
            for (String name : new String[]{"qa5-j004.png", "qa5-j006.png", "qa5-j026.png"}) {
                RootController.RawFrame f = ReplayTest.load(name, 175);
                assertFalse(name, DailyRunner.canConfirmSummonLoot(f, ocr, false));
                assertEquals(name, -1, DailyRunner.summonPortalRemaining(f, ocr));
                if (!name.equals("qa5-j004.png")) assertEquals(name, 4, DailyRunner.summonRemaining(f, ocr));
            }
        } finally {
            ocr.close();
        }
    }

    @Test public void portalShowsFourRemainingAfterFirstClaim() throws Exception {
        RootController.RawFrame portal = ReplayTest.load("qa5-portal4.png", 175);
        OcrHelper ocr = new OcrHelper();
        try {
            assertFalse(DailyRunner.canConfirmSummonLoot(portal, ocr, false));
            assertEquals(4, DailyRunner.summonPortalRemaining(portal, ocr));
        } finally {
            ocr.close();
        }
    }

    @Test public void greySkipWithYellowTextIsDisabledAndOneTapIsFinal() throws Exception {
        RootController.RawFrame battle = ReplayTest.load("qa5-j018.png", 175);
        assertFalse(DailyRunner.battleSkipAvailable(battle, false));
        // 模拟启用后的棕色按钮底纹，保留中间黄色文字。
        for (int y = 1222; y <= 1252; y++) {
            for (int x = 588; x <= 696; x++) {
                int p = 4 * (battle.width * y + x);
                if ((battle.rgba[p + 1] & 255) > 160) continue;
                battle.rgba[p] = (byte) 150;
                battle.rgba[p + 1] = 87;
                battle.rgba[p + 2] = 33;
            }
        }
        assertTrue(DailyRunner.battleSkipAvailable(battle, false));
        assertFalse(DailyRunner.battleSkipAvailable(battle, true));
    }
}
