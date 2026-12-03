package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * C2S: the client asks for one recipe to be removed or restored.
 *
 * <p>Carries only an id and a direction. Everything else — whether the recipe exists, what its
 * serializer is, what the body looks like — is read on the server from the live {@code RecipeManager}
 * at execution time. A client cannot smuggle a forged recipe body in through this packet, which is
 * the point: the server is the only authority on what gets written into the KubeJS script.
 *
 * <p>Permission is re-checked here, not trusted from the client. The button is hidden for
 * non-OP/non-creative clients, but hiding UI is not access control.
 */
public class PacketGhostAction {

    private final ResourceLocation recipeId;
    private final boolean remove;

    public PacketGhostAction(ResourceLocation recipeId, boolean remove) {
        this.recipeId = recipeId;
        this.remove = remove;
    }

    public static void encode(PacketGhostAction pkt, FriendlyByteBuf buf) {
        buf.writeResourceLocation(pkt.recipeId);
        buf.writeBoolean(pkt.remove);
    }

    public static PacketGhostAction decode(FriendlyByteBuf buf) {
        return new PacketGhostAction(buf.readResourceLocation(), buf.readBoolean());
    }

    public static void handle(PacketGhostAction pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;
            MinecraftServer server = player.getServer();
            if (server == null) return;

            if (!RecipeRemovalManager.canManage(player)) {
                JeiCommandsMod.LOGGER.warn("[GhostRecipe] {} tried to {} {} without manage permission",
                        player.getGameProfile().getName(), pkt.remove ? "remove" : "restore", pkt.recipeId);
                return;
            }

            RecipeRemovalManager.Result result = pkt.remove
                    ? RecipeRemovalManager.remove(server, pkt.recipeId)
                    : RecipeRemovalManager.restore(server, pkt.recipeId);

            TestLogConfig.log("[GhostRecipe] packet {} {} from {} — {}",
                    pkt.remove ? "remove" : "restore", pkt.recipeId,
                    player.getGameProfile().getName(), result);
            // Unconditional: a rejected action used to be invisible unless the test log was on,
            // which made the button look broken instead of refused.
            JeiCommandsMod.LOGGER.info("[GhostRecipe] action {} {} from {} — {} (store now {} entries)",
                    pkt.remove ? "remove" : "restore", pkt.recipeId,
                    player.getGameProfile().getName(), result, RecipeGhostStore.size());

            if (result == RecipeRemovalManager.Result.OK) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        pkt.remove ? "jei_commands.ghost_button.removed_ack"
                                   : "jei_commands.ghost_button.restored_ack",
                        net.minecraft.network.chat.Component.literal(pkt.recipeId.toString())), true);
            } else if (result == RecipeRemovalManager.Result.STORE_FAILED) {
                // 存储写盘失败：脚本未改、内存已回滚，必须让按按钮的人知道，否则会以为点成功了。
                player.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable("jei_commands.config.ss.save_failed"), true);
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
