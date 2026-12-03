package com.xioyim.jeicommands;

import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.advanced.ISimpleRecipeManagerPlugin;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Focus lookup (R/U) for {@link JeiArcaneAnvilInfoCategory}. Its recipes are added at runtime, and
 * we don't want to depend on JEI's internal ingredient index for them, so this typed plugin answers
 * lookups directly from the cached entries:
 * <ul>
 *   <li>INPUT: ink / rings / orbs (top slot), base scrolls, ring-page scrolls, orb-page equipment.</li>
 *   <li>OUTPUT: bound result rings, upgrade-orb equipment, and scrolls from level 2 up.</li>
 * </ul>
 * Imbueable gear and spell scrolls answer U exclusively through the mutual-support page, so the
 * old ink/upgrade-orb pages no longer compete with it.
 * Level-2 and higher scrolls open this page frozen one level lower, making R walk the source chain
 * 5→4→3→2→1. A level-1 scroll stays unclaimed so R opens Iron's {@code scroll_forge} page.
 * Supported scrolls/equipment use the mutual-support page for U; they do not enter the former U
 * upgrade chain.
 */
public final class JeiArcaneAnvilRecipePlugin
        implements ISimpleRecipeManagerPlugin<JeiArcaneAnvilInfoCategory.Entry> {

    @Override
    public boolean isHandledInput(ITypedIngredient<?> ingredient) {
        return matchesInput(stackOf(ingredient));
    }

    @Override
    public boolean isHandledOutput(ITypedIngredient<?> ingredient) {
        return matchesOutput(stackOf(ingredient));
    }

    @Override
    public List<JeiArcaneAnvilInfoCategory.Entry> getRecipesForInput(ITypedIngredient<?> ingredient) {
        return filterInput(stackOf(ingredient));
    }

    @Override
    public List<JeiArcaneAnvilInfoCategory.Entry> getRecipesForOutput(ITypedIngredient<?> ingredient) {
        return filterOutput(stackOf(ingredient));
    }

    @Override
    public List<JeiArcaneAnvilInfoCategory.Entry> getAllRecipes() {
        return JeiArcaneAnvilInfoCategory.getCachedEntries();
    }

    private static ItemStack stackOf(ITypedIngredient<?> ingredient) {
        if (ingredient == null) return ItemStack.EMPTY;
        return ingredient.getIngredient() instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    private static boolean matchesInput(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (JeiArcaneAnvilInfoCategory.isSupportTarget(stack)) return true;
        for (JeiArcaneAnvilInfoCategory.Entry entry : JeiArcaneAnvilInfoCategory.getCachedEntries()) {
            if (contains(entry.inks(), stack)) return true;
            for (JeiArcaneAnvilInfoCategory.ScrollCell cell : entry.cells()) {
                if (contains(cell.bases(), stack)) return true;
            }
        }
        return false;
    }

    private static boolean matchesOutput(ItemStack stack) {
        return JeiArcaneAnvilInfoCategory.isLookupOutput(stack);
    }

    private static List<JeiArcaneAnvilInfoCategory.Entry> filterInput(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return List.of();
        if (JeiArcaneAnvilInfoCategory.isSupportTarget(stack)) {
            for (JeiArcaneAnvilInfoCategory.Entry entry : JeiArcaneAnvilInfoCategory.getCachedEntries()) {
                if (entry.kind() == JeiArcaneAnvilInfoCategory.EntryKind.SUPPORT) {
                    return List.of(entry);
                }
            }
        }
        List<JeiArcaneAnvilInfoCategory.Entry> out = new ArrayList<>();
        for (JeiArcaneAnvilInfoCategory.Entry entry : JeiArcaneAnvilInfoCategory.getCachedEntries()) {
            boolean hit = contains(entry.inks(), stack);
            if (!hit) {
                for (JeiArcaneAnvilInfoCategory.ScrollCell cell : entry.cells()) {
                    if (contains(cell.bases(), stack)) {
                        hit = true;
                        break;
                    }
                }
            }
            if (hit) out.add(entry);
        }
        return out;
    }

    private static List<JeiArcaneAnvilInfoCategory.Entry> filterOutput(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return List.of();
        List<JeiArcaneAnvilInfoCategory.Entry> out = new ArrayList<>();
        for (JeiArcaneAnvilInfoCategory.Entry entry : JeiArcaneAnvilInfoCategory.getCachedEntries()) {
            for (JeiArcaneAnvilInfoCategory.ScrollCell cell : entry.cells()) {
                if (contains(outputsOf(cell), stack)) {
                    out.add(entry);
                    break;
                }
            }
        }
        return out;
    }

    /**
     * Stacks that make this cell match an R lookup: the bound ring, the upgrade-orb equipment, or
     * a scroll from level 2 up (see {@code JeiArcaneAnvilInfoCategory#lookupOutputs}). Level 1
     * stays unclaimed on purpose so it keeps opening {@code scroll_forge}.
     */
    private static List<ItemStack> outputsOf(JeiArcaneAnvilInfoCategory.ScrollCell cell) {
        return JeiArcaneAnvilInfoCategory.lookupOutputs(cell);
    }

    private static boolean contains(List<ItemStack> stacks, ItemStack target) {
        for (ItemStack candidate : stacks) {
            if (!candidate.isEmpty() && ItemStack.isSameItemSameComponents(candidate, target)) return true;
        }
        return false;
    }
}
