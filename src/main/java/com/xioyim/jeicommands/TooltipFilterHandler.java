package com.xioyim.jeicommands;

import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderTooltipEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.List;
import java.util.Set;

@EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, value = Dist.CLIENT)
public class TooltipFilterHandler {

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTooltip(ItemTooltipEvent event) {
        HdTooltipLines.reset();

        if (TooltipInspector.inspecting) return;

        List<Component> tooltip = event.getToolTip();
        var key = BuiltInRegistries.ITEM.getKey(event.getItemStack().getItem());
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
