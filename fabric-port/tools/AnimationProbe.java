package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.animation.IAnimation;
import com.github.tartaricacid.touhoulittlemaid.client.animation.inner.MaidArmorAnimation.Temperature;
import com.github.tartaricacid.touhoulittlemaid.client.animation.inner.MaidBaseAnimation;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.gson.Gson;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.HumanoidArm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Read a completed world pose first. Synthetic poses below only exercise the loaded model, not the mob. */
final class AnimationProbe {
    private static final Gson JSON = new Gson();
    private static final String[] PARTS = {"armLeft", "armRight", "floatLeg", "left", "right"};

    private static List<Float> pose(EntityMaidRenderState state) {
        var bones = state.bedrockModel.getModelMap();
        List<Float> result = new ArrayList<>();
        result.add(IAnimation.root(bones).offsetY);
        for (String name : PARTS) {
            var part = bones.get(name);
            result.add(part.xRot);
            result.add(part.yRot);
            result.add(part.zRot);
        }
        return result;
    }

    // Evaluate the actual animation list on the extracted, unmodified state, one model at a time.
    static boolean aim(Minecraft mc, String label) {
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(32));
        List<String> samples = new ArrayList<>();
        for (var maid : maids) {
            long i = maid.getUUID().getLeastSignificantBits() - 10200;
            if (maid.getUUID().getMostSignificantBits() != 0 || i < 1 || i > 6) continue;
            var state = (EntityMaidRenderState) mc.getEntityRenderDispatcher().extractEntity(maid, 1);
            if (state.bedrockModel == null || state.animations.isEmpty() || state.modelInfo == null) return false;
            var model = state.bedrockModel;
            model.setAnimations(state.animations);
            model.setupAnim(state);
            var left = model.getModelMap().get("armLeft");
            var right = model.getModelMap().get("armRight");
            samples.add("TLM_AIM_VIEW " + label + " " + i + " " + state.taskId + " " + state.isPassenger
                    + " " + state.swingingArms + " " + maid.isChargingCrossbow() + " " + state.isUsingItem
                    + " " + state.modelInfo.getModelId() + " " + state.animations.size() + " " + left.xRot
                    + " " + left.yRot + " " + right.xRot + " " + right.yRot);
        }
        if (samples.size() != 6) return false;
        samples.forEach(System.out::println);
        return true;
    }

    static boolean sample(Minecraft mc, String label, boolean sitting) {
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(10));
        if (maids.size() != 2) return false;
        var dispatcher = mc.getEntityRenderDispatcher();
        EntityMaidRenderState doll = null, armor = null;
        for (var maid : maids) {
            var state = (EntityMaidRenderState) dispatcher.extractEntity(maid, 1);
            if (state.modelInfo == null) return false;
            switch (state.modelInfo.getModelId().toString()) {
                case "authors_and_credits:pajinyi" -> doll = state;
                case "motion_test:regions" -> armor = state;
            }
        }
        if (doll == null || armor == null || doll.sitting != sitting) return false;
        System.out.println("TLM_MOTION frame " + JSON.toJson(Map.of("label", label, "pose", pose(doll),
                "sitting", doll.sitting, "bones", doll.bedrockModel.getModelMap().size(), "actions", doll.animations.size(),
                "temperature", String.valueOf(armor.temperature), "defaultTemperature", String.valueOf(doll.temperature))));
        if (!label.startsWith("matrix")) return true;
        // Same instance across mutually exclusive states, including the last return to frame zero.
        doll.bedrockModel.setAnimations(doll.animations);
        for (int i = 0; i <= 32; ++i) {
            int n = i % 32;
            doll.ageInTicks = n * 5.25f;
            doll.walkAnimationSpeed = n % 5 * 0.25f;
            doll.attackTime = n % 4 * 0.25f;
            doll.mainArm = (n & 16) == 0 ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
            doll.attackArm = (n & 4) == 0 ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
            doll.sitting = (n & 8) != 0;
            doll.sleeping = (n & 2) != 0;
            doll.hurt = (n & 1) != 0;
            doll.bedrockModel.setupAnim(doll);
            System.out.println("TLM_MOTION sample " + JSON.toJson(Map.of("index", i, "pose", pose(doll),
                    "tail", doll.bedrockModel.getModelMap().get("tail").visible)));
        }
        var normal = MaidBaseAnimation.getArmDefault();
        for (int n = 0; n < 8; ++n) {
            doll.bedrockModel.resetPose();
            doll.attackTime = n % 4 * 0.25f;
            doll.attackArm = n < 4 ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
            doll.walkAnimationSpeed = 0.5f;
            doll.walkAnimationPos = n;
            normal.setupAnimation(doll, doll.bedrockModel.getModelMap());
            System.out.println("TLM_MOTION normal " + JSON.toJson(pose(doll).subList(1, 7)));
        }
        var model = armor.bedrockModel;
        model.setAnimations(armor.animations);
        for (float t : new float[]{-1, Math.nextDown(0.15f), 0.15f, Math.nextDown(0.55f), 0.55f,
                                   0.95f, Math.nextUp(0.95f), 2, -1}) {
            armor.temperature = Temperature.from(t);
            model.setupAnim(armor);
            var visible = model.getModelMap().entrySet().stream()
                    .filter(e -> e.getValue().visible && (e.getKey().contains("Temp") || e.getKey().startsWith("sasimono")))
                    .map(Map.Entry::getKey).sorted().toList();
            System.out.println("TLM_MOTION armor " + JSON.toJson(Map.of("t", (double) t, "visible", visible)));
        }
        armor.clear();
        if (armor.temperature != null) throw new AssertionError("Temperature leaked into next model");
        return true;
    }
}
