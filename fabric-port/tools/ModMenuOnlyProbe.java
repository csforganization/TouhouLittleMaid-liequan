package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.compat.modmenu.ModMenuApiImpl;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.GlobalSettings;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MaidConfig;
import com.terraformersmc.modmenu.ModMenu;
import com.terraformersmc.modmenu.util.NullScreenFactory;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Separate entrypoint: do not link the full integration suite or the maid menu test. */
public final class ModMenuOnlyProbe implements ClientModInitializer {
    private boolean checked;

    private static void collect(ContainerEventHandler root, List<AbstractWidget> controls) {
        for (var child : root.children()) {
            if (child instanceof ContainerEventHandler nested) collect(nested, controls);
            else if (child instanceof AbstractWidget widget) controls.add(widget);
        }
    }

    private static List<AbstractWidget> controls(Minecraft mc) {
        var widgets = new ArrayList<AbstractWidget>();
        collect(mc.gui.screen(), widgets);
        System.out.println("TLM_FALLBACK controls " + widgets.stream().map(w -> w.getMessage().getString()).toList());
        return widgets;
    }

    private static List<Button> sections(Minecraft mc) {
        return controls(mc).stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().getContents() instanceof TranslatableContents name
                        && name.getKey().equals("neoforge.configuration.uitext.section")).toList();
    }

    private static void checkGlobalSettings(Minecraft mc) {
        MaidConfig.MAID_WORK_RANGE.set(28);
        MaidConfig.GLOBAL_MAID_SOUND_FREQUENCY.set(50);
        mc.gui.setScreen(GlobalSettings.fallback(null));
        var files = sections(mc);
        if (files.size() != 2 || files.stream().filter(b -> b.active).count() != 1) {
            throw new AssertionError("Expected only local COMMON file to be editable online: " + files);
        }
        files.stream().filter(b -> b.active).findFirst().orElseThrow().onPress(new MouseButtonInfo(0, 0));
        var labels = controls(mc);
        var groups = sections(mc);
        if (groups.size() != 4) throw new AssertionError("Expected only maid, render, misc and local AI settings");
        var name = Component.translatable("config.touhou_little_maid.maid").getString();
        groups.stream().filter(b -> labels.get(labels.indexOf(b) - 1).getMessage().getString().startsWith(name))
                .findFirst().orElseThrow().onPress(new MouseButtonInfo(0, 0));
        var names = controls(mc).stream().map(w -> w.getMessage().getString()).toList();
        String prefix = "config.touhou_little_maid.maid.";
        for (String key : List.of("global_maid_sound_frequency", "global_maid_show_chat_bubble", "maid_work_range",
                "maid_gomoku_owner_limit", "owner_max_maid_num")) {
            String title = Component.translatable(prefix + key).getString();
            if (names.stream().anyMatch(n -> n.contains(title)) != key.startsWith("global_")) {
                throw new AssertionError("Wrong visibility for " + key);
            }
        }
        controls(mc).stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().equals(ConfigurationScreen.RESET)).findFirst().orElseThrow()
                .onPress(new MouseButtonInfo(0, 0));
        if (MaidConfig.MAID_WORK_RANGE.get() != 28 || MaidConfig.GLOBAL_MAID_SOUND_FREQUENCY.get() != 100) {
            throw new AssertionError("Reset changed hidden server rules or skipped personal settings");
        }
        mc.gui.setScreen(null);
    }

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
                checkGlobalSettings(mc);
                checked = true;
                System.out.println("TLM_TEST no Cloth fallback");
            }
            if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) mc.stop();
        });
        System.out.println("TLM_TEST ready");
    }
}
