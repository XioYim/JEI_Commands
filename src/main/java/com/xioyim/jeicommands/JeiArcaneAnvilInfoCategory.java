package com.xioyim.jeicommands;

import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.ModList;
import net.minecraft.core.registries.BuiltInRegistries;
import io.redspace.ironsspellbooks.api.spells.ISpellContainer;
import io.redspace.ironsspellbooks.api.spells.SpellData;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.item.curios.AffinityData;
import io.redspace.ironsspellbooks.registries.ComponentRegistry;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Dedicated JEI tab for Iron's Spells' Arcane Anvil: "奥术铁砧速查". It groups scroll upgrades by
 * ink, lists affinity rings and upgrade-orb equipment, and provides a mutual-support page derived
 * from Iron's real Imbue recipes.
 *
 * <p>Data is read from Iron's own generated JEI recipes instead of re-implementing its spell/rarity
 * logic, so mods that extend Iron's spells/scrolls appear automatically. No compile-time
 * dependency on Iron's classes is required.</p>
 *
 * <p>Ink/ring/orb cells keep their recipe ingredients as INPUT slots and draw upgraded scrolls via
 * display overrides. A hidden OUTPUT claims scrolls from level 2 up, so R opens the ink page and
 * freezes one level <em>down</em> while a lower real level exists (source chain 5→4→3→2→1 for normal
 * spells); level 1 stays unclaimed for Iron's {@code scroll_forge} page. A spell whose real minimum
 * is above 1 is claimed at that base-only starting level and freezes there. U lookups for any
 * scroll/equipment with an Imbue relationship are routed exclusively to the mutual-support page
 * instead of these cells.</p>
 */
public class JeiArcaneAnvilInfoCategory extends AbstractMergedInfoCategory<JeiArcaneAnvilInfoCategory.Entry> {

    public static final RecipeType<Entry> RECIPE_TYPE =
            RecipeType.create(JeiCommandsMod.MOD_ID, "arcane_anvil_info", Entry.class);

    private static final int GRID_ROWS = 4;

    private static final String IRONS_NAMESPACE = "irons_spellbooks";
    private static final String ARCANE_ANVIL_PATH = "arcane_anvil";
    private static final String SCROLL_PATH = "scroll";
    private static final String AFFINITY_RING_PATH = "affinity_ring";

    /** Schools for the example rings in the big slot (all carry empty NBT — no spell effect). */
    private static final String[] RING_SCHOOLS = {
            "fire", "ice", "lightning", "holy", "ender", "blood", "evocation", "nature", "eldritch"
    };

    /** Fixed display order; unknown inks (future addons) are appended afterwards. */
    private static final String[] INK_PATHS = {
            "common_ink", "uncommon_ink", "rare_ink", "epic_ink", "legendary_ink"
    };

    /**
     * Label colors copied from Iron's {@code SpellRarity} display colors (GRAY / GREEN / AQUA /
     * LIGHT_PURPLE / GOLD) so the tab matches the mod's own rarity styling.
     */
    private static int inkColor(String inkPath) {
        return switch (inkPath) {
            case "common_ink" -> 0xFFAAAAAA;
            case "uncommon_ink" -> 0xFF55FF55;
            case "rare_ink" -> 0xFF55FFFF;
            case "epic_ink" -> 0xFFFF55FF;
            case "legendary_ink" -> 0xFFFFAA00;
            default -> 0xFF00AAAA;
        };
    }

    // Scroll spell data layout (irons_spellbooks API, read as plain NBT).
    private static final String SPELL_CONTAINER_TAG = "irons_spellbooks:spell_container";
    private static final String SPELL_DATA_TAG = "data";
    private static final String SPELL_ID_TAG = "id";
    private static final String SPELL_LEVEL_TAG = "level";
    private static final String UPGRADE_ORB_TYPE_TAG = "irons_spellbooks:upgrade_orb_type";

    /** School display order (paths of {@code irons_spellbooks:<school>}); unknown schools go last. */
    private static final String[] SCHOOL_ORDER = {
            "fire", "ice", "lightning", "holy", "ender", "blood", "evocation", "nature", "eldritch"
    };

    private static final Map<String, String> SPELL_SCHOOL_CACHE = new HashMap<>();

    /** Runtime-built entries, also used by {@link JeiArcaneAnvilRecipePlugin} for R/U lookups. */
    private static volatile List<Entry> cachedEntries = List.of();

    /**
     * Iron's recipes that the built entries actually show. The /jeic "proxy" switch hides exactly
     * this set, so anything we could not express stays visible on the original page.
     */
    private static volatile List<Object> coveredRecipes = List.of();

    /**
     * Iron's recipes whose own data is incomplete — {@code getRecipeItems()} throws, so JEI can only
     * render them as the red "该配方已崩溃" box. They belong to no page (we cannot read them either),
     * so the proxy hides them as well: keeping them would only produce crash entries on the original
     * tab. Not used when the proxy is off (vanilla behaviour stays untouched).
     */
    private static volatile List<Object> unrenderableRecipes = List.of();

    /** Runtime index of Iron's real Imbue recipes, used only by the mutual-support page. */
    private static volatile SupportIndex supportIndex = SupportIndex.EMPTY;

    /** REMOVE 模式的注册期快照：保留被过滤前的原版配方，供速查页继续构建。 */
    private static final Object REGISTRATION_LOCK = new Object();
    private static final List<Object> registrationRecipes = new ArrayList<>();
    private static final Set<Object> registrationCovered =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private static WeakReference<Object> registrationOwner = new WeakReference<>(null);
    private static volatile boolean registrationFiltered;

    public static List<Entry> getCachedEntries() {
        return cachedEntries;
    }

    public static List<Object> getCoveredRecipes() {
        return coveredRecipes;
    }

    /** Recipes JEI cannot render at all; the proxy hides these too, see {@link #unrenderableRecipes}. */
    public static List<Object> getUnrenderableRecipes() {
        return unrenderableRecipes;
    }

    /**
     * Equipment that can imbue the focused scroll, or scrolls the focused equipment can imbue.
     *
     * <p>The index stores registry ids and one shared template per distinct scroll instead of a
     * full ItemStack per relation; every returned stack is a fresh copy, so callers may keep or
     * mutate it without corrupting the index.</p>
     */
    public static List<ItemStack> supportTargets(@Nullable ItemStack focused) {
        if (focused == null || focused.isEmpty()) return List.of();
        SupportIndex index = supportIndex;
        if (isScroll(focused)) {
            SpellRef spell = readSpell(focused);
            if (spell != null) {
                for (SpellEquipment link : index.bySpell()) {
                    if (spell.spellId.equals(link.spellId())) {
                        List<ItemStack> out = new ArrayList<>(link.equipmentIds().size());
                        for (String id : link.equipmentIds()) {
                            ItemStack stack = equipmentById(id);
                            if (stack != null) out.add(stack);
                        }
                        return List.copyOf(out);
                    }
                }
            }
            return List.of();
        }
        // Equipment is matched by registry id, not by its NBT: damaged or already-imbued gear may
        // carry spell data of its own and must still resolve to the scrolls it can be imbued with.
        String equipmentId = itemId(focused);
        if (equipmentId == null) return List.of();
        for (EquipmentScrolls link : index.byEquipment()) {
            if (equipmentId.equals(link.equipmentId())) {
                List<ItemStack> out = new ArrayList<>(link.scrollKeys().size());
                for (String key : link.scrollKeys()) {
                    ItemStack template = index.scrollTemplates().get(key);
                    if (template != null) out.add(template.copy());
                }
                return List.copyOf(out);
            }
        }
        return List.of();
    }

    /** Presence check only: never builds stacks, so it is safe to call on every focus test. */
    public static boolean isSupportTarget(@Nullable ItemStack focused) {
        if (focused == null || focused.isEmpty()) return false;
        SupportIndex index = supportIndex;
        if (isScroll(focused)) {
            SpellRef spell = readSpell(focused);
            if (spell == null) return false;
            for (SpellEquipment link : index.bySpell()) {
                if (spell.spellId.equals(link.spellId())) return !link.equipmentIds().isEmpty();
            }
            return false;
        }
        String equipmentId = itemId(focused);
        if (equipmentId == null) return false;
        for (EquipmentScrolls link : index.byEquipment()) {
            if (equipmentId.equals(link.equipmentId())) return !link.scrollKeys().isEmpty();
        }
        return false;
    }

    /** Rebuilds the plain, NBT-free equipment stack the index used to store once per relation. */
    @Nullable
    private static ItemStack equipmentById(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return null;
        var item = BuiltInRegistries.ITEM.get(rl);
        return item == null ? null : new ItemStack(item);
    }

    /** Mixin 注册入口：累积原版配方并返回本批应过滤的身份集合。 */
    public static List<Object> captureRegistrationRecipes(Object owner, List<?> recipes) {
        synchronized (REGISTRATION_LOCK) {
            if (registrationOwner.get() != owner) {
                registrationRecipes.clear();
                registrationCovered.clear();
                registrationOwner = new WeakReference<>(owner);
                registrationFiltered = ArcaneAnvilPageConfig.isRemoveRegistered();
                // 这一代索引已按当前 support_index / remove_registered 建出来（下面就走 collectRecipes），
                // 两个值都算生效。与主线（1.20.1）同规格：注册期盖两个，collect 只盖 support_index。
                ArcaneAnvilPageConfig.markApplied();
            }
            if (!registrationFiltered) return List.of();

            List<Object> batch = new ArrayList<>(recipes);
            registrationRecipes.addAll(batch);
            try {
                // 注册期没有 runtime/category，只使用反射读取；失败即保持原样，避免误删。
                CollectionResult result = collectRecipes(null, null, batch, false, true);
                registrationCovered.addAll(result.covered());
            } catch (RuntimeException e) {
                JeiCommandsMod.LOGGER.warn("[ArcaneAnvilInfo] Registration snapshot failed open for {} recipes: {}",
                        batch.size(), e.getMessage());
            }
            return List.copyOf(registrationCovered);
        }
    }

    @Nullable
    private static List<Object> registrationSnapshot() {
        synchronized (REGISTRATION_LOCK) {
            return registrationFiltered && registrationOwner.get() != null
                    ? List.copyOf(registrationRecipes)
                    : null;
        }
    }

    /** 当前 JEI 注册代是否确实省略了原版配方；用于 OFF 状态下的准确提示。 */
    public static boolean hasMissingRegisteredRecipes() {
        synchronized (REGISTRATION_LOCK) {
            return registrationFiltered && !registrationCovered.isEmpty();
        }
    }

    private static void clearRuntimeCache() {
        cachedEntries = List.of();
        coveredRecipes = List.of();
        unrenderableRecipes = List.of();
        supportIndex = SupportIndex.EMPTY;
    }

    public static void clearCache() {
        clearRuntimeCache();
        synchronized (REGISTRATION_LOCK) {
            registrationRecipes.clear();
            registrationCovered.clear();
            registrationOwner = new WeakReference<>(null);
            registrationFiltered = false;
        }
    }

    /**
     * Rebuilds this tab after a config switch changed which entries are collected. Hides the old
     * recipe objects (our own type, so no other mod is affected) and adds a fresh set.
     */
    public static void refresh(@Nullable IJeiRuntime runtime) {
        if (runtime == null) return;
        List<Entry> old = cachedEntries;
        if (!old.isEmpty()) {
            runtime.getRecipeManager().hideRecipes(RECIPE_TYPE, old);
        }
        // 只清展示缓存，保留注册期快照；否则 REMOVE 模式下刷新会丢掉被过滤的原版配方。
        clearRuntimeCache();
        runtime.getRecipeManager().addRecipes(RECIPE_TYPE, collect(runtime));
    }

    /** Visible grid slots name (suffixed with "#<cellIndex>") / hidden match-only slot name. */
    private static final String GRID_VISIBLE = "arcaneGridVisible";
    private static final String GRID_MATCH = "arcaneGridMatch";

    /** 75% transparent red: the "this is the item you queried" background under a slot. */
    private static final IDrawable HIGHLIGHT_BG = new IDrawable() {
        @Override
        public int getWidth() {
            return SLOT;
        }

        @Override
        public int getHeight() {
            return SLOT;
        }

        @Override
        public void draw(GuiGraphics guiGraphics, int xOffset, int yOffset) {
            guiGraphics.fill(xOffset, yOffset, xOffset + SLOT, yOffset + SLOT, 0xBFFF0000);
        }
    };

    private static String visibleSlotName(int cellIndex) {
        return GRID_VISIBLE + "#" + cellIndex;
    }

    /** Cell index encoded in a visible grid slot name, or -1 when the slot is not ours. */
    private static int cellIndexOf(@Nullable String slotName) {
        if (slotName == null || !slotName.startsWith(GRID_VISIBLE + "#")) return -1;
        try {
            return Integer.parseInt(slotName.substring(GRID_VISIBLE.length() + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * One spell cell. For ink pages: {@code bases} are the underlying INPUT scrolls and
     * {@code upgraded} the visually cycled results. For the ring page: {@code bases} are all scroll
     * levels and {@code matchOutput} is the bound ring used for the hidden OUTPUT match. For the
     * upgrade-orb page {@code matchOutput} repeats the equipment item, which is both input and output.
     */
    public record ScrollCell(List<ItemStack> bases, List<ItemStack> upgraded, @Nullable ItemStack matchOutput) {
        public ScrollCell(List<ItemStack> bases, List<ItemStack> upgraded) {
            this(bases, upgraded, null);
        }
    }

    public enum EntryKind { INK, RINGS, ORBS, SUPPORT }

    /** One page: the ink in the big top slot, then one cell per spell. */
    public record Entry(List<ItemStack> inks,
                        List<ScrollCell> cells,
                        Component label,
                        Component tooltip,
                        int labelColor,
                        EntryKind kind) {}

    public JeiArcaneAnvilInfoCategory(IGuiHelper guiHelper) {
        super(
                RECIPE_TYPE,
                Component.translatable("jei_commands.arcane_anvil_info.title"),
                guiHelper.createDrawableItemStack(iconStack()),
                GRID_ROWS
        );
    }

    private static ItemStack iconStack() {
        Block block = BuiltInRegistries.BLOCK.get(
                JeiCommandsMod.rl(IRONS_NAMESPACE, ARCANE_ANVIL_PATH));
        return block == Blocks.AIR ? new ItemStack(Items.ANVIL) : new ItemStack(block);
    }

    @Override
    protected List<ItemStack> topItems(Entry entry) {
        return entry.inks();
    }

    @Override
    protected List<ItemStack> topItems(Entry entry, @Nullable ItemStack promoted) {
        if (entry.kind() == EntryKind.SUPPORT && promoted != null && !promoted.isEmpty()
                && isSupportTarget(promoted)) {
            return List.of(promoted.copy());
        }
        return topItems(entry);
    }

    /** Unused: this page renders cells through {@link #gridSlots}. */
    @Override
    protected List<ItemStack> gridItems(Entry entry) {
        return List.of();
    }

    @Override
    protected List<GridSlotSpec> gridSlots(Entry entry, @Nullable ItemStack promoted) {
        if (entry.kind() != EntryKind.SUPPORT) return super.gridSlots(entry, promoted);
        List<ItemStack> targets = supportTargets(promoted);
        List<List<ItemStack>> groups = promoted != null && isScroll(promoted)
                ? targets.stream().map(target -> List.of(target.copy())).toList()
                : groupSupportTargets(targets);
        List<GridSlotSpec> specs = new ArrayList<>(groups.size());
        for (List<ItemStack> group : groups) {
            specs.add(new GridSlotSpec(RecipeIngredientRole.INPUT, group));
        }
        return specs;
    }

    /** 装备查询时，同一法术的各级卷轴共用一格，由 JEI 在格内原生轮播。 */
    private static List<List<ItemStack>> groupSupportTargets(List<ItemStack> targets) {
        Map<String, List<ItemStack>> groups = new HashMap<>();
        for (int i = 0; i < targets.size(); i++) {
            ItemStack target = targets.get(i);
            SpellRef spell = readSpell(target);
            String key = spell == null ? "unknown:" + i : "spell:" + spell.spellId;
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(target.copy());
        }

        List<Map.Entry<String, List<ItemStack>>> sorted = new ArrayList<>(groups.entrySet());
        sorted.sort((a, b) -> compareSupportGroupKeys(a.getKey(), b.getKey()));
        List<List<ItemStack>> result = new ArrayList<>(sorted.size());
        for (Map.Entry<String, List<ItemStack>> group : sorted) {
            if (group.getKey().startsWith("spell:")) {
                group.getValue().sort((a, b) -> Integer.compare(supportLevel(a), supportLevel(b)));
            }
            result.add(List.copyOf(group.getValue()));
        }
        return result;
    }

    private static int compareSupportGroupKeys(String keyA, String keyB) {
        boolean unknownA = keyA.startsWith("unknown:");
        boolean unknownB = keyB.startsWith("unknown:");
        if (unknownA != unknownB) return unknownA ? 1 : -1;
        if (unknownA) return keyA.compareTo(keyB);
        return compareSpellIds(keyA.substring("spell:".length()), keyB.substring("spell:".length()));
    }

    private static int supportLevel(ItemStack scroll) {
        SpellRef spell = readSpell(scroll);
        return spell == null ? Integer.MAX_VALUE : spell.level;
    }

    @Override
    protected List<GridSlotSpec> gridSlots(Entry entry) {
        // Cells are always INPUT (the real recipe ingredients); upgraded scrolls are drawn through
        // display overrides only. R lookups are answered by ONE hidden OUTPUT slot per cell, whose
        // contents decide which levels this page takes over from Iron's scroll_forge table
        // (see lookupOutputs): rings / upgrade-orb equipment always, scrolls from level 2 up,
        // including a real starting level that has no lower-level upgrade producer.
        List<GridSlotSpec> specs = new ArrayList<>();
        List<ScrollCell> cells = entry.cells();
        for (int i = 0; i < cells.size(); i++) {
            ScrollCell cell = cells.get(i);
            if (!cell.bases().isEmpty()) {
                specs.add(new GridSlotSpec(RecipeIngredientRole.INPUT, cell.bases(),
                        visibleSlotName(i), false));
            }
            List<ItemStack> claim = lookupOutputs(cell);
            if (!claim.isEmpty()) {
                specs.add(new GridSlotSpec(RecipeIngredientRole.OUTPUT, claim, GRID_MATCH, true));
            }
        }
        return specs;
    }

    /**
     * Stacks this cell answers an R (OUTPUT) lookup with. Rings and upgrade-orb equipment have no
     * recipe of their own, so they are always claimed. Scrolls are claimed from level 2 up: R then
     * walks one level down inside this page (see {@link #stepTarget}) while a lower real level exists.
     * Level 1 stays unclaimed so it keeps opening Iron's {@code scroll_forge} page.
     *
     * <p>A spell whose real minimum level is above 1 only has that starting level in {@code bases}.
     * Claim it when no other cell upgrades it, so R can still open the page and stop at the lowest
     * real level instead of falling through to an unrelated information page.</p>
     */
    public static List<ItemStack> lookupOutputs(ScrollCell cell) {
        ItemStack match = cell.matchOutput();
        if (match != null && !match.isEmpty()) return List.of(match);
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack upgraded : cell.upgraded()) {
            SpellRef ref = readSpell(upgraded);
            if (ref != null && ref.level >= 2) out.add(upgraded);
        }
        for (ItemStack base : cell.bases()) {
            SpellRef ref = readSpell(base);
            if (ref != null && ref.level >= 2 && !isUpgradedStack(base)) out.add(base);
        }
        return List.copyOf(out);
    }

    /** True when any cached ink cell produces this exact scroll as an upgraded result. */
    private static boolean isUpgradedStack(ItemStack target) {
        for (Entry entry : cachedEntries) {
            for (ScrollCell cell : entry.cells()) {
                if (containsSameStack(cell.upgraded(), target)) return true;
            }
        }
        return false;
    }

    /** Shared R-output predicate for the recipe plugin and JEI focus prioritization. */
    public static boolean isLookupOutput(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        for (Entry entry : cachedEntries) {
            for (ScrollCell cell : entry.cells()) {
                if (containsSameStack(lookupOutputs(cell), stack)) return true;
            }
        }
        return false;
    }

    /**
     * R on a claimed output must land on this tab even when Iron's {@code scroll_forge} also matches
     * the same high-level initial scroll. Level-1 scrolls are not claimed, so their original route is
     * unchanged.
     */
    public static boolean shouldPrioritizeFocus(IFocusGroup focuses) {
        for (IFocus<?> focus : focuses.getAllFocuses()) {
            if (focus.getRole() != RecipeIngredientRole.OUTPUT) continue;
            if (focus.getTypedValue().getIngredient() instanceof ItemStack stack
                    && isLookupOutput(stack)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ink pages: keep the base scrolls as the real (INPUT) ingredients and display all upgraded
     * scrolls through JEI's own cycler. Multiple override stacks are required — a single one would
     * freeze the slot. This runs in the official update hook (not createRecipeExtras) so JEI's
     * click / focus machinery keeps working and a second right-click lookup is not swallowed.
     *
     * <p>When the player queried an item with R, the matching ink cell is frozen on the <em>stepped</em>
     * level instead of the queried one: R walks one level down the chain (source). U on supported
     * scrolls is handled by the mutual-support page, so no U step is performed here. The ring page
     * ({@code matchOutput != null}) never freezes — the visible slot holds scrolls, not the ring.</p>
     */
    @Override
    public void onDisplayedIngredientsUpdate(Entry entry, List<IRecipeSlotDrawable> recipeSlots,
                                             IFocusGroup focuses) {
        if (entry.kind() == EntryKind.SUPPORT) return;
        ItemStack focused = extractPromotedItem(focuses);
        // Freezing / chain-stepping is always on: the page is now the R entry for level 2 and up, so
        // an opened page must show which level JEI jumped to. Only the red background and the solo
        // layout stay behind the proxy switch.
        int highlighted = focusCellIndex(entry, focused);
        ItemStack marked = highlighted < 0
                ? focused
                : stepTarget(entry, focused, focusRole(focuses, focused), highlighted);

        for (IRecipeSlotDrawable slot : recipeSlots) {
            int index = cellIndexOf(slot.getSlotName().orElse(null));
            if (index < 0 || index >= entry.cells().size()) continue;

            ScrollCell cell = entry.cells().get(index);
            slot.clearDisplayOverrides();
            if (index == highlighted) {
                slot.createDisplayOverrides().addItemStacks(List.of(marked));
                continue;
            }
            if (cell.matchOutput() != null || cell.upgraded().isEmpty()) continue;
            slot.createDisplayOverrides().addItemStacks(cell.upgraded());
        }
    }

    /**
     * One step along the upgrade chain: R (OUTPUT focus) lands on the level below the queried
     * scroll, U (INPUT focus) on the level above it. Falls back to the queried stack when the chain
     * has no such neighbour (level 1 downward, max level upward, or a real minimum above 1) or the
     * cell is not a scroll cell.
     */
    private static ItemStack stepTarget(Entry entry, ItemStack focused,
                                        @Nullable RecipeIngredientRole role, int cellIndex) {
        if (focused == null || focused.isEmpty() || role == null) return focused;
        ScrollCell cell = entry.cells().get(cellIndex);
        if (cell.upgraded().isEmpty()) return focused;
        SpellRef ref = readSpell(focused);
        if (ref == null) return focused;

        int target = role == RecipeIngredientRole.OUTPUT ? ref.level - 1 : ref.level + 1;
        if (target <= 0) return focused;
        ItemStack found = findByLevel(cell.bases(), ref.spellId, target);
        if (found == null) found = findByLevel(cell.upgraded(), ref.spellId, target);
        return found == null ? focused : found;
    }

    /** Role of the focus that carries {@code focused}: OUTPUT for R, INPUT for U. */
    @Nullable
    private static RecipeIngredientRole focusRole(IFocusGroup focuses, @Nullable ItemStack focused) {
        if (focused == null || focused.isEmpty()) return null;
        for (IFocus<?> focus : focuses.getAllFocuses()) {
            RecipeIngredientRole role = focus.getRole();
            if (role != RecipeIngredientRole.INPUT && role != RecipeIngredientRole.OUTPUT) continue;
            if (focus.getTypedValue().getIngredient() instanceof ItemStack stack
                    && ItemStack.isSameItemSameComponents(stack, focused)) {
                return role;
            }
        }
        return null;
    }

    @Nullable
    private static ItemStack findByLevel(List<ItemStack> stacks, String spellId, int level) {
        for (ItemStack stack : stacks) {
            SpellRef ref = readSpell(stack);
            if (ref != null && ref.level == level && ref.spellId.equals(spellId)) return stack;
        }
        return null;
    }

    /** Hidden match-only slots stay out of the visible scroll grid. */
    @Override
    protected boolean isGridSlot(IRecipeSlotDrawable slot) {
        String name = slot.getSlotName().orElse(null);
        return !MERGED_TOP_SLOT_NAME.equals(name) && !GRID_MATCH.equals(name);
    }

    /**
     * Solo mode: drop every cell except the queried one. Hidden match-only slots are kept so R
     * lookups still work. With no match (querying an ink / orb / ring) the normal layout wins —
     * otherwise the page would open empty.
     */
    @Override
    protected List<GridSlotSpec> slotsForLayout(Entry entry, List<GridSlotSpec> slots,
                                                @Nullable ItemStack promoted) {
        if (entry.kind() == EntryKind.SUPPORT) return slots;
        if (!isSoloActive()) return slots;
        int index = focusCellIndex(entry, promoted);
        if (index < 0) return slots;

        List<GridSlotSpec> kept = new ArrayList<>();
        for (GridSlotSpec spec : slots) {
            if (spec.hidden() || visibleSlotName(index).equals(spec.slotName())) {
                kept.add(spec);
            }
        }
        return kept;
    }

    /** Highlight mode: red background under the cell that holds the queried stack. */
    @Override
    protected IDrawable slotBackground(Entry entry, GridSlotSpec spec, @Nullable ItemStack promoted) {
        if (entry.kind() == EntryKind.SUPPORT) return null;
        if (!isHighlightActive() || spec.hidden()) return null;
        int index = focusCellIndex(entry, promoted);
        if (index < 0) return null;
        return visibleSlotName(index).equals(spec.slotName()) ? HIGHLIGHT_BG : null;
    }

    /** Display modes only exist while the proxy switch is on. */
    private static boolean displayModeActive() {
        return ArcaneAnvilPageConfig.isProxy();
    }

    private static boolean isSoloActive() {
        return displayModeActive() && ArcaneAnvilPageConfig.getDisplayMode()
                == ArcaneAnvilPageConfig.DisplayMode.SOLO;
    }

    private static boolean isHighlightActive() {
        return displayModeActive() && ArcaneAnvilPageConfig.getDisplayMode()
                == ArcaneAnvilPageConfig.DisplayMode.HIGHLIGHT;
    }

    /**
     * Cell holding the queried stack, or -1. NBT-sensitive: the whole point is telling one scroll
     * level from another, which {@code isSameItem} cannot do. Rings are deliberately excluded —
     * they live in a hidden OUTPUT slot, not in the visible cell.
     */
    private static int focusCellIndex(Entry entry, @Nullable ItemStack focused) {
        if (focused == null || focused.isEmpty()) return -1;
        List<ScrollCell> cells = entry.cells();
        for (int i = 0; i < cells.size(); i++) {
            ScrollCell cell = cells.get(i);
            if (containsSameStack(cell.bases(), focused) || containsSameStack(cell.upgraded(), focused)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean containsSameStack(List<ItemStack> stacks, ItemStack target) {
        for (ItemStack stack : stacks) {
            if (ItemStack.isSameItemSameComponents(stack, target)) return true;
        }
        return false;
    }

    @Override
    protected Component label(Entry entry) {
        return entry.label();
    }

    @Override
    protected Component tooltipText(Entry entry) {
        return entry.tooltip();
    }

    @Override
    protected int labelColor(Entry entry) {
        return entry.labelColor();
    }

    /** Ink colors are bright; a drop shadow keeps them readable on the light recipe background. */
    @Override
    protected boolean labelShadow(Entry entry) {
        return true;
    }

    /**
     * Move the exact cell that holds the queried stack to the front, so the frozen/highlighted slot
     * is always in the first row instead of somewhere the player has to scroll to. Matching must be
     * NBT-sensitive and index-based: Iron's scrolls all share one item id, so the old
     * {@code isSameItem} check always promoted cell 0 and left the real match at the bottom.
     */
    @Override
    protected List<GridSlotSpec> arrangeSlots(Entry entry, List<GridSlotSpec> slots,
                                              @Nullable ItemStack promoted) {
        if (entry.kind() == EntryKind.SUPPORT) return slots;
        int index = focusCellIndex(entry, promoted);
        if (index < 0) return slots;
        String target = visibleSlotName(index);
        List<GridSlotSpec> result = new ArrayList<>(slots);
        for (int i = 0; i < result.size(); i++) {
            if (target.equals(result.get(i).slotName())) {
                result.add(0, result.remove(i));
                break;
            }
        }
        return result;
    }

    /**
     * Reads Iron's generated Arcane Anvil recipes and keeps only scroll upgrades, grouped as
     * ink -> spell -> base level (plus the matching upgraded level). Returns at most one page per
     * known ink, spells sorted by school then spell id.
     */
    public static List<Entry> collect(IJeiRuntime runtime) {
        clearRuntimeCache();
        // 本轮收集读到的 support_index 记下来。/jeireload 改不动它（见 ArcaneAnvilPageConfig#restartHint）。
        // 只盖 support_index：remove_registered 是注册期消费的，覆盖它会让「改了 remove_registered
        // 之后打开一次页面」误判为已生效（假阴性）。
        ArcaneAnvilPageConfig.markSupportIndexApplied();
        if (!ModList.get().isLoaded(IRONS_NAMESPACE)) return List.of();

        var recipeManager = runtime.getRecipeManager();
        Optional<RecipeType<?>> typeOpt = recipeManager.getRecipeType(
                JeiCommandsMod.rl(IRONS_NAMESPACE, ARCANE_ANVIL_PATH));
        if (typeOpt.isEmpty()) {
            // 装铁魔法却没有该 JEI 类型：分类被 KubeJS 的 removeCategories 或 /jeic category hide
            // 拿走时都会走到这里。静默返回会让人误以为功能坏了，必须留下明确日志。
            JeiCommandsMod.LOGGER.warn("[ArcaneAnvilInfo] JEI 中不存在配方类型 {}/{}，速查页不注册"
                            + "（检查 KubeJS removeCategories、/jeic category hide 或铁魔法版本）",
                    IRONS_NAMESPACE, ARCANE_ANVIL_PATH);
            return List.of();
        }
        RecipeType<?> type = typeOpt.get();

        IRecipeCategory<?> category = recipeManager.createRecipeCategoryLookup()
                .limitTypes(List.of(type))
                .includeHidden()
                .get()
                .findFirst()
                .orElse(null);

        List<?> snapshot = registrationSnapshot();
        boolean fromRegistrationSnapshot = snapshot != null;
        // includeHidden：原版页可能已被 /jeic 隐藏，但速查页必须继续工作。REMOVE 模式下优先使用
        // 注册期保留的完整快照，不能只看已经被 Mixin 过滤后的运行时配方表。
        List<?> recipes = fromRegistrationSnapshot
                ? snapshot
                : recipeManager.createRecipeLookup(type).includeHidden().get().toList();

        CollectionResult result = collectRecipes(runtime, category, recipes, true, false);
        cachedEntries = result.entries();
        coveredRecipes = result.covered();
        unrenderableRecipes = result.unrenderable();
        supportIndex = result.supportIndex();
        JeiCommandsMod.LOGGER.info("[ArcaneAnvilInfo] source={} scanned={} matched={} entries={} covered={} unrenderable={}",
                fromRegistrationSnapshot ? "registration" : "runtime", result.scanned(),
                result.matched(), result.entries().size(), result.covered().size(),
                result.unrenderable().size());
        logSupportIndex(result.supportIndex());
        return result.entries();
    }

    /**
     * 内存检测日志：关系数除以模板数就是旧实现相比新实现的常驻放大倍数。
     *
     * <p>旧实现每条关系存一份深拷贝 ItemStack；新实现只留 {@code templates} 份。
     * 这个比值可以直接对比 spark/MAT 里本类的 retained size，不需要再猜。</p>
     */
    private static void logSupportIndex(SupportIndex index) {
        int gearLinks = 0;
        for (SpellEquipment link : index.bySpell()) gearLinks += link.equipmentIds().size();
        int scrollLinks = 0;
        for (EquipmentScrolls link : index.byEquipment()) scrollLinks += link.scrollKeys().size();
        int templates = index.scrollTemplates().size();
        int links = gearLinks + scrollLinks;
        double ratio = templates == 0 ? 0.0 : (double) links / templates;
        JeiCommandsMod.LOGGER.info(
                "[ArcaneAnvilInfo] support index: spells={} gearLinks={} scrollLinks={} relations={} templates={} (relation/template={})",
                index.bySpell().size(), gearLinks, scrollLinks, links, templates,
                String.format(java.util.Locale.ROOT, "%.1f", ratio));
    }

    private static CollectionResult collectRecipes(@Nullable IJeiRuntime runtime,
                                                   @Nullable IRecipeCategory<?> category,
                                                   List<?> recipes,
                                                   boolean allowLayout,
                                                   boolean coverageOnly) {

        Map<String, Map<String, SpellLevels>> byInk = new LinkedHashMap<>();
        Map<String, RingData> ringData = new LinkedHashMap<>();
        Map<String, ItemStack> upgradeOrbs = new LinkedHashMap<>();
        Map<String, ItemStack> upgradeEquipment = new LinkedHashMap<>();
        // 关系只存注册名，物品本体存进共享模板池：旧实现给每条关系各留一份 ItemStack，
        // 而 copy() 会深拷贝 NBT，关系数是乘法级（装备 × 卷轴/法术），这是常驻内存的主来源。
        Map<String, LinkedHashSet<String>> supportGearBySpell = new LinkedHashMap<>();
        Map<String, LinkedHashSet<String>> supportScrollsByGear = new LinkedHashMap<>();
        Map<String, ItemStack> supportScrollTemplates = new LinkedHashMap<>();
        boolean supportIndexEnabled = ArcaneAnvilPageConfig.isSupportIndexEnabled();
        Map<String, ItemStack> inkStacks = new HashMap<>();
        // Recipes that end up represented by the pages; only these may be hidden from the
        // original tab (the "covered, not merely readable" rule).
        Map<String, List<Object>> coveredByInk = new LinkedHashMap<>();
        List<Object> coveredRings = new ArrayList<>();
        List<Object> coveredOrbs = new ArrayList<>();
        List<Object> coveredSupport = new ArrayList<>();
        // Recipes whose own data is incomplete: JEI can only draw the red "crashed" box for them,
        // so they are hidden together with the covered ones instead of piling up on the vanilla tab.
        List<Object> unrenderable = new ArrayList<>();
        int scanned = 0;
        int matched = 0;

        int skipped = 0;
        int broken = 0;
        for (Object recipe : recipes) {
            scanned++;
            // 单条配方解析失败只跳过这一条。KubeJS 的 event.custom 可以写出字段不全的 Imbue /
            // 灌注配方，不能让一条脏数据把整个速查页带崩。
            try {
            RecipeRead read = readRecipeItems(runtime, category, recipe, allowLayout);
            if (read.failure() != null) {
                // 配方自身数据不完整，布局兜底必然同样失败（且由 JEI 打 ERROR），直接跳过。
                broken++;
                unrenderable.add(recipe);
                if (broken <= 3) {
                    JeiCommandsMod.LOGGER.warn("[ArcaneAnvilInfo] 配方数据不完整，已跳过：{}", read.failure());
                }
                continue;
            }
            RecipeItems items = read.items();
            if (items == null) continue;

            if (isAffinityRecipe(items)) {
                if (collectRing(items, ringData)) coveredRings.add(recipe);
                continue;
            }

            // Imbue 关系由互相支持页表达；只有真正建立至少一条法术关系时才覆盖原版配方。
            if (isImbueRecipe(items)) {
                if (supportIndexEnabled
                        && collectSupport(items, supportGearBySpell, supportScrollsByGear,
                                supportScrollTemplates)) {
                    coveredSupport.add(recipe);
                }
                continue;
            }

            // Upgrade-orb recipe: equipment + orb -> upgraded equipment. Iron's generated recipes
            // include vanilla and addon equipment, so both sides are matched by item identity, not
            // by an irons_spellbooks namespace/path assumption. The orb itself is identified by the
            // same upgrade_orb_type data that UpgradeOrbTypeData.has checks.
            if (items.left.size() == 1 && items.right.size() == 1 && items.outputs.size() == 1) {
                ItemStack equip = items.left.get(0);
                ItemStack orb = items.right.get(0);
                ItemStack result = items.outputs.get(0);
                if (!isScroll(equip) && isUpgradeOrb(orb) && equip.getItem() == result.getItem()) {
                    upgradeEquipment.putIfAbsent(
                            String.valueOf(BuiltInRegistries.ITEM.getKey(equip.getItem())),
                            new ItemStack(equip.getItem()));
                    upgradeOrbs.putIfAbsent(
                            String.valueOf(BuiltInRegistries.ITEM.getKey(orb.getItem())),
                            orb.copy());
                    coveredOrbs.add(recipe);
                    continue;
                }
            }
            if (items.left.size() != 1 || items.right.size() != 1 || items.outputs.size() != 1) continue;

            ItemStack left = items.left.get(0);
            ItemStack right = items.right.get(0);
            ItemStack out = items.outputs.get(0);
            if (!isScroll(left) || !isScroll(out)) continue;

            String inkPath = itemPath(right);
            if (!isKnownInk(inkPath)) continue;

            SpellRef base = readSpell(left);
            SpellRef next = readSpell(out);
            if (base == null || next == null) continue;
            if (!base.spellId.equals(next.spellId) || next.level != base.level + 1) continue;

            matched++;
            inkStacks.putIfAbsent(inkPath, right.copy());
            coveredByInk.computeIfAbsent(inkPath, k -> new ArrayList<>()).add(recipe);
            SpellLevels levels = byInk.computeIfAbsent(inkPath, k -> new LinkedHashMap<>())
                    .computeIfAbsent(base.spellId, k -> new SpellLevels());
            levels.bases.putIfAbsent(base.level, left.copy());
            levels.upgraded.putIfAbsent(next.level, out.copy());
            } catch (Throwable t) {
                skipped++;
                if (skipped <= 5) {
                    JeiCommandsMod.LOGGER.warn("[ArcaneAnvilInfo] 跳过无法解析的配方 {}: {}", recipe, t.toString());
                }
            }
        }

        if (broken > 0) {
            JeiCommandsMod.LOGGER.warn("[ArcaneAnvilInfo] 共 {} 条配方因数据不完整无法解析，未收录进速查页"
                            + "（常见原因：附属模组缺少 irons_spellbooks/upgrade_orb_type 等数据文件）。"
                            + "这些配方 JEI 只能渲染成红色的「该配方已崩溃」，代理开启时会一并隐藏", broken);
        }

        List<Entry> entries = new ArrayList<>();
        java.util.Set<String> shownInks = new java.util.HashSet<>();
        boolean ringPage = false;
        boolean orbPage = false;
        boolean supportPage = false;
        for (String inkPath : INK_PATHS) {
            Map<String, SpellLevels> spells = byInk.get(inkPath);
            if (spells == null || spells.isEmpty()) continue;
            ItemStack ink = resolveInk(inkPath, inkStacks.get(inkPath));
            if (ink.isEmpty()) continue;

            List<Map.Entry<String, SpellLevels>> sorted = new ArrayList<>(spells.entrySet());
            sorted.sort(JeiArcaneAnvilInfoCategory::compareSpells);

            List<ScrollCell> cells = new ArrayList<>();
            for (Map.Entry<String, SpellLevels> spell : sorted) {
                SpellLevels levels = spell.getValue();
                if (levels.bases.isEmpty()) continue;
                cells.add(new ScrollCell(
                        List.copyOf(levels.bases.values()),
                        List.copyOf(levels.upgraded.values())
                ));
            }
            if (cells.isEmpty()) continue;

            if (!coverageOnly) {
                entries.add(new Entry(
                        List.of(ink),
                        cells,
                        ink.getHoverName(),
                        Component.translatable("jei_commands.arcane_anvil_info.ink_hint"),
                        inkColor(inkPath),
                        EntryKind.INK
                ));
            }
            shownInks.add(inkPath);
        }

        // Final page: affinity rings & all scrolls. Big slot cycles an empty ring plus empty-NBT
        // school examples; each spell cell cycles all of its scroll levels and carries a hidden
        // OUTPUT ring for left-click navigation.
        List<ItemStack> ringTop = ringTopStacks();
        if (!ringTop.isEmpty() && !ringData.isEmpty()) {
            List<Map.Entry<String, RingData>> sortedRings = new ArrayList<>(ringData.entrySet());
            sortedRings.sort((a, b) -> compareSpellIds(a.getKey(), b.getKey()));

            List<ScrollCell> cells = new ArrayList<>();
            for (Map.Entry<String, RingData> spell : sortedRings) {
                RingData data = spell.getValue();
                if (data.scrolls.isEmpty()) continue;
                cells.add(new ScrollCell(
                        List.copyOf(data.scrolls.values()),
                        List.of(),
                        data.ring
                ));
            }
            if (!cells.isEmpty()) {
                if (!coverageOnly) {
                    entries.add(new Entry(
                            ringTop,
                            cells,
                            Component.translatable("jei_commands.arcane_anvil_info.all_scrolls"),
                            Component.translatable("jei_commands.arcane_anvil_info.all_scrolls_hint"),
                            0xFF00AAAA,
                            EntryKind.RINGS
                    ));
                }
                ringPage = true;
            }
        }

        // Upgrade-orb page: the actual recipe examples collected above supply the orb stacks. This
        // includes custom/addon orbs without guessing their registry ids or relying on path names.
        if (!upgradeOrbs.isEmpty() && !upgradeEquipment.isEmpty()) {
            List<ItemStack> orbs = new ArrayList<>(upgradeOrbs.values());
            List<ScrollCell> cells = new ArrayList<>(upgradeEquipment.values().stream()
                    .map(stack -> new ScrollCell(List.of(stack), List.of(), stack))
                    .toList());
            if (!coverageOnly) {
                entries.add(new Entry(
                        orbs,
                        cells,
                        Component.translatable("jei_commands.arcane_anvil_info.upgrade_orbs"),
                        Component.translatable("jei_commands.arcane_anvil_info.upgrade_orbs_hint"),
                        0xFF00AAAA,
                        EntryKind.ORBS
                ));
            }
            orbPage = true;
        }

        // Mutual-support page: one static entry with a book placeholder. Its top/grid contents are
        // derived from the current focus at layout time, so JEI never sees thousands of static pages.
        if (!supportGearBySpell.isEmpty() && !supportScrollsByGear.isEmpty()) {
            if (!coverageOnly) {
                entries.add(new Entry(
                        List.of(new ItemStack(Items.BOOK)),
                        List.of(),
                        Component.translatable("jei_commands.arcane_anvil_info.mutual_support"),
                        Component.translatable("jei_commands.arcane_anvil_info.mutual_support_hint"),
                        0xFF00AAAA,
                        EntryKind.SUPPORT
                ));
            }
            supportPage = true;
        }

        SupportIndex builtSupportIndex = coverageOnly ? SupportIndex.EMPTY : new SupportIndex(
                supportGearBySpell.entrySet().stream()
                        .map(e -> new SpellEquipment(e.getKey(), List.copyOf(e.getValue())))
                        .toList(),
                supportScrollsByGear.entrySet().stream()
                        .map(e -> new EquipmentScrolls(e.getKey(), List.copyOf(e.getValue())))
                        .toList(),
                Map.copyOf(supportScrollTemplates)
        );

        // Only recipes whose page was actually built count as covered: hiding anything else would
        // drop it from JEI entirely.
        List<Object> covered = new ArrayList<>();
        for (String inkPath : shownInks) {
            covered.addAll(coveredByInk.getOrDefault(inkPath, List.of()));
        }
        if (ringPage) covered.addAll(coveredRings);
        if (orbPage) covered.addAll(coveredOrbs);
        if (supportPage) covered.addAll(coveredSupport);

        return new CollectionResult(
                List.copyOf(entries),
                List.copyOf(covered),
                List.copyOf(unrenderable),
                builtSupportIndex,
                scanned,
                matched
        );
    }

    private static int compareSpells(Map.Entry<String, SpellLevels> a, Map.Entry<String, SpellLevels> b) {
        return compareSpellIds(a.getKey(), b.getKey());
    }

    private static int compareSpellIds(String spellA, String spellB) {
        String schoolA = schoolOf(spellA);
        String schoolB = schoolOf(spellB);
        int rankA = schoolRank(schoolA);
        int rankB = schoolRank(schoolB);
        if (rankA != rankB) return Integer.compare(rankA, rankB);
        int bySchool = schoolA.compareTo(schoolB);
        if (bySchool != 0) return bySchool;
        return spellA.compareTo(spellB);
    }

    /** Affinity recipe: left = affinity rings, right = scrolls of one spell, output = one ring. */
    private static boolean isAffinityRecipe(RecipeItems items) {
        if (items.outputs.size() != 1) return false;
        if (!AFFINITY_RING_PATH.equals(itemPath(items.outputs.get(0)))) return false;
        if (items.left.isEmpty() || items.right.isEmpty()) return false;
        for (ItemStack left : items.left) {
            if (!AFFINITY_RING_PATH.equals(itemPath(left))) return false;
        }
        for (ItemStack right : items.right) {
            if (!isScroll(right)) return false;
        }
        return true;
    }

    /** Imbue recipe: one clean equipment input, scroll inputs, and imbued copies of that equipment. */
    private static boolean isImbueRecipe(RecipeItems items) {
        if (items.left.size() != 1 || items.right.isEmpty() || items.outputs.isEmpty()) return false;
        ItemStack equipment = items.left.get(0);
        if (equipment.isEmpty() || isScroll(equipment)) return false;
        for (ItemStack scroll : items.right) {
            if (!isScroll(scroll)) return false;
        }
        for (ItemStack output : items.outputs) {
            if (output.getItem() != equipment.getItem()) return false;
        }
        return true;
    }

    private static boolean collectSupport(RecipeItems items,
                                          Map<String, LinkedHashSet<String>> gearBySpell,
                                          Map<String, LinkedHashSet<String>> scrollsByGear,
                                          Map<String, ItemStack> scrollTemplates) {
        ItemStack equipment = items.left.get(0);
        String equipmentId = itemId(equipment);
        if (equipmentId == null) return false;
        boolean collected = false;
        for (ItemStack scroll : items.right) {
            SpellRef ref = readSpell(scroll);
            if (ref == null) continue;
            gearBySpell.computeIfAbsent(ref.spellId, k -> new LinkedHashSet<>()).add(equipmentId);
            String scrollKey = itemId(scroll) + "#" + ref.spellId + "#" + ref.level;
            scrollsByGear.computeIfAbsent(equipmentId, k -> new LinkedHashSet<>()).add(scrollKey);
            // 只有第一次见到这个卷轴变体才复制一份模板；其余关系只引用同一个 key。
            scrollTemplates.putIfAbsent(scrollKey, scroll.copy());
            collected = true;
        }
        return collected;
    }

    /** @return true when the recipe was represented on the ring page. */
    private static boolean collectRing(RecipeItems items, Map<String, RingData> ringData) {
        if (items.right.isEmpty()) return false;
        SpellRef target = readSpell(items.right.get(0));
        if (target == null) return false;

        TreeMap<Integer, ItemStack> scrolls = new TreeMap<>();
        for (ItemStack scroll : items.right) {
            SpellRef ref = readSpell(scroll);
            if (ref == null || !target.spellId.equals(ref.spellId)) return false;
            scrolls.putIfAbsent(ref.level, scroll.copy());
        }
        if (scrolls.isEmpty()) return false;
        ringData.put(target.spellId, new RingData(scrolls, items.outputs.get(0).copy()));
        return true;
    }

    /**
     * Big-slot stacks for the ring page: the plain empty ring plus one empty-NBT ring per school,
     * labelled as an example. They intentionally carry no affinity data so they have no effect.
     */
    private static List<ItemStack> ringTopStacks() {
        var item = BuiltInRegistries.ITEM.get(
                JeiCommandsMod.rl(IRONS_NAMESPACE, AFFINITY_RING_PATH));
        if (item == Items.AIR) return List.of();

        // Iron's ring renderer picks the model from the bound spell's school. Bind our own hidden,
        // non-castable "example scroll ability" for each school: it shows the school's ring model
        // and tooltip without attaching any real spell effect. Bonus 0 keeps getLevelFor at +0.
        List<ItemStack> stacks = new ArrayList<>();
        stacks.add(new ItemStack(item));
        for (String school : RING_SCHOOLS) {
            ItemStack ring = new ItemStack(item);
            writeExampleAffinity(ring, ArcaneExampleSpells.spellId(school));
            // No custom name: Iron's item name renders "<school>亲和之戒" normally (no italics).
            stacks.add(ring);
        }
        return stacks;
    }

    /** Binds a hidden example spell at affinity 0 via Iron's component API — visual only (§5.2). */
    private static void writeExampleAffinity(ItemStack ring, String spellId) {
        try {
            AbstractSpell spell = SpellRegistry.getSpell(spellId);
            if (spell != null) {
                AffinityData.setAffinityData(ring, spell, 0);
                return;
            }
        } catch (Throwable t) {
            JeiCommandsMod.LOGGER.debug("[ArcaneAnvilInfo] affinity bind failed for {}: {}", spellId, t.toString());
        }
        // Fallback: 3-arg call needs the spell instance; if Iron's registry is unavailable, leave
        // the ring unbound rather than writing obsolete NBT (1.21.1 uses data components).
    }

    private static int schoolRank(String schoolId) {
        if (schoolId == null || schoolId.isEmpty()) return 999;
        int colon = schoolId.indexOf(':');
        String path = colon >= 0 ? schoolId.substring(colon + 1) : schoolId;
        for (int i = 0; i < SCHOOL_ORDER.length; i++) {
            if (SCHOOL_ORDER[i].equals(path)) return i;
        }
        return 900;
    }

    /** Reads the spell's school id via Iron's API reflectively; empty string when unavailable. */
    private static String schoolOf(String spellId) {
        String cached = SPELL_SCHOOL_CACHE.get(spellId);
        if (cached != null) return cached;
        String school = "";
        try {
            Class<?> registry = Class.forName("io.redspace.ironsspellbooks.api.registry.SpellRegistry");
            Object spell = registry.getMethod("getSpell", String.class).invoke(null, spellId);
            if (spell != null) {
                Object schoolType = spell.getClass().getMethod("getSchoolType").invoke(spell);
                if (schoolType != null) {
                    Object id = schoolType.getClass().getMethod("getId").invoke(schoolType);
                    if (id instanceof ResourceLocation resourceLocation) {
                        school = resourceLocation.toString();
                    }
                }
            }
        } catch (Throwable ignored) {
            // Reflection is best-effort; sorting falls back to spell id.
        }
        SPELL_SCHOOL_CACHE.put(spellId, school);
        return school;
    }

    private static ItemStack resolveInk(String inkPath, @Nullable ItemStack fromRecipe) {
        if (fromRecipe != null && !fromRecipe.isEmpty()) return fromRecipe;
        var item = BuiltInRegistries.ITEM.get(
                JeiCommandsMod.rl(IRONS_NAMESPACE, inkPath));
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    private static boolean isKnownInk(String path) {
        for (String ink : INK_PATHS) {
            if (ink.equals(path)) return true;
        }
        return false;
    }

    private static boolean isScroll(ItemStack stack) {
        return SCROLL_PATH.equals(itemPath(stack));
    }

    /** §5.3: upgrade orbs are identified by the UPGRADE_ORB_TYPE data component, not old NBT. */
    private static boolean isUpgradeOrb(ItemStack stack) {
        return !stack.isEmpty() && stack.has(ComponentRegistry.UPGRADE_ORB_TYPE.get());
    }

    @Nullable
    static String itemId(ItemStack stack) {
        if (stack.isEmpty()) return null;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id == null ? null : id.toString();
    }

    @Nullable
    static String itemPath(ItemStack stack) {
        if (stack.isEmpty()) return null;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null || !IRONS_NAMESPACE.equals(id.getNamespace())) return null;
        return id.getPath();
    }


    @Nullable
    static SpellRef readSpell(ItemStack scroll) {
        // §5.1: 1.21.1 Iron's spells use DataComponents + ISpellContainer, not NBT tags.
        try {
            ISpellContainer container = ISpellContainer.get(scroll);
            if (container == null) return null;
            SpellData data = container.getSpellAtIndex(0);
            if (data == null) return null;
            AbstractSpell spell = data.getSpell();
            if (spell == null) return null;
            String spellId = spell.getSpellId();
            int level = data.getLevel();
            if (spellId.isEmpty() || level <= 0) return null;
            return new SpellRef(spellId, level);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 读取结果。{@code failure} 非空表示配方自身在读取时就抛了异常（数据不完整，例如附属模组
     * 缺少 {@code irons_spellbooks/upgrade_orb_type} 条目）。此时不能再走布局兜底：JEI 建布局
     * 会调用同一个 {@code getRecipeItems()}，必然以同样的异常失败，且由 JEI 打一条 ERROR。
     */
    record RecipeRead(@Nullable RecipeItems items, @Nullable String failure) {}

    static RecipeRead readRecipeItems(IJeiRuntime runtime, @Nullable IRecipeCategory<?> category,
                                      Object recipe, boolean allowLayout) {
        try {
            Method getItems = recipe.getClass().getMethod("getRecipeItems");
            Object tuple = getItems.invoke(recipe);
            if (tuple != null) {
                List<ItemStack> left = asStacks(tuple.getClass().getMethod("a").invoke(tuple));
                List<ItemStack> right = asStacks(tuple.getClass().getMethod("b").invoke(tuple));
                List<ItemStack> outputs = asStacks(tuple.getClass().getMethod("c").invoke(tuple));
                return new RecipeRead(new RecipeItems(left, right, outputs), null);
            }
        } catch (NoSuchMethodException ignored) {
            // 没有该方法：不是铁砧配方对象，交给布局兜底。
        } catch (Throwable t) {
            Throwable cause = t instanceof InvocationTargetException ite && ite.getCause() != null
                    ? ite.getCause() : t;
            return new RecipeRead(null, cause.toString());
        }
        if (!allowLayout || runtime == null || category == null) return new RecipeRead(null, null);
        return new RecipeRead(readViaLayout(runtime, category, recipe), null);
    }

    /** Iron's {@code ArcaneAnvilJeiRecipe#getRecipeItems()} returns a record with a()/b()/c(). */
    @Nullable
    private static RecipeItems readViaReflection(Object recipe) {
        try {
            Method getItems = recipe.getClass().getMethod("getRecipeItems");
            Object tuple = getItems.invoke(recipe);
            if (tuple == null) return null;
            List<ItemStack> left = asStacks(tuple.getClass().getMethod("a").invoke(tuple));
            List<ItemStack> right = asStacks(tuple.getClass().getMethod("b").invoke(tuple));
            List<ItemStack> outputs = asStacks(tuple.getClass().getMethod("c").invoke(tuple));
            return new RecipeItems(left, right, outputs);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Generic fallback: build the real layout once and read its slot views (no Iron's classes). */
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Nullable
    private static RecipeItems readViaLayout(IJeiRuntime runtime, IRecipeCategory<?> category, Object recipe) {
        try {
            IRecipeLayoutDrawable drawable = (IRecipeLayoutDrawable) runtime.getRecipeManager()
                    .createRecipeLayoutDrawable(
                            (IRecipeCategory) category,
                            recipe,
                            runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup())
                    .orElse(null);
            if (drawable == null) return null;

            List<ItemStack> left = new ArrayList<>();
            List<ItemStack> right = new ArrayList<>();
            List<ItemStack> outputs = new ArrayList<>();
            List<IRecipeSlotView> inputs = new ArrayList<>();

            for (IRecipeSlotView slot : drawable.getRecipeSlotsView().getSlotViews()) {
                List<ItemStack> stacks = stacksOf(slot);
                if (slot.getRole() == RecipeIngredientRole.OUTPUT) {
                    outputs.addAll(stacks);
                } else if (slot.getRole() == RecipeIngredientRole.INPUT) {
                    inputs.add(slot);
                }
            }

            if (inputs.size() >= 2) {
                IRecipeSlotView first = inputs.get(0);
                IRecipeSlotView second = inputs.get(1);
                boolean firstIsRight = "rightSlot".equals(first.getSlotName().orElse(""));
                left.addAll(stacksOf(firstIsRight ? second : first));
                right.addAll(stacksOf(firstIsRight ? first : second));
            }
            return new RecipeItems(left, right, outputs);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<ItemStack> stacksOf(IRecipeSlotView slot) {
        List<ItemStack> stacks = new ArrayList<>();
        slot.getAllIngredients()
                .map(ingredient -> ingredient.getIngredient())
                .filter(ingredient -> ingredient instanceof ItemStack)
                .map(ingredient -> (ItemStack) ingredient)
                .forEach(stacks::add);
        return stacks;
    }

    private static List<ItemStack> asStacks(@Nullable Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<ItemStack> stacks = new ArrayList<>(list.size());
        for (Object element : list) {
            if (element instanceof ItemStack stack) stacks.add(stack);
        }
        return stacks;
    }

    private static final class SpellLevels {
        private final TreeMap<Integer, ItemStack> bases = new TreeMap<>();
        private final TreeMap<Integer, ItemStack> upgraded = new TreeMap<>();
    }

    private static final class RingData {
        private final TreeMap<Integer, ItemStack> scrolls;
        private final ItemStack ring;

        private RingData(TreeMap<Integer, ItemStack> scrolls, ItemStack ring) {
            this.scrolls = scrolls;
            this.ring = ring;
        }
    }

    private record SpellEquipment(String spellId, List<String> equipmentIds) {}

    private record EquipmentScrolls(String equipmentId, List<String> scrollKeys) {}

    private record SupportIndex(List<SpellEquipment> bySpell, List<EquipmentScrolls> byEquipment,
                                Map<String, ItemStack> scrollTemplates) {
        private static final SupportIndex EMPTY =
                new SupportIndex(List.of(), List.of(), Map.of());
    }

    private record CollectionResult(List<Entry> entries, List<Object> covered,
                                    List<Object> unrenderable,
                                    SupportIndex supportIndex, int scanned, int matched) {}

    record SpellRef(String spellId, int level) {}

    record RecipeItems(List<ItemStack> left, List<ItemStack> right, List<ItemStack> outputs) {}
}
