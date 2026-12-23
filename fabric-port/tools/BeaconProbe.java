package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.client.gui.block.MaidBeaconGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.BeaconEffectButton;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Drive an upper-half interaction and the real buttons. Sample world, player and widgets independently. */
final class BeaconProbe implements SessionProbe.Scenario {
    private static final BlockPos POS = new BlockPos(8, 81, 8);
    private static final String PREFIX = "gui.touhou_little_maid.maid_beacon.";
    private MaidBeaconGui openScreen;
    private Button openOverflow;
    private String action;
    private int stable;

    void request(String command) {
        if (action != null) throw new AssertionError("Unfinished: " + action);
        action = command;
        stable = 0;
    }

    private static Button button(MaidBeaconGui gui, String... keys) {
        for (String key : keys) {
            String label = Component.translatable(PREFIX + key).getString();
            for (var widget : gui.children()) {
                if (widget instanceof Button b && b.getMessage().getString().equals(label)) return b;
            }
        }
        throw new AssertionError("Missing lamp button: " + keys[0]);
    }

    private static void press(MaidBeaconGui gui, AbstractWidget button) {
        var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2.0,
                button.getY() + button.getHeight() / 2.0, new MouseButtonInfo(0, 0));
        if (event.x() < 0 || event.x() >= gui.width || event.y() < 0 || event.y() >= gui.height
                || !gui.mouseClicked(event, false)) throw new AssertionError("Unreachable: " + button);
        gui.mouseReleased(event);
    }

    private boolean carry(Minecraft mc, String[] args) {
        if (mc.gui.screen() != null || mc.player.isCreative()) return false;
        var hand = mc.player.getMainHandItem();
        if (args[0].equals("BREAK")) {
            var pos = args[1].equals("upper") ? POS : POS.below();
            if (mc.level.getBlockState(pos).isAir()) return stable > 0;
            if (stable == 0 && !hand.isEmpty()) throw new AssertionError("Not empty-handed");
            var side = mc.player.getX() > 9 ? Direction.EAST : Direction.SOUTH;
            if (stable++ == 0) mc.gameMode.startDestroyBlock(pos, side);
            else mc.gameMode.continueDestroyBlock(pos, side);
            return false;
        }
        if (!hand.is(InitItems.MAID_BEACON)) return false;
        if (args[0].equals("HELD")) {
            var lines = hand.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL)
                    .stream().map(Component::getString).toList();
            System.out.println("TLM_LAMP tooltip " + lines);
            if (lines.stream().noneMatch(line -> line.contains(args[1]))) throw new AssertionError(lines);
        } else {
            var floor = POS.below(2);
            var hit = new BlockHitResult(Vec3.atLowerCornerWithOffset(floor, 0.5, 1, 0.5), Direction.UP, floor, false);
            if (!mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit).consumesAction()) {
                throw new AssertionError("Placement rejected");
            }
        }
        return true;
    }

    @Override
    public void tick(Minecraft mc) {
        if (action == null || mc.player == null || mc.level == null || mc.gameMode == null) return;
        String[] args = action.split(" ");
        if (args[0].equals("BREAK") || args[0].equals("HELD") || args[0].equals("PLACE")) {
            if (!carry(mc, args)) return;
        } else if (!(mc.level.getBlockEntity(POS) instanceof BlockEntityMaidBeacon lamp)) {
            return;
        } else if (args[0].equals("OPEN")) {
            if (mc.gui.screen() != null || mc.player.distanceToSqr(Vec3.atCenterOf(POS)) > 12) return;
            // A previous screen may have closed itself on block removal or walking away.
            openScreen = null;
            openOverflow = null;
            Direction side = mc.player.getX() > 9 ? Direction.EAST : Direction.SOUTH;
            var hit = new BlockHitResult(Vec3.atCenterOf(POS), side, POS, false);
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        } else {
            if (!(mc.gui.screen() instanceof MaidBeaconGui gui)) return;
            var effects = gui.children().stream().filter(BeaconEffectButton.class::isInstance)
                    .map(BeaconEffectButton.class::cast).toList();
            if (effects.size() != 5) throw new AssertionError("Missing effect controls");
            var overflow = button(gui, "overflow_delete_true", "overflow_delete_false");
            if (openScreen == null) {
                openScreen = gui;
                openOverflow = overflow;
            } else if (gui != openScreen || overflow != openOverflow) {
                throw new AssertionError("Lamp screen or controls replaced without reopening");
            }
            switch (args[0]) {
                case "STORE" -> press(gui, button(gui, "add_one"));
                case "TAKE" -> press(gui, button(gui, "min_one"));
                case "EFFECT" -> press(gui, effects.get(Integer.parseInt(args[1])));
                case "OVERFLOW" -> press(gui, overflow);
                case "RULES" -> {
                    if (lamp.getEffectCost() * 900 != Float.parseFloat(args[1])
                            || lamp.getMaxStorage() != Float.parseFloat(args[2])) return;
                }
                case "CLOSE" -> {
                    gui.onClose();
                    openScreen = null;
                    openOverflow = null;
                }
                case "VIEW" -> {
                    var power = ((AttachmentTarget) mc.player).getAttached(InitDataAttachment.POWER_NUM);
                    if (power == null) return;
                    String world = lamp.getStoragePower() + ":" + lamp.getPotionIndex() + ":" + lamp.isOverflowDelete();
                    if (!world.equals(args[2]) || power.get() != Float.parseFloat(args[3])) {
                        if (stable != -1) System.out.println("TLM_LAMP waiting " + world + " player=" + power.get());
                        stable = -1;
                        return;
                    }
                    if (++stable < 7) return;
                    int selected = -1;
                    for (int i = 0; i < effects.size(); i++) {
                        if (!effects.get(i).isStateTriggered()) continue;
                        if (selected != -1) throw new AssertionError("Multiple selected effects");
                        selected = i;
                    }
                    boolean delete = overflow.getMessage().getString().equals(
                            Component.translatable(PREFIX + "overflow_delete_true").getString());
                    String row = "TLM_LAMP view " + args[1] + " " + world + " player=" + power.get()
                            + " buttons=" + selected + ":" + delete;
                    action = null;
                    if (args.length == 5) {
                        Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                                ignored -> System.out.println(row));
                    } else System.out.println(row);
                    return;
                }
                default -> throw new AssertionError(action);
            }
        }
        System.out.println("TLM_LAMP input " + action);
        action = null;
    }
}
