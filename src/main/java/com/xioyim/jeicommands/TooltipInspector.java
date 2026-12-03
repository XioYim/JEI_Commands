package com.xioyim.jeicommands;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.ArrayList;
import java.util.List;

// 供 TooltipCommands 复用的“拍快照”工具：调用 getTooltipLines 会重新触发一遍
// ItemTooltipEvent（包括其他 mod 塞进来的行），inspecting=true 期间
// TooltipFilterHandler 不会过滤，这样 /tooltipdump 才能看到完整的原始内容。
public class TooltipInspector {

    public static volatile boolean inspecting = false;

    public static String lastItemId = null;
    public static List<Component> lastLines = new ArrayList<>();

    public static List<Component> dump(Player player, ItemStack stack) {
        List<Component> lines = peek(player, stack);
        lastItemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        lastLines = lines;
        return lines;
    }

    /**
     * 只取行、<b>不动</b> {@link #lastItemId}/{@link #lastLines} 快照状态——配置界面（/jeic 黑名单页）
     * 列某物品的 tooltip 行用。不能复用 {@link #dump}：那会把 /tooltipdump + /tooltiphide 的
     * "最近一次 dump"状态覆盖掉，导致序号对不上。
     */
    public static List<Component> peek(Player player, ItemStack stack) {
        inspecting = true;
        try {
            return stack.getTooltipLines(Item.TooltipContext.of(player.level()), player, TooltipFlag.Default.NORMAL);
        } finally {
            inspecting = false;
        }
    }
}
