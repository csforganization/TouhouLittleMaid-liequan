package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.init.InitCreativeTabs;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.tooltip.BoardStateTooltip;
import com.sun.jna.Library;
import com.sun.jna.Native;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;
import org.lwjgl.glfw.GLFWNativeX11;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Send real Shift and motion events only to the disposable Xvfb already owned by this game's GLFW window. */
final class BoardPreview {
    private interface X11 extends Library {
        int XSetInputFocus(long display, long window, int revert, long time);
        int XKeysymToKeycode(long display, long key);
        int XWarpPointer(long display, long from, long to, int x, int y, int width, int height, int dx, int dy);
        int XSync(long display, int discard);
    }

    private interface XTest extends Library {
        // X11 may call into this extension when GLFW closes the display, long after the last key event.
        XTest INSTANCE = Native.load("Xtst", XTest.class);

        int XTestFakeKeyEvent(long display, int key, int press, long delay);
    }

    static void hover(Minecraft mc, boolean shift) {
        if (!(mc.gui.screen() instanceof InventoryScreen inventory)) throw new AssertionError("Not in inventory");
        var slot = inventory.getMenu().getSlot(36);
        shift(mc, shift, inventory.width / 2 - 88 + slot.x + 8, inventory.height / 2 - 83 + slot.y + 8);
    }

    static void shift(Minecraft mc, boolean shift, int guiX, int guiY) {
        try {
            Path directory = mc.gameDirectory.toPath().toRealPath();
            Path auth = Path.of(System.getenv("XAUTHORITY")).toRealPath();
            if (!auth.getParent().getParent().equals(directory) || !auth.getParent().getFileName().toString().startsWith("display-")
                    || !System.getenv("DISPLAY").matches(":[0-9]+") || System.getenv("WAYLAND_DISPLAY") != null
                    || !"1".equals(System.getenv("LIBGL_ALWAYS_SOFTWARE"))) throw new AssertionError("Not the private display");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        mc.gui.toastManager().clear();
        var window = mc.getWindow();
        long display = GLFWNativeX11.glfwGetX11Display();
        long target = GLFWNativeX11.glfwGetX11Window(window.handle());
        if (display == 0 || target == 0) throw new AssertionError("Xvfb window not available");
        var x = Native.load("X11", X11.class);
        int key = x.XKeysymToKeycode(display, 0xffe1L); // XK_Shift_L
        x.XSetInputFocus(display, target, 2, 0);
        x.XWarpPointer(display, 0, target, 0, 0, 0, 0,
                guiX * window.getScreenWidth() / window.getGuiScaledWidth(),
                guiY * window.getScreenHeight() / window.getGuiScaledHeight());
        if (key == 0 || XTest.INSTANCE.XTestFakeKeyEvent(display, key, shift ? 1 : 0, 0) == 0) {
            throw new AssertionError("Shift event not delivered");
        }
        x.XSync(display, 0);
    }

    static boolean capture(Minecraft mc, String[] args, String command) {
        if (!(mc.gui.screen() instanceof InventoryScreen inventory) || mc.hasShiftDown() != Boolean.parseBoolean(args[1])) return false;
        var slot = inventory.getMenu().getSlot(36);
        try {
            var hovered = AbstractContainerScreen.class.getDeclaredField("hoveredSlot");
            hovered.setAccessible(true);
            if (hovered.get(inventory) != slot) throw new AssertionError("Did not hover hotbar 0");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        var stack = slot.getItem();
        var text = stack.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL)
                .stream().map(Component::getString).toList();
        boolean picture = stack.getTooltipImage().orElse(null) instanceof BoardStateTooltip;
        if (picture != Boolean.parseBoolean(args[2]) || text.stream().anyMatch(s -> s.contains("touhou_little_maid."))) {
            throw new AssertionError("Bad board tooltip: " + text + " picture=" + picture);
        }
        if (args[3].equals("removed")) {
            var model = stack.get(DataComponents.ITEM_MODEL);
            if (stack.getItem() != InitItems.MONSTER_LIST || !text.contains("妖怪名单（移除）")
                    || !text.contains("自1.1.13版本后移除此物品") || !"touhou_little_maid:monster_list".equals(String.valueOf(model))
                    || mc.getModelManager().getItemModel(model) instanceof MissingItemModel) {
                throw new AssertionError("Bad removed item model or text: " + model + " " + text);
            }
        }
        System.out.println("TLM_TIP " + args[3] + " Shift=" + mc.hasShiftDown() + " picture=" + picture + " " + text);
        screenshot(mc, args[3], command);
        return true;
    }

    static void screenshot(Minecraft mc, String name, String command) {
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                ignored -> System.out.println("TLM_BOARD done " + command));
    }

    static void creative(Minecraft mc) {
        mc.gui.setScreen(new CreativeModeInventoryScreen(mc.player, mc.getConnection().enabledFeatures(), false));
        for (var item : List.of(InitItems.GOMOKU_BOARD_STATE, InitItems.CCHESS_BOARD_STATE, InitItems.WCHESS_BOARD_STATE)) {
            if (InitCreativeTabs.MAIN_TAB.getDisplayItems().stream().noneMatch(s -> s.getItem() == item)) {
                throw new AssertionError("Missing board item " + item);
            }
        }
        var tabs = CreativeModeTabs.allTabs();
        for (var tab : tabs) {
            if (tab.getDisplayItems().stream().anyMatch(s -> s.getItem() == InitItems.MONSTER_LIST)
                    || tab.getSearchTabDisplayItems().stream().anyMatch(s -> s.getItem() == InitItems.MONSTER_LIST)) {
                throw new AssertionError("Removed item in creative tab " + tab);
            }
        }
        System.out.println("TLM_TIP creative tabs=" + tabs.size() + " puzzles=3 removed=0");
    }
}
