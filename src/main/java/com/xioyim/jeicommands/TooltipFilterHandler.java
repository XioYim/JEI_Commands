package com.xioyim.jeicommands;

import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;
import java.util.Set;

@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class TooltipFilterHandler {

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTooltip(ItemTooltipEvent event) {
        HdTooltipLines.reset();

        if (TooltipInspector.inspecting) return;

        List<Component> tooltip = event.getToolTip();
        var key = ForgeRegistries.ITEMS.getKey(event.getItemStack().getItem());
        if (key == null) return;

        Set<String> hidden = TooltipBlacklistConfig.getHidden(key.toString());
        if (hidden.isEmpty()) return;

        HdTooltipLines.activate();
        for (int i = tooltip.size() - 1; i >= 1; i--) {
            Component c = tooltip.get(i);
            if (hidden.contains(c.getString())) {
                tooltip.remove(i);
            } else {
                HdTooltipLines.own(c);
            }
        }
    }

    @SubscribeEvent
    public static void onGatherComponents(RenderTooltipEvent.GatherComponents event) {
        if (HdTooltipLines.isActive()) {
            LsoTooltipCompat.stripNonHdLines(event.getTooltipElements());
        }
    }
}
