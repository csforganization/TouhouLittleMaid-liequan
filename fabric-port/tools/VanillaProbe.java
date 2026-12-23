package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.InternalBedrockModelRegistry;
import com.mojang.blaze3d.vertex.PoseStack;
import com.terraformersmc.modmenu.ModMenu;
import me.shedaniel.clothconfig2.gui.GlobalizedClothConfigScreen;
import me.shedaniel.clothconfig2.gui.entries.BooleanListEntry;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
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
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** One real connection, original client model resolver and dispatcher, real Cloth entries. */
public final class VanillaProbe implements ClientModInitializer {
    private static final String[] SHOTS = {"on", "settings", "off", "mixed", "reloaded", "inverse", "reset"};
    private static final String[] LABELS = {"替换史莱姆模型", "替换经验球纹理", "替换不死图腾纹理", "替换附魔之瓶纹理"};
    private int step, wait = 55;
    private boolean pending;
    private volatile boolean saved;
    private CompletableFuture<Void> reload;
    private Object originalModel;
    private List<BooleanListEntry> toggles;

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

    private static void verify(Minecraft mc, String mask) {
        boolean bodies = mask.charAt(0) == '1', points = mask.charAt(1) == '1';
        boolean life = mask.charAt(2) == '1', bottle = mask.charAt(3) == '1';
        String totem = life ? "touhou_little_maid:item/life_point" : "minecraft:item/totem_of_undying";
        String xp = bottle ? "touhou_little_maid:item/point_item" : "minecraft:item/experience_bottle";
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
                var id = hot ? InternalBedrockModelRegistry.MARISA_YUKKURI : InternalBedrockModelRegistry.REIMU_YUKKURI;
                check(draw.body != null && (bodies ? draw.body == InternalBedrockModelRegistry.getEntityModel(id)
                        : hot ? draw.body instanceof MagmaCubeModel : draw.body instanceof SlimeModel), draw.body);
                check(cube.size == (hot ? 3 : 2), cube.size);
                if (hot) check(LightCoordsUtil.block(state.lightCoords) == 15, state.lightCoords);
                count |= hot ? 2 : 1;
            } else if (state instanceof ExperienceOrbRenderState orb) {
                var expected = points ? RenderTypes.entityCutout(Identifier.parse("touhou_little_maid:textures/entity/point_item.png"))
                        : RenderTypes.entityTranslucentCullItemTarget(Identifier.withDefaultNamespace("textures/entity/experience/experience_orb.png"));
                check(draw.orb == expected && orb.icon == ((ExperienceOrb) e).getIcon(), draw.orb);
                count |= orb.icon == 0 ? 4 : 8;
            }
        }
        check(count == 15, "Missing live entities: " + count);
        System.out.println("TLM_VANILLA mask=" + mask + " bodies=" + bodies + " points=" + points + " " + totem + " " + xp);
    }

    private void open(Minecraft mc, String expected) {
        var screen = (GlobalizedClothConfigScreen) ModMenu.getConfigScreen("touhoulittlemaid-liequan", null);
        mc.gui.setScreen(screen);
        var group = screen.getCategorizedEntries().entrySet().stream()
                .filter(e -> e.getKey().getString().equals("原版设置")).findFirst().orElseThrow();
        toggles = group.getValue().stream().map(BooleanListEntry.class::cast).toList();
        check(toggles.size() == 4, toggles.size());
        for (int i = 0; i < 4; i++) {
            var toggle = toggles.get(i);
            check(toggle.getFieldName().getString().equals(LABELS[i]) && toggle.getDefaultValue().orElseThrow()
                    && toggle.getValue() == (expected.charAt(i) == '1') && !toggle.isRequiresRestart(), toggle.getFieldName());
        }
    }

    private void position(GlobalizedClothConfigScreen screen) {
        // Cloth doesn't populate visibleChildren until the first extraction pass.
        int y = 0;
        for (var entry : screen.listWidget.visibleChildren()) {
            if (toggles.getFirst().equals(entry)) {
                screen.listWidget.scrollTo(y - 103, false);
                return;
            }
            y += entry.getItemHeight();
        }
        throw new AssertionError("Missing vanilla settings in rendered list");
    }

    private void checkBounds(GlobalizedClothConfigScreen screen) {
        int bottom = 60;
        for (var entry : toggles) {
            var button = (Button) entry.children().getFirst();
            check(button.getY() >= bottom && button.active && button.visible, entry.getFieldName() + " y=" + button.getY());
            bottom = button.getY() + button.getHeight();
        }
        check(bottom < screen.height - 30, "Clipped settings: " + bottom);
        System.out.println("TLM_VANILLA four visible toggles, bottom=" + bottom);
    }

    private void save(Minecraft mc, String mask, boolean reset) {
        for (int i = 0; i < 4; i++) {
            var entry = toggles.get(i);
            boolean target = mask.charAt(i) == '1';
            if (entry.getValue() != target) {
                ((Button) entry.children().get(reset ? 1 : 0)).onPress(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
                check(entry.getValue() == target, entry.getFieldName());
            }
        }
        ((GlobalizedClothConfigScreen) mc.gui.screen()).saveAll(true);
        check(mc.gui.screen() == null, "Did not leave Cloth");
    }

    private void run(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gui.overlay() != null) return;
        if (step == SHOTS.length) {
            if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) mc.stop();
            return;
        }
        if (!mc.player.getInventory().getItem(2).is(Items.EXPERIENCE_BOTTLE)) return;
        if (step == 1 && wait == 10) position((GlobalizedClothConfigScreen) mc.gui.screen());
        if (step == 0 && wait == 10) mc.gui.toastManager().clear();
        if (wait-- > 0) return;
        if (reload != null) {
            if (!reload.isDone()) return;
            reload.join();
            reload = null;
            check(originalModel != InternalBedrockModelRegistry.getEntityModel(InternalBedrockModelRegistry.REIMU_YUKKURI), "Stale model");
        }
        if (!pending) {
            if (step == 1) checkBounds((GlobalizedClothConfigScreen) mc.gui.screen());
            else verify(mc, switch (step) {
                case 0, 6 -> "1111";
                case 2 -> "0000";
                case 3, 4 -> "1010";
                default -> "0101";
            });
            pending = true;
            Screenshot.grab(mc.gameDirectory, SHOTS[step] + ".png", mc.gameRenderer.mainRenderTarget(), 1, s -> saved = true);
        }
        if (!saved) return;
        pending = saved = false;
        System.out.println("TLM_VANILLA captured " + SHOTS[step]);
        switch (step++) {
            case 0 -> open(mc, "1111");
            case 1 -> save(mc, "0000", false);
            case 2 -> { open(mc, "0000"); save(mc, "1010", false); }
            case 3 -> {
                originalModel = InternalBedrockModelRegistry.getEntityModel(InternalBedrockModelRegistry.REIMU_YUKKURI);
                reload = mc.reloadResourcePacks();
            }
            case 4 -> { open(mc, "1010"); save(mc, "0101", false); }
            case 5 -> { open(mc, "0101"); save(mc, "1111", true); }
            case 6 -> {
                open(mc, "1111");
                mc.gui.setScreen(null);
                System.out.println("TLM_TEST vanilla verified");
            }
        }
        wait = 16;
    }
}
