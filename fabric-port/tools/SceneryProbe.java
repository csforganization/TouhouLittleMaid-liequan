package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBed;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.state.MaidBedRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.InternalBedrockModelRegistry;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.object.banner.BannerFlagModel;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.nio.file.Files;
import java.util.List;

/** End of the integration session: real placement, equipment sync and submitted geometry. */
public final class SceneryProbe implements ClientModInitializer {
    private static final List<DyeColor> COLORS = List.of(DyeColor.PINK, DyeColor.WHITE, DyeColor.BLACK,
            DyeColor.YELLOW, DyeColor.BLUE, DyeColor.GREEN, DyeColor.PURPLE);
    private int next, delay, phase;
    private boolean pending;
    private volatile boolean saved;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private static void check(boolean ok, Object message) {
        if (!ok) throw new AssertionError(message);
    }

    private static class Draw extends SubmitNodeStorage {
        int poles, flags, patterns;
        Model<?> first;
        RenderType material;

        // BannerRenderer sends the cloth and base here, but each motif to order(i + 1).
        @Override
        public SubmitNodeCollection order(int order) {
            return new SubmitNodeCollection() {
                @Override
                public <S> void submitModel(Model<? super S> model, S state, PoseStack pose, RenderType type, int light,
                                            int overlay, int color, TextureAtlasSprite sprite, int outline,
                                            ModelFeatureRenderer.CrumblingOverlay crumbling) {
                    if (model instanceof BannerFlagModel) {
                        check(order == 1 && color == DyeColor.YELLOW.getTextureDiffuseColor(), order + ":" + color);
                        check(sprite != null && sprite.contents().name().toString().equals("minecraft:entity/banner/cross"), sprite);
                        patterns++;
                    }
                }
            };
        }

        @Override
        public <S> void submitModel(Model<? super S> model, S state, PoseStack pose, RenderType type, int light,
                                    int overlay, int color, TextureAtlasSprite sprite, int outline,
                                    ModelFeatureRenderer.CrumblingOverlay crumbling) {
            if (first == null) {
                first = model;
                material = type;
            }
            if (model == InternalBedrockModelRegistry.getModel(InternalBedrockModelRegistry.MAID_BANNER)) poles++;
            if (model instanceof BannerFlagModel) flags++;
        }
    }

    private static void item(Minecraft mc, ItemStack stack, ItemDisplayContext context, String name) {
        var state = new ItemStackRenderState();
        mc.getItemModelResolver().updateForLiving(state, stack, context, mc.player);
        check(!state.isEmpty(), stack);
        var sprite = state.pickParticleMaterial(RandomSource.create(1)).sprite().contents().name();
        check(sprite.toString().equals("touhou_little_maid:item/" + name), context + " " + sprite);
    }

    private static void inspect(Minecraft mc, boolean equipped) {
        var camera = new CameraRenderState();
        camera.orientation = new Quaternionf();
        var blocks = mc.getBlockEntityRenderDispatcher();
        for (int i = 0; i < COLORS.size(); i++) {
            DyeColor color = COLORS.get(i);
            String key = color.getName();
            item(mc, mc.player.getInventory().getItem(i + 1), ItemDisplayContext.GUI, key + "_maid_bed");
            var bed = (BlockEntityMaidBed) mc.level.getBlockEntity(new BlockPos(5 + i, 80, 7));
            check(bed != null && bed.getColor() == color, "Missing/wrong head: " + key);
            check(mc.level.getBlockEntity(new BlockPos(5 + i, 80, 8)) == null, "Unexpected extra foot model");
            var state = (MaidBedRenderState) blocks.tryExtractRenderState(bed, 1, null, true);
            check(state != null && state.dyeColor == color, key);
            var draw = new Draw();
            blocks.submit(state, new PoseStack(), draw, camera);
            var texture = Identifier.parse("touhou_little_maid:textures/bedrock/block/maid_bed/" + key + ".png");
            var model = Identifier.parse("touhou_little_maid:bedrock/block/maid_bed/" + key);
            check(draw.first != null && draw.first == InternalBedrockModelRegistry.getModel(model), model);
            check(draw.material == (color == DyeColor.BLUE ? RenderTypes.entityTranslucent(texture)
                    : RenderTypes.entityCutout(texture)), texture);
        }
        var basket = mc.player.getInventory().getItem(0);
        item(mc, basket, ItemDisplayContext.GUI, "picnic_basket");
        for (var context : List.of(ItemDisplayContext.FIRST_PERSON_RIGHT_HAND, ItemDisplayContext.THIRD_PERSON_LEFT_HAND,
                ItemDisplayContext.GROUND)) item(mc, basket, context, "picnic_basket_3d");
        int maids = 0, poles = 0, flags = 0, patterns = 0;
        var dispatcher = mc.getEntityRenderDispatcher();
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof EntityMaid maid)) continue;
            maids++;
            var state = (EntityMaidRenderState) dispatcher.extractEntity(maid, 1);
            var draw = new Draw();
            dispatcher.getRenderer(state).submit(state, new PoseStack(), draw, camera);
            if (state.backBanner != null) {
                var layers = state.backBanner.patterns.layers();
                check(state.backBanner.baseColor == DyeColor.RED && layers.size() == 1
                        && layers.getFirst().color() == DyeColor.YELLOW, layers);
                check(draw.poles == 1 && draw.flags == 2 && draw.patterns == 1,
                        "Banner draws: " + draw.poles + "/" + draw.flags + "/" + draw.patterns);
            } else check(draw.poles == 0 && draw.flags == 0 && draw.patterns == 0, "Leaked banner");
            poles += draw.poles;
            flags += draw.flags;
            patterns += draw.patterns;
        }
        check(maids == 2 && poles == (equipped ? 1 : 0), "Maid and banner counts: " + maids + "/" + poles);
        System.out.println("TLM_SCENE beds=7 basket=4 maids=" + maids + " poles=" + poles + " flags=" + flags + " patterns=" + patterns);
    }

    private void tick(Minecraft mc) {
        if (phase == 3 || mc.level == null || mc.player == null || mc.gameMode == null
                || mc.gui.screen() != null || mc.gui.overlay() != null || delay-- > 0) return;
        var dir = mc.gameDirectory.toPath();
        if (!Files.exists(dir.resolve("scene-" + phase))) return;
        var inv = mc.player.getInventory();
        if (!inv.getItem(0).is(InitItems.PICNIC_BASKET) || !inv.getItem(7).is(InitItems.PURPLE_MAID_BED)) return;
        if (phase == 0) {
            if (next < COLORS.size()) {
                var pos = new BlockPos(5 + next, 79, 8);
                inv.setSelectedSlot(++next);
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                delay = 6;
            } else {
                inv.setSelectedSlot(8);
                mc.gui.toastManager().clear();
                phase++;
                delay = 25;
                System.out.println("TLM_SCENE placed");
            }
            return;
        }
        if (!pending) {
            inspect(mc, phase == 1);
            pending = true;
            Screenshot.grab(mc.gameDirectory, phase == 1 ? "banner.png" : "basket.png",
                    mc.gameRenderer.mainRenderTarget(), 1, s -> saved = true);
        } else if (saved) {
            saved = pending = false;
            System.out.println("TLM_SCENE captured " + phase++);
            inv.setSelectedSlot(0);
            delay = 35;
        }
    }
}
