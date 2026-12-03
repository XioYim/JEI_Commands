package com.xioyim.jeicommands;

import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraftforge.registries.ForgeRegistries;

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
            MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(ResourceLocation.tryParse(id));
            if (effect != null) toHide.add(new MobEffectInstance(effect));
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
        if (!applyIngredientState(effectId)) return;
        // 可见效果集变了 → 药水效果列表页的分页要重切，否则被隐藏那条还挂在旧页上。
        ClientJeedPage.rebuild();
    }

    /**
     * Same as {@link #refresh(String)} for many ids, but rebuilds the list page <b>once</b>.
     *
     * <p>Why: {@code ClientJeedPage.rebuild()} hides and re-adds every page, so calling it per id
     * turns "logout with 30 disabled effects" into 30 full page rebuilds on the render thread.
     * The per-effect ingredient add/remove is kept (it is what actually changes JEI's ingredient
     * list), only the rebuild is hoisted out.
     */
    public static void refreshAll(Collection<String> effectIds) {
        if (effectIds == null || effectIds.isEmpty()) return;
        boolean applied = false;
        for (String id : effectIds) {
            applied |= applyIngredientState(id);
        }
        if (applied) ClientJeedPage.rebuild();
    }

    /**
     * Per-effect half of {@link #refresh}: add/remove this one ingredient in JEI.
     *
     * @return true when something was actually applied (runtime + ingredient type + effect all
     *         resolved), so the caller knows a page rebuild is worthwhile.
     */
    private static boolean applyIngredientState(String effectId) {
        IJeiRuntime rt = cachedRuntime;
        if (rt == null) return false;

        Optional<IIngredientType<MobEffectInstance>> typeOpt =
                rt.getIngredientManager().getIngredientTypeChecked(MobEffectInstance.class);
        if (typeOpt.isEmpty()) return false;

        MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(ResourceLocation.tryParse(effectId));
        if (effect == null) return false;

        List<MobEffectInstance> single = List.of(new MobEffectInstance(effect));
        // 已禁用（DISABLED）同样要在 JEI 隐藏——"彻底禁用"隐含隐藏（与 apply 的
        // allHiddenOrDisabled 同口径）。此前只判 isHidden：运行中服务端广播禁用时
        // refresh 会把效果误加回来（注释与实现不符，2026-10-07 修复，e32）。
        if (JeedEffectConfig.isHidden(effectId) || JeedEffectConfig.isDisabled(effectId)) {
            rt.getIngredientManager().removeIngredientsAtRuntime(typeOpt.get(), single);
        } else {
            rt.getIngredientManager().addIngredientsAtRuntime(typeOpt.get(), single);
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
