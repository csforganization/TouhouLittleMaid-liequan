package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.SmallBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.object.banner.BannerFlagModel;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Quaternionf;

import java.util.List;

/** Inspect real dispatcher submissions, not just the settings screen's optimistic label. */
final class BackProbe extends SubmitNodeStorage {
    private int cloth, bags, items;

    @Override
    public <S> void submitModel(Model<? super S> model, S state, PoseStack pose, RenderType type, int light,
                                int overlay, int color, TextureAtlasSprite sprite, int outline,
                                ModelFeatureRenderer.CrumblingOverlay crumbling) {
        if (model instanceof BannerFlagModel) cloth++;
        if (model instanceof ShieldModel) items++;
        if (model == BackpackManager.RENDER_DATA_CACHE.apply(SmallBackpack.ID).getBackpackModel()) bags++;
    }

    @Override
    public void submitItem(PoseStack pose, ItemDisplayContext context, int light, int overlay, int outline,
                           int[] colors, List<BakedQuad> quads, ItemStackRenderState.FoilType foil) {
        if (context == ItemDisplayContext.FIXED && !quads.isEmpty()) items++;
    }

    static boolean inspect(Minecraft mc, EntityMaid maid, String[] args) {
        var config = maid.getConfigManager();
        int mask = (config.isShowBackpack() ? 8 : 0) | (config.isShowBackItem() ? 16 : 0);
        String item = BuiltInRegistries.ITEM.getKey(maid.getBackpackShowItem().getItem()).getPath();
        if (!item.equals(args[2]) || !maid.getModelId().equals(args[3]) || mask != Integer.parseInt(args[4])
                || maid.isInvisible() != args[5].equals("invisible") || maid.isSleeping() != args[5].equals("sleep")
                || !maid.getMaidBackpackType().getId().equals(SmallBackpack.ID)) return false;
        var dispatcher = mc.getEntityRenderDispatcher();
        var state = (EntityMaidRenderState) dispatcher.extractEntity(maid, 1);
        if (state.modelInfo == null || !state.modelInfo.getModelId().toString().equals(args[3])) return false;
        var camera = new CameraRenderState();
        camera.orientation = new Quaternionf();
        var draw = new BackProbe();
        dispatcher.getRenderer(state).submit(state, new PoseStack(), draw, camera);
        System.out.printf("TLM_BACK %s %s %s %d %s %s flags=%s/%s/%s/%s draws=%d/%d/%d offset=%s%n",
                args[1], item, maid.getModelId(), mask, args[5], state.modelType, state.showBackpack,
                state.backBanner != null, !state.backItem.isEmpty(), !state.headBlock.isEmpty(),
                draw.bags, draw.cloth, draw.items, state.backpack == null ? "none" : state.backpack.getId().getPath());
        return true;
    }
}
