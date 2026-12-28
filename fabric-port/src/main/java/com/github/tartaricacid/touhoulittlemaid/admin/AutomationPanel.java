package com.github.tartaricacid.touhoulittlemaid.admin;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.MaidAutomation.Mode;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCollectLiquid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.CraftingTableBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.TankBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.TaskConfigContainer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;

import java.util.*;
import java.util.function.Consumer;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

public final class AutomationPanel {
    public static final int BUTTON = 71;
    private final UUID id;
    private final Mode mode;
    private final List<ItemStack> samples;

    private AutomationPanel(UUID id, Mode mode, List<ItemStack> samples) {
        this.id = id;
        this.mode = mode;
        this.samples = samples;
    }

    public static boolean open(ServerPlayer player, AbstractMaidContainer menu) {
        var maid = menu.getMaid();
        if (maid == null || !menu.isValidFor(player, maid.getId()) || !menu.getCarried().isEmpty()) return false;
        Mode mode;
        List<ItemStack> samples = List.of();
        if (menu instanceof FurnaceBackpackContainer) mode = Mode.FURNACE;
        else if (menu instanceof TankBackpackContainer) mode = Mode.TANK;
        else if (menu instanceof CraftingTableBackpackContainer craft) {
            mode = Mode.CRAFT;
            samples = craft.samples();
        } else if (menu instanceof TaskConfigContainer && maid.getTask() instanceof TaskCollectLiquid) mode = Mode.COLLECT;
        else return false;
        // 合成格原料仍走原菜单的关窗退还逻辑，服务端只保留样品用于校验配方。
        player.closeContainer();
        new AutomationPanel(maid.getUUID(), mode, samples).show(player);
        return true;
    }

    private MaidAutomation settings(ServerPlayer player) {
        if (!(player.level().getEntity(id) instanceof EntityMaid maid) || !AbstractMaidContainer.canInteract(player, maid)) {
            return null;
        }
        var backpack = maid.getMaidBackpackType().getItem();
        boolean valid = switch (mode) {
            case COLLECT -> maid.getTask() instanceof TaskCollectLiquid;
            case FURNACE -> backpack == InitItems.FURNACE_BACKPACK;
            case TANK -> backpack == InitItems.TANK_BACKPACK;
            case CRAFT -> backpack == InitItems.CRAFTING_TABLE_BACKPACK;
        };
        return valid ? maid.getBackpackManager().automation() : null;
    }

    private void edit(ServerPlayer player, Consumer<MaidAutomation> operation) {
        var data = settings(player);
        if (data == null) return;
        operation.accept(data);
        show(player);
    }

    private void show(ServerPlayer player) {
        var data = settings(player);
        if (data == null) return;
        var rule = data.rule(mode);
        var panel = new MaidPanel(text("auto." + mode.name().toLowerCase(Locale.ROOT)), false);
        if (mode != Mode.COLLECT) {
            var item = switch (mode) {
                case TANK -> InitItems.IBUKI_GOURD;
                case FURNACE -> InitItems.MINI_HAKKERO;
                default -> InitItems.ALICE_DOLL;
            };
            panel.message(text("auto.requires", item.getDefaultInstance().getHoverName()));
            if (mode == Mode.TANK) panel.message(text("auto.tank_hint"));
            panel.button(text("auto.toggle").append(" · ").append(Component.translatable(rule.enabled ? "options.on" : "options.off")),
                    p -> edit(p, a -> a.rule(mode).enabled = !a.rule(mode).enabled));
            panel.button(text("auto.reserve", rule.reserve), p -> edit(p, a -> {
                var target = a.rule(mode);
                target.reserve = switch (target.reserve) {
                    case 0 -> 1;
                    case 1 -> 2;
                    case 2 -> 4;
                    case 4 -> 8;
                    case 8 -> 16;
                    case 16 -> 32;
                    case 32 -> 64;
                    default -> 0;
                };
            }));
        }
        if (mode == Mode.CRAFT) {
            panel.message(text("auto.template").append(" ").append(data.recipeId().isBlank() ? "—" : data.recipeId()));
            if (data.invalidTemplate(player.level())) panel.message(text("auto.changed"));
            panel.message(text("auto.grid"));
            panel.button(text("auto.remember"), p -> edit(p, a -> {
                if (!a.remember(p.level(), samples)) p.sendSystemMessage(text("auto.invalid"));
            }));
            panel.button(text("auto.clear"), p -> edit(p, MaidAutomation::clearTemplate));
        } else {
            panel.message(text("auto.filter_hint"));
            panel.button(text("auto.filter", rule.filter.size()), p -> filter(p, false, 0));
            if (mode == Mode.FURNACE) {
                panel.message(text("auto.fuel_hint"));
                panel.button(text("auto.fuel", rule.fuels.size()), p -> filter(p, true, 0));
            }
        }
        panel.show(player);
    }

    private void filter(ServerPlayer player, boolean fuel, int start) {
        var data = settings(player);
        if (data == null || !(player.level().getEntity(id) instanceof EntityMaid maid)) return;
        var rule = data.rule(mode);
        var selection = fuel ? rule.fuels : rule.filter;
        var panel = new MaidPanel(text(fuel ? "auto.fuel" : "auto.filter", selection.size()), false);
        var choices = new TreeSet<>(selection);
        if (mode == Mode.TANK) {
            var example = maid.getBackpackManager().getTankData().previewBucket();
            if (!example.isEmpty()) choices.add(BuiltInRegistries.ITEM.getKey(example.getItem()).toString());
        }
        Consumer<ItemStack> offer = stack -> {
            if (stack.isEmpty()) return;
            if (fuel && player.level().fuelValues().burnDuration(stack) <= 0) return;
            if (mode != Mode.FURNACE && !(mode == Mode.TANK && stack.is(Items.MILK_BUCKET))
                    && (!(stack.getItem() instanceof BucketItem)
                    || stack.getItem() instanceof MobBucketItem || stack.is(Items.BUCKET))) return;
            choices.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        };
        if (mode != Mode.FURNACE) {
            offer.accept(new ItemStack(Items.WATER_BUCKET));
            offer.accept(new ItemStack(Items.LAVA_BUCKET));
        }
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) offer.accept(player.getInventory().getItem(i));
        var inv = maid.getAvailableInv(true);
        for (int i = 0; i < inv.size(); i++) offer.accept(ItemUtil.getStack(inv, i));
        panel.message(text("auto.choose"));
        choices.stream().skip(start).limit(10).forEach(key -> {
            var id = Identifier.tryParse(key);
            var item = id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
            var name = item == null ? Component.literal(key) : item.getDefaultInstance().getHoverName();
            panel.button(Component.literal(selection.contains(key) ? "✓ " : "+ ").append(name), p -> {
                var current = settings(p);
                if (current == null) return;
                var set = fuel ? current.rule(mode).fuels : current.rule(mode).filter;
                if (!set.remove(key) && set.size() < 32) set.add(key);
                filter(p, fuel, start);
            });
        });
        if (start > 0) panel.button(text("previous"), p -> filter(p, fuel, start - 10));
        if (start + 10 < choices.size()) panel.button(text("next"), p -> filter(p, fuel, start + 10));
        panel.button(text("auto.clear"), p -> edit(p, a -> (fuel ? a.rule(mode).fuels : a.rule(mode).filter).clear()));
        panel.button(text("back"), this::show).show(player);
    }
}
