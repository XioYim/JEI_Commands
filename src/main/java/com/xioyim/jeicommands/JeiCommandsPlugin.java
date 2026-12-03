package com.xioyim.jeicommands;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.vanilla.IJeiAnvilRecipe;
import mezz.jei.api.registration.IAdvancedRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * JEI plugin that captures the runtime so commands can open JEI views.
 * Discovered automatically by JEI via the @JeiPlugin annotation.
 */
@JeiPlugin
public class JeiCommandsPlugin implements IModPlugin {

    private static final ResourceLocation PLUGIN_UID =
            JeiCommandsMod.rl(JeiCommandsMod.MOD_ID, "plugin");

    /** Volatile so client-thread writes are visible immediately. */
    @Nullable
    public static volatile IJeiRuntime runtime;

    @Override
    @Nonnull
    public ResourceLocation getPluginUid() {
        return PLUGIN_UID;
    }

    @Override
    public void registerCategories(@Nonnull IRecipeCategoryRegistration registration) {
        var guiHelper = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(new JeiAnvilInfoCategory(guiHelper));
        if (ModList.get().isLoaded("irons_spellbooks")) {
            registration.addRecipeCategories(new JeiArcaneAnvilInfoCategory(guiHelper));
        }
        // 药水效果列表页：只有 JEED 在才有意义（摄取物类型由它注册）。
        if (JeedEffectIndex.isAvailable()) {
            registration.addRecipeCategories(new JeiJeedEffectListCategory(guiHelper));
        }
    }

    @Override
    public void registerRecipes(@Nonnull IRecipeRegistration registration) {
        // JEI 每次进世界 / 重载配方都会重建配方库并回调这里；重建前先重读信息页配置——
        // 磁盘可能被 Healthy Diets（导出 / 移除固定配置，只写文件不发包）或手改过，
        // 拿 mod init 的静态旧快照注册 = 被移除的自定义页要重启游戏才消失（2026-10-19 日志【JEIC1.20.1-0001】修）。
        // 放在这里而不是登录事件：JEI 的启动时序由它自己管，配方库构建期是唯一必经点。
        Configs.loadInfoPage();

        registration.addRecipes(JeiAnvilInfoCategory.RECIPE_TYPE, JeiAnvilInfoCategory.buildEnchantEntries());

        for (JeiCustomInfoConfig.InfoEntry entry : JeiCustomInfoConfig.getEntries()) {
            List<ItemStack> stacks = new ArrayList<>();
            for (String itemId : entry.items()) {
                // 未注册 id 拿到的是 air 不是 null（默认值注册表），air 进 JEI 会报 invalid Ingredient
                ResourceLocation rl = ResourceLocation.tryParse(itemId);
                var item = rl == null ? null : ForgeRegistries.ITEMS.getValue(rl);
                if (item == null || item == Items.AIR) {
                    JeiCommandsMod.LOGGER.warn("[JeiCustomInfo] Item not found: {}", itemId);
                    continue;
                }
                stacks.add(new ItemStack(item));
            }
            if (stacks.isEmpty()) continue;

            Component[] lines = entry.text().stream().map(Component::literal).toArray(Component[]::new);
            registration.addIngredientInfo(stacks, VanillaTypes.ITEM_STACK, lines);
        }
    }

    @Override
    public void registerAdvanced(@Nonnull IAdvancedRegistration registration) {
        // Runtime-added Arcane Anvil entries: answer R/U lookups directly instead of relying on
        // JEI's internal ingredient index.
        if (ModList.get().isLoaded("irons_spellbooks")) {
            registration.addTypedRecipeManagerPlugin(
                    JeiArcaneAnvilInfoCategory.RECIPE_TYPE, new JeiArcaneAnvilRecipePlugin());
        }
    }

    @Override
    public void registerRecipeCatalysts(@Nonnull IRecipeCatalystRegistration registration) {
        // 药水效果列表页的催化剂 = 药水瓶，和 JEED 原页一致：拿着药水就能顺着页签找到效果。
        if (JeedEffectIndex.isAvailable()) {
            registration.addRecipeCatalyst(new ItemStack(Items.POTION),
                    JeiJeedEffectListCategory.RECIPE_TYPE);
        }
        if (!ModList.get().isLoaded("irons_spellbooks")) return;
        Block arcaneAnvil = ForgeRegistries.BLOCKS.getValue(
                JeiCommandsMod.rl("irons_spellbooks", "arcane_anvil"));
        if (arcaneAnvil != null) {
            registration.addRecipeCatalyst(new ItemStack(arcaneAnvil), JeiArcaneAnvilInfoCategory.RECIPE_TYPE);
        }
    }

    @Override
    public void onRuntimeAvailable(@Nonnull IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
        JeiVisibilityManager.onRuntimeAvailable(jeiRuntime);
        JeiFuelOverrideManager.apply(jeiRuntime); // before FuelHide: threshold filter must see rebuilt entries
        JeiFuelHideManager.apply(jeiRuntime);
        JeiInfoHideManager.apply(jeiRuntime);
        ClientCategoryCommand.applyPersistedHides(jeiRuntime);
        JeedEffectManager.apply(jeiRuntime);

        // 药水效果列表页：必须在 JeedEffectManager 之后 —— 被隐藏/禁用的效果这时已退出 JEI
        // 摄取物表，分页才不会把它们算进去（幽灵条目由 ClientJeedPage 单独放行）。
        ClientJeedPage.apply(jeiRuntime);

        // Put recipes removed through /jeicrecipe (or the F14 button) back into JEI. KubeJS took
        // them out of the datapack, so without this the tabs are simply empty or gone; the server
        // snapshot lets us rebuild the objects. Runs before the anvil proxy switches so those see
        // the restored entries too.
        ClientGhostRecipes.apply(jeiRuntime);

        // Derived from JEI's own already-generated anvil repair recipes (built after all plugins'
        // registerRecipes() have run, so this must happen here rather than in registerRecipes()).
        List<IJeiAnvilRecipe> anvilRecipes = jeiRuntime.getRecipeManager()
                .createRecipeLookup(RecipeTypes.ANVIL)
                .get()
                .toList();
        jeiRuntime.getRecipeManager().addRecipes(
                JeiAnvilInfoCategory.RECIPE_TYPE, JeiAnvilInfoCategory.buildRepairEntries(anvilRecipes));

        // Apply the /jeic "proxy the original Anvil tab" switch (client config). Only the recipes
        // the quick reference can express are hidden; everything else stays on the vanilla page.
        ClientAnvilPage.apply(jeiRuntime);

        // Arcane Anvil quick reference (Iron's Spells). Iron's plugin registers its recipes in
        // registerRecipes(), which runs before this callback, so they are all available here.
        if (ModList.get().isLoaded("irons_spellbooks")) {
            List<JeiArcaneAnvilInfoCategory.Entry> arcaneEntries =
                    JeiArcaneAnvilInfoCategory.collect(jeiRuntime);
            if (!arcaneEntries.isEmpty()) {
                jeiRuntime.getRecipeManager().addRecipes(
                        JeiArcaneAnvilInfoCategory.RECIPE_TYPE, arcaneEntries);
            }
            // Apply the /jeic "proxy the original Arcane Anvil tab" switch (client config).
            ClientArcaneAnvilPage.apply(jeiRuntime);
        }
    }

    @Override
    public void onRuntimeUnavailable() {
        JeiVisibilityManager.onRuntimeUnavailable();
        JeiFuelOverrideManager.clear();
        JeiBurnTimeConfig.clearServerSync();
        JeiFuelHideManager.clear();
        JeiInfoHideManager.clear();
        JeedEffectManager.clear();
        ClientJeedPage.clear();
        JeiArcaneAnvilInfoCategory.clearCache();
        ClientArcaneAnvilPage.clear();
        ClientAnvilPage.clear();
        ClientGhostRecipes.clear();
        runtime = null;
    }
}
