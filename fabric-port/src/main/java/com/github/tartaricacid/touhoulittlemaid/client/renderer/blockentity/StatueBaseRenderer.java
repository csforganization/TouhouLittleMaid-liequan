package com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity;

import com.github.tartaricacid.touhoulittlemaid.client.model.bedrock.SimpleBedrockModel;
import com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.InternalBedrockModelRegistry;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.function.Consumer;

import static com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.InternalBedrockModelRegistry.STATUE_BASE;

/** 手办物品、摆放的手办和雕像共用底座。渲染器的寿命可以长于一轮资源加载。 */
public final class StatueBaseRenderer {
    private static final Identifier TEXTURE = IdentifierUtil.modLoc("textures/bedrock/block/statue_base.png");

    private StatueBaseRenderer() {
    }

    public static void submit(PoseStack poseStack, SubmitNodeCollector collector, float size, int lightCoords,
                              int overlayCoords, int outlineColor, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        SimpleBedrockModel<Unit> model = InternalBedrockModelRegistry.getModelIfLoaded(STATUE_BASE);
        if (model == null) {
            return;
        }

        poseStack.pushPose();
        try {
            poseStack.scale(size, size, size);
            poseStack.translate(0.5 / size, 1.5, 0.5 / size);
            poseStack.mulPose(Axis.ZN.rotationDegrees(180));
            // 由原版提交节点保存本次的模型和姿态，延迟绘制时不再访问外层栈或注册表。
            collector.submitModel(model, Unit.INSTANCE, poseStack, RenderTypes.entityCutout(TEXTURE),
                    lightCoords, overlayCoords, outlineColor, breakProgress);
        } finally {
            poseStack.popPose();
        }
    }

    public static void getKitExtents(Consumer<Vector3fc> output) {
        var model = InternalBedrockModelRegistry.getModelIfLoaded(STATUE_BASE);
        if (model != null) {
            PoseStack poseStack = new PoseStack();
            poseStack.scale(0.5f, 0.5f, 0.5f);
            model.root().getExtentsForGui(poseStack, output);
            return;
        }

        // SpecialModelWrapper 会缓存首次结果。用半尺寸底座的八个角覆盖默认模型的 GUI 范围。
        for (int i = 0; i < 8; i++) {
            output.accept(new Vector3f((i & 1) == 0 ? -0.25f : 0.25f, (i & 2) == 0 ? 0.625f : 0.75f,
                    (i & 4) == 0 ? -0.25f : 0.25f));
        }
    }
}
