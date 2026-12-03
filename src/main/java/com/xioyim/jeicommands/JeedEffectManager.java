package com.xioyim.jeicommands;

import mezz.jei.api.ingredients.IIngredientType;
import net.minecraft.core.registries.BuiltInRegistries;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffectInstance;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Applies {@link JeedEffectConfig}'s "hidden"/"disabled" effect sets to JEI's ingredient list
 * at runtime — removes/re-adds {@code MobEffectInstance} entries via
 * {@code IIngredientManager.removeIngredientsAtRuntime}/{@code addIngredientsAtRuntime}. Does
 * not require JEED as a dependency: the ingredient type is looked up generically via
 * {@code getIngredientTypeChecked(MobEffectInstance.class)}, same technique already used by
 * {@link ClientCommandHelper#execute} for {@code /jeiiteme}.
 */
public class JeedEffectManager {

    @Nullable
    private static IJeiRuntime cachedRuntime;

    /** Re-applies every persisted hidden/disabled effect. Safe to call repeatedly. */
    public static void apply(IJeiRuntime rt) {
        cachedRuntime = rt;

        Optional<IIngredientType<MobEffectInstance>> typeOpt =
                rt.getIngredientManager().getIngredientTypeChecked(MobEffectInstance.class);
        if (typeOpt.isEmpty()) return; // JEED (or another mod registering this type) isn't installed

        List<MobEffectInstance> toHide = new ArrayList<>();
        for (String id : allHiddenOrDisabled()) {
            ResourceLocation key = ResourceLocation.tryParse(id);
            if (key != null) BuiltInRegistries.MOB_EFFECT.getHolder(key)
                    .ifPresent(effect -> toHide.add(new MobEffectInstance(effect)));
        }
        if (!toHide.isEmpty()) {
            rt.getIngredientManager().removeIngredientsAtRuntime(typeOpt.get(), toHide);
            JeiCommandsMod.LOGGER.info("[JeedEffect] Hid {} effect(s) from JEI", toHide.size());
        }
    }

    public static void clear() {
        cachedRuntime = null;
    }

    /**
     * Re-derives the final hide/show state for one effect from {@link JeedEffectConfig} (after
     * a hide/show/remove/restore command already updated it) and applies it to JEI. Always
     * reads the combined "should this be hidden" state rather than assuming — remove/restore
     * only touch the disabled set, so if the effect is separately hidden too it must stay hidden.
     */
    public static void refresh(String effectId) {
        IJeiRuntime rt = cachedRuntime;
        if (rt == null) return;

        Optional<IIngredientType<MobEffectInstance>> typeOpt =
                rt.getIngredientManager().getIngredientTypeChecked(MobEffectInstance.class);
        if (typeOpt.isEmpty()) return;

        if (!applySingle(rt, typeOpt.get(), effectId)) return;

        // 可见效果集变了 → 药水效果列表页的分页要重切，否则被隐藏的那条还挂在旧页上。
        ClientJeedPage.rebuild();
    }

    /**
     * 批量刷新：逐条把效果加回 / 移出 JEI 摄取物表（这一部分必须按条做），但整页重建只在最后
     * 做一次。退服清理用 —— 之前每个禁用 id 都调一次 {@link #refresh}，N 个 id 就是 N 次
     * {@link ClientJeedPage#rebuild()}，退服瞬间会明显卡顿。
     */
    public static void refreshAll(Collection<String> effectIds) {
        if (effectIds == null || effectIds.isEmpty()) return;
        IJeiRuntime rt = cachedRuntime;
        if (rt == null) return;

        Optional<IIngredientType<MobEffectInstance>> typeOpt =
                rt.getIngredientManager().getIngredientTypeChecked(MobEffectInstance.class);
        if (typeOpt.isEmpty()) return;

        boolean any = false;
        for (String effectId : effectIds) {
            if (applySingle(rt, typeOpt.get(), effectId)) any = true;
        }
        if (any) ClientJeedPage.rebuild();
    }

    /** 单条增删；返回是否真的动过 JEI（id 非法 / 效果不存在时为 false）。 */
    private static boolean applySingle(IJeiRuntime rt, IIngredientType<MobEffectInstance> type, String effectId) {
        ResourceLocation key = ResourceLocation.tryParse(effectId);
        if (key == null) return false;
        var effect = BuiltInRegistries.MOB_EFFECT.getHolder(key);
        if (effect.isEmpty()) return false;

        List<MobEffectInstance> single = List.of(new MobEffectInstance(effect.get()));
        // 已禁用（DISABLED）同样要在 JEI 隐藏——"彻底禁用"隐含隐藏（与 apply 的
        // allHiddenOrDisabled 同口径）。此前只判 isHidden：运行中服务端广播禁用时
        // refresh 会把效果误加回来（注释与实现不符，2026-10-07 修复，e32）。
        if (JeedEffectConfig.isHidden(effectId) || JeedEffectConfig.isDisabled(effectId)) {
            rt.getIngredientManager().removeIngredientsAtRuntime(type, single);
        } else {
            rt.getIngredientManager().addIngredientsAtRuntime(type, single);
        }
        return true;
    }

    private static List<String> allHiddenOrDisabled() {
        List<String> all = new ArrayList<>(JeedEffectConfig.getHidden());
        for (String id : JeedEffectConfig.getDisabled()) {
            if (!all.contains(id)) all.add(id);
        }
        return all;
    }
}
