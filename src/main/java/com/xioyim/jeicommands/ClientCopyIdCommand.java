package com.xioyim.jeicommands;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

// /jeicopyid           查看当前开关状态
// /jeicopyid on/off    开启/关闭"悬浮 + 按住 Alt 复制 ID"功能（默认关闭，持久化到 config/jei_copy_id.toml）
// /jeicopyid toggle    切换
public class ClientCopyIdCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("jeicopyid")
                .executes(ctx -> {
                    status();
                    return 1;
                })
                .then(Commands.literal("on").executes(ctx -> {
                    set(true);
                    return 1;
                }))
                .then(Commands.literal("off").executes(ctx -> {
                    set(false);
                    return 1;
                }))
                .then(Commands.literal("toggle").executes(ctx -> {
                    set(!CopyIdConfig.isEnabled());
                    return 1;
                }))
        );
    }

    private static void set(boolean value) {
        CopyIdConfig.setEnabled(value);
        send(Component.translatable(value ? "jei_commands.copy_id.enabled" : "jei_commands.copy_id.disabled")
                .withStyle(value ? ChatFormatting.GREEN : ChatFormatting.RED));
    }

    private static void status() {
        boolean enabled = CopyIdConfig.isEnabled();
        send(Component.translatable(enabled ? "jei_commands.copy_id.status_on" : "jei_commands.copy_id.status_off")
                .withStyle(ChatFormatting.GRAY));
    }

    private static void send(Component c) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) p.sendSystemMessage(c);
    }
}
