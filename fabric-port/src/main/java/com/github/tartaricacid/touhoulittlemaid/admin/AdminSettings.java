package com.github.tartaricacid.touhoulittlemaid.admin;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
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

        public boolean toggle() {
            return config instanceof ModConfigSpec.BooleanValue || restriction();
        }

        public boolean integer() {
            return config instanceof ModConfigSpec.IntValue;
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

    /** 提交前整批校验，旧页面只能更改打开后未被其他管理员调整的项。 */
    static boolean save(Map<String, Double> original, Map<String, Double> changes) {
        if (changes.isEmpty()) return true;
        return ServerConfig.edit(() -> applyChanges(original, changes));
    }

    private static boolean applyChanges(Map<String, Double> original, Map<String, Double> changes) {
        Map<String, Field> fields = new LinkedHashMap<>();
        for (var field : fields()) fields.put(field.key(), field);
        for (var change : changes.entrySet()) {
            Field field = fields.get(change.getKey());
            if (field == null || !field.valid(change.getValue())
                    || !Double.valueOf(field.current()).equals(original.get(field.key()))) return false;
        }
        if (!validGroupSizes(changes)) return false;
        changes.forEach((key, value) -> fields.get(key).apply(value));
        ServerConfig.save();
        return true;
    }
}
