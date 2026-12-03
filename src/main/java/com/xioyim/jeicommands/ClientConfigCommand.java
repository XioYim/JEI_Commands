package com.xioyim.jeicommands;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

// /jeic —— 打开配置界面（无参）。纯客户端命令、无权限限制（同 /jeivis）：
// 本轮界面编辑的都是本地配置；将来加服务端权威配置时，保存走请求包、由服务端校验权限，
// 命令本身仍留在客户端（两侧同名根命令拆分见 K4）。
public class ClientConfigCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("jeic")
                .executes(ctx -> {
                    Minecraft.getInstance().setScreen(new ConfigScreen());
                    return 1;
                }));
    }
}
