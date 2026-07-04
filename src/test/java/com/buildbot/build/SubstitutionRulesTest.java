package com.buildbot.build;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SubstitutionRulesTest {

    @Test
    void sameIdAlwaysEquivalent() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertTrue(rules.areEquivalent("minecraft:stone", "minecraft:stone"));
        assertTrue(rules.areEquivalent("minecraft:air", "minecraft:air"));
    }

    @Test
    void planksSubstituteAmongThemselves() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertTrue(rules.areEquivalent("minecraft:oak_planks", "minecraft:spruce_planks"));
        assertTrue(rules.areEquivalent("minecraft:birch_planks", "minecraft:jungle_planks"));
        assertTrue(rules.areEquivalent("minecraft:oak_planks", "minecraft:warped_planks"));
    }

    @Test
    void logsSubstituteAmongThemselves() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertTrue(rules.areEquivalent("minecraft:oak_log", "minecraft:dark_oak_log"));
        assertTrue(rules.areEquivalent("minecraft:crimson_stem", "minecraft:warped_stem"));
    }

    @Test
    void stoneAndCobblestoneEquivalent() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertTrue(rules.areEquivalent("minecraft:stone", "minecraft:cobblestone"));
        assertTrue(rules.areEquivalent("minecraft:stone", "minecraft:deepslate"));
    }

    @Test
    void unrelatedItemsNotEquivalent() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertFalse(rules.areEquivalent("minecraft:stone", "minecraft:oak_planks"));
        assertFalse(rules.areEquivalent("minecraft:dirt", "minecraft:stone"));
        assertFalse(rules.areEquivalent("minecraft:diamond", "minecraft:dirt"));
    }

    @Test
    void customRuleMergesWithDefaults() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        rules.addEquivalenceClass("minecraft:white_wool", "minecraft:red_wool", "minecraft:blue_wool");
        assertTrue(rules.areEquivalent("minecraft:white_wool", "minecraft:blue_wool"));
        // 默认规则不受影响
        assertTrue(rules.areEquivalent("minecraft:oak_planks", "minecraft:spruce_planks"));
    }

    @Test
    void emptyRulesTreatsNothingAsEquivalent() {
        SubstitutionRules rules = new SubstitutionRules();
        assertFalse(rules.areEquivalent("minecraft:stone", "minecraft:cobblestone"));
        assertTrue(rules.areEquivalent("minecraft:x", "minecraft:x"));
    }
}
