package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;

/**
 * S2C: server pushes the authoritative disabled-effect set to clients.
 * Clients record it as their remote snapshot ({@code JeedEffectConfig.applyServerSync} — no local
 * json write), refresh JEI, and mirror the change into JEED's own client config
 * ({@code config/jeed-client.toml}).
 * Gameplay blocking itself always runs server-side in MobEffectApplicableHandler, reading the
 * local authoritative set only.
 *
 * <p>{@code changedId}/{@code changedTo} carry the delta for a single {@code remove}/{@code restore}
 * command. They exist because the client cannot diff old-vs-new itself: the server has already
 * applied the change to its own set by the time this handler runs. Full snapshots (login,
 * {@code /jeireload server}) send {@code changedId = null} and reconcile the whole JEED file
 * list ({@code syncJeedHiddenEffects}).
 */
public class PacketEffectDisableSync implements CustomPacketPayload {

    public static final Type<PacketEffectDisableSync> TYPE =
            new Type<>(JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "effect_disable_sync"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PacketEffectDisableSync> STREAM_CODEC =
            StreamCodec.of((buf, pkt) -> encode(pkt, buf), PacketEffectDisableSync::decode);

    @Override
    public Type<PacketEffectDisableSync> type() {
        return TYPE;
    }

    private final Set<String> disabled;
    @Nullable
    private final String changedId;
    private final boolean changedTo;

    /**
     * 「这个玩家能不能管」—— 0 = 不改（delta 广播给所有人，每个人答案不同，带上就是错的），
     * 1 = 明确 false，2 = 明确 true。只在「专门发给某个玩家」的全量快照里用 1/2。
     */
    private final byte canManage;

    /** Full snapshot — login / reload. 不带权限信息（老行为）。 */
    public PacketEffectDisableSync(Set<String> disabled) {
        this(disabled, null, false, (byte) 0);
    }

    /** Full snapshot for one specific player, carrying their permission verdict. */
    public PacketEffectDisableSync(Set<String> disabled, boolean canManage) {
        this(disabled, null, false, canManage ? (byte) 2 : (byte) 1);
    }

    /** Snapshot plus the one id a command just flipped. */
    public PacketEffectDisableSync(Set<String> disabled, @Nullable String changedId, boolean changedTo) {
        this(disabled, changedId, changedTo, (byte) 0);
    }

    private PacketEffectDisableSync(Set<String> disabled, @Nullable String changedId,
                                    boolean changedTo, byte canManage) {
        this.disabled = disabled;
        this.changedId = changedId;
        this.changedTo = changedTo;
        this.canManage = canManage;
    }

    public static void encode(PacketEffectDisableSync pkt, RegistryFriendlyByteBuf buf) {
        buf.writeCollection(pkt.disabled, FriendlyByteBuf::writeUtf);
        buf.writeBoolean(pkt.changedId != null);
        if (pkt.changedId != null) {
            buf.writeUtf(pkt.changedId);
            buf.writeBoolean(pkt.changedTo);
        }
        buf.writeByte(pkt.canManage);
    }

    public static PacketEffectDisableSync decode(RegistryFriendlyByteBuf buf) {
        Set<String> disabled = buf.readCollection(HashSet::new, FriendlyByteBuf::readUtf);
        String changedId = null;
        boolean changedTo = false;
        if (buf.readBoolean()) {
            changedId = buf.readUtf();
            changedTo = buf.readBoolean();
        }
        return new PacketEffectDisableSync(disabled, changedId, changedTo, buf.readByte());
    }

    public static void handle(PacketEffectDisableSync pkt, IPayloadContext ctx) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ctx.enqueueWork(() -> ClientHandler.apply(pkt));
        }
    }

    private static final class ClientHandler {
        private static void apply(PacketEffectDisableSync pkt) {
            TestLogConfig.log("S2C effect sync received — disabled={}, changed={}, canManage={}",
                    pkt.disabled.size(), pkt.changedId, pkt.canManage);
            if (pkt.canManage != 0) {
                EffectStateButton.setCanManage(pkt.canManage == 2);
            }
            Set<String> union = JeedEffectConfig.applyServerSync(pkt.disabled);
            for (String id : union) {
                JeedEffectManager.refresh(id);
            }
            // JEED reads its own per-client hidden_effects list at startup; keep the
            // file in step, using the command delta or a full snapshot.
            if (pkt.changedId != null) {
                if (pkt.changedTo) JeedEffectConfig.addToJeedHiddenEffects(pkt.changedId);
                else JeedEffectConfig.removeFromJeedHiddenEffects(pkt.changedId);
            } else {
                // 全量快照不能只 addAll（只增不减 → A 服的条目会残留到 B 服并被写进本地
                // jeed-client.toml）。syncJeedHiddenEffects 先撤销"上次我们注入、这次快照里
                // 没有"的条目，再整体追加（0006）。
                JeedEffectConfig.syncJeedHiddenEffects(pkt.disabled);
            }
        }
    }

    public Set<String> getDisabled() {
        return disabled;
    }
}
