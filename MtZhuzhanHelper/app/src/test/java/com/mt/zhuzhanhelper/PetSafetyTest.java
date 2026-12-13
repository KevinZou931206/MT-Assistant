package com.mt.zhuzhanhelper;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class PetSafetyTest {
    private static Map<String, Integer> dualDefense() {
        Map<String, Integer> stats = new LinkedHashMap<>();
        stats.put("生命", 956);
        stats.put("攻击", 319);
        stats.put("物理防御", 227);
        stats.put("法术防御", 151);
        stats.put("暴击", 71);
        stats.put("韧性", 71);
        stats.put("闪避", 71);
        stats.put("免伤", 142);
        return stats;
    }

    @Test public void defaultsAndCorruptSettingsCannotStartPurchasesOrSales() {
        PetConfig cfg = new PetConfig();
        assertEquals(PetConfig.ACTION_SCAN_ONLY, cfg.runAction);
        assertFalse(cfg.autoSellTrash);
        for (int action : new int[]{-1, 99, PetConfig.ACTION_OPEN_CHEST_LOOP}) {
            cfg.runAction = action;
            cfg.autoSellTrash = true;
            cfg.chestSeriesIdx = 0;
            cfg.chestPetIdx = 6;
            cfg.validateSettings();
            assertEquals(PetConfig.ACTION_SCAN_ONLY, cfg.runAction);
            assertFalse(cfg.autoSellTrash);
            assertTrue(cfg.chestPetIdx < PetConfig.CHEST_PET_NAMES[cfg.chestSeriesIdx].length);
        }
        cfg.runAction = PetConfig.ACTION_FULL_LOOP;
        cfg.maxLoops = -1;
        cfg.validateSettings();
        assertEquals(PetConfig.ACTION_SCAN_ONLY, cfg.runAction);
        assertTrue(cfg.maxLoops > 0);
    }

    @Test public void noRetentionRuleDisablesSale() {
        PetConfig cfg = new PetConfig();
        cfg.autoSellTrash = true;
        cfg.keepDualDef = cfg.keepFourDmg = false;
        cfg.validateSettings();
        assertFalse(cfg.autoSellTrash);
    }

    @Test public void ticketsIncludePurchaseAndCannotOverflow() {
        assertFalse(PetRunner.canBuyFive(-1, 0));
        assertFalse(PetRunner.canBuyFive(499, 0));
        assertTrue(PetRunner.canBuyFive(500, 0));
        assertFalse(PetRunner.canBuyFive(1000, 1000));
        assertFalse(PetRunner.canBuyFive(1499, 1000));
        assertTrue(PetRunner.canBuyFive(1500, 1000));
        assertFalse(PetRunner.canBuyFive(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @Test public void ambiguousOcrIsNotABalanceOrLevel() {
        assertEquals(1200, PetRunner.parseCount("剩余：1200"));
        assertEquals(-1, PetRunner.parseCount("剩余："));
        assertEquals(-1, PetRunner.parseCount("4 | 12345"));
        assertEquals(-1, PetRunner.parseCount("9999999999999999999"));
        assertEquals(-1, PetRunner.parseCount("-1000"));
        assertEquals(1, PetRunner.parseDetailLevel("等级：1/30"));
        assertEquals(150, PetRunner.parseDetailLevel("Lv.150/170"));
        assertEquals(-1, PetRunner.parseDetailLevel("/1"));
        assertEquals(-1, PetRunner.parseDetailLevel("Lv.170 | 1"));
        assertEquals(-1, PetRunner.parseDetailLevel("11/1"));
        assertEquals(-1, PetRunner.parseDetailLevel("I/30"));
    }

    @Test public void exactChestSelectionRequired() {
        assertTrue(PetRunner.hasOneChestSelection("已选1"));
        assertTrue(PetRunner.hasOneChestSelection("已选择：1/1"));
        assertFalse(PetRunner.hasOneChestSelection("已选10"));
        assertFalse(PetRunner.hasOneChestSelection("已选1/2"));
        assertFalse(PetRunner.hasOneChestSelection("请选择1个"));
    }

    @Test public void saleRequiresBothOriginalNames() {
        assertTrue(PetConfig.matchesDefaultName("白鹿", "白鹿"));
        assertFalse(PetConfig.matchesDefaultName("白鹿", ""));
        assertFalse(PetConfig.matchesDefaultName("金牛宝宝", "白鹿"));
        assertFalse(PetConfig.matchesDefaultName("白鹿", "白鹿9999"));
        assertFalse(PetConfig.matchesDefaultName("我的小鹿", "我的小鹿"));
        assertFalse(PetConfig.matchesDefaultName("玉兔", "玉免"));
        assertFalse(PetConfig.matchesDefaultName("琪骥", "琪骥"));
        assertFalse(PetConfig.matchesDefaultName("骐骥", "琪骥"));
        assertFalse(PetConfig.matchesDefaultName("满物四伤", "满物四伤"));
        assertTrue(PetConfig.isCustomKeeperName("0白鹿"));
    }

    @Test public void strictDualDefenseAndFullStats() {
        PetConfig cfg = new PetConfig();
        Map<String, Integer> stats = dualDefense();
        assertTrue(PetConfig.hasValidLevelOneStats(stats));
        assertEquals("378暴闪韧免", PetConfig.evaluatePet(stats, cfg).suggestedName);
        stats.put("法术防御", 142);
        assertFalse(PetConfig.hasValidLevelOneStats(stats));
        stats.put("韧性", 75);
        assertTrue(PetConfig.hasValidLevelOneStats(stats));
        assertEquals("369暴闪韧免", PetConfig.evaluatePet(stats, cfg).suggestedName);
        stats.put("物理防御", 199);
        stats.put("法术防御", 170);
        assertTrue(PetConfig.hasValidLevelOneStats(stats));
        assertTrue(PetConfig.evaluatePet(stats, cfg).keep);
        stats.put("物理防御", 142);
        stats.put("法术防御", 151);
        stats.put("韧性", 113);
        assertTrue(PetConfig.hasValidLevelOneStats(stats));
        assertFalse(PetConfig.evaluatePet(stats, cfg).keep);
        cfg.minDualDef = 293;
        assertTrue(PetConfig.evaluatePet(stats, cfg).keep);
    }

    @Test public void missingUnknownAndContradictoryStatsAreUnsafe() {
        Map<String, Integer> stats = dualDefense();
        stats.remove("闪避");
        assertFalse(PetConfig.hasValidLevelOneStats(stats));
        stats.put("未知", 71);
        assertFalse(PetConfig.hasValidLevelOneStats(stats));
        stats = dualDefense();
        stats.put("免伤", 227);
        assertFalse(PetConfig.hasValidLevelOneStats(stats));
        stats = dualDefense();
        PetRunner.mergeStat(stats, "物理防御", 142);
        PetRunner.mergeStat(stats, "物理防御", 227);
        assertFalse(PetConfig.hasValidLevelOneStats(stats));
        stats = dualDefense();
        stats.put("攻击", 0);
        assertFalse(PetConfig.hasValidLevelOneStats(stats));
    }

    @Test public void realPetDistributionsMustNotBeConfusedWithUnknownRolls() {
        Map<String, Integer> stats = dualDefense();
        stats.put("生命", 1506);
        stats.put("攻击", 202);
        stats.put("物理防御", 151);
        stats.put("法术防御", 218);
        stats.put("免伤", 151);
        stats.remove("暴击");
        stats.put("法术伤害", 71);
        assertTrue(PetConfig.hasValidLevelOneStats(stats));
        assertEquals("369闪韧法免", PetConfig.evaluatePet(stats, new PetConfig()).suggestedName);
        assertFalse(PetConfig.verifiedForRemoval("369闪韧法免", "防御系", stats));
        stats.remove("法术防御");
        stats.remove("法术伤害");
        stats.put("生命", 785);
        stats.put("攻击", 388);
        stats.put("物理防御", 142);
        stats.put("闪避", 80);
        stats.put("免伤", 189);
        stats.put("物理穿透", 37);
        stats.put("控制抗性", 80);
        assertTrue(PetConfig.hasValidLevelOneStats(stats));
        assertFalse(PetConfig.evaluatePet(stats, new PetConfig()).keep);
        assertTrue(PetConfig.verifiedForRemoval("骐骥", "狂暴系", stats));
        assertFalse(PetConfig.verifiedForRemoval("白鹿", "狂暴系", stats));
        assertFalse(PetConfig.verifiedForRemoval("骐骥", "防御系", stats));
        stats.put("攻击", 387);
        assertFalse(PetConfig.verifiedForRemoval("骐骥", "狂暴系", stats));
        stats.put("免伤", 190);
        assertFalse(PetConfig.hasValidLevelOneStats(stats));
    }

    @Test public void magicWorldAndHealingRemainDistinct() {
        Map<String, Integer> stats = dualDefense();
        stats.remove("物理防御");
        stats.remove("法术防御");
        stats.remove("闪避");
        stats.remove("韧性");
        stats.put("法术伤害", 113);
        stats.put("法术穿透", 35);
        stats.put("暴击伤害", 75);
        stats.put("命中", 71);
        assertTrue(PetConfig.hasValidLevelOneStats(stats));
        assertEquals("满法四伤命免", PetConfig.evaluatePet(stats, new PetConfig()).suggestedName);
        assertEquals("治疗", PetConfig.normalizePetAttr("治疗"));
        assertEquals("受疗效果", PetConfig.normalizePetAttr("被治疗"));
        assertEquals("受疗效果", PetConfig.normalizePetAttr("受疗效果"));
        assertNotEquals("暴击", PetConfig.normalizePetAttr("暴击伤"));
        assertEquals("满法四伤命免", PetConfig.trim12Width("满法四伤命免闪"));
    }

    @Test public void saleRequiresExactNonzeroSelectionAndUnambiguousProtection() {
        assertFalse(PetRunner.canConfirmSale(0, 0));
        assertFalse(PetRunner.canConfirmSale(2, 3));
        assertFalse(PetRunner.canConfirmSale(3, 2));
        assertFalse(PetRunner.canConfirmSale(21, 21));
        assertTrue(PetRunner.canConfirmSale(20, 20));
        assertEquals(-1, PetRunner.protectionState("保护"));
        assertEquals(-1, PetRunner.protectionState("取消卡牌保护"));
        assertEquals(0, PetRunner.protectionState("卡牌保护"));
        assertEquals(1, PetRunner.protectionState("解除保护"));
        assertFalse(PetRunner.isSafeRow(900));
        assertTrue(PetRunner.isSafeRow(860));
    }
}
