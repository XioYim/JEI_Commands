package com.xioyim.jeicommands;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class CustomBurnTimeHandler {

    @SubscribeEvent
    public static void onFurnaceFuelBurnTime(FurnaceFuelBurnTimeEvent event) {
        ResourceLocation registryName = ForgeRegistries.ITEMS.getKey(event.getItemStack().getItem());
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
