package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Send normal player commands and observe the server's actual chat actions, not a local backup manager. */
final class BackupProbe implements SessionProbe.Scenario {
    private static final BlockPos FLOOR = new BlockPos(8, 79, 8);
    private String pending;
    private int renderTicks;
    private boolean refused;

    void request(String command) {
        if (pending != null) throw new AssertionError("Unfinished: " + pending);
        pending = command;
        renderTicks = 0;
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text) {
            System.out.println("TLM_BACKUP key=" + text.getKey());
            if (text.getKey().equals("message.touhou_little_maid.maid.restore_failed")) refused = true;
        }
        if (message.getStyle().getClickEvent() instanceof ClickEvent.RunCommand click) {
            System.out.println("TLM_BACKUP click=" + click.command());
        }
        // Vanilla wraps command errors in a styled literal and appends the translatable component.
        message.getSiblings().forEach(this::message);
    }

    @Override
    public void tick(Minecraft mc) {
        if (pending == null || mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) return;
        if (pending.startsWith("tlm backup get @s") || pending.startsWith("tlm backup page @s ")
                || pending.startsWith("tlm maid ")) {
            mc.player.connection.sendCommand(pending);
        } else if (pending.equals("full") || pending.equals("retry")) {
            var hand = mc.player.getMainHandItem();
            if (pending.equals("retry") ? !hand.is(InitItems.PHOTO) : hand.getCount() != 64) return;
            if (++renderTicks < 5) return;
            String name = pending;
            pending = null;
            Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                    ignored -> System.out.println("TLM_BACKUP screenshot " + name));
            return;
        } else if (pending.equals("NETHER")) {
            if (mc.level.dimension() != Level.NETHER || mc.level.getBlockState(FLOOR).isAir()) return;
        } else if (pending.equals("USE")) {
            var hand = mc.player.getMainHandItem();
            if (!hand.is(InitItems.PHOTO) || mc.player.getCooldowns().isOnCooldown(hand)) return;
            var hit = new BlockHitResult(Vec3.atBottomCenterOf(FLOOR.above()), Direction.UP, FLOOR, false);
            refused = false;
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            if (!mc.player.getMainHandItem().is(InitItems.PHOTO)) throw new AssertionError("Client consumed photo");
        } else if (pending.equals("RESULT")) {
            if (refused) {
                if (!mc.player.getMainHandItem().is(InitItems.PHOTO)) throw new AssertionError("Missing rejected photo");
                pending = "REFUSED";
            } else {
                if (!mc.player.getMainHandItem().isEmpty() || mc.level.getEntitiesOfClass(EntityMaid.class,
                        mc.player.getBoundingBox().inflate(5), m -> m.isOwnedBy(mc.player) && m.isAlive()).size() != 1) return;
                pending = "RESTORED";
            }
        } else {
            throw new AssertionError("Unexpected backup action: " + pending);
        }
        System.out.println("TLM_BACKUP done " + pending);
        pending = null;
    }
}
