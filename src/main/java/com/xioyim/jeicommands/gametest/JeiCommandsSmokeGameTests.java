package com.xioyim.jeicommands.gametest;

import com.xioyim.jeicommands.JeiBurnTimeConfig;
import com.xioyim.jeicommands.JeiCommandsMod;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;

import java.util.Map;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(JeiCommandsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public class JeiCommandsSmokeGameTests {
    @GameTest(template = "empty")
    public static void entryLoads(GameTestHelper helper) {
        helper.assertTrue("jei_commands".equals(JeiCommandsMod.MOD_ID), "mod id changed");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void burnTimeOverrideFires(GameTestHelper helper) {
        Map<String, Integer> original = JeiBurnTimeConfig.getBurnTimeSnapshot();
        try {
            JeiBurnTimeConfig.setBurnTimes(Map.of("minecraft:stick", 317));
            helper.assertTrue(new ItemStack(Items.STICK).getBurnTime(RecipeType.SMELTING) == 317,
                    "furnace fuel event did not apply the configured override");
            helper.succeed();
        } finally {
            JeiBurnTimeConfig.setBurnTimes(original);
        }
    }
}
