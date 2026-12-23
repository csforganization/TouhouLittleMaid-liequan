package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.compat.modmenu.ModMenuApiImpl;
import com.terraformersmc.modmenu.ModMenu;
import com.terraformersmc.modmenu.util.NullScreenFactory;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;

/** Separate entrypoint: do not link the full integration suite or the maid menu test. */
public final class ModMenuOnlyProbe implements ClientModInitializer {
    private boolean checked;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.gui.screen() != null) return;
            if (!checked) {
                var loader = FabricLoader.getInstance();
                if (!loader.isModLoaded("modmenu") || loader.isModLoaded("cloth-config") || loader.isModLoaded("jei")
                        || !(new ModMenuApiImpl().getModConfigScreenFactory() instanceof NullScreenFactory)
                        || ModMenu.hasConfigScreen("touhoulittlemaid-liequan")) {
                    throw new AssertionError("Mod Menu must not offer a configuration screen without Cloth Config");
                }
                checked = true;
                System.out.println("TLM_TEST no Cloth fallback");
            }
            if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) mc.stop();
        });
        System.out.println("TLM_TEST ready");
    }
}
