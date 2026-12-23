package com.github.tartaricacid.touhoulittlemaid;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.compat.aquaculture.AquacultureCompat;
import com.github.tartaricacid.touhoulittlemaid.init.*;
import com.github.tartaricacid.touhoulittlemaid.init.registry.CommandRegistry;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.google.common.collect.Lists;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.List;

public final class TouhouLittleMaid {
    // Fabric identity and local files are independent of the persistent content namespace.
    public static final String FABRIC_ID = "touhoulittlemaid-liequan";
    public static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir().resolve(FABRIC_ID);
    public static final Path PACK_DIR = CONFIG_DIR.resolve("packs");

    // Keep this public constant stable for registries, attachments, packets and resource packs.
    public static final String MOD_ID = "touhou_little_maid";
    public static final Logger LOGGER = LogManager.getLogger(FABRIC_ID);
    public static List<ILittleMaid> EXTENSIONS = Lists.newArrayList();
    public static boolean DEBUG = FabricLoader.getInstance().isDevelopmentEnvironment();

    public static void commonSetup() {
        initRegister();

        AquacultureCompat.init();
    }

    private static void initRegister() {
        InitAttribute.init();

        InitEntities.init();

        InitBrains.init();

        InitBlocks.init();
        InitItems.init();
        InitCreativeTabs.init();
        InitContainer.init();
        InitSounds.init();
        InitRecipes.init();
        InitCommand.init();
        InitPoi.init();
        InitTrigger.init();
        InitDataAttachment.init();
        InitDataComponent.init();
        InitLootModifier.init();

        NetworkHandler.registerPackets();
        InitCapabilities.register();

        CommandRegistrationCallback.EVENT.register(
                (dispatcher, context, selection) ->
                        CommandRegistry.onServerStaring(dispatcher));
    }
}
