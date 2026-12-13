package com.mt.zhuzhanhelper;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class ControllerSafetyTest {
    @Test public void dragDeceleratesInsideOriginalPathInBothDirections() {
        assertEquals(506f, MtAccessibilityService.slowStart(840, 500), 0.001f);
        assertEquals(954f, MtAccessibilityService.slowStart(350, 960), 0.001f);
        assertEquals(360f, MtAccessibilityService.slowStart(360, 360), 0.001f);
        assertEquals(122f, MtAccessibilityService.slowStart(120, 124), 0.001f);
    }

    @Test public void currentWindowCannotFallBackToFocusedAppOrSubstring() {
        String game = ConfigStore.GAME_PACKAGE;
        assertTrue(RootController.gameFocused("  mCurrentFocus=Window{abc u0 " + game + "/com.locojoy.IamMT}"));
        assertFalse(RootController.gameFocused("mCurrentFocus=null\nmFocusedApp=" + game + "/.Game"));
        assertFalse(RootController.gameFocused("mCurrentFocus=Window{abc u0 " + game + ".other/.Game}"));
        assertFalse(RootController.gameFocused("mCurrentFocus=Window{abc u0 x" + game + "/.Game}"));
        assertFalse(RootController.gameFocused(null));
    }

    @Test public void viewportRejectsMissingFrameRotationAndOutOfRange() {
        GameViewport v = new GameViewport();
        assertThrows(IllegalStateException.class, () -> v.x(20));
        assertThrows(IllegalArgumentException.class, () -> v.normalize(new RootController.RawFrame(3,2,new byte[24]), 0));
        assertThrows(IllegalArgumentException.class, () -> v.normalize(new RootController.RawFrame(2,3,new byte[23]), 0));
        RootController.RawFrame raw = new RootController.RawFrame(720,1280,new byte[720*1280*4]);
        assertSame(raw, v.normalize(raw, 0));
        assertEquals(360.5f, v.x(360), 0);
        assertThrows(IllegalArgumentException.class, () -> v.y(1280));
        assertThrows(IllegalArgumentException.class, () -> v.x(-1));
    }

    @Test public void notchAndTapAreInverseAtBothResolutions() {
        for (int w : new int[]{720,1080}) {
            int h = w * 1560 / 720, notch = w * 70 / 720;
            byte[] rgba = new byte[w*h*4];
            Arrays.fill(rgba, notch*w*4, rgba.length, (byte)30);
            int top = (notch + h - w*1280/720) / 2;
            int x = (int)(440.5f*w/720);
            int y = top + (int)(930.5f*w/720);
            rgba[(y*w+x)*4] = 99;
            for (int inset : new int[]{notch,0}) {
                GameViewport v = new GameViewport();
                RootController.RawFrame result = v.normalize(new RootController.RawFrame(w,h,rgba), inset);
                assertEquals(99, result.rgba[(930*720+440)*4]);
                assertEquals(x, (int)v.x(440));
                assertEquals(y, (int)v.y(930));
            }
        }
    }

    @Test public void screenshotHeaderMustMatchDimensionsAndFormat() throws Exception {
        for (int header : new int[]{12,16}) {
            ByteBuffer b = ByteBuffer.allocate(header+8).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(1).putInt(2).putInt(1);
            b.put(header, (byte)80);
            assertEquals(80, RootController.decodeRaw(b.array()).rgba[0]);
            b.putInt(8, 4);
            assertThrows(IOException.class, () -> RootController.decodeRaw(b.array()));
            b.putInt(8, 1).putInt(0, Integer.MAX_VALUE);
            assertThrows(IOException.class, () -> RootController.decodeRaw(b.array()));
        }
        assertThrows(IOException.class, () -> RootController.decodeRaw(new byte[12]));
    }

    @Test public void paddedLastRowAndPixelStrideNeverProducePartialFrames() {
        byte[] out = new byte[8];
        byte[] in = {1,2,3,4,0,0,0,0,5,6,7,8};
        ScreenCaptureManager.copyRgba(ByteBuffer.wrap(in),1,2,4,8,out);
        assertArrayEquals(new byte[]{1,2,3,4,5,6,7,8},out);
        ScreenCaptureManager.copyRgba(ByteBuffer.wrap(in),2,1,8,12,out);
        assertArrayEquals(new byte[]{1,2,3,4,5,6,7,8},out);
        assertThrows(IllegalArgumentException.class,
                () -> ScreenCaptureManager.copyRgba(ByteBuffer.wrap(in,0,11),1,2,4,8,out));
    }

    @Test public void configurationRejectsSilentZeroesAndOverflows() {
        for (String s : new String[]{"", "-1", "1.0", "2147483648", "9999999999999", "10000"}) {
            assertEquals(-1, ConfigStore.parseNumber(s,0,9999));
        }
        assertEquals(0, ConfigStore.parseNumber(" 0 ",0,8));
        assertEquals(-1, ConfigStore.parseNumber("0",1,9999));
        assertEquals(378, ConfigStore.parseNumber("378",200,378));
        assertEquals(17, ConfigStore.ALL_ATTRS.length);
        for (String a : ConfigStore.ALL_ATTRS) {
            int max = ConfigStore.getAttrMaxValue(a);
            assertTrue(max > 0);
            assertEquals(max, ConfigStore.calcValueByPercent(a,100));
        }
    }

    @Test public void corruptedOrReorderedTargetsNeverEnableSpending() throws Exception {
        JSONArray a = new JSONArray();
        for (ConfigStore.SlotTarget t : ConfigStore.getDefaultTargets()) {
            a.put(new JSONObject().put("slot",t.slot).put("hero",t.hero).put("attr",t.attr)
                    .put("minValue",t.minValue).put("enabled",t.enabled));
        }
        assertTrue(ConfigStore.decodeTargets(a.toString()).get(2).enabled);
        a.getJSONObject(1).put("slot",1);
        for (String json : new String[]{"", "[]", "bad", a.toString()}) {
            List<ConfigStore.SlotTarget> result = ConfigStore.decodeTargets(json);
            assertEquals(6,result.size());
            for (ConfigStore.SlotTarget t : result) assertFalse(t.enabled);
        }
    }

    @Test public void correctionAndAliasesAreRestrictedToExactHero() {
        ConfigStore.SlotTarget t = ConfigStore.getDefaultTargets().get(3);
        t.hero = "深渊魔王";
        assertEquals(Arrays.asList("深渊魔王"),t.getAllNames());
        assertEquals("幽暗游侠", OcrHelper.parseActivation(Arrays.asList(
                "场外激活可为幽暗游伙增加闪避661","闪避1323X加成比例50%(已满)")).hero);
        assertEquals("新幽暗游伙", OcrHelper.parseActivation(Arrays.asList(
                "可为新幽暗游伙增加闪避661","闪避+1323X50%")).hero);
    }
}
