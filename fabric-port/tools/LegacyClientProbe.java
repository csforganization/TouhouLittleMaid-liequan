package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.item.GarageKitItemRenderer;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;

/** Exercise the real menu, inventory and chunk packets without calling migration helpers. */
public final class LegacyClientProbe implements ClientModInitializer {
    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private static final BlockPos BARREL = new BlockPos(2051, 80, -2045);

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        Thread.startVirtualThread(() -> {
            try (var in = new BufferedReader(new InputStreamReader(System.in))) {
                for (String line; (line = in.readLine()) != null;) commands.add(line);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        System.out.println("TLM_TEST ready");
    }

    private static boolean converted(ItemStack stack, int n) {
        var data = stack.get(InitDataComponent.MAID_INFO);
        if (data == null) return false;
        var tag = data.copyTag();
        return tag.getIntOr(LegacyEncounter.CONVERTED, 0) == 1
                && tag.read("UUID", UUIDUtil.CODEC).filter(new UUID(2, n)::equals).isPresent();
    }

    private static boolean nestedSlab(ItemStack stack) {
        if (!stack.is(Items.SHULKER_BOX) || stack.getCount() != 1) return false;
        var contents = stack.get(DataComponents.CONTAINER);
        if (contents == null) return false;
        var items = contents.allItemsCopyStream().toList();
        if (items.size() != 3 || !items.getFirst().is(Items.APPLE) || items.getFirst().getCount() != 3
                || !items.get(1).isEmpty() || !items.get(2).is(Items.BUNDLE)) return false;
        var bundle = items.get(2).get(DataComponents.BUNDLE_CONTENTS);
        return bundle != null && bundle.size() == 1 && converted(bundle.items().getFirst().create(), 4);
    }

    private static void preview() {
        var item = new ItemStack(InitItems.GARAGE_KIT);
        var renderer = new GarageKitItemRenderer();
        if (renderer.extractArgument(item).entityRenderState == null) throw new AssertionError("no initial preview");
        for (String id : new String[]{"Invalid ID", "missing_test:entity", "touhou_little_maid:maid"}) {
            var tag = new CompoundTag();
            tag.putString("id", id);
            var schedule = new CompoundTag();
            schedule.putString("Dimension", "test:invalid Dimension");
            tag.put("MaidSchedulePos", schedule);
            item.set(InitDataComponent.MAID_INFO, CustomData.of(tag));
            for (int i = 0; i < 4; i++) {
                if (item.getHoverName().getString().isEmpty() || renderer.extractArgument(item).entityRenderState != null) {
                    throw new AssertionError("invalid preview");
                }
            }
        }
        item.remove(InitDataComponent.MAID_INFO);
        if (renderer.extractArgument(item).entityRenderState == null) throw new AssertionError("preview did not recover");
    }

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        var cmd = commands.peek();
        if (cmd == null || mc.player == null || mc.level == null || mc.gameMode == null) return;
        var player = mc.player;
        var menu = player.containerMenu;
        switch (cmd) {
            case "PREVIEW" -> preview();
            case "WIRE" -> {
                var sealed = player.getInventory().getItem(20);
                var box = player.getInventory().getItem(21);
                if (!player.isCreative() || !sealed.is(InitItems.SEALED_LEGACY_ITEM) || !box.is(Items.SHULKER_BOX)) return;
                var children = box.get(DataComponents.CONTAINER).allItemsCopyStream().toList();
                var child = children.get(1);
                var last = player.getInventory().getItem(25);
                if (children.size() != 16 || !last.is(InitItems.SEALED_LEGACY_ITEM)
                        || !last.get(InitDataComponent.SEALED_STACK).copyTag().getBooleanOr("LiequanDisplayOnly", false)
                        || !children.get(15).get(InitDataComponent.SEALED_STACK).copyTag().getBooleanOr("LiequanDisplayOnly", false)
                        || children.get(2).get(InitDataComponent.SEALED_STACK).copyTag().getIntOr("Index", -1) != 0) {
                    throw new AssertionError("incorrect cumulative payload projection");
                }
                for (var data : new CustomData[]{sealed.get(InitDataComponent.SEALED_STACK), child.get(InitDataComponent.MAID_INFO)}) {
                    var marker = data.copyTag();
                    if (!marker.getBooleanOr("LiequanDisplayOnly", false) || marker.contains("payload")) {
                        throw new AssertionError("large item was sent unabridged");
                    }
                }
                // Vanilla creative mode edits its local menu before sending. The server does not echo accepted edits.
                // Put a rejected edit last, so its correction is also a barrier for the accepted control.
                for (int slot : new int[]{20, 21, 22, 25, 24, 23}) {
                    var value = switch (slot) {
                        case 22 -> sealed.copy();
                        case 23 -> box.copy();
                        case 24 -> new ItemStack(Items.EMERALD, 19);
                        default -> ItemStack.EMPTY;
                    };
                    player.inventoryMenu.getSlot(slot).set(value);
                    mc.gameMode.handleCreativeModeItemAdd(value, slot);
                }
            }
            case "WIRE_ACK" -> {
                var control = player.getInventory().getItem(24);
                if (!player.getInventory().getItem(23).isEmpty()) return;
                if (!control.is(Items.EMERALD) || control.getCount() != 19) throw new AssertionError("creative control");
                if (!player.getInventory().getItem(20).is(InitItems.SEALED_LEGACY_ITEM)
                        || !player.getInventory().getItem(21).is(Items.SHULKER_BOX)
                        || !player.getInventory().getItem(25).is(InitItems.SEALED_LEGACY_ITEM)
                        || !player.getInventory().getItem(22).isEmpty() || !player.getInventory().getItem(23).isEmpty()) {
                    throw new AssertionError("client slots not reconciled");
                }
            }
            case "LOGIN" -> {
                var box = player.getInventory().getItem(31);
                if (mc.gui.screen() != null || !box.is(Items.SHULKER_BOX)) return;
                var items = box.get(DataComponents.CONTAINER).allItemsCopyStream().toList();
                if (items.size() < 3 || !converted(items.get(2), 7) || !items.getFirst().is(Items.APPLE)
                        || items.getFirst().getCount() != 3 || !items.get(1).isEmpty()) return;
            }
            case "NEAR_BARREL" -> {
                if (mc.gui.screen() != null || !mc.level.hasChunkAt(BARREL)
                        || !mc.level.getBlockState(BARREL).is(Blocks.BARREL)
                        || player.distanceToSqr(Vec3.atCenterOf(BARREL)) > 16) return;
            }
            case "OPEN", "OPEN_ENDER", "OPEN_BARREL" -> {
                var pos = cmd.equals("OPEN_BARREL") ? BARREL : new BlockPos(cmd.equals("OPEN") ? 6 : 8, 80, 6);
                if (mc.gui.screen() != null || !mc.level.hasChunkAt(pos) || player.distanceToSqr(Vec3.atCenterOf(pos)) > 20) return;
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            }
            case "CHEST" -> {
                if (!(menu instanceof ChestMenu) || !converted(menu.getSlot(19).getItem(), 5)
                        || !menu.getSlot(22).getItem().is(InitItems.GARAGE_KIT) || converted(menu.getSlot(22).getItem(), 6)) return;
            }
            case "SHIFT" -> mc.gameMode.handleContainerInput(menu.containerId, 19, 0, ContainerInput.QUICK_MOVE, player);
            case "MOVED" -> {
                if (!(menu instanceof ChestMenu) || menu.getSlot(19).hasItem()
                        || player.getInventory().getNonEquipmentItems().stream().filter(item -> converted(item, 5)).count() != 1) return;
            }
            case "CLOSE" -> player.closeContainer();
            case "ENDER" -> {
                if (!(menu instanceof ChestMenu)) return;
                var contents = menu.getSlot(20).getItem().get(DataComponents.BUNDLE_CONTENTS);
                if (contents == null || contents.size() != 1 || !converted(contents.items().getFirst().create(), 8)) return;
            }
            case "BARREL", "BARREL_EMPTY" -> {
                if (!(menu instanceof ChestMenu) || !menu.getCarried().isEmpty()) return;
                var emeralds = menu.getSlot(12).getItem();
                if (!emeralds.is(Items.EMERALD) || emeralds.getCount() != 61) return;
                boolean moved = cmd.equals("BARREL_EMPTY");
                var stack = menu.getSlot(26).getItem();
                if (moved ? !stack.isEmpty() : !nestedSlab(stack)) return;
                if (player.getInventory().getNonEquipmentItems().stream()
                        .filter(LegacyClientProbe::nestedSlab).count() != (moved ? 1 : 0)) return;
            }
            case "TAKE_BOX" -> mc.gameMode.handleContainerInput(menu.containerId, 26, 0, ContainerInput.QUICK_MOVE, player);
            case "PUT_BOX" -> {
                if (!(menu instanceof ChestMenu) || !menu.getCarried().isEmpty() || menu.getSlot(26).hasItem()) return;
                var slot = menu.slots.stream().filter(s -> s.container == player.getInventory() && nestedSlab(s.getItem()))
                        .findFirst().orElseThrow();
                mc.gameMode.handleContainerInput(menu.containerId, slot.index, 0, ContainerInput.PICKUP, player);
                mc.gameMode.handleContainerInput(menu.containerId, 26, 0, ContainerInput.PICKUP, player);
            }
            default -> throw new AssertionError(cmd);
        }
        commands.remove();
        System.out.println("TLM_PROBE CLIENT " + cmd);
    }
}
