package com.xioyim.jeicommands.gametest;

import com.xioyim.jeicommands.JeiCommandsMod;
import com.xioyim.jeicommands.JeiVisibilityConfig;
import com.xioyim.jeicommands.ServerCommandHandler;
import com.xioyim.jeicommands.ServerForceDeleteHandler;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.lang.reflect.Method;
import java.util.List;

/**
 * 服务端权威行为的 GameTest：强制删除 + 重载回执。
 *
 * <p>这两处都是纯服务端逻辑，但以前只能靠人在世界里拿物品看有没有被删——
 * 「每秒扫一次背包、条件为假时删掉」这条链路一旦断了，人测要盯很久才发现。</p>
 */
@GameTestHolder(JeiCommandsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public class JeiCommandsServerAuthorityGameTests {

    /**
     * 强制删除：条件为假时，玩家背包里的规则物品必须被服务端删掉。
     *
     * <p>用一个玩家永远不会有的 tag 当条件 —— 这样条件恒为假，物品必须被删。
     * 断言的是「物品消失」这个可观测结果，而不是去调私有的 isActive。</p>
     */
    @GameTest(template = "empty", batch = "gtForceDeleteFalse")
    public static void forceDeleteRemovesItemWhenConditionFalse(GameTestHelper helper) {
        try {
            // 一条条件恒假的规则：tag 不可能存在
            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("tag", "jei_gt_tag_never_present", ">=", 1),
                    List.of("minecraft:diamond"),
                    List.of(), List.of(), true, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_forcedelete", rule)));

            ServerPlayer player = GameTestPlayer.create(helper.getLevel(), false);
            player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));

            helper.assertTrue(!player.getInventory().getItem(0).isEmpty(),
                    "setup: the diamond was not placed in the inventory");

            // 触发一次强制删除扫描（ServerForceDeleteHandler.enforce 每 20 tick 跑一次）
            enforceNow(player);

            helper.assertTrue(player.getInventory().getItem(0).isEmpty(),
                    "the diamond survived a force_delete rule whose condition is false");            helper.succeed();
        } catch (RuntimeException e) {
            helper.fail("force delete scenario failed: " + e);
        }
    }

    /**
     * 强制删除的反向：条件为真时，物品必须留着。
     *
     * <p>这条防的是「条件判断写反了 → 物品被无条件删除」。用玩家真有的 tag
     * （mock 玩家的 tag 集合可以自己加）。</p>
     */
    @GameTest(template = "empty", batch = "gtForceDeleteTrue")
    public static void forceDeleteKeepsItemWhenConditionTrue(GameTestHelper helper) {
        try {
            ServerPlayer player = GameTestPlayer.create(helper.getLevel(), false);
            player.addTag("jei_gt_tag_present");

            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("tag", "jei_gt_tag_present", ">=", 1),
                    List.of("minecraft:emerald"),
                    List.of(), List.of(), true, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_forcedelete_keep", rule)));

            player.getInventory().setItem(0, new ItemStack(Items.EMERALD));

            enforceNow(player);

            helper.assertTrue(!player.getInventory().getItem(0).isEmpty(),
                    "the emerald was deleted even though the rule's condition was true");

            helper.succeed();
        } catch (RuntimeException e) {
            helper.fail("force delete scenario failed: " + e);
        }
    }

    /**
     * 强制删除：创造模式玩家豁免。
     *
     * <p>创造模式豁免是给策划检查用的（源码 ServerForceDeleteHandler 注释）。
     * mock 玩家的 isCreative() 被覆写成 true，正好用来测这条。</p>
     */
    @GameTest(template = "empty", batch = "gtForceDeleteCreative")
    public static void forceDeleteExemptsCreativePlayer(GameTestHelper helper) {
        try {
            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("tag", "jei_gt_tag_never_present", ">=", 1),
                    List.of("minecraft:netherite_ingot"),
                    List.of(), List.of(), true, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_forcedelete_creative", rule)));

            ServerPlayer player = GameTestPlayer.create(helper.getLevel(), true);
            helper.assertTrue(player.isCreative(), "setup: the test player should be in creative mode");
            player.getInventory().setItem(0, new ItemStack(Items.NETHERITE_INGOT));

            enforceNow(player);

            helper.assertTrue(!player.getInventory().getItem(0).isEmpty(),
                    "a creative-mode player was force-deleted from");

            helper.succeed();
        } catch (RuntimeException e) {
            helper.fail("force delete scenario failed: " + e);
        }
    }

    /**
     * P6-07：/jeireload server 的回执必须带三个计数，且计数与实际配置一致。
     *
     * <p>回执是玩家唯一能看到「reload 到底读到了什么」的地方。计数错了玩家会以为
     * 自己的配置没生效。</p>
     */
    @GameTest(template = "empty", batch = "gtReloadCounts")
    public static void serverReloadReportsCounts(GameTestHelper helper) {
        try {
            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("tag", "jei_gt_reload", ">=", 1),
                    List.of("minecraft:apple"), List.of(), List.of(), false, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_reload", rule)));

            ServerCommandHandler.ServerReloadResult result =
                    performServerReload(helper.getLevel().getServer());

            helper.assertTrue(result.ruleCount() >= 1,
                    "the reload reported " + result.ruleCount() + " rules, expected at least 1");
            helper.assertTrue(result.disabledEffectCount() >= 0,
                    "the reload reported a negative disabled-effect count");
            helper.assertTrue(result.fuelCount() >= 0,
                    "the reload reported a negative fuel count");

            // 计数必须和盘上的权威规则数一致
            int diskRules = JeiVisibilityConfig.getDiskRuleViews().size();
            helper.assertTrue(result.ruleCount() == diskRules,
                    "the reload reported " + result.ruleCount() + " rules but disk has " + diskRules);

            helper.succeed();
        } catch (RuntimeException e) {
            helper.fail("server reload scenario failed: " + e);
        }
    }

    /**
     * P6-07 续：重载之后刚保存的规则必须仍在生效集里。
     *
     * <p>这条防的是「reload 读到旧快照」——服务端读盘上权威规则，客户端读服务端快照，
     * 两边错位就会出现「我改了配置但游戏里没变」。</p>
     */
    @GameTest(template = "empty", batch = "gtReloadPickup")
    public static void serverReloadPicksUpNewRules(GameTestHelper helper) {
        try {
            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("tag", "jei_gt_reload_pickup", ">=", 1),
                    List.of("minecraft:golden_carrot"), List.of(), List.of(), false, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_reload_pickup", rule)));

            performServerReload(helper.getLevel().getServer());

            boolean found = JeiVisibilityConfig.getDiskRules().stream()                    .anyMatch(r -> r.items().contains("minecraft:golden_carrot"));
            helper.assertTrue(found,
                    "the rule saved before the reload is not in the effective rule set");

            helper.succeed();
        } catch (RuntimeException e) {
            helper.fail("server reload scenario failed: " + e);
        }
    }

    /**
     * 触发一次强制删除扫描。
     *
     * <p>{@code ServerForceDeleteHandler.enforce} 是 private ——生产代码不该为了测试开洞。
     * 这里走反射调它，测的仍然是生产路径本身（同一份判定逻辑、同一份物品清理代码）。</p>
     */
    private static void enforceNow(ServerPlayer player) {
        try {
            Method m = ServerForceDeleteHandler.class.getDeclaredMethod("enforce", ServerPlayer.class);
            m.setAccessible(true);
            m.invoke(null, player);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not invoke ServerForceDeleteHandler.enforce: " + e, e);
        }
    }

    /**
     * 触发一次服务端重载。
     *
     * <p>{@code ServerCommandHandler.performServerReload} 是包私有（{@code com.xioyim.jeicommands}），
     * 测试类在 {@code .gametest} 子包里，跨包拿不到。反射调用，测的是同一条路径。</p>
     */
    private static ServerCommandHandler.ServerReloadResult performServerReload(
            net.minecraft.server.MinecraftServer server) {
        try {
            Method m = ServerCommandHandler.class.getDeclaredMethod("performServerReload",
                    net.minecraft.server.MinecraftServer.class);
            m.setAccessible(true);
            return (ServerCommandHandler.ServerReloadResult) m.invoke(null, server);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not invoke ServerCommandHandler.performServerReload: " + e, e);
        }
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtForceDeleteFalse")
    public static void cleanup_gtForceDeleteFalse(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtForceDeleteTrue")
    public static void cleanup_gtForceDeleteTrue(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtForceDeleteCreative")
    public static void cleanup_gtForceDeleteCreative(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtReloadCounts")
    public static void cleanup_gtReloadCounts(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtReloadPickup")
    public static void cleanup_gtReloadPickup(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }
}
