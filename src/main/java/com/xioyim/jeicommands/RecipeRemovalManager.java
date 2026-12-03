package com.xioyim.jeicommands;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Server-side half of the recipe-removal feature: snapshots the recipe, appends it to the
 * generated KubeJS script, and pushes the new ghost list to every client.
 *
 * <p>The script is the single source of truth for "is this recipe removed": a client (or a
 * restart) can lose every in-memory flag, and the actual removal still lives in that file. The
 * snapshot store exists only so the removed recipe can still be drawn in JEI afterwards.
 *
 * <p>Both halves stay on the server on purpose. A client cannot write into the server's
 * {@code kubejs} folder on a dedicated server, and the client's own recipe table is a mirror that
 * already lost the removed entry — the server is the only place that still has the object at the
 * moment the button is pressed.
 */
public final class RecipeRemovalManager {

    /**
     * Deliberately long and ugly: it must never collide with a pack author's own scripts, and it
     * should look scary enough that nobody edits it by hand.
     */
    private static final String SCRIPT_DIR = "jeic_removals_generated_do_not_edit_a7f3c9";
    private static final String SCRIPT_NAME = "jeic_removals.js";

    public enum Result { OK, NOT_FOUND, ALREADY_REMOVED, NOT_REMOVED, STORE_FAILED }

    private RecipeRemovalManager() {}

    public static Path scriptPath(MinecraftServer server) {
        // 1.21.1: getServerDirectory() already returns a Path (1.20.1 Forge returned File).
        return server.getServerDirectory()
                .resolve("kubejs").resolve("server_scripts")
                .resolve(SCRIPT_DIR).resolve(SCRIPT_NAME);
    }

    public static Result remove(MinecraftServer server, ResourceLocation id) {
        String key = id.toString();
        if (RecipeGhostStore.contains(key)) return Result.ALREADY_REMOVED;

        // 1.21.1: byKey returns a RecipeHolder; the recipe object itself is the payload.
        Optional<? extends Recipe<?>> opt = server.getRecipeManager().byKey(id).map(RecipeHolder::value);
        RecipeGhostStore.Ghost ghost;
        if (opt.isPresent()) {
            ghost = snapshot(key, opt.get(), server.registryAccess());
            if (ghost == null) return Result.NOT_FOUND;
        } else {
            // The datapack does not have it and the store does not either: the only way this is a
            // legal request is the blue state — "I queued a restore, nothing reloaded yet, put it
            // back". The body was dropped from the store by that restore, so it has to come from
            // the session cache. Without this fallback the button was a dead end in blue: the
            // server answered NOT_FOUND to every click and the state never moved again.
            ghost = takeRestored(key);
            if (ghost == null) return Result.NOT_FOUND;
            JeiCommandsMod.LOGGER.info("[GhostRecipe] re-removing {} from the session cache (not in datapack)", key);
        }

        RecipeGhostStore.put(ghost);
        // 先落盘，成功才写脚本：盘满 / 只读时存储没写成功、脚本照写的话，重启后会按旧存储
        // 重写脚本，用户以为删掉的配方又回来了（JEIC-BUG-0007 同口径）。
        if (!RecipeGhostStore.save(server)) {
            RecipeGhostStore.remove(key);   // 回滚刚加进内存的那一条
            // 该条可能来自会话缓存（蓝色态"撤回了又点回去"），回滚时一并放回，状态才对称。
            rememberRestored(ghost);
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] remove {} — 存储写入失败，脚本未改（removed_recipes.json 未更新）", key);
            return Result.STORE_FAILED;
        }
        writeScript(server);
        broadcast(server);
        JeiCommandsMod.LOGGER.info("[GhostRecipe] removed {} (type={}, serializer={}, body={} bytes, total={})",
                key, ghost.typeId(), ghost.serializerIdOrType(), ghost.body().length, RecipeGhostStore.size());
        return Result.OK;
    }

    public static Result restore(MinecraftServer server, ResourceLocation id) {
        String key = id.toString();
        RecipeGhostStore.Ghost ghost = RecipeGhostStore.get(key);
        if (ghost == null || !RecipeGhostStore.remove(key)) return Result.NOT_REMOVED;

        // 先落盘再写脚本；失败就把条目放回内存存储（相当于什么都没做），脚本一个字都不动。
        if (!RecipeGhostStore.save(server)) {
            RecipeGhostStore.put(ghost);
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] restore {} — 存储写入失败，脚本未改（removed_recipes.json 未更新）", key);
            return Result.STORE_FAILED;
        }

        // Keep the body for this session so an immediate "no, put it back" can be served without
        // the datapack. Cleared on world load: the mark it serves is client-side memory anyway.
        rememberRestored(ghost);

        writeScript(server);
        broadcast(server);
        JeiCommandsMod.LOGGER.info("[GhostRecipe] restored {} (remaining={})", key, RecipeGhostStore.size());
        return Result.OK;
    }

    /**
     * Bodies of the recipes restored during this session, newest last. Bounded because it is only
     * there to serve the handful of undos a player can still reach — every entry older than the
     * client's own restore mark is unreachable.
     */
    private static final int RESTORE_CACHE_MAX = 256;
    private static final Map<String, RecipeGhostStore.Ghost> lastRestored = new LinkedHashMap<>();

    private static void rememberRestored(RecipeGhostStore.Ghost ghost) {
        lastRestored.remove(ghost.recipeId());
        lastRestored.put(ghost.recipeId(), ghost);
        while (lastRestored.size() > RESTORE_CACHE_MAX) {
            Iterator<String> it = lastRestored.keySet().iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
    }

    private static RecipeGhostStore.Ghost takeRestored(String key) {
        return lastRestored.remove(key);
    }

    /** Drops the undo cache. Called when the store is (re)loaded — the cache is per session. */
    public static void clearRestoreCache() {
        lastRestored.clear();
    }

    /** Builds a store entry from a live recipe, or null when its type/serializer has no id. */
    private static RecipeGhostStore.Ghost snapshot(String key, Recipe<?> recipe, RegistryAccess registries) {
        ResourceLocation typeId = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        if (typeId == null) {
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] recipe {} has an unregistered type, cannot snapshot", key);
            return null;
        }

        // The serializer is what actually rebuilds the object on the client, and it is a separate
        // registry from the recipe type: minecraft:crafting alone is served by both the shaped and
        // the shapeless serializer. Record the real serializer id instead of reusing the type id.
        ResourceLocation serializerId = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
        if (serializerId == null) {
            JeiCommandsMod.LOGGER.warn("[GhostRecipe] recipe {} has an unregistered serializer, cannot snapshot", key);
            return null;
        }

        byte[] body;
        try {
            body = serialize(recipe, registries);
        } catch (Exception e) {
            return null;
        }
        return new RecipeGhostStore.Ghost(key, typeId.toString(), serializerId.toString(), body);
    }

    /** Rewrites the whole script from the store. Cheap, and keeps the file and store from drifting. */
    public static void writeScript(MinecraftServer server) {
        Path p = scriptPath(server);

        // Empty store: leave no residue. A stray empty script in kubejs/ is confusing and would
        // make pack authors wonder whether the folder is still needed.
        if (RecipeGhostStore.size() == 0) {
            try {
                if (Files.deleteIfExists(p)) {
                    JeiCommandsMod.LOGGER.info("[GhostRecipe] store empty, deleted {}", p);
                }
                Path dir = p.getParent();
                if (Files.isDirectory(dir) && isEmptyDir(dir)) {
                    Files.delete(dir);
                }
            } catch (IOException e) {
                JeiCommandsMod.LOGGER.warn("[GhostRecipe] could not clean up {}: {}", p, e.toString());
            }
            return;
        }

        StringBuilder sb = new StringBuilder(256 + RecipeGhostStore.size() * 64);
        sb.append("// ============================================================\n");
        sb.append("// AUTO-GENERATED BY JEI COMMANDS - DO NOT EDIT BY HAND\n");
        sb.append("// Any manual change is overwritten on the next removal/restore.\n");
        sb.append("//\n");
        sb.append("// Restore one recipe:  /jeicrecipe restore <id>\n");
        sb.append("// Restore everything:   delete this file, then /kubejs reload server-scripts + /reload\n");
        sb.append("//\n");
        sb.append("// Removed recipes: ").append(RecipeGhostStore.size()).append('\n');
        sb.append("// ============================================================\n\n");
        sb.append("ServerEvents.recipes(event => {\n");
        for (RecipeGhostStore.Ghost g : RecipeGhostStore.all()) {
            sb.append("    event.remove({ id: '").append(g.recipeId()).append("' })\n");
        }
        sb.append("})\n");

        try {
            Files.createDirectories(p.getParent());
            Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
            JeiCommandsMod.LOGGER.info("[GhostRecipe] wrote {} ({} entries)", p, RecipeGhostStore.size());
        } catch (IOException e) {
            JeiCommandsMod.LOGGER.error("[GhostRecipe] failed to write {}: {}", p, e.toString());
        }
    }

    private static boolean isEmptyDir(Path dir) throws IOException {
        try (var stream = Files.newDirectoryStream(dir)) {
            return !stream.iterator().hasNext();
        }
    }

    /**
     * The manage flag is per-player (op level + KubeJS presence), so this fans out instead of using
     * a single ALL broadcast. Player counts here are small; correctness beats one packet.
     */
    private static void broadcast(MinecraftServer server) {
        List<RecipeGhostStore.Ghost> ghosts = RecipeGhostStore.all();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Network.sendGhostSyncToPlayer(player, PacketGhostSync.of(ghosts, canManage(player)));
        }
    }

    /**
     * Manage permission for the per-recipe button: OP level 2 and KubeJS installed server-side.
     * KubeJS is part of the gate because without it the generated script is never applied, so the
     * removal would look like it silently failed.
     */
    public static boolean canManage(ServerPlayer player) {
        return player.hasPermissions(2) && ModList.get().isLoaded("kubejs");
    }

    /**
     * 1.21.1 没有 {@code toNetwork}/{@code fromNetwork} 了：{@code RecipeSerializer} 只剩
     * {@code codec()} 和 {@code streamCodec()}。这里走 stream codec 的「网络形态」——与官方
     * recipe 同步同一份线格式，任何序列化器都能往返，不依赖数据包侧的 JSON 细节。
     *
     * <p>需要 {@link RegistryFriendlyByteBuf}（1.21 起网络缓冲带 registry access，序列化器
     * 解析物品/附魔等注册项时要用），所以从调用方把 {@code server.registryAccess()} 传进来。</p>
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static byte[] serialize(Recipe<?> recipe, RegistryAccess registries) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            ((RecipeSerializer) recipe.getSerializer()).streamCodec().encode(buf, recipe);
            byte[] data = new byte[buf.readableBytes()];
            buf.readBytes(data);
            return data;
        } catch (Exception e) {
            JeiCommandsMod.LOGGER.error("[GhostRecipe] failed to serialise {}: {}",
                    BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()), e.toString());
            throw e;
        }
    }
}
