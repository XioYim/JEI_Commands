package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * S2C: server pushes the local player's entity tags + scoreboard scores to their client
 * once per second (see ServerTickHandler).
 * Enables JeiVisibilityManager to evaluate 'tag' and 'scoreboard' conditions in multiplayer,
 * where neither entity tags nor non-display objectives are natively synced to the client.
 *
 * Singleplayer goes through the same path (the integrated server ticks too), so client and
 * dedicated-server behaviour share one code path with at most 1s of staleness.
 */
public class PacketTagSync implements CustomPacketPayload {

    public static final Type<PacketTagSync> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "tag_sync"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketTagSync> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketTagSync::decode);

    @Override
    public Type<PacketTagSync> type() {
        return TYPE;
    }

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

    public static void encode(PacketTagSync pkt, RegistryFriendlyByteBuf buf) {
        buf.writeCollection(pkt.tags, FriendlyByteBuf::writeUtf);
        buf.writeMap(pkt.scores, FriendlyByteBuf::writeUtf, FriendlyByteBuf::writeInt);
    }

    public static PacketTagSync decode(RegistryFriendlyByteBuf buf) {
        Set<String> tags = buf.readCollection(HashSet::new, FriendlyByteBuf::readUtf);
        Map<String, Integer> scores = buf.readMap(HashMap::new, FriendlyByteBuf::readUtf, FriendlyByteBuf::readInt);
        return new PacketTagSync(tags, scores);
    }

    public static void handle(PacketTagSync pkt, IPayloadContext ctx) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ctx.enqueueWork(() -> ClientHandler.apply(pkt));
        }
    }

    private static final class ClientHandler {
        private static void apply(PacketTagSync pkt) {
            JeiVisibilityManager.receiveTagSync(pkt.tags);
            JeiVisibilityManager.receiveScoreSync(pkt.scores);
        }
    }

    public Set<String> getTags() {
        return tags;
    }

    public Map<String, Integer> getScores() {
        return scores;
    }
}
