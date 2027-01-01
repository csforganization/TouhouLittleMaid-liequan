package com.github.tartaricacid.touhoulittlemaid.compat.cloth;

import com.github.tartaricacid.touhoulittlemaid.admin.AdminSettings.Field;
import com.github.tartaricacid.touhoulittlemaid.client.gui.admin.AdminUi;
import com.github.tartaricacid.touhoulittlemaid.client.gui.admin.AdminUi.Key;
import com.github.tartaricacid.touhoulittlemaid.client.gui.admin.AdminUi.Tone;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import me.shedaniel.clothconfig2.gui.entries.TooltipListEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.DoubleConsumer;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

/** Cloth 自定义条目保留未提交的原始输入。换页、搜索、缩放时只重排控件。 */
final class AdminField extends TooltipListEntry<Object> {
    final Field field;
    final double initial;
    final Key toggle;
    final EditBox input;
    final ItemStack icon;
    final Component explanation;
    final Component qualifiedLabel;
    final String search;
    private final Runnable changed;
    private String summary;
    private double value;
    private boolean valid;

    AdminField(Field field, double initial, Runnable changed, DoubleConsumer save) {
        super(field.label(), Optional::empty);
        this.field = field;
        this.initial = initial;
        this.changed = changed;
        this.icon = icon(field);
        // 搜索和复核会合并多个页签，标明同名的玩家、女仆参数分别属于哪一组。
        boolean gohei = field.group().equals("player_gohei") || field.group().equals("player_enchants")
                || field.group().equals("maid_gohei") || field.group().equals("maid_enchants");
        this.qualifiedLabel = switch (field.key()) {
            case "damage", "magic_damage", "maid_damage", "maid_magic_damage" -> field.label();
            default -> gohei ? text("op.tab." + field.group()).append(" · ").append(field.label()) : field.label();
        };
        this.explanation = switch (field.group()) {
            case "games" -> text(field.key().equals("hanetsuki_fair") ? "hanetsuki_fair_hint" : "reward_hint");
            case "tasks", "baubles" -> text("op." + field.group() + "_hint");
            default -> field.hint();
        };
        search = (field.key() + " " + field.label().getString() + " " + text(field.group()).getString()
                + " " + text("op.tab." + field.group()).getString()
                + " " + field.config().getPath().getLast()).toLowerCase(Locale.ROOT);
        if (field.toggle()) {
            input = null;
            toggle = new Key(0, 0, 58, 18, field.label(), () -> set(1 - value));
        } else {
            toggle = null;
            input = AdminUi.style(new EditBox(Minecraft.getInstance().font, 0, 0, 80, 12, field.label()) {
                @Override
                public void setFocused(boolean focus) {
                    super.setFocused(focus);
                    if (focus && field.group().equals("maid_enchants")) changed.run();
                }

                @Override
                public void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
                    // 未聚焦时避免长小数被输入框截断。聚焦编辑仍使用完整精度。
                    if (!isFocused() && summary != null) {
                        AdminUi.label(g, summary, getX(), getY(), getWidth(), AdminUi.INK);
                    } else super.extractWidgetRenderState(g, mx, my, delta);
                }
            });
            input.setResponder(this::parse);
        }
        set(initial);
        setErrorSupplier(() -> valid ? Optional.empty() : Optional.of(bounds()));
        saveCallback = ignored -> {
            if (valid && isEdited()) save.accept(value);
        };
    }

    private void parse(String raw) {
        summary = null;
        try {
            double number = field.integer() ? Integer.parseInt(raw) : Double.parseDouble(raw);
            valid = field.valid(number);
            if (valid) {
                value = number;
                if (field.formula() && number < 0) {
                    summary = text("op.automatic").getString();
                } else if (raw.length() > 9) {
                    var precise = BigDecimal.valueOf(number);
                    var rounded = precise.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
                    if (precise.compareTo(rounded) != 0) summary = "≈" + rounded.toPlainString();
                    else summary = rounded.toPlainString();
                }
            }
        } catch (NumberFormatException badNumber) {
            valid = false;
        }
        changed.run();
    }

    void set(double next) {
        value = next;
        valid = true;
        if (input == null) {
            toggle.setMessage(show(next));
            toggle.tone(next == 1 ? Tone.GOOD : Tone.QUIET);
            changed.run();
        } else {
            input.setValue(format(next));
            input.moveCursorToStart(false);
        }
    }

    void adjust(int sign) {
        double step = switch (field.key()) {
            case "quick_charge", "maid_quick_charge", "gohei_spread" -> 0.25;
            case "power", "correction", "maid_correction_rate", "activity_power_min", "activity_power_max",
                 "maid.replace_allay_percent", "misc.maid_fairy_power_point", "misc.player_death_loss_power_point",
                 "misc.shrine_lamp_effect_cost" -> 0.01;
            case "side_damage", "speedy", "maid_speed", "maid_inaccuracy", "maid_speedy", "maid_multishot_damage" -> 0.05;
            case "damage", "magic_damage", "maid_damage", "maid_magic_damage", "power_limit" -> 0.5;
            default -> 1;
        };
        double next = BigDecimal.valueOf(value).add(BigDecimal.valueOf(step * sign)).doubleValue();
        set(field.adjust(value, next));
    }

    boolean valid() { return valid; }
    double number() { return value; }

    static String format(double number) {
        String plain = BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
        return plain.length() > 48 ? Double.toString(number) : plain;
    }

    Component show(double n) {
        if (field.toggle()) return Component.translatable(n == 1 ? "options.on" : "options.off");
        if (field.formula() && n < 0) return text("op.automatic");
        return Component.literal(format(n));
    }

    Component bounds() {
        if (field.formula()) return text("op.formula_range", format(field.max()));
        return text(field.integer() ? "op.integer" : "op.decimal", format(field.min()), format(field.max()));
    }

    Component hint() {
        var label = qualifiedLabel.copy().append("\n").append(explanation);
        if (!field.toggle()) label.append("\n").append(bounds());
        label.append("\n").append(text("op.values", show(initial), show(field.defaultValue())));
        if (field.key().contains("/")) label.append("\n").append(field.key().substring(field.group().length() + 1));
        return label;
    }

    private static ItemStack icon(Field field) {
        String key = field.key();
        if (key.startsWith("tasks/")) {
            return TaskManager.findTask(Identifier.parse(key.substring(6))).map(task -> task.getIcon().copy()).orElse(ItemStack.EMPTY);
        }
        if (key.startsWith("baubles/")) {
            return BuiltInRegistries.ITEM.getOptional(Identifier.parse(key.substring(8))).orElse(Items.BARRIER).getDefaultInstance();
        }
        return (switch (key) {
            case "maid.maid_work_range", "maid.maid_non_home_range" -> Items.COMPASS;
            case "maid.maid_idle_range", "maid.maid_sleep_range" -> InitItems.WHITE_MAID_BED;
            case "maid.bow_range" -> Items.BOW;
            case "maid.cross_bow_range" -> Items.CROSSBOW;
            case "maid.danmaku_range" -> InitItems.SANAE_GOHEI;
            case "maid.trident_range" -> Items.TRIDENT;
            case "maid.feed_animal_max_number" -> Items.WHEAT;
            case "misc.maid_fairy_power_point", "misc.player_death_loss_power_point" -> InitItems.POWER_POINT;
            case "hats" -> InitItems.SCARLET_CHEF_HAT;
            case "tank_interval" -> InitItems.IBUKI_GOURD;
            case "furnace_interval" -> InitItems.MINI_HAKKERO;
            case "lunch_bag" -> Items.BUNDLE;
            case "power", "auto_power", "power_limit", "activity_power_chance", "activity_power_min", "activity_power_max" -> InitItems.POWER_POINT;
            case "activity_favor_chance", "activity_favor_min", "activity_favor_max" -> Items.POPPY;
            case "activity_work" -> Items.IRON_HOE;
            case "activity_play" -> Items.SNOWBALL;
            case "mend_with_stored_xp", "mend_min", "mend_max" -> Items.ANVIL;
            case "gohei" -> InitItems.HAKUREI_GOHEI;
            case "gohei_offhand" -> InitItems.SANAE_GOHEI;
            case "attack_hostile", "hostile" -> Items.ZOMBIE_HEAD;
            case "damage", "maid_damage" -> Items.IRON_SWORD;
            case "magic_damage", "maid_magic_damage" -> Items.AMETHYST_SHARD;
            case "bullets", "maid_bullets" -> Items.SNOWBALL;
            case "maid_group_fire" -> InitItems.SANAE_GOHEI;
            case "maid_small_at" -> Items.ZOMBIE_HEAD;
            case "maid_large_at" -> Items.CREEPER_HEAD;
            case "maid_small_bullets" -> Items.ENDER_PEARL;
            case "maid_large_bullets" -> Items.FIRE_CHARGE;
            case "maid_single_angle", "maid_small_angle", "maid_large_angle" -> Items.COMPASS;
            case "maid_lifetime" -> Items.REPEATER;
            case "interval", "cooking_interval", "maid_interval", "mend_interval", "activity_interval" -> Items.CLOCK;
            case "cooking_random" -> Items.RABBIT_FOOT;
            case "range", "maid_range" -> Items.SPYGLASS;
            case "gohei_spread", "maid_inaccuracy" -> Items.TARGET;
            case "quick_charge", "maid_quick_charge" -> Items.CROSSBOW;
            case "multishot", "side_damage", "maid_multishot", "maid_multishot_damage" -> Items.ARROW;
            case "speedy", "maid_speed", "maid_speedy" -> Items.FEATHER;
            case "impeding_ticks", "impeding_level", "maid_impeding_base", "maid_impeding_ticks", "maid_impeding_level" -> Items.COBWEB;
            case "enders_ender", "maid_enders_ender" -> Items.ENDER_PEARL;
            case "correction", "turn_limit", "maid_correction", "maid_correction_rate", "maid_turn_limit" -> Items.COMPASS;
            case "gomoku_maid", "gomoku_player" -> InitItems.GOMOKU;
            case "xiangqi_maid", "xiangqi_player" -> InitItems.CCHESS;
            case "chess_maid", "chess_player" -> InitItems.WCHESS;
            case "hanetsuki_maid", "hanetsuki_player" -> Items.FEATHER;
            case "hanetsuki_fair" -> Items.LEATHER_BOOTS;
            default -> field.group().equals("global") ? Items.BOOK : Items.EXPERIENCE_BOTTLE;
        }).getDefaultInstance();
    }

    private Object typed(double n) {
        if (field.toggle()) return n == 1;
        if (field.integer()) return (int) n;
        return n;
    }

    @Override public Object getValue() { return typed(value); }
    @Override public Optional<Object> getDefaultValue() { return Optional.of(typed(field.defaultValue())); }
    @Override public boolean isEdited() { return !valid || value != initial; }
    @Override public List<AbstractWidget> children() { return List.of(input == null ? toggle : input); }
    @Override public List<AbstractWidget> narratables() { return children(); }
}
