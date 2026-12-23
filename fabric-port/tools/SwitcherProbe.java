package dev.liequan.smoke;

import cn.sh1rocu.touhoulittlemaid.api.event.PlaySoundSourceEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTaskEnableEvent;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityModelSwitcher;
import com.github.tartaricacid.touhoulittlemaid.client.gui.block.ModelSwitcherGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.block.ModelSwitcherModelGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.ModelDownloadGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.detail.AbstractModelDetailsGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.other.CheckSchedulePosGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.task.AttackTaskConfigGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model.ChairModelGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model.MaidModelGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.sound.MaidSoundPackGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.BaubleButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.DirectButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.ImageButtonWithId;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MaidConfigButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MaidDownloadButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MaidTabButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.ModelDetailsButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MonsterListButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.ScheduleButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.SoundElementButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.SoundPackButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.TaskButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.TouhouImageButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.TouhouStateSwitchButton;
import com.github.tartaricacid.touhoulittlemaid.client.resource.loader.CustomPackLoader;
import com.github.tartaricacid.touhoulittlemaid.client.sound.CustomSoundLoader;
import com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.TabIndex;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidModelPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidTaskPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.RefreshMaidBrainPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.SetAttackListPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.SetMaidSoundIdPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.ToggleTabPackage;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.openal.AL10;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** Use normal player interactions, screen mouse/keyboard input and read-only observations. */
public final class SwitcherProbe implements SessionProbe.Scenario {
    public static int liveIcons, bakedIcons, reusedIcons, livePreview;
    private static final BlockPos POS = new BlockPos(15, 80, 8);
    private static final UUID MAID = new UUID(0, 6501);
    private static final UUID MAID2 = new UUID(0, 6502);
    private static final UUID CHAIR = new UUID(0, 6503);
    private static boolean observingVoice;
    private CheckSchedulePosGui oldWarning;
    private String action;
    private int ticks;
    private int miningStage;
    private Screen picker;
    private AbstractMaidContainerGui<?> previousPage;
    private Screen appearancePage;
    private AbstractMaidContainer appearanceMenu;
    private CompletableFuture<Void> languageReload;

    void request(String command) {
        if (action != null) throw new AssertionError("Unfinished: " + action);
        action = command;
        ticks = 0;
    }

    private static <T extends AbstractWidget> T find(Screen gui, Class<T> type, Predicate<T> filter) {
        return gui.children().stream().filter(type::isInstance).map(type::cast)
                .filter(w -> w.visible && w.active).filter(filter).findFirst().orElseThrow();
    }

    private static void press(Screen gui, AbstractWidget widget) {
        var event = new MouseButtonEvent(widget.getX() + widget.getWidth() / 2.0,
                widget.getY() + widget.getHeight() / 2.0, new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0));
        if (event.x() < 0 || event.x() >= gui.width || event.y() < 0 || event.y() >= gui.height
                || !gui.mouseClicked(event, false)) throw new AssertionError("Unreachable control: " + widget);
        gui.mouseReleased(event);
    }

    private static void button(Screen gui, String key) {
        String label = Component.translatable(key).getString();
        press(gui, find(gui, Button.class, b -> b.getMessage().getString().equals(label)));
    }

    private static void checkAudio(PlaySoundSourceEvent event, MaidSoundInstance sound, String marker) {
        try {
            var field = event.getChannel().getClass().getDeclaredField("source");
            field.setAccessible(true);
            int source = field.getInt(event.getChannel());
            int buffer = AL10.alGetSourcei(source, AL10.AL_BUFFER);
            int bytes = AL10.alGetBufferi(buffer, AL10.AL_SIZE);
            int rate = AL10.alGetBufferi(buffer, AL10.AL_FREQUENCY);
            boolean playing = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
            var choices = CustomSoundLoader.getSoundCache(sound.getId()).buffers().get(sound.getIdentifier());
            boolean match = choices.stream().anyMatch(clip -> clip.byteBuffer().remaining() == bytes
                    && clip.audioFormat().getSampleRate() == rate);
            System.out.println(marker + " audio " + sound.getId() + " bytes=" + bytes + " rate=" + rate
                    + " playing=" + playing + " match=" + match + " error=" + AL10.alGetError());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void type(Screen gui, String name) {
        var edit = find(gui, EditBox.class, w -> true);
        press(gui, edit);
        gui.keyPressed(new KeyEvent(GLFW.GLFW_KEY_A, 0, GLFW.GLFW_MOD_CONTROL));
        name.codePoints().forEach(c -> gui.charTyped(new CharacterEvent(c)));
        if (!edit.getValue().equals(name)) throw new AssertionError("Typed " + name + ", got " + edit.getValue());
    }

    private static void pickChair(ChairModelGui gui, int index) {
        var model = CustomPackLoader.CHAIR_MODELS.getPackList().getFirst().getModelList().get(index);
        press(gui, find(gui, TouhouImageButton.class, w -> w.getX() == gui.width / 2 - 58 + 20 * index
                && w.getY() == gui.height / 2 - 61 && w.getWidth() == 15 && w.getHeight() == 24));
        System.out.println("TLM_SWITCH model " + model.getModelId());
    }

    // Hold just this client frame until the isolated server confirms a state change. Click the
    // existing button before the next client tick, so closing the GUI alone cannot pass the test.
    void delayedClick(Minecraft mc, BlockingQueue<String> commands, boolean chair) {
        var gui = mc.gui.screen();
        if (action != null || mc.hasShiftDown() || (chair ? !(gui instanceof ChairModelGui)
                : !(gui instanceof MaidModelGui || gui instanceof MaidSoundPackGui || gui instanceof ModelDownloadGui
                || gui instanceof AbstractMaidContainerGui<?> || gui instanceof CheckSchedulePosGui))) {
            throw new AssertionError("Picker is not ready: " + gui);
        }
        System.out.println(chair ? "TLM_CHAIR waiting" : "TLM_MAID waiting");
        String click;
        try {
            click = commands.poll(8, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
        if (gui instanceof ChairModelGui seat && "CLICK_DESK".equals(click)) {
            pickChair(seat, 1);
        } else if (!chair && ("APPLY_MODEL".equals(click) || "APPLY_BOUND".equals(click)
                || "APPLY_SOUND".equals(click) || "BACK_TO_MAID".equals(click)
                || "MAID_BAUBLE".equals(click) || "HOME_RETURN".equals(click)
                || (click != null && (click.startsWith("CFG ") || click.startsWith("TASK_CLICK "))))) {
            request(click);
            ticks = 5;
            tick(mc);
            if (action != null) throw new AssertionError("Unsent click " + action);
        } else throw new AssertionError("Missing or unexpected click: " + click);
    }

    private static TouhouStateSwitchButton toggle(Screen gui, int column) {
        var schedule = find(gui, ScheduleButton.class, w -> true);
        return find(gui, TouhouStateSwitchButton.class, w -> w.getX() == schedule.getX() + 21 * column
                && w.getY() == schedule.getY() + 19 && w.getWidth() == 20 && w.getHeight() == 20);
    }

    static void configure(Screen gui, String keys) {
        // Deliver a burst to the screen without processing an intervening server update.
        for (char key : keys.toCharArray()) {
            switch (key) {
                case 'H', 'P', 'R' -> press(gui, toggle(gui, "HPR".indexOf(key)));
                case 'S' -> press(gui, find(gui, ScheduleButton.class, w -> true));
                case 'C' -> press(gui, gui.children().stream().filter(MaidTabButton.class::isInstance)
                        .map(MaidTabButton.class::cast).toList().get(2));
                case 'B' -> MenuProbe.click(gui, find(gui, MaidConfigButton.class, w -> true), 159);
                default -> throw new AssertionError("Unknown control: " + key);
            }
        }
    }

    private static String controls(Screen gui) {
        if (!(gui instanceof AbstractMaidContainerGui<?>)) return "-";
        StringBuilder flags = new StringBuilder();
        for (int i = 0; i < 3; i++) flags.append(toggle(gui, i).isStateTriggered() ? '1' : '0');
        return flags + "/" + find(gui, ScheduleButton.class, w -> true).getScheduleTransText();
    }

    private static void pick(Screen gui) {
        if (gui instanceof ChairModelGui chair) {
            pickChair(chair, 2);
            return;
        }
        var models = CustomPackLoader.MAID_MODELS.getPackList().getFirst().getModelList();
        for (int i = 0; i < Math.min(11, models.size()); i++) {
            var info = models.get(i);
            if (info.getEasterEgg() != null || info.getModelId().toString().equals("touhou_little_maid:hakurei_reimu")) continue;
            int x = gui.width / 2 - 58 + 20 * i;
            press(gui, find(gui, TouhouImageButton.class, w -> w.getX() == x && w.getY() == gui.height / 2 - 61
                    && w.getWidth() == 15 && w.getHeight() == 24));
            System.out.println("TLM_SWITCH model " + info.getModelId());
            return;
        }
        throw new AssertionError("No alternate model on first row");
    }

    // END_CLIENT_TICK runs after vanilla handles the keys: a manual continueDestroyBlock here
    // would be cancelled on the following tick. Hold attack and let vanilla drive every stage.
    private boolean mine(Minecraft mc) {
        var state = mc.level.getBlockState(POS);
        var attack = mc.options.keyAttack;
        if (ticks > 0 && state.isAir()) {
            attack.setDown(false);
            System.out.println("TLM_SWITCH mining air ticks=" + ticks);
            return true;
        }
        if (mc.gui.screen() != null || mc.gameMode.getPlayerMode() != GameType.SURVIVAL
                || !mc.player.getMainHandItem().isEmpty() || !mc.mouseHandler.isMouseGrabbed()
                || !(mc.level.getBlockEntity(POS) instanceof BlockEntityModelSwitcher)
                || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                || !POS.equals(hit.getBlockPos()) || (ticks > 1 && !mc.gameMode.isDestroying())) {
            attack.setDown(false);
            throw new AssertionError("Mining interrupted at tick " + ticks + ": " + state + " hit=" + mc.hitResult
                    + " pos=" + mc.player.position() + " grabbed=" + mc.mouseHandler.isMouseGrabbed()
                    + " hand=" + mc.player.getMainHandItem() + " mode=" + mc.gameMode.getPlayerMode());
        }
        if (ticks++ == 0) {
            miningStage = -1;
            System.out.println("TLM_SWITCH mining start survival empty hand face=" + hit.getDirection()
                    + " step=" + state.getDestroyProgress(mc.player, mc.level, POS));
            attack.setDown(true);
        } else if (mc.gameMode.getDestroyStage() != miningStage) {
            miningStage = mc.gameMode.getDestroyStage();
            System.out.println("TLM_SWITCH mining stage=" + miningStage + " ticks=" + ticks);
        }
        return false;
    }

    @Override
    public void tick(Minecraft mc) {
        if (action == null || mc.player == null || mc.level == null || mc.gameMode == null) return;
        var player = mc.player;
        var hand = player.getMainHandItem();
        boolean retained = action.startsWith("LOOK_OLD ");
        var screen = retained ? appearancePage : mc.gui.screen();
        var args = (retained ? action.substring(9) : action).split(" ");
        if (retained && ticks == 0) {
            if (screen == null || screen == mc.gui.screen() || !(player.containerMenu instanceof AbstractMaidContainer current)
                    || current.containerId == appearanceMenu.containerId || current.getMaid() != appearanceMenu.getMaid()) {
                throw new AssertionError("Expected a new container for the same maid");
            }
            System.out.println("TLM_LOOK retained=" + screen.getClass().getSimpleName() + " source="
                    + appearanceMenu.containerId + " current=" + current.containerId + " input=" + args[0]);
        }
        var block = mc.level.getBlockEntity(POS) instanceof BlockEntityModelSwitcher b ? b : null;
        switch (args[0]) {
            case "ICONS", "ICON_CLICK", "ICON_KEY", "ICON_SCROLL" -> {
                if (!(screen instanceof MaidModelGui || screen instanceof ModelSwitcherModelGui || screen instanceof ChairModelGui)
                        || mc.gui.overlay() != null || ++ticks < 6) return;
                var box = find(screen, Checkbox.class, b -> true);
                if (box.getX() < 0 || box.getX() + box.getWidth() > screen.width / 2 - 78 || box.getY() < 0
                        || box.getY() + box.getHeight() >= screen.height / 2 - 70) throw new AssertionError("Checkbox overflow");
                if (args[0].equals("ICON_SCROLL")) {
                    if (!screen.mouseScrolled(screen.width / 2.0 + 50, screen.height / 2.0, 0, Integer.parseInt(args[1]))) {
                        throw new AssertionError("Model scroll not handled");
                    }
                } else if (!args[0].equals("ICONS")) {
                    boolean before = box.selected();
                    if (args[0].equals("ICON_CLICK")) press(screen, box);
                    else {
                        screen.setFocused(box);
                        screen.keyPressed(new KeyEvent(GLFW.GLFW_KEY_SPACE, 0, 0));
                    }
                    if (before == box.selected()) throw new AssertionError("Cache toggle not handled");
                } else {
                    String report = "TLM_ICONS " + args[1] + " " + screen.getClass().getSimpleName() + " " + box.selected()
                            + " " + CustomPackLoader.generation() + " " + liveIcons + " " + bakedIcons + " " + reusedIcons
                            + " " + livePreview + " " + box.getMessage().getString();
                    action = null;
                    Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                            ignored -> System.out.println(report));
                    return;
                }
            }
            case "LOOK_KEEP" -> {
                if (screen == null || ++ticks < 5 || mc.hasShiftDown()) return;
                if (!(player.containerMenu instanceof AbstractMaidContainer menu) || menu.getMaid() != mc.level.getEntity(MAID)) {
                    throw new AssertionError("Missing first maid");
                }
                appearancePage = screen;
                appearanceMenu = menu;
            }
            case "LOOK_REQUEST" -> {
                if (++ticks < 5 || !(mc.level.getEntity(args[1].equals("2") ? MAID2 : MAID) instanceof EntityMaid maid)) return;
                int id = maid.getId();
                int source = Integer.parseInt(args[2]);
                if (args[3].equals("voice")) {
                    ClientPlayNetworking.send(new SetMaidSoundIdPackage(id, source, "littlemaid_peco"));
                } else {
                    ClientPlayNetworking.send(new MaidModelPackage(id, source, Identifier.parse("bound_test:sample"), Optional.of("littlemaid_peco")));
                }
            }
            case "LOOK_VIEW" -> {
                if (++ticks < 7 || !(mc.level.getEntity(MAID) instanceof EntityMaid a)
                        || !(mc.level.getEntity(MAID2) instanceof EntityMaid b)) return;
                System.out.println("TLM_LOOK view " + a.getId() + "/" + b.getId() + " " + a.isOwnedBy(player) + "/"
                        + b.isOwnedBy(player) + " " + a.getModelId() + "/" + a.getSoundPackId() + " "
                        + b.getModelId() + "/" + b.getSoundPackId());
            }
            case "EMPTY_SLOT" -> {
                if (screen != null) return;
                // A first-time player receives the starter slab in slot zero. Do not discard it.
                player.getInventory().setSelectedSlot(1);
                if (!player.getMainHandItem().isEmpty()) throw new AssertionError("Expected empty slot 1");
            }
            case "BIND", "BIND2" -> {
                UUID target = args[0].equals("BIND2") ? MAID2 : MAID;
                if (screen != null || !hand.is(InitItems.MODEL_SWITCHER) || player.isSecondaryUseActive()
                        || !(mc.level.getEntity(target) instanceof EntityMaid maid) || !maid.isOwnedBy(player)
                        || player.distanceToSqr(maid) > 9) return;
                mc.gameMode.interact(player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "ITEM" -> {
                if (screen != null || !hand.is(InitItems.MODEL_SWITCHER)) return;
                var data = hand.get(InitDataComponent.STORAGE_DATA_TAG);
                var bound = data == null ? null : data.read(BlockEntityModelSwitcher.ENTITY_UUID, UUIDUtil.CODEC).orElse(null);
                System.out.println("TLM_SWITCH input " + action);
                System.out.println("TLM_SWITCH item " + bound);
                action = null;
                return;
            }
            case "WATCH_ITEM" -> {
                if (screen != null || args.length != 2 || !(mc.level.getEntity(UUID.fromString(args[1]))
                        instanceof net.minecraft.world.entity.LivingEntity)) return;
                var watched = mc.level.getEntity(UUID.fromString(args[1]));
                if (!(watched instanceof net.minecraft.world.entity.LivingEntity living)) return;
                var data = living.getMainHandItem().get(InitDataComponent.STORAGE_DATA_TAG);
                var bound = data == null ? null : data.read(BlockEntityModelSwitcher.ENTITY_UUID, UUIDUtil.CODEC).orElse(null);
                System.out.println("TLM_SWITCH input " + action);
                System.out.println("TLM_SWITCH watch-item " + bound);
                action = null;
                return;
            }
            case "PLACE" -> {
                var data = hand.get(InitDataComponent.STORAGE_DATA_TAG);
                var bound = data == null ? null : data.read(BlockEntityModelSwitcher.ENTITY_UUID, UUIDUtil.CODEC).orElse(null);
                if (screen != null || !hand.is(InitItems.MODEL_SWITCHER) || data == null
                        || !(MAID.equals(bound) || MAID2.equals(bound))
                        || player.getDirection() != Direction.SOUTH || player.distanceToSqr(Vec3.atCenterOf(POS)) > 12
                        || !mc.level.getBlockState(POS).isAir() || mc.level.getBlockState(POS.below()).isAir()) return;
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(POS), Direction.UP, POS.below(), false);
                var result = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
                System.out.println("TLM_SWITCH place result=" + result + " state=" + mc.level.getBlockState(POS)
                        + " below=" + mc.level.getBlockState(POS.below()) + " hand=" + hand.getCount()
                        + " pos=" + player.position() + " dir=" + player.getDirection());
            }
            case "BREAK" -> {
                if (!mine(mc)) return;
            }
            case "OPEN" -> {
                if (screen != null || !hand.isEmpty() || block == null || !MAID.equals(block.getUuid())
                        || player.distanceToSqr(Vec3.atCenterOf(POS)) > 12) {
                    if (++ticks == 60) System.out.println("TLM_SWITCH waiting screen=" + screen + " hand=" + hand
                            + " uuid=" + (block == null ? null : block.getUuid()) + " player=" + player.position());
                    return;
                }
                Direction face = player.getX() > 16 ? Direction.EAST : Direction.NORTH;
                var hit = new BlockHitResult(Vec3.atCenterOf(POS).relative(face, 0.5), face, POS, false);
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            }
            case "CLOSED" -> {
                if (screen != null || ++ticks < 6) return;
            }
            case "TASK_LANGUAGE" -> {
                var manager = mc.getLanguageManager();
                if (manager.getLanguage(args[1]) == null) throw new AssertionError(action);
                if (languageReload == null && !manager.getSelected().equals(args[1])) {
                    manager.setSelected(args[1]);
                    mc.options.languageCode = args[1];
                    languageReload = mc.reloadResourcePacks();
                }
                if (languageReload != null) {
                    if (!languageReload.isDone() || mc.gui.overlay() != null) return;
                    languageReload.join();
                    languageReload = null;
                }
                if (!manager.getSelected().equals(args[1])) throw new AssertionError(action);
            }
            case "TASK_LOCK_VIEW" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                // Exercise the disabled icon on the last page, for this screen only.
                MaidTaskEnableEvent.CALLBACK.register(event -> {
                    if (mc.gui.screen() == gui && event.getTargetTask().getUid().equals(IdentifierUtil.modLoc("extinguishing"))) {
                        event.setCanceled(true);
                    }
                });
                for (int i = 0; i < 2; i++) press(gui, find(gui, TouhouImageButton.class, w -> w.getWidth() == 71));
            }
            case "TASK_PAGE" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                if (!gui.isTaskListOpen() || gui.getMenu() != player.containerMenu) throw new AssertionError("Unbound list");
                var first = find(gui, TaskButton.class, b -> true);
                switch (args[1]) {
                    case "UP", "DOWN" -> {
                        if (!gui.mouseScrolled(first.getX() + 10, first.getY() + 10, 0, args[1].equals("UP") ? 1 : -1)) {
                            throw new AssertionError("Task scroll rejected");
                        }
                    }
                    case "NEXT", "PREV" -> {
                        var arrows = gui.children().stream().filter(TouhouImageButton.class::isInstance)
                                .map(TouhouImageButton.class::cast).filter(w -> w.visible && w.active && w.getWidth() == 16
                                        && w.getHeight() == 13 && w.getX() < first.getX() + first.getWidth())
                                .sorted(Comparator.comparingInt(AbstractWidget::getX)).toList();
                        if (arrows.size() != 2) throw new AssertionError("Task arrows: " + arrows);
                        press(gui, arrows.get(args[1].equals("NEXT") ? 1 : 0));
                    }
                    case "READ" -> { }
                    default -> throw new AssertionError(action);
                }
                var buttons = gui.children().stream().filter(TaskButton.class::isInstance).map(TaskButton.class::cast)
                        .filter(b -> b.visible && b.active).sorted(Comparator.comparingInt(AbstractWidget::getY)).toList();
                int bottom = 0;
                for (var b : buttons) {
                    if (b.getY() < bottom || b.getX() < 0 || b.getX() + b.getWidth() > gui.width
                            || b.getY() + b.getHeight() > gui.height) throw new AssertionError("Clipped or overlapping row");
                    bottom = b.getY() + b.getHeight();
                    var label = b.getTask().getName();
                    System.out.println("TLM_ROW " + b.getTask().getUid() + " " + mc.font.width(label) + " " + label.getString());
                }
                System.out.println("TLM_ROWS " + buttons.size() + " menu=" + gui.getMenu().containerId);
            }
            case "TASK_LABEL" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                var task = gui.getMaid().getTask();
                if (!task.getUid().equals(IdentifierUtil.modLoc(args[1]))) return;
                var label = task.getName();
                var button = find(gui, TouhouImageButton.class, b -> b.getWidth() == 71);
                var row = find(gui, TaskButton.class, b -> b.getTask().getUid().equals(task.getUid()));
                System.out.println("TLM_LABEL " + mc.getLanguageManager().getSelected() + " " + args[1] + " "
                        + mc.font.width(label) + " " + button.getX() + " " + button.getY() + " "
                        + row.getX() + " " + row.getY() + " " + label.getString());
            }
            case "TASK_LIST", "TASK_TAB", "TASK_CLICK", "TASK_PREVIOUS" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                if (gui.getMenu() != player.containerMenu) throw new AssertionError("Unbound task screen");
                if (args[0].equals("TASK_TAB")) {
                    press(gui, gui.children().stream().filter(MaidTabButton.class::isInstance)
                            .map(MaidTabButton.class::cast).toList().get(1));
                } else if (args[0].equals("TASK_LIST")) {
                    if (!gui.isTaskListOpen()) press(gui, find(gui, TouhouImageButton.class, w -> w.getWidth() == 71));
                } else {
                    var page = args[0].equals("TASK_PREVIOUS") ? previousPage : gui;
                    if (page != gui && (page.getMaid() != gui.getMaid() || page.getMenu().containerId == gui.getMenu().containerId)) {
                        throw new AssertionError("Expected an earlier menu on the same maid");
                    }
                    press(page, find(page, TaskButton.class, w -> w.getTask().getUid().equals(IdentifierUtil.modLoc(args[1]))));
                    System.out.println("TLM_TASK_CLICK " + args[1] + " menu=" + page.getMenu().containerId
                            + " active=" + gui.getMenu().containerId + " local=" + page.getMaid().getTask().getUid());
                    previousPage = null;
                }
            }
            case "TASK_REQUEST" -> {
                var target = mc.level.getEntity(args[1].equals("2") ? MAID2 : MAID);
                if (!(target instanceof EntityMaid maid)) return;
                ClientPlayNetworking.send(new MaidTaskPackage(maid.getId(), player.containerMenu.containerId,
                        IdentifierUtil.modLoc(args[2])));
            }
            case "TASK_STATE" -> {
                if (++ticks < 10 || !(mc.level.getEntity(MAID) instanceof EntityMaid first)
                        || !(mc.level.getEntity(MAID2) instanceof EntityMaid second)) return;
                System.out.println("TLM_TASK_VIEW " + first.getId() + "/" + second.getId() + " "
                        + first.isOwnedBy(player) + "/" + second.isOwnedBy(player) + " "
                        + first.getTask().getUid().getPath() + "/" + second.getTask().getUid().getPath());
            }
            case "TARGET_EDIT", "TARGET_OLD" -> {
                if (!(screen instanceof AttackTaskConfigGui gui) || ++ticks < 5) return;
                if (gui.getMenu() != player.containerMenu) throw new AssertionError("Unbound editor");
                var page = gui;
                if (args[0].equals("TARGET_OLD")) {
                    if (!(previousPage instanceof AttackTaskConfigGui old) || old.getMaid() != gui.getMaid()
                            || old.getMenu().containerId == gui.getMenu().containerId) throw new AssertionError("Old editor");
                    previousPage = null;
                    page = old;
                }
                if (args[1].equals("close")) {
                    page.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ESCAPE, 0, 0));
                } else if (args[1].equals("main")) {
                    press(page, page.children().stream().filter(MaidTabButton.class::isInstance)
                            .map(MaidTabButton.class::cast).findFirst().orElseThrow());
                } else {
                    int offset = switch (args[1]) {
                        case "next" -> 159;
                        case "previous" -> 125;
                        default -> throw new AssertionError(action);
                    };
                    MenuProbe.click(page, find(page, MonsterListButton.class, w -> true), offset);
                }
                System.out.println("TLM_TARGET_EDIT " + args[1] + " menu=" + page.getMenu().containerId
                        + " current=" + gui.getMenu().containerId + " cow=" + page.getAttackGroups().get(Identifier.withDefaultNamespace("cow")));
            }
            case "TARGET_REQUEST" -> {
                if (++ticks < 5 || !(mc.level.getEntity(args[1].equals("2") ? MAID2 : MAID) instanceof EntityMaid maid)) return;
                int id = maid.getId();
                int source = Integer.parseInt(args[3]);
                switch (args[2]) {
                    case "clear" -> ClientPlayNetworking.send(new SetAttackListPackage(id, source, Map.of()));
                    case "main" -> ClientPlayNetworking.send(new ToggleTabPackage(id, source, TabIndex.MAIN));
                    case "refresh" -> ClientPlayNetworking.send(new RefreshMaidBrainPackage(id, source));
                    default -> throw new AssertionError(action);
                }
            }
            case "TARGET_VIEW" -> {
                if (++ticks < 10 || !(mc.level.getEntity(MAID) instanceof EntityMaid first)
                        || !(mc.level.getEntity(MAID2) instanceof EntityMaid second)) return;
                var a = ((AttachmentTarget) first).getAttached(InitDataAttachment.ATTACK_LIST);
                var b = ((AttachmentTarget) second).getAttached(InitDataAttachment.ATTACK_LIST);
                if (a == null || b == null) return;
                var cow = Identifier.withDefaultNamespace("cow");
                System.out.println("TLM_TARGET_VIEW " + first.getId() + "/" + second.getId() + " "
                        + first.isOwnedBy(player) + "/" + second.isOwnedBy(player) + " "
                        + a.attackGroups().get(cow) + "/" + b.attackGroups().get(cow) + " "
                        + (screen instanceof AttackTaskConfigGui gui ? gui.getAttackGroups().get(cow) : "-"));
            }
            case "CFG", "CFG_REMEMBER", "CFG_PREVIOUS" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                if (gui.getMenu() != player.containerMenu || gui.getMaid() != mc.level.getEntity(MAID)) {
                    throw new AssertionError("Unbound configuration menu");
                }
                if (args[0].equals("CFG_REMEMBER")) {
                    previousPage = gui;
                } else if (args[0].equals("CFG_PREVIOUS")) {
                    if (previousPage.getMaid() != gui.getMaid() || previousPage.getMenu().containerId == gui.getMenu().containerId) {
                        throw new AssertionError("Expected a reopened menu for the same maid");
                    }
                    configure(previousPage, args[1]);
                    previousPage = null;
                } else configure(gui, args[1]);
            }
            case "CFG_STATE" -> {
                if (++ticks < 10 || !(mc.level.getEntity(MAID) instanceof EntityMaid maid)) return;
                System.out.println("TLM_CFG " + (screen == null ? "none" : screen.getClass().getSimpleName())
                        + " id=" + maid.getId() + " owned=" + maid.isOwnedBy(player) + " flags="
                        + (maid.isHomeModeEnable() ? 1 : 0) + (maid.isPickup() ? 1 : 0) + (maid.isRideable() ? 1 : 0)
                        + (maid.getConfigManager().isShowBackpack() ? 1 : 0) + "/" + maid.getSchedule()
                        + " ui=" + controls(screen));
            }
            case "MAID_STATE" -> {
                if (++ticks < 10 || !(mc.level.getEntity(MAID) instanceof EntityMaid maid)) return;
                var used = screen == null ? "-" : screen.children().stream().filter(SoundPackButton.class::isInstance)
                        .map(SoundPackButton.class::cast).filter(SoundPackButton::isUse)
                        .map(b -> Integer.toString((b.getY() - (screen.height / 2 - 91)) / 45)).toList().toString();
                System.out.println("TLM_MAID state " + (screen == null ? "none" : screen.getClass().getSimpleName())
                        + " menu=" + player.containerMenu.getClass().getSimpleName() + " mode=" + mc.gameMode.getPlayerMode()
                        + " x=" + player.getX() + " target=" + maid.getX() + " owned=" + maid.isOwnedBy(player)
                        + " sleeping=" + maid.isSleeping() + " id=" + maid.getId() + " profile=" + maid.getModelId()
                        + "/" + maid.getSoundPackId() + " used=" + used);
            }
            case "MAID_ESCAPE" -> {
                if (!(screen instanceof MaidModelGui || screen instanceof MaidSoundPackGui || screen instanceof CheckSchedulePosGui
                        || screen instanceof ModelDownloadGui || screen instanceof AbstractModelDetailsGui<?, ?>)) return;
                screen.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            }
            case "MAID_DOWNLOAD" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                press(gui, find(gui, MaidDownloadButton.class, w -> true));
            }
            case "MAID_BAUBLE" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                if (gui.getMenu() != player.containerMenu) throw new AssertionError("Unbound maid menu");
                press(gui, find(gui, BaubleButton.class, w -> true));
            }
            case "FURNACE_PAGE" -> {
                if (!(screen instanceof MaidSoundPackGui gui) || ++ticks < 5) return;
                mc.options.showSubtitles().set(true);
                press(gui, find(gui, Button.class, b -> b.getX() == (gui.width - 400) / 2 + 381
                        && b.getMessage().getString().equals(">")));
                var sample = find(gui, SoundElementButton.class, b -> b.getSoundEvent().equals(IdentifierUtil.modLoc("maid.mode.furnace")));
                var clips = CustomSoundLoader.getSoundCache("littlemaid_peco").buffers().get(sample.getSoundEvent());
                int gap = sample.getWidth() - 20 - mc.font.width(sample.getMessage()) - mc.font.width(clips.size() + "♫");
                System.out.println("TLM_FURNACE page label=" + sample.getMessage().getString() + " clips=" + clips.size() + " gap=" + gap);
            }
            case "FURNACE_PLAY" -> {
                if (!(screen instanceof MaidSoundPackGui gui) || ++ticks < 5) return;
                var sample = find(gui, SoundElementButton.class, b -> b.getMessage().getString().equals("熔炉"));
                SoundEventListener listener = (sound, event, range) -> {
                    if (sound instanceof MaidSoundInstance preview && preview.isTestSound()
                            && MAID.equals(preview.getMaid().getUUID()) && sound.getIdentifier().equals(sample.getSoundEvent())) {
                        System.out.println("TLM_FURNACE subtitle=" + event.getSubtitle().getString() + " pack=" + preview.getId());
                    }
                };
                mc.getSoundManager().addListener(listener);
                try {
                    press(gui, sample);
                } finally {
                    mc.getSoundManager().removeListener(listener);
                }
            }
            case "SUBTITLES_OFF" -> mc.options.showSubtitles().set(false);
            case "VOICE_PREVIEW" -> {
                if (!(screen instanceof MaidSoundPackGui gui) || ++ticks < 5) return;
                var sample = find(gui, SoundElementButton.class, w -> true);
                System.out.println("TLM_MAID sample " + sample.getSoundEvent());
                press(gui, sample);
            }
            case "MAID_OPEN", "MAID_OPEN2" -> {
                UUID target = args[0].equals("MAID_OPEN2") ? MAID2 : MAID;
                if (screen != null || !hand.isEmpty() || !(mc.level.getEntity(target) instanceof EntityMaid maid)
                        || !maid.isOwnedBy(player) || player.distanceToSqr(maid) > 9) {
                    if (++ticks == 60) System.out.println("TLM_MAID waiting screen=" + screen + " hand=" + hand
                            + " player=" + player.position() + " target=" + mc.level.getEntity(target));
                    return;
                }
                mc.gameMode.interact(player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "HOME_BLUR" -> {
                if (screen != null) return;
                System.out.println("TLM_HOME blur=" + mc.options.getMenuBackgroundBlurriness());
            }
            case "HOME_SLOT" -> {
                if (screen != null) return;
                player.getInventory().setSelectedSlot(1);
                if (!hand.is(InitItems.KAPPA_COMPASS) || ++ticks < 6) return;
            }
            case "HOME_MARK" -> {
                if (screen != null || !hand.is(InitItems.KAPPA_COMPASS) || player.isSecondaryUseActive()) return;
                var top = new BlockPos(Integer.parseInt(args[1]), 80, 9);
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(top), Direction.UP, top.below(), false);
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            }
            case "HOME_CLEAR", "HOME_WRITE" -> {
                if (screen != null || !hand.is(InitItems.KAPPA_COMPASS) || !(mc.level.getEntity(MAID) instanceof EntityMaid maid)
                        || player.distanceToSqr(maid) > 9) return;
                boolean clear = args[0].equals("HOME_CLEAR");
                mc.options.keyShift.setDown(clear);
                if (player.isSecondaryUseActive() != clear || ++ticks < 5) return;
                mc.gameMode.interact(player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
                mc.options.keyShift.setDown(false);
            }
            case "HOME_RETURN", "HOME_REMEMBER" -> {
                if (!(screen instanceof CheckSchedulePosGui warning) || ++ticks < 5) return;
                if (args[0].equals("HOME_REMEMBER")) oldWarning = warning;
                else button(warning, "button.touhou_little_maid.maid.return");
            }
            case "HOME_PREVIOUS" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                if (gui.getMenu() != player.containerMenu) throw new AssertionError("Unbound menu");
                button(oldWarning, "button.touhou_little_maid.maid.return");
                oldWarning = null;
            }
            case "HOME_STATE" -> {
                if (++ticks < 10) return;
                int id = player.containerMenu instanceof AbstractMaidContainer menu ? menu.getMaid().getId() : -1;
                System.out.println("TLM_HOME_CLIENT screen=" + (screen == null ? "none" : screen.getClass().getSimpleName())
                        + " menu=" + player.containerMenu.containerId + " target=" + id
                        + " shown=" + (screen instanceof AbstractMaidContainerGui<?> gui ? gui.getMaid().getId() : -1));
            }
            case "MAID_SKIN", "MAID_SOUND" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui) || ++ticks < 5) return;
                int offset = args[0].equals("MAID_SKIN") ? 66 : 76;
                press(gui, find(gui, TouhouImageButton.class, w -> w.getWidth() == 9 && w.getHeight() == 9
                        && w.getX() == gui.width / 2 - offset && w.getY() == gui.height / 2 - 114));
            }
            case "MODEL_PACK" -> {
                if (!(screen instanceof MaidModelGui gui) || ++ticks < 5) return;
                var packs = CustomPackLoader.MAID_MODELS.getPackList();
                var pack = packs.stream().filter(p -> p.getModelList().getFirst().getModelId().toString().equals(args[1]))
                        .findFirst().orElseThrow(() -> new AssertionError("Missing pack for " + args[1]));
                int index = packs.indexOf(pack);
                if (index >= 7) throw new AssertionError("Fixture not on first page");
                int x = gui.width / 2 - 48 + 28 * index;
                if (gui.children().stream().noneMatch(w -> w instanceof TouhouImageButton b && b.getX() == x
                        && b.getY() == gui.height / 2 - 108 && b.getWidth() == 28 && b.getHeight() == 31)) {
                    press(gui, find(gui, ImageButtonWithId.class, w -> w.getIndex() == index && w.getX() == x));
                }
                find(gui, TouhouImageButton.class, w -> w.getX() == x && w.getY() == gui.height / 2 - 108
                        && w.getWidth() == 28 && w.getHeight() == 31);
                System.out.println("TLM_MAID pack " + args[1] + " tab=" + index + " voice="
                        + pack.getModelList().getFirst().getUseSoundPackId());
            }
            case "APPLY_BOUND" -> {
                if (!(screen instanceof MaidModelGui gui) || ++ticks < 5) return;
                press(gui, find(gui, TouhouImageButton.class, w -> w.getX() == gui.width / 2 - 58
                        && w.getY() == gui.height / 2 - 61 && w.getWidth() == 15 && w.getHeight() == 24));
            }
            case "APPLY_MODEL" -> {
                if (!(screen instanceof MaidModelGui gui) || ++ticks < 5) return;
                pick(gui);
            }
            case "SELECT_SOUND", "APPLY_SOUND" -> {
                if (!(screen instanceof MaidSoundPackGui gui) || ++ticks < 5) return;
                if (args[0].equals("APPLY_SOUND")) {
                    button(gui, "gui.touhou_little_maid.custom_sound.pack.apply");
                } else {
                    int index = java.util.List.copyOf(CustomSoundLoader.CACHE.keySet()).indexOf(args[1]);
                    if (index < 0) throw new AssertionError("Missing sound pack " + args[1]);
                    System.out.println("TLM_MAID selecting " + args[1] + " index=" + index);
                    press(gui, find(gui, SoundPackButton.class, w -> w.getY() == gui.height / 2 - 91 + 45 * index));
                }
            }
            case "SEE_PROFILE" -> {
                if (!(mc.level.getEntity(MAID) instanceof EntityMaid maid) || ++ticks < 5) return;
                if (!maid.getModelId().equals(args[1]) || !maid.getSoundPackId().equals(args[2])) {
                    if (ticks == 60) throw new AssertionError("Got " + maid.getModelId() + "/" + maid.getSoundPackId());
                    return;
                }
            }
            case "WATCH_HURT" -> {
                // Register once per client, without capturing any entity, world or session across reconnects.
                if (!observingVoice) {
                    PlaySoundSourceEvent.CALLBACK.register(event -> {
                        if (event.getSound() instanceof MaidSoundInstance sound && !sound.isTestSound()
                                && event.getName().equals("maid.ai.hurt") && MAID.equals(sound.getMaid().getUUID())) {
                            System.out.println("TLM_SWITCH hurt source " + MAID + " " + sound.getId());
                            checkAudio(event, sound, "TLM_HURT");
                        } else if (event.getSound() instanceof MaidSoundInstance preview && preview.isTestSound()
                                && MAID.equals(preview.getMaid().getUUID())) {
                            System.out.println("TLM_MAID preview source " + preview.getId() + " " + event.getName());
                            if (event.getName().equals("maid.mode.furnace")) checkAudio(event, preview, "TLM_FURNACE");
                        }
                    });
                    observingVoice = true;
                }
            }
            case "CHAIR_OPEN", "CHAIR_SIT" -> {
                if (screen != null || !hand.isEmpty() || !(mc.level.getEntity(CHAIR) instanceof EntityChair chair)
                        || player.distanceToSqr(chair) > 9) return;
                boolean open = args[0].equals("CHAIR_OPEN");
                if (++ticks == 1) mc.options.keyShift.setDown(open);
                if (player.isShiftKeyDown() != open || ticks < 5) return;
                mc.gameMode.interact(player, chair, new EntityHitResult(chair), InteractionHand.MAIN_HAND);
                mc.options.keyShift.setDown(false);
            }
            case "CHAIR_READY", "CHAIR_PICK" -> {
                if (!(screen instanceof ChairModelGui gui) || mc.hasShiftDown() || ++ticks < 5) return;
                if (args.length == 2) pickChair(gui, Integer.parseInt(args[1]));
            }
            case "CHAIR_STATE" -> {
                if (++ticks < 12) return;
                var current = mc.level.getEntity(CHAIR);
                System.out.println("TLM_CHAIR state " + (screen == null ? "none" : screen.getClass().getSimpleName())
                        + " " + mc.gameMode.getPlayerMode() + " x=" + player.getX()
                        + " id=" + (current == null ? -1 : current.getId()));
            }
            case "CHAIR_SEE" -> {
                if (!(mc.level.getEntity(CHAIR) instanceof EntityChair chair)) return;
                String state = chair.getModelId() + " " + chair.getMountedHeight() + " " + chair.isTameableCanRide()
                        + " " + chair.isNoGravity() + " " + chair.getPassengers().size();
                if (!action.equals("CHAIR_SEE " + state)) {
                    if (++ticks == 40) System.out.println("TLM_CHAIR still seeing " + state);
                    return;
                }
            }
            case "CHAIR_CLOSE" -> {
                if (!(screen instanceof ChairModelGui gui)) return;
                gui.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            }
            case "DETAILS" -> {
                if (!(screen instanceof ModelSwitcherModelGui || screen instanceof MaidModelGui || screen instanceof ChairModelGui)) return;
                if (++ticks == 1) {
                    picker = screen;
                    BoardPreview.shift(mc, true, 4, 4);
                }
                if (!mc.hasShiftDown() || ticks < 5) return;
                try {
                    System.out.println("TLM_DETAILS from=" + screen.getClass().getSimpleName() + " shift=" + mc.hasShiftDown());
                    pick(screen);
                } finally {
                    BoardPreview.shift(mc, false, 4, 4);
                }
            }
            case "PAN", "ROTATE", "ZOOM", "FLOOR", "SIDE" -> {
                if (!(screen instanceof AbstractModelDetailsGui<?, ?> gui) || mc.hasShiftDown() || ++ticks < 3) return;
                int x = (gui.width + 132) / 2, y = gui.height / 2;
                switch (args[0]) {
                    case "FLOOR" -> press(gui, find(gui, TouhouImageButton.class, w -> w.getX() == gui.width - 30 && w.getY() == 0));
                    case "SIDE" -> press(gui, find(gui, ModelDetailsButton.class, w -> w.getY() == 17 + 13 * Integer.parseInt(args[1])));
                    case "ZOOM" -> {
                        if (!gui.mouseScrolled(x, y, 0, 3)) throw new AssertionError("Zoom rejected");
                    }
                    default -> {
                        int button = args[0].equals("PAN") ? GLFW.GLFW_MOUSE_BUTTON_RIGHT : GLFW.GLFW_MOUSE_BUTTON_LEFT;
                        var event = new MouseButtonEvent(x, y, new MouseButtonInfo(button, 0));
                        if (!gui.mouseDragged(event, Integer.parseInt(args[1]), Integer.parseInt(args[2]))) {
                            throw new AssertionError("Drag rejected");
                        }
                        gui.mouseReleased(event);
                    }
                }
            }
            case "DETAIL_EXIT" -> {
                if (!(screen instanceof AbstractModelDetailsGui<?, ?> gui) || mc.hasShiftDown() || ++ticks < 5) return;
                press(gui, find(gui, TouhouImageButton.class, w -> w.getX() == gui.width - 15 && w.getY() == 0));
            }
            case "RETURN" -> {
                if (!(screen instanceof AbstractModelDetailsGui<?, ?> gui) || mc.hasShiftDown() || ++ticks < 5) return;
                press(gui, find(gui, TouhouImageButton.class, w -> w.getX() == gui.width - 45 && w.getY() == 0));
                var now = mc.gui.screen();
                System.out.println("TLM_DETAILS returned=" + (now == null ? "none" : now.getClass().getSimpleName())
                        + " same=" + (now == picker) + " shift=" + mc.hasShiftDown());
            }
            case "BACK_TO_MAID" -> {
                if (screen instanceof MaidModelGui gui) {
                    press(gui, find(gui, TouhouImageButton.class, w -> w.getWidth() == 21 && w.getHeight() == 17));
                } else if (screen instanceof ModelDownloadGui gui) {
                    press(gui, find(gui, Button.class, w -> w.getX() == (gui.width - 420) / 2 + 400
                            && w.getY() == (gui.height - 240) / 2 + 2 && w.getWidth() == 20 && w.getHeight() == 20));
                } else return;
            }
            case "MAID_CLOSE" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui)) return;
                gui.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ESCAPE, 0, 0));
            }
            case "PICK" -> {
                if (!(screen instanceof ModelSwitcherModelGui gui) || ++ticks < 5) return;
                pick(gui);
            }
            default -> {
                if (!(screen instanceof ModelSwitcherGui gui) || block == null) return;
                switch (args[0]) {
                    case "ADD" -> button(gui, "gui.touhou_little_maid.model_switcher.list.add");
                    case "DELETE" -> button(gui, "selectWorld.deleteButton");
                    case "SKIN" -> button(gui, "gui.touhou_little_maid.button.skin");
                    case "NEXT" -> press(gui, find(gui, TouhouImageButton.class,
                            w -> w.getWidth() == 13 && w.getHeight() == 16 && w.getX() > gui.width / 2 + 80));
                    case "ROW", "FASTROW" -> {
                        if (args[0].equals("FASTROW")) type(gui, args[2]);
                        press(gui, find(gui, ImageButtonWithId.class, w -> w.getIndex() == Integer.parseInt(args[1])));
                    }
                    case "NAME" -> type(gui, args[1]);
                    case "SAVE", "FAST" -> {
                        if (args[0].equals("FAST")) type(gui, args[1]);
                        button(gui, "selectWorld.edit.save");
                    }
                    case "TURN" -> press(gui, find(gui, DirectButton.class, w -> true));
                    case "ESC" -> gui.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ESCAPE, 0, 0));
                    case "VIEW" -> {
                        if (++ticks < 7) return;
                        var edit = gui.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst();
                        String field = edit.map(w -> w.getValue() + ":" + find(gui, DirectButton.class, d -> true).getDirection()).orElse("-");
                        var rows = gui.children().stream().filter(ImageButtonWithId.class::isInstance)
                                .map(w -> ((ImageButtonWithId) w).getIndex()).toList();
                        String line = "TLM_SWITCH view " + args[1] + " field=" + field + " rows=" + rows + " live="
                                + block.getInfoList().stream().map(row -> row.getText() + ":" + row.getDirection()).toList();
                        action = null;
                        if (args.length > 2) Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(),
                                1, ignored -> System.out.println(line));
                        else System.out.println(line);
                        return;
                    }
                    default -> throw new AssertionError(action);
                }
            }
        }
        if (retained) {
            appearancePage = null;
            appearanceMenu = null;
        }
        System.out.println("TLM_SWITCH input " + action);
        action = null;
    }
}
