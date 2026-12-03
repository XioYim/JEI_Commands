package com.xioyim.jeicommands.gametest;

import com.xioyim.jeicommands.JeiBurnTimeConfig;
import com.xioyim.jeicommands.JeedEffectConfig;
import com.xioyim.jeicommands.JeiVisibilityConfig;
import com.xioyim.jeicommands.RecipeGhostStore;
import com.xioyim.jeicommands.RecipeRemovalManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * GameTest 的全局状态清理。
 *
 * <p><b>为什么需要它</b>：GameTest 的同一 batch 内所有用例在<b>同一个 tick 里同时执行</b>
 * （{@code GameTestTicker.tick} 遍历 testInfos 逐个 tick），而可见性规则文件、鬼配方存储
 * 都是<b>全局单例状态</b>。不隔离的话，用例 A 刚写下的规则会被用例 B 读走，失败原因看起来
 * 像是功能坏了，其实是测试互相踩。</p>
 *
 * <p>本类用 {@code @AfterBatch} 在每个 batch 结束后把测试写下的东西擦干净，
 * 让下一个 batch 从干净状态开始。</p>
 */
final class GameTestCleanup {

    private GameTestCleanup() {}

    /** 测试期间写下的规则文件名（全部以 gt_ 前缀标记，清理时只删这些）。 */
    static final String RULE_PREFIX = "jei_gt_";

    /**
     * 删掉所有测试写下的规则文件，并刷新内存里的规则集。
     *
     * <p>只删带 {@link #RULE_PREFIX} 前缀的：玩家自己写的规则（不在测试环境里，但保险起见
     * 也不该被测试删掉）不能误伤。</p>
     */
    static void clearTestRules() {
        try {
            Path dir = JeiVisibilityConfig.CONFIG_DIR;
            if (Files.isDirectory(dir)) {
                List<Path> victims = new ArrayList<>();
                try (Stream<Path> stream = Files.list(dir)) {
                    stream.filter(p -> p.getFileName().toString().endsWith(".toml"))
                          .filter(p -> p.getFileName().toString().startsWith(RULE_PREFIX))
                          .forEach(victims::add);
                }
                for (Path p : victims) {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                        // 删不掉就留着：下一批的用例会看到多出来的规则，但不会误删玩家的东西
                    }
                }
            }
        } catch (Exception ignored) {
            // 清理失败不该让测试失败——它只是为了让下一批从干净状态开始
        }
        JeiVisibilityConfig.load();
    }

    /** 清掉鬼配方的内存状态与落盘文件，让下一批从零开始。 */
    static void clearGhostStore() {
        RecipeGhostStore.clear();
        RecipeRemovalManager.clearRestoreCache();
    }

    // ─── 服务端权威配置（会被权限差用例改动） ──────────────────────────────

    /** 测试前记下的文件原样内容（key = 路径；value = null 表示当时文件不存在）。 */
    private static final Map<Path, String> savedFiles = new LinkedHashMap<>();

    /** 记下一个会被测试改写的文件，跑完原样写回。 */
    static void snapshotFile(Path path) {
        if (savedFiles.containsKey(path)) return;
        try {
            savedFiles.put(path, Files.isRegularFile(path)
                    ? Files.readString(path, StandardCharsets.UTF_8)
                    : null);
        } catch (IOException e) {
            savedFiles.put(path, null);
        }
    }

    /**
     * 记下服务端权威配置的两个文件（JEED 禁用集 + 燃烧值）。
     *
     * <p>权限差用例会真的改这些文件（OP 的管理动作 / 配置保存都会落盘），
     * 跑完必须原样写回去——不然开发环境的 run 目录里就多出一条被禁用的效果、
     * 或者把玩家自己配的燃烧值覆盖掉，下次开服直接生效。</p>
     */
    static void snapshotAuthoritativeConfigs() {
        snapshotFile(JeedEffectConfig.getDisabledPath());
        snapshotFile(JeiBurnTimeConfig.CONFIG_PATH);
    }

    /** 把权威配置还原成 {@link #snapshotAuthoritativeConfigs()} 时的样子（文件 + 内存都还原）。 */
    static void restoreAuthoritativeConfigs() {
        for (Map.Entry<Path, String> entry : savedFiles.entrySet()) {
            try {
                if (entry.getValue() == null) {
                    Files.deleteIfExists(entry.getKey());
                } else {
                    Files.writeString(entry.getKey(), entry.getValue(), StandardCharsets.UTF_8);
                }
            } catch (IOException ignored) {
                // 清理失败不致命：最多让开发环境多留一条记录
            }
        }
        savedFiles.clear();
        // 内存也要回到原值（LOCAL_DISABLED / localBurnTimes 都是文件内容的镜像）
        JeedEffectConfig.load();
        JeiBurnTimeConfig.load();
    }

    /** 清掉测试目录里的崩溃报告 / 存档残留（只清理本工具自己产生的）。 */
    static void clearCorruptBackups() {
        // 损坏存储的备份文件（removed_recipes.json.corrupt-*）是测试故意造出来的，
        // 留着会让下一次运行的日志看起来像「又坏了一次」。
        try {
            var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            Path dir = server.getServerDirectory().resolve("config").resolve("jei_command");
            if (!Files.isDirectory(dir)) return;
            List<Path> victims = new ArrayList<>();
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(p -> p.getFileName().toString().startsWith("removed_recipes.json.corrupt-"))
                      .forEach(victims::add);
            }
            for (Path p : victims) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 同上：清理失败不致命
                }
            }
        } catch (Exception ignored) {
            // 同上
        }
    }
}
