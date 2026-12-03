package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * S2C: server pushes the local player's entity tags + scoreboard scores to their client
 * once per second (see ServerTickHandler).
 * Enables JeiVisibilityManager to evaluate 'tag' and 'scoreboard' conditions in multiplayer,
 * where neither entity tags nor non-display objectives are natively synced to the client.
 *
 * Singleplayer goes through the same path (the integrated server ticks too), so client and
 * dedicated-server behaviour share one code path with at most 1s of staleness.
 */
public class PacketTagSync {

    private final Set<String> tags;
    private final Map<String, Integer> scores;

    public PacketTagSync(Set<String> tags, Map<String, Integer> scores) {
        this.tags = tags;
        this.scores = scores;
    }

    /** Backwards-compatible constructor — empty score map. */
    public PacketTagSync(Set<String> tags) {
        this(tags, Map.of());
    }

    public static void encode(PacketTagSync pkt, FriendlyByteBuf buf) {
        buf.writeCollection(pkt.tags, FriendlyByteBuf::writeUtf);
        buf.writeMap(pkt.scores, FriendlyByteBuf::writeUtf, FriendlyByteBuf::writeInt);
    }

    public static PacketTagSync decode(FriendlyByteBuf buf) {
        Set<String> tags = buf.readCollection(HashSet::new, FriendlyByteBuf::readUtf);
        Map<String, Integer> scores = buf.readMap(HashMap::new, FriendlyByteBuf::readUtf, FriendlyByteBuf::readInt);
        return new PacketTagSync(tags, scores);
    }

    public static void handle(PacketTagSync pkt, Supplier<NetworkEvent.Context> ctx) {
        // S2C: never run on a server-bound receive (registration direction already blocks it).
        if (Network.discardIfNotClientBound(ctx.get(), "PacketTagSync")) {
            ctx.get().setPacketHandled(true);
            return;
        }
        // JeiVisibilityManager touches JEI classes, and JEI is a client-only dependency
        // (mods.toml side="CLIENT"). Gate it the way PacketOpenJei does so the server never
        // has a path that could resolve them.
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    JeiVisibilityManager.receiveTagSync(pkt.tags);
                    JeiVisibilityManager.receiveScoreSync(pkt.scores);
                }));
        ctx.get().setPacketHandled(true);
    }

    public Set<String> getTags() {
        return tags;
    }

    public Map<String, Integer> getScores() {
        return scores;
    }
}
