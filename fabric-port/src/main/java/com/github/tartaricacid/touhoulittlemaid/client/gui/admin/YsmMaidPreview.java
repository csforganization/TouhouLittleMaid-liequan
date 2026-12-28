package com.github.tartaricacid.touhoulittlemaid.client.gui.admin;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage.YsmLook;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerSkin;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

/** 借用 OpenYSM 原生 OP 预览，目录和上传包都由 YSM 管理。缩略图只查看本地已加载资源。 */
final class YsmMaidPreview {
    private static boolean warned;
    private static final Api API = connect();
    private final UUID id;
    private final YsmLook look;
    private final boolean expanded;
    private final AbstractWidget widget;
    private long request;
    private int age;
    private boolean failed;

    private YsmMaidPreview(UUID id, YsmLook look, boolean expanded) throws ReflectiveOperationException {
        this.id = id;
        this.look = look;
        this.expanded = expanded;
        widget = (AbstractWidget) API.create.newInstance();
        widget.visible = false;
    }

    static YsmMaidPreview create(UUID id, YsmLook look, boolean expanded) {
        if (API == null || look.awaitingRevival() || !expanded && !look.published()) return null;
        try {
            return new YsmMaidPreview(id, look, expanded);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return null;
        }
    }

    static String display(String model) {
        if (API != null) {
            try {
                model = (String) API.display.invoke(null, model);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                warn(failure);
            }
        }
        return model.replace('§', ' ');
    }

    AbstractWidget position(int x, int y, int width, int height) {
        widget.setRectangle(width, height, x, y);
        return widget;
    }

    boolean matches(UUID subject, YsmLook selected, boolean large) {
        return id.equals(subject) && look.equals(selected) && large == expanded;
    }

    boolean ready() {
        return widget.visible && widget.active;
    }

    void tick() {
        if (failed || age++ % 5 != 0) return;
        try {
            if (expanded && age > 600 && !ready()) {
                unavailable();
                return;
            }
            if (!expanded && look.uploaded()) {
                var level = Minecraft.getInstance().level;
                if (level == null || !(level.getEntity(id) instanceof EntityMaid maid)
                        || !look.model().equals(API.currentModel.invoke(null, maid))) {
                    hide();
                    return;
                }
                var visible = API.peek.invoke(null, maid);
                if (visible == null || !((String) API.modelId.invoke(visible)).startsWith("showcase:")
                        || !look.texture().isEmpty() && !look.texture().equals(API.texture.invoke(visible))) {
                    hide();
                    return;
                }
                show((String) API.modelId.invoke(visible), API.assembly.invoke(visible));
            } else if (!look.uploaded()) {
                String key = look.model();
                if (!(boolean) API.directoryKey.invoke(null, key) || (boolean) API.local.invoke(null, key)) {
                    unavailable();
                    return;
                }
                Object model = expanded ? ((Optional<?>) API.directory.invoke(null, key)).orElse(null)
                        : API.loaded.invoke(null, key);
                show(key, model);
            } else {
                inspect();
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            close();
        }
    }

    private void inspect() throws ReflectiveOperationException {
        if (request == 0) {
            request = (long) API.inspect.invoke(null, id, look.revision());
            if (request == 0) unavailable();
            return;
        }
        Object reply = API.inspection.invoke(null);
        if (reply == null || (long) API.requestId.invoke(reply) != request) {
            if (ready() || age > 200) unavailable();
            return;
        }
        Object current = API.look.invoke(reply);
        if (current == null || !id.equals(API.owner.invoke(current))
                || (long) API.revision.invoke(current) != look.revision()
                || !look.texture().equals(API.savedTexture.invoke(current))) {
            unavailable();
            return;
        }
        String hash = (String) API.hash.invoke(current);
        if (hash.isEmpty()) {
            unavailable();
            return;
        }
        show("showcase:" + hash, API.inspected.invoke(null));
    }

    private void show(String key, Object model) throws ReflectiveOperationException {
        if (model == null) {
            hide();
            return;
        }
        Object bundle = API.bundle.invoke(model);
        if (bundle == null) {
            hide();
            return;
        }
        Map<?, ?> textures = (Map<?, ?>) API.textures.invoke(bundle);
        String texture = look.texture().isEmpty() ? (String) API.defaultTexture.invoke(bundle) : look.texture();
        if (!textures.containsKey(texture)) {
            unavailable();
            return;
        }
        API.avatar.invoke(widget, DefaultPlayerSkin.get(id), key, texture, model, Map.of(), Component.empty());
        widget.visible = expanded || widget.active;
    }

    private void hide() throws ReflectiveOperationException {
        if (widget.visible) API.clear.invoke(widget);
        widget.visible = false;
    }

    private void unavailable() throws ReflectiveOperationException {
        close();
        if (expanded) {
            API.message.invoke(widget, text("ysm.unavailable"));
            widget.visible = true;
        }
    }

    void close() {
        failed = true;
        widget.visible = false;
        try {
            API.clear.invoke(widget);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
        }
        if (request != 0) {
            try {
                API.stop.invoke(null, request);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                warn(failure);
            }
            request = 0;
        }
    }

    private static Api connect() {
        if (!FabricLoader.getInstance().isModLoaded("openysm_showcase_client")) return null;
        try {
            return new Api();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            warn(failure);
            return null;
        }
    }

    private static void warn(Throwable failure) {
        if (!warned) {
            warned = true;
            TouhouLittleMaid.LOGGER.warn("OpenYSM maid preview unavailable ({})", failure.getClass().getSimpleName());
        }
    }

    private static final class Api {
        private final Class<?> preview = type("client.gui.AdminLookPreview");
        private final Class<?> client = type("publication.client.ShowcaseClient");
        private final Class<?> inspectionType = type("publication.LookProtocol$Inspection");
        private final Class<?> appearance = type("publication.LookProtocol$Appearance");
        private final Class<?> manager = type("client.ClientModelManager");
        private final Class<?> catalog = type("client.ClientModelCatalog");
        private final Class<?> maids = type("publication.client.ShowcaseMaidClient");
        private final Class<?> visible = type("publication.client.ShowcaseMaidClient$RenderLook");
        private final Class<?> model = type("client.model.ModelAssembly");
        private final Constructor<?> create = preview.getDeclaredConstructor();
        private final Method avatar = preview.getDeclaredMethod("showAvatar", PlayerSkin.class, String.class,
                String.class, model, Map.class, Component.class);
        private final Method message = preview.getDeclaredMethod("showMessage", Component.class);
        private final Method clear = preview.getDeclaredMethod("clear");
        private final Method display = catalog.getMethod("displayPath", String.class);
        private final Method directoryKey = catalog.getMethod("isDirectoryKey", String.class);
        private final Method local = manager.getMethod("hasLocalShowcaseSource", String.class);
        private final Method directory = manager.getMethod("getAppearanceModelContext", String.class);
        private final Method loaded = manager.getMethod("peekLoadedModel", String.class);
        private final Method currentModel = maids.getMethod("currentModel", LivingEntity.class);
        private final Method peek = maids.getMethod("peekLook", LivingEntity.class);
        private final Method assembly = visible.getMethod("assembly");
        private final Method modelId = visible.getMethod("model");
        private final Method texture = visible.getMethod("texture");
        private final Method inspect = client.getMethod("inspect", UUID.class, long.class);
        private final Method inspection = client.getMethod("inspection");
        private final Method inspected = client.getMethod("inspectionAssembly");
        private final Method stop = client.getMethod("stopInspection", long.class);
        private final Method requestId = inspectionType.getMethod("requestId");
        private final Method look = inspectionType.getMethod("look");
        private final Method owner = appearance.getMethod("player");
        private final Method revision = appearance.getMethod("revision");
        private final Method savedTexture = appearance.getMethod("texture");
        private final Method hash = appearance.getMethod("sha256");
        private final Method bundle = model.getMethod("getAnimationBundle");
        private final Method textures = bundle.getReturnType().getMethod("getTextures");
        private final Method defaultTexture = bundle.getReturnType().getMethod("getDefaultTextureName");

        Api() throws ReflectiveOperationException {
            create.setAccessible(true);
            avatar.setAccessible(true);
            message.setAccessible(true);
            clear.setAccessible(true);
        }

        private static Class<?> type(String suffix) throws ClassNotFoundException {
            return Class.forName("org.openysm.showcase." + suffix, false, YsmMaidPreview.class.getClassLoader());
        }
    }
}
