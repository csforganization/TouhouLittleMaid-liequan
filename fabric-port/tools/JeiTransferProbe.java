package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.gui.item.WirelessIOContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.BaubleButton;
import com.github.tartaricacid.touhoulittlemaid.compat.jei.category.AltarRecipeCategory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitRecipes;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.CraftingTableBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.common.Internal;
import mezz.jei.common.gui.JeiTooltip;
import mezz.jei.gui.recipes.IRecipeLayoutWithButtons;
import mezz.jei.gui.recipes.RecipeTransferButtonController;
import mezz.jei.gui.recipes.RecipesGui;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import org.lwjgl.glfw.GLFW;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;

/** Installed only in an isolated client with the supplied JEI. No direct inventory changes. */
public final class JeiTransferProbe implements ClientModInitializer {
    private final ConcurrentLinkedQueue<String> commands = new ConcurrentLinkedQueue<>();
    private int settle;
    private int pendingTicks;
    private boolean visiting;
    private boolean capturing;
    private volatile boolean saved;
    private IRecipeManager beforeReload;

    @Override
    public void onInitializeClient() {
        Thread.startVirtualThread(() -> {
            try (var reader = new BufferedReader(new InputStreamReader(System.in))) {
                for (String line; (line = reader.readLine()) != null; ) commands.add(line);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        System.out.println("TLM_TEST ready");
    }

    private static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static String describe(IJeiRuntime runtime, AbstractContainerScreen<?> screen) {
        var manager = runtime.getRecipeTransferManager();
        var recipes = runtime.getRecipeManager();
        var helper = runtime.getScreenHelper();
        var menu = screen.getMenu();
        return menu.getClass().getSimpleName() + " slots=" + menu.slots.size()
                + " arrows=" + helper.getGuiClickableArea(screen, 218, 127).count()
                + "/" + helper.getGuiClickableArea(screen, 195, 128).count()
                + " craft=" + manager.getRecipeTransferHandler(menu, recipes.getRecipeCategory(RecipeTypes.CRAFTING)).isPresent()
                + " smelt=" + manager.getRecipeTransferHandler(menu, recipes.getRecipeCategory(RecipeTypes.SMELTING)).isPresent()
                + " fuel=" + manager.getRecipeTransferHandler(menu, recipes.getRecipeCategory(RecipeTypes.SMELTING_FUEL)).isPresent();
    }

    // Registration alone doesn't imply that clicking an arrow can open any recipe category.
    private static String catalog(IJeiRuntime runtime) {
        var map = Internal.getClientSyncedRecipes();
        var rm = runtime.getRecipeManager();
        var tabs = rm.createRecipeCategoryLookup()
                .limitTypes(List.of(RecipeTypes.CRAFTING, RecipeTypes.SMELTING, RecipeTypes.SMELTING_FUEL))
                .get().map(category -> category.getRecipeType()).toList();
        return "server=" + Internal.getServerConnection().isJeiOnServer()
                + " synced=" + Internal.hasClientSyncedRecipes() + " fallback=" + Internal.hasClientFallbackRecipes()
                + " total=" + map.values().size() + " altar=" + map.byType(InitRecipes.ALTAR_RECIPE).size()
                + "/" + rm.createRecipeLookup(AltarRecipeCategory.TYPE).get().count()
                + " craft=" + rm.createRecipeLookup(RecipeTypes.CRAFTING).get().count()
                + " smelt=" + rm.createRecipeLookup(RecipeTypes.SMELTING).get().count()
                + " fuel=" + rm.createRecipeLookup(RecipeTypes.SMELTING_FUEL).get().count()
                + " fuelOnly=" + tabs.equals(List.of(RecipeTypes.SMELTING_FUEL));
    }

    // Change only JEI visibility, not the server's recipe set, the screen or its transfer handlers.
    private static void setVisible(IRecipeManager manager, String tab, boolean visible) {
        IRecipeType<?> type = switch (tab) {
            case "craft" -> RecipeTypes.CRAFTING;
            case "smelt" -> RecipeTypes.SMELTING;
            case "fuel" -> RecipeTypes.SMELTING_FUEL;
            default -> throw new AssertionError(tab);
        };
        if (manager.createRecipeCategoryLookup().limitTypes(List.of(type)).get().findAny().isPresent() == visible) {
            throw new AssertionError("No visibility change for " + tab);
        }
        if (visible) manager.unhideRecipeCategory(type);
        else manager.hideRecipeCategory(type);
        if (manager.createRecipeCategoryLookup().limitTypes(List.of(type)).get().findAny().isPresent() != visible) {
            throw new AssertionError("Failed to change visibility of " + tab);
        }
    }

    // Go through the window's own input handlers: Screen.mouseClicked alone bypasses JEI's Fabric hooks.
    private static void mouse(Minecraft mc, int x, int y, boolean click) {
        var window = mc.getWindow();
        try {
            var move = MouseHandler.class.getDeclaredMethod("onMove", long.class, double.class, double.class);
            move.setAccessible(true);
            move.invoke(mc.mouseHandler, window.handle(), x * (double) window.getScreenWidth() / window.getGuiScaledWidth(),
                    y * (double) window.getScreenHeight() / window.getGuiScaledHeight());
            if (click) {
                if (mc.gui.overlay() != null || Math.round(mc.mouseHandler.getScaledXPos(window)) != x
                        || Math.round(mc.mouseHandler.getScaledYPos(window)) != y) {
                    throw new AssertionError("Blocked or misplaced click at " + x + "," + y);
                }
                leftButton(mc, GLFW.GLFW_PRESS);
                leftButton(mc, GLFW.GLFW_RELEASE);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void leftButton(Minecraft mc, int action) {
        try {
            var button = MouseHandler.class.getDeclaredMethod("onButton", long.class, MouseButtonInfo.class, int.class);
            button.setAccessible(true);
            button.invoke(mc.mouseHandler, mc.getWindow().handle(), new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0), action);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // Search through JEI, but locate the actual list entry under the mouse. Never call the ghost handler directly.
    private static void beginDrag(Minecraft mc, IJeiRuntime runtime, WirelessIOContainerGui gui, String item) {
        var pos = runtime.getScreenHelper().getGuiProperties(gui).orElseThrow();
        var list = runtime.getIngredientListOverlay();
        for (int y = 5; y < pos.screenHeight(); y += 10) {
            for (int x = pos.guiRight() + 5; x < pos.screenWidth(); x += 10) {
                mouse(mc, x, y, false);
                ItemStack stack = list.getIngredientUnderMouse(VanillaTypes.ITEM_STACK);
                if (stack != null && id(stack).equals("minecraft:" + item)) {
                    System.out.println("TLM_TRANSFER drag " + id(stack) + " from " + x + "," + y);
                    leftButton(mc, GLFW.GLFW_PRESS);
                    return;
                }
            }
        }
        throw new AssertionError("Missing JEI entry: " + item + " visible=" + list.getVisibleIngredients(VanillaTypes.ITEM_STACK));
    }

    private static <R> void show(IJeiRuntime runtime, IRecipeType<R> type, Predicate<R> match) {
        var rm = runtime.getRecipeManager();
        var recipe = rm.createRecipeLookup(type).get().filter(match).findFirst().orElseThrow();
        runtime.getRecipesGui().showRecipes(rm.getRecipeCategory(type), List.of(recipe), List.of());
    }

    static boolean openAltar(Minecraft mc, String item) {
        if (mc.gui.screen() != null || mc.gui.overlay() != null || Internal.getOptionalJeiRuntime().isEmpty()) return false;
        var runtime = Internal.getJeiRuntime();
        var recipes = runtime.getRecipeManager().createRecipeLookup(AltarRecipeCategory.TYPE).get().toList();
        var prices = recipes.stream().filter(r -> r.value().cost().full())
                .map(r -> id(r.value().getResult().create())).collect(java.util.stream.Collectors.toSet());
        if (recipes.size() != 55 || prices.size() != 6 || !prices.contains("touhou_little_maid:" + item)) {
            throw new AssertionError("Wrong altar catalog " + recipes.size() + " prices=" + prices);
        }
        mc.gui.toastManager().clear();
        mc.gui.hud.getChat().clearMessages(false);
        show(runtime, AltarRecipeCategory.TYPE, r -> r.value().cost().full()
                && id(r.value().getResult().create()).equals("touhou_little_maid:" + item));
        mouse(mc, 1, 1, false);
        return true;
    }

    private static IRecipeLayoutWithButtons<?> layout(RecipesGui gui) {
        var area = gui.getArea();
        for (int y = area.getY(); y < area.getY() + area.getHeight(); y += 8) {
            for (int x = area.getX(); x < area.getX() + area.getWidth(); x += 8) {
                var hit = gui.getRecipeLayoutUnderMouse(x, y);
                if (hit.isPresent()) return hit.get();
            }
        }
        throw new AssertionError("No recipe in viewport " + area);
    }

    private static RecipeTransferButtonController transferButton(IRecipeLayoutWithButtons<?> row) {
        try {
            var field = row.getClass().getDeclaredField("transferButton");
            field.setAccessible(true);
            return (RecipeTransferButtonController) field.get(row);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // Read the error already computed for this visible recipe. Do not ask JEI to attempt a transfer.
    private static void tooltip(IRecipeLayoutWithButtons<?> row) {
        var button = transferButton(row);
        var error = button.getRecipeTransferError();
        var tooltip = new JeiTooltip();
        button.getTooltips(tooltip);
        var lines = tooltip.getLines().stream().flatMap(line -> line.left().stream()).map(text -> text.getString()).toList();
        String state = error == null ? "OK" : error.getType() + " allowsTransfer=" + error.getType().allowsTransfer;
        System.out.println("TLM_TRANSFER tooltip " + state + " " + lines);
    }

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        if (visiting && mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) {
            throw new AssertionError("Guest received a menu: " + mc.player.containerMenu);
        }
        if (settle > 0) {
            settle--;
            return;
        }
        String request = commands.peek();
        if (request != null && request.startsWith("REJOIN ")) {
            if (mc.level != null || mc.getConnection() != null) return;
            int port = Integer.parseInt(request.substring(7));
            if (port < 1024 || port == 25565 || port > 65535) throw new AssertionError(request);
            String address = "127.0.0.1:" + port;
            commands.remove();
            var server = new ServerData("JEI test", address, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(address), server, true, null);
            return;
        }
        if (request == null || mc.player == null || mc.level == null || Internal.getOptionalJeiRuntime().isEmpty()) return;
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(4));
        if (++pendingTicks == 100) {
            System.out.println("TLM_TRANSFER waiting " + request + " screen=" + mc.gui.screen()
                    + " hand=" + mc.player.getMainHandItem() + " pos=" + mc.player.position()
                    + " maids=" + maids.stream().map(m -> m.getMaidBackpackType().getId() + ":" + m.isTame()).toList()
                    + " slots=" + mc.player.containerMenu.slots.stream().filter(s -> s.hasItem())
                    .map(s -> s.index + "=" + s.getItem()).toList());
        }
        if (maids.size() != 1 || !maids.getFirst().isTame()) return;
        var maid = maids.getFirst();
        var hand = mc.player.getMainHandItem();
        var menu = mc.player.containerMenu;
        var screen = mc.gui.screen();
        var runtime = Internal.getJeiRuntime();
        String[] args = request.split(" ");
        switch (args[0]) {
            case "EQUIP" -> {
                if (screen != null || !id(hand).equals("touhou_little_maid:" + args[1]) || !maid.isOwnedBy(mc.player)) return;
                mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "OPEN", "VISIT" -> {
                boolean owner = args[0].equals("OPEN");
                // Only the owner has just consumed an equipped backpack. A new guest holds the starter slab.
                if (screen != null || (owner && !hand.isEmpty()) || !maid.getMaidBackpackType().getId().getPath().equals(args[1])) return;
                if (maid.isOwnedBy(mc.player) != owner) throw new AssertionError("Wrong owner");
                visiting = !owner;
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
            }
            case "DENIED" -> {
                if (screen != null || menu != mc.player.inventoryMenu) throw new AssertionError("Unexpected guest access");
            }
            case "WIRELESS" -> {
                if (screen != null || !id(hand).equals("touhou_little_maid:wireless_io")) return;
                mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            }
            case "SEARCH", "DRAG", "MOVE", "DROP" -> {
                if (!(screen instanceof WirelessIOContainerGui gui) || menu != gui.getMenu() || mc.gui.overlay() != null) return;
                if (!menu.getCarried().isEmpty() || menu.slots.size() != 45) throw new AssertionError(request);
                switch (args[0]) {
                    case "SEARCH" -> runtime.getIngredientFilter().setFilterText(args.length == 1 ? "" : args[1]);
                    case "DRAG" -> beginDrag(mc, runtime, gui, args[1]);
                    case "MOVE" -> {
                        var pos = runtime.getScreenHelper().getGuiProperties(gui).orElseThrow();
                        var slot = menu.getSlot(Integer.parseInt(args[1]));
                        mouse(mc, pos.guiLeft() + slot.x + 8, pos.guiTop() + slot.y + 8, false);
                    }
                    case "DROP" -> leftButton(mc, GLFW.GLFW_RELEASE);
                }
            }
            case "WEAR" -> {
                if (screen != null || !maid.isOwnedBy(mc.player)) return;
                mc.player.getInventory().setSelectedSlot(1);
                if (!mc.player.getMainHandItem().isEmpty()) throw new AssertionError("Expected free hand");
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
            }
            case "BAUBLES" -> {
                if (!(screen instanceof AbstractContainerScreen<?>) || menu.slots.size() != 48) return;
                var button = screen.children().stream().filter(BaubleButton.class::isInstance).map(BaubleButton.class::cast)
                        .filter(b -> b.visible && b.active).findFirst().orElseThrow();
                mouse(mc, button.getX() + button.getWidth() / 2, button.getY() + button.getHeight() / 2, true);
            }
            case "ACCESSORY" -> {
                if (!(screen instanceof AbstractContainerScreen<?>) || menu.slots.size() != 52
                        || !id(menu.getSlot(Integer.parseInt(args[1])).getItem()).equals("touhou_little_maid:wireless_io")) return;
            }
            case "CATALOG" -> System.out.println("TLM_TRANSFER catalog " + catalog(runtime));
            case "HIDE", "RESTORE" -> setVisible(runtime.getRecipeManager(), args[1], args[0].equals("RESTORE"));
            case "MARK" -> beforeReload = runtime.getRecipeManager();
            case "RELOADED" -> {
                if (beforeReload == null) throw new AssertionError("No previous recipe manager");
                if (runtime.getRecipeManager() == beforeReload) return;
                beforeReload = null;
            }
            case "INSPECT" -> {
                if (!(screen instanceof AbstractContainerScreen<?> gui) || menu != gui.getMenu()) return;
                String details = describe(runtime, gui);
                System.out.println("TLM_TRANSFER " + details);
                if (args.length > 1) {
                    String expected = switch (args[1]) {
                        case "craft" -> "CraftingTableBackpackContainer slots=70 arrows=1/0 craft=true smelt=false fuel=false";
                        case "craft-empty" -> "CraftingTableBackpackContainer slots=70 arrows=0/0 craft=true smelt=false fuel=false";
                        case "smelt" -> "FurnaceBackpackContainer slots=63 arrows=0/1 craft=false smelt=true fuel=true";
                        case "smelt-empty" -> "FurnaceBackpackContainer slots=63 arrows=0/0 craft=false smelt=true fuel=true";
                        case "ender" -> "EnderChestBackpackContainer slots=75 arrows=0/0 craft=false smelt=false fuel=false";
                        case "tank" -> "TankBackpackContainer slots=62 arrows=0/0 craft=false smelt=false fuel=false";
                        default -> throw new AssertionError(request);
                    };
                    if (!expected.equals(details)) throw new AssertionError(details);
                }
                mc.gui.toastManager().clear();
            }
            case "ARROW", "HOVER" -> {
                var pos = runtime.getScreenHelper().getGuiProperties(screen).orElseThrow();
                boolean craft = menu instanceof CraftingTableBackpackContainer;
                mouse(mc, pos.guiLeft() + (craft ? 218 : 195), pos.guiTop() + (craft ? 127 : 128), args[0].equals("ARROW"));
            }
            case "PAGE", "PLUS", "HINT", "MAX", "TOOLTIP" -> {
                if (!(screen instanceof RecipesGui gui) || gui.getParentContainerMenu() != menu) return;
                var row = layout(gui);
                var layout = row.getRecipeLayout();
                var type = layout.getRecipeCategory().getRecipeType();
                var expected = switch (args[1]) {
                    case "craft" -> RecipeTypes.CRAFTING;
                    case "smelt" -> RecipeTypes.SMELTING;
                    case "fuel" -> RecipeTypes.SMELTING_FUEL;
                    default -> throw new AssertionError(request);
                };
                if (!type.equals(expected)) throw new AssertionError("Unexpected tab " + type);
                if (args.length > 2 && row.getMissingCountHint() != Integer.parseInt(args[2])) {
                    throw new AssertionError(request + ": missing=" + row.getMissingCountHint());
                }
                if (args[0].equals("MAX")) {
                    // Use the live button without synthesizing system-wide Shift input.
                    if (!transferButton(row).transferRecipe(true, false)) throw new AssertionError("Max transfer failed");
                } else if (args[0].equals("TOOLTIP")) {
                    tooltip(row);
                } else if (!args[0].equals("PAGE")) {
                    var rect = layout.getRect();
                    var button = layout.getSideButtonArea(0);
                    mouse(mc, rect.getX() + button.getX() + button.getWidth() / 2,
                            rect.getY() + button.getY() + button.getHeight() / 2, args[0].equals("PLUS"));
                }
            }
            case "ALTAR" -> {
                if (!openAltar(mc, args[1])) return;
            }
            case "SHOW" -> {
                if (!(screen instanceof AbstractContainerScreen<?>)) return;
                switch (args[1]) {
                    case "craft" -> show(runtime, RecipeTypes.CRAFTING, r -> r.id().identifier().toString().equals("minecraft:" + args[2]));
                    case "smelt" -> show(runtime, RecipeTypes.SMELTING, r -> r.id().identifier().toString().equals("minecraft:gold_ingot_from_smelting_raw_gold"));
                    case "sponge" -> show(runtime, RecipeTypes.SMELTING, r -> r.id().identifier().getPath().equals("/sponge_with_bucket"));
                    case "fuel" -> show(runtime, RecipeTypes.SMELTING_FUEL, r -> r.getInputs().stream().anyMatch(stack -> stack.is(Items.COAL)));
                    default -> throw new AssertionError(request);
                }
            }
            case "BACK" -> ((RecipesGui) screen).onClose();
            case "CLOSE" -> {
                if (!(screen instanceof AbstractContainerScreen<?>)) return;
                mc.player.closeContainer();
            }
            case "CLICK" -> {
                if (!(screen instanceof AbstractContainerScreen<?> gui) || gui.getMenu() != menu) return;
                var pos = runtime.getScreenHelper().getGuiProperties(screen).orElseThrow();
                var slot = menu.getSlot(Integer.parseInt(args[1]));
                mouse(mc, pos.guiLeft() + slot.x + 8, pos.guiTop() + slot.y + 8, true);
            }
            case "SWAP", "TAKE" -> {
                if (!(screen instanceof AbstractContainerScreen<?>)) return;
                boolean swap = args[0].equals("SWAP");
                mc.gameMode.handleContainerInput(menu.containerId, Integer.parseInt(args[1]),
                        swap ? mc.player.getInventory().getSelectedSlot() : 0, swap ? ContainerInput.SWAP : ContainerInput.QUICK_MOVE, mc.player);
            }
            case "SLOT" -> {
                if (!(screen instanceof AbstractContainerScreen<?>)) return;
                var stack = menu.getSlot(Integer.parseInt(args[1])).getItem();
                if (!id(stack).equals("minecraft:" + args[2]) || stack.getCount() != Integer.parseInt(args[3])
                        || !menu.getCarried().isEmpty()) return;
            }
            case "SHOT" -> {
                if (!capturing) {
                    capturing = true;
                    Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1, result -> saved = true);
                }
                if (!saved) return;
                saved = capturing = false;
            }
            default -> throw new AssertionError(request);
        }
        commands.remove();
        pendingTicks = 0;
        settle = args[0].equals("VISIT") ? 20 : 6;
        System.out.println("TLM_TRANSFER done " + request);
    }
}
