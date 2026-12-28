package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.UUID;

/** Real tomb and block interactions, native Showcase picker controls and server receipts on a single connection. */
public final class YsmRevivalProbe extends SettingsProbe {
    private long request;

    @Override
    protected boolean extraCommand(Minecraft mc, String[] args) {
        var player = mc.player;
        var screen = mc.gui.screen();
        var inventory = player.getInventory();
        switch (args[0]) {
            case "CLEAR_MESSAGES" -> {
                mc.gui.toastManager().clear();
                mc.gui.hud.getChat().clearMessages(false);
            }
            case "AWAITING_FILM" -> {
                if (screen == null) return false;
                boolean waiting = false;
                for (var child : screen.children()) {
                    if (!(child instanceof Button b) || !b.visible) continue;
                    String label = b.getMessage().getString();
                    if (label.equals("召回为照片") || label.equals("撤下已保存模型")) {
                        throw new AssertionError("Unexpected revival shortcut while film still in grave");
                    }
                    if (label.equals("复活后可操作") && !b.active) waiting = true;
                }
                if (!waiting) return false;
            }
            case "GRAVE" -> {
                if (screen != null || !player.getMainHandItem().isEmpty()) return false;
                var graves = mc.level.getEntitiesOfClass(EntityTombstone.class, player.getBoundingBox().inflate(4));
                if (graves.size() != 1) return false;
                var grave = graves.getFirst();
                mc.gameMode.interact(player, grave, new EntityHitResult(grave), InteractionHand.MAIN_HAND);
            }
            case "BLOCK" -> {
                if (screen != null) return false;
                var pos = new BlockPos(Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]));
                if (mc.level.getBlockState(pos).isAir()) return false;
                if (!args[4].equals("air")) {
                    for (int i = 0; i < 9; i++) {
                        if (BuiltInRegistries.ITEM.getKey(inventory.getItem(i).getItem()).toString().equals(args[4])) {
                            inventory.setSelectedSlot(i);
                            break;
                        }
                    }
                }
                var hand = player.getMainHandItem();
                if (args[4].equals("air") ? !hand.isEmpty()
                        : !BuiltInRegistries.ITEM.getKey(hand.getItem()).toString().equals(args[4])) return false;
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            }
            case "RENDER", "OBSERVE", "PICKER", "CHOOSE_MODEL" -> {
                var id = new UUID(0, Long.parseLong(args[1]));
                if (!(mc.level.getEntity(id) instanceof EntityMaid maid) || !maid.isAlive()) return false;
                boolean observer = args[0].equals("OBSERVE");
                if (observer) {
                    if (maid.isOwnedBy(player) || ShowcaseMaidClient.canEdit(maid)) throw new AssertionError("Editable by guest");
                } else if (!maid.isOwnedBy(player)) return false;
                if (args[0].equals("RENDER") || observer) {
                    var look = ShowcaseMaidClient.peekLook(maid);
                    if (look == null || !look.model().startsWith(args[2]) || !look.texture().equals(args[3])) return false;
                    if (observer && (!look.model().equals(args[2]) || look.assembly() == null)) {
                        throw new AssertionError("Unexpected publication on guest client");
                    }
                    System.out.println("TLM_PROBE rendered " + args[2] + " " + look.texture() + " entity=" + maid.getId());
                } else if (args[0].equals("PICKER")) {
                    if (screen != null || !ShowcaseMaidClient.canEdit(maid)) return false;
                    mc.gui.setScreen(new MaidModelScreen(maid));
                } else {
                    if (request == 0) {
                        var target = ShowcaseMaidClient.bind(maid);
                        if (target == null || !target.canShare()) return false;
                        request = target.selectModel(args[2], args[3], null);
                    }
                    if (!acknowledged(args[4])) return false;
                }
            }
            case "DISMISS_PICKER" -> {
                if (!(screen instanceof MaidModelScreen)) return false;
                mc.gui.setScreen(null);
            }
            case "MODE_BUTTON" -> {
                if (!(screen instanceof MaidModelScreen)) return false;
                if (request == 0) {
                    long previous = (long) field(screen, "request");
                    press(screen, args[1]);
                    request = (long) field(screen, "request");
                    if (previous == request) throw new AssertionError("Mode click did not send a request");
                }
                if (!acknowledged(args[2])) return false;
            }
            default -> { return super.extraCommand(mc, args); }
        }
        return true;
    }

    private boolean acknowledged(String expected) {
        if (request <= 0) throw new AssertionError("No Showcase request");
        if (ShowcaseMaidClient.pending(request)) return false;
        var actual = ShowcaseMaidClient.status(request);
        System.out.println("TLM_PROBE Showcase response " + actual);
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", received " + actual);
        request = 0;
        return true;
    }
}
