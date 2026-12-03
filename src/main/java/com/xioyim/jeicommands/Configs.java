package com.xioyim.jeicommands;

import java.util.List;

/**
 * 配置注册表 —— 全部配置类在这一份清单里登记一次（id / 哪些端会读 / 加载方法）。
 * mod init 与两条 {@code /jeireload} 路径都从这里出发，不再各写各的手写清单
 * （旧写法三份清单曾漂移：服务端 reload 里白白加载了 3 个只有客户端读的配置）。
 *
 * <ul>
 *   <li>{@link Sides#BOTH_SIDES} —— 服务端也会读：可见性规则（服务端 force_delete / tick）、
 *       燃料（服务端权威燃烧时间 + 快照广播）、JEED 效果状态（服务端玩法拦截 + 快照广播）。</li>
 *   <li>{@link Sides#CLIENT_ONLY} —— 只有客户端读（JEI 显示与纯客户端交互）。</li>
 * </ul>
 *
 * <p><b>客户端 reload 加载全部</b>：客户端会读所有配置，含服务端权威文件的本地副本
 * （燃烧时间在收到快照前、JEED 禁用表在同步前都用本地文件兜底）。
 * <b>服务端 reload 只加载 {@code BOTH_SIDES}</b>：其余的在服务端没有任何读取方
 * （2026-10-06 Phase 1 逐类核过：copy_id / info_page 的读取方全在客户端）。
 */
public final class Configs {

    public enum Sides { CLIENT_ONLY, BOTH_SIDES }

    /**
     * 一条配置：id 供日志 / 界面用；loader 就是该配置类的静态 load()；
     * entries 是给 {@code /jeic} 界面的可编辑项（空表 = 该组暂不在界面列出，逐批迁移）。
     */
    public record Def(String id, Sides sides, Runnable loader, List<ConfigEntry<?>> entries) {}

    /**
     * 信息页一组的加载器（jei_info/*.json + jei_info_hide.toml + jeic_info_state.json）。
     * 抽成字段是因为它有三个调用点：DEFS 登记、{@link #loadInfoPage()}（外部改文件的失效通道）、
     * 界面进组。这三份是 HD 契约，HD 的「导出 / 移除固定配置」直接改磁盘、不经过本 mod，
     * 只靠 mod init 读一次内存 = 外部改动要重启游戏才生效（2026-10-19 日志【JEIC1.20.1-0001】修）。
     */
    private static final Runnable INFO_PAGE_LOADER = () -> {
        JeiCustomInfoConfig.load();
        JeiInfoHideConfig.load();
        JeiInfoStateConfig.load();
    };

    private static final List<Def> DEFS = List.of(
            new Def("visibility",  Sides.BOTH_SIDES,  JeiVisibilityConfig::load, List.of()),
            new Def("burn_time",   Sides.BOTH_SIDES,  JeiBurnTimeConfig::load, List.of()),
            // 燃料管理：一张表管两处——服务端权威燃烧值（jei_burn_times.toml，走三包）
            // 与客户端隐藏名单 + 阈值（jei_fuel_hide.toml）；界面见 ConfigScreen.buildFuelManager
            new Def("fuel_hide",  Sides.CLIENT_ONLY, JeiFuelHideConfig::load, List.of()),
            // 信息页：jei_info/*.json（说明文本）+ jei_info_hide.toml（隐藏名单）合成一个页签，
            // 两处都写才叫「覆盖」原信息页（见 JeiInfoHideManager）；列表界面见 ConfigScreen.buildCiEditor
            new Def("info_page",   Sides.CLIENT_ONLY, INFO_PAGE_LOADER, List.of(
                    ConfigEntry.entryList("info_page.entries", JeiCustomInfoConfig::getOwnEntries, JeiCustomInfoConfig::setOwnEntries))),
            // 测试日志开关：单独登记为 BOTH_SIDES，让专服 /jeireload server 也能重读；
            // 界面入口复用 tools 页，不额外占页签
            new Def("test_log",    Sides.BOTH_SIDES,  TestLogConfig::load, List.of()),
            new Def("tools",       Sides.CLIENT_ONLY, () -> {
                    CopyIdConfig.load();
                    ArcaneAnvilPageConfig.load();
                    AnvilPageConfig.load();
                    JeedPageConfig.load();
                }, List.of(
                    ConfigEntry.bool("copy_id.enabled", CopyIdConfig::isEnabled, CopyIdConfig::setEnabled),
                    ConfigEntry.bool("test_log.enabled", TestLogConfig::isEnabled, TestLogConfig::setEnabled),
                    ConfigEntry.bool("anvil_page.proxy",
                            AnvilPageConfig::isProxy, AnvilPageConfig::setProxy),
                    ConfigEntry.bool("arcane_anvil_page.proxy",
                            ArcaneAnvilPageConfig::isProxy, ArcaneAnvilPageConfig::setProxy),
                    ConfigEntry.bool("jeed_page.proxy",
                            JeedPageConfig::isProxy, JeedPageConfig::setProxy))),
            // jeed_effect 无本地条目：进组即向服务端请求禁用集（G2 三包），行内切换未禁用/已禁用，
            // 保存提交禁用集；隐藏（jeed_effect_hide.json）仍由命令维护，UI 不再暴露
            new Def("jeed_effect", Sides.BOTH_SIDES,  JeedEffectConfig::load, List.of()),
            new Def("tooltip_blacklist", Sides.CLIENT_ONLY, TooltipBlacklistConfig::load, List.of(
                    ConfigEntry.stringMap("tooltip_blacklist.entries", TooltipBlacklistConfig::all, TooltipBlacklistConfig::setAll)))
    );

    private Configs() {}

    /** 全部登记项 —— {@code /jeic} 界面遍历用（只列 entries 非空的组）。 */
    public static List<Def> all() {
        return DEFS;
    }

    /** 全部加载一次 —— mod init 用；客户端 {@code /jeireload} 也用（客户端读所有配置，见类注释）。 */
    public static void loadAll() {
        for (Def d : DEFS) d.loader().run();
    }

    /**
     * 只重读信息页一组 —— 给「磁盘被本 mod 之外的人改了」补失效通道（客户端）：
     * ① {@code JeiCommandsPlugin.registerRecipes} 每次 JEI 重建配方库（进世界 / 重载配方）前调，
     *    保证注册进 JEI 的自定义说明与 hide 名单是磁盘当前值（HD「移除固定配置」后重进世界即生效，
     *    不必重启游戏）；② {@code ConfigScreen} 进「信息页管理」组时调，界面不再显示被外部删掉的条目。
     * 不改动 mod init 与 {@code /jeireload} 的既有语义（T14）。
     */
    public static void loadInfoPage() {
        INFO_PAGE_LOADER.run();
    }

    /** 只加载服务端会读的 —— 服务端 {@code /jeireload server} 用。 */
    public static void reloadServerSide() {
        for (Def d : DEFS) {
            if (d.sides() == Sides.BOTH_SIDES) d.loader().run();
        }
    }
}
