package com.github.tartaricacid.touhoulittlemaid.admin;

import com.github.tartaricacid.touhoulittlemaid.network.message.AdminEditPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.AdminSettingsPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage;
import com.github.tartaricacid.touhoulittlemaid.util.GameModeUtil;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

public final class AdminPanel {
    private static final int PAGE = 10;

    private AdminPanel() {}

    private record Page(UUID token, long expires, Map<String, Double> values) {}
    private static final Map<ServerPlayer, Page> OPEN = new WeakHashMap<>();

    static boolean allowed(ServerPlayer player) {
        return player.isAlive() && GameModeUtil.canEditServerSettings(player);
    }

    public static int open(ServerPlayer player) {
        if (!allowed(player)) return 0;
        MaidBrowser.close(player);
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        var values = AdminSettings.snapshot();
        if (!ServerPlayNetworking.canSend(player, AdminSettingsPackage.TYPE) || values.size() > 512
                || values.keySet().stream().anyMatch(key -> key.length() > 256)) {
            fallback(player);
            return 1;
        }
        var page = new Page(UUID.randomUUID(), player.level().getGameTime() + 12000, values);
        OPEN.put(player, page);
        ServerPlayNetworking.send(player, new AdminSettingsPackage(page.token(), values));
        return 1;
    }

    public static void handle(ServerPlayer player, AdminEditPackage message) {
        var page = OPEN.get(player);
        if (page == null || !page.token().equals(message.token())) {
            player.sendSystemMessage(text("expired"));
            return;
        }
        OPEN.remove(player);
        if (!allowed(player) || player.level().getGameTime() > page.expires()
                || message.action() != AdminEditPackage.SAVE && !message.changes().isEmpty()) {
            player.sendSystemMessage(text("expired"));
            return;
        }
        switch (message.action()) {
            case AdminEditPackage.SAVE -> player.sendSystemMessage(
                    text(AdminSettings.save(page.values(), message.changes()) ? "saved" : "conflict"));
            case AdminEditPackage.FALLBACK -> fallback(player);
            case AdminEditPackage.OWNERS -> owners(player, 0);
            case AdminEditPackage.REGISTER -> confirmRegistration(player);
            default -> player.sendSystemMessage(text("expired"));
        }
    }

    private static void confirmRegistration(ServerPlayer player) {
        var hand = player.getMainHandItem().copy();
        new MaidPanel(text("register"), true).message(text("browser.register_tip"))
                .button(text("back"), AdminPanel::fallback).button(text("confirm"), p -> {
                    if (ItemStack.matches(hand, p.getMainHandItem())) register(p);
                    else p.sendSystemMessage(text("result.changed"));
                }).show(player);
    }

    private static void register(ServerPlayer player) {
        var result = MaidArchive.get(player.level()).register(player);
        player.sendSystemMessage(text("result." + result.name().toLowerCase(Locale.ROOT)));
        owners(player, 0);
    }

    private static void fallback(ServerPlayer player) {
        var page = new MaidPanel(text("admin"), true).button(text("owners"), p -> owners(p, 0));
        AdminSettings.fields().stream().map(AdminSettings.Field::group).distinct().forEach(group ->
                page.button(text(group), p -> group(p, group, 0)));
        if (!ServerPlayNetworking.canSend(player, MaidBrowserPackage.TYPE)) {
            page.button(text("register"), AdminPanel::confirmRegistration);
        }
        page.show(player);
    }

    private static Component display(AdminSettings.Field field, double value) {
        if (!field.toggle()) return Component.literal(BigDecimal.valueOf(value).stripTrailingZeros().toPlainString());
        return Component.translatable(value == 1 ? "options.on" : "options.off")
                .withStyle(value == 1 ? ChatFormatting.GREEN : ChatFormatting.RED);
    }

    private static void group(ServerPlayer player, String group, int start) {
        var page = new MaidPanel(text(group), true);
        var fields = AdminSettings.fields().stream().filter(field -> field.group().equals(group)).toList();
        // 两个女仆页按弹型、射击参数和附魔分段，三个弹道修正项始终在同一页。
        int size = switch (group) {
            case "maid_gohei", "maid_enchants" -> 8;
            case "rules" -> 11;
            default -> PAGE;
        };
        if (group.equals("maid_enchants")) page.message(text("op.maid_requires_enchant"));
        fields.stream().skip(start).limit(size).forEach(field -> {
            double old = field.current();
            page.button(field.label().copy().append(" · ").append(display(field, old)), p -> {
                if (field.toggle()) {
                    change(p, field, old, 1 - old);
                    group(p, group, start);
                } else {
                    edit(p, field, start);
                }
            });
        });
        pages(page, start, fields.size(), size, (p, n) -> group(p, group, n));
        page.button(text("back"), AdminPanel::fallback).show(player);
    }

    private static void change(ServerPlayer player, AdminSettings.Field field, double old, double value) {
        var change = Map.of(field.key(), value);
        if (!AdminSettings.validGroupSizes(change)) player.sendSystemMessage(text("op.maid_thresholds"));
        else if (!AdminSettings.validRewardRanges(change)) player.sendSystemMessage(text("op.activity_bounds"));
        else if (!AdminSettings.save(Map.of(field.key(), old), change)) player.sendSystemMessage(text("conflict"));
    }

    private static void edit(ServerPlayer player, AdminSettings.Field field, int start) {
        double value = field.current();
        edit(player, field, start, value, value);
    }

    private static void edit(ServerPlayer player, AdminSettings.Field field, int start, double original, double value) {
        var page = new MaidPanel(field.label(), true);
        boolean powerLimit = field.key().equals("power_limit");
        // 上限下调会截去余额，允许先调整、重置或返回，只有确认时才整次提交。
        BiConsumer<ServerPlayer, Double> adjust = (p, next) -> {
            if (powerLimit) {
                edit(p, field, start, original, next);
            } else {
                change(p, field, original, next);
                edit(p, field, start);
            }
        };
        page.message(display(field, value).copy().append("   [").append(display(field, field.min()))
                .append(" – ").append(display(field, field.max())).append("]"));
        boolean showHint = switch (field.key()) {
            case "quick_charge", "gohei_spread", "damage", "magic_damage", "side_damage",
                 "power_limit", "cooking_interval", "cooking_random" -> true;
            default -> field.group().equals("global") || field.key().startsWith("activity_") || field.key().startsWith("mend_")
                    || field.group().equals("maid_gohei") || field.group().equals("maid_enchants");
        };
        if (showHint) page.message(field.hint());
        if (powerLimit && value < original) page.message(text("op.power_reduce", display(field, value)).withStyle(ChatFormatting.RED));
        for (double step : new double[]{0.001, 0.01, 0.1, 1, 10, 100, 1000}) {
            if (field.integer() && step < 1 || field.activityPower() && step < 0.01 || step > field.max()) continue;
            for (double delta : new double[]{-step, step}) {
                page.button(Component.literal(delta > 0 ? "+" : "").append(display(field, delta)), p -> {
                    double next = Math.round((value + delta) * 1_000_000) / 1_000_000.0;
                    adjust.accept(p, field.adjust(value, next));
                });
            }
        }
        page.button(Component.translatable("controls.reset"), p -> adjust.accept(p, field.defaultValue()));
        if (powerLimit && value != original) {
            page.button(text("confirm"), p -> {
                change(p, field, original, value);
                group(p, field.group(), start);
            });
        }
        page.button(text("back"), p -> group(p, field.group(), start)).show(player);
    }

    private static void pages(MaidPanel page, int start, int total, int size, BiConsumer<ServerPlayer, Integer> open) {
        if (total <= size) return;
        page.message(Component.literal((start / size + 1) + " / " + Math.ceilDiv(total, size)));
        if (start > 0) page.button(text("previous"), p -> open.accept(p, start - size));
        if (start + size < total) page.button(text("next"), p -> open.accept(p, start + size));
    }

    private static void owners(ServerPlayer player, int start) {
        if (start == 0 && MaidBrowser.open(player)) return;
        var page = new MaidPanel(text("owners"), true);
        Map<UUID, List<MaidArchive.Entry>> owners = MaidArchive.get(player.level()).entries(player.level()).stream()
                .collect(Collectors.groupingBy(MaidArchive.Entry::owner, LinkedHashMap::new, Collectors.toList()));
        owners.entrySet().stream().skip(start).limit(PAGE).forEach(group -> {
            UUID id = group.getKey();
            var online = player.level().getServer().getPlayerList().getPlayer(id);
            var name = online == null ? group.getValue().stream().map(MaidArchive.Entry::ownerName)
                    .filter(value -> !value.isBlank()).findFirst().orElse(id.toString().substring(0, 8))
                    : online.getGameProfile().name();
            page.button(Component.literal(name + "  × " + group.getValue().size()),
                    p -> detail(p, id, group.getValue().getFirst().id(), 0));
        });
        if (owners.isEmpty()) page.message(text("no_records"));
        pages(page, start, owners.size(), PAGE, AdminPanel::owners);
        page.button(text("back"), AdminPanel::open).show(player);
    }

    private static void detail(ServerPlayer player, UUID owner, UUID id, int start) {
        var level = player.level();
        var archive = MaidArchive.get(level);
        var maids = archive.entries(level).stream().filter(e -> e.owner().equals(owner)).toList();
        var entry = maids.stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
        if (entry == null) {
            owners(player, 0);
            return;
        }
        int i = maids.indexOf(entry);
        var page = new MaidPanel(Component.literal(entry.name() + "  " + (i + 1) + " / " + maids.size()), true);
        page.message(text("owner_id", owner.toString())).message(text("maid_id", id.toString()))
                .message(text("state." + entry.state()));
        page.button(text("prev_maid"), p -> detail(p, owner, maids.get(Math.floorMod(i - 1, maids.size())).id(), 0));
        page.button(text("next_maid"), p -> detail(p, owner, maids.get((i + 1) % maids.size()).id(), 0));
        if (!entry.state().equals("legacy")) {
            var maid = archive.view(level, entry);
            if (maid == null) {
                page.message(text("browser.unavailable")).button(text("owners"), p -> owners(p, 0)).show(player);
                return;
            }
            var slots = MaidSlots.items(maid);
            if (slots.isEmpty()) page.message(text("empty"));
            slots.stream().skip(start).limit(PAGE).forEach(slot -> {
                var label = text("slot." + slot.group()).append(" " + (slot.index() + 1) + " · ")
                        .append(slot.stack().getItem().getDefaultInstance().getHoverName()).append(" ×" + slot.stack().getCount());
                page.button(label, p -> confirm(p, entry, slot, start));
            });
            pages(page, start, slots.size(), PAGE, (p, n) -> detail(p, owner, id, n));
            page.button(text("recall"), p -> confirm(p, entry, null, start));
            page.button(text("purge").withStyle(ChatFormatting.RED), p -> confirmPurge(p, entry, slots, start));
        } else {
            page.button(text("purge").withStyle(ChatFormatting.RED), p -> confirmPurge(p, entry, List.of(), start));
        }
        page.button(text("owners"), p -> owners(p, 0)).show(player);
    }

    private static void confirmPurge(ServerPlayer player, MaidArchive.Entry entry, List<MaidSlots.Slot> slots, int start) {
        var page = new MaidPanel(text("purge").withStyle(ChatFormatting.RED), true);
        page.message(Component.literal(entry.name())).message(text("maid_id", entry.id()))
                .message(text("owner_id", entry.owner()));
        if (entry.state().equals("legacy")) page.message(text("purge_legacy"));
        page.message(text("confirm_purge").withStyle(ChatFormatting.RED));
        page.button(text("back"), p -> detail(p, entry.owner(), entry.id(), start));
        page.button(text("purge_action").withStyle(ChatFormatting.RED), p -> {
            var result = MaidArchive.get(p.level()).purge(p, entry, slots);
            p.sendSystemMessage(text("result." + result.name().toLowerCase(Locale.ROOT)));
            owners(p, 0);
        }).show(player);
    }

    private static void confirm(ServerPlayer player, MaidArchive.Entry entry, MaidSlots.Slot slot, int start) {
        var page = new MaidPanel(text(slot == null ? "recall" : "delete"), true);
        page.message(Component.literal(entry.name() + " · " + entry.id()));
        if (slot == null) {
            page.message(text("confirm_recall"));
        } else {
            page.item(slot.stack(), text("slot." + slot.group()).append(" " + (slot.index() + 1) + " · ")
                    .append(slot.stack().getItem().getDefaultInstance().getHoverName()).append(" ×" + slot.stack().getCount()));
            page.message(Component.literal(BuiltInRegistries.ITEM.getKey(slot.stack().getItem()).toString()));
            page.message(text("confirm_delete"));
        }
        page.button(text("back"), p -> detail(p, entry.owner(), entry.id(), start));
        page.button(text("confirm").withStyle(ChatFormatting.RED), p -> {
            var archive = MaidArchive.get(p.level());
            var result = slot == null ? archive.recall(p, entry) : archive.delete(p.level(), entry, slot);
            p.sendSystemMessage(text("result." + result.name().toLowerCase(Locale.ROOT)));
            if (slot != null || result != MaidArchive.Result.SUCCESS) detail(p, entry.owner(), entry.id(), 0);
        });
        page.show(player);
    }
}
