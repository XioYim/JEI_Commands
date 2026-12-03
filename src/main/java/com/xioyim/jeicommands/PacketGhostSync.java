package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * S2C: the server pushes its full "removed recipes" set to a client.
 *
 * <p>Full snapshot rather than deltas on purpose — the set is small, and a client that missed a
 * delta (join timing, reload, dimension change) would render a wrong button forever. Idempotent
 * replacement is the cheaper thing to get right.
 *
 * <p>Each entry carries the recipe body so the client can rebuild the object and hand it to JEI
 * after KubeJS has already deleted the datapack entry.
 */
public class PacketGhostSync {

    /** Guard against a corrupt length prefix turning into a huge allocation. */
    public static final int MAX_ENTRIES = 4096;
    public static final int MAX_ID_LENGTH = 256;
    public static final int MAX_BODY_BYTES = 1_048_576;

    private final List<RecipeGhostStore.Ghost> ghosts;

    /**
     * Whether the receiving player may remove/restore recipes. Sent per-player rather than computed
     * on the client: vanilla never syncs op level to the client, so {@code hasPermissions} there is
     * meaningless. The client uses this only to decide whether to draw the button; the server
     * re-checks on every action packet.
     */
    private final boolean canManage;

    public PacketGhostSync(List<RecipeGhostStore.Ghost> ghosts, boolean canManage) {
        this.ghosts = ghosts;
        this.canManage = canManage;
    }

    public static PacketGhostSync of(List<RecipeGhostStore.Ghost> ghosts, boolean canManage) {
        return new PacketGhostSync(List.copyOf(ghosts), canManage);
    }

    public List<RecipeGhostStore.Ghost> getGhosts() {
        return ghosts;
    }

    public boolean canManage() {
        return canManage;
    }

    public static void encode(PacketGhostSync pkt, FriendlyByteBuf buf) {
        buf.writeBoolean(pkt.canManage);
        buf.writeVarInt(pkt.ghosts.size());
        for (RecipeGhostStore.Ghost g : pkt.ghosts) {
            buf.writeUtf(g.recipeId(), MAX_ID_LENGTH);
            buf.writeUtf(g.typeId(), MAX_ID_LENGTH);
            buf.writeUtf(g.serializerIdOrType(), MAX_ID_LENGTH);
            buf.writeByteArray(g.body());
        }
    }

    public static PacketGhostSync decode(FriendlyByteBuf buf) {
        boolean canManage = buf.readBoolean();
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_ENTRIES) {
            throw new IllegalArgumentException("ghost sync entry count out of range: " + n);
        }
        List<RecipeGhostStore.Ghost> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            String id = buf.readUtf(MAX_ID_LENGTH);
            String type = buf.readUtf(MAX_ID_LENGTH);
            String serializer = buf.readUtf(MAX_ID_LENGTH);
            byte[] body = buf.readByteArray(MAX_BODY_BYTES);
            list.add(new RecipeGhostStore.Ghost(id, type, serializer, body));
        }
        return new PacketGhostSync(list, canManage);
    }

    public static void handle(PacketGhostSync pkt, Supplier<NetworkEvent.Context> ctx) {
        // Server-authoritative data, client-only use (rule T4: S2C handles must be gated to CLIENT).
        // S2C: never run on a server-bound receive (registration direction already blocks it).
        if (Network.discardIfNotClientBound(ctx.get(), "PacketGhostSync")) {
            ctx.get().setPacketHandled(true);
            return;
        }
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    TestLogConfig.log("S2C ghost sync received — {} removed recipe(s), canManage={}",
                            pkt.ghosts.size(), pkt.canManage);
                    ClientGhostRecipes.accept(pkt.ghosts, pkt.canManage);
                }));
        ctx.get().setPacketHandled(true);
    }
}
