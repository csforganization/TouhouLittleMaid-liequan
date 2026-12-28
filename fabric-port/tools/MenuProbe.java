package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.*;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.misc.MonsterType;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.TabIndex;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.CraftingTableBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.TankBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.item.ItemWirelessIO;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidConfigPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidSubConfigPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.SetAttackListPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.ToggleTabPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.WirelessIOGuiPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.WirelessIOSlotConfigPackage;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gizmos.CuboidGizmo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/** Only in the isolated client. Use live screen events and normal container requests; never edit maid data. */
final class MenuProbe implements SessionProbe.Scenario {
    private static final Identifier COW = Identifier.withDefaultNamespace("cow");
    private String pending;
    private int settle;
    private int stable;
    private int denials;
    private java.util.concurrent.CompletableFuture<Void> reload;

    void request(String command) {
        if (pending != null) throw new AssertionError("Unfinished: " + pending);
        pending = command;
        stable = 0;
    }

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents key
                && key.getKey().equals("message.touhou_little_maid.saddle.how_to_eject")) {
            System.out.println("TLM_CARRY tip=" + message.getString());
        }
        if (message.getContents() instanceof TranslatableContents text
                && text.getKey().equals("tooltips.touhou_little_maid.wireless_io.denied")) {
            denials++;
            System.out.println("TLM_MENU refused=" + message.getString());
        }
    }

    private static <T extends AbstractWidget> T widget(Screen screen, Class<T> type, Predicate<T> match) {
        return screen.children().stream().filter(type::isInstance).map(type::cast)
                .filter(w -> w.visible && w.active).filter(match).findFirst().orElseThrow();
    }

    static void click(Screen screen, AbstractWidget widget, int offset) {
        var event = new MouseButtonEvent(widget.getX() + offset, widget.getY() + widget.getHeight() / 2.0,
                new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0));
        if (!screen.mouseClicked(event, false)) throw new AssertionError("Click rejected: " + widget);
        screen.mouseReleased(event);
    }

    private static void click(Screen screen, AbstractWidget widget) {
        click(screen, widget, widget.getWidth() / 2);
    }

    private static boolean screenMatches(Screen screen, String type) {
        // Do not put optional IPN annotations on the shared probe's compile classpath.
        String expected = switch (type) {
            case "MAIN" -> "EmptyBackpackContainerScreen";
            case "CRAFT", "CRAFT_RESULT", "FURNACE", "TANK_FULL", "TANK_PARTIAL", "TANK_BLOCKED" -> "UtilityBackpackContainerScreen";
            case "BAUBLE" -> "BaubleContainerScreen";
            case "CONFIG", "CONFIG_TIP" -> "MaidConfigContainerGui";
            case "DEFAULT" -> "DefaultMaidTaskConfigGui";
            case "ATTACK", "ATTACK_FIRST", "ATTACK_LAST", "ATTACK_SINGLE", "ATTACK_EMPTY" -> "AttackTaskConfigGui";
            case "BASKET", "BASKET_RETURN" -> "PicnicBasketContainerScreen";
            case "WIRELESS" -> "WirelessIOContainerGui";
            case "IO_SLOTS" -> "WirelessIOConfigSlotGui";
            case "SHRINE", "IO_OLD", "IO_BOUND" -> "InventoryScreen";
            case "CHEST" -> "ContainerScreen";
            default -> throw new AssertionError(type);
        };
        return screen != null && screen.getClass().getSimpleName().equals(expected);
    }

    private static void checkRows(Screen screen, String[] args) {
        var rows = screen.children().stream().filter(MonsterListButton.class::isInstance)
                .map(MonsterListButton.class::cast).filter(w -> w.visible && w.active)
                .sorted(Comparator.comparingInt(AbstractWidget::getY)).toList();
        var names = rows.stream().map(row -> row.getMessage().getString()).toList();
        var expected = Arrays.stream(args).skip(1).map(Identifier::parse)
                .map(id -> BuiltInRegistries.ENTITY_TYPE.get(id).orElseThrow().value().getDescription().getString()).toList();
        // Check the leading priority group, but do not assume a HashMap order among neutral targets.
        if (!names.stream().sorted().toList().equals(expected.stream().sorted().toList())
                || (!names.isEmpty() && !names.getFirst().equals(expected.getFirst()))) {
            throw new AssertionError("Rows " + names + ", expected " + expected);
        }
        for (int i = 1; i < rows.size(); i++) {
            if (rows.get(i).getY() != rows.get(i - 1).getBottom()) throw new AssertionError("Gap in rows " + names);
        }
        System.out.println("TLM_MENU targets=" + names);
    }

    // Xvfb may not deliver a cursor warp to a window without focus. Feed the in-game handler and
    // wait until the inventory has actually rendered the hovered slot before requesting a screenshot.
    private boolean hoverHotbar(Minecraft mc, InventoryScreen inventory, Item expected) {
        var slot = inventory.getMenu().getSlot(36);
        if (!slot.getItem().is(expected)) throw new AssertionError("Not in hotbar 0: " + expected);
        try {
            var hovered = AbstractContainerScreen.class.getDeclaredField("hoveredSlot");
            hovered.setAccessible(true);
            if (hovered.get(inventory) == slot) return true;
            if (stable++ > 20) throw new AssertionError("Missed hotbar 0");
            moveMouse(mc, inventory.width / 2.0 - 88 + slot.x + 8, inventory.height / 2.0 - 83 + slot.y + 8);
            return false;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void moveMouse(Minecraft mc, double x, double y) {
        try {
            var window = mc.getWindow();
            var move = MouseHandler.class.getDeclaredMethod("onMove", long.class, double.class, double.class);
            move.setAccessible(true);
            move.invoke(mc.mouseHandler, window.handle(), x * window.getScreenWidth() / window.getGuiScaledWidth(),
                    y * window.getScreenHeight() / window.getGuiScaledHeight());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private boolean shift(Minecraft mc, Screen screen, EntityMaid maid, String[] args) {
        switch (args[1]) {
            case "CLICK" -> click(screen, widget(screen, ScheduleButton.class, w -> true));
            case "TRACKS" -> {
                var registry = mc.level.registryAccess().lookupOrThrow(Registries.TIMELINE);
                var timeline = registry.getValue(Identifier.parse("touhou_little_maid:maid_schedule"));
                if (timeline == null || !Arrays.stream(MaidSchedule.values())
                        .allMatch(mode -> timeline.attributes().contains(mode.getEnvironmentAttribute()))) {
                    throw new AssertionError("Incomplete client schedule: " + timeline);
                }
            }
            case "SEE" -> {
                if (maid.getSchedule() != MaidSchedule.valueOf(args[2]) || !maid.getTask().getUid().getPath().equals("milk")) return false;
            }
            case "VISIT" -> {
                if (screen != null || maid.isOwnedBy(mc.player) || maid.getSchedule() != MaidSchedule.NIGHT) return false;
                ClientPlayNetworking.send(new MaidConfigPackage(maid.getId(), mc.player.containerMenu.containerId,
                        MaidConfigPackage.Action.SCHEDULE));
            }
            case "HOVER" -> {
                ScheduleButton<?> button = widget(screen, ScheduleButton.class, w -> true);
                if (Math.floorMod(mc.level.getOverworldClockTime(), 24000) != Integer.parseInt(args[2])) return false;
                if (!button.isHovered()) {
                    if (stable++ > 30) throw new AssertionError("Schedule button not hovered");
                    moveMouse(mc, button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0);
                    return false;
                }
                System.out.println("TLM_SHIFT " + maid.getSchedule() + " " + maid.getScheduleDetail().getName()
                        + " clock=" + mc.level.getOverworldClockTime() + " ticks=" + mc.level.getGameTime()
                        + " tooltip=" + button.getTooltips().stream().map(Component::getString).toList());
            }
            default -> throw new AssertionError(pending);
        }
        return true;
    }

    private boolean wireless(Minecraft mc, Screen screen, String[] args) {
        var hand = mc.player.getMainHandItem();
        switch (args[0]) {
            case "CROUCH" -> mc.options.keyShift.setDown(Boolean.parseBoolean(args[1]));
            case "IO_DENIED" -> {
                return screen == null && denials == Integer.parseInt(args[1]);
            }
            case "IO_INVENTORY" -> mc.gui.setScreen(new InventoryScreen(mc.player));
            case "IO_HOVER" -> {
                return screen instanceof InventoryScreen inventory && hoverHotbar(mc, inventory, InitItems.WIRELESS_IO);
            }
            case "BIND", "CHEST", "BOUND" -> {
                BlockPos pos = new BlockPos(Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]));
                BlockPos before = ItemWirelessIO.getBindingPos(hand);
                var access = hand.get(InitDataComponent.BINDING_ACCESS);
                if (args[0].equals("BOUND")) {
                    return pos.equals(before) && access != null && access.owner().equals(mc.player.getUUID())
                            && access.dimension().equals(mc.level.dimension());
                }
                boolean bind = args[0].equals("BIND");
                if (screen != null || mc.player.isShiftKeyDown() != bind || mc.level.getBlockEntity(pos) == null
                        || (bind && !hand.is(InitItems.WIRELESS_IO))) return false;
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                if (!Objects.equals(before, ItemWirelessIO.getBindingPos(hand))
                        || !Objects.equals(access, hand.get(InitDataComponent.BINDING_ACCESS))) {
                    throw new AssertionError("Local bind before reply");
                }
            }
            case "IO_EDIT" -> click(screen, widget(screen, TouhouImageButton.class, w -> w.getWidth() == 16));
            case "IO_TOGGLE", "IO_STATE" -> {
                if (!screenMatches(screen, "IO_SLOTS")) return false;
                var choices = screen.children().stream().filter(WirelessIOSlotButton.class::isInstance)
                        .map(WirelessIOSlotButton.class::cast).toList();
                if (choices.size() != 38) throw new AssertionError("Wrong number of slot buttons");
                var button = choices.get(Integer.parseInt(args[1]));
                if (args[0].equals("IO_TOGGLE")) {
                    var saved = ItemWirelessIO.getSlotConfig(hand);
                    var before = saved == null ? null : List.copyOf(saved);
                    click(screen, button);
                    if (!Objects.equals(before, ItemWirelessIO.getSlotConfig(hand))) throw new AssertionError("Draft changed hand");
                }
                if (button.isStateTriggered() != Boolean.parseBoolean(args[2])) throw new AssertionError(pending);
            }
            case "IO_DONE", "IO_CANCEL" -> {
                var text = Component.translatable(args[0].equals("IO_DONE") ? "gui.done" : "gui.cancel");
                click(screen, widget(screen, Button.class, w -> w.getMessage().getString().equals(text.getString())));
            }
            case "IO_STALE" -> {
                if (mc.player.containerMenu != mc.player.inventoryMenu || !hand.is(InitItems.WIRELESS_IO)) return false;
                ClientPlayNetworking.send(new WirelessIOGuiPackage(true, true));
                ClientPlayNetworking.send(new WirelessIOSlotConfigPackage(java.util.Collections.nCopies(38, true)));
            }
            case "IO_SHORT" -> ClientPlayNetworking.send(new WirelessIOSlotConfigPackage(List.of(true)));
            default -> throw new AssertionError(pending);
        }
        return true;
    }

    // Inspect the received components, actual localized tooltip and last tick's drawn boxes independently.
    private void bindingView(Minecraft mc, String[] args) {
        var stack = mc.player.getMainHandItem();
        var pos = ItemWirelessIO.getBindingPos(stack);
        if (mc.gui.screen() != null || !new BlockPos(9, 80, 9).equals(pos) || mc.level.getBlockEntity(pos) == null) return;
        var access = stack.get(InitDataComponent.BINDING_ACCESS);
        boolean legacy = args[1].equals("legacy");
        if (legacy != (access == null)) return;
        String dimension = args[1].equals("away") ? "minecraft:the_nether" : "minecraft:overworld";
        if (!mc.level.dimension().identifier().toString().equals(dimension)) return;
        if (!legacy && (!access.dimension().identifier().toString().equals("minecraft:overworld")
                || access.owner().equals(mc.player.getUUID()) == args[1].equals("foreign"))) return;
        int red = 0;
        for (var instance : mc.getPerTickGizmos()) {
            if (instance.gizmo() instanceof CuboidGizmo box && box.style().stroke() == 0xFFFF0000) {
                if (!box.aabb().getCenter().equals(new AABB(pos).getCenter())) throw new AssertionError("Wrong box");
                red++;
            }
        }
        if (stable++ == 0) {
            mc.gui.toastManager().clear();
            mc.gui.hud.getChat().clearMessages(false);
        }
        if (stable < 7) return;
        String tooltip = stack.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL)
                .stream().map(Component::getString).toList().toString();
        System.out.println("TLM_MENU view=" + args[1] + " red=" + red + " tooltip=" + tooltip);
        if (red != (args[1].equals("bound") ? 1 : 0) || !tooltip.contains("绑定坐标：9，80，9")
                || !tooltip.contains(legacy ? "重新绑定" : "绑定维度：minecraft:overworld")) throw new AssertionError(tooltip);
        String name = pending;
        pending = null;
        Screenshot.grab(mc.gameDirectory, args[2] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                ignored -> System.out.println("TLM_MENU done " + name));
    }

    private static void describe(StringBuilder state, String key, ItemStack item) {
        if (!item.isEmpty()) state.append(' ').append(key).append('=')
                .append(BuiltInRegistries.ITEM.getKey(item.getItem())).append('*').append(item.getCount());
    }

    private boolean picnic(Minecraft mc, String[] args) {
        if (mc.gui.screen() != null) return false;
        var center = new BlockPos(8, 80, 8);
        var corner = center.offset(2, 0, 2);
        var hand = mc.player.getMainHandItem();
        switch (args[1]) {
            case "VIEW", "GONE" -> {
                var state = new StringBuilder("MAT " + args[1]);
                for (int x = -2; x <= 2; ++x) {
                    for (int z = -2; z <= 2; ++z) {
                        var pos = center.offset(x, 0, z);
                        if (args[1].equals("GONE")) {
                            if (!mc.level.getBlockState(pos).isAir()) return false;
                            continue;
                        }
                        if (!(mc.level.getBlockEntity(pos) instanceof BlockEntityPicnicMat mat)
                                || !mat.getCenterPos().equals(center)) return false;
                        for (int i = 0; i < 9; i++) {
                            if (pos.equals(center)) describe(state, Integer.toString(i), mat.getStorageItem(i));
                            else if (!mat.isEmpty(i)) throw new AssertionError("Food on side " + pos);
                        }
                    }
                }
                if (!pending.contentEquals(state)) {
                    if (++stable > 80) throw new AssertionError("Expected " + pending + ", got " + state);
                    return false;
                }
            }
            case "BREAK" -> {
                var pos = args[2].equals("CORNER") ? corner : center;
                if (mc.player.isCreative() != args[3].equals("CREATIVE") || !hand.isEmpty()) return false;
                if (mc.level.getBlockState(pos).isAir()) return stable > 0;
                if (!(mc.level.getBlockEntity(pos) instanceof BlockEntityPicnicMat)) throw new AssertionError(pos);
                if (stable++ == 0) mc.gameMode.startDestroyBlock(pos, Direction.UP);
                else mc.gameMode.continueDestroyBlock(pos, Direction.UP);
                return false;
            }
            case "PLACE", "FEED", "TAKE" -> {
                var pos = args[1].equals("PLACE") ? center.below() : corner;
                if (mc.player.isSecondaryUseActive() != args[1].equals("TAKE")) return false;
                if (args[1].equals("PLACE") && !hand.is(InitItems.PICNIC_BASKET)) return false;
                if (args[1].equals("TAKE") && !hand.isEmpty()) return false;
                if (args[1].equals("FEED") && (!BuiltInRegistries.ITEM.getKey(hand.getItem()).equals(Identifier.parse(args[2]))
                        || hand.getCount() != Integer.parseInt(args[3]))) return false;
                var hit = new BlockHitResult(Vec3.atLowerCornerWithOffset(pos, 0.5, pos.equals(corner) ? 0.0625 : 1, 0.5),
                        Direction.UP, pos, false);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            }
            default -> throw new AssertionError(pending);
        }
        return true;
    }

    @Override
    public void tick(Minecraft mc) {
        if (pending == null || mc.player == null || mc.level == null || mc.gameMode == null) return;
        var screen = mc.gui.screen();
        var menu = mc.player.containerMenu;
        if (pending.equals("DENIED") && (screen != null || menu != mc.player.inventoryMenu)) {
            throw new AssertionError("Unexpected menu: " + screen);
        }
        if (settle > 0) {
            settle--;
            return;
        }
        if (pending.equals("RESPAWN")) {
            if (!(screen instanceof net.minecraft.client.gui.screens.DeathScreen)) return;
            var button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b -> b.active && b.getMessage().getString().equals(Component.translatable("deathScreen.respawn").getString()))
                    .findFirst().orElse(null);
            if (button == null) return;
            click(screen, button);
            System.out.println("TLM_MENU done " + pending);
            pending = null;
            return;
        }
        if (pending.startsWith("ATTACHMENTS ")) {
            String[] parts = pending.split(" ");
            var subject = mc.level.players().stream().filter(p -> p.getGameProfile().name().equals(parts[1]))
                    .findFirst().orElse(null);
            if (subject == null || subject.isDeadOrDying() || screen != null) return;
            var target = (AttachmentTarget) subject;
            var power = target.getAttached(InitDataAttachment.POWER_NUM);
            var count = target.getAttached(InitDataAttachment.MAID_NUM);
            if (power == null || count == null || power.get() != Float.parseFloat(parts[2])
                    || count.get() != Integer.parseInt(parts[3])) {
                if (++stable < 100) return;
                throw new AssertionError(pending + " actual power=" + (power == null ? "-" : power.get())
                        + " count=" + (count == null ? "-" : count.get()));
            }
            System.out.println("TLM_MENU done " + pending);
            pending = null;
            return;
        }
        if (pending.equals("END_CREDITS") || pending.equals("WAIT_CREDITS")) {
            if (!(screen instanceof net.minecraft.client.gui.screens.WinScreen credits)) return;
            if (pending.equals("END_CREDITS")) credits.onClose();
            System.out.println("TLM_MENU done " + pending);
            pending = null;
            return;
        }
        if (pending.startsWith("IO_VIEW ")) {
            bindingView(mc, pending.split(" "));
            return;
        }
        if (pending.equals("CARRY_VERTICAL")) {
            if (screen != null || !CarryProbe.vertical(mc, stable++)) return;
            System.out.println("TLM_MENU done " + pending);
            pending = null;
            return;
        }
        if (pending.startsWith("BOAT ")) {
            if (screen != null || !CarryProbe.boat(mc, pending.split(" "))) return;
            settle = 5;
            System.out.println("TLM_MENU done " + pending);
            pending = null;
            return;
        }
        // Include a returning passenger even if the observer was pushed a little during pickup.
        int range = pending.startsWith("CARRY near") ? 6 : 3;
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(range));
        if (pending.startsWith("CARRY near") && stable++ % 20 == 0) {
            System.out.println("TLM_NEAR " + pending + " players=" + mc.level.players()
                    + " passengers=" + mc.level.players().stream().map(p -> p.getPassengers()).toList());
            for (var entity : mc.level.entitiesForRendering()) {
                if (entity instanceof EntityMaid m) {
                    System.out.println("TLM_NEAR maid=" + m + " vehicle=" + m.getVehicle());
                }
            }
        }
        if (maids.size() != 1 || !maids.getFirst().isTame()) return;
        var maid = maids.getFirst();
        var hand = mc.player.getMainHandItem();
        String[] args = pending.split(" ");
        switch (args[0]) {
            case "CARRY" -> {
                if (screen != null || !CarryProbe.action(mc, maid, args)) return;
            }
            case "SHIFT" -> {
                if (!shift(mc, screen, maid, args)) return;
            }
            case "MAT" -> {
                if (!picnic(mc, args)) return;
            }
            case "OPEN" -> {
                if (screen != null || !hand.isEmpty() || !maid.isOwnedBy(mc.player)) return;
                if (args.length > 1 && !maid.getMaidBackpackType().getId().getPath().equals(args[1])) return;
                mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "SHRINE_VIEW" -> {
                if (screen != null || !hand.is(InitItems.SHRINE)) return;
                mc.gui.setScreen(new InventoryScreen(mc.player));
            }
            case "SHRINE_HOVER" -> {
                if (!(screen instanceof InventoryScreen gui) || !hoverHotbar(mc, gui, InitItems.SHRINE)) return;
                var text = hand.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL)
                        .stream().map(Component::getString).toList();
                System.out.println("TLM_MENU shrine=" + text + " shift=" + mc.hasShiftDown());
                if (!text.contains("神龛") || mc.hasShiftDown()) throw new AssertionError(text);
            }
            case "WEAR_TANK", "WEAR_CRAFT" -> {
                Item expected = pending.equals("WEAR_TANK") ? InitItems.TANK_BACKPACK : InitItems.CRAFTING_TABLE_BACKPACK;
                if (screen != null || !hand.is(expected) || !maid.isOwnedBy(mc.player)) return;
                mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "VISIT_TANK", "VISIT_CRAFT" -> {
                String type = pending.equals("VISIT_TANK") ? "tank" : "crafting_table_backpack";
                if (screen != null || !hand.isEmpty() || maid.isOwnedBy(mc.player)
                        || !maid.getMaidBackpackType().getId().getPath().equals(type)) return;
                mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
            }
            case "CRAFT" -> {
                if (!(menu instanceof CraftingTableBackpackContainer craft) || craft.getMaid() != maid
                        || !(screen instanceof AbstractContainerScreen<?> gui) || gui.getMenu() != craft) return;
                var state = new StringBuilder("CRAFT");
                describe(state, "cursor", menu.getCarried());
                for (int i = 60; i < 70; i++) describe(state, Integer.toString(i), menu.getSlot(i).getItem());
                if (!pending.contentEquals(state)) {
                    if (++stable > 80) throw new AssertionError("Expected " + pending + ", got " + state);
                    return;
                }
            }
            case "FIRE" -> {
                if (!(menu instanceof FurnaceBackpackContainer furnace) || !furnace.isLit()) return;
                if (furnace.getBurnProgress() != 0 || furnace.getMaid() != maid) throw new AssertionError("Unexpected cook");
                System.out.println("TLM_UTILITY fire=" + furnace.getLitProgress());
            }
            case "WATER" -> {
                if (!(menu instanceof TankBackpackContainer tank) || tank.getFluidCount() != Integer.parseInt(args[1])) return;
                if (tank.getMaid() != maid || !menu.getCarried().isEmpty()
                        || (tank.getFluidCount() == 0 ? !tank.getFluid().isBlank() : tank.getFluid().getFluid() != Fluids.WATER)) {
                    throw new AssertionError("Unexpected tank contents");
                }
                System.out.println("TLM_UTILITY water=" + tank.getFluidCount());
            }
            case "USE" -> {
                if (screen != null || !hand.is(args[1].equals("BASKET") ? InitItems.PICNIC_BASKET : InitItems.WIRELESS_IO)) return;
                mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            }
            case "SELECT" -> {
                if (screen != null) return;
                mc.player.getInventory().setSelectedSlot(Integer.parseInt(args[1]));
            }
            case "CROUCH", "BIND", "CHEST", "BOUND", "IO_EDIT", "IO_TOGGLE", "IO_STATE", "IO_DONE", "IO_CANCEL",
                    "IO_STALE", "IO_SHORT", "IO_INVENTORY", "IO_HOVER", "IO_DENIED" -> {
                if (!wireless(mc, screen, args)) return;
            }
            case "SCREEN" -> {
                if (!screenMatches(screen, args[1])) return;
                if (!(screen instanceof AbstractContainerScreen<?> gui) || gui.getMenu() != menu
                        || menu.slots.size() != Integer.parseInt(args[2])) throw new AssertionError("Wrong menu: " + menu);
                System.out.println("TLM_SCREEN " + screen.getClass().getSimpleName() + " slots=" + menu.slots.size());
            }
            case "BAUBLES" -> click(screen, widget(screen, BaubleButton.class, w -> true));
            case "TAB" -> {
                List<MaidTabButton> tabs = screen.children().stream().filter(MaidTabButton.class::isInstance)
                        .map(MaidTabButton.class::cast).toList();
                click(screen, tabs.get(Integer.parseInt(args[1])));
            }
            case "HIDE" -> click(screen, widget(screen, MaidConfigButton.class, w -> true), 159);
            case "BACK_TAB" -> {
                if (screen == null || !screen.getClass().getSimpleName().equals("SmallBackpackContainerScreen")) return;
                click(screen, screen.children().stream().filter(MaidTabButton.class::isInstance)
                        .map(MaidTabButton.class::cast).toList().get(2));
            }
            case "BACK_TOGGLE" -> click(screen, widget(screen, MaidConfigButton.class, w ->
                    w.getMessage().getContents() instanceof TranslatableContents t &&
                    t.getKey().equals("gui.touhou_little_maid.maid_config.show_" + args[1])), 159);
            case "BACK_VIEW" -> {
                if (screen != null || !BackProbe.inspect(mc, maid, args)) return;
            }
            case "BACK_RELOAD" -> {
                if (reload == null) reload = mc.reloadResourcePacks();
                if (!reload.isDone() || mc.gui.overlay() != null) return;
                reload.join();
                reload = null;
            }
            case "FOCUS_DOWNLOAD" -> {
                var download = widget(screen, MaidDownloadButton.class, w -> true);
                screen.setFocused(download);
                if (!download.isFocused() || !download.hasExtraTips()) throw new AssertionError("No download hint");
            }
            case "TASKS" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || gui.getMenu() != menu) {
                    throw new AssertionError("Unbound task list");
                }
                // The client remembers the list across reconnects. Exercise opening it even on a warm JVM.
                boolean open = gui.isTaskListOpen();
                if (open) {
                    click(gui, widget(gui, TouhouImageButton.class, w -> w.getWidth() == 71));
                    if (gui.isTaskListOpen()) throw new AssertionError("Task list did not close");
                }
                click(gui, widget(gui, TouhouImageButton.class, w -> w.getWidth() == 71));
                if (!gui.isTaskListOpen()) throw new AssertionError("Task list did not open");
                System.out.println("TLM_TASK_LIST initiallyOpen=" + open + " opened=true");
            }
            case "ATTACK" -> click(screen, widget(screen, TaskButton.class, w -> w.getTask().getUid().equals(TaskAttack.UID)));
            case "ADD" -> {
                var box = widget(screen, EditBox.class, w -> true);
                click(screen, box);
                box.setValue(args.length == 1 ? COW.toString() : args[1]);
                click(screen, widget(screen, AbstractWidget.class, w -> w.getWidth() == 44 && w.getHeight() == 18));
            }
            case "ROWS" -> checkRows(screen, args);
            case "PAGE" -> {
                var arrows = screen.children().stream().filter(TouhouImageButton.class::isInstance)
                        .map(TouhouImageButton.class::cast).filter(w -> w.getWidth() == 5 && w.getHeight() == 9)
                        .sorted(Comparator.comparingInt(AbstractWidget::getX)).toList();
                if (arrows.size() != 2) throw new AssertionError("Missing page controls");
                click(screen, args[1].equals("NEXT") ? arrows.getLast() : arrows.getFirst());
            }
            case "NEXT" -> click(screen, widget(screen, MonsterListButton.class, w -> true), 159);
            case "PREVIOUS" -> click(screen, widget(screen, MonsterListButton.class, w -> true), 125);
            case "DELETE" -> click(screen, widget(screen, MonsterListButton.class, w -> true), 113);
            case "FOCUS" -> {
                var box = widget(screen, EditBox.class, w -> true);
                click(screen, box);
                if (!box.canConsumeInput()) throw new AssertionError("Search field not focused");
            }
            case "MODES" -> click(screen, widget(screen, WirelessIOButton.class, w -> w.getWidth() == Integer.parseInt(args[1])));
            case "CHECK_MODES" -> {
                if (!ItemWirelessIO.isBlacklist(hand) || !ItemWirelessIO.isMaidToChest(hand)) return;
            }
            case "CHECK_CONFIG" -> {
                if (((AttachmentTarget) maid).getAttachedOrCreate(InitDataAttachment.CONFIG).isShowBackpack()) return;
            }
            case "CHECK_ATTACK" -> {
                var targets = ((AttachmentTarget) maid).getAttached(InitDataAttachment.ATTACK_LIST);
                if (!maid.getTask().getUid().equals(TaskAttack.UID)
                        || targets == null || targets.attackGroups().get(COW) != MonsterType.HOSTILE) return;
                widget(screen, MonsterListButton.class, w -> true);
            }
            case "INPUT" -> mc.gameMode.handleContainerInput(menu.containerId, Integer.parseInt(args[2]),
                    args[1].equals("SWAP") ? mc.player.getInventory().getSelectedSlot() : args.length > 3 ? Integer.parseInt(args[3]) : 0,
                    ContainerInput.valueOf(args[1]), mc.player);
            case "CONTENTS" -> {
                var actual = new StringBuilder("CONTENTS");
                describe(actual, "cursor", menu.getCarried());
                for (int i = 0; i < menu.slots.size(); i++) {
                    var item = menu.getSlot(i).getItem();
                    describe(actual, Integer.toString(i), item);
                    var box = item.get(net.minecraft.core.component.DataComponents.CONTAINER);
                    var bundle = item.get(net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS);
                    var key = i + ".in";
                    if (box != null) box.nonEmptyItemCopyStream().forEach(s -> describe(actual, key, s));
                    if (bundle != null) bundle.itemCopyStream().forEach(s -> describe(actual, key, s));
                }
                if (!pending.contentEquals(actual)) {
                    if (++stable > 30) throw new AssertionError("Expected " + pending + ", got " + actual);
                    return;
                }
            }
            case "SLOT" -> {
                var item = menu.getSlot(Integer.parseInt(args[1])).getItem();
                if (item.getCount() != Integer.parseInt(args[2]) || !menu.getCarried().isEmpty()) return;
                if (args.length > 3 && !BuiltInRegistries.ITEM.getKey(item.getItem()).equals(Identifier.parse(args[3]))) return;
            }
            case "CLEAR_TOASTS" -> mc.gui.toastManager().clear();
            case "SHOT" -> {
                if (args[1].equals("PICNIC") || args[1].startsWith("BACK_") || args[1].startsWith("CARRY_") ? screen != null : !screenMatches(screen, args[1].startsWith("SHIFT_") ? "MAIN" : args[1])) {
                    throw new AssertionError("Lost view before screenshot");
                }
                String name = pending;
                Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                        ignored -> System.out.println("TLM_MENU done " + name));
                pending = null;
                return;
            }
            case "ESC" -> screen.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            case "CLOSED" -> {
                if (screen != null || menu != mc.player.inventoryMenu) return;
            }
            case "GUEST", "STALE", "WRONG_PAGE" -> {
                boolean guest = pending.equals("GUEST");
                boolean wrongPage = pending.equals("WRONG_PAGE");
                if (guest == maid.isOwnedBy(mc.player)) return;
                if (wrongPage ? !screenMatches(screen, "MAIN") : screen != null) return;
                int id = maid.getId();
                if (guest) ClientPlayNetworking.send(new OpenMaidGuiPackage(id, TabIndex.BAUBLE));
                var config = ((AttachmentTarget) maid).getAttachedOrCreate(InitDataAttachment.CONFIG);
                ClientPlayNetworking.send(new MaidSubConfigPackage(id, menu.containerId, config.setShowBackpack(true)));
                ClientPlayNetworking.send(new SetAttackListPackage(id, menu.containerId, Map.of()));
                if (!wrongPage) {
                    ClientPlayNetworking.send(new ToggleTabPackage(id, menu.containerId, TabIndex.TASK_CONFIG));
                    ClientPlayNetworking.send(new ToggleTabPackage(id, menu.containerId, TabIndex.MAID_CONFIG));
                }
            }
            case "DENIED" -> { /* checked on every tick above */ }
            default -> throw new AssertionError(pending);
        }
        settle = pending.equals("GUEST") || pending.equals("STALE") || pending.equals("IO_STALE") || pending.startsWith("VISIT_") ? 25 : 5;
        System.out.println("TLM_MENU done " + pending);
        pending = null;
    }
}
