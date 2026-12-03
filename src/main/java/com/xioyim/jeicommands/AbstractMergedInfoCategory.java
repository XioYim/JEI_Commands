package com.xioyim.jeicommands;

import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawablesView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.gui.widgets.IScrollGridWidget;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.AbstractRecipeCategory;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared layout for the "merged" JEI info entries on {@link JeiAnvilInfoCategory}: one
 * output-slot-styled slot in the top-left corner that cycles through a set of related items, a
 * bold name label to its right (hover for a tooltip), and a scrollable grid underneath listing
 * every item the entry covers.
 */
public abstract class AbstractMergedInfoCategory<T> extends AbstractRecipeCategory<T> {

    protected static final int SLOT = 18;
    protected static final int COLUMNS = 7;

    /** Name of the big top slot so it can be excluded from the scroll-grid role lookup. */
    protected static final String MERGED_TOP_SLOT_NAME = "mergedTopSlot";
    private static final int SCROLLBAR_EXTRA_WIDTH = 16; // matches AbstractScrollWidget's scrollbar width + padding
    protected static final int WIDTH = COLUMNS * SLOT + SCROLLBAR_EXTRA_WIDTH;

    private static final int OUTPUT_SLOT_SIZE = 26;
    private static final int MARGIN = 0;
    private static final int LABEL_GAP = 4;
    private static final int LABEL_HEIGHT = 10;
    private static final int GRID_GAP = 3;

    private static final int SLOT_BG_X = MARGIN;
    private static final int SLOT_BG_Y = MARGIN;
    private static final int MERGED_SLOT_ICON_X = SLOT_BG_X + 5;
    private static final int MERGED_SLOT_ICON_Y = SLOT_BG_Y + 5;

    protected static final int LABEL_X = SLOT_BG_X + OUTPUT_SLOT_SIZE + LABEL_GAP;
    protected static final int LABEL_Y = SLOT_BG_Y + (OUTPUT_SLOT_SIZE - LABEL_HEIGHT) / 2;
    protected static final int GRID_Y = SLOT_BG_Y + OUTPUT_SLOT_SIZE + GRID_GAP;

    private static final int LABEL_COLOR = 0xFF00AAAA; // §3 dark aqua

    private final int gridRows;

    protected AbstractMergedInfoCategory(RecipeType<T> type, Component title, IDrawable icon, int gridRows) {
        super(type, title, icon, WIDTH, GRID_Y + gridRows * SLOT);
        this.gridRows = gridRows;
    }

    /** Items shown cycling in the top merged slot. */
    protected abstract List<ItemStack> topItems(T recipe);

    /** Focus-aware top-slot contents. Default keeps the static entry layout. */
    protected List<ItemStack> topItems(T recipe, @Nullable ItemStack promoted) {
        return topItems(recipe);
    }

    /** Items listed in the scrollable grid. */
    protected abstract List<ItemStack> gridItems(T recipe);

    /** Centered label drawn below the top slot. */
    protected abstract Component label(T recipe);

    /** Tooltip shown when hovering the label. */
    protected abstract Component tooltipText(T recipe);

    /** Off-canvas position for match-only slots that must not be drawn. */
    private static final int HIDDEN_SLOT_X = 10_000;
    private static final int HIDDEN_SLOT_Y = 10_000;

    /**
     * One grid cell: an ingredient role plus the variant list JEI cycles through in that slot.
     * A hidden slot still participates in JEI's ingredient lookups (R/U) but is positioned off the
     * page and excluded from the scroll grid.
     */
    public record GridSlotSpec(RecipeIngredientRole role, List<ItemStack> variants,
                               @Nullable String slotName, boolean hidden) {
        public GridSlotSpec {
            variants = List.copyOf(variants);
        }

        public GridSlotSpec(RecipeIngredientRole role, List<ItemStack> variants) {
            this(role, variants, null, false);
        }
    }

    /** Colour used to draw the label text. Subclasses may override per entry (e.g. ink rarity). */
    protected int labelColor(T recipe) {
        return LABEL_COLOR;
    }

    /** Whether the label text gets a drop shadow (helps bright rarity colors stay readable). */
    protected boolean labelShadow(T recipe) {
        return false;
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, T recipe, IFocusGroup focuses) {
        ItemStack promoted = extractPromotedItem(focuses);
        // 默认保持静态 topItems；需要随 U/R 焦点改变大槽的条目可覆盖 focus-aware 重载。
        // 查询物默认只 promote 到下方网格第一个格子。
        List<ItemStack> tops = topItems(recipe, promoted);
        List<GridSlotSpec> grids = arrangeSlots(recipe, slotsForLayout(recipe, gridSlots(recipe, promoted), promoted), promoted);

        builder.addInputSlot(MERGED_SLOT_ICON_X, MERGED_SLOT_ICON_Y)
                .addItemStacks(tops)
                .setOutputSlotBackground()
                .setSlotName(MERGED_TOP_SLOT_NAME);

        for (GridSlotSpec spec : grids) {
            if (spec.variants().isEmpty()) continue;
            IRecipeSlotBuilder slot = spec.hidden()
                    ? builder.addSlot(spec.role(), HIDDEN_SLOT_X, HIDDEN_SLOT_Y)
                    : builder.addSlot(spec.role());
            if (spec.slotName() != null) {
                slot.setSlotName(spec.slotName());
            }
            slot.addItemStacks(spec.variants());
            IDrawable background = slotBackground(recipe, spec, promoted);
            if (background != null) {
                slot.setBackground(background, -1, -1);
            }
        }
    }

    /**
     * Slots actually laid out for this recipe. Default: everything. A subclass may narrow the
     * grid when the player queried a specific item (e.g. the Arcane Anvil "solo" display mode).
     */
    protected List<GridSlotSpec> slotsForLayout(T recipe, List<GridSlotSpec> slots,
                                                @Nullable ItemStack promoted) {
        return slots;
    }

    /**
     * Background drawn under the ingredient of this slot, or {@code null} for the default. Only
     * used to mark a matched slot; hidden slots are skipped by the caller's layout position.
     */
    @Nullable
    protected IDrawable slotBackground(T recipe, GridSlotSpec spec, @Nullable ItemStack promoted) {
        return null;
    }

    /** Default role for the grid slots when {@link #gridSlots} is not overridden. */
    protected RecipeIngredientRole gridRole() {
        return RecipeIngredientRole.OUTPUT;
    }

    /**
     * Finds the item the player just queried from JEI's current focus group (R/U keys, clicking an
     * ingredient, or the mod's own Ctrl lookup all funnel through here). Returns null when the page
     * was opened normally with no item focus, in which case entries keep their default order.
     */
    protected static ItemStack extractPromotedItem(IFocusGroup focuses) {
        return focuses.getItemStackFocuses()
                .findFirst()
                .map(IFocus::getTypedValue)
                .map(ITypedIngredient::getIngredient)
                .map(ItemStack::copy)
                .orElse(null);
    }

    /**
     * Slot contents for the scroll grid. Default keeps the legacy behavior: one ingredient per
     * slot. A subclass may return multi-ingredient lists (and mixed roles) so JEI cycles those
     * variants in place (e.g. a scroll family cycling its levels, with an input and output slot).
     */
    protected List<GridSlotSpec> gridSlots(T recipe) {
        return gridItems(recipe).stream()
                .map(stack -> new GridSlotSpec(gridRole(), List.of(stack)))
                .toList();
    }

    /** Focus-aware grid contents. Default keeps the static entry layout. */
    protected List<GridSlotSpec> gridSlots(T recipe, @Nullable ItemStack promoted) {
        return gridSlots(recipe);
    }

    /**
     * Moves the queried item to the first grid slot. Default keeps the legacy behavior: drop any
     * slot showing the same item, then insert the promoted stack itself as a single-slot entry.
     * Subclasses that use variant lists can override to move the whole containing slot instead.
     */
    protected List<GridSlotSpec> arrangeSlots(T recipe, List<GridSlotSpec> slots,
                                              @Nullable ItemStack promoted) {
        if (promoted == null || promoted.isEmpty()) return slots;
        List<GridSlotSpec> result = new ArrayList<>(slots);
        result.removeIf(spec -> spec.variants().stream().anyMatch(s -> ItemStack.isSameItem(s, promoted)));
        result.add(0, new GridSlotSpec(gridRole(), List.of(promoted)));
        return result;
    }

    @Override
    public void createRecipeExtras(IRecipeExtrasBuilder builder, T recipe, IFocusGroup focuses) {
        IRecipeSlotDrawablesView slots = builder.getRecipeSlots();
        // Never hand the big top slot to the scroll grid: when the grid uses the same role (e.g.
        // INPUT on the Arcane Anvil page) an unfiltered lookup would sweep the ink slot into the
        // grid and move it away from its fixed (5,5) position.
        List<IRecipeSlotDrawable> gridSlots = slots.getSlots().stream()
                .filter(this::isGridSlot)
                .toList();
        IScrollGridWidget grid = builder.addScrollGridWidget(gridSlots, COLUMNS, gridRows);
        grid.setPosition(0, GRID_Y);
    }

    /** Whether a slot belongs to the scroll grid (default: everything except the big top slot). */
    protected boolean isGridSlot(IRecipeSlotDrawable slot) {
        return !MERGED_TOP_SLOT_NAME.equals(slot.getSlotName().orElse(null));
    }

    @Override
    public void draw(T recipe, IRecipeSlotsView recipeSlotsView, GuiGraphics guiGraphics, double mouseX, double mouseY) {
        Font font = Minecraft.getInstance().font;
        Component name = boldLabel(recipe);
        guiGraphics.drawString(font, name, LABEL_X, LABEL_Y, labelColor(recipe), labelShadow(recipe));
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, T recipe, IRecipeSlotsView recipeSlotsView, double mouseX, double mouseY) {
        if (isLabelHovered(recipe, mouseX, mouseY)) {
            tooltip.add(tooltipText(recipe));
        }
    }

    /** Shared hit test: the right-click description editor uses the same area as the label tooltip. */
    public boolean isLabelHovered(T recipe, double localX, double localY) {
        Component name = boldLabel(recipe);
        int textWidth = Minecraft.getInstance().font.width(name);
        return localX >= LABEL_X && localX <= LABEL_X + textWidth
                && localY >= LABEL_Y && localY <= LABEL_Y + Minecraft.getInstance().font.lineHeight;
    }

    private Component boldLabel(T recipe) {
        return label(recipe).copy().withStyle(ChatFormatting.BOLD);
    }

    /** Copies each stack and sets its damage to half of max durability, for repair-page previews. */
    protected static List<ItemStack> halfDamaged(List<ItemStack> stacks) {
        return stacks.stream().map(AbstractMergedInfoCategory::halfDamaged).toList();
    }

    protected static ItemStack halfDamaged(ItemStack stack) {
        ItemStack copy = stack.copy();
        if (copy.isDamageableItem()) {
            copy.setDamageValue(copy.getMaxDamage() / 2);
        }
        return copy;
    }
}
