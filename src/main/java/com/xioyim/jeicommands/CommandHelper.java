package com.xioyim.jeicommands;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;

public class CommandHelper {

    // /jeiitemr <item> [category <categoryId>]
    public static int executeItemRecipe(CommandContext<CommandSourceStack> ctx) {
        return sendItem(ctx, new PacketOpenJei(PacketOpenJei.Action.RECIPE, itemId(ctx)));
    }

    public static int executeItemRecipeAtCategory(CommandContext<CommandSourceStack> ctx) {
        return sendItem(ctx, new PacketOpenJei(PacketOpenJei.Action.RECIPE, itemId(ctx),
                ResourceLocationArgument.getId(ctx, "category")));
    }

    // /jeiitemu <item> [category <categoryId>]
    public static int executeItemUsage(CommandContext<CommandSourceStack> ctx) {
        return sendItem(ctx, new PacketOpenJei(PacketOpenJei.Action.USAGE, itemId(ctx)));
    }

    public static int executeItemUsageAtCategory(CommandContext<CommandSourceStack> ctx) {
        return sendItem(ctx, new PacketOpenJei(PacketOpenJei.Action.USAGE, itemId(ctx),
                ResourceLocationArgument.getId(ctx, "category")));
    }

    // /jeiiteme <effect>
    public static int executeEffect(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "effect");
        MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(id);
        if (effect == null) {
            ctx.getSource().sendFailure(Component.translatable("jei_commands.command.effect_not_found", id.toString()));
            return 0;
        }
        return sendToPlayer(ctx.getSource(), new PacketOpenJei(PacketOpenJei.Action.EFFECT, id));
    }

    // -------------------------------------------------------------------------

    private static ResourceLocation itemId(CommandContext<CommandSourceStack> ctx) {
        return ResourceLocationArgument.getId(ctx, "item");
    }

    private static int sendItem(CommandContext<CommandSourceStack> ctx, PacketOpenJei pkt) {
        Item item = ForgeRegistries.ITEMS.getValue(pkt.id);
        if (item == null || item == Items.AIR) {
            ctx.getSource().sendFailure(Component.translatable("jei_commands.command.item_not_found", pkt.id.toString()));
            return 0;
        }
        return sendToPlayer(ctx.getSource(), pkt);
    }

    private static int sendToPlayer(CommandSourceStack source, PacketOpenJei pkt) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            Network.sendToPlayer(player, pkt);
            return 1;
        } catch (CommandSyntaxException e) {
            return 0;
        }
    }
}
