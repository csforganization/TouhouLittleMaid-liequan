package dev.liequan.smoke;

import com.github.tartaricacid.simplebedrockmodel.client.bedrock.model.BedrockPart;
import com.github.tartaricacid.touhoulittlemaid.client.model.bedrock.EntityMaidModel;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.state.EntityRenderState.LeashState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/** Capture the actual submitLeash arguments, not just the pre-animation entity accessor. */
final class LeashProbe extends SubmitNodeStorage {
    private static final Gson JSON = new Gson();
    private int calls;
    private Vec3 offset, start, end;

    @Override
    public void submitLeash(PoseStack pose, LeashState leash) {
        calls++;
        offset = leash.offset;
        start = leash.start;
        end = leash.end;
    }

    private static double[] point(Vec3 v) {
        return new double[]{v.x, v.y, v.z};
    }

    private static float[] bone(BedrockPart p) {
        return new float[]{p.x, p.y, p.z, p.offsetX, p.offsetY, p.offsetZ, p.xRot, p.yRot, p.zRot};
    }

    // Keep the shared pack model untouched. Change only a separate state for each missing-bone case.
    private static void variants(Minecraft mc, EntityMaid maid) {
        var dispatcher = mc.getEntityRenderDispatcher();
        for (String shape : List.of("left", "tip", "head", "empty")) {
            var state = (EntityMaidRenderState) dispatcher.extractEntity(maid, 1);
            var expected = state.leashStates.getFirst().offset;
            state.bedrockModel = new EntityMaidModel();
            state.animations = List.of();
            state.bodyRot = 90;
            var parts = state.bedrockModel.getModelMap();
            if (!shape.equals("empty")) {
                var head = new BedrockPart();
                head.y = 4;
                parts.put("head", head);
                expected = new Vec3(0, 1.25, 0);
            }
            if (shape.equals("left") || shape.equals("tip")) {
                var arm = new BedrockPart();
                arm.x = 4;
                arm.y = 2;
                arm.offsetZ = 0.125f;
                parts.put("armLeft", arm);
                expected = new Vec3(-0.125, 0.875, 0.25);
                if (shape.equals("tip")) {
                    var tip = new BedrockPart();
                    tip.x = 4;
                    tip.zRot = (float) (Math.PI / 2);
                    parts.put("armLeftPositioningBone", tip);
                    expected = new Vec3(-0.125, 1.125, 0.25);
                }
            }
            var capture = new LeashProbe();
            dispatcher.getRenderer(state).submit(state, new PoseStack(), capture, new CameraRenderState());
            if (capture.calls != 1 || capture.offset.distanceTo(expected) > 1e-5) {
                throw new AssertionError(shape + ": " + capture.offset + " != " + expected);
            }
            System.out.println("TLM_LEASH variant " + shape + " " + capture.offset);
        }
    }

    static boolean run(Minecraft mc, String[] args) {
        var id = new UUID(0, Long.parseLong(args[1]));
        var maid = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(9))
                .stream().filter(m -> id.equals(m.getUUID())).findFirst().orElse(null);
        if (maid == null) return false;
        if (args[0].equals("LEAD")) {
            if (!mc.player.getMainHandItem().is(Items.LEAD)) return false;
            mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            return true;
        }
        boolean attached = !args[2].equals("free");
        if (maid.isLeashed() != attached || attached && maid.getLeashHolder() == null) return false;
        var dispatcher = mc.getEntityRenderDispatcher();
        var state = (EntityMaidRenderState) dispatcher.extractEntity(maid, 1);
        if (state.modelInfo == null || !state.modelInfo.getModelId().toString().equals("authors_and_credits:pajinyi")) return false;
        var capture = new LeashProbe();
        var row = new HashMap<String, Object>();
        row.put("id", args[1]);
        row.put("stage", args[2]);
        row.put("sitting", state.sitting);
        row.put("model", System.identityHashCode(state.bedrockModel));
        row.put("yaw", state.bodyRot);
        row.put("scale", state.modelInfo.getRenderEntityScale());
        row.put("position", point(maid.getPosition(1)));
        if (attached) {
            row.put("holder", maid.getLeashHolder().getUUID().toString());
            row.put("hold", point(maid.getLeashHolder().getRopeHoldPosition(1)));
            row.put("initial", point(state.leashStates.getFirst().offset));
        }
        dispatcher.getRenderer(state).submit(state, new PoseStack(), capture, new CameraRenderState());
        if (capture.calls != (attached ? 1 : 0)) throw new AssertionError("Leash calls: " + capture.calls);
        if (attached) {
            row.put("offset", point(capture.offset));
            row.put("start", point(capture.start));
            row.put("end", point(capture.end));
            row.put("arm", bone(state.bedrockModel.getRightArm()));
            row.put("tip", bone(state.bedrockModel.getArmPositioningModel(HumanoidArm.RIGHT)));
        }
        System.out.println("TLM_LEASH row " + JSON.toJson(row));
        if (args[1].equals("7201") && args[2].equals("turned")) variants(mc, maid);
        return true;
    }
}
