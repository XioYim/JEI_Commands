package com.xioyim.jeicommands.gametest;

import com.xioyim.jeicommands.JeiBurnTimeConfig;
import com.xioyim.jeicommands.JeiCommandsMod;
import com.xioyim.jeicommands.JeiVisibilityConfig;
import com.xioyim.jeicommands.JeedEffectConfig;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配置侧的 GameTest：可见性规则、JEED 效果禁用、燃烧值覆盖。
 *
 * <p>这几处的判据全是「服务端读到的配置内容」，不需要 JEI runtime，因此可以在 gameTestServer
 * 里直接断言。之前只能靠人开客户端看界��，改一次配置就重测一次。</p>
 */
@GameTestHolder(JeiCommandsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public class JeiCommandsConfigGameTests {

    // ------------------------------------------------------------------ 可见性规则

    /**
     * P6-08：保存的规则必须能原样读回来。
     *
     * <p>服务端保存是「整目录重写 + 回读」（JeiVisibilityConfig.saveRules），回读不一致
     * 就意味着界面里看到的和游戏里生效的不是一回事。</p>
     */
    @GameTest(template = "empty", batch = "gtRulesRoundTrip")
    public static void visibilityRuleRoundTrip(GameTestHelper helper) {
        try {
            JeiVisibilityConfig.Condition cond =
                    new JeiVisibilityConfig.Condition("tag", "jei_gt_tag", ">=", 1);
            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    cond,
                    List.of("minecraft:apple", "minecraft:golden_apple"),
                    List.of("minecraft:stick"),
                    List.of("minecraft:fuel"),
                    true,
                    List.of("gt test line"));
            JeiVisibilityConfig.RuleView view = new JeiVisibilityConfig.RuleView("jei_gt_roundtrip", rule);

            List<JeiVisibilityConfig.RuleView> saved = JeiVisibilityConfig.saveRules(List.of(view));
            helper.assertTrue(saved.size() == 1, "expected 1 saved rule, got " + saved.size());

            // 回读：load() 之后规则必须还在，且字段一致
            JeiVisibilityConfig.load();
            List<JeiVisibilityConfig.RuleView> views = JeiVisibilityConfig.getDiskRuleViews();
            JeiVisibilityConfig.RuleView found = views.stream()
                    .filter(v -> v.name().equals("jei_gt_roundtrip"))
                    .findFirst()
                    .orElse(null);
            helper.assertTrue(found != null, "the saved rule is not on disk any more");
            helper.assertTrue("tag".equals(found.rule().condition().type()),
                    "condition type changed: " + found.rule().condition().type());
            helper.assertTrue("jei_gt_tag".equals(found.rule().condition().value()),
                    "condition value changed: " + found.rule().condition().value());
            helper.assertTrue(found.rule().items().contains("minecraft:apple"),
                    "items lost on round trip: " + found.rule().items());
            helper.assertTrue(found.rule().recipeIds().contains("minecraft:stick"),
                    "recipe_ids lost on round trip: " + found.rule().recipeIds());
            helper.assertTrue(found.rule().hideCategories().contains("minecraft:fuel"),
                    "hide_categories lost on round trip: " + found.rule().hideCategories());
            helper.assertTrue(found.rule().forceDelete(),
                    "force_delete lost on round trip");
            helper.assertTrue(found.rule().info().contains("gt test line"),
                    "info lines lost on round trip: " + found.rule().info());

            helper.succeed();
        } catch (IllegalArgumentException e) {
            helper.fail("saveRules rejected a valid rule: " + e.getMessage());
        }
    }

    /**
     * P6-08 续：保存后规则文件必须真的落在 jei_visibility/ 目录里。
     *
     * <p>内存里有、盘上没有 = 玩家重启就没了。这条断言直接看盘。</p>
     */
    @GameTest(template = "empty", batch = "gtRulesFileLanded")
    public static void visibilityRuleFileLanded(GameTestHelper helper) {
        try {
            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("scoreboard", "jei_gt_score", "<=", 7),
                    List.of("minecraft:bread"),
                    List.of(),
                    List.of(),
                    false,
                    List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_scoreboard", rule)));

            Path file = JeiVisibilityConfig.CONFIG_DIR.resolve("jei_gt_scoreboard.toml");
            helper.assertTrue(Files.isRegularFile(file),
                    "rule file was not written to disk: " + file);
            String toml = Files.readString(file);
            helper.assertTrue(toml.contains("scoreboard"), "condition type missing in the file");
            helper.assertTrue(toml.contains("jei_gt_score"), "condition value missing in the file");
            helper.assertTrue(toml.contains("minecraft:bread"), "items missing in the file");

            helper.succeed();
        } catch (IllegalArgumentException e) {
            helper.fail("saveRules rejected a valid rule: " + e.getMessage());
        } catch (IOException e) {
            helper.fail("could not read the rule file back: " + e);
        }
    }

    /**
     * P6-08 续：非法输入必须被拒绝，而不是被悄悄改掉。
     *
     * <p>规则名重名 / 类型非法 → 抛 IllegalArgumentException（回执「配置无效」）。
     * 这条防的是「保存包把用户的数据改了，用户还不知道」。</p>
     */
    @GameTest(template = "empty", batch = "gtRulesRejects")
    public static void visibilityRuleRejectsBadInput(GameTestHelper helper) {
        JeiVisibilityConfig.Rule good = new JeiVisibilityConfig.Rule(
                new JeiVisibilityConfig.Condition("tag", "jei_gt_dup", ">=", 1),
                List.of("minecraft:apple"), List.of(), List.of(), false, List.of());

        // ① 重名必须拒绝
        boolean dupRejected = false;
        try {
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_dup", good),
                    new JeiVisibilityConfig.RuleView("jei_gt_dup", good)));
        } catch (IllegalArgumentException e) {
            dupRejected = true;
        }
        helper.assertTrue(dupRejected, "duplicate rule names were accepted");

        // ② 空名必须拒绝
        boolean emptyRejected = false;
        try {
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("   ", good)));
        } catch (IllegalArgumentException e) {
            emptyRejected = true;
        }
        helper.assertTrue(emptyRejected, "an empty rule name was accepted");

        // ③ 非法条件类型必须拒绝
        boolean badTypeRejected = false;
        try {
            JeiVisibilityConfig.Rule bad = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("nonsense", "x", ">=", 1),
                    List.of(), List.of(), List.of(), false, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_badtype", bad)));
        } catch (IllegalArgumentException e) {
            badTypeRejected = true;
        }
        helper.assertTrue(badTypeRejected, "an unknown condition type was accepted");

        // ④ 空条件值必须拒绝
        boolean emptyValueRejected = false;
        try {
            JeiVisibilityConfig.Rule bad = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("tag", "", ">=", 1),
                    List.of(), List.of(), List.of(), false, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_emptyval", bad)));
        } catch (IllegalArgumentException e) {
            emptyValueRejected = true;
        }
        helper.assertTrue(emptyValueRejected, "an empty condition value was accepted");

        helper.succeed();
    }

    /**
     * P6-08 续：不允许一次保存把磁盘上的全部规则清空。
     *
     * <p>源码里的防误清空闸门：集合为空而磁盘仍有规则文件 → 拒绝。
     * 一次坏保存抹掉全部规则是这种配置界面的最坏结果。</p>
     */
    @GameTest(template = "empty", batch = "gtRulesRefusesWipe")
    public static void visibilityRuleRefusesTotalWipe(GameTestHelper helper) {
        try {
            // 先确保磁盘上有规则
            JeiVisibilityConfig.Rule rule = new JeiVisibilityConfig.Rule(
                    new JeiVisibilityConfig.Condition("tag", "jei_gt_keep", ">=", 1),
                    List.of("minecraft:apple"), List.of(), List.of(), false, List.of());
            JeiVisibilityConfig.saveRules(List.of(
                    new JeiVisibilityConfig.RuleView("jei_gt_keep", rule)));

            // 再试着保存空集合
            boolean rejected = false;
            try {
                JeiVisibilityConfig.saveRules(List.of());
            } catch (IllegalArgumentException e) {
                rejected = true;
            }
            helper.assertTrue(rejected, "an empty save wiped every rule on disk");

            // 规则必须还在
            JeiVisibilityConfig.load();
            boolean stillThere = JeiVisibilityConfig.getDiskRuleViews().stream()
                    .anyMatch(v -> v.name().equals("jei_gt_keep"));
            helper.assertTrue(stillThere, "the rule was deleted despite the rejection");

            helper.succeed();
        } catch (IllegalArgumentException e) {
            helper.fail("setup failed unexpectedly: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ JEED 效果禁用

    /**
     * JEED-11：禁用状态必须落盘，且服务端权威口径能读到。
     *
     * <p>isDisabledAuthority 只读本地权威集 LOCAL_DISABLED；isDisabled 读的是「生效集」
     * （有远端快照时以远端为准）。服务端玩法判定必须用前者。</p>
     */
    @GameTest(template = "empty")
    public static void disabledEffectPersists(GameTestHelper helper) {
        String effectId = "minecraft:speed";
        boolean wasDisabled = JeedEffectConfig.isDisabledAuthority(effectId);
        try {
            helper.assertTrue(JeedEffectConfig.setDisabled(effectId, true),
                    "setDisabled reported a disk write failure");
            helper.assertTrue(JeedEffectConfig.isDisabledAuthority(effectId),
                    "the authority set does not contain the disabled effect");
            helper.assertTrue(JeedEffectConfig.getDisabledSnapshot().contains(effectId),
                    "the server snapshot does not contain the disabled effect");

            // 落盘检查
            Path path = JeedEffectConfig.getDisabledPath();
            helper.assertTrue(Files.isRegularFile(path), "the disabled file was not written: " + path);
            String json = Files.readString(path);
            helper.assertTrue(json.contains(effectId),
                    "the disabled file does not mention the effect");

            // 恢复
            helper.assertTrue(JeedEffectConfig.setDisabled(effectId, false),
                    "restoring the effect reported a disk write failure");
            helper.assertTrue(!JeedEffectConfig.isDisabledAuthority(effectId),
                    "the effect is still in the authority set after a restore");

            helper.succeed();
        } catch (IOException e) {
            helper.fail("could not read the disabled file back: " + e);
        } finally {
            JeedEffectConfig.setDisabled(effectId, wasDisabled);
        }
    }

    /**
     * GH-16：远端快照不能污染服务端的权威集。
     *
     * <p>铁律：服务端玩法判定只认 LOCAL_DISABLED。客户端发来的 applyServerSync 只改
     * REMOTE_DISABLED（生效集），不能把远端的东西写进权威集 —— 否则专用服务器会按
     * 客户端镜像来判玩法。</p>
     */
    @GameTest(template = "empty")
    public static void remoteSyncDoesNotPolluteAuthority(GameTestHelper helper) {
        String remoteOnly = "minecraft:regeneration";
        String localOne = "minecraft:speed";
        boolean localWasDisabled = JeedEffectConfig.isDisabledAuthority(localOne);
        try {
            // 本地禁用一颗
            JeedEffectConfig.setDisabled(localOne, true);

            // 模拟收到远端快照：含一颗本地没禁用的
            JeedEffectConfig.applyServerSync(Set.of(localOne, remoteOnly));

            helper.assertTrue(!JeedEffectConfig.isDisabledAuthority(remoteOnly),
                    "a remote-only effect leaked into the server authority set");
            helper.assertTrue(JeedEffectConfig.isDisabledAuthority(localOne),
                    "the locally disabled effect fell out of the authority set");
            helper.assertTrue(JeedEffectConfig.getDisabledSnapshot().contains(localOne),
                    "the server snapshot lost the locally disabled effect");
            helper.assertTrue(!JeedEffectConfig.getDisabledSnapshot().contains(remoteOnly),
                    "the server snapshot contains a remote-only effect");

            helper.succeed();
        } finally {
            JeedEffectConfig.clearServerSync();
            JeedEffectConfig.setDisabled(localOne, localWasDisabled);
        }
    }

    // ------------------------------------------------------------------ 燃烧值覆盖

    /**
     * P1-F-GT：燃烧值覆盖必须真的作用到熔炉判定上。
     *
     * <p>和已有的 burnTimeOverrideFires 同源，但这里额外断言「只有被覆盖的那条变了」，
     * 防止 setBurnTimes 误伤整张表。</p>
     */
    @GameTest(template = "empty")
    public static void burnTimeOverrideApplies(GameTestHelper helper) {
        Map<String, Integer> original = JeiBurnTimeConfig.getBurnTimeSnapshot();
        try {
            JeiBurnTimeConfig.setBurnTimes(Map.of("minecraft:stick", 317, "minecraft:coal", 1600));

            helper.assertTrue(new ItemStack(Items.STICK).getBurnTime(RecipeType.SMELTING) == 317,
                    "the furnace fuel event did not apply the stick override");
            helper.assertTrue(JediBurnTimeConfigPresent(),
                    "the coal override is not readable");
            helper.assertTrue(JeiBurnTimeConfig.getBurnTime("minecraft:stick") != null
                            && JeiBurnTimeConfig.getBurnTime("minecraft:stick") == 317,
                    "getBurnTime does not report the override");
            helper.assertTrue(JeiBurnTimeConfig.getBurnTime("minecraft:gold_ingot") == null,
                    "an item that was never configured picked up a burn time");

            helper.succeed();
        } finally {
            JeiBurnTimeConfig.setBurnTimes(original);
        }
    }

    /** 熔炉判定对煤的取值（ItemStack#getBurnTime 的纯读断言，避免只测一个物品）。 */
    private static boolean JediBurnTimeConfigPresent() {
        return new ItemStack(Items.COAL).getBurnTime(RecipeType.SMELTING) == 1600;
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtRulesRoundTrip")
    public static void cleanup_gtRulesRoundTrip(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtRulesFileLanded")
    public static void cleanup_gtRulesFileLanded(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtRulesRejects")
    public static void cleanup_gtRulesRejects(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }

    @net.minecraft.gametest.framework.AfterBatch(batch = "gtRulesRefusesWipe")
    public static void cleanup_gtRulesRefusesWipe(net.minecraft.server.level.ServerLevel level) {
        GameTestCleanup.clearTestRules();
    }
}
