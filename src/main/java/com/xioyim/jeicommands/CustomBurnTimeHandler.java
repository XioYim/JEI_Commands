package com.xioyim.jeicommands;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.furnace.FurnaceFuelBurnTimeEvent;

@EventBusSubscriber(modid = JeiCommandsMod.MOD_ID)
public class CustomBurnTimeHandler {

    @SubscribeEvent
    public static void onFurnaceFuelBurnTime(FurnaceFuelBurnTimeEvent event) {
        ResourceLocation registryName = BuiltInRegistries.ITEM.getKey(event.getItemStack().getItem());
        if (registryName == null) return;

        // Effective (server-snapshot-first) rather than local: on a client this event is also
        // fired by JEI's fuel page, so the value shown there must be the one the server uses.
        // On the dedicated server there is never a snapshot, so this reads the local file.
        Integer burnTime = JeiBurnTimeConfig.getEffectiveBurnTime(registryName.toString());
        if (burnTime != null) {
            event.setBurnTime(burnTime);
        }
    }
}
