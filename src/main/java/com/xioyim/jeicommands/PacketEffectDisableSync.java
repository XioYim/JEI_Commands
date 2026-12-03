package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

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
 * applied the change to its own set by the time this handler runs.
 */
public class PacketEffectDisableSync {

    private final Set<String> disabled;
    @Nullable
    private final String changedId;
    private final boolean changedTo;

    /**
     * 「这个玩家能不能管药水效果状态」—— 三档：
     * <ul>
     *   <li>0 = 不改：客户端沿用上一次的结论。</li>
     *   <li>1 = 明确 false。</li>
     *   <li>2 = 明确 true。</li>
     * </ul>
     *
     * <p><b>为什么广播里只能带 0</b>：delta / 全量广播是同一份包发给所有人，而每个人的
     * 答案不同（OP 与非 OP），带上任何一个值都必然对其中一部分人是错的。所以只有
     * 「单独发给某个玩家的全量快照」（登录进服）才带 1/2，服务端在那里按
     * {@code player.hasPermissions(2)} 算出真实结果。</p>
     *
     * <p>客户端不能自己算：Forge 1.20.1 只在开 LAN
     * （{@code IntegratedServer#publishServer} → {@code LocalPlayer.setPermissionLevel}）
     * 时才把 op 等级写进客户端玩家，纯单机与专用服务器客户端恒为 0。</p>
     */
    private final byte canManage;

    /** Full snapshot — login / reload. 广播口径，不带权限结论（0）。 */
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

    public static void encode(PacketEffectDisableSync pkt, FriendlyByteBuf buf) {
        buf.writeCollection(pkt.disabled, FriendlyByteBuf::writeUtf);
        buf.writeBoolean(pkt.changedId != null);
        if (pkt.changedId != null) {
            buf.writeUtf(pkt.changedId);
            buf.writeBoolean(pkt.changedTo);
        }
        buf.writeByte(pkt.canManage);
    }

    public static PacketEffectDisableSync decode(FriendlyByteBuf buf) {
        // 两个分支共同的前缀先读完，canManage 统一在末尾读一次：
        // 分两处写会漏掉一条分支，整个流从此错位。
        Set<String> disabled = buf.readCollection(HashSet::new, FriendlyByteBuf::readUtf);
        String changedId = null;
        boolean changedTo = false;
        if (buf.readBoolean()) {
            changedId = buf.readUtf();
            changedTo = buf.readBoolean();
        }
        return new PacketEffectDisableSync(disabled, changedId, changedTo, buf.readByte());
    }

    public static void handle(PacketEffectDisableSync pkt, Supplier<NetworkEvent.Context> ctx) {
        // S2C: never run on a server-bound receive — this handler writes the shared DISABLED
        // snapshot, which server-side gameplay blocking reads (registration direction already
        // blocks a reversed payload; this is the handler-level backstop).
        if (Network.discardIfNotClientBound(ctx.get(), "PacketEffectDisableSync")) {
            ctx.get().setPacketHandled(true);
            return;
        }
        // JeedEffectManager touches JEI classes, and JEI is a client-only dependency
        // (mods.toml side="CLIENT"). Gate it the way PacketOpenJei does so the server never
        // has a path that could resolve them.
        ctx.get().enqueueWork(() ->
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                    TestLogConfig.log("S2C effect sync received — disabled={}, changed={}, canManage={}",
                            pkt.disabled.size(), pkt.changedId, pkt.canManage);
                    // 0 = 广播，没带结论，保留上一次；1/2 是这份全量快照专门给「我」的判定。
                    if (pkt.canManage != 0) {
                        EffectStateButton.setCanManage(pkt.canManage == 2);
                    }
                    Set<String> union = JeedEffectConfig.applyServerSync(pkt.disabled);
                    for (String id : union) {
                        JeedEffectManager.refresh(id);
                    }

                    // JEED's own hidden_effects list is a per-client file; keep it in step so JEED
                    // stops registering the effect on its next restart (JEED reads it once at boot).
                    if (pkt.changedId != null) {
                        if (pkt.changedTo) JeedEffectConfig.addToJeedHiddenEffects(pkt.changedId);
                        else JeedEffectConfig.removeFromJeedHiddenEffects(pkt.changedId);
                    } else {
                        // 全量快照：不能只 addAll（只增不减 → A 服的条目会残留到 B 服并被写进
                        // 本地 jeed-client.toml）。syncJeedHiddenEffects 先撤销"上次我们注入、
                        // 这次快照里没有"的条目，再整体追加（0006）。
                        JeedEffectConfig.syncJeedHiddenEffects(pkt.disabled);
                    }
                }));
        ctx.get().setPacketHandled(true);
    }

    public Set<String> getDisabled() {
        return disabled;
    }
}
