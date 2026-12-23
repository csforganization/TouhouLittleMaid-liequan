package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;

final class CarryProbe {
    private static int steps;

    private static String seat(Entity e) {
        if (e == null) return "-";
        if (e instanceof Player p) return p.getGameProfile().name();
        return e instanceof EntityMaid ? "M" : "other";
    }

    static boolean vertical(Minecraft mc, int tick) {
        var owner = mc.level.players().stream().filter(p -> seat(p).equals("TlmTest")).findFirst().orElseThrow();
        if (!(owner.getFirstPassenger() instanceof EntityMaid maid) || maid.getVehicle() != owner) {
            throw new AssertionError("Lost passenger on tick " + tick);
        }
        var dispatcher = mc.getEntityRenderDispatcher();
        double mid = dispatcher.extractEntity(maid, .5f).y - dispatcher.extractEntity(owner, .5f).y;
        System.out.printf("TLM_LIFT %d %s %s %s %s %s%n", tick, owner.yOld, owner.getY(), maid.yOld, maid.getY(), mid);
        if (mc.player != owner) return tick >= 145;
        var abilities = owner.getAbilities();
        if (!abilities.mayfly) throw new AssertionError("Expected creative mode");
        // Double-tap jump, fly at normal speed, then stress both directions at triple speed.
        if (tick == 35) {
            if (!abilities.flying) throw new AssertionError("Failed to take off");
            abilities.setFlyingSpeed(.15f);
        }
        if (tick == 108) abilities.setFlyingSpeed(.05f);
        mc.options.keyJump.setDown(tick == 0 || tick >= 3 && tick < 67);
        mc.options.keyShift.setDown(tick >= 73 && tick < 106);
        return tick >= 120;
    }

    static boolean boat(Minecraft mc, String[] args) {
        var player = mc.player;
        var area = player.getBoundingBox().inflate(12);
        var boats = mc.level.getEntitiesOfClass(Boat.class, area);
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, area);
        if (boats.size() != 1 || maids.size() != 1) return false;
        var boat = boats.getFirst();
        var maid = maids.getFirst();
        switch (args[1]) {
            case "wait" -> {
                if (++steps < Integer.parseInt(args[2])) return false;
                steps = 0;
            }
            case "enter" -> mc.gameMode.interact(player, boat, new EntityHitResult(boat), InteractionHand.MAIN_HAND);
            case "exit" -> {
                mc.options.keyShift.setDown(++steps <= 3);
                if (steps <= 3) return false;
                steps = 0;
            }
            case "lead", "saddle" -> {
                if (!player.getMainHandItem().is(args[1].equals("lead") ? Items.LEAD : Items.SADDLE)) return false;
                mc.gameMode.interact(player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "read" -> System.out.printf("TLM_BOAT_CLIENT %s %s %s %s %s %s%n", args[2], seat(boat.getFirstPassenger()),
                    seat(boat.getPassengers().size() < 2 ? null : boat.getPassengers().get(1)),
                    maid.getVehicle() == boat ? "B" : seat(maid.getVehicle()), seat(maid.getLeashHolder()), maid.isRideable());
            default -> throw new AssertionError(args[1]);
        }
        return true;
    }

    static boolean action(Minecraft mc, EntityMaid maid, String[] args) {
        var player = mc.player;
        if (!player.getMainHandItem().is(Items.SADDLE)) return false;
        if (args[1].equals("yaw")) {
            player.setYRot(Float.parseFloat(args[2]));
            return true;
        }
        if (args[1].equals("walk")) {
            mc.options.keyUp.setDown(++steps <= 12);
            if (steps <= 12) return false;
            steps = 0;
            return true;
        }
        if (args[1].equals("click")) {
            if (maid.isRideable() != Boolean.parseBoolean(args[2])) return false;
            mc.gameMode.interact(player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            System.out.println("TLM_CARRY immediate=" + (maid.getVehicle() == player));
            return true;
        }
        if (args[1].equals("air")) {
            mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
            return true;
        }
        var owner = mc.level.players().stream().filter(maid::isOwnedBy).findFirst().orElse(null);
        if (owner == null) return false;
        if (args[1].equals("anchor")) {
            System.out.printf("TLM_ANCHOR %s %s %s %s %s %s %s %s %s %s %s%n",
                    player == owner ? "owner" : "guest", mc.level.getGameTime(), owner.getId(), maid.getId(),
                    owner.getYRot(), owner.getYHeadRot(), owner.yBodyRot, owner.position(), maid.position(),
                    maid.getVehicle() == owner, owner.getFirstPassenger() == maid);
            return true;
        }
        boolean held = maid.getVehicle() == owner && owner.getFirstPassenger() == maid;
        if (args.length > 2 && held != Boolean.parseBoolean(args[2])) return false;
        if (held && maid.distanceToSqr(owner) > 1) return false;
        if (args[1].equals("credits")) {
            var power = ((AttachmentTarget) player).getAttached(InitDataAttachment.POWER_NUM);
            var count = ((AttachmentTarget) player).getAttached(InitDataAttachment.MAID_NUM);
            System.out.println("TLM_END_DATA power=" + (power == null ? "-" : power.get())
                    + " maids=" + (count == null ? "-" : count.get()));
        }
        var dispatcher = mc.getEntityRenderDispatcher();
        var state = (AvatarRenderState) dispatcher.extractEntity(owner, 1);
        var rider = (EntityMaidRenderState) dispatcher.extractEntity(maid, 1);
        System.out.printf("TLM_RIDER %s %s %s %s %s %s %s %s %s%n", args[1], mc.level.dimension().identifier(),
                rider.modelType, state.bodyRot, rider.bodyRot, rider.yRot, rider.xRot, rider.playerVehicle, rider.isPassenger);
        if (rider.modelType.name().equals("GECKO")) {
            var gecko = ((EntityMaidRenderer) (Object) dispatcher.getRenderer(maid)).getGeckoEntity(maid);
            if (gecko == null || gecko.getGeckoContainer() == null) return false;
            System.out.printf("TLM_GECKO %s %s available=%s selected=%s%n", args[1], maid.getModelId(),
                    gecko.getAnimation("vehicle$minecraft:player") != null,
                    gecko.getGeckoContainer().conditionManager().vehicle.doTest(maid));
        }
        var model = (PlayerModel) ((LivingEntityRenderer<?, ?, ?>) dispatcher.getRenderer(owner)).getModel();
        model.setupAnim(state);
        boolean pose = Math.abs(model.leftArm.xRot - Math.toRadians(-65)) < 0.001
                && Math.abs(model.rightArm.xRot - Math.toRadians(-65)) < 0.001
                && Math.abs(model.leftArm.yRot - Math.toRadians(10)) < 0.001
                && Math.abs(model.rightArm.yRot - Math.toRadians(-10)) < 0.001;
        System.out.printf("TLM_CARRY %s held=%s pose=%s home=%s ride=%s xyz=%s arm=%s/%s/%s/%s%n",
                args[1], held, pose, maid.isHomeModeEnable(), maid.isRideable(), maid.position(),
                model.leftArm.xRot, model.leftArm.yRot, model.rightArm.xRot, model.rightArm.yRot);
        return true;
    }
}
