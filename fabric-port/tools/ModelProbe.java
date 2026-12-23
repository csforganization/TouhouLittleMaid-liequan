package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGarageKit;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.state.GarageKitRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityChairRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.item.state.ChairRenderRenderState;
import com.github.tartaricacid.touhoulittlemaid.entity.data.ProfileData;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.event.ClientTickEvent;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.core.event.GeckoUpdateTask;
import com.github.tartaricacid.touhoulittlemaid.geckolib3.geo.GeckoRenderData;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.item.SpecialModelWrapper;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

/** Inspect the actual baked item path, not a separately constructed renderer. */
final class ModelProbe implements SessionProbe.Scenario {
    private final GifProbe gif = new GifProbe();
    private String pending;
    private int settle;
    private CompletableFuture<Void> reload;

    void request(String command) {
        if (pending != null) throw new AssertionError("Unfinished: " + pending);
        pending = command;
        settle = command.startsWith("SHOT ") ? 20 : 4;
    }

    private static final class Layer extends ItemStackRenderState {
        String variant = "plain";
        boolean hitbox;
        GeckoUpdateTask<? extends GeckoRenderData> gecko;

        @Override
        public void appendModelIdentityElement(Object value) {
            if (value instanceof ChairRenderRenderState chair && chair.entityRenderState instanceof EntityChairRenderState e) {
                variant = e.chairInfo.getModelId().toString();
                hitbox = e.hitbox != null;
                gecko = e.geckoUpdateTask;
            } else if (value instanceof GarageKitRenderState kit && kit.entityRenderState != null) {
                if (kit.entityRenderState instanceof EntityMaidRenderState maid) {
                    variant = maid.modelInfo.getModelId().toString();
                    gecko = maid.geckoUpdateTask;
                } else {
                    variant = BuiltInRegistries.ENTITY_TYPE.getKey(kit.entityRenderState.entityType).toString();
                }
            }
        }
    }

    private static final class Measure extends SubmitNodeStorage {
        float scale = Float.NaN;
        float customScale;

        @Override
        public void submitCustomGeometry(PoseStack pose, RenderType type, SubmitNodeCollector.CustomGeometryRenderer renderer) {
            customScale = pose.last().pose().getScale(new Vector3f()).x;
        }

        @Override
        public <S> void submitModel(Model<? super S> model, S state, PoseStack pose, RenderType type, int light,
                                    int overlay, int color, TextureAtlasSprite sprite, int outline,
                                    ModelFeatureRenderer.CrumblingOverlay crumbling) {
            if (state instanceof EntityMaidRenderState || state instanceof EntityChairRenderState) {
                scale = pose.last().pose().getScale(new Vector3f()).x;
            }
        }
    }

    private static void inspect(Minecraft mc, ItemStack stack, int slot) {
        var id = stack.get(DataComponents.ITEM_MODEL);
        var layer = new Layer();
        mc.getItemModelResolver().updateForLiving(layer, stack, ItemDisplayContext.GUI, mc.player);
        if (layer.isEmpty()) throw new AssertionError("Empty layer: " + id);
        var particle = layer.pickParticleMaterial(RandomSource.create(1));
        var measure = new Measure();
        if (!layer.hitbox) {
            layer.submit(new PoseStack(), measure, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
        }
        if (layer.gecko != null) {
            checkGeometry(layer.gecko);
            measure.scale = measure.customScale;
        }
        boolean special = mc.getModelManager().getItemModel(id) instanceof SpecialModelWrapper<?>;
        if (id.toString().equals("touhou_little_maid:garage_kit")) {
            System.out.println("TLM_MODEL kit " + slot + " name=" + stack.getHoverName().getString());
        }
        System.out.println("TLM_MODEL slot " + slot + " " + id + " registered=" + BuiltInRegistries.ITEM.containsKey(id)
                + " special=" + special + " variant=" + layer.variant + " hitbox=" + layer.hitbox + " scale=" + measure.scale
                + " particle=" + (particle == null ? "null" : particle.sprite().contents().name()));
    }

    // The measurement collector does not draw the geometry, so return this probe's borrowed state here.
    private static void checkGeometry(GeckoUpdateTask<? extends GeckoRenderData> task) {
        try (var data = task.getResult()) {
            if (data == null || data.isClosed()) throw new AssertionError("No Gecko render data");
            int[] cubes = {0};
            data.modelState.visitRenderBones(new PoseStack().last(), (bone, pose) -> cubes[0] += bone.cubes().getCubeCount());
            if (cubes[0] == 0) throw new AssertionError("No visible Gecko cubes");
        }
    }

    private static boolean gecko(Minecraft mc, String modelId) {
        var chairs = mc.level.getEntitiesOfClass(EntityChair.class, mc.player.getBoundingBox().inflate(8));
        for (var chair : chairs) {
            if (!modelId.equals(chair.getModelId())) continue;
            // Observe a real level frame. A synthetic tick-time extraction is a mutable preview, not a level tick.
            var gecko = chair.getAnimatableEntity();
            var task = gecko.getLastUpdateTask();
            if (task == null) return false;
            var data = task.getResult();
            if (data == null || !data.ctx.level() || !data.isClosed()) return false;
            var root = gecko.getLoadedGeoModel().flatBoneList().stream()
                    .filter(bone -> bone.getName().equals("Root")).findFirst().orElseThrow();
            var manager = gecko.getAnimationData();
            var controller = manager.getAnimationController("chair.parallel_0");
            System.out.println("TLM_MODEL bones " + root.getPosition().hashCode() + " pos=" + root.getPosition()
                    + " t=" + gecko.getSeekTime() + " anim=" + (controller == null ? "none" : controller.getStateName())
                    + " texture=" + data.texture + " display=" + mc.getWindow().getRefreshRate()
                    + " refresh=" + ClientTickEvent.getRefreshRate() + " limit=" + gecko.getFrameRateLimit());
            return true;
        }
        return false;
    }

    private static boolean placed(Minecraft mc, String[] args) {
        var chairs = mc.level.getEntitiesOfClass(EntityChair.class, mc.player.getBoundingBox().inflate(8));
        if (chairs.size() != 2 || !(mc.level.getBlockEntity(new BlockPos(9, 80, 7)) instanceof BlockEntityGarageKit kit)) {
            return false;
        }
        var chair = chairs.stream().filter(c -> args[1].equals(c.getModelId())).findFirst().orElse(null);
        if (chair == null || !ProfileData.directGetModelId(kit.getExtraData()).equals(args[2])) return false;
        var state = (EntityChairRenderState) mc.getEntityRenderDispatcher().extractEntity(chair, 0);
        return (state.hitbox != null) == Boolean.parseBoolean(args[3]) && state.chairInfo.getModelId().toString().equals(args[1]);
    }

    @Override
    public void tick(Minecraft mc) {
        if (pending == null || mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (mc.gui.overlay() != null || mc.gui.screen() != null || settle-- > 0) return;
        String[] args = pending.split(" ");
        switch (args[0]) {
            case "EMOJI_PACK", "EMOJI_FRAME" -> {
                if (!gif.sample(mc, args)) return;
            }
            case "LEAD", "LEASH" -> {
                if (!LeashProbe.run(mc, args)) return;
            }
            case "MOTION" -> {
                if (!AnimationProbe.sample(mc, args[1], Boolean.parseBoolean(args[2]))) return;
            }
            case "AIM" -> {
                if (!AnimationProbe.aim(mc, args[1])) return;
            }
            case "INSPECT" -> {
                int slot = Integer.parseInt(args[1]);
                var item = mc.player.getInventory().getItem(slot);
                if (item.isEmpty()) return;
                inspect(mc, item, slot);
            }
            case "SELECT" -> mc.player.getInventory().setSelectedSlot(Integer.parseInt(args[1]));
            case "CROUCH" -> mc.options.keyShift.setDown(Boolean.parseBoolean(args[1]));
            case "PLACE" -> {
                BlockPos pos = new BlockPos(Integer.parseInt(args[1]), 79, 7);
                if (mc.level.getBlockState(pos).isAir() || mc.player.getMainHandItem().isEmpty()) return;
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            }
            case "PLACED" -> {
                if (!placed(mc, args)) return;
            }
            case "GECKO" -> {
                if (!gecko(mc, args[1])) return;
            }
            case "STACK" -> {
                var entity = mc.level.getEntity(Integer.parseInt(args[1]));
                if (!(entity instanceof EntityMaid maid) || mc.player.distanceToSqr(maid) > 64) return;
                var bubbles = maid.getChatBubbleManager().getChatBubbleDataCollection();
                if (bubbles.size() != Integer.parseInt(args[2])) return;
                System.out.println("TLM_MODEL stack keys=" + Arrays.toString(bubbles.keySet().toLongArray()));
            }
            case "BUBBLE" -> {
                var entity = mc.level.getEntity(Integer.parseInt(args[1]));
                if (args[2].equals("gone")) {
                    if (entity != null) return;
                } else {
                    if (!(entity instanceof EntityMaid maid) || mc.player.distanceToSqr(maid) > 64) return;
                    var bubbles = maid.getChatBubbleManager().getChatBubbleDataCollection();
                    if (args[2].equals("active") && bubbles.isEmpty()) return;
                    if (args[2].equals("clear") && !bubbles.isEmpty()) return;
                    if (bubbles.size() > 1) throw new AssertionError("Extra bubbles: " + bubbles.size());
                    System.out.println("TLM_MODEL bubble key=" + (bubbles.isEmpty() ? 0 : bubbles.keySet().firstLong())
                            + " type=" + (bubbles.isEmpty() ? "none" : bubbles.getFirst().id()));
                }
            }
            case "RELOAD" -> {
                if (reload == null) reload = mc.reloadResourcePacks();
                if (!reload.isDone()) return;
                reload.join();
                reload = null;
            }
            case "CLEAR" -> mc.gui.toastManager().clear();
            case "SHOT" -> {
                String command = pending;
                pending = null;
                Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                        ignored -> System.out.println("TLM_MODEL done " + command));
                return;
            }
            default -> throw new AssertionError(pending);
        }
        System.out.println("TLM_MODEL done " + pending);
        pending = null;
    }
}
