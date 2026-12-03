package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * C2S: the client asked to apply the removal queue by reloading the datapack.
 *
 * <p>Carries nothing. The reload is a server-wide operation and must not be parameterised by the
 * client — the only decision the client makes is "now". Permission is re-checked here.
 *
 * <p>Why {@code reloadResources} and not {@code /kubejs reload server_scripts}: KubeJS only removes
 * recipes inside its {@code ServerEvents.recipes} handler, and that handler runs when
 * {@code ReloadableServerResources} is rebuilt. {@code ServerScriptManager#reload} (what the KubeJS
 * subcommand calls) only re-executes the script files; the recipe manager is left untouched, so
 * {@code event.remove} never runs and the recipe stays craftable. A full datapack reload is the
 * only path that actually drops it.
 */
public class PacketGhostReload {

    public PacketGhostReload() {}

    public static void encode(PacketGhostReload pkt, FriendlyByteBuf buf) {
        // no payload
    }

    public static PacketGhostReload decode(FriendlyByteBuf buf) {
        return new PacketGhostReload();
    }

    public static void handle(PacketGhostReload pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;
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
        ctx.get().setPacketHandled(true);
    }
}
