package com.xioyim.jeicommands;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * C2S: the client asked to apply the removal queue by reloading the datapack.
 *
 * <p>Carries nothing. The reload is a server-wide operation and must not be parameterised by the
 * client — the only decision the client makes is "now". Permission is re-checked here.</p>
 *
 * <p>Why {@code reloadResources} and not {@code /kubejs reload server-scripts}: KubeJS only removes
 * recipes inside its {@code ServerEvents.recipes} handler, and that handler runs when
 * {@code ReloadableServerResources} is rebuilt. {@code ServerScriptManager#reload} (what the KubeJS
 * subcommand calls) only re-executes the script files; the recipe manager is left untouched, so
 * {@code event.remove} never runs and the recipe stays craftable. A full datapack reload is the
 * only path that actually drops it.</p>
 */
public class PacketGhostReload implements CustomPacketPayload {

    public static final Type<PacketGhostReload> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "ghost_reload"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketGhostReload> STREAM_CODEC =
            // StreamCodec.unit(instance) identity-checks on encode; Network sends a fresh
            // new PacketGhostReload() each time, which throws IllegalStateException on 1.21.1.
            // A stateless empty payload must use of(encode-nothing, decode-new) instead.
            StreamCodec.of((buf, pkt) -> {}, buf -> new PacketGhostReload());

    public PacketGhostReload() {}

    @Override
    public Type<PacketGhostReload> type() {
        return TYPE;
    }

    public static void handle(PacketGhostReload pkt, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            MinecraftServer server = player.getServer();
            if (server == null) return;

            if (!RecipeRemovalManager.canManage(player)) {
                JeiCommandsMod.LOGGER.warn("[GhostRecipe] {} requested a reload without manage permission",
                        player.getGameProfile().getName());
                return;
            }

            TestLogConfig.log("[GhostRecipe] reload requested by {} — applying the removal queue",
                    player.getGameProfile().getName());
            server.reloadResources(server.getPackRepository().getSelectedIds())
                    .exceptionally(t -> {
                        JeiCommandsMod.LOGGER.warn("[GhostRecipe] reload failed: {}", t.toString());
                        return null;
                    });
        });
    }
}
