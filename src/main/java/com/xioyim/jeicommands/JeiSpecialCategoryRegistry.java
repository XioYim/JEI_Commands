package com.xioyim.jeicommands;

import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.vanilla.IJeiAnvilRecipe;
import mezz.jei.api.recipe.vanilla.IJeiBrewingRecipe;
import mezz.jei.api.recipe.vanilla.IJeiCompostingRecipe;
import mezz.jei.api.recipe.vanilla.IJeiFuelingRecipe;
import mezz.jei.api.recipe.vanilla.IJeiIngredientInfoRecipe;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Maps known JEI "synthetic" recipe categories — ones not backed by a real vanilla
 * {@code Recipe} (so the {@code recipe_ids} field can't target them by ResourceLocation) —
 * to their JEI {@link RecipeType} and a function that extracts every {@link ItemStack}
 * involved in one of that category's recipe objects.
 *
 * This lets config/jei_visibility/ rules use {@code hide_categories} to also hide their
 * {@code items} from these specific pages. Vanilla crafting/smelting/smoking/blasting/
 * stonecutting/smithing recipes are real {@code Recipe}s already and don't need this —
 * use {@code recipe_ids} for those instead. Third-party mod categories aren't supported:
 * each mod's recipe object shape is unknown, so there's no generic way to extract items
 * from it without category-specific code like this.
 *
 * Map keys are the real JEI category UIDs (verified against {@code RecipeTypes}' bytecode,
 * not guessed).
 */
public final class JeiSpecialCategoryRegistry {

    public record Entry<T>(RecipeType<T> type, Function<T, List<ItemStack>> itemsOf) {}

    private static final Map<String, Entry<?>> BY_ID = Map.of(
            "minecraft:fuel", new Entry<>(RecipeTypes.FUELING,
                    (IJeiFuelingRecipe r) -> r.getInputs()),
            "minecraft:anvil", new Entry<>(RecipeTypes.ANVIL,
                    (IJeiAnvilRecipe r) -> {
                        List<ItemStack> all = new ArrayList<>(r.getLeftInputs());
                        all.addAll(r.getRightInputs());
                        all.addAll(r.getOutputs());
                        return all;
                    }),
            "minecraft:brewing", new Entry<>(RecipeTypes.BREWING,
                    (IJeiBrewingRecipe r) -> {
                        List<ItemStack> all = new ArrayList<>(r.getPotionInputs());
                        all.addAll(r.getIngredients());
                        all.add(r.getPotionOutput());
                        return all;
                    }),
            "minecraft:compostable", new Entry<>(RecipeTypes.COMPOSTING,
                    (IJeiCompostingRecipe r) -> r.getInputs()),
            "jei:information", new Entry<>(RecipeTypes.INFORMATION,
                    (IJeiIngredientInfoRecipe r) -> r.getIngredients().stream()
                            .map(ITypedIngredient::getItemStack)
                            .filter(java.util.Optional::isPresent)
                            .map(java.util.Optional::get)
                            .collect(Collectors.toList()))
    );

    public static Entry<?> get(String categoryId) {
        return BY_ID.get(categoryId);
    }

    private JeiSpecialCategoryRegistry() {}
}
