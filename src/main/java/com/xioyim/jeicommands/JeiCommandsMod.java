package com.xioyim.jeicommands;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.nio.file.Path;

@Mod(JeiCommandsMod.MOD_ID)
public class JeiCommandsMod {

    public static final String MOD_ID = "jei_commands";
    public static final Logger LOGGER = LogUtils.getLogger();
    public static final Path CONFIG_DIR = FMLPaths.CONFIGDIR.get().resolve("jei_command");

    public static ResourceLocation rl(String namespace, String path) {
        return ResourceLocation.fromNamespaceAndPath(namespace, path);
    }

    public static ResourceLocation rl(String id) {
        return ResourceLocation.parse(id);
    }

    public JeiCommandsMod(IEventBus modBus, ModContainer container) {
        modBus.addListener(Network::register);
        FuelConfigMigration.migrate();
        Configs.loadAll();
        // §5.4: register hidden per-school example spells when Iron's is loaded. The deferred
        // register must be created during construction, before registry events fire.
        if (ModList.get().isLoaded("irons_spellbooks")) {
            ArcaneExampleSpells.register(modBus);
        }
    }
}
