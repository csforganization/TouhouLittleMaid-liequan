package com.github.tartaricacid.touhoulittlemaid.compat.cloth;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidGoheiConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.projectile.CorrectionCone;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;
import static com.github.tartaricacid.touhoulittlemaid.compat.cloth.AdminConfigScreen.amount;

/** 只在面板内容改变时，用尚未提交的输入预览主手御币已有附魔的效果。 */
final class MaidEnchantPreview {
    private static final List<String> REQUIRED = List.of("maid_interval", "maid_bullets", "maid_quick_charge",
            "maid_multishot", "maid_multishot_damage", "maid_speedy", "maid_impeding_base", "maid_impeding_ticks",
            "maid_impeding_level", "maid_enders_ender", "maid_correction", "maid_correction_rate", "maid_turn_limit");

    private MaidEnchantPreview() {}

    static Component describe(Map<String, AdminField> fields, String key, Font font, int width) {
        if (key == null || !fields.keySet().containsAll(REQUIRED)) return text("op.maid_requires_enchant");
        return switch (key) {
            case "maid_multishot", "maid_multishot_damage" -> {
                int base = (int) fields.get("maid_bullets").number();
                int extra = (int) fields.get("maid_multishot").number();
                double factor = extra > 0 ? fields.get("maid_multishot_damage").number() : 1;
                yield text("op.maid_multi_preview", base, MaidGoheiConfig.baseCount(base, extra), amount(BigDecimal.valueOf(factor)));
            }
            case "maid_speedy" -> {
                var bonus = BigDecimal.valueOf(fields.get(key).number()).movePointRight(2);
                yield text("op.maid_speed_preview", amount(bonus), amount(bonus.add(bonus)));
            }
            case "maid_impeding_base", "maid_impeding_ticks", "maid_impeding_level" -> {
                int base = (int) fields.get("maid_impeding_base").number();
                int ticks = (int) fields.get("maid_impeding_ticks").number();
                int limit = (int) fields.get("maid_impeding_level").number();
                if (base == 0 && ticks == 0) yield text("op.maid_slow_off");
                yield text("op.maid_slow_preview", MaidGoheiConfig.slowLevel(1, limit), MaidGoheiConfig.slowTicks(1, base, ticks),
                        MaidGoheiConfig.slowLevel(4, limit), MaidGoheiConfig.slowTicks(4, base, ticks));
            }
            case "maid_enders_ender" -> text(fields.get(key).number() == 1 ? "op.maid_ender_on" : "op.maid_ender_off");
            case "maid_correction", "maid_correction_rate", "maid_turn_limit" -> {
                if (fields.get("maid_correction").number() == 0) yield text("op.maid_turn_off");
                double rate = fields.get("maid_correction_rate").number();
                double limit = fields.get("maid_turn_limit").number();
                double max = CorrectionCone.firstTurnDegrees(4, rate, limit);
                if (max == 0) yield text("op.maid_turn_zero");
                yield text("op.maid_turn_preview", amount(BigDecimal.valueOf(CorrectionCone.firstTurnDegrees(1, rate, limit))),
                        amount(BigDecimal.valueOf(max)), amount(BigDecimal.valueOf(limit)));
            }
            default -> {
                int base = (int) fields.get("maid_interval").number();
                double bonus = fields.get("maid_quick_charge").number();
                Object[] values = {base, amount(MaidGoheiConfig.interval(base, bonus, 1)),
                        amount(MaidGoheiConfig.interval(base, bonus, 2)), amount(MaidGoheiConfig.interval(base, bonus, 3))};
                var preview = text("op.maid_cadence", values);
                yield font.width(preview) <= width ? preview : text("op.maid_compact_cadence", values);
            }
        };
    }
}
