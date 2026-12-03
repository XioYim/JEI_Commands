package com.xioyim.jeicommands;

import net.minecraft.ChatFormatting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Creative-mode only: appends JEI visibility rule info to hovered item tooltips,
 * showing each matching rule's condition and whether the item is currently visible in JEI.
 */
@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class ClientItemTooltipHandler {

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        Player player = event.getEntity();
        if (!(player instanceof LocalPlayer localPlayer) || !player.isCreative()) return;

        ResourceLocation id = ForgeRegistries.ITEMS.getKey(event.getItemStack().getItem());
        if (id == null) return;
        String itemId = id.toString();

        for (JeiVisibilityConfig.Rule rule : JeiVisibilityConfig.getRules()) {
            if (!rule.items().contains(itemId)) continue;

            boolean active = JeiVisibilityManager.isActive(rule.condition(), localPlayer);
            Component statusWord = Component.translatable(active ? "jei_commands.tooltip.visible" : "jei_commands.tooltip.hidden")
                    .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.RED);
            event.getToolTip().add(
                    Component.translatable("jei_commands.tooltip.rule_status", rule.condition().describe(), statusWord)
                            .withStyle(ChatFormatting.GRAY));

            for (String infoLine : rule.info()) {
                event.getToolTip().add(
                        Component.literal(infoLine).withStyle(s -> s.withColor(ChatFormatting.GRAY).withItalic(true)));
            }

            if (!active && rule.forceDelete()) {
                event.getToolTip().add(
                        Component.translatable("jei_commands.tooltip.force_delete_warning")
                                .withStyle(s -> s.withColor(ChatFormatting.DARK_RED).withItalic(true)));
            }
        }

        // Fuel: server burn time wins. JEI's fuel page shows vanilla values, so when the
        // server overrides this item call it out explicitly (multiplayer only).
        if (JeiBurnTimeConfig.hasServerSync()) {
            Integer serverVal = JeiBurnTimeConfig.getServerBurnTime(itemId);
            if (serverVal != null) {
                Integer localVal = JeiBurnTimeConfig.getBurnTime(itemId);
                if (!serverVal.equals(localVal)) {
                    event.getToolTip().add(
                            Component.translatable("jei_commands.fuel.tooltip_server",
                                            serverVal, localVal == null ? "-" : localVal.toString())
                                    .withStyle(s -> s.withColor(ChatFormatting.GOLD).withItalic(true)));
                }
            }
        }
    }
}
