package com.xioyim.jeicommands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Set;

// /jeedeffect hide <效果ID>     JEI 侧隐藏，live，不影响玩法（可逆）
// /jeedeffect show <效果ID>     取消隐藏
// /jeedeffect list              查看当前隐藏/禁用列表
//
// 纯客户端命令（RegisterClientCommandsEvent），只负责 JEI 显示。
// 玩法级禁用（remove/restore）已拆为服务端命令，见 ServerCommandHandler（权限 2），
// 服务端改完 DISABLED 后经 PacketEffectDisableSync 下发全量快照，客户端只更新内存 + 刷新 JEI。
//
// 所有提到具体效果的消息里，效果都以"lang 显示名"呈现（而不是裸 ID），带下划线，悬浮显示
// 该效果在 JEI 里的描述文本（跟 /jeiexport effects 同一套 JeedEffectConfig.getEffectDescription()）
// + 一行"点击复制药水效果ID"提示，点击直接把效果 ID 复制到剪贴板——不需要先跑一遍 export 或
// 自己拼 ID 字符串，聊天栏里点一下就行。
public class ClientJeedEffectCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("jeedeffect")
                .then(Commands.literal("hide")
                        .then(Commands.argument("effect", ResourceLocationArgument.id())
                                .executes(ctx -> hide(ctx, true))))
                .then(Commands.literal("show")
                        .then(Commands.argument("effect", ResourceLocationArgument.id())
                                .executes(ctx -> hide(ctx, false))))
                .then(Commands.literal("list")
                        .executes(ClientJeedEffectCommand::list))
        );
    }

    private static int hide(CommandContext<CommandSourceStack> ctx, boolean hidden) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "effect");
        if (!exists(id)) { sendError(Component.translatable("jei_commands.jeedeffect.not_found", id.toString())); return 0; }

        JeedEffectConfig.setHidden(id.toString(), hidden);
        JeedEffectManager.refresh(id.toString());

        MutableComponent msg = Component.translatable(hidden ? "jei_commands.jeedeffect.hidden" : "jei_commands.jeedeffect.shown", effectComponent(id));
        if (hidden) msg.append(undoButton("/jeedeffect show " + id));
        send(msg, hidden ? ChatFormatting.RED : ChatFormatting.GREEN);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        Set<String> hidden = JeedEffectConfig.getHidden();
        Set<String> disabled = JeedEffectConfig.getDisabled();

        if (hidden.isEmpty() && disabled.isEmpty()) {
            send(Component.translatable("jei_commands.jeedeffect.list_empty"), ChatFormatting.GRAY);
            return 0;
        }

        StringBuilder data = new StringBuilder();
        if (!disabled.isEmpty()) {
            data.append("Disabled:").append("\n");
            for (String id : disabled) {
                MobEffect e = ForgeRegistries.MOB_EFFECTS.getValue(JeiCommandsMod.rl(id));
                data.append(id).append(": ").append(e != null ? e.getDisplayName().getString() : id).append("\n");
            }
        }
        if (!hidden.isEmpty()) {
            data.append("Hidden:").append("\n");
            for (String id : hidden) {
                if (disabled.contains(id)) continue;
                MobEffect e = ForgeRegistries.MOB_EFFECTS.getValue(JeiCommandsMod.rl(id));
                data.append(id).append(": ").append(e != null ? e.getDisplayName().getString() : id).append("\n");
            }
        }

        String pathText = JeedEffectConfig.getHiddenPath().toString() + "\n"
                + JeedEffectConfig.getDisabledPath().toString();

        MutableComponent line = Component.translatable("jei_commands.jeedeffect.list_summary")
                .append(bracketBtn("jei_commands.list.copy", data.toString().trim()))
                .append(bracketBtn("jei_commands.list.copy_path", pathText));
        send(line, ChatFormatting.YELLOW);
        return hidden.size() + disabled.size();
    }

    private static MutableComponent bracketBtn(String key, String copyData) {
        return Component.literal(" ")
                .append(Component.literal("["))
                .append(Component.translatable(key).withStyle(style -> style
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, copyData))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("jei_commands.common.click_to_copy")))))
                .append(Component.literal("]"));
    }

    /**
     * Effect's lang display name, underlined + click-to-copy-ID, hover shows its JEI description
     * text plus a "click to copy" hint — same description lookup as {@code /jeiexport effects}.
     */
    private static Component effectComponent(ResourceLocation id) {
        MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(id);
        String displayName = effect != null ? effect.getDisplayName().getString() : id.toString();
        String description = JeedEffectConfig.getEffectDescription(id);

        return Component.literal(displayName).withStyle(style -> style
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, id.toString()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal(description).withStyle(ChatFormatting.GRAY)
                                .append(Component.literal("\n"))
                                .append(Component.translatable("jei_commands.jeedeffect.click_to_copy_id").withStyle(ChatFormatting.YELLOW)))));
    }

    /**
     * "[撤销]" button appended to hide/remove confirmations — SUGGEST_COMMAND (not RUN_COMMAND,
     * see class comment: client-only commands aren't reliably dispatched by a direct click),
     * pre-fills the exact opposite command so the user only has to press Enter.
     */
    private static Component undoButton(String command) {
        return Component.literal(" ").append(Component.translatable("jei_commands.jeedeffect.undo").withStyle(style -> style
                .withColor(ChatFormatting.GOLD)
                .withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("jei_commands.jeedeffect.undo_hover")))));
    }

    private static boolean exists(ResourceLocation id) {
        return ForgeRegistries.MOB_EFFECTS.containsKey(id);
    }

    private static void send(Component msg, ChatFormatting color) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(
                    Component.translatable("jei_commands.chat.prefix").withStyle(ChatFormatting.GRAY)
                            .append(msg.copy().withStyle(color)));
        }
    }

    private static void sendError(Component msg) {
        send(msg, ChatFormatting.RED);
    }
}
