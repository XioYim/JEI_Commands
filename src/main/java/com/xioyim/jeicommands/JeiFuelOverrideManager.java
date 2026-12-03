package com.xioyim.jeicommands;

import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.vanilla.IJeiFuelingRecipe;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Rebuilds JEI's fueling entries for every item whose burn time this mod overrides, so the
 * fuel page shows the value that actually applies (see {@link JeiBurnTimeConfig#getEffectiveBurnTime}).
 *
 * <p>Why this exists: JEI bakes its fueling recipes once, when it starts — and it starts as soon
 * as the client receives the vanilla recipe packet, which {@code PlayerList.placeNewPlayer} sends
 * <em>before</em> firing {@code PlayerLoggedInEvent}. So our {@link PacketFuelSync} always lands
 * after JEI has already computed the page with local/vanilla values, and JEI never recomputes.
 * The only way to correct the page is to hide the stale entries and add fresh ones.
 *
 * <p>{@link IRecipeManager} has no {@code removeRecipes}, so entries added by a previous
 * {@link #apply} are hidden rather than removed on the next apply. They accumulate as hidden
 * entries across reloads; that has no visible effect.
 *
 * <p>Must run <em>before</em> {@link JeiFuelHideManager#apply} so the threshold filter sees the
 * rebuilt entries, and {@link JeiFuelHideManager} must not use {@code includeHidden()} or it
 * would un-hide the stale originals hidden here.
 */
public class JeiFuelOverrideManager {

    /**
     * Minimal {@link IJeiFuelingRecipe}. JEI has no public factory for fueling recipes, but
     * {@code FurnaceFuelCategory} only ever calls these two accessors (verified against
     * JEI 15.20.0.106 sources — no {@code instanceof} on its own {@code FuelingRecipe} class).
     */
    private record OverrideRecipe(List<ItemStack> inputs, int burnTime) implements IJeiFuelingRecipe {
        @Override public List<ItemStack> getInputs() { return inputs; }
        @Override public int getBurnTime() { return burnTime; }
    }

    private static List<IJeiFuelingRecipe> hiddenOriginals = List.of();
    private static List<IJeiFuelingRecipe> addedOverrides = List.of();

    /** Re-applies overrides. Safe to call repeatedly: undoes the previous apply() first. */
    public static void apply(IJeiRuntime rt) {
        IRecipeManager manager = rt.getRecipeManager();

        // 1. Undo the previous apply(). Added entries can't be removed — hide them.
        if (!addedOverrides.isEmpty()) {
            manager.hideRecipes(RecipeTypes.FUELING, addedOverrides);
            addedOverrides = List.of();
        }
        if (!hiddenOriginals.isEmpty()) {
            manager.unhideRecipes(RecipeTypes.FUELING, hiddenOriginals);
            hiddenOriginals = List.of();
        }

        // 2. Items that need rebuilding: anything overridden locally OR by the server snapshot.
        //    Locally-overridden items matter too — JEI baked them with the local value, but once a
        //    snapshot arrives the effective value may be the server's, or vanilla if the server
        //    doesn't override that item at all.
        Set<String> affected = new HashSet<>(JeiBurnTimeConfig.getLocalOverrideIds());
        affected.addAll(JeiBurnTimeConfig.getServerOverrideIds());
        if (affected.isEmpty()) return;

        // 3. Hide JEI's baked entries for those items.
        List<IJeiFuelingRecipe> toHide = new ArrayList<>();
        manager.createRecipeLookup(RecipeTypes.FUELING).get().forEach(recipe -> {
            for (ItemStack stack : recipe.getInputs()) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                if (id != null && affected.contains(id.toString())) {
                    toHide.add(recipe);
                    break;
                }
            }
        });
        if (!toHide.isEmpty()) {
            manager.hideRecipes(RecipeTypes.FUELING, toHide);
            hiddenOriginals = toHide;
        }

        // 4. Add fresh entries carrying the effective value. ItemStack.getBurnTime fires
        //    FurnaceFuelBurnTimeEvent → CustomBurnTimeHandler → getEffectiveBurnTime, and falls
        //    through to vanilla when we don't override. 0 means "not a fuel" → no entry.
        List<IJeiFuelingRecipe> toAdd = new ArrayList<>();
        for (String idStr : affected) {
            ResourceLocation id = ResourceLocation.tryParse(idStr);
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) continue;
            Item item = BuiltInRegistries.ITEM.get(id);
            ItemStack stack = new ItemStack(item);
            int burnTime = stack.getBurnTime(RecipeType.SMELTING);
            if (burnTime > 0) toAdd.add(new OverrideRecipe(List.of(stack), burnTime));
        }
        if (!toAdd.isEmpty()) {
            manager.addRecipes(RecipeTypes.FUELING, toAdd);
            addedOverrides = toAdd;
        }

        JeiCommandsMod.LOGGER.info("[JeiFuelOverride] Rebuilt fuel entries for {} item(s): {} hidden, {} added",
                affected.size(), toHide.size(), toAdd.size());
    }

    /** Clears cached state when the JEI runtime goes away (world unload). */
    public static void clear() {
        hiddenOriginals = List.of();
        addedOverrides = List.of();
    }
}
