package com.xioyim.jeicommands;

import net.minecraft.ChatFormatting;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Server-side enforcement for the per-rule "force_delete" option in config/jei_command/jei_visibility/.
 * Once per second, scans each connected survival/adventure player's inventory for items
 * belonging to a rule that has force_delete enabled and whose condition currently evaluates
 * to false, and deletes them on sight — they aren't meant to be held until the condition is
 * met. Creative-mode players are exempt so items can still be held for inspection (see the
 * creative tooltip feature).
 *
 * Runs server-side (integrated or dedicated) so it works authoritatively in multiplayer.
 */
@EventBusSubscriber(modid = JeiCommandsMod.MOD_ID)
public class ServerForceDeleteHandler {

    private static int counter = 0;

    /** Rules that already logged their first deletion — avoids spamming once per second. */
    private static final java.util.Set<String> warnedRules = new java.util.HashSet<>();

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        // 服务端玩法判定读盘上的权威规则（铁律 T13）：单机里 getRules() 可能是客户端旧快照。
        if (JeiVisibilityConfig.getDiskRules().stream().noneMatch(JeiVisibilityConfig.Rule::forceDelete)) return;
        if (++counter < 20) return;
        counter = 0;

        var server = event.getServer();

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isCreative()) continue;
            enforce(player);
        }
    }

    /**
     * 对一个玩家执行一次强制删除扫描。
     *
     * <p><b>创造模式豁免放在这里面，不只放在调用方</b>：豁免是这条规则的安全属性
     * （创造模式玩家要能拿着被禁物品检查界面），任何新增的调用点都必须自动继承它。
     * 只写在调用方的话，将来多一个调用点就等于多一条「创造模式物品被删」的 bug。</p>
     */
    private static void enforce(ServerPlayer player) {
        // 创造模式豁免：见方法注释。调用方也查一次，这里再查一次是双保险，
        // 代价只是一次字段读取，收益是这条语义永远绑在真正动背包的代码上。
        if (player.isCreative()) return;

        boolean removedAny = false;
        for (JeiVisibilityConfig.Rule rule : JeiVisibilityConfig.getDiskRules()) {
            if (!rule.forceDelete() || rule.items().isEmpty() || isActive(rule.condition(), player)) continue;
            boolean removed = purge(player.getInventory().items, rule.items())
                    | purge(player.getInventory().armor, rule.items())
                    | purge(player.getInventory().offhand, rule.items());
            if (removed) {
                removedAny = true;
                logFirstDelete(rule, player);
            }
        }

        if (removedAny) {
            player.displayClientMessage(
                    Component.translatable("jei_commands.force_delete.item_disabled").withStyle(ChatFormatting.RED), true);
            player.playNotifySound(SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 1.0f, 1.0f);
        }
    }

    private static boolean purge(NonNullList<ItemStack> slots, java.util.List<String> itemIds) {
        boolean removed = false;
        for (int i = 0; i < slots.size(); i++) {
            ItemStack stack = slots.get(i);
            if (stack.isEmpty()) continue;
            var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (id != null && itemIds.contains(id.toString())) {
                slots.set(i, ItemStack.EMPTY);
                removed = true;
            }
        }
        return removed;
    }

    private static void logFirstDelete(JeiVisibilityConfig.Rule rule, ServerPlayer player) {
        String key = rule.condition().type() + ":" + rule.condition().value() + ":" + rule.items();
        if (warnedRules.add(key)) {
            JeiCommandsMod.LOGGER.warn("[ForceDelete] First deletion — rule cond={}:{} items={} player={}."
                            + " If this was unexpected, check config/jei_command/jei_visibility/",
                    rule.condition().type(), rule.condition().value(), rule.items(),
                    player.getScoreboardName());
        }
    }

    private static boolean isActive(JeiVisibilityConfig.Condition cond, ServerPlayer player) {
        return switch (cond.type()) {
            case "tag" -> player.getTags().contains(cond.value());
            case "scoreboard" -> {
                Scoreboard scoreboard = player.getScoreboard();
                var objective = scoreboard.getObjective(cond.value());
                // Missing objective counts as score 0 (design decision 2026-09-08).
                int score = objective == null ? 0
                        : scoreboard.getOrCreatePlayerScore(player, objective).get();
                yield switch (cond.operator()) {
                    case ">=" -> score >= cond.score();
                    case ">"  -> score >  cond.score();
                    case "==" -> score == cond.score();
                    case "<"  -> score <  cond.score();
                    case "<=" -> score <= cond.score();
                    default   -> false;
                };
            }
            default -> false;
        };
    }
}
