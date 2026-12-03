package com.xioyim.jeicommands;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

@EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, value = Dist.CLIENT)
public class ClientOnlyEventHandler {

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        ClientCategoryCommand.register(event.getDispatcher());
        ClientExportCommand.register(event.getDispatcher());
        TooltipCommands.register(event.getDispatcher());
        ClientCopyIdCommand.register(event.getDispatcher());
        ClientJeedEffectCommand.register(event.getDispatcher());
        JeiInfoHideCommand.register(event.getDispatcher());
        ClientConfigCommand.register(event.getDispatcher());
    }
}
