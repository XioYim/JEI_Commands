package com.xioyim.jeicommands;

import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Server-side commands + login sync (runs on integrated and dedicated server, no Dist limit).
 *
 * <ul>
 *   <li>{@code /jeedeffect remove|restore} — authoritative gameplay block, permission level 2.
 *       {@code hide|show|list} stay client-side in ClientJeedEffectCommand.</li>
 *   <li>{@code /jeireload server} — reloads server-side configs, permission level 2, then
 *       re-pushes effect + fuel snapshots (tag/score follow within 1s via ServerTickHandler).</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = JeiCommandsMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class ServerCommandHandler {

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        var dispatcher = event.getDispatcher();

        dispatcher.register(Commands.literal("jeedeffect")
                .then(Commands.literal("remove")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("effect", ResourceLocationArgument.id())
                                .executes(ctx -> setDisabled(ctx, true))))
                .then(Commands.literal("restore")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("effect", ResourceLocationArgument.id())
                                .executes(ctx -> setDisabled(ctx, false)))));

        dispatcher.register(Commands.literal("jeireload")
                .then(Commands.literal("server")
                        .requires(src -> src.hasPermission(2))
                        .executes(ServerCommandHandler::reloadServer)));

        // Recipe removal: the snapshot has to be taken while the recipe still exists, so this is a
        // server command rather than a client-side toggle. The client button (F14) calls the same
        // two operations through a packet.
        dispatcher.register(Commands.literal("jeicrecipe")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("remove")
                        .then(Commands.argument("recipe", ResourceLocationArgument.id())
                                .executes(ctx -> changeRecipe(ctx, true))))
                .then(Commands.literal("restore")
                        .then(Commands.argument("recipe", ResourceLocationArgument.id())
                                .executes(ctx -> changeRecipe(ctx, false))))
                .then(Commands.literal("list")
                        .executes(ServerCommandHandler::listRemovedRecipes)));
    }

    private static int setDisabled(CommandContext<CommandSourceStack> ctx, boolean disabled) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "effect");
        if (!ForgeRegistries.MOB_EFFECTS.containsKey(id)) {
            ctx.getSource().sendFailure(Component.translatable("jei_commands.jeedeffect.not_found", id.toString()));
            return 0;
        }
        String effectId = id.toString();
        // 先落盘再广播：写盘失败就什么都不改（内存也未变），回执失败而不是谎报"已移除"。
        if (!JeedEffectConfig.setDisabled(effectId, disabled)) {
            JeiCommandsMod.LOGGER.warn("[JeedEffect] Failed to persist {} {} by {} — disk write failed",
                    disabled ? "disable" : "restore", effectId, ctx.getSource().getTextName());
            ctx.getSource().sendFailure(Component.translatable("jei_commands.config.ss.save_failed"));
            return 0;
        }
        // Carry the delta: clients mirror it into JEED's own client config and can't diff it
        // themselves (see PacketEffectDisableSync class comment).
        Network.broadcastEffectSync(new PacketEffectDisableSync(
                JeedEffectConfig.getDisabledSnapshot(), effectId, disabled));
        ctx.getSource().sendSuccess(
                () -> Component.translatable(
                                disabled ? "jei_commands.jeedeffect.removed" : "jei_commands.jeedeffect.restored",
                                effectId)
                        .append(undoButton((disabled ? "/jeedeffect restore " : "/jeedeffect remove ") + effectId)),
                true);
        JeiCommandsMod.LOGGER.info("[JeedEffect] {} {} by {}",
                disabled ? "disabled" : "restored", id,
                ctx.getSource().getTextName());
        return 1;
    }

    /**
     * "[撤销]" appended to remove/restore feedback — SUGGEST_COMMAND pre-fills the opposite
     * command so the operator only has to press Enter. Same shape as the client-side hide/show
     * button in ClientJeedEffectCommand; duplicated here because that class is client-only.
     */
    private static Component undoButton(String command) {
        return Component.literal(" ").append(Component.translatable("jei_commands.jeedeffect.undo").withStyle(style -> style
                .withColor(ChatFormatting.GOLD)
                .withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.translatable("jei_commands.jeedeffect.undo_hover")))));
    }

    public record ServerReloadResult(int ruleCount, int disabledEffectCount, int fuelCount) {}

    static ServerReloadResult performServerReload(net.minecraft.server.MinecraftServer server) {
        // Only the configs the server actually reads (visibility / fuel / jeed_effect). The
        // client-only ones (info_page / copy_id) have no server-side reader —
        // loading them here was dead work inherited from the old shared hand-written list.
        Configs.reloadServerSide();

        if (server != null) {
            Network.broadcastEffectSync(new PacketEffectDisableSync(JeedEffectConfig.getDisabledSnapshot()));
            Network.broadcastFuelSync(new PacketFuelSync(JeiBurnTimeConfig.getBurnTimeSnapshot()));
            // 可见性规则集也要重推一次：reload 可能改了盘上的规则，漏掉这一步会让客户端
            // 继续按旧快照藏/显物品。数据取盘上的权威规则（getDiskRuleViews），不取 getRules()。
            Network.broadcastVisibilitySync(new PacketVisibilitySync(
                    ServerConfigPayloads.visibilityToJson(JeiVisibilityConfig.getDiskRuleViews())));
            var objectives = ServerTickHandler.collectScoreObjectives();
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                Network.sendTagSyncToPlayer(player,
                        new PacketTagSync(player.getTags(), ServerTickHandler.collectScores(player, objectives)));
            }
        }
        // 服务端统计读权威快照（LOCAL_DISABLED），不是生效集——单机里生效集可能是客户端镜像。
        ServerReloadResult result = new ServerReloadResult(JeiVisibilityConfig.getDiskRuleViews().size(),
                JeedEffectConfig.getDisabledSnapshot().size(), JeiBurnTimeConfig.getBurnTimeCount());
        TestLogConfig.log("server reload done — rules={}, disabledEffects={}, burnTimes={}",
                result.ruleCount(), result.disabledEffectCount(), result.fuelCount());
        return result;
    }

    private static int reloadServer(CommandContext<CommandSourceStack> ctx) {
        ServerReloadResult result = performServerReload(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(
                () -> Component.translatable("jei_commands.reload.server_done",
                        result.ruleCount(), result.disabledEffectCount(), result.fuelCount()),
                true);
        JeiCommandsMod.LOGGER.info("[JeiCommands] Server configs reloaded by {}",
                ctx.getSource().getTextName());
        return 1;
    }

    private static int changeRecipe(CommandContext<CommandSourceStack> ctx, boolean remove) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "recipe");
        var server = ctx.getSource().getServer();

        RecipeRemovalManager.Result result = remove
                ? RecipeRemovalManager.remove(server, id)
                : RecipeRemovalManager.restore(server, id);

        switch (result) {
            case OK -> {
                // Deliberately not reloading KubeJS here: a reload restarts the datapack and can
                // kick players. The script is written; the removal lands on the next reload.
                ctx.getSource().sendSuccess(
                        () -> Component.translatable(
                                        remove ? "jei_commands.jeicrecipe.removed"
                                                : "jei_commands.jeicrecipe.restored",
                                        id.toString())
                                .append(Component.translatable("jei_commands.jeicrecipe.reload_hint")),
                        true);
                return 1;
            }
            case NOT_FOUND -> {
                ctx.getSource().sendFailure(
                        Component.translatable("jei_commands.jeicrecipe.not_found", id.toString()));
                return 0;
            }
            case ALREADY_REMOVED -> {
                ctx.getSource().sendFailure(
                        Component.translatable("jei_commands.jeicrecipe.already_removed", id.toString()));
                return 0;
            }
            case NOT_REMOVED -> {
                ctx.getSource().sendFailure(
                        Component.translatable("jei_commands.jeicrecipe.not_removed", id.toString()));
                return 0;
            }
            case STORE_FAILED -> {
                // 存储没写成功 → 脚本也没改，内存改动已回滚。不能谎报成功。
                ctx.getSource().sendFailure(Component.translatable("jei_commands.config.ss.save_failed"));
                return 0;
            }
            default -> {
                return 0;
            }
        }
    }

    private static int listRemovedRecipes(CommandContext<CommandSourceStack> ctx) {
        var ghosts = RecipeGhostStore.all();
        if (ghosts.isEmpty()) {
            ctx.getSource().sendSuccess(
                    () -> Component.translatable("jei_commands.jeicrecipe.list_empty"), false);
            return 0;
        }
        ctx.getSource().sendSuccess(
                () -> Component.translatable("jei_commands.jeicrecipe.list_header", ghosts.size()), false);
        for (RecipeGhostStore.Ghost ghost : ghosts) {
            ctx.getSource().sendSuccess(
                    () -> Component.literal(" - " + ghost.recipeId() + " (" + ghost.typeId() + ")"), false);
        }
        return ghosts.size();
    }

    /** Reads the store before any player joins, and re-derives the script from it. */
    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        var server = event.getServer();
        RecipeGhostStore.LoadResult load = RecipeGhostStore.load(server);
        // The undo cache is per session and per boot: a body remembered before a restart would
        // describe a datapack that no longer exists.
        RecipeRemovalManager.clearRestoreCache();
        // Rewrite only when the store is trustworthy: the store is authoritative, so a hand-edited
        // or half-written script gets corrected on boot — but a CORRUPT store reads as "empty",
        // and writeScript() deletes the script in that case (JEIC-BUG-0008). Never rewrite then.
        switch (load) {
            case OK, MISSING -> RecipeRemovalManager.writeScript(server);
            case CORRUPT -> {
                TestLogConfig.log("ghost recipe store CORRUPT — KubeJS script rewrite skipped, keeping {}",
                        RecipeRemovalManager.scriptPath(server));
                JeiCommandsMod.LOGGER.warn("[GhostRecipe] 存储损坏，本次跳过脚本重写（{} 保持不动）；"
                        + "修复或删除 config/jei_command/removed_recipes.json 后重启即可恢复自动重写",
                        RecipeRemovalManager.scriptPath(server));
            }
        }
        TestLogConfig.log("ghost recipe store loaded — {} removed recipe(s), load={}",
                RecipeGhostStore.size(), load);
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        // 登录快照是「单独发给这个人」的，所以带他的真实权限（广播不能带，见 PacketEffectDisableSync）。
        Network.sendEffectSyncToPlayer(player, JeedEffectConfig.getDisabledSnapshot());
        Network.sendFuelSyncToPlayer(player,
                new PacketFuelSync(JeiBurnTimeConfig.getBurnTimeSnapshot()));
        // 服务端读盘上的规则（getDiskRuleViews），别读 getRuleViews——单机会拿到客户端的旧快照（e50）
        Network.sendVisibilitySyncToPlayer(player,
                new PacketVisibilitySync(ServerConfigPayloads.visibilityToJson(JeiVisibilityConfig.getDiskRuleViews())));
        Network.sendGhostSyncToPlayer(player,
                PacketGhostSync.of(RecipeGhostStore.all(), RecipeRemovalManager.canManage(player)));
        Network.sendTagSyncToPlayer(player, new PacketTagSync(player.getTags(),
                ServerTickHandler.collectScores(player, ServerTickHandler.collectScoreObjectives())));
        TestLogConfig.log("login snapshot sent — player={}, rules={}, disabledEffects={}, burnTimes={}",
                player.getGameProfile().getName(), JeiVisibilityConfig.getDiskRuleViews().size(),
                JeedEffectConfig.getDisabledSnapshot().size(), JeiBurnTimeConfig.getBurnTimeCount());
    }
}
