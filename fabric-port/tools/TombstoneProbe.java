package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.gui.item.FoxScrollScreen;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFoxScroll;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;

/** Disposable client only. Verify the server's denial replies, not just a locally unchanged screen. */
final class TombstoneProbe implements SessionProbe.Scenario {
    private enum Step {
        TOMB_GUEST, DENIED, TOMB_OWNER, TRACK, CHECK_TRACK, FULL, TAKE, TAKEN, EMPTY, SHIFT, DROP, DONE
    }

    private Step step;
    private boolean denied, full;
    private String previous = "";

    TombstoneProbe(String scenario) {
        step = Step.valueOf(scenario);
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text) {
            denied |= text.getKey().equals("message.touhou_little_maid.tombstone.not_yours.1");
            full |= text.getKey().equals("message.touhou_little_maid.tombstone.player_inventory_full.1");
        }
    }

    @Override
    public void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;
        var player = mc.player;
        var screen = mc.gui.screen();
        var hand = player.getMainHandItem();
        var stones = mc.level.getEntitiesOfClass(EntityTombstone.class, player.getBoundingBox().inflate(2.5));
        var stone = stones.size() == 1 ? stones.getFirst() : null;
        long free = player.getInventory().getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count();
        String state = step + " nearby=" + stones.size() + " free=" + free + " hand=" + hand.getItem()
                + " screen=" + (screen == null ? "none" : screen.getClass().getSimpleName());
        if (!state.equals(previous)) {
            System.out.println("TLM_TOMB " + state);
            previous = state;
        }
        switch (step) {
            case TOMB_GUEST -> {
                if (screen != null || stone == null || hand.is(InitItems.OWNER_CONVERSION_TOOL)) return;
                mc.gameMode.interact(player, stone, new EntityHitResult(stone), InteractionHand.MAIN_HAND);
                step = Step.DENIED;
            }
            case DENIED -> {
                if (!denied || stone == null) return;
                System.out.println("TLM_TEST tomb guest denied");
                step = Step.DONE;
            }
            case TOMB_OWNER -> {
                if (screen != null || stone == null || free != 2 || !hand.is(InitItems.WHITE_FOX_SCROLL)) return;
                mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                step = Step.TRACK;
            }
            case TRACK -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                if (screen.children().size() != 2) throw new AssertionError("Expected a dimension and one tombstone");
                ((Button) screen.children().getLast()).onPress(new MouseButtonInfo(0, 0));
                screen.onClose();
                step = Step.CHECK_TRACK;
            }
            case CHECK_TRACK -> {
                var track = ItemFoxScroll.getTrackInfo(hand);
                if (track == null || stone == null || screen != null) return;
                if (!track.position().equals(stone.blockPosition()) || !track.dimension().equals("minecraft:overworld")) {
                    throw new AssertionError("Wrong white scroll target: " + track);
                }
                System.out.println("TLM_TEST tomb tracked");
                mc.gameMode.interact(player, stone, new EntityHitResult(stone), InteractionHand.MAIN_HAND);
                step = Step.FULL;
            }
            case FULL -> {
                if (!full || stone == null || free != 2) return;
                System.out.println("TLM_TEST tomb full");
                step = Step.TAKE;
            }
            case TAKE -> {
                if (free != 3 || stone == null) return;
                mc.gameMode.interact(player, stone, new EntityHitResult(stone), InteractionHand.MAIN_HAND);
                step = Step.TAKEN;
            }
            case TAKEN -> {
                if (!stones.isEmpty() || free != 0) return;
                mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                step = Step.EMPTY;
            }
            case EMPTY -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                if (!screen.children().isEmpty()) throw new AssertionError("Stale tombstone on white scroll");
                screen.onClose();
                System.out.println("TLM_TEST tomb recovered and unlisted");
                step = Step.SHIFT;
            }
            case SHIFT -> {
                if (screen != null || stone == null || free != 0) return;
                mc.options.keyShift.setDown(true);
                if (!player.isSecondaryUseActive()) return;
                mc.gameMode.interact(player, stone, new EntityHitResult(stone), InteractionHand.MAIN_HAND);
                mc.options.keyShift.setDown(false);
                step = Step.DROP;
            }
            case DROP -> {
                if (!stones.isEmpty()) return;
                System.out.println("TLM_TEST tomb forced");
                step = Step.DONE;
            }
            case DONE -> {}
        }
    }
}
