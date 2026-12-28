package com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityStatue;
import com.github.tartaricacid.touhoulittlemaid.client.model.bedrock.SimpleBedrockModel;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.GarageKitRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.StatueRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.state.GarageKitRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.item.GarageKitItemRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Unit;
import org.joml.Matrix4f;
import org.joml.Vector3fc;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.InternalBedrockModelRegistry.STATUE_BASE;

/** Pure JVM regression. Use the real model parser, renderers, pose stack and submit queues, without a GPU. */
public final class CheckGarageKit {
    private static final int LIGHT = 0x9000b0;
    private static final int OVERLAY = 0x40002;

    private static void reload(boolean missing, boolean checkPublication) {
        reload(missing, checkPublication, null, null);
    }

    private static void reload(boolean missing, boolean checkPublication, CountDownLatch reading, CountDownLatch resume) {
        var manager = InternalBedrockModelManager.INSTANCE;
        var set = manager.getModelSet();
        var previous = set.getModels();
        int[] reads = {0};
        var resources = (ResourceManager) Proxy.newProxyInstance(CheckGarageKit.class.getClassLoader(),
                new Class<?>[]{ResourceManager.class}, (proxy, method, args) -> {
                    assert method.getName().equals("getResource");
                    if (++reads[0] == 2 && reading != null) {
                        reading.countDown();
                        if (!resume.await(10, TimeUnit.SECONDS)) {
                            throw new AssertionError("Reader never released reload worker");
                        }
                    }
                    Identifier id = (Identifier) args[0];
                    if (checkPublication && id.getPath().startsWith("models/bedrock/block/")) {
                        assert set.getModels() == previous : "partially prepared models published";
                    }
                    if (missing && id.getPath().endsWith("/statue_base.json")) {
                        return Optional.empty();
                    }
                    String path = "/assets/" + id.getNamespace() + "/" + id.getPath();
                    assert CheckGarageKit.class.getResource(path) != null : path;
                    return Optional.of(new Resource(null, () -> CheckGarageKit.class.getResourceAsStream(path)));
                });
        set.prepare(resources, null);
        set.apply(null, resources, null);
        assert set.getModels().size() == InternalBedrockModelRegistry.MODELS.size() - (missing ? 1 : 0);
        if (reading != null) {
            var entities = manager.getEntityModelSet();
            entities.prepare(resources, null);
            entities.apply(null, resources, null);
            assert entities.getModels().keySet().equals(InternalBedrockModelRegistry.ENTITY_MODELS.keySet());
            System.out.println("PASS registered models, blocks=" + set.getModels().size() + ", entities=" + entities.getModels().size());
        }
    }

    private static void reloadDuringAtlas(GarageKitItemRenderer kit, SimpleBedrockModel<?> expected) throws Exception {
        var reading = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var loading = worker.submit(() -> reload(false, true, reading, resume));
            try {
                assert reading.await(10, TimeUnit.SECONDS);
                for (int i = 0; i < 128; i++) {
                    var renderer = (i & 1) == 0 ? new GarageKitItemRenderer() : kit;
                    var submitted = item(renderer, null);
                    assert submitted.size() == 1;
                    assert ((ModelFeatureRenderer.Submit<?>) submitted.getFirst()).model() == expected;
                }
            } finally {
                resume.countDown();
            }
            loading.get(10, TimeUnit.SECONDS);
        }
        System.out.println("PASS 128 submissions during background reload on new and reused renderers");
    }

    private static List<SubmitNode> collect(Consumer<SubmitNodeStorage> action) {
        var storage = new SubmitNodeStorage();
        action.accept(storage);
        List<SubmitNode> nodes = new ArrayList<>();
        storage.drainPhases(phase -> phase.sortInto((node, sorted) -> nodes.add(node)));
        return nodes;
    }

    private static List<SubmitNode> item(GarageKitItemRenderer kit, GarageKitRenderState state) {
        var poses = new PoseStack();
        var nodes = collect(storage -> kit.submit(state, poses, storage, LIGHT, OVERLAY, false, 0));
        assert poses.isEmpty() && poses.last().pose().equals(new Matrix4f());
        poses.translate(41, 52, 63);
        return nodes;
    }

    private static <S> void draw(ModelFeatureRenderer.Submit<S> node, VertexConsumer output) {
        assert node.state() == Unit.INSTANCE && node.tintedColor() == -1;
        PoseStack poses = new PoseStack();
        poses.last().set(node.pose());
        node.model().setupAnim(node.state());
        node.model().renderToBuffer(poses, output, node.lightCoords(), node.overlayCoords(), node.tintedColor());
        assert poses.isEmpty();
    }

    private static String vertices(SubmitNode submitted) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        int[] count = {0};
        var output = (VertexConsumer) Proxy.newProxyInstance(CheckGarageKit.class.getClassLoader(),
                new Class<?>[]{VertexConsumer.class}, (proxy, method, args) -> {
                    if (method.getName().equals("addVertex")) {
                        count[0]++;
                    }
                    digest.update((method.getName() + Arrays.toString(args)).getBytes(StandardCharsets.UTF_8));
                    return proxy;
                });
        if (submitted instanceof CustomFeatureRenderer.Submit legacy) {
            legacy.customGeometryRenderer().render(legacy.pose(), output);
        } else {
            draw((ModelFeatureRenderer.Submit<?>) submitted, output);
        }
        assert count[0] > 0;
        return count[0] + " " + HexFormat.of().formatHex(digest.digest());
    }

    private static void reproduce(GarageKitItemRenderer kit, GarageKitRenderState state) throws Exception {
        var delayed = item(kit, state).getFirst();
        reload(false, false);
        try {
            vertices(delayed);
            throw new AssertionError("Expected the old atlas callback to fail");
        } catch (NullPointerException expected) {
            assert expected.getStackTrace()[0].getClassName().equals(GarageKitItemRenderer.class.getName());
            assert expected.getStackTrace()[0].getMethodName().startsWith("lambda$submit");
            System.out.println("Reproduced original failure at " + expected.getStackTrace()[0]);
        }
        try {
            kit.getExtents(point -> {});
            throw new AssertionError("Expected the stale GUI model to fail");
        } catch (NullPointerException expected) {
            assert expected.getStackTrace()[0].getMethodName().equals("getExtents");
        }
        System.out.println("VERTICES " + vertices(item(new GarageKitItemRenderer(), state).getFirst()));
    }

    private static void placed(GarageKitRenderer kit, StatueRenderer statue, SimpleBedrockModel<?> expected) {
        var poses = new PoseStack();
        var state = kit.createRenderState();
        state.lightCoords = LIGHT;
        var nodes = collect(s -> kit.submit(state, poses, s, null));
        assert nodes.size() == (expected == null ? 0 : 1);
        if (expected != null) {
            var base = (ModelFeatureRenderer.Submit<?>) nodes.getFirst();
            assert base.model() == expected && base.lightCoords() == LIGHT;
            assert base.pose().pose().m30() == 0.5f && base.pose().pose().m31() == 0.75f;
        }
        var body = statue.createRenderState();
        assert collect(s -> statue.submit(body, poses, s, null)).isEmpty();
        body.isCoreBlock = true;
        body.breakProgress = new ModelFeatureRenderer.CrumblingOverlay(2, poses.last().copy());
        for (var size : BlockEntityStatue.Size.values()) {
            body.statueSize = size;
            body.size = size.getScale();
            for (var facing : Direction.Plane.HORIZONTAL) {
                body.facing = facing;
                var layers = collect(s -> statue.submit(body, poses, s, null));
                assert layers.size() == (expected == null ? 0 : 2);
                float shift = (body.size - 1) / 2;
                float offset = Math.max(shift, 0);
                float x = 0.5f + ((facing == Direction.EAST || facing == Direction.NORTH) ? -offset : offset);
                float z = 0.5f + ((facing == Direction.EAST || facing == Direction.SOUTH) ? -offset : offset);
                for (var layer : layers) {
                    var model = (ModelFeatureRenderer.Submit<?>) layer;
                    assert model.model() == expected;
                    var pose = model.pose().pose();
                    assert Math.abs(pose.m30() - x) < 1E-5 && Math.abs(pose.m32() - z) < 1E-5;
                    assert Math.abs(pose.m31() - body.size * 1.5f) < 1E-5;
                }
                assert poses.isEmpty() && poses.last().pose().equals(new Matrix4f());
            }
        }
    }

    private static List<Vector3fc> extents(GarageKitItemRenderer kit) {
        var points = new ArrayList<Vector3fc>();
        kit.getExtents(points::add);
        assert !points.isEmpty() && points.stream().allMatch(Vector3fc::isFinite);
        return points;
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        boolean before = args[0].equals("before");
        var unbaked = new GarageKitItemRenderer.Unbaked();
        if (!before) {
            var early = unbaked.bake(null);
            assert extents(early).size() == 8 && item(early, null).isEmpty();
        }
        var manager = InternalBedrockModelManager.create();
        InternalBedrockModelManager.INSTANCE = manager;
        var kit = unbaked.bake(null);
        var state = new GarageKitRenderState();
        if (before) {
            reproduce(kit, state);
            return;
        }

        var context = new BlockEntityRendererProvider.Context(null, null, null, null, null, null, null, null);
        var block = new GarageKitRenderer(context);
        var statue = new StatueRenderer(context);
        assert item(kit, state).isEmpty();
        var fallback = extents(kit);
        placed(block, statue, null);
        reload(false, true);
        var first = manager.getModel(STATUE_BASE);
        assert first != null;
        var bounds = extents(kit);
        assert fallback.size() == 8 && bounds.size() > fallback.size();
        for (Vector3fc point : bounds) {
            for (int axis = 0; axis < 3; axis++) {
                int index = axis;
                assert fallback.stream().anyMatch(p -> p.get(index) <= point.get(index) + 1E-5);
                assert fallback.stream().anyMatch(p -> p.get(index) >= point.get(index) - 1E-5);
            }
        }
        System.out.println("PASS pre-registration, empty table and cached bounds cover " + bounds.size() + " model points");
        placed(block, statue, first);
        var queued = item(kit, state);
        assert queued.size() == 1;
        var delayed = (ModelFeatureRenderer.Submit<?>) queued.getFirst();
        assert delayed.model() == first && delayed.lightCoords() == LIGHT && delayed.overlayCoords() == OVERLAY;
        String original = vertices(delayed);
        System.out.println("VERTICES " + original);

        reloadDuringAtlas(kit, first);
        var second = manager.getModel(STATUE_BASE);
        assert second != null && first != second;
        assert ((ModelFeatureRenderer.Submit<?>) item(kit, null).getFirst()).model() == second;
        assert delayed.model() == first && vertices(delayed).equals(original);
        placed(block, statue, second);
        System.out.println("PASS reload publication, retained queued model, 4 statue sizes, 4 facings, breaking overlays");

        System.out.println("Intentionally omit statue_base.json for one reload");
        reload(true, true);
        assert item(kit, state).isEmpty() && extents(kit).equals(fallback);
        placed(block, statue, null);
        assert vertices(delayed).equals(original);
        reload(false, true);
        placed(block, statue, manager.getModel(STATUE_BASE));
        assert vertices(item(kit, state).getFirst()).equals(original);
        System.out.println("PASS missing model skipped and recovered on the same three renderers");
    }
}
