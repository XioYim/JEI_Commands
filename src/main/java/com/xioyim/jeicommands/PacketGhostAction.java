package com.xioyim.jeicommands;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S: the client asks for one recipe to be removed or restored.
 *
 * <p>Carries only an id and a direction. Everything else — whether the recipe exists, what its
 * serializer is, what the body looks like — is read on the server from the live {@code RecipeManager}
 * at execution time. A client cannot smuggle a forged recipe body in through this packet, which is
 * the point: the server is the only authority on what gets written into the KubeJS script.</p>
 *
 * <p>Permission is re-checked here, not trusted from the client. The button is hidden for
 * non-OP/non-creative clients, but hiding UI is not access control.</p>
 */
public class PacketGhostAction implements CustomPacketPayload {

    public static final Type<PacketGhostAction> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "ghost_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketGhostAction> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketGhostAction::decode);

    private final ResourceLocation recipeId;
    private final boolean remove;

    public PacketGhostAction(ResourceLocation recipeId, boolean remove) {
        this.recipeId = recipeId;
        this.remove = remove;
    }

    @Override
    public Type<PacketGhostAction> type() {
        return TYPE;
    }

    public ResourceLocation getRecipeId() {
        return recipeId;
    }

    public boolean isRemove() {
        return remove;
    }

    public static void encode(PacketGhostAction pkt, RegistryFriendlyByteBuf buf) {
        buf.writeResourceLocation(pkt.recipeId);
        buf.writeBoolean(pkt.remove);
    }

    public static PacketGhostAction decode(RegistryFriendlyByteBuf buf) {
        return new PacketGhostAction(buf.readResourceLocation(), buf.readBoolean());
    }

    public static void handle(PacketGhostAction pkt, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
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
                player.displayClientMessage(Component.translatable(
                        pkt.remove ? "jei_commands.ghost_button.removed_ack"
                                   : "jei_commands.ghost_button.restored_ack",
                        Component.literal(pkt.recipeId.toString())), true);
            } else if (result == RecipeRemovalManager.Result.STORE_FAILED) {
                // 存储写失败：脚本未改，条目也没留下 —— 按钮必须给出失败回执，否则看着像成功。
                player.displayClientMessage(Component.translatable("jei_commands.config.ss.save_failed")
                        .append(Component.literal(" " + pkt.recipeId)), true);
            }
        });
    }
}
