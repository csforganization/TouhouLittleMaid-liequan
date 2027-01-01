package com.github.tartaricacid.touhoulittlemaid.config;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskIdle;
import com.google.common.collect.Lists;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

public class ServerConfig {
    private static final String TRANSLATE_KEY = "config.touhou_little_maid.render";

    // 客户端需要下载的包
    public static ModConfigSpec.ConfigValue<List<String>> CLIENT_PACK_DOWNLOAD_URLS;

    // 开启女仆 AI 耗时检测
    public static ModConfigSpec.BooleanValue MAID_AI_TIME_DEBUG;

    // 女仆备份机制
    public static ModConfigSpec.IntValue MAID_BACKUP_INTERVAL_SECONDS;
    public static ModConfigSpec.IntValue MAID_BACKUP_MAX_COUNT;

    public static ModConfigSpec.BooleanValue ALLOW_LUNCH_BAG;
    public static ModConfigSpec.DoubleValue PLAYER_POWER_LIMIT;
    public static ModConfigSpec.BooleanValue MEND_WITH_STORED_XP;
    public static ModConfigSpec.IntValue MEND_INTERVAL;
    public static ModConfigSpec.IntValue MEND_MIN;
    public static ModConfigSpec.IntValue MEND_MAX;
    public static ModConfigSpec.BooleanValue ACTIVITY_WORK_ENABLED;
    public static ModConfigSpec.BooleanValue ACTIVITY_PLAY_ENABLED;
    public static ModConfigSpec.IntValue ACTIVITY_INTERVAL;
    public static ModConfigSpec.IntValue ACTIVITY_POWER_CHANCE;
    public static ModConfigSpec.DoubleValue ACTIVITY_POWER_MIN;
    public static ModConfigSpec.DoubleValue ACTIVITY_POWER_MAX;
    public static ModConfigSpec.IntValue ACTIVITY_FAVOR_CHANCE;
    public static ModConfigSpec.IntValue ACTIVITY_FAVOR_MIN;
    public static ModConfigSpec.IntValue ACTIVITY_FAVOR_MAX;
    public static ModConfigSpec.IntValue CHEF_HAT_LIMIT;
    public static ModConfigSpec.IntValue COOKING_ACTION_INTERVAL;
    public static ModConfigSpec.IntValue COOKING_ACTION_RANDOM;
    public static ModConfigSpec.IntValue TANK_INTERVAL;
    public static ModConfigSpec.IntValue FURNACE_INTERVAL;
    public static ModConfigSpec.ConfigValue<List<String>> DISABLED_TASKS;
    public static ModConfigSpec.ConfigValue<List<String>> DISABLED_BAUBLES;
    public static ModConfigSpec.BooleanValue GOHEI_ENABLED;
    public static ModConfigSpec.BooleanValue GOHEI_OFFHAND;
    public static ModConfigSpec.BooleanValue GOHEI_HOSTILE_ONLY;
    public static ModConfigSpec.DoubleValue GOHEI_COST;
    public static ModConfigSpec.BooleanValue GOHEI_AUTO_POWER;
    public static ModConfigSpec.DoubleValue MAID_GOHEI_DAMAGE;
    public static ModConfigSpec.DoubleValue MAID_GOHEI_MAGIC_DAMAGE;
    public static ModConfigSpec.DoubleValue GOHEI_DAMAGE;
    public static ModConfigSpec.DoubleValue GOHEI_MAGIC_DAMAGE;
    public static ModConfigSpec.IntValue GOHEI_BULLETS;
    public static ModConfigSpec.IntValue GOHEI_INTERVAL;
    public static ModConfigSpec.BooleanValue GOHEI_ATTACK_HOSTILE;
    public static ModConfigSpec.DoubleValue GOHEI_RANGE;
    public static ModConfigSpec.DoubleValue GOHEI_SPREAD;
    public static ModConfigSpec.BooleanValue HANETSUKI_FAIR;
    public static ModConfigSpec.DoubleValue GOHEI_QUICK_CHARGE;
    public static ModConfigSpec.IntValue GOHEI_MULTISHOT;
    public static ModConfigSpec.DoubleValue GOHEI_SIDE_DAMAGE;
    public static ModConfigSpec.DoubleValue GOHEI_SPEEDY;
    public static ModConfigSpec.IntValue GOHEI_IMPEDING_TICKS;
    public static ModConfigSpec.IntValue GOHEI_IMPEDING_LEVEL;
    public static ModConfigSpec.BooleanValue GOHEI_ENDERS_ENDER;
    public static ModConfigSpec.DoubleValue GOHEI_CORRECTION;
    public static ModConfigSpec.DoubleValue GOHEI_TURN_LIMIT;
    private static ModConfigSpec spec;
    private static volatile ReentrantLock editLock = new ReentrantLock();
    private static volatile ReentrantLock commonLock = new ReentrantLock();

    public enum Match {
        GOMOKU_MAID(3), GOMOKU_PLAYER(3),
        XIANGQI_MAID(5), XIANGQI_PLAYER(5),
        CHESS_MAID(5), CHESS_PLAYER(5),
        HANETSUKI_MAID(1), HANETSUKI_PLAYER(1);

        private final int reward;
        public ModConfigSpec.BooleanValue enabled;
        public ModConfigSpec.IntValue experience;

        Match(int reward) {
            this.reward = reward;
        }
    }

    public static boolean canUseGohei(InteractionHand hand) {
        return spec != null && spec.isLoaded() && (hand == InteractionHand.MAIN_HAND || GOHEI_OFFHAND.get());
    }

    /** 服务端在扣费前校验，客户端使用已同步的配置决定交互反馈和准星显示。 */
    public static boolean canFireGohei(InteractionHand hand) {
        return canUseGohei(hand) && GOHEI_ENABLED.get();
    }

    public static boolean taskDisabled(String id) {
        return spec != null && spec.isLoaded() && DISABLED_TASKS.get().contains(id) && !TaskIdle.UID.toString().equals(id);
    }

    public static boolean hasDisabledTasks() {
        return spec != null && spec.isLoaded() && !DISABLED_TASKS.get().isEmpty();
    }

    public static boolean baubleDisabled(Item item) {
        return spec != null && spec.isLoaded() && !DISABLED_BAUBLES.get().isEmpty()
                && DISABLED_BAUBLES.get().contains(BuiltInRegistries.ITEM.getKey(item).toString());
    }

    public static int maidGoheiRange() {
        int range = spec != null && spec.isLoaded() ? MaidGoheiConfig.RANGE.get() : 0;
        return range == 0 ? MaidConfig.DANMAKU_RANGE.get() : range;
    }

    public static float playerPowerLimit() {
        if (spec == null || !spec.isLoaded()) return PowerAttachment.MAX_POWER;
        double limit = PLAYER_POWER_LIMIT.get();
        return limit >= 0.01 && limit <= 1000 ? (float) limit : PowerAttachment.MAX_POWER;
    }

    public static void save() {
        spec.save();
    }

    // FCP 的文件监听线程会读盘后替换整份配置。save() 自身在写盘之后才加锁，无法保护之前的修改。
    public static void onLoading(ModConfig config) {
        boolean common = config.getType() == ModConfig.Type.COMMON && config.getSpec() == CommonConfig.CONFIG;
        if (!common && (config.getType() != ModConfig.Type.SERVER || config.getSpec() != spec)) return;
        try {
            var field = ModConfig.class.getDeclaredField("lock");
            if (field.trySetAccessible() && field.get(config) instanceof ReentrantLock lock) {
                if (common) commonLock = lock;
                else editLock = lock;
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // 不要求后续 FCP 版本继续保持同一私有字段。
        }
        TouhouLittleMaid.LOGGER.warn("Cannot share the server config reload lock. Avoid editing the file during OP changes.");
    }

    public static boolean edit(BooleanSupplier changes) {
        var lock = editLock;
        var common = commonLock;
        // OP 页面的一次提交可能同时修改两份配置。与文件监听器共用锁，始终按同一顺序获取。
        lock.lock();
        common.lock();
        try {
            return changes.getAsBoolean();
        } finally {
            common.unlock();
            lock.unlock();
        }
    }

    public static ModConfigSpec init() {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.comment("The maid pack that the client player needs to download, needs to fill in the URL value of the file");
        builder.comment("Example: [\"https://www.dropbox.com/download/apple.zip\", \"https://www.dropbox.com/download/cat.zip\"]");
        CLIENT_PACK_DOWNLOAD_URLS = builder.define("ClientPackDownloadUrls", Lists.newArrayList());

        builder.comment("When turned on, when the maid AI executes more than 50ms, the entity information of the problem will be logged");
        MAID_AI_TIME_DEBUG = builder.define("MaidAITimeDebug", false);

        builder.comment("Backup interval in game seconds (20 ticks each). A maid must be ticking when its backup is due.");
        MAID_BACKUP_INTERVAL_SECONDS = builder.defineInRange("MaidBackupIntervalSeconds", 60 * 3, 5, Integer.MAX_VALUE);

        builder.comment("Maximum backups kept per maid. Maids belonging to the same player do not share this limit.");
        MAID_BACKUP_MAX_COUNT = builder.defineInRange("MaidBackupMaxCount", 3, 1, 64);

        ALLOW_LUNCH_BAG = builder.define("AllowMaidLunchBag", true);

        PLAYER_POWER_LIMIT = builder.comment("Server-wide player P limit. Lowering trims excess P. Raising does not grant P.",
                        "Full-cost altar recipes and the Echo Bell use the current limit.")
                .defineInRange("PlayerPowerLimit", (double) PowerAttachment.MAX_POWER, 0.01, 1000.0);
        MEND_WITH_STORED_XP = builder.comment("Use stored maid XP for Mending. Does not change orb or P pickup.")
                .define("MaidMendWithStoredXp", true);
        MEND_INTERVAL = builder.comment("Seconds between attempts to mend one randomly selected equipped item or bauble.")
                .defineInRange("MaidMendIntervalSeconds", 20, 1, 3600);
        MEND_MIN = builder.comment("Durability restored per attempt, inclusive. Limited by existing damage and stored XP.")
                .defineInRange("MaidMendMin", 2, 1, 65535);
        MEND_MAX = builder.defineInRange("MaidMendMax", 4, 1, 65535);
        builder.comment("Only successful work and play actions can trigger a roll. Waiting never grants a reward.")
                .push("ActivityRewards");
        ACTIVITY_WORK_ENABLED = builder.define("MaidActivityWorkEnabled", true);
        ACTIVITY_PLAY_ENABLED = builder.define("MaidActivityPlayEnabled", true);
        ACTIVITY_INTERVAL = builder.comment("Minimum seconds between rolls for each maid. Work and play share the cooldown, even after a miss.")
                .defineInRange("MaidActivityIntervalSeconds", 60, 1, 3600);
        ACTIVITY_POWER_CHANCE = builder.comment("Chance (%) per roll to drop P near the maid. Zero disables P drops.")
                .defineInRange("MaidActivityPowerChance", 10, 0, 100);
        ACTIVITY_POWER_MIN = builder.comment("P per drop, inclusive, in steps of 0.01 P. Set both bounds equal for a fixed drop.",
                        "When a maid picks up a drop, each full 0.04 P in that drop yields 1 XP.")
                .defineInRange("MaidActivityPowerMin", 0.04, 0.01, 5.0);
        ACTIVITY_POWER_MAX = builder.defineInRange("MaidActivityPowerMax", 0.06, 0.01, 5.0);
        ACTIVITY_FAVOR_CHANCE = builder.comment("Independent chance (%) per roll to gain favorability. Zero disables this bonus.")
                .defineInRange("MaidActivityFavorChance", 10, 0, 100);
        ACTIVITY_FAVOR_MIN = builder.comment("Favorability per reward, inclusive. Set both bounds equal for a fixed gain.")
                .defineInRange("MaidActivityFavorMin", 1, 1, 384);
        ACTIVITY_FAVOR_MAX = builder.defineInRange("MaidActivityFavorMax", 1, 1, 384);
        builder.pop();
        CHEF_HAT_LIMIT = builder.defineInRange("ChefHatLimit", 3, 0, 30);
        COOKING_ACTION_INTERVAL = builder.comment("Base delay between cooking actions in ticks. Urgent wok turns take priority.")
                .defineInRange("CookingActionIntervalTicks", 5, 5, 60);
        COOKING_ACTION_RANDOM = builder.comment("Add a random delay from zero to this many ticks after each cooking action. Set to zero for fixed timing.")
                .defineInRange("CookingActionRandomTicks", 5, 0, 60);
        TANK_INTERVAL = builder.defineInRange("IbukiGourdIntervalTicks", 10, 1, 72000);
        FURNACE_INTERVAL = builder.defineInRange("MiniHakkeroIntervalTicks", 10, 1, 72000);
        DISABLED_TASKS = builder.define("DisabledTasks", Lists.newArrayList());
        DISABLED_BAUBLES = builder.define("DisabledBaubles", Lists.newArrayList());
        MAID_GOHEI_DAMAGE = builder.comment("Normal damage per maid projectile. -1 keeps attack, range and shot pattern scaling.")
                .defineInRange("MaidGoheiDamage", -1.0, -1.0, 2048.0);
        MAID_GOHEI_MAGIC_DAMAGE = builder.comment("Additional indirect magic damage per maid projectile.")
                .defineInRange("MaidGoheiMagicDamage", 0.0, 0.0, 2048.0);
        MaidGoheiConfig.init(builder);
        GOHEI_ENABLED = builder.define("AllowPlayerGohei", true);
        GOHEI_OFFHAND = builder.define("AllowPlayerGoheiOffhand", true);
        GOHEI_HOSTILE_ONLY = builder.define("PlayerGoheiHostileOnly", true);
        GOHEI_COST = builder.defineInRange("PlayerGoheiPowerCost", 0.1, 0.0, 5.0);

        GOHEI_AUTO_POWER = builder.define("PlayerGoheiAutoPower", true);
        GOHEI_DAMAGE = builder.defineInRange("PlayerGoheiDamage", 6.0, 0.0, 2048.0);
        GOHEI_MAGIC_DAMAGE = builder.comment("Indirect magic damage per player projectile. Multishot scales both damage components.")
                .defineInRange("PlayerGoheiMagicDamage", 4.0, 0.0, 2048.0);
        GOHEI_BULLETS = builder.defineInRange("PlayerGoheiBaseBullets", 1, 1, 16);
        GOHEI_INTERVAL = builder.defineInRange("PlayerGoheiIntervalTicks", 10, 1, 1200);
        GOHEI_ATTACK_HOSTILE = builder.define("PlayerGoheiAttackHostile", true);
        GOHEI_RANGE = builder.defineInRange("PlayerGoheiRange", 32.0, 1.0, 128.0);
        GOHEI_SPREAD = builder.comment("Maximum random deviation in degrees per player projectile. Zero keeps the fixed volley.")
                .defineInRange("PlayerGoheiSpreadDegrees", 1.0, 0.0, 15.0);
        GOHEI_QUICK_CHARGE = builder.defineInRange("PlayerGoheiQuickChargeTicksPerLevel", 0.5, 0.0, 1200.0);
        GOHEI_MULTISHOT = builder.defineInRange("PlayerGoheiMultishotExtraBullets", 2, 0, 16);
        GOHEI_SIDE_DAMAGE = builder.defineInRange("PlayerGoheiMultishotDamageMultiplier", 0.65, 0.0, 5.0);
        GOHEI_SPEEDY = builder.defineInRange("PlayerGoheiSpeedyBonusPerLevel", 0.25, 0.0, 2.0);
        GOHEI_IMPEDING_TICKS = builder.defineInRange("PlayerGoheiImpedingTicksPerLevel", 15, 0, 1200);
        GOHEI_IMPEDING_LEVEL = builder.defineInRange("PlayerGoheiImpedingMaxLevel", 2, 1, 10);
        GOHEI_ENDERS_ENDER = builder.define("PlayerGoheiEndersEnder", true);
        GOHEI_CORRECTION = builder.defineInRange("PlayerGoheiCorrectionDegreesPerLevel", 0.625, 0.0, 15.0);
        GOHEI_TURN_LIMIT = builder.defineInRange("PlayerGoheiCorrectionTotalDegrees", 30.0, 0.0, 180.0);

        builder.push("Games");
        for (Match match : Match.values()) {
            match.enabled = builder.define(match.name() + "_Enabled", true);
            match.experience = builder.defineInRange(match.name() + "_Experience", match.reward, 0, 10000);
        }
        HANETSUKI_FAIR = builder.comment("Limit maids to normal player sprint speed during Hanetsuki matches.")
                .define("HANETSUKI_FairMode", true);
        builder.pop();
        spec = builder.build();
        return spec;
    }

    private static String translateKey(String key) {
        return TRANSLATE_KEY + "." + key;
    }
}
