package com.xioyim.jeicommands;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * C2S：「药水效果」页的三态按钮请求把某个效果置为「彻底禁用」或恢复。
 *
 * <p><b>为什么不能纯客户端做</b>：{@code DISABLED}（拦 {@code MobEffectEvent.Applicable}，
 * 任何途径都拿不到该效果）是服务端权威数据，客户端私自改只会导致单机/多人不一致。
 * 所以橙 → 红、红 → 绿都走这里。</p>
 *
 * <p><b>绿 → 橙不走这里</b>：{@code HIDDEN} 本来就是客户端本地的 hide 文件
 * （{@code /jeedeffect hide} 的语义），服务端没有对应状态，来回一趟没有意义。</p>
 *
 * <p>服务端收到后先复查 {@code hasPermissions(2)}：按钮不画只是 UI 层的省事，
 * 真正的权限边界在这里。被拒时给玩家一句提示，不改任何数据。</p>
 *
 * <p><b>1.20.1 适配</b>：改用 Forge {@code SimpleChannel} + {@code FriendlyByteBuf}
 * 格式（与 {@link PacketGhostAction} 同构），不用 NeoForge 的 StreamCodec。</p>
 */
public class PacketEffectAdminAction {

    private final String effectId;
    private final boolean disabled;

    public PacketEffectAdminAction(String effectId, boolean disabled) {
        this.effectId = effectId;
        this.disabled = disabled;
    }

    public static void encode(PacketEffectAdminAction pkt, FriendlyByteBuf buf) {
        buf.writeUtf(pkt.effectId);
        buf.writeBoolean(pkt.disabled);
    }

    public static PacketEffectAdminAction decode(FriendlyByteBuf buf) {
        return new PacketEffectAdminAction(buf.readUtf(), buf.readBoolean());
    }

    public static void handle(PacketEffectAdminAction pkt, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer sender = ctx.get().getSender();
            if (sender == null) return;

            if (!sender.hasPermissions(2)) {
                sender.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                        "jei_commands.jeed_effect_page.state.no_permission"));
                JeiCommandsMod.LOGGER.warn("[JeedEffect] Rejected admin action from {} — no permission",
                        sender.getGameProfile().getName());
                return;
            }

            ResourceLocation key = ResourceLocation.tryParse(pkt.effectId);
            if (key == null || !net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.containsKey(key)) {
                JeiCommandsMod.LOGGER.warn("[JeedEffect] Ignored admin action for unknown effect {}",
                        pkt.effectId);
                return;
            }

            // 先落盘再广播：落盘失败时内存也没改，广播出去只会让全服显示一个磁盘上不存在的状态。
            if (!JeedEffectConfig.setDisabled(pkt.effectId, pkt.disabled)) {
                sender.sendSystemMessage(net.minecraft.network.chat.Component.translatable("jei_commands.config.ss.save_failed"));
                JeiCommandsMod.LOGGER.warn("[JeedEffect] Failed to persist {} {} via page button by {} — disk write failed",
                        pkt.disabled ? "disable" : "restore", pkt.effectId,
                        sender.getGameProfile().getName());
                return;
            }
            // 与 /jeedeffect remove|restore 完全同一条链路：写盘 + 带 delta 广播。
            Network.broadcastEffectSync(new PacketEffectDisableSync(
                    JeedEffectConfig.getDisabledSnapshot(), pkt.effectId, pkt.disabled));
            JeiCommandsMod.LOGGER.info("[JeedEffect] {} {} via page button by {}",
                    pkt.disabled ? "disabled" : "restored", pkt.effectId,
                    sender.getGameProfile().getName());
        });
        ctx.get().setPacketHandled(true);
    }
}
