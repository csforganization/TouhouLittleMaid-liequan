package com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.gecko;

import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.GeckoRenderData;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.render.built.GeoLocatorType;
import com.mojang.blaze3d.vertex.PoseStack;

import java.util.function.BiFunction;
import java.util.function.Consumer;

public class GeckoMaidRenderData extends GeckoRenderData {
    public float climbRotation = Float.NaN;
    BiFunction<String, Consumer<PoseStack>, Boolean> externalLocators;

    /** 外部模型与原生模型共用装备显示设置、材质、光照和物品渲染层。 */
    public boolean visit(GeoLocatorType type, PoseStack poses, Consumer<PoseStack> visitor) {
        if (externalLocators != null) return externalLocators.apply(type.getName(), visitor);
        if (modelState.locatorGroupSize(type) == 0) return false;
        modelState.visitLocatorGroup(type, poses, visitor);
        return true;
    }
}
