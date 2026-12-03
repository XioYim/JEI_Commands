package com.xioyim.jeicommands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import mezz.jei.api.runtime.IJeiRuntime;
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
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.List;

// /jeiinfohide hide <物品ID>   把物品加入 config/jei_info_hide.toml 的隐藏列表，立即用
//                              JeiInfoHideManager.apply() 生效——hideRecipes/unhideRecipes 是
//                              JEI 的实时 API，不像 config/jei_info/ 自定义页面那样要重进世界。
// /jeiinfohide show <物品ID>   移出隐藏列表，立即生效
// /jeiinfohide list            查看当前隐藏列表，每条可点击复制物品 ID
//
// 纯客户端命令（RegisterClientCommandsEvent）——JeiInfoHideManager/IJeiRuntime 都是客户端概念。
// 只管 config/jei_info_hide.toml 这一份隐藏列表，不涉及 config/jei_info/ 的自定义 Information
// 页面内容（那部分本来就要重进世界才生效，不适合做成即时命令，见 JeiInfoHideManager 注释）。
public class JeiInfoHideCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("jeiinfohide")
                .then(Commands.literal("hide")
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(ctx -> setHidden(ctx, true))))
                .then(Commands.literal("show")
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(ctx -> setHidden(ctx, false))))
                .then(Commands.literal("list")
                        .executes(JeiInfoHideCommand::list)));
    }

    private static int setHidden(CommandContext<CommandSourceStack> ctx, boolean hide) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "item");
        if (!ForgeRegistries.ITEMS.containsKey(id)) {
            sendError(Component.translatable("jei_commands.info_hide_cmd.not_found", id.toString()));
            return 0;
        }

        String itemId = id.toString();
        if (hide) JeiInfoHideConfig.addItem(itemId); else JeiInfoHideConfig.removeItem(itemId);
        applyLive();

        send(Component.translatable(hide ? "jei_commands.info_hide_cmd.hidden" : "jei_commands.info_hide_cmd.shown", itemComponent(id)),
                hide ? ChatFormatting.RED : ChatFormatting.GREEN);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        List<String> ids = JeiInfoHideConfig.getItemIds();
        if (ids.isEmpty()) {
            send(Component.translatable("jei_commands.info_hide_cmd.list_empty"), ChatFormatting.GRAY);
            return 0;
        }

        StringBuilder data = new StringBuilder();
        for (String id : ids) {
            Item item = ForgeRegistries.ITEMS.getValue(JeiCommandsMod.rl(id));
            data.append(id).append(": ").append(item != null ? item.getDescription().getString() : id).append("\n");
        }
        String path = JeiInfoHideConfig.CONFIG_PATH.toString();

        MutableComponent line = Component.translatable("jei_commands.info_hide_cmd.list_summary", ids.size())
                .append(Component.literal(" "))
                .append(Component.literal("["))
                .append(Component.translatable("jei_commands.list.copy").withStyle(style -> style
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, data.toString().trim()))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("jei_commands.common.click_to_copy")))))
                .append(Component.literal("]"))
                .append(Component.literal(" "))
                .append(Component.literal("["))
                .append(Component.translatable("jei_commands.list.copy_path").withStyle(style -> style
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, path))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("jei_commands.common.click_to_copy")))))
                .append(Component.literal("]"));
        send(line, ChatFormatting.YELLOW);
        return ids.size();
    }

    private static void applyLive() {
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime != null) JeiInfoHideManager.apply(runtime);
    }

    /** Item's lang display name, underlined + click-to-copy-ID, matching /jeedeffect's effectComponent(). */
    private static Component itemComponent(ResourceLocation id) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        String displayName = item != null ? item.getDescription().getString() : id.toString();

        return Component.literal(displayName).withStyle(style -> style
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, id.toString()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("jei_commands.common.click_to_copy").withStyle(ChatFormatting.YELLOW))));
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
