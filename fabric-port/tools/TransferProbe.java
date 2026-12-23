package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityShrine;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.MaidRayTraceHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** Local input only. The test server observes a subsequent hotbar change for actions without a reply. */
final class TransferProbe implements SessionProbe.Scenario {
    private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;
    private static final BlockPos FLOOR = new BlockPos(8, 79, 8);
    private String action;

    void request(String name) {
        if (action != null) throw new AssertionError("Still waiting for " + action);
        action = name;
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text) {
            String key = text.getKey();
            if (key.contains("touhou_little_maid")) {
                System.out.println("TLM_TRANSFER reply " + key + " " + message.getString());
            }
        }
    }

    private static void click(Minecraft mc, BlockPos pos) {
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
        mc.gameMode.useItemOn(mc.player, MAIN, hit);
    }

    @Override
    public void tick(Minecraft mc) {
        if (action == null || mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) return;
        var player = mc.player;
        var hand = player.getMainHandItem().copy();
        float health = player.getHealth();
        var nearby = player.getBoundingBox().inflate(3);
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, nearby, EntityMaid::isAlive);
        var shrine = mc.level.getBlockEntity(FLOOR.above()) instanceof BlockEntityShrine be ? be : null;
        switch (action) {
            case "SELECT 8", "SELECT 0" -> {
                player.getInventory().setSelectedSlot(action.endsWith("8") ? 8 : 0);
                System.out.println("TLM_TRANSFER done " + action + " slot=" + player.getInventory().getSelectedSlot());
                action = null;
                return;
            }
            case "BREAK" -> {
                var pos = new BlockPos(10, 80, 4);
                if (!player.isCreative() || !(mc.level.getBlockEntity(pos) instanceof BlockEntityShrine be) || be.isEmpty()) return;
                if (!mc.gameMode.startDestroyBlock(pos, Direction.SOUTH)) throw new AssertionError("Break refused");
            }
            case "CAPTURE", "VISIT" -> {
                if (!hand.is(InitItems.SMART_SLAB_EMPTY) || maids.size() != 1 || player.getCooldowns().isOnCooldown(hand)) return;
                var maid = maids.getFirst();
                if (maid.isOwnedBy(player) != action.equals("CAPTURE")) throw new AssertionError("Unexpected owner");
                mc.gameMode.interact(player, maid, new EntityHitResult(maid), MAIN);
                if (maid.isRemoved()) throw new AssertionError("Predicted slab capture");
            }
            case "CAMERA_GUEST", "CAMERA_FAR", "CAMERA_NEAR" -> {
                if (!hand.is(InitItems.CAMERA) || player.getCooldowns().isOnCooldown(hand)) return;
                if (action.equals("CAMERA_GUEST")) {
                    if (maids.size() != 1 || maids.getFirst().isOwnedBy(player)) return;
                } else {
                    var target = MaidRayTraceHelper.rayTraceMaid(player, 24);
                    if (target.isEmpty() || Math.abs(player.distanceTo(target.get()) - (action.equals("CAMERA_FAR") ? 12 : 2)) > 0.05) return;
                }
                mc.gameMode.useItem(player, MAIN);
            }
            case "DROP" -> {
                if (!hand.is(InitItems.SMART_SLAB_HAS_MAID)) return;
                if (!player.drop(true)) throw new AssertionError("Cannot drop filled slab");
            }
            case "SLAB", "PHOTO" -> {
                if (!hand.is(action.equals("SLAB") ? InitItems.SMART_SLAB_HAS_MAID : InitItems.PHOTO)
                        || player.getCooldowns().isOnCooldown(hand) || !maids.isEmpty()) return;
                click(mc, FLOOR);
            }
            case "TOMB", "TOOL" -> {
                var graves = mc.level.getEntitiesOfClass(EntityTombstone.class, nearby);
                if (graves.size() != 1 || (action.equals("TOMB") ? !hand.isEmpty() : !hand.is(InitItems.OWNER_CONVERSION_TOOL))) return;
                var grave = graves.getFirst();
                mc.gameMode.interact(player, grave, new EntityHitResult(grave), MAIN);
                if (grave.isRemoved()) throw new AssertionError("Predicted tomb removal");
            }
            case "INSERT", "EXTRACT", "REVIVE" -> {
                if (shrine == null || shrine.isEmpty() != action.equals("INSERT")) return;
                if (action.equals("INSERT") ? !hand.is(InitItems.FILM) : !hand.isEmpty()) return;
                boolean shift = action.equals("EXTRACT");
                mc.options.keyShift.setDown(shift);
                if (player.isSecondaryUseActive() != shift) return;
                click(mc, FLOOR.above());
                mc.options.keyShift.setDown(false);
                if (shrine.isEmpty() != action.equals("INSERT")) throw new AssertionError("Predicted shrine change");
            }
            case "STORED", "TAKEN" -> {
                if (shrine == null || shrine.isEmpty() != action.equals("TAKEN")) return;
                if (action.equals("STORED") ? !hand.isEmpty() : !hand.is(InitItems.FILM)) return;
            }
            case "MAID", "REVIVED" -> {
                if (maids.size() != 1 || maids.getFirst().isOwnedBy(player) != player.getName().getString().equals("TlmTest")) return;
                if (action.equals("REVIVED") && (shrine == null || !shrine.isEmpty() || health != 0.25f)) return;
            }
            case "FILM" -> {
                var inv = player.getInventory();
                for (int i = 0; i < 9; i++) if (inv.getItem(i).is(InitItems.FILM)) inv.setSelectedSlot(i);
                if (!player.getMainHandItem().is(InitItems.FILM)) return;
            }
            default -> throw new AssertionError(action);
        }
        if ((!action.equals("DROP") && !action.equals("FILM") && !ItemStack.matches(hand, player.getMainHandItem()))
                || health != player.getHealth()) throw new AssertionError("Predicted inventory or health at " + action);
        System.out.println("TLM_TRANSFER done " + action + " hand=" + hand.getItem() + " hp=" + health);
        action = null;
    }
}
