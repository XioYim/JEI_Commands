package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.JeiArcaneAnvilInfoCategory;
import mezz.jei.api.recipe.RecipeType;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** 仅在 JEI 客户端注册链过滤原版奥术铁砧配方；不接触服务端路径。 */
@Mixin(targets = "mezz.jei.library.recipes.RecipeManagerInternal")
public abstract class RecipeManagerInternalMixin {

    @ModifyVariable(
            method = "addRecipes",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0,
            require = 1,
            remap = false
    )
    private <T> List<T> filterArcaneAnvilRecipes(List<T> value, RecipeType<T> recipeType, List<T> recipes) {
        ResourceLocation uid = recipeType.getUid();
        if (!"irons_spellbooks".equals(uid.getNamespace()) || !"arcane_anvil".equals(uid.getPath())) {
            return value;
        }

        List<Object> covered = JeiArcaneAnvilInfoCategory.captureRegistrationRecipes((Object) this, value);
        if (covered.isEmpty()) return value;

        Set<Object> coveredByIdentity = Collections.newSetFromMap(new IdentityHashMap<>());
        coveredByIdentity.addAll(covered);
        List<T> filtered = new ArrayList<>(value.size());
        for (T recipe : value) {
            if (!coveredByIdentity.contains(recipe)) filtered.add(recipe);
        }
        return filtered;
    }
}
