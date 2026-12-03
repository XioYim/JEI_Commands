package com.xioyim.jeicommands;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.vanilla.IJeiAnvilRecipe;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.core.registries.BuiltInRegistries;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * One JEI tab ("铁砧功能速查") covering everything the vanilla anvil category currently spreads
 * across hundreds of pages: one entry per enchantment (book cycling through all its levels, grid
 * of every item it can enchant below), one entry per repair material, and one entry for
 * "combine two of the same damaged item".
 *
 * The enchant entries are built from the item/enchantment registries directly. The repair entries
 * are derived from every anvil recipe currently registered with JEI (built after all plugins'
 * registerRecipes() have run, so they're added at onRuntimeAvailable time instead), filtered by
 * shape rather than by UID or namespace — see {@link #isRepairShaped} — so repair-shaped anvil
 * recipes added by any mod are picked up automatically, not just vanilla's.
 *
 * This does not touch the vanilla anvil category yet; it's a standalone test page.
 */
public class JeiAnvilInfoCategory extends AbstractMergedInfoCategory<JeiAnvilInfoCategory.Entry> {

    public static final RecipeType<Entry> RECIPE_TYPE =
            RecipeType.create(JeiCommandsMod.MOD_ID, "anvil_info", Entry.class);

    private static final int GRID_ROWS = 4;

    @Nullable
    private static List<Entry> cachedEnchantEntries;

    /** Repair/self-repair entries from the last runtime build; used by the Right Ctrl lookup fallback. */
    @Nullable
    private static List<Entry> cachedRepairEntries;

    public static List<Entry> getCachedEnchantEntries() {
        if (cachedEnchantEntries == null) {
            cachedEnchantEntries = buildEnchantEntries();
        }
        return cachedEnchantEntries;
    }

    /** {@code enchantment} is non-null only for enchant entries — used to keep the grid's bookmarked item in sync with the currently cycling level. */
    public record Entry(
            List<ItemStack> topItems,
            List<ItemStack> gridItems,
            Component label,
            Component tooltipText,
            @Nullable Holder<Enchantment> enchantment
    ) {}

    public JeiAnvilInfoCategory(IGuiHelper guiHelper) {
        super(
                RECIPE_TYPE,
                Component.translatable("jei_commands.anvil_info.title"),
                guiHelper.createDrawableItemLike(Items.ANVIL),
                GRID_ROWS
        );
    }

    /** Scans every registered enchantment and every registered item to build one merged entry per enchantment. */
    public static List<Entry> buildEnchantEntries() {
        List<Entry> entries = new ArrayList<>();
        var client = Minecraft.getInstance();
        if (client.level == null) return entries;
        var enchantments = client.level.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        for (Holder.Reference<Enchantment> enchantment : enchantments.holders().toList()) {
            if (enchantment.value().getMaxLevel() < 1) continue;

            List<ItemStack> books = IntStream.rangeClosed(1, enchantment.value().getMaxLevel())
                    .mapToObj(level -> {
                        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
                        ItemEnchantments.Mutable stored = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                        stored.set(enchantment, level);
                        book.set(DataComponents.STORED_ENCHANTMENTS, stored.toImmutable());
                        return book;
                    })
                    .toList();

            List<ItemStack> supported = new ArrayList<>();
            for (Item item : BuiltInRegistries.ITEM) {
                ItemStack stack = new ItemStack(item);
                if (stack.isEmpty() || !stack.isEnchantable()) continue;
                try {
                    if (enchantment.value().canEnchant(stack)) {
                        supported.add(stack);
                    }
                } catch (RuntimeException e) {
                    JeiCommandsMod.LOGGER.warn("[JeiAnvilInfo] canEnchant failed for {} on {}",
                            enchantment.getRegisteredName(), stack.getItem(), e);
                }
            }

            if (!supported.isEmpty()) {
                entries.add(new Entry(
                        books,
                        supported,
                        enchantment.value().description(),
                        enchantmentDescription(enchantment),
                        enchantment
                ));
            }
        }
        cachedEnchantEntries = entries;
        return entries;
    }

    /**
     * Looks up an enchantment's effect description using the same lang key convention as the
     * "Enchantment Descriptions" mod (net.darkhax.enchdesc): {@code <description_id>.desc},
     * falling back to {@code <description_id>.description}. This is a soft/read-only compat —
     * if that mod (or anything else shipping lang entries in this format) isn't installed, or
     * doesn't cover this particular enchantment, falls back to our own placeholder text.
     */
    private static Component enchantmentDescription(Holder<Enchantment> enchantment) {
        String descKey = enchantmentDescriptionKey(enchantment);
        if (descKey == null) {
            return Component.translatable("jei_commands.enchant_info.description_placeholder");
        }
        // Overrides win over the original .desc/.description text (F11). Read on every call so an
        // edit applied while JEI is open shows up immediately without rebuilding the cached entry.
        String override = DescOverrideStore.get(descKey);
        if (override != null) return Component.literal(override);
        return Component.translatable(descKey);
    }

    /**
     * Shared with {@link DescEditHitTester}: the exact lang key an enchantment's description uses.
     * Both the tooltip and the right-click editor must resolve the same key or they edit one line
     * while showing another. Returns {@code null} when neither convention exists.
     */
    @Nullable
    public static String enchantmentDescriptionKey(Holder<Enchantment> enchantment) {
        var description = enchantment.value().description();
        String baseKey = description.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents translated
                ? translated.getKey() : description.getString();
        String descKey = baseKey + ".desc";
        if (!I18n.exists(descKey)) {
            String altKey = baseKey + ".description";
            if (I18n.exists(altKey)) descKey = altKey;
            else return null;
        }
        return descKey;
    }

    /**
     * True if this anvil recipe's shape is a genuine repair: same item on the left and in the
     * output, and durability actually decreases. This is what distinguishes real repairs from
     * anything else that happens to share an item type between input and output — enchanting
     * (item unchanged, only NBT), Quark's Ancient Tome overleveling (books aren't damageable),
     * Primal's helmet-decoration recipes (damage untouched) — none of those reduce damage, so
     * they're correctly left alone here regardless of which mod added them.
     */
    private static boolean isRepairShaped(IJeiAnvilRecipe r) {
        List<ItemStack> left = r.getLeftInputs();
        List<ItemStack> out = r.getOutputs();
        if (left.size() != 1 || out.size() != 1) return false;

        ItemStack l = left.get(0);
        ItemStack o = out.get(0);
        return l.getItem() == o.getItem()
                && l.isDamageableItem() && o.isDamageableItem()
                && l.getDamageValue() > o.getDamageValue();
    }

    /** True if this anvil recipe is a vanilla-shaped "tool + enchanted book" recipe (book on the right). */
    private static boolean isVanillaEnchantShaped(IJeiAnvilRecipe r) {
        List<ItemStack> right = r.getRightInputs();
        return !right.isEmpty() && right.get(0).getItem() == Items.ENCHANTED_BOOK;
    }

    /**
     * Anvil recipes this tab already covers, so they can be hidden from the vanilla anvil page
     * instead of showing up twice. Only covers vanilla-shaped "tool + book" enchant recipes and
     * anything {@link #isRepairShaped} — mod-specific recipes we don't have a merged view for
     * (Quark's Ancient Tome overleveling, Primal's helmet decorations, etc.) are left alone.
     */
    public static List<IJeiAnvilRecipe> recipesToHide(List<IJeiAnvilRecipe> anvilRecipes) {
        List<IJeiAnvilRecipe> toHide = new ArrayList<>();
        for (IJeiAnvilRecipe r : anvilRecipes) {
            if (isVanillaEnchantShaped(r) || isRepairShaped(r)) {
                toHide.add(r);
            }
        }
        return toHide;
    }

    /**
     * One entry per repair material plus one entry for "combine two of the same damaged item",
     * detected structurally (see {@link #isRepairShaped}) rather than by UID, so any mod's
     * repair-shaped anvil recipes — not just vanilla's — get picked up automatically.
     */
    public static List<Entry> buildRepairEntries(List<IJeiAnvilRecipe> anvilRecipes) {
        Map<String, List<ItemStack>> materialByKey = new LinkedHashMap<>();
        Map<String, List<ItemStack>> repairablesByKey = new LinkedHashMap<>();
        Map<String, ItemStack> selfRepairByItemId = new LinkedHashMap<>();

        for (IJeiAnvilRecipe r : anvilRecipes) {
            if (!isRepairShaped(r)) continue;

            ItemStack left = r.getLeftInputs().get(0);
            List<ItemStack> right = r.getRightInputs();
            if (right.isEmpty()) continue;

            if (right.size() == 1 && right.get(0).getItem() == left.getItem()) {
                String id = String.valueOf(BuiltInRegistries.ITEM.getKey(left.getItem()));
                selfRepairByItemId.putIfAbsent(id, new ItemStack(left.getItem()));
            } else {
                String key = itemListKey(right);
                materialByKey.putIfAbsent(key, right);
                repairablesByKey.computeIfAbsent(key, k -> new ArrayList<>())
                        .add(new ItemStack(left.getItem()));
            }
        }

        List<Entry> entries = new ArrayList<>();
        for (String key : materialByKey.keySet()) {
            entries.add(new Entry(
                    materialByKey.get(key),
                    halfDamaged(repairablesByKey.get(key)),
                    Component.translatable("jei_commands.repair_material_info.title"),
                    Component.translatable("jei_commands.repair_material_info.description_placeholder"),
                    null
            ));
        }

        if (!selfRepairByItemId.isEmpty()) {
            List<ItemStack> tools = halfDamaged(new ArrayList<>(selfRepairByItemId.values()));
            entries.add(new Entry(
                    tools,
                    tools,
                    Component.translatable("jei_commands.tool_repair_info.title"),
                    Component.translatable("jei_commands.tool_repair_info.description_placeholder"),
                    null
            ));
        }

        cachedRepairEntries = entries;
        return entries;
    }

    /**
     * Repair entries whose preview set contains {@code item} — either as a repair material (top
     * slot) or as a repairable item (grid). Lets the Right Ctrl lookup answer "how do I repair
     * this / what does this material repair" for any mod's anvil repair recipes, e.g. Iron's
     * Spells armor and weapons.
     */
    public static List<Entry> findRepairEntriesFor(Item item) {
        if (cachedRepairEntries == null || cachedRepairEntries.isEmpty()) return List.of();
        List<Entry> out = new ArrayList<>();
        for (Entry e : cachedRepairEntries) {
            if (containsItem(e.topItems(), item) || containsItem(e.gridItems(), item)) {
                out.add(e);
            }
        }
        return out;
    }

    /** True when {@code item} is the repair material (top slot) of at least one of these entries. */
    public static boolean isMaterialSide(List<Entry> entries, Item item) {
        for (Entry e : entries) {
            if (containsItem(e.topItems(), item)) return true;
        }
        return false;
    }

    private static boolean containsItem(List<ItemStack> stacks, Item item) {
        for (ItemStack stack : stacks) {
            if (stack.getItem() == item) return true;
        }
        return false;
    }

    private static String itemListKey(List<ItemStack> stacks) {
        return stacks.stream()
                .map(s -> String.valueOf(BuiltInRegistries.ITEM.getKey(s.getItem())))
                .sorted()
                .collect(Collectors.joining(","));
    }

    @Override
    protected List<ItemStack> topItems(Entry entry) {
        return entry.topItems();
    }

    @Override
    protected List<ItemStack> gridItems(Entry entry) {
        return entry.gridItems();
    }

    @Override
    protected Component label(Entry entry) {
        return entry.label();
    }

    @Override
    protected Component tooltipText(Entry entry) {
        // F11: rebuild the enchant description from the current override map every time; the
        // cached entry.tooltipText() would keep showing the pre-edit text after a right-click save.
        if (entry.enchantment() != null) return enchantmentDescription(entry.enchantment());
        return entry.tooltipText();
    }

    /**
     * 附魔条目 tooltip 按药水效果页的四段结构拼：着色标题 / 白色正文 / 空行 / 灰斜体右键提示。
     * <p>标题用 {@link #label(Entry)} 同款文本 + {@link #labelColor(Entry)} 同款颜色（默认深青）
     * + 加粗，与页面 label 和药水页「列表色 = tooltip 标题色」的规矩一致；正文从 override / lang
     * key 现取现拆行，保留「右键保存即时生效」。只有 {@code enchantment != null} 且 lang key 非 null
     * 才走这套结构，其余条目仍由父类给原样 tooltip，避免假提示。</p>
     */
    @Override
    public void getTooltip(ITooltipBuilder tooltip, Entry recipe, IRecipeSlotsView recipeSlotsView,
                           double mouseX, double mouseY) {
        String key = recipe.enchantment() == null ? null : enchantmentDescriptionKey(recipe.enchantment());
        if (key == null || !isLabelHovered(recipe, mouseX, mouseY)) {
            super.getTooltip(tooltip, recipe, recipeSlotsView, mouseX, mouseY);
            return;
        }

        tooltip.add(label(recipe).copy().withStyle(
                style -> style.withColor(TextColor.fromRgb(labelColor(recipe))).withBold(true)));

        String override = DescOverrideStore.get(key);
        String body = override != null ? override : I18n.get(key);
        for (String line : body.split("\n", -1)) {
            tooltip.add(Component.literal(line).withStyle(ChatFormatting.WHITE));
        }

        tooltip.add(JeedEffectTooltipText.BLANK);
        tooltip.add(JeedEffectTooltipText.EDIT_HINT);
    }

    /**
     * For enchant entries only: keeps the grid's plain items in sync with whichever level is
     * currently cycling in the top book slot, so bookmarking an item from the grid (JEI reads a
     * slot's "displayed ingredient") picks up the enchantment + level on screen at that moment.
     */
    @Override
    public void onDisplayedIngredientsUpdate(Entry entry, List<IRecipeSlotDrawable> recipeSlots, IFocusGroup focuses) {
        if (entry.enchantment() == null) return;

        IRecipeSlotDrawable topSlot = null;
        List<IRecipeSlotDrawable> gridSlots = new ArrayList<>();
        for (IRecipeSlotDrawable slot : recipeSlots) {
            if (slot.getRole() == RecipeIngredientRole.INPUT) {
                topSlot = slot;
            } else if (slot.getRole() == RecipeIngredientRole.OUTPUT) {
                gridSlots.add(slot);
            }
        }
        if (topSlot == null) return;

        Optional<ItemStack> currentBook = topSlot.getDisplayedIngredient(VanillaTypes.ITEM_STACK);
        if (currentBook.isEmpty()) return;
        ItemEnchantments enchantments = currentBook.get().getOrDefault(
                DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (enchantments.isEmpty()) return;

        for (IRecipeSlotDrawable slot : gridSlots) {
            Optional<ItemStack> plain = slot.getDisplayedIngredient(VanillaTypes.ITEM_STACK);
            if (plain.isEmpty()) continue;
            ItemStack enchanted = plain.get().copy();
            enchanted.set(DataComponents.ENCHANTMENTS, enchantments);
            slot.createDisplayOverrides().addItemStack(enchanted);
        }
    }
}
