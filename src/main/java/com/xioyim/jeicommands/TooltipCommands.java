package com.xioyim.jeicommands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TooltipCommands {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tooltipdump")
                .executes(ctx -> {
                    dumpHeld();
                    return 1;
                })
                .then(Commands.argument("itemId", ResourceLocationArgument.id())
                        .executes(ctx -> {
                            dumpById(ResourceLocationArgument.getId(ctx, "itemId"));
                            return 1;
                        })));

        dispatcher.register(Commands.literal("tooltiphide")
                .then(Commands.argument("index", IntegerArgumentType.integer(0))
                        .executes(ctx -> {
                            toggle(IntegerArgumentType.getInteger(ctx, "index"), true);
                            return 1;
                        })));

        dispatcher.register(Commands.literal("tooltipshow")
                .then(Commands.argument("index", IntegerArgumentType.integer(0))
                        .executes(ctx -> {
                            toggle(IntegerArgumentType.getInteger(ctx, "index"), false);
                            return 1;
                        })));

        dispatcher.register(Commands.literal("tooltiplist")
                .executes(ctx -> {
                    list();
                    return 1;
                }));
    }

    private static final Path BLACKLIST_PATH = JeiCommandsMod.CONFIG_DIR.resolve("tooltip_blacklist.json");

    private static void dumpHeld() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return;

        ItemStack held = p.getMainHandItem();
        if (held.isEmpty()) {
            send(Component.translatable("jei_commands.tooltipdump.no_item").withStyle(ChatFormatting.RED));
            return;
        }
        printDump(p, held);
    }

    private static void dumpById(ResourceLocation id) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return;

        Item item = ForgeRegistries.ITEMS.getValue(id);
        if (item == null) {
            send(Component.translatable("jei_commands.tooltipdump.item_not_found", id).withStyle(ChatFormatting.RED));
            return;
        }
        printDump(p, new ItemStack(item));
    }

    private static void toggle(int index, boolean hide) {
        if (TooltipInspector.lastItemId == null
                || index < 0 || index >= TooltipInspector.lastLines.size()) {
            send(Component.translatable("jei_commands.tooltipdump.invalid_index").withStyle(ChatFormatting.RED));
            return;
        }

        String itemId = TooltipInspector.lastItemId;
        String text = TooltipInspector.lastLines.get(index).getString();

        if (hide) TooltipBlacklistConfig.hide(itemId, text);
        else TooltipBlacklistConfig.show(itemId, text);

        dumpById(JeiCommandsMod.rl(itemId));
    }

    private static void list() {
        Map<String, Set<String>> all = TooltipBlacklistConfig.all();
        if (all.isEmpty()) {
            send(Component.translatable("jei_commands.tooltip_blacklist.list_empty").withStyle(ChatFormatting.GRAY));
            return;
        }

        for (Map.Entry<String, Set<String>> e : all.entrySet()) {
            String itemId = e.getKey();
            for (String text : e.getValue()) {
                MutableComponent row = Component.literal(itemId).withStyle(ChatFormatting.AQUA);
                row.append(Component.literal(" "));
                row.append(Component.translatable("jei_commands.tooltip_blacklist.unhide")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withUnderlined(true)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,
                                        "/tooltipdump " + itemId))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                        Component.literal(text)))));
                send(row);
            }
        }

        String path = BLACKLIST_PATH.toString();
        MutableComponent copyBtn = Component.literal("[")
                .append(Component.translatable("jei_commands.tooltip_blacklist.copy_config_path")
                        .withStyle(style -> style
                                .withUnderlined(true)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, path))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                        Component.translatable("jei_commands.common.click_to_copy")))))
                .append(Component.literal("]"));
        send(Component.translatable("jei_commands.chat.prefix").withStyle(ChatFormatting.GRAY).append(copyBtn));
    }

    private static void printDump(LocalPlayer p, ItemStack stack) {
        List<Component> lines = TooltipInspector.dump(p, stack);
        String itemId = TooltipInspector.lastItemId;
        Set<String> hidden = TooltipBlacklistConfig.getHidden(itemId);

        send(Component.translatable("jei_commands.tooltipdump.item_label").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(itemId).withStyle(ChatFormatting.AQUA)));

        for (int i = 0; i < lines.size(); i++) {
            final int idx = i;
            Component line = lines.get(i);
            boolean isHidden = hidden.contains(line.getString());

            MutableComponent row = Component.translatable("jei_commands.tooltipdump.line_index", i).withStyle(ChatFormatting.GRAY);
            row.append(copyableLine(line));
            row.append(Component.literal("  "));

            if (isHidden) {
                row.append(Component.translatable("jei_commands.tooltip_blacklist.unhide")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.GREEN)
                                .withUnderlined(true)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/tooltipshow " + idx))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                        Component.translatable("jei_commands.tooltip_blacklist.unhide_hover")))));
            } else {
                row.append(Component.translatable("jei_commands.tooltip_blacklist.hide")
                        .withStyle(style -> style
                                .withColor(ChatFormatting.RED)
                                .withUnderlined(true)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/tooltiphide " + idx))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                        Component.translatable("jei_commands.tooltip_blacklist.hide_hover")))));
            }

            send(row);
        }
    }

    private static Component copyableLine(Component line) {
        return line.copy().withStyle(style -> style
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("jei_commands.common.click_to_copy_text")))
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, line.getString())));
    }

    private static void send(Component c) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) p.sendSystemMessage(c);
    }
}
