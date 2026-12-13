package com.mt.zhuzhanhelper;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/** 真机自选包回放，只读取离线截图，不创建控制会话。 */
@RunWith(AndroidJUnit4.class)
public class PetChestTest {
    private OcrHelper ocr;

    @Before public void open() { ocr = new OcrHelper(); }
    @After public void close() { ocr.close(); }

    private PetRunner.ChestRow row(RootController.RawFrame f, int index, int y, int stock) throws Exception {
        PetRunner.ChestRow result = null;
        String error = "";
        try {
            result = PetRunner.readChestRow(f, ocr, PetConfig.CHEST_SERIES_NAMES[index], PetConfig.CHEST_SERIES_IDS[index]);
        } catch (Exception e) {
            error = e.toString();
        }
        if (result == null || Math.abs(result.titleY - y) > 4 || result.stock != stock) {
            fail(error + " 预期 y=" + y + " 数量=" + stock + " 实际="
                    + (result == null ? "无" : result.titleY + "," + result.stock)
                    + " 编号=" + ocr.recognizeRegion(f, 475, 230, 220, 700, 1, 4).joined
                    + " 标题=" + ocr.recognizeRegion(f, 150, y - 20, 305, 40, 2, 0).joined
                    + " 按钮=" + ocr.recognizeRegion(f, 555, y + 26, 130, 56, 2, 0).joined
                    + " 数量=" + ocr.recognizeRegion(f, 78, y + 64, 66, 29, 3, 0).joined
                    + "/" + ocr.recognizeRegion(f, 78, y + 64, 66, 29, 2, 0).joined);
        }
        return result;
    }

    @Test public void requireSettledListAndSameItemRow() throws Exception {
        RootController.RawFrame moving = ReplayTest.load("qa5-p005.png", 175);
        RootController.RawFrame stopped = ReplayTest.load("qa5-p006.png", 175);
        RootController.RawFrame latest = ReplayTest.load("qa5-petErr.png", 175);
        assertFalse(PetRunner.stableItemList(moving, stopped));
        assertTrue(PetRunner.stableItemList(stopped, latest));
        int stock = ReplayTest.expectedCount("stock");
        assertTrue("自选包样本库存必须为正", stock > 0);
        PetRunner.ChestRow first = row(moving, 0, 654, stock);
        PetRunner.ChestRow next = row(stopped, 0, 633, stock);
        PetRunner.ChestRow last = row(latest, 0, 633, stock);
        assertFalse(PetRunner.sameChestRow(moving, stopped, first, next));
        assertTrue(PetRunner.sameChestRow(stopped, latest, next, last));
        PetRunner.ChestRow neighbor = row(stopped, 1, 764, 99);
        assertEquals(99, PetRunner.chestStock(stopped, neighbor.titleY, "66"));
        assertEquals(99, PetRunner.chestStock(stopped, neighbor.titleY, "99"));
        assertEquals(-1, PetRunner.chestStock(stopped, neighbor.titleY, "69"));
        assertEquals(-1, PetRunner.chestStock(stopped, next.titleY, "66"));
        assertFalse(PetRunner.sameChestRow(stopped, latest, neighbor, last));
        assertFalse(PetRunner.sameChestRow(stopped, latest, next, new PetRunner.ChestRow(next.titleY, stock - 1)));
        assertFalse(PetRunner.sameChestRow(stopped, latest, next, new PetRunner.ChestRow(neighbor.titleY, stock)));
        assertFalse(PetRunner.isChestSelectionDialog(latest, ocr));
    }

    @Test public void oneHighlightedTargetAndExactPreview() throws Exception {
        RootController.RawFrame initial = ReplayTest.load("qa5-r004.png", 175);
        RootController.RawFrame preview = ReplayTest.load("qa5-r006.png", 175);
        RootController.RawFrame selected = ReplayTest.load("qa5-r008.png", 175);
        PetRunner pet = new PetRunner(InstrumentationRegistry.getInstrumentation().getTargetContext(), null);
        if (!PetRunner.isChestSelectionDialog(initial, ocr)) {
            fail("预览前标题=" + ocr.recognizeRegion(initial, 180, 225, 360, 80, 2, 0).joined
                    + " 按钮=" + ocr.recognizeRegion(initial, 95, 635, 195, 75, 2, 0).joined);
        }
        assertFalse(PetRunner.isSelectedChest(initial, 5, ocr));
        assertTrue(pet.isPetDetailModalOpen(preview, ocr));
        assertEquals("骐骥", PetConfig.cleanPetName(pet.readDetailPetName(preview, ocr)));
        if (!PetRunner.isSelectedChest(selected, 5, ocr)) {
            fail("已选标题=" + ocr.recognizeRegion(selected, 180, 225, 360, 80, 2, 0).joined
                    + " 选择=" + ocr.recognizeRegion(selected, 95, 635, 195, 75, 2, 0).joined
                    + " 数量=" + ocr.recognizeRegion(selected, 110, 565, 500, 75, 2, 0).joined
                    + " 确定=" + ocr.recognizeRegion(selected, 435, 635, 195, 75, 2, 0).joined);
        }
        assertFalse(PetRunner.isSelectedChest(selected, 4, ocr));
    }

    @Test public void oneMatchingPortraitWithTwentyAndBothButtons() throws Exception {
        RootController.RawFrame selected = ReplayTest.load("qa5-r008.png", 175);
        RootController.RawFrame confirm = ReplayTest.load("qa5-r010.png", 175);
        assertFalse(PetRunner.isChestSelectionDialog(confirm, ocr));
        assertTrue(PetRunner.isUseConfirmation(confirm, ocr));
        assertFalse(PetRunner.isUseConfirmation(selected, ocr));
        String raw = ocr.recognizeRegion(confirm, 232, 167, 249, 60, 2, 0).joined
                + "/" + ocr.recognizeRegion(confirm, 117, 1028, 187, 56, 2, 0).joined
                + "/" + ocr.recognizeRegion(confirm, 435, 1028, 187, 56, 2, 0).joined
                + "/" + ocr.recognizeRegion(selected, 265, 532, 78, 34, 3, 4).joined
                + "/" + ocr.recognizeRegion(confirm, 95, 390, 78, 34, 3, 4).joined;
        assertTrue(raw, PetRunner.matchesUseConfirmation(selected, 5, confirm, ocr));
        assertFalse(PetRunner.matchesUseConfirmation(selected, 4, confirm, ocr));
        assertFalse(PetRunner.matchesUseConfirmation(selected, 5, selected, ocr));
        RootController.RawFrame extra = ReplayTest.load("qa5-r010.png", 175);
        for (int y = 315; y < 425; y++) {
            System.arraycopy(confirm.rgba, (y * 720 + 64) * 4, extra.rgba, (y * 720 + 204) * 4, 110 * 4);
        }
        assertFalse(PetRunner.matchesUseConfirmation(selected, 5, extra, ocr));
        for (int y = 390; y < 424; y++) {
            java.util.Arrays.fill(confirm.rgba, (y * 720 + 130) * 4, (y * 720 + 170) * 4, (byte) 0);
        }
        assertFalse(PetRunner.matchesUseConfirmation(selected, 5, confirm, ocr));
    }
}
