package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidTaskPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Client-side observations of server commands, the initial smart slab and real home/farm requests. */
final class FarmProbe implements SessionProbe.Scenario {
    private enum Step { FARM_START, LIMIT, REJECT, RESET, CREATED, MENU, HOME, FARM_REJOIN, DONE }

    static final Identifier FARM = Identifier.parse("touhou_little_maid:farm");
    private Step step;
    private boolean denied;
    private int previous = -1;
    private int previousTokens = -1;
    private float previousPower = -1;

    FarmProbe(String scenario) {
        step = Step.valueOf(scenario);
    }

    static boolean selectFarm(Minecraft mc, EntityMaid maid) {
        if (!(mc.gui.screen() instanceof AbstractMaidContainerGui<?> gui)
                || gui.getMenu() != mc.player.containerMenu || gui.getMaid() != maid) return false;
        if (!maid.isHomeModeEnable()) SwitcherProbe.configure(gui, "H");
        if (!maid.isPickup()) SwitcherProbe.configure(gui, "P");
        ClientPlayNetworking.send(new MaidTaskPackage(gui.getMenu(), FARM));
        mc.player.closeContainer();
        return true;
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text) {
            denied |= text.getKey().equals("message.touhou_little_maid.owner_maid_num.can_not_add");
        }
    }

    @Override
    public void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;
        if (mc.gui.screen() != null && step != Step.MENU) return;
        var player = mc.player;
        var hand = player.getMainHandItem();
        var count = ((AttachmentTarget) player).getAttached(InitDataAttachment.MAID_NUM);
        if (count == null) return;
        if (count.get() != previous) {
            System.out.println("TLM_FARM client count=" + count.get());
            previous = count.get();
        }
        var tokens = ((AttachmentTarget) player).getAttached(InitDataAttachment.CHAT_TOKENS);
        if (tokens != null && tokens.get() != previousTokens) {
            System.out.println("TLM_FARM client tokens=" + tokens.get());
            previousTokens = tokens.get();
        }
        var power = ((AttachmentTarget) player).getAttached(InitDataAttachment.POWER_NUM);
        if (power != null && power.get() != previousPower) {
            System.out.println("TLM_FARM client power=" + power.get());
            previousPower = power.get();
        }
        var pos = new BlockPos(4, 79, 12);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
        var nearby = mc.level.getEntitiesOfClass(EntityMaid.class, player.getBoundingBox().inflate(8), m -> m.isOwnedBy(player));
        var maid = nearby.size() == 1 ? nearby.getFirst() : null;
        switch (step) {
            case FARM_START -> {
                if (!hand.is(InitItems.SMART_SLAB_INIT) || player.distanceToSqr(hit.getLocation()) > 10) return;
                if (player.connection.getCommands().getRoot().getChild("tlm") != null) {
                    throw new AssertionError("Non-operator received admin commands");
                }
                if (count.get() != 0) throw new AssertionError("Unexpected new player count");
                System.out.println("TLM_TEST farm ready");
                step = Step.LIMIT;
            }
            case LIMIT -> {
                if (count.get() != Integer.MAX_VALUE) return;
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
                step = Step.REJECT;
            }
            case REJECT -> {
                if (!denied) return;
                if (!nearby.isEmpty() || !hand.is(InitItems.SMART_SLAB_INIT)) throw new AssertionError("Limit consumed slab");
                System.out.println("TLM_TEST slab denied");
                step = Step.RESET;
            }
            case RESET -> {
                if (count.get() != 0) return;
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
                if (!player.getMainHandItem().is(InitItems.SMART_SLAB_INIT) || count.get() != 0) {
                    throw new AssertionError("Client predicted slab or maid count");
                }
                step = Step.CREATED;
            }
            case CREATED -> {
                if (maid == null || count.get() != 1 || !hand.is(InitItems.SMART_SLAB_EMPTY)) return;
                System.out.println("TLM_TEST slab created " + maid.getUUID());
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.MENU;
            }
            case MENU -> {
                if (maid != null && selectFarm(mc, maid)) step = Step.HOME;
            }
            case HOME -> {
                if (maid == null || !maid.isHomeModeEnable() || !maid.isPickup() || !maid.getTask().getUid().equals(FARM)) return;
                System.out.println("TLM_TEST farm selected");
                step = Step.DONE;
            }
            case FARM_REJOIN -> {
                if (count.get() != 1 || !hand.is(InitItems.SMART_SLAB_EMPTY)) return;
                if (previousTokens != 12 || previousPower != 3.75f) return;
                System.out.println("TLM_TEST farm owner restored");
                step = Step.DONE;
            }
            case DONE -> {}
        }
    }
}
