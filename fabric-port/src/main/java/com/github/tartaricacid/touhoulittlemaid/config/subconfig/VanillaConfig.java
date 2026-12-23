package com.github.tartaricacid.touhoulittlemaid.config.subconfig;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class VanillaConfig {
    public static final String CATEGORY = "config.touhou_little_maid.vanilla";
    public static ModConfigSpec.BooleanValue REPLACE_SLIME_MODEL;
    public static ModConfigSpec.BooleanValue REPLACE_XP_TEXTURE;
    public static ModConfigSpec.BooleanValue REPLACE_TOTEM_TEXTURE;
    public static ModConfigSpec.BooleanValue REPLACE_XP_BOTTLE_TEXTURE;

    public static void init(ModConfigSpec.Builder builder) {
        builder.translation(CATEGORY).push("vanilla");
        REPLACE_SLIME_MODEL = builder.translation(CATEGORY + ".replace_slime_model").define("ReplaceSlimeModel", true);
        REPLACE_XP_TEXTURE = builder.translation(CATEGORY + ".replace_xp_texture").define("ReplaceXPTexture", true);
        REPLACE_TOTEM_TEXTURE = builder.translation(CATEGORY + ".replace_totem_texture").define("ReplaceTotemTexture", true);
        REPLACE_XP_BOTTLE_TEXTURE = builder.translation(CATEGORY + ".replace_xp_bottle_texture").define("ReplaceXPBottleTexture", true);
        builder.pop();
    }
}
