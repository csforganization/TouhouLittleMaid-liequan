package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;

import java.lang.ref.WeakReference;

/** 每个可见格独占一张原版画中画纹理。纹理只由渲染器管理，不挂在模型包或世界上。 */
public final class ModelIconRenderer extends PictureInPictureRenderer<ModelIconRenderer.Icon> {
    static final int PAGE_SIZE = 55;
    private final Slot[] slots = new Slot[PAGE_SIZE];
    private final EntityRenderDispatcher dispatcher;

    public ModelIconRenderer(EntityRenderDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    record Icon(int index, GuiEntityRenderState entity) implements PictureInPictureRenderState {
        @Override public int x0() { return entity.x0(); }
        @Override public int y0() { return entity.y0(); }
        @Override public int x1() { return entity.x1(); }
        @Override public int y1() { return entity.y1(); }
        @Override public float scale() { return entity.scale(); }
        @Override public ScreenRectangle scissorArea() { return entity.scissorArea(); }
        @Override public ScreenRectangle bounds() { return entity.bounds(); }
    }

    private static final class Slot extends GuiEntityRenderer {
        private WeakReference<GuiEntityRenderState> rendered = new WeakReference<>(null);

        Slot(EntityRenderDispatcher dispatcher) {
            super(dispatcher);
        }

        @Override
        protected boolean textureIsReadyToBlit(GuiEntityRenderState state) {
            // 原版在此之前还会检查像素尺寸，GUI 倍率变化时会重新生成。
            return rendered.refersTo(state);
        }

        @Override
        protected void renderToTexture(GuiEntityRenderState state, PoseStack pose, SubmitNodeCollector collector) {
            super.renderToTexture(state, pose, collector);
            rendered = new WeakReference<>(state);
        }
    }

    @Override
    public Class<Icon> getRenderStateClass() {
        return Icon.class;
    }

    @Override
    public void prepare(Icon icon, GuiRenderState gui, FeatureRenderDispatcher features, int guiScale) {
        Slot slot = slots[icon.index];
        if (slot == null) {
            slot = slots[icon.index] = new Slot(dispatcher);
        }
        slot.prepare(icon.entity, gui, features, guiScale);
    }

    @Override
    protected void renderToTexture(Icon icon, PoseStack pose, SubmitNodeCollector collector) {
        throw new IllegalStateException("Model icons render through individual GUI entity slots");
    }

    @Override
    protected String getTextureLabel() {
        return "touhou_little_maid:model_icons";
    }

    @Override
    public void close() {
        for (Slot slot : slots) {
            if (slot != null) slot.close();
        }
        super.close();
    }
}
