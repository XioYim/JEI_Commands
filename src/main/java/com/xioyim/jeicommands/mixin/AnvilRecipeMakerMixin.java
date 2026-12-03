package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.AnvilPageConfig;
import com.xioyim.jeicommands.JeiCommandsMod;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.recipe.vanilla.IJeiAnvilRecipe;
import mezz.jei.api.recipe.vanilla.IVanillaRecipeFactory;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.stream.Stream;

/**
 * 铁砧「附魔书」配方的生成期截断。
 *
 * <p>JEI 的原版铁砧页不是注册进来的，是 {@code AnvilRecipeMaker.getAnvilRecipes} 现算的：
 * {@code Stream.concat(修理配方, 附魔书配方)}。附魔书那一半按「物品 × 附魔 × 等级」展开，
 * 高强度整合包里是三十万级别的对象，并且每条都要过 {@code canEnchant} →
 * {@code getAttributeModifiers} → KubeJS 脚本，主线程一卡就是几十秒。</p>
 *
 * <p>{@code hideRecipes} 只能藏已经生成好的对象，对生成成本零收益（已实测）。这里直接在
 * {@code getBookEnchantmentRecipes} 的 HEAD 返回空流，让那一半一条都不算——这是唯一
 * 真正省下时间和内存的位置。修理配方走 {@code getRepairRecipes}，不受影响。</p>
 *
 * <p>只在客户端生效（JEI 客户端插件），且只在 {@code skip_generated_enchantment_recipes=true}
 * 时打开，默认关闭。铁砧速查页不经过这条链，条目照旧完整。</p>
 */
@Mixin(targets = "mezz.jei.library.plugins.vanilla.anvil.AnvilRecipeMaker")
public abstract class AnvilRecipeMakerMixin {

    @Inject(
            method = "getBookEnchantmentRecipes(Lmezz/jei/api/recipe/vanilla/IVanillaRecipeFactory;"
                    + "Lmezz/jei/api/runtime/IIngredientManager;"
                    + "Lmezz/jei/api/ingredients/IIngredientHelper;)Ljava/util/stream/Stream;",
            at = @At("HEAD"),
            cancellable = true,
            require = 1,
            remap = false
    )
    private static void jeic$skipGeneratedEnchantmentRecipes(
            IVanillaRecipeFactory vanillaRecipeFactory,
            IIngredientManager ingredientManager,
            IIngredientHelper<ItemStack> ingredientHelper,
            CallbackInfoReturnable<Stream<IJeiAnvilRecipe>> cir) {
        AnvilPageConfig.markApplied();
        if (!AnvilPageConfig.isSkipGeneratedEnchantmentRecipes()) return;
        cir.setReturnValue(Stream.empty());
        JeiCommandsMod.LOGGER.info(
                "[AnvilPage] skip_generated_enchantment_recipes=true — 本次启动不生成附魔书铁砧配方"
                        + "（原版铁砧页仅保留修理类；速查页不受影响）");
    }
}
