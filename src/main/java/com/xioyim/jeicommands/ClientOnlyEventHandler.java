package com.xioyim.jeicommands;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class ClientOnlyEventHandler {

    static {
        // 覆盖表只做内存加载；生效由 ClientLanguageMixin 在语言查询时读取（Forge 47.4 的语言表只读）。
        DescOverrideStore.init();
    }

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
