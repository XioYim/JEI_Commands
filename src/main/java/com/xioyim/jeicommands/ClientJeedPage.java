package com.xioyim.jeicommands;

import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 把 {@link JeedPageConfig} 落到 JEI 上：开关打开时藏掉 JEED 自己的 {@code jeed:effect_info}
 * 页签、换成 {@link JeiJeedEffectListCategory} 的紧凑列表；关掉时反过来。
 *
 * <p>只动「页签」不动「配方索引」：JEED 的配方还在 JEI 里，只是整页不可见；玩家对药水/食物按 U
 * 之所以还能查，是因为列表页每行都补了隐形物品槽。</p>
 *
 * <p>页是按「当前可见效果」切出来的，效果隐藏/取消隐藏会改变分页，所以重建 =
 * 先把上一批页 hide 掉，再加新的一批（JEI 没有 removeRecipes，直接 add 会越积越多）。</p>
 *
 * <p><b>1.20.1 适配</b>：JEI 15 的可见性入口是 {@code runtime.getIngredientVisibility()}
 * （不是 {@code getJeiHelpers().getIngredientVisibility()}）；效果本体是 {@code MobEffect}，非 Holder。</p>
 */
public final class ClientJeedPage {

    private static final ResourceLocation JEED_UID = new ResourceLocation("jeed", "effect_info");

    private static final List<JeiJeedEffectListCategory.Page> addedPages = new ArrayList<>();

    @Nullable
    private static IJeiRuntime lastRuntime;
    @Nullable
    private static RecipeType<?> jeedType;

    private ClientJeedPage() {}

    public static void apply() {
        apply(JeiCommandsPlugin.runtime);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void apply(@Nullable IJeiRuntime runtime) {
        if (runtime == null || !JeedEffectIndex.isAvailable()) return;

        IRecipeManager recipeManager = runtime.getRecipeManager();

        if (runtime != lastRuntime) {
            addedPages.clear();
            jeedType = null;
            lastRuntime = runtime;
        }
        if (jeedType == null) jeedType = findJeedType(runtime);

        rebuild(runtime);

        boolean proxy = JeedPageConfig.isProxy();
        if (proxy) {
            if (jeedType != null) recipeManager.hideRecipeCategory(jeedType);
            try {
                recipeManager.unhideRecipeCategory(JeiJeedEffectListCategory.RECIPE_TYPE);
            } catch (RuntimeException e) {
                JeiCommandsMod.LOGGER.warn("[JeedPage] Could not unhide list tab: {}", e.toString());
            }
        } else {
            if (jeedType != null) {
                try {
                    recipeManager.unhideRecipeCategory(jeedType);
                } catch (RuntimeException e) {
                    JeiCommandsMod.LOGGER.warn("[JeedPage] Could not restore JEED tab: {}", e.toString());
                }
            }
            recipeManager.hideRecipeCategory(JeiJeedEffectListCategory.RECIPE_TYPE);
        }
        JeiCommandsMod.LOGGER.info("[JeedPage] proxy={} — {} page(s), JEED tab {}",
                proxy, addedPages.size(), jeedType == null ? "not found" : (proxy ? "hidden" : "restored"));
    }

    /**
     * RightCtrl 聚焦用：按效果 ID 取当前代理页里对应的页。
     *
     * <p>不能直接靠 {@code IFocus} 自动匹配：本类别把效果放在 OUTPUT 槽且实例是无时长的
     * {@code new MobEffectInstance(effect)}，聚焦用的是扫描出来的带时长实例，JEI 按 role +
     * 实例匹配不到，{@code show(focuses)} 会调用成功但页面打不开。显式把页交给
     * {@code showRecipes} 才稳。</p>
     */
    public static List<JeiJeedEffectListCategory.Page> pagesFor(Set<String> effectIds) {
        if (effectIds == null || effectIds.isEmpty()) return List.of();
        List<JeiJeedEffectListCategory.Page> out = new ArrayList<>();
        for (JeiJeedEffectListCategory.Page page : addedPages) {
            ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(page.effect());
            if (id != null && effectIds.contains(id.toString())) out.add(page);
        }
        return out;
    }

    /** 效果可见性变过就重切页（hide/show、服务端广播禁用、JEI 隐藏键）。 */
    public static void rebuild() {
        if (lastRuntime != null) rebuild(lastRuntime);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void rebuild(IJeiRuntime runtime) {
        if (!JeedEffectIndex.isAvailable()) return;

        IRecipeManager recipeManager = runtime.getRecipeManager();
        if (!addedPages.isEmpty()) {
            recipeManager.hideRecipes(JeiJeedEffectListCategory.RECIPE_TYPE,
                    (List) List.copyOf(addedPages));
            addedPages.clear();
        }

        List<JeiJeedEffectListCategory.Page> pages = buildPages(runtime);
        if (pages.isEmpty()) return;

        recipeManager.addRecipes(JeiJeedEffectListCategory.RECIPE_TYPE, (List) pages);
        addedPages.addAll(pages);
    }

    private static List<JeiJeedEffectListCategory.Page> buildPages(IJeiRuntime runtime) {
        Optional<IIngredientType<MobEffectInstance>> typeOpt =
                runtime.getIngredientManager().getIngredientTypeChecked(MobEffectInstance.class);
        if (typeOpt.isEmpty()) {
            JeiJeedEffectListCategory.ingredientType = null;
            return List.of();
        }
        IIngredientType<MobEffectInstance> type = typeOpt.get();
        JeiJeedEffectListCategory.ingredientType = type;

        long started = System.nanoTime();
        var visibility = runtime.getIngredientVisibility();
        // 幽灵条目只给「有权点回来」的人留：canManage + 创造（与 EffectStateButton.available() 同口径）。
        // 无权玩家按正常可见性走 —— 被禁用/隐藏的效果不该在代理页里露出来。
        boolean canRestore = EffectStateButton.available();
        List<MobEffect> visible = new ArrayList<>();
        List<List<ItemStack>> providers = new ArrayList<>();
        int gated = 0;
        for (MobEffect effect : JeedEffectIndex.allEffects()) {
            MobEffectInstance probe = new MobEffectInstance(effect);
            boolean ghost = isGhost(effect);
            // 原设计：幽灵条目无条件跳过 isIngredientVisible 强制保留，让 OP 能点回来。
            // 门控缺口（2026-12-01）：无权玩家也拿到了这份保留，被禁用的效果照画却点不回来。
            if (!(ghost && canRestore) && !visibility.isIngredientVisible(type, probe)) {
                if (ghost) gated++;
                continue;
            }
            visible.add(effect);
            providers.add(JeedEffectIndex.providers(effect));
        }
        if (gated > 0) {
            TestLogConfig.log("[JeedPage] gated — {} banned effect(s) withheld (needs creative + canManage)", gated);
        }
        if (visible.isEmpty()) return List.of();

        List<JeiJeedEffectListCategory.Page> pages =
                JeiJeedEffectListCategory.build(visible, providers);
        long ms = (System.nanoTime() - started) / 1_000_000L;
        JeiCommandsMod.LOGGER.info("[JeedPage] Built {} page(s) for {} effect(s), {} px each, in {} ms",
                pages.size(), visible.size(), JeiJeedEffectListCategory.describeSize(), ms);
        return pages;
    }

    /** 我们自己隐藏/禁用的效果 —— 页面上要留位置（三态按钮靠这一条点回来）。 */
    private static boolean isGhost(MobEffect effect) {
        ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(effect);
        return id != null && JeedEffectConfig.isHidden(id.toString());
    }

    /** JEED 的类别实例只能从运行时类别表按 uid 捞——自己 create 出来的实例不保证 equals。 */
    @Nullable
    private static RecipeType<?> findJeedType(IJeiRuntime runtime) {
        return runtime.getRecipeManager()
                .createRecipeCategoryLookup()
                .includeHidden()
                .get()
                .map(category -> category.getRecipeType())
                .filter(type -> JEED_UID.equals(type.getUid()))
                .findFirst()
                .orElse(null);
    }

    public static void clear() {
        addedPages.clear();
        lastRuntime = null;
        jeedType = null;
        JeiJeedEffectListCategory.ingredientType = null;
    }

    static int pageCount() {
        return Collections.unmodifiableList(addedPages).size();
    }
}
