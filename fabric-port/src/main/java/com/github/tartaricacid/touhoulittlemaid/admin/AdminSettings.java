package com.github.tartaricacid.touhoulittlemaid.admin;

import com.github.tartaricacid.touhoulittlemaid.config.CommonConfig;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.AIConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.ChairConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.item.bauble.BaubleManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

/** 两种界面共用的设置白名单。客户端只用定义和默认值，当前值来自服务端快照。 */
public final class AdminSettings {
    private AdminSettings() {}

    public record Field(String group, String key, Component label, ModConfigSpec.ConfigValue<?> config) {
        private Field(String group, String key, ModConfigSpec.ConfigValue<?> config) {
            this(group, key, text(key), config);
        }

        private static Field global(String key, ModConfigSpec.ConfigValue<?> config) {
            return new Field("global", key, Component.translatable("config.touhou_little_maid." + key), config);
        }

        public Component hint() {
            return group.equals("global") ? Component.translatable("config.touhou_little_maid." + key + ".tooltip")
                    : text(key + "_hint");
        }

        public boolean toggle() {
            return config instanceof ModConfigSpec.BooleanValue || restriction();
        }

        public boolean integer() {
            return config instanceof ModConfigSpec.IntValue;
        }

        public boolean activityPower() {
            return config == ServerConfig.ACTIVITY_POWER_MIN || config == ServerConfig.ACTIVITY_POWER_MAX;
        }

        public double min() {
            return toggle() ? 0 : ((Number) config.getSpec().getRange().getMin()).doubleValue();
        }

        public double max() {
            return toggle() ? 1 : ((Number) config.getSpec().getRange().getMax()).doubleValue();
        }

        public double defaultValue() {
            return restriction() ? 1 : numeric(config.getDefault());
        }

        public boolean formula() {
            return config == ServerConfig.MAID_GOHEI_DAMAGE;
        }

        public double adjust(double old, double next) {
            if (formula() && next < 0) {
                if (old < 0 && next > old) return 0;
                return old > 0 ? 0 : -1;
            }
            return Math.clamp(next, min(), max());
        }

        public boolean valid(double value) {
            return Double.isFinite(value) && value >= min() && value <= max()
                    && (!activityPower() || value == Math.round(value * 100) / 100.0)
                    && (!formula() || value == -1 || value >= 0)
                    && (!(toggle() || integer()) || value == Math.rint(value));
        }

        private boolean restriction() {
            return config == ServerConfig.DISABLED_TASKS || config == ServerConfig.DISABLED_BAUBLES;
        }

        private String id() {
            return key.substring(group.length() + 1);
        }

        private static double numeric(Object value) {
            if (value instanceof Boolean b) return b ? 1 : 0;
            return ((Number) value).doubleValue();
        }

        double current() {
            if (restriction()) return ((List<?>) config.get()).contains(id()) ? 0 : 1;
            return numeric(config.get());
        }

        private void apply(double value) {
            if (config instanceof ModConfigSpec.BooleanValue flag) flag.set(value == 1);
            else if (config instanceof ModConfigSpec.IntValue number) number.set((int) value);
            else if (config instanceof ModConfigSpec.DoubleValue number) number.set(value);
            else if (restriction()) {
                // 只修改已注册的这一项，保留暂时缺失的联动模组条目。
                var list = config == ServerConfig.DISABLED_TASKS ? ServerConfig.DISABLED_TASKS : ServerConfig.DISABLED_BAUBLES;
                var updated = new ArrayList<>(list.get());
                if (value == 1) updated.removeIf(id()::equals);
                else if (!updated.contains(id())) updated.add(id());
                list.set(updated);
            }
        }
    }

    public static List<Field> fields() {
        var fields = new ArrayList<Field>();
        fields.add(new Field("rules", "power_limit", ServerConfig.PLAYER_POWER_LIMIT));
        fields.add(new Field("rules", "hats", ServerConfig.CHEF_HAT_LIMIT));
        fields.add(new Field("rules", "cooking_interval", ServerConfig.COOKING_ACTION_INTERVAL));
        fields.add(new Field("rules", "cooking_random", ServerConfig.COOKING_ACTION_RANDOM));
        fields.add(new Field("rules", "tank_interval", ServerConfig.TANK_INTERVAL));
        fields.add(new Field("rules", "furnace_interval", ServerConfig.FURNACE_INTERVAL));
        fields.add(new Field("rules", "lunch_bag", ServerConfig.ALLOW_LUNCH_BAG));
        fields.add(new Field("rules", "mend_with_stored_xp", ServerConfig.MEND_WITH_STORED_XP));
        fields.add(new Field("rules", "mend_interval", ServerConfig.MEND_INTERVAL));
        fields.add(new Field("rules", "mend_min", ServerConfig.MEND_MIN));
        fields.add(new Field("rules", "mend_max", ServerConfig.MEND_MAX));
        fields.add(new Field("rules", "activity_work", ServerConfig.ACTIVITY_WORK_ENABLED));
        fields.add(new Field("rules", "activity_play", ServerConfig.ACTIVITY_PLAY_ENABLED));
        fields.add(new Field("rules", "activity_interval", ServerConfig.ACTIVITY_INTERVAL));
        fields.add(new Field("rules", "activity_power_chance", ServerConfig.ACTIVITY_POWER_CHANCE));
        fields.add(new Field("rules", "activity_power_min", ServerConfig.ACTIVITY_POWER_MIN));
        fields.add(new Field("rules", "activity_power_max", ServerConfig.ACTIVITY_POWER_MAX));
        fields.add(new Field("rules", "activity_favor_chance", ServerConfig.ACTIVITY_FAVOR_CHANCE));
        fields.add(new Field("rules", "activity_favor_min", ServerConfig.ACTIVITY_FAVOR_MIN));
        fields.add(new Field("rules", "activity_favor_max", ServerConfig.ACTIVITY_FAVOR_MAX));
        // COMMON 文件中实际由服务端执行的规则。只同步明确列出的数字与开关，不传送文本、代理或站点信息。
        fields.add(Field.global("maid.maid_work_range", MaidConfig.MAID_WORK_RANGE));
        fields.add(Field.global("maid.maid_idle_range", MaidConfig.MAID_IDLE_RANGE));
        fields.add(Field.global("maid.maid_sleep_range", MaidConfig.MAID_SLEEP_RANGE));
        fields.add(Field.global("maid.maid_non_home_range", MaidConfig.MAID_NON_HOME_RANGE));
        fields.add(Field.global("maid.bow_range", MaidConfig.BOW_RANGE));
        fields.add(Field.global("maid.cross_bow_range", MaidConfig.CROSS_BOW_RANGE));
        fields.add(Field.global("maid.danmaku_range", MaidConfig.DANMAKU_RANGE));
        fields.add(Field.global("maid.trident_range", MaidConfig.TRIDENT_RANGE));
        fields.add(Field.global("maid.feed_animal_max_number", MaidConfig.FEED_ANIMAL_MAX_NUMBER));
        fields.add(Field.global("maid.owner_max_maid_num", MaidConfig.OWNER_MAX_MAID_NUM));
        fields.add(Field.global("maid.maid_change_model", MaidConfig.MAID_CHANGE_MODEL));
        fields.add(Field.global("maid.maid_gomoku_owner_limit", MaidConfig.MAID_GOMOKU_OWNER_LIMIT));
        fields.add(Field.global("maid.replace_allay_percent", MaidConfig.REPLACE_ALLAY_PERCENT));
        fields.add(Field.global("maid.enable_emoji", MaidConfig.ENABLE_EMOJI));
        fields.add(Field.global("maid.emoji_check_rate", MaidConfig.EMOJI_CHECK_RATE));
        fields.add(Field.global("maid.image_emoji_weight", MaidConfig.IMAGE_EMOJI_WEIGHT));
        fields.add(Field.global("maid.kaomoji_emoji_weight", MaidConfig.KAOMOJI_EMOJI_WEIGHT));
        fields.add(Field.global("chair.chair_change_model", ChairConfig.CHAIR_CHANGE_MODEL));
        fields.add(Field.global("chair.chair_can_destroyed_by_anyone", ChairConfig.CHAIR_CAN_DESTROYED_BY_ANYONE));
        fields.add(Field.global("misc.maid_fairy_power_point", MiscConfig.MAID_FAIRY_POWER_POINT));
        fields.add(Field.global("misc.maid_fairy_spawn_probability", MiscConfig.MAID_FAIRY_SPAWN_PROBABILITY));
        fields.add(Field.global("misc.player_death_loss_power_point", MiscConfig.PLAYER_DEATH_LOSS_POWER_POINT));
        fields.add(Field.global("misc.give_smart_slab", MiscConfig.GIVE_SMART_SLAB));
        fields.add(Field.global("misc.give_patchouli_book", MiscConfig.GIVE_PATCHOULI_BOOK));
        fields.add(Field.global("misc.shrine_lamp_effect_cost", MiscConfig.SHRINE_LAMP_EFFECT_COST));
        fields.add(Field.global("misc.shrine_lamp_max_storage", MiscConfig.SHRINE_LAMP_MAX_STORAGE));
        fields.add(Field.global("misc.shrine_lamp_max_range", MiscConfig.SHRINE_LAMP_MAX_RANGE));
        fields.add(Field.global("misc.scarecrow_range", MiscConfig.SCARECROW_RANGE));
        fields.add(Field.global("global_ai.llm_enable", AIConfig.LLM_ENABLED));
        fields.add(Field.global("global_ai.auto_gen_setting_enabled", AIConfig.AUTO_GEN_SETTING_ENABLED));
        fields.add(Field.global("global_ai.maid_history_compress_token_limit", AIConfig.MAID_HISTORY_COMPRESS_TOKEN_LIMIT));
        fields.add(Field.global("global_ai.max_tokens_per_player", AIConfig.MAX_TOKENS_PER_PLAYER));
        fields.add(Field.global("global_ai.tts_enable", AIConfig.TTS_ENABLED));
        fields.add(new Field("player_gohei", "gohei", ServerConfig.GOHEI_ENABLED));
        fields.add(new Field("player_gohei", "gohei_offhand", ServerConfig.GOHEI_OFFHAND));
        fields.add(new Field("player_gohei", "damage", ServerConfig.GOHEI_DAMAGE));
        fields.add(new Field("player_gohei", "magic_damage", ServerConfig.GOHEI_MAGIC_DAMAGE));
        fields.add(new Field("player_gohei", "bullets", ServerConfig.GOHEI_BULLETS));
        fields.add(new Field("player_gohei", "interval", ServerConfig.GOHEI_INTERVAL));
        fields.add(new Field("player_gohei", "range", ServerConfig.GOHEI_RANGE));
        fields.add(new Field("player_gohei", "gohei_spread", ServerConfig.GOHEI_SPREAD));
        fields.add(new Field("player_gohei", "power", ServerConfig.GOHEI_COST));
        fields.add(new Field("player_gohei", "auto_power", ServerConfig.GOHEI_AUTO_POWER));
        fields.add(new Field("player_gohei", "attack_hostile", ServerConfig.GOHEI_ATTACK_HOSTILE));
        fields.add(new Field("player_gohei", "hostile", ServerConfig.GOHEI_HOSTILE_ONLY));
        fields.add(new Field("player_enchants", "quick_charge", ServerConfig.GOHEI_QUICK_CHARGE));
        fields.add(new Field("player_enchants", "multishot", ServerConfig.GOHEI_MULTISHOT));
        fields.add(new Field("player_enchants", "side_damage", ServerConfig.GOHEI_SIDE_DAMAGE));
        fields.add(new Field("player_enchants", "speedy", ServerConfig.GOHEI_SPEEDY));
        fields.add(new Field("player_enchants", "impeding_ticks", ServerConfig.GOHEI_IMPEDING_TICKS));
        fields.add(new Field("player_enchants", "impeding_level", ServerConfig.GOHEI_IMPEDING_LEVEL));
        fields.add(new Field("player_enchants", "enders_ender", ServerConfig.GOHEI_ENDERS_ENDER));
        fields.add(new Field("player_enchants", "correction", ServerConfig.GOHEI_CORRECTION));
        fields.add(new Field("player_enchants", "turn_limit", ServerConfig.GOHEI_TURN_LIMIT));
        fields.add(new Field("maid_gohei", "maid_group_fire", MaidGoheiConfig.GROUP_FIRE));
        fields.add(new Field("maid_gohei", "maid_bullets", MaidGoheiConfig.BULLETS));
        fields.add(new Field("maid_gohei", "maid_small_at", MaidGoheiConfig.SMALL_AT));
        fields.add(new Field("maid_gohei", "maid_small_bullets", MaidGoheiConfig.SMALL_BULLETS));
        fields.add(new Field("maid_gohei", "maid_large_at", MaidGoheiConfig.LARGE_AT));
        fields.add(new Field("maid_gohei", "maid_large_bullets", MaidGoheiConfig.LARGE_BULLETS));
        fields.add(new Field("maid_gohei", "maid_interval", MaidGoheiConfig.INTERVAL));
        fields.add(new Field("maid_gohei", "maid_range", MaidGoheiConfig.RANGE));
        fields.add(new Field("maid_gohei", "maid_damage", ServerConfig.MAID_GOHEI_DAMAGE));
        fields.add(new Field("maid_gohei", "maid_magic_damage", ServerConfig.MAID_GOHEI_MAGIC_DAMAGE));
        fields.add(new Field("maid_gohei", "maid_lifetime", MaidGoheiConfig.LIFETIME));
        fields.add(new Field("maid_gohei", "maid_speed", MaidGoheiConfig.SPEED));
        fields.add(new Field("maid_gohei", "maid_single_angle", MaidGoheiConfig.SINGLE_ANGLE));
        fields.add(new Field("maid_gohei", "maid_small_angle", MaidGoheiConfig.SMALL_ANGLE));
        fields.add(new Field("maid_gohei", "maid_large_angle", MaidGoheiConfig.LARGE_ANGLE));
        fields.add(new Field("maid_gohei", "maid_inaccuracy", MaidGoheiConfig.INACCURACY));
        fields.add(new Field("maid_enchants", "maid_quick_charge", MaidGoheiConfig.QUICK_CHARGE));
        fields.add(new Field("maid_enchants", "maid_multishot", MaidGoheiConfig.MULTISHOT));
        fields.add(new Field("maid_enchants", "maid_multishot_damage", MaidGoheiConfig.MULTISHOT_DAMAGE));
        fields.add(new Field("maid_enchants", "maid_speedy", MaidGoheiConfig.SPEEDY));
        fields.add(new Field("maid_enchants", "maid_impeding_base", MaidGoheiConfig.IMPEDING_BASE));
        fields.add(new Field("maid_enchants", "maid_impeding_ticks", MaidGoheiConfig.IMPEDING_TICKS));
        fields.add(new Field("maid_enchants", "maid_impeding_level", MaidGoheiConfig.IMPEDING_LEVEL));
        fields.add(new Field("maid_enchants", "maid_enders_ender", MaidGoheiConfig.ENDERS_ENDER));
        fields.add(new Field("maid_enchants", "maid_correction", MaidGoheiConfig.TRAJECTORY_CORRECTION));
        fields.add(new Field("maid_enchants", "maid_correction_rate", MaidGoheiConfig.CORRECTION_DEGREES));
        fields.add(new Field("maid_enchants", "maid_turn_limit", MaidGoheiConfig.TURN_LIMIT));
        for (var match : ServerConfig.Match.values()) {
            String name = match.name().toLowerCase(Locale.ROOT);
            fields.add(new Field("games", name, match.enabled));
            fields.add(new Field("games", name + "_xp", text(name).append(" · ").append(text("xp")), match.experience));
        }
        fields.add(new Field("games", "hanetsuki_fair", ServerConfig.HANETSUKI_FAIR));
        TaskManager.getTaskIndex().stream().filter(task -> task != TaskManager.getIdleTask()).forEach(task ->
                fields.add(new Field("tasks", "tasks/" + task.getUid(), task.getName(), ServerConfig.DISABLED_TASKS)));
        BaubleManager.registeredItems().stream().sorted(Comparator.comparing(BuiltInRegistries.ITEM::getKey)).forEach(item ->
                fields.add(new Field("baubles", "baubles/" + BuiltInRegistries.ITEM.getKey(item),
                        item.getDefaultInstance().getHoverName(), ServerConfig.DISABLED_BAUBLES)));
        return fields;
    }

    static Map<String, Double> snapshot() {
        Map<String, Double> values = new LinkedHashMap<>();
        for (var field : fields()) values.put(field.key(), field.current());
        return Map.copyOf(values);
    }

    static boolean validGroupSizes(Map<String, Double> changes) {
        if (!changes.containsKey("maid_small_at") && !changes.containsKey("maid_large_at")) return true;
        return changes.getOrDefault("maid_small_at", MaidGoheiConfig.SMALL_AT.get().doubleValue())
                < changes.getOrDefault("maid_large_at", MaidGoheiConfig.LARGE_AT.get().doubleValue());
    }

    static boolean validRewardRanges(Map<String, Double> changes) {
        return validRange(changes, "mend", ServerConfig.MEND_MIN, ServerConfig.MEND_MAX)
                && validRange(changes, "activity_power", ServerConfig.ACTIVITY_POWER_MIN, ServerConfig.ACTIVITY_POWER_MAX)
                && validRange(changes, "activity_favor", ServerConfig.ACTIVITY_FAVOR_MIN, ServerConfig.ACTIVITY_FAVOR_MAX);
    }

    private static boolean validRange(Map<String, Double> changes, String key,
                                      ModConfigSpec.ConfigValue<? extends Number> min, ModConfigSpec.ConfigValue<? extends Number> max) {
        if (!changes.containsKey(key + "_min") && !changes.containsKey(key + "_max")) return true;
        return changes.getOrDefault(key + "_min", min.get().doubleValue()) <= changes.getOrDefault(key + "_max", max.get().doubleValue());
    }

    /** 提交前整批校验，旧页面只能更改打开后未被其他管理员调整的项。 */
    static boolean save(Map<String, Double> original, Map<String, Double> changes) {
        if (changes.isEmpty()) return true;
        return ServerConfig.edit(() -> applyChanges(original, changes));
    }

    private static boolean applyChanges(Map<String, Double> original, Map<String, Double> changes) {
        Map<String, Field> fields = new LinkedHashMap<>();
        for (var field : fields()) fields.put(field.key(), field);
        boolean common = false;
        boolean server = false;
        for (var change : changes.entrySet()) {
            Field field = fields.get(change.getKey());
            if (field == null || !field.valid(change.getValue())
                    || !Double.valueOf(field.current()).equals(original.get(field.key()))) return false;
            if (field.group().equals("global")) common = true;
            else server = true;
        }
        if (!validGroupSizes(changes) || !validRewardRanges(changes)) return false;
        changes.forEach((key, value) -> fields.get(key).apply(value));
        if (common) CommonConfig.CONFIG.save();
        if (server) ServerConfig.save();
        return true;
    }
}
