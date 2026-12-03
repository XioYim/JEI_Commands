package com.xioyim.jeicommands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-authoritative store of the recipes removed through this mod ("ghost recipes").
 *
 * <p>Why a body and not just the id: once KubeJS has dropped the datapack entry, the id alone
 * cannot be resolved back into a {@code Recipe} object — the recipe is gone from
 * {@code RecipeManager}. The client needs a real object to feed JEI's
 * {@code IRecipeManager#addRecipes}, so the body is serialised with the recipe's own
 * {@code RecipeSerializer} in network form and kept here. Network form is deliberately chosen over
 * JSON: it is the same wire format the vanilla recipe sync uses, so it round-trips through every
 * serializer without depending on datapack-side serialisation details.
 *
 * <p>File: {@code config/jei_command/removed_recipes.json}. Server reads and writes it; the client
 * only ever receives a copy through {@link PacketGhostSync}.
 */
public final class RecipeGhostStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /**
     * One removed recipe.
     *
     * <p>{@code typeId} is the recipe <em>type</em> (needed to find the JEI category), {@code
     * serializerId} is the recipe <em>serializer</em> (needed to rebuild the object). They are
     * different registries and must not be conflated: one type can have several serializers —
     * {@code minecraft:crafting} is served by both {@code crafting_shaped} and
     * {@code crafting_shapeless} — so looking a serializer up by type id resolves only by luck.
     */
    public record Ghost(String recipeId, String typeId, String serializerId, byte[] body) {
        /** Pre-v2 entries only stored the type; fall back to it so old stores still load. */
        public String serializerIdOrType() {
            return serializerId != null && !serializerId.isBlank() ? serializerId : typeId;
        }
    }

    private static final Map<String, Ghost> GHOSTS = new LinkedHashMap<>();

    /**
     * Outcome of {@link #load(MinecraftServer)}.
     *
     * <p>The caller <b>must</b> branch on this before rewriting the KubeJS script: a {@link #CORRUPT}
     * store leaves {@link #GHOSTS} empty, and treating "empty" as "nothing was ever removed" would
     * make {@code RecipeRemovalManager.writeScript} delete a perfectly good user script
     * (JEIC-BUG-0008).
     */
    public enum LoadResult {
        /** Read cleanly — possibly zero entries. Safe to rewrite the script from the store. */
        OK,
        /** No store file yet (first run). Safe to rewrite — the store really is empty. */
        MISSING,
        /** File exists but could not be parsed — or parsed with entries that could not be read.
         *  Backed up; <b>do not</b> rewrite the script. */
        CORRUPT
    }

    private static final DateTimeFormatter CORRUPT_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private RecipeGhostStore() {}

    public static Path file(MinecraftServer server) {
        // 1.21.1: getServerDirectory() already returns a Path (1.20.1 Forge returned File).
        return server.getServerDirectory()
                .resolve("config").resolve("jei_command").resolve("removed_recipes.json");
    }

    public static LoadResult load(MinecraftServer server) {
        GHOSTS.clear();
        Path f = file(server);
        if (!Files.isRegularFile(f)) {
            JeiCommandsMod.LOGGER.info("[GhostRecipe] no store yet at {}", f);
            return LoadResult.MISSING;
        }

        // Parse the whole file before touching GHOSTS: a truncated file must never be mistaken for
        // "store is empty", because the caller would then delete the generated KubeJS script.
        JsonArray arr;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(r);
            if (!parsed.isJsonObject()) {
                throw new JsonParseException("root is not an object");
            }
            JsonElement entries = parsed.getAsJsonObject().get("entries");
            if (entries == null || !entries.isJsonArray()) {
                throw new JsonParseException("'entries' is missing or not an array");
            }
            arr = entries.getAsJsonArray();
        } catch (Exception e) {
            return corrupt(f, e.toString());
        }

        int bad = 0;
        for (JsonElement el : arr) {
            try {
                JsonObject o = el.getAsJsonObject();
                String id = o.get("id").getAsString();
                String type = o.get("type").getAsString();
                String serializer = o.has("serializer") && !o.get("serializer").isJsonNull()
                        ? o.get("serializer").getAsString() : type;
                byte[] body = Base64.getDecoder().decode(o.get("body").getAsString());
                GHOSTS.put(id, new Ghost(id, type, serializer, body));
            } catch (Exception e) {
                bad++;
            }
        }
        // 条目级损坏同样按 CORRUPT 处理：文件能解析、但有几条读不出来时，若按 OK 继续重写脚本，
        // 这几条会被无声地从脚本里剔掉 —— 等于悄悄删了玩家的记录。宁可本次不重写（保守取舍）。
        // GHOSTS 必须保持空：留着"半份数据"会让上层以为存储完整。
        // 注意 info 必须放在这段之后：先打「loaded N 条」再打 corrupt 会误导排查。
        if (bad > 0) {
            GHOSTS.clear();
            return corrupt(f, bad + " malformed entr" + (bad == 1 ? "y" : "ies") + " (skipped)");
        }
        JeiCommandsMod.LOGGER.info("[GhostRecipe] loaded {} removed recipe(s) from {}", GHOSTS.size(), f);
        return LoadResult.OK;
    }

    /**
     * A file we cannot read is a damaged store, not an empty one: log loudly, keep a copy for the
     * operator, and report {@link LoadResult#CORRUPT} so the script is left exactly as it is.
     * Copy failures only warn — losing the backup must not crash world load.
     */
    private static LoadResult corrupt(Path f, String cause) {
        JeiCommandsMod.LOGGER.error("[GhostRecipe] store {} is corrupt — 存储损坏（{}），本次跳过脚本重写（脚本保持不动）",
                f, cause);
        Path backup = f.resolveSibling(f.getFileName() + ".corrupt-" + LocalDateTime.now().format(CORRUPT_STAMP));
        try {
            Files.copy(f, backup, StandardCopyOption.REPLACE_EXISTING);
            JeiCommandsMod.LOGGER.error("[GhostRecipe] corrupt store copied to {} — inspect or restore it by hand; "
                    + "修好或删除 {} 后重启即可恢复自动重写", backup, f.getFileName());
        } catch (Exception copyError) {
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] could not copy corrupt store {} to {}: {}",
                    f, backup, copyError.toString());
        }
        return LoadResult.CORRUPT;
    }

    /**
     * Writes the store atomically (temp file + move) so a crash mid-write can never leave a
     * half-written json behind — that is exactly what produced the CORRUPT state above.
     *
     * @return true when the file on disk now matches {@link #GHOSTS}; false when nothing was
     *         written. Callers may ignore the result, but must not treat a failed save as success.
     */
    public static boolean save(MinecraftServer server) {
        Path f = file(server);
        JsonObject root = new JsonObject();
        root.addProperty("version", 2);
        JsonArray arr = new JsonArray();
        for (Ghost g : GHOSTS.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", g.recipeId());
            o.addProperty("type", g.typeId());
            o.addProperty("serializer", g.serializerIdOrType());
            o.addProperty("body", Base64.getEncoder().encodeToString(g.body()));
            arr.add(o);
        }
        root.add("entries", arr);

        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        try {
            Files.createDirectories(f.getParent());
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(root, w);
            }
            try {
                Files.move(tmp, f, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                // Some filesystems cannot rename over an existing file (or cannot do it atomically):
                // fall back to a plain replace. Still single-step, so no half file is exposed.
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[GhostRecipe] failed to write {}: {}", f, e.toString());
            try {
                Files.deleteIfExists(tmp);
            } catch (Exception cleanup) {
                JeiCommandsMod.LOGGER.warn("[GhostRecipe] could not delete temp file {}: {}", tmp, cleanup.toString());
            }
            return false;
        }
    }

    public static List<Ghost> all() {
        return new ArrayList<>(GHOSTS.values());
    }

    public static boolean contains(String recipeId) {
        return GHOSTS.containsKey(recipeId);
    }

    /** Null when this id is not in the store. Used to keep the body alive across a restore. */
    public static Ghost get(String recipeId) {
        return GHOSTS.get(recipeId);
    }

    public static void put(Ghost ghost) {
        GHOSTS.put(ghost.recipeId(), ghost);
    }

    public static boolean remove(String recipeId) {
        return GHOSTS.remove(recipeId) != null;
    }

    public static int size() {
        return GHOSTS.size();
    }

    public static void clear() {
        GHOSTS.clear();
    }
}
