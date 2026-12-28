package dev.liequan.smoke;

import com.mojang.blaze3d.vertex.PoseStack;
import com.terraformersmc.modmenu.ModMenu;
import me.shedaniel.clothconfig2.gui.GlobalizedClothConfigScreen;
import me.shedaniel.clothconfig2.gui.entries.BooleanListEntry;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.monster.slime.MagmaCubeModel;
import net.minecraft.client.model.monster.slime.SlimeModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.state.ExperienceOrbRenderState;
import net.minecraft.client.renderer.entity.state.SlimeRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.monster.cubemob.MagmaCube;
import net.minecraft.world.entity.monster.cubemob.Slime;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Quaternionf;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** One real connection, original client model resolver and dispatcher, real Cloth entries. */
public final class VanillaProbe implements ClientModInitializer {
    private static final String[] SHOTS = {"original", "settings", "pack", "reloaded"};
    private static final List<String> LABELS = List.of("替换史莱姆模型", "替换经验球纹理", "替换不死图腾纹理", "替换附魔之瓶纹理");
    private int step, wait = 55;
    private boolean pending;
    private volatile boolean saved;
    private CompletableFuture<Void> reload;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::run);
        System.out.println("TLM_TEST ready");
    }

    private static void check(boolean ok, Object detail) {
        if (!ok) throw new AssertionError(detail);
    }

    private static final class Draw extends SubmitNodeStorage {
        Model<?> body;
        RenderType orb;

        @Override
        public <S> void submitModel(Model<? super S> model, S state, PoseStack pose, RenderType type, int light,
                                    int overlay, int color, TextureAtlasSprite sprite, int outline,
                                    ModelFeatureRenderer.CrumblingOverlay crumbling) {
            if (body == null) body = model;
        }

        @Override
        public void submitCustomGeometry(PoseStack pose, RenderType type, SubmitNodeCollector.CustomGeometryRenderer geometry) {
            check(orb == null, "Double submission");
            orb = type;
        }
    }

    private static void item(Minecraft mc, ItemStack stack, String expected) {
        var model = stack.get(DataComponents.ITEM_MODEL);
        for (var display : List.of(ItemDisplayContext.GUI, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND, ItemDisplayContext.GROUND)) {
            var state = new ItemStackRenderState();
            mc.getItemModelResolver().updateForLiving(state, stack, display, mc.player);
            String sprite = state.pickParticleMaterial(RandomSource.create(1)).sprite().contents().name().toString();
            check(expected.equals(sprite), display + " " + sprite + " expected " + expected);
            check(model.equals(stack.get(DataComponents.ITEM_MODEL)), "Changed component");
        }
    }

    private static void verify(Minecraft mc, boolean pack) {
        String totem = pack ? "minecraft:item/emerald" : "minecraft:item/totem_of_undying";
        String xp = pack ? "minecraft:item/gold_ingot" : "minecraft:item/experience_bottle";
        item(mc, mc.player.getInventory().getItem(1), totem);
        item(mc, mc.player.getInventory().getItem(2), xp);
        var custom = new ItemStack(Items.TOTEM_OF_UNDYING);
        custom.set(DataComponents.ITEM_MODEL, Identifier.withDefaultNamespace("diamond"));
        item(mc, custom, "minecraft:item/diamond");
        var camera = new CameraRenderState();
        camera.orientation = new Quaternionf();
        var dispatcher = mc.getEntityRenderDispatcher();
        int count = 0;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Slime || e instanceof MagmaCube || e instanceof ExperienceOrb)) continue;
            var renderer = dispatcher.getRenderer(e);
            var state = renderer.createRenderState(e, 1);
            var draw = new Draw();
            dispatcher.getRenderer(state).submit(state, new PoseStack(), draw, camera);
            if (state instanceof SlimeRenderState cube) {
                boolean hot = e instanceof MagmaCube;
                check(hot ? draw.body instanceof MagmaCubeModel : draw.body instanceof SlimeModel, draw.body);
                check(cube.size == (hot ? 3 : 2), cube.size);
                if (hot) check(LightCoordsUtil.block(state.lightCoords) == 15, state.lightCoords);
                count |= hot ? 2 : 1;
            } else if (state instanceof ExperienceOrbRenderState orb) {
                var expected = RenderTypes.entityTranslucentCullItemTarget(
                        Identifier.withDefaultNamespace("textures/entity/experience/experience_orb.png"));
                check(draw.orb == expected && orb.icon == ((ExperienceOrb) e).getIcon(), draw.orb);
                count |= orb.icon == 0 ? 4 : 8;
            }
        }
        check(count == 15, "Missing live entities: " + count);
        System.out.println("TLM_VANILLA SlimeModel MagmaCubeModel original orbs " + totem + " " + xp);
    }

    private static void open(Minecraft mc) {
        var screen = (GlobalizedClothConfigScreen) ModMenu.getConfigScreen("touhoulittlemaid-liequan", null);
        mc.gui.setScreen(screen);
        boolean compass = false;
        String old = "config.touhou_little_maid.vanilla";
        for (var group : screen.getCategorizedEntries().entrySet()) {
            String name = group.getKey().getString();
            check(!name.equals("原版设置") && !name.equals(old), name);
            for (var entry : group.getValue()) {
                var label = entry.getFieldName().getString();
                check(!LABELS.contains(label) && !label.startsWith(old + "."), label);
                if (label.equals("启用指南针提示")) {
                    compass = true;
                    check(entry instanceof BooleanListEntry toggle && !toggle.getValue(), "Other value reset");
                }
            }
        }
        check(compass, "Missing render settings");
        System.out.println("TLM_VANILLA removed category and four toggles, unrelated compass setting preserved");
    }

    private void selectPack(Minecraft mc, boolean enable) {
        var repository = mc.getResourcePackRepository();
        repository.reload();
        var ids = new ArrayList<>(repository.getSelectedIds());
        String pack = "file/vanilla-control";
        check(repository.getAvailableIds().contains(pack), repository.getAvailableIds());
        if (enable) ids.add(pack);
        else check(ids.remove(pack), "Control pack not selected");
        repository.setSelected(ids);
        reload = mc.reloadResourcePacks();
    }

    private void run(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gui.overlay() != null) return;
        if (step == SHOTS.length) {
            if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) mc.stop();
            return;
        }
        if (!mc.player.getInventory().getItem(2).is(Items.EXPERIENCE_BOTTLE)) return;
        if (step == 0 && wait == 10) mc.gui.toastManager().clear();
        if (wait-- > 0) return;
        if (reload != null) {
            if (!reload.isDone()) return;
            reload.join();
            reload = null;
        }
        if (!pending) {
            if (step != 1) verify(mc, step == 2);
            pending = true;
            Screenshot.grab(mc.gameDirectory, SHOTS[step] + ".png", mc.gameRenderer.mainRenderTarget(), 1, s -> saved = true);
        }
        if (!saved) return;
        pending = saved = false;
        System.out.println("TLM_VANILLA captured " + SHOTS[step]);
        switch (step++) {
            case 0 -> open(mc);
            case 1 -> {
                ((GlobalizedClothConfigScreen) mc.gui.screen()).saveAll(true);
                check(mc.gui.screen() == null, "Did not leave Cloth");
                selectPack(mc, true);
            }
            case 2 -> selectPack(mc, false);
            case 3 -> {
                open(mc);
                mc.gui.setScreen(null);
                System.out.println("TLM_TEST vanilla verified");
            }
        }
        wait = 16;
    }
}
