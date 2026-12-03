package com.xioyim.jeicommands;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import static net.minecraft.commands.Commands.literal;

@Mod.EventBusSubscriber(
        modid = JeiCommandsMod.MOD_ID,
        bus   = Mod.EventBusSubscriber.Bus.FORGE,
        value = Dist.CLIENT)
public class JeiVisibilityCommand {

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        var dispatcher = event.getDispatcher();

        dispatcher.register(
                literal("jeivis")
                        .then(literal("status")
                                .executes(ctx -> {
                                    var player = Minecraft.getInstance().player;
                                    for (Component line : JeiVisibilityManager.getStatusLines(player)) {
                                        if (player != null) {
                                            player.sendSystemMessage(line);
                                        }
                                    }
                                    return 1;
                                })));

        dispatcher.register(
                literal("jeireload")
                        .executes(ctx -> {
                            reloadAndSync();
                            return 1;
                        })
                        .then(literal("silent")
                                .executes(ctx -> {
                                    applyLocalReload();
                                    return 1;
                                })));
    }

    private static final int ACK_TIMEOUT_TICKS = 40;
    private static boolean pendingAck = false;
    private static int pendingTicks = 0;
    private static MutableComponent pendingClientSummary = null;

    private static boolean applyLocalReload() {
        // Client reloads everything — the client reads all configs, including local copies of
        // the server-authoritative files (see Configs). Visibility gets loaded once more inside
        // JeiVisibilityManager.reload() below — a known, harmless double read.
        Configs.loadAll();
        // 文案覆盖是独立文件（config/jei_commands_desc_overrides.json），不在 Configs 的清单里；
        // 原本只在客户端启动时读一次，HD 或外部改文件后 /jeireload silent 看不到新文案。
        DescOverrideStore.init();

        var runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) return false;

        JeiVisibilityManager.reload();
        JeiFuelOverrideManager.apply(runtime);
        JeiFuelHideManager.apply(runtime);
        JeiInfoHideManager.apply(runtime);
        JeedEffectManager.apply(runtime);
        // proxy 是客户端显示层开关：Configs.loadAll() 只改了内存值，页签的 hide/unhide
        // 必须显式重算，否则手改 jei_jeed_page.toml 或 /jeireload silent 后仍停在旧页签。
        ClientJeedPage.apply(runtime);
        warnIfRestartNeeded();
        return true;
    }

    /**
     * support_index / remove_registered 只在 JEI 建索引 / collect 时读，这里 reload 只重载配置
     * 并重新 apply，不会重建索引 —— 值变了就得明确告诉玩家"要重启"，否则改了等于没改。
     *
     * <p>文案用纯文本（不走 lang）：这是给操作者的即时诊断，不值得为它新增翻译键。
     */
    private static void warnIfRestartNeeded() {
        String hint = ArcaneAnvilPageConfig.restartHint();
        if (hint == null) hint = AnvilPageConfig.restartHint();
        if (hint == null) return;
        JeiCommandsMod.LOGGER.info("[ArcaneAnvilPage] {}", hint);
        var player = Minecraft.getInstance().player;
        if (player != null) {
            // Component.literal 不解析 § 颜色码，颜色必须走 style —— 字符串里带 § 会原样显示。
            player.sendSystemMessage(Component.literal(hint).withStyle(ChatFormatting.YELLOW));
        }
    }

    private static void reloadAndSync() {
        boolean ok = applyLocalReload();
        var player = Minecraft.getInstance().player;
        if (!ok) {
            if (player != null) {
                player.sendSystemMessage(Component.translatable("jei_commands.common.jei_not_loaded")
                        .withStyle(ChatFormatting.RED));
            }
            return;
        }
        if (player == null) return;
        // Confirmation is deferred: sent once, either on the server's ack or after the timeout.
        pendingClientSummary = buildSummaryLine();
        pendingAck = true;
        pendingTicks = 0;
        Network.sendReloadRequestToServer();
    }

    static void tickPendingReloadAck() {
        if (!pendingAck) return;
        if (++pendingTicks < ACK_TIMEOUT_TICKS) return;
        pendingAck = false;
        var player = Minecraft.getInstance().player;
        if (player != null && pendingClientSummary != null) {
            player.sendSystemMessage(pendingClientSummary.copy()
                    .append(Component.literal("\n"))
                    .append(Component.translatable("jei_commands.reload.note").withStyle(ChatFormatting.GRAY)));
        }
        pendingClientSummary = null;
    }

    static void onServerReloadAck(int ruleCount, int disabledEffectCount, int fuelCount) {
        if (!pendingAck) return;
        pendingAck = false;
        var player = Minecraft.getInstance().player;
        if (player == null) { pendingClientSummary = null; return; }
        var summary = pendingClientSummary != null ? pendingClientSummary : buildSummaryLine();
        player.sendSystemMessage(summary.copy()
                .append(Component.literal("\n"))
                .append(Component.translatable("jei_commands.reload.server_synced", ruleCount, disabledEffectCount, fuelCount)
                        .withStyle(ChatFormatting.YELLOW))
                .append(Component.literal("\n"))
                .append(Component.translatable("jei_commands.reload.note").withStyle(ChatFormatting.GRAY)));
        pendingClientSummary = null;
    }

    private static MutableComponent buildSummaryLine() {
        MutableComponent counts = Component.translatable("jei_commands.reload.counts",
                        JeiVisibilityManager.getRuleCount(),
                        JeiVisibilityManager.getHiddenItemCount(),
                        JeiVisibilityManager.getHiddenRecipeCount())
                .withStyle(ChatFormatting.YELLOW)
                .withStyle(style -> style.withHoverEvent(
                        new HoverEvent(HoverEvent.Action.SHOW_TEXT, buildDetails())));

        return Component.empty()
                .append(Component.literal("[JEIC] ").withStyle(ChatFormatting.AQUA))
                .append(Component.translatable("jei_commands.reload.done").withStyle(ChatFormatting.GREEN))
                .append(Component.literal(" — ").withStyle(ChatFormatting.DARK_GRAY))
                .append(counts);
    }

    private static Component buildDetails() {
        return Component.empty()
                .append(Component.translatable("jei_commands.fuel_hide.reload_done",
                        JeiFuelHideManager.getHiddenCount()).withStyle(ChatFormatting.GRAY))
                .append(Component.literal("\n"))
                .append(Component.translatable("jei_commands.info_hide.reload_done",
                        JeiInfoHideManager.getHiddenCount()).withStyle(ChatFormatting.GRAY))
                .append(Component.literal("\n"))
                .append(Component.translatable("jei_commands.burn_time.reload_done",
                        JeiBurnTimeConfig.getBurnTimeCount()).withStyle(ChatFormatting.GRAY));
    }
}
