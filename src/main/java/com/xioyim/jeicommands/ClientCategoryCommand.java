package com.xioyim.jeicommands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.loading.FMLPaths;
import sun.misc.Unsafe;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@OnlyIn(Dist.CLIENT)
public class ClientCategoryCommand {

    /** Path to JEI's recipe category sort config file. */
    private static Path sortConfigPath() {
        return FMLPaths.CONFIGDIR.get().resolve("jei").resolve("recipe-category-sort-order.ini");
    }

    /** Path to this mod's persisted hidden-category list (JEI itself has no such file). */
    private static Path hiddenCategoriesPath() {
        return JeiCommandsMod.CONFIG_DIR.resolve("hidden-categories.txt");
    }

    /**
     * Re-applies every persisted {@code /jeicategory hide} on JEI runtime (re)initialization —
     * unlike {@code /jeicategory move}, JEI's own {@code hideRecipeCategory} is in-memory only
     * and resets whenever the runtime reloads (world leave/rejoin, client restart), so this mod
     * has to persist and replay it manually.
     */
    public static void applyPersistedHides(IJeiRuntime runtime) {
        Set<String> hidden = loadHiddenCategories();
        if (hidden.isEmpty()) return;

        IRecipeManager manager = runtime.getRecipeManager();
        int applied = 0;
        for (String id : hidden) {
            ResourceLocation categoryId = ResourceLocation.tryParse(id);
            if (categoryId == null) continue;
            Optional<RecipeType<?>> typeOpt = manager.getRecipeType(categoryId);
            if (typeOpt.isEmpty()) {
                JeiCommandsMod.LOGGER.warn("[jeicategory] Persisted hidden category not found, skipping: {}", id);
                continue;
            }
            manager.hideRecipeCategory(typeOpt.get());
            applied++;
        }
        JeiCommandsMod.LOGGER.info("[jeicategory] Re-applied {} persisted hidden categor{}",
                applied, applied == 1 ? "y" : "ies");
    }

    private static Set<String> loadHiddenCategories() {
        Path path = hiddenCategoriesPath();
        Set<String> ids = new LinkedHashSet<>();
        if (!Files.exists(path)) return ids;
        try {
            for (String line : Files.readAllLines(path)) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) ids.add(trimmed);
            }
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("[jeicategory] Failed to read {}: {}", path, e.getMessage());
        }
        return ids;
    }

    private static void saveHiddenCategories(Set<String> ids) {
        Path path = hiddenCategoriesPath();
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, ids.stream().sorted().collect(Collectors.toList()));
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("[jeicategory] Failed to save {}: {}", path, e.getMessage());
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("jeicategory")
                .then(Commands.literal("hide")
                        .then(Commands.argument("category", ResourceLocationArgument.id())
                                .executes(ctx -> executeHide(ctx, true))))
                .then(Commands.literal("show")
                        .then(Commands.argument("category", ResourceLocationArgument.id())
                                .executes(ctx -> executeHide(ctx, false))))
                .then(Commands.literal("move")
                        .then(Commands.argument("category", ResourceLocationArgument.id())
                                .then(Commands.argument("position", IntegerArgumentType.integer(1))
                                        .executes(ClientCategoryCommand::executeMove))))
                .then(Commands.literal("list")
                        .executes(ClientCategoryCommand::executeList)));
    }

    // -------------------------------------------------------------------------
    // hide / show — public JEI API
    // -------------------------------------------------------------------------

    private static int executeHide(CommandContext<CommandSourceStack> ctx, boolean hide) {
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) { sendError(jeiNotLoaded()); return 0; }

        ResourceLocation categoryId = ResourceLocationArgument.getId(ctx, "category");
        IRecipeManager manager = runtime.getRecipeManager();

        Optional<RecipeType<?>> typeOpt = manager.getRecipeType(categoryId);
        if (typeOpt.isEmpty()) {
            sendError(Component.translatable("jei_commands.category.not_found", categoryId.toString()));
            return 0;
        }
        RecipeType<?> type = typeOpt.get();
        Set<String> hiddenIds = loadHiddenCategories();
        if (hide) {
            manager.hideRecipeCategory(type);
            hiddenIds.add(categoryId.toString());
            saveHiddenCategories(hiddenIds);
            send(Component.translatable("jei_commands.category.hidden", categoryId.toString()), ChatFormatting.RED);
        } else {
            manager.unhideRecipeCategory(type);
            hiddenIds.remove(categoryId.toString());
            saveHiddenCategories(hiddenIds);
            send(Component.translatable("jei_commands.category.shown", categoryId.toString()), ChatFormatting.GREEN);
        }
        return 1;
    }

    // -------------------------------------------------------------------------
    // list — categories currently hidden via "jeicategory hide"
    // -------------------------------------------------------------------------

    private static int executeList(CommandContext<CommandSourceStack> ctx) {
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) { sendError(jeiNotLoaded()); return 0; }

        IRecipeManager manager = runtime.getRecipeManager();

        java.util.Set<ResourceLocation> visible = manager.createRecipeCategoryLookup()
                .get()
                .map(c -> c.getRecipeType().getUid())
                .collect(Collectors.toSet());

        List<ResourceLocation> hidden = manager.createRecipeCategoryLookup()
                .includeHidden()
                .get()
                .map(c -> c.getRecipeType().getUid())
                .filter(id -> !visible.contains(id))
                .sorted(Comparator.comparing(ResourceLocation::toString))
                .collect(Collectors.toList());

        if (hidden.isEmpty()) {
            send(Component.translatable("jei_commands.category.none_hidden"), ChatFormatting.GRAY);
            return 0;
        }

        String filePath = hiddenCategoriesPath().toString();
        MutableComponent header = Component.translatable("jei_commands.category.list_header", hidden.size())
                .append(Component.literal(" - ["))
                .append(Component.translatable("jei_commands.category.copy_file_path")
                        .withStyle(style -> style
                                .withUnderlined(true)
                                .withClickEvent(new ClickEvent(
                                        ClickEvent.Action.COPY_TO_CLIPBOARD, filePath))
                                .withHoverEvent(new HoverEvent(
                                        HoverEvent.Action.SHOW_TEXT,
                                        Component.translatable("jei_commands.common.click_to_copy")))))
                .append(Component.literal("]"));
        send(header, ChatFormatting.YELLOW);

        Minecraft mc = Minecraft.getInstance();
        for (ResourceLocation id : hidden) {
            if (mc.player == null) break;
            String idStr = id.toString();
            MutableComponent line = Component.literal("  ")
                    .append(Component.literal(idStr)
                            .withStyle(style -> style
                                    .withColor(ChatFormatting.RED.getColor())
                                    .withUnderlined(true)
                                    .withClickEvent(new ClickEvent(
                                            ClickEvent.Action.COPY_TO_CLIPBOARD, idStr))
                                    .withHoverEvent(new HoverEvent(
                                            HoverEvent.Action.SHOW_TEXT,
                                            Component.translatable("jei_commands.common.click_to_copy")))))
                    .append(Component.literal(" ["))
                    .append(Component.translatable("jei_commands.category.unhide")
                            .withStyle(style -> style
                                    .withColor(ChatFormatting.GREEN)
                                    .withUnderlined(true)
                                    .withClickEvent(new ClickEvent(
                                            ClickEvent.Action.SUGGEST_COMMAND,
                                            "/jeicategory show " + idStr))
                                    .withHoverEvent(new HoverEvent(
                                            HoverEvent.Action.SHOW_TEXT,
                                            Component.translatable("jei_commands.category.unhide_hover")))))
                    .append(Component.literal("]"));
            mc.player.sendSystemMessage(line);
        }
        return hidden.size();
    }

    // -------------------------------------------------------------------------
    // move — Unsafe overwrites the final comparator; file write persists it
    // -------------------------------------------------------------------------

    private static int executeMove(CommandContext<CommandSourceStack> ctx) {
        IJeiRuntime runtime = JeiCommandsPlugin.runtime;
        if (runtime == null) { sendError(jeiNotLoaded()); return 0; }

        ResourceLocation categoryId = ResourceLocationArgument.getId(ctx, "category");
        int position = IntegerArgumentType.getInteger(ctx, "position");

        // All categories in current global order, including hidden ones
        List<IRecipeCategory<?>> allCategories = runtime.getRecipeManager()
                .createRecipeCategoryLookup()
                .includeHidden()
                .get()
                .collect(Collectors.toList());

        IRecipeCategory<?> target = allCategories.stream()
                .filter(c -> categoryId.equals(c.getRecipeType().getUid()))
                .findFirst()
                .orElse(null);

        if (target == null) {
            sendError(Component.translatable("jei_commands.category.not_found", categoryId.toString()));
            return 0;
        }

        // Remove from old position, insert at new position
        List<IRecipeCategory<?>> reordered = new ArrayList<>(allCategories);
        reordered.remove(target);
        int idx = Math.min(position - 1, reordered.size());
        reordered.add(idx, target);

        Comparator<IRecipeCategory<?>> newComparator = Comparator.comparingInt(reordered::indexOf);

        // 1. Apply immediately via Unsafe
        try {
            applyComparator(runtime, newComparator);
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("Failed to reorder JEI categories", e);
            sendError(Component.translatable("jei_commands.category.reorder_failed"));
            return 0;
        }

        // 2. Persist to JEI's sort config file so the order survives relogs
        try {
            saveSortConfig(reordered);
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("Failed to save JEI sort config", e);
            // In-session change still applied; warn but don't fail the command
            send(Component.translatable("jei_commands.category.reorder_partial", idx + 1), ChatFormatting.YELLOW);
            return 1;
        }

        send(Component.translatable("jei_commands.category.reorder_success", categoryId.toString(), idx + 1), ChatFormatting.AQUA);
        return 1;
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    /**
     * Uses sun.misc.Unsafe to overwrite RecipeManagerInternal.recipeCategoryComparator
     * (a final field), then clears the visibility cache so the new order takes effect immediately.
     *
     * Reflection chain:
     *   runtime.getRecipeManager()              → RecipeManager (implements IRecipeManager)
     *     field "internal"                      → RecipeManagerInternal
     *       field "recipeCategoryComparator"    ← final — overwrite via Unsafe
     *       field "recipeCategoriesVisibleCache"← nullable — clear via normal reflection
     */
    private static void applyComparator(IJeiRuntime runtime,
                                        Comparator<IRecipeCategory<?>> newComparator) throws Exception {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);

        IRecipeManager manager = runtime.getRecipeManager();
        Field internalField = manager.getClass().getDeclaredField("internal");
        internalField.setAccessible(true);
        Object internal = internalField.get(manager);

        Field comparatorField = internal.getClass().getDeclaredField("recipeCategoryComparator");
        unsafe.putObject(internal, unsafe.objectFieldOffset(comparatorField), newComparator);

        Field cacheField = internal.getClass().getDeclaredField("recipeCategoriesVisibleCache");
        cacheField.setAccessible(true);
        cacheField.set(internal, null);
    }

    /**
     * Writes the new category order to JEI's sort config file.
     * Format matches JEI's own SortingConfig: one category UID per line.
     * Path: config/jei/recipe-category-sort-order.ini
     */
    private static void saveSortConfig(List<IRecipeCategory<?>> reordered) throws IOException {
        List<String> lines = reordered.stream()
                .map(c -> c.getRecipeType().getUid().toString())
                .collect(Collectors.toList());
        Path path = sortConfigPath();
        Files.createDirectories(path.getParent());
        Files.write(path, lines);
    }

    // -------------------------------------------------------------------------

    private static Component jeiNotLoaded() {
        return Component.translatable("jei_commands.common.jei_not_loaded");
    }

    private static void send(Component msg, ChatFormatting color) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(
                    Component.translatable("jei_commands.chat.prefix").withStyle(ChatFormatting.GRAY)
                            .append(msg.copy().withStyle(color)));
        }
    }

    private static void sendError(Component msg) {
        send(msg, ChatFormatting.RED);
    }
}
