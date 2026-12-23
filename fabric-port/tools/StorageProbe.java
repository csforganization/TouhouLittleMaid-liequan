package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityShrine;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** No direct mod mutations: exercise capture, placement, tomb retrieval and shrine through normal client input. */
final class StorageProbe implements SessionProbe.Scenario {
    private enum Step { STORE, CAPTURED, CHECK_REFUSAL, RETRY, RETURNED, CAMERA, PHOTO, PLACE_PHOTO, PHOTO_RETRY, RELEASED, TOMB,
        INSERT, STORED, REVIVE, UNBLOCK, RECOVERED, DONE }

    private static final BlockPos FLOOR = new BlockPos(8, 79, 8);
    private static final BlockPos SHRINE = FLOOR.above();
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private Step step;
    private int rejections;
    private boolean requested;

    StorageProbe(String name) {
        step = Step.valueOf(name);
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text
                && text.getKey().equals("message.touhou_little_maid.maid.restore_failed")) {
            rejections++;
            if (step == Step.RETRY) System.out.println("TLM_TEST slab retained");
            if (step == Step.PHOTO_RETRY) System.out.println("TLM_TEST photo retained");
        }
    }

    void request(String command) {
        if (!step.name().equals(command) || requested) throw new AssertionError(step + ": " + command);
        requested = true;
    }

    private boolean ready() {
        if (!requested) return false;
        requested = false;
        return true;
    }

    private void check(boolean unchanged) {
        if (!unchanged) throw new AssertionError("Premature client mutation at " + step);
    }

    private static void click(Minecraft mc, BlockPos pos) {
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
        mc.gameMode.useItemOn(mc.player, HAND, hit);
    }

    private static boolean select(Minecraft mc, Item item) {
        var inventory = mc.player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (inventory.getItem(slot).is(item)) {
                inventory.setSelectedSlot(slot);
                return true;
            }
        }
        return false;
    }

    @Override
    public void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) return;
        var player = mc.player;
        var hand = player.getMainHandItem();
        var box = player.getBoundingBox().inflate(4);
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, box, m -> m.isOwnedBy(player) && m.isAlive());
        var maid = maids.size() == 1 ? maids.getFirst() : null;
        var shrine = mc.level.getBlockEntity(SHRINE) instanceof BlockEntityShrine s ? s : null;
        switch (step) {
            case STORE -> {
                if (maid == null || !hand.is(InitItems.SMART_SLAB_EMPTY)) return;
                mc.gameMode.interact(player, maid, new EntityHitResult(maid), HAND);
                check(!maid.isRemoved() && player.getMainHandItem().is(InitItems.SMART_SLAB_EMPTY));
                step = Step.CAPTURED;
            }
            case CAPTURED -> {
                if (!maids.isEmpty() || !hand.is(InitItems.SMART_SLAB_HAS_MAID) || !hand.has(InitDataComponent.MAID_INFO)) return;
                System.out.println("TLM_TEST captured");
                step = Step.CHECK_REFUSAL;
            }
            case CHECK_REFUSAL -> {
                if (player.getCooldowns().isOnCooldown(hand) || !ready()) return;
                click(mc, FLOOR);
                check(player.getMainHandItem().is(InitItems.SMART_SLAB_HAS_MAID));
                System.out.println("TLM_TEST disputed slab");
                step = Step.RETRY;
            }
            case RETRY -> {
                if (rejections == 0 || !ready()) return;
                if (!hand.is(InitItems.SMART_SLAB_HAS_MAID) || !maids.isEmpty()) throw new AssertionError("Slab lost");
                click(mc, FLOOR);
                check(player.getMainHandItem().is(InitItems.SMART_SLAB_HAS_MAID));
                step = Step.RETURNED;
            }
            case RETURNED -> {
                if (maid == null || !hand.is(InitItems.SMART_SLAB_EMPTY)) return;
                System.out.println("TLM_TEST slab restored");
                step = Step.CAMERA;
            }
            case CAMERA -> {
                if (maid == null || !hand.is(InitItems.CAMERA)) return;
                mc.gameMode.useItem(player, HAND);
                check(!maid.isRemoved() && hand.getDamageValue() == 0);
                step = Step.PHOTO;
            }
            case PHOTO -> {
                if (!maids.isEmpty() || !hand.is(InitItems.CAMERA) || hand.getDamageValue() != 1) return;
                if (!select(mc, InitItems.PHOTO)) return;
                System.out.println("TLM_TEST photographed");
                step = Step.PLACE_PHOTO;
            }
            case PLACE_PHOTO -> {
                if (!ready()) return;
                click(mc, FLOOR);
                check(player.getMainHandItem().is(InitItems.PHOTO));
                step = Step.PHOTO_RETRY;
            }
            case PHOTO_RETRY -> {
                if (rejections != 2 || !ready()) return;
                if (!hand.is(InitItems.PHOTO) || !maids.isEmpty()) throw new AssertionError("Photo lost");
                click(mc, FLOOR);
                check(player.getMainHandItem().is(InitItems.PHOTO));
                step = Step.RELEASED;
            }
            case RELEASED -> {
                if (maid == null || !hand.isEmpty()) return;
                System.out.println("TLM_TEST photo restored");
                step = Step.TOMB;
            }
            case TOMB -> {
                var graves = mc.level.getEntitiesOfClass(EntityTombstone.class, box, e -> true);
                if (graves.size() != 1 || !ready()) return;
                var grave = graves.getFirst();
                mc.gameMode.interact(player, grave, new EntityHitResult(grave), HAND);
                step = Step.INSERT;
            }
            case INSERT -> {
                if (shrine == null || !shrine.isEmpty() || !select(mc, InitItems.FILM)) return;
                click(mc, SHRINE);
                check(player.getMainHandItem().is(InitItems.FILM) && shrine.isEmpty());
                step = Step.STORED;
            }
            case STORED -> {
                if (!hand.isEmpty() || shrine == null || !shrine.getStorageItem().has(InitDataComponent.MAID_INFO)) return;
                System.out.println("TLM_TEST film stored");
                step = Step.DONE;
            }
            case REVIVE -> {
                if (!hand.isEmpty() || shrine == null || shrine.isEmpty() || !ready()) return;
                click(mc, SHRINE);
                check(!shrine.isEmpty() && player.getHealth() == player.getMaxHealth());
                step = Step.UNBLOCK;
            }
            case UNBLOCK -> {
                if (rejections == 0) return;
                if (shrine == null || shrine.isEmpty() || player.getHealth() != player.getMaxHealth()) {
                    throw new AssertionError("Refused resurrection consumed film or health");
                }
                System.out.println("TLM_TEST film retained");
                step = Step.RECOVERED;
            }
            case RECOVERED -> {
                if (rejections > 0 && ready()) {
                    click(mc, SHRINE);
                    check(!shrine.isEmpty() && player.getHealth() == player.getMaxHealth());
                    rejections = 0;
                }
                if (maid == null || shrine == null || !shrine.isEmpty() || player.getHealth() > 1) return;
                System.out.println("TLM_TEST film restored");
                step = Step.DONE;
            }
            case DONE -> {}
        }
    }
}
