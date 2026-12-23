package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.gui.item.FoxScrollScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.item.ServantBellSetScreen;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFoxScroll;
import com.github.tartaricacid.touhoulittlemaid.item.ItemServantBell;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.EntityHitResult;

/** Drive the actual screens and use/release packets. Never write a target into the item locally. */
final class LocatorProbe implements SessionProbe.Scenario {
    private String action;
    private int frames;

    void request(String command) {
        if (action != null) throw new AssertionError("Unfinished " + action);
        action = command;
        frames = 0;
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text) {
            System.out.println("TLM_LOCATE message " + text.getKey() + " " + message.getString());
        }
    }

    private static void press(Screen screen, String label) {
        var target = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.getMessage().getString().equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing button " + label));
        var click = new MouseButtonEvent(target.getX() + target.getWidth() / 2.0, target.getY() + target.getHeight() / 2.0,
                new MouseButtonInfo(0, 0));
        if (click.x() < 0 || click.x() >= screen.width || click.y() < 0 || click.y() >= screen.height
                || !screen.mouseClicked(click, false)) throw new AssertionError("Unreachable button " + label);
        screen.mouseReleased(click);
    }

    @Override
    public void tick(Minecraft mc) {
        if (action == null || mc.level == null || mc.player == null || mc.gameMode == null) return;
        var player = mc.player;
        var screen = mc.gui.screen();
        var hand = player.getMainHandItem();
        var args = action.split(" ");
        switch (args[0]) {
            case "SLOT" -> player.getInventory().setSelectedSlot(Integer.parseInt(args[1]));
            case "EDIT" -> {
                if (screen != null || !hand.is(InitItems.SERVANT_BELL)) return;
                var target = mc.level.getEntitiesOfClass(EntityMaid.class, player.getBoundingBox().inflate(3),
                        maid -> maid.isOwnedBy(player) && maid.getUUID().toString().equals(args[1]));
                if (target.size() != 1) return;
                var maid = target.getFirst();
                mc.gameMode.interact(player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "NAME" -> {
                if (!(screen instanceof ServantBellSetScreen)) return;
                screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                        .findFirst().orElseThrow().setValue(args[1]);
                press(screen, Component.translatable(args[1].equals("cancel") ? "gui.cancel" : "gui.done").getString());
            }
            case "BOUND" -> {
                if (screen != null || !args[1].equals(hand.get(InitDataComponent.SAKUYA_BELL_TIP_TAG))
                        || !args[2].equals(String.valueOf(hand.get(InitDataComponent.SAKUYA_BELL_UUID_TAG)))) return;
                System.out.println("TLM_LOCATE bound " + args[1] + " marker=" + ItemServantBell.getMaidShow(hand));
            }
            case "BELL", "TRUMPET", "LIST", "GRAVES" -> {
                var item = switch (args[0]) {
                    case "BELL" -> InitItems.SERVANT_BELL;
                    case "TRUMPET" -> InitItems.TRUMPET;
                    case "GRAVES" -> InitItems.WHITE_FOX_SCROLL;
                    default -> InitItems.RED_FOX_SCROLL;
                };
                if (screen != null || !hand.is(item) || player.getCooldowns().isOnCooldown(hand)) return;
                mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                if (!(item instanceof ItemFoxScroll)) {
                    if (!player.isUsingItem()) throw new AssertionError("Not using " + item);
                    mc.gameMode.releaseUsingItem(player);
                }
            }
            case "DIM" -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                press(screen, args[1]);
                // Optional single-record check: one track control in addition to the dimension buttons.
                if (args.length == 3 && screen.children().size() != Integer.parseInt(args[2]) + 1) {
                    throw new AssertionError("Wrong rows");
                }
            }
            case "TRACK" -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                press(screen, Component.translatable("gui.touhou_little_maid.fox_scroll.track").getString());
                screen.onClose();
            }
            case "EMPTY" -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                if (!screen.children().isEmpty()) throw new AssertionError("Stale or foreign maid on red scroll");
                screen.onClose();
            }
            case "SCALE" -> {
                mc.options.guiScale().set(Integer.parseInt(args[1]));
                mc.resizeGui();
            }
            case "BOUNDS" -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                int outside = 0;
                for (var child : screen.children()) {
                    if (!(child instanceof Button b) || !b.active || !b.visible || mc.font.width(b.getMessage()) > b.getWidth()) {
                        throw new AssertionError("Hidden, disabled or oversized scroll control: " + child);
                    }
                    int right = b.getX() + b.getWidth(), bottom = b.getY() + b.getHeight();
                    if (b.getX() < 0 || b.getY() < 0 || right > screen.width || bottom > screen.height) {
                        System.out.println("TLM_LOCATE outside " + b.getMessage().getString() + " x=" + b.getX() + ".." + right
                                + " y=" + b.getY() + ".." + bottom);
                        outside++;
                    }
                }
                System.out.println("TLM_LOCATE layout " + screen.width + "x" + screen.height
                        + " controls=" + screen.children().size() + " outside=" + outside);
            }
            case "HOVER_NAME", "HOVER_POS" -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                // Third row name, then fourth row position.
                int offset = args[0].equals("HOVER_NAME") ? -12 : 42;
                MenuProbe.moveMouse(mc, screen.width / 2.0, screen.height / 2.0 + offset);
            }
            case "UP", "DOWN" -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                press(screen, args[0].equals("UP") ? "↑" : "↓");
            }
            case "CLOSE" -> {
                if (!(screen instanceof FoxScrollScreen)) return;
                screen.onClose();
            }
            case "TARGET" -> {
                var info = hand.is(InitItems.SERVANT_BELL) ? ItemServantBell.getMaidShow(hand) : ItemFoxScroll.getTrackInfo(hand);
                String[] xyz = args[2].split(",");
                var pos = new BlockPos(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
                if (info == null || !info.dimension().equals(args[1]) || !info.position().equals(pos)) return;
            }
            case "CLEARED" -> {
                if (!hand.is(InitItems.SERVANT_BELL) || ItemServantBell.getMaidShow(hand) != null) return;
            }
            case "SHOT" -> {
                mc.gui.toastManager().clear();
                if (++frames < 6) return;
                String name = action;
                Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                        ignored -> System.out.println("TLM_LOCATE done " + name));
                action = null;
                return;
            }
            default -> throw new AssertionError(action);
        }
        System.out.println("TLM_LOCATE done " + action);
        action = null;
    }
}
