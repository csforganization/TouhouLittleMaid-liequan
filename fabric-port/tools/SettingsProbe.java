package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.client.download.InfoGetManager;
import com.github.tartaricacid.touhoulittlemaid.client.download.pojo.DownloadInfo;
import com.github.tartaricacid.touhoulittlemaid.client.gui.SearchQuery;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.ModelDownloadGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model.AbstractModelGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model.ChairModelGui;
import com.github.tartaricacid.touhoulittlemaid.client.particle.RecallBellParticle;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.resource.pojo.IModelInfo;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.ScreenUtil;
import com.github.tartaricacid.touhoulittlemaid.client.gui.admin.MaidBrowserScreen;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserAction;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidBrowserPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.SyncMaidRangesPackage;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.item.ChefHatScreen;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MaidSideTabButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MaidTabButton;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import me.shedaniel.clothconfig2.api.AbstractConfigEntry;
import me.shedaniel.clothconfig2.gui.AbstractConfigScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.recipe.v1.sync.ClientRecipeSynchronizedEvent;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.dialog.MultiButtonDialogScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.concurrent.LinkedBlockingQueue;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

public class SettingsProbe implements ClientModInitializer {
    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private int delay;
    private int waiting;
    private long captureFrame = -1;
    private int captureFrames;
    private BellWatch watch;
    private ChefHatScreen previousBook;
    private ChefHatScreen lastPath;
    private int tagUpdates = -1;
    private int recipeUpdates;
    private long appearanceRequest;
    private String lastAlternative;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        CommonLifecycleEvents.TAGS_LOADED.register((access, client) -> {
            if (client && tagUpdates >= 0) tagUpdates++;
        });
        ClientRecipeSynchronizedEvent.EVENT.register((mc, sync) -> {
            if (tagUpdates < 0) return;
            if (++recipeUpdates != tagUpdates) throw new AssertionError("Out-of-order recipe synchronization");
            var match = sync.getAllOfType(RecipeType.CRAFTING).stream()
                    .filter(h -> h.id().identifier().toString().equals("summer_market:picnic")).findFirst();
            lastAlternative = match.map(h -> h.value().placementInfo().ingredients().stream()
                    .filter(i -> i.items().count() == 15).findFirst().orElseThrow().items()
                    .map(x -> BuiltInRegistries.ITEM.getKey(x.value()).getPath()).toList().getLast()).orElse("-");
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (message.getContents() instanceof TranslatableContents t) System.out.println("TLM_SETTINGS msg " + t.getKey());
        });
        Thread.startVirtualThread(() -> {
            try (var in = new BufferedReader(new InputStreamReader(System.in))) {
                for (String line; (line = in.readLine()) != null;) commands.add(line);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        System.out.println("TLM_TEST ready");
    }

    private static AbstractConfigEntry<?> entry(AbstractConfigScreen config, String key) {
        if (key.startsWith("maid.") || key.startsWith("chair.") || key.startsWith("misc.") || key.startsWith("global_ai.")) {
            var global = translatedEntry(config, "config.touhou_little_maid." + key);
            if (global == null) throw new AssertionError("Missing global rule " + key);
            return global;
        }
        var entries = config.getCategorizedEntries().values().stream().flatMap(java.util.List::stream).toList();
        // Some player and maid enchantments have the same translated label.
        var exact = entries.stream().filter(e -> e.getFieldName().equals(text(key))).findFirst();
        if (exact.isPresent()) return exact.get();
        return entries.stream().filter(e -> e.getFieldName().getString().equals(text(key).getString())).findFirst().orElseThrow(
                () -> new AssertionError("Missing " + key + " in " + entries.stream().limit(24).map(e -> e.getFieldName().getString()).toList()));
    }

    private static AbstractConfigEntry<?> translatedEntry(AbstractConfigScreen config, String key) {
        return config.getCategorizedEntries().values().stream().flatMap(java.util.List::stream)
                .filter(e -> e.getFieldName().equals(net.minecraft.network.chat.Component.translatable(key)))
                .findFirst().orElse(null);
    }

    private static void dialogButtons(ContainerEventHandler parent, java.util.List<Button> buttons) {
        for (var child : parent.children()) {
            if (child instanceof Button button) buttons.add(button);
            if (child instanceof ContainerEventHandler nested) dialogButtons(nested, buttons);
        }
    }

    private static void click(Button button) {
        if (!button.active || !button.visible) throw new AssertionError(button.getMessage() + " active=" + button.active + " visible=" + button.visible);
        button.onPress(new MouseButtonInfo(0, 0));
    }

    private MaidBrowserPackage previousPage;

    static Object field(Object obj, String name) {
        for (Class<?> owner = obj.getClass(); owner != null; owner = owner.getSuperclass()) {
            try {
                var f = owner.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException missing) {
                // Try parent screens.
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        }
        throw new AssertionError("Missing field " + name);
    }

    private Object lastDirectory;

    private static MaidBrowserPackage browserPage(MaidBrowserScreen screen) {
        try {
            var f = MaidBrowserScreen.class.getDeclaredField("page");
            f.setAccessible(true);
            return (MaidBrowserPackage) f.get(screen);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void press(net.minecraft.client.gui.screens.Screen screen, String label) {
        var buttons = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.visible && b.active).toList();
        var target = buttons.stream().filter(b -> b.getMessage().getString().startsWith(label)).findFirst().orElseThrow(
                () -> new AssertionError(label + " not in " + buttons.stream().map(b -> b.getMessage().getString()).toList()));
        var event = new MouseButtonEvent(target.getX() + target.getWidth() / 2.0, target.getY() + target.getHeight() / 2.0,
                new MouseButtonInfo(0, 0));
        if (!screen.mouseClicked(event, false)) throw new AssertionError("Ignored click " + label);
        screen.mouseReleased(event);
    }

    private java.util.List<DownloadInfo> originalPacks;

    private static void mouse(Screen screen, double x, double y) {
        var event = new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0));
        if (!screen.mouseClicked(event, false)) throw new AssertionError("Click ignored at " + x + "," + y);
        screen.mouseReleased(event);
    }

    private static void type(Screen screen, String key, String value) {
        var input = (EditBox) field(screen, key);
        if (!input.isVisible()) throw new AssertionError("Not visible " + key);
        mouse(screen, input.getX() + 5, input.getY() + 6);
        input.setValue("");
        // Real events, including an edit away from the end, must work without clicking again.
        for (int c : value.codePoints().toArray()) {
            if (!screen.charTyped(new CharacterEvent(c))) throw new AssertionError("Lost input in " + key);
        }
        if (value.length() > 2) {
            screen.keyPressed(new KeyEvent(263, 0, 0));
            screen.charTyped(new CharacterEvent('X'));
            screen.keyPressed(new KeyEvent(259, 0, 0));
        }
        input = (EditBox) field(screen, key);
        if (!input.isFocused() || !input.getValue().equals(value)
                || value.length() > 2 && input.getCursorPosition() != value.length() - 1) {
            throw new AssertionError("Editor reset " + input.getValue() + " cursor=" + input.getCursorPosition());
        }
    }

    /** Inspect the engine's real pending and active world particles, without a production test hook. */
    private static final class BellWatch {
        private final int expected;
        private final String shot;
        private final int frame;
        private int peak, last = -1, frames;
        private boolean ended, captured, sawBell, sawPhoto, moved;
        private double origin;
        private long start, lastFrame = -1;

        private BellWatch(String[] args) {
            expected = Integer.parseInt(args[1]);
            shot = args[2];
            frame = Integer.parseInt(args[3]);
        }

        void observe(Minecraft mc) {
            var particles = new java.util.ArrayList<RecallBellParticle>();
            var engine = mc.particleEngine;
            for (var group : ((java.util.Map<?, ?>) field(engine, "particles")).values()) {
                for (var p : (Iterable<?>) field(group, "particles")) {
                    if (p instanceof RecallBellParticle star && star.isAlive()) particles.add(star);
                }
            }
            for (var p : (Iterable<?>) field(engine, "particlesToAdd")) {
                if (p instanceof RecallBellParticle star) particles.add(star);
            }
            if (particles.isEmpty()) {
                if (peak > 0) ended = true;
                return;
            }
            if (ended || particles.size() > expected) throw new AssertionError("Unexpected/duplicate recall: " + particles.size());
            int age = (int) field(particles.getFirst(), "age");
            if (peak == 0) {
                origin = ((net.minecraft.world.entity.player.Player) field(particles.getFirst(), "source")).getX();
                start = Util.getMillis();
            }
            peak = Math.max(peak, particles.size());
            for (var star : particles) {
                var owner = (net.minecraft.world.entity.player.Player) field(star, "source");
                var sprite = (TextureAtlasSprite) field(star, "sprite");
                String id = sprite.contents().name().toString();
                String part = field(star, "part").toString();
                if (!owner.getGameProfile().name().equals("TlmTest") || owner.level() != mc.level || age >= 27
                        || age != (int) field(star, "age") || !id.equals("touhou_little_maid:" + switch (part) {
                    case "BELL" -> "item/recall_bell";
                    case "PHOTO" -> "item/photo";
                    default -> "recall_star";
                })) throw new AssertionError("Wrong source, age or sprite " + owner + " " + age + " " + id);
                if ((float) field(star, "alpha") <= 0) continue;
                double dx = (double) field(star, "x") - owner.getX();
                double dy = (double) field(star, "y") - owner.getY();
                double dz = (double) field(star, "z") - owner.getZ();
                double d2 = dx * dx + dz * dz;
                if (dy < 0 || dy > 2.4 || d2 > 2 || d2 < 0.08) throw new AssertionError("Not anchored to player " + dx + " " + dy + " " + dz);
                if (part.equals("BELL")) sawBell = true;
                if (part.equals("PHOTO")) sawPhoto = true;
                if (Math.abs(owner.getX() - origin) > 0.5) moved = true;
            }
            if (age == last) return;
            last = age;
            // Several client ticks can share a rendered frame. Capture each distinct frame at
            // most once, including the later first-person photo, then verify the actual image.
            if (age < frame || shot.equals("-") || mc.getFrameTimeNs() == lastFrame) return;
            lastFrame = mc.getFrameTimeNs();
            if (shot.equals("clip")) {
                long elapsed = Util.getMillis() - start;
                if (elapsed < 30) return;
                String file = String.format(java.util.Locale.ROOT, "echo_%04d.png", elapsed);
                Screenshot.grab(mc.gameDirectory, file, mc.gameRenderer.mainRenderTarget(), 1, ignored -> {});
                frames++;
            } else if (shot.equals("bell_flash") || shot.equals("bell_first") || shot.equals("bell_photo")
                    || shot.equals("bell_hidden")) {
                if (age > 23 || age % 2 != 0 || age > 12 && age < 16) return;
                String file = shot + "_frame_" + age + ".png";
                Screenshot.grab(mc.gameDirectory, file, mc.gameRenderer.mainRenderTarget(), 1, ignored -> {});
                frames++;
                captured = true;
            } else if (!captured) {
                Screenshot.grab(mc.gameDirectory, shot + ".png", mc.gameRenderer.mainRenderTarget(), 1, ignored -> {});
                captured = true;
            }
        }

        boolean finish(String mode) {
            if (expected != 0 && !ended) return false;
            boolean complete = mode.equals("interrupted") ? last >= 3 && last < 26 : sawPhoto && last == 26;
            if (expected != peak || peak > 0 && (!sawBell || !complete)
                    || shot.equals("clip") && frames < 6 || !shot.equals("-") && !shot.equals("clip") && !captured
                    || mode.equals("moving") && !moved) {
                throw new AssertionError("Missing/invalid recall effect " + peak + "/" + expected + " " + shot + " " + last + " " + moved);
            }
            System.out.println("TLM_BELL world player=TlmTest count=" + peak + " through=" + last + " shot=" + shot
                    + " frames=" + frames + " moved=" + moved);
            return true;
        }
    }

    protected boolean extraCommand(Minecraft mc, String[] args) {
        throw new AssertionError(String.join(" ", args));
    }

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        if (watch != null) watch.observe(mc);
        String cmd = commands.peek();
        if (cmd != null && cmd.startsWith("BELL_REJOIN ")) {
            if (mc.level != null || mc.getConnection() != null) return;
            int port = Integer.parseInt(cmd.substring("BELL_REJOIN ".length()));
            if (port < 1024 || port == 25565 || port == 25566 || port > 65535) throw new AssertionError(cmd);
            String address = "127.0.0.1:" + port;
            commands.remove();
            var server = new ServerData("Echo Bell test", address, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(address), server, true, null);
            return;
        }
        if (cmd == null || delay-- > 0 || mc.player == null || mc.level == null || mc.gameMode == null) return;
        String[] args = cmd.split(" ");
        var screen = mc.gui.screen();
        if (++waiting % 50 == 0) System.out.println("TLM_SETTINGS waiting " + cmd + " screen=" + screen
                + " hand=" + mc.player.getMainHandItem() + " maids=" + mc.level.getEntitiesOfClass(EntityMaid.class,
                mc.player.getBoundingBox().inflate(8)).stream().map(m -> m.isOwnedBy(mc.player) + ":" + m.getMaidBackpackType().getId()).toList());
        switch (args[0]) {
            case "PINYIN" -> {
                boolean enabled = Boolean.parseBoolean(args[1]);
                for (String key : java.util.List.of("bolilingmeng", "BLLM", "lingmeng", "  LiNgMeNg  ")) {
                    var matcher = new SearchQuery(key);
                    if (matcher.usesPinyin() != enabled || matcher.matches("博丽灵梦") != enabled) {
                        throw new AssertionError("Phonetic lookup " + key + " expected " + enabled);
                    }
                }
                if (!new SearchQuery("灵梦").matches("博丽灵梦") || !new SearchQuery("cook").matches("Cooking")
                        || new SearchQuery("randomxyz").matches("博丽灵梦") || new SearchQuery("mod:path").usesPinyin()) {
                    throw new AssertionError("Literal lookup");
                }
            }
            case "BELL_INVENTORY" -> {
                if (screen != null || !mc.player.getInventory().getItem(5).is(InitItems.RECALL_BELL)
                        || !mc.player.getInventory().getItem(4).is(InitItems.SERVANT_BELL)
                        || !mc.player.getInventory().getItem(17).is(InitItems.IBUKI_GOURD)) return;
                mc.gui.toastManager().clear();
                mc.gui.hud.getChat().clearMessages(false);
                mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
            }
            case "BELL_STYLE" -> {
                boolean hidden = args[1].equals("hidden") || args[1].equals("clip") || args[1].equals("guest");
                mc.options.setCameraType(args[1].equals("clip") || args[1].equals("hidden") || args[1].equals("front")
                        ? CameraType.THIRD_PERSON_FRONT : CameraType.FIRST_PERSON);
                if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
                mc.options.screenEffectScale().set(args[1].equals("off") ? 0.0 : 1.0);
                mc.options.particles().set(switch (args[1]) {
                    case "minimal" -> ParticleStatus.MINIMAL;
                    case "fewer" -> ParticleStatus.DECREASED;
                    default -> ParticleStatus.ALL;
                });
                mc.gui.toastManager().clear();
                mc.gui.hud.getChat().clearMessages(false);
            }
            case "BELL_POWER" -> {
                var current = ((net.fabricmc.fabric.api.attachment.v1.AttachmentTarget) mc.player).getAttached(PowerAttachment.TYPE);
                float limit = PowerAttachment.maximum(mc.player);
                if (current == null || limit != Float.parseFloat(args[1]) || current.get() != Float.parseFloat(args[2])) {
                    if (waiting % 40 == 0) System.out.println("TLM_BELL pending balance "
                            + (current == null ? "-" : current.get()) + " cap=" + limit);
                    return;
                }
                System.out.println("TLM_BELL balance=" + current.get() + " cap=" + limit);
            }
            case "OP_READY" -> {
                // The local Cloth screen stays open until the server sends the actual OP snapshot.
                if (!(screen instanceof com.github.tartaricacid.touhoulittlemaid.compat.cloth.AdminConfigScreen)) return;
            }
            case "MAID_STATUS" -> {
                if (!(screen instanceof AbstractConfigScreen)) return;
                var summary = (net.minecraft.network.chat.Component) field(screen, "summary");
                var values = java.util.Arrays.copyOfRange(args, 2, args.length);
                String expected = text("op.maid_" + args[1], (Object[]) values).getString();
                if (expected.contains("%s") || !summary.getString().equals(expected) || mc.font.width(summary) > (int) field(screen, "w") - 25) {
                    throw new AssertionError("Expected " + expected + ", got " + summary.getString() + " width=" + mc.font.width(summary));
                }
                System.out.println("TLM_METRIC preview " + summary.getString());
            }
            case "POWER_WARNING" -> {
                if (!(screen instanceof AbstractConfigScreen)) return;
                var summary = (net.minecraft.network.chat.Component) field(screen, "summary");
                if (!(summary.getContents() instanceof TranslatableContents translatable)
                        || !translatable.getKey().endsWith(".op.power_reduce")
                        || !summary.getString().contains(args[1])) return;
                if ((int) field(screen, "summaryColor") != com.github.tartaricacid.touhoulittlemaid.client.gui.admin.AdminUi.RED
                        || mc.font.width(summary) > (int) field(screen, "w") - 25) {
                    throw new AssertionError("P warning hidden or truncated: " + summary.getString());
                }
            }
            case "BELL_COST" -> {
                if (!(screen instanceof MaidBrowserScreen browser) || browserPage(browser).pending() != MaidBrowserPackage.RECALL) return;
                var confirm = (Button) field(browser, "bellConfirm");
                if (confirm == null || confirm.active != Boolean.parseBoolean(args[1])) return;
                System.out.println("TLM_BELL confirm=" + confirm.active + " label=" + field(browser, "chargeLabel"));
            }
            case "BELL_DOUBLE" -> {
                if (!(screen instanceof MaidBrowserScreen browser) || (int) field(browser, "waiting") != 0) return;
                var page = browserPage(browser);
                if (page.pending() != MaidBrowserPackage.RECALL) throw new AssertionError("No recall pending");
                press(screen, "确认召回");
                ClientPlayNetworking.send(new MaidBrowserAction(page.token(), MaidBrowserAction.CONFIRM, 0, "", java.util.List.of()));
            }
            case "BELL_WATCH" -> {
                if (watch != null) throw new AssertionError("Overlapping bell watches");
                watch = new BellWatch(args);
            }
            case "BELL_ACTIVE" -> {
                if (watch == null || watch.ended) throw new AssertionError("No active effect");
                if (watch.last < 3) return;
            }
            case "BELL_END" -> {
                if (watch == null) throw new AssertionError("Missing bell watch");
                if (!watch.finish(args.length > 1 ? args[1] : "")) return;
                watch = null;
            }
            case "BELL", "IN_HAND" -> {
                if (screen != null) return;
                var hand = InteractionHand.valueOf(args[1] + "_HAND");
                var stack = mc.player.getItemInHand(hand);
                if (!BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().equals(args[2])) return;
                if (args[0].equals("BELL")) {
                    if (stack.getMaxStackSize() != 1 || !stack.is(InitItems.RECALL_BELL)) throw new AssertionError(cmd);
                    var old = mc.hitResult;
                    try {
                        var eye = mc.player.getEyePosition();
                        mc.hitResult = BlockHitResult.miss(eye, Direction.UP, BlockPos.containing(eye));
                        var use = Minecraft.class.getDeclaredMethod("startUseItem");
                        use.setAccessible(true);
                        use.invoke(mc);
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError(error);
                    } finally {
                        mc.hitResult = old;
                    }
                }
            }
            case "BELL_SCOPE", "BELL_TRY", "BELL_NOTICE" -> {
                if (!(screen instanceof MaidBrowserScreen browser) || (int) field(browser, "waiting") != 0) return;
                var page = browserPage(browser);
                if (page.mode() != MaidBrowserPackage.BELL || page.rows().stream().anyMatch(r -> !r.owner().equals(mc.player.getUUID()))
                        || page.detail().flatMap(MaidBrowserPackage.Detail::ysm).isPresent()) throw new AssertionError("Bad bell scope");
                for (var child : screen.children()) {
                    if (child instanceof Button button && java.util.Set.of("完全删除", "删女仆", "删除物品", "删除", "主人", "返回设置",
                            "登记旧载体", "YSM").contains(button.getMessage().getString())) throw new AssertionError("Admin action");
                }
                if (args[0].equals("BELL_TRY")) {
                    previousPage = page;
                    ClientPlayNetworking.send(new MaidBrowserAction(page.token(), Integer.parseInt(args[1]), Integer.parseInt(args[2]),
                            "", java.util.List.of()));
                } else if (args[0].equals("BELL_NOTICE")) {
                    if (page == previousPage || page.notice().equals("browser.slow")) return;
                    if (!page.notice().equals(args[1]) || page.pending() != MaidBrowserPackage.NONE) throw new AssertionError(cmd);
                } else if (args.length > 1) {
                    var names = field(browser, "directory");
                    if (names == null || ((java.util.List<?>) field(names, "labels")).contains(args[1])) {
                        throw new AssertionError("Unexpected name index");
                    }
                }
                System.out.println("TLM_BELL own rows=" + page.rows().size() + " admin controls absent");
            }
            case "OFFHAND" -> {
                boolean allowed = Boolean.parseBoolean(args[1]);
                var hand = InteractionHand.OFF_HAND;
                var stack = mc.player.getOffhandItem();
                if (screen != null || !stack.is(InitItems.SANAE_GOHEI) || mc.player.getCooldowns().isOnCooldown(stack)
                        || ServerConfig.canFireGohei(hand) != allowed) return;
                var result = mc.gameMode.useItem(mc.player, hand);
                if (result.consumesAction() != allowed) throw new AssertionError("Wrong prediction " + cmd);
            }
            case "TREE" -> {
                var tree = mc.player.connection.getCommands().getRoot();
                if (tree.getChild("help") == null || (tree.getChild("tlm") != null) != args[1].equals("op")) return;
            }
            case "RANGES" -> {
                var expected = new SyncMaidRangesPackage(Integer.parseInt(args[1]), 6, 6, 48);
                if (!SyncMaidRangesPackage.display().equals(expected)) return;
                if (SyncMaidRangesPackage.configured().work() != 12) throw new AssertionError("Local range overwritten");
            }
            case "ADMIN" -> {
                if (screen != null) return;
                mc.player.connection.sendCommand("tlm admin");
            }
            case "CLEAR_TOASTS" -> mc.gui.toastManager().clear();
            case "SHIFT_MAID" -> {
                if (screen != null || !mc.player.getMainHandItem().isEmpty()) return;
                var maid = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(4)).stream()
                        .filter(m -> m.isOwnedBy(mc.player)).findFirst().orElse(null);
                if (maid == null) return;
                mc.options.keyShift.setDown(true);
                if (!mc.player.isShiftKeyDown()) return;
                mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
                mc.options.keyShift.setDown(false);
            }
            case "MAID_STATE", "MAID_BUTTON" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui)) return;
                if (args[0].equals("MAID_STATE")) {
                    var maid = gui.getMenu().getMaid();
                    if (maid.isMaidInSittingPose() != Boolean.parseBoolean(args[1])
                            || maid.isHomeModeEnable() != Boolean.parseBoolean(args[2])) return;
                    var button = (AbstractWidget) field(gui, "resume");
                    if (button.visible != maid.isMaidInSittingPose()) return;
                    int x = button.getX() - (screen.width - 256) / 2;
                    int y = button.getY() - (screen.height - 256) / 2;
                    for (var s : gui.getMenu().slots) {
                        if (s.x - 1 < x + button.getWidth() && s.x + 17 > x && s.y - 1 < y && s.y + 17 > y)
                            throw new AssertionError("Resume overlaps slot " + s.index);
                    }
                } else {
                    var button = (AbstractWidget) field(gui, args[1]);
                    if (!button.visible || !button.active) throw new AssertionError("Unavailable " + args[1]);
                    mouse(screen, button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0);
                }
            }
            case "OPEN" -> {
                if (screen != null || !mc.player.getMainHandItem().isEmpty()) return;
                var maid = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(5)).stream()
                        .filter(m -> m.isOwnedBy(mc.player) && m.getMaidBackpackType().getId().getPath().equals(args[1]))
                        .findFirst().orElse(null);
                if (maid == null) return;
                mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
            }
            case "SKINS" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?>)) return;
                var button = (AbstractWidget) field(screen, "skin");
                mouse(screen, button.getX() + 4, button.getY() + 4);
            }
            case "CHAIRS" -> {
                if (screen != null) return;
                var chairs = mc.level.getEntitiesOfClass(EntityChair.class, mc.player.getBoundingBox().inflate(5));
                if (chairs.isEmpty()) return;
                ScreenUtil.setScreen(new ChairModelGui(chairs.getFirst()));
            }
            case "MODEL_TAB" -> {
                if (!(screen instanceof AbstractModelGui<?, ?>)) return;
                mouse(screen, Math.min(screen.width / 2 + 50, screen.width - 149) - 111, screen.height / 2.0 + 110);
            }
            case "VISIBLE_BOUNDS" -> {
                if (screen == null || screen.width != Integer.parseInt(args[1]) || screen.height != Integer.parseInt(args[2])) return;
                for (var child : screen.children()) {
                    if (!(child instanceof AbstractWidget w) || !w.visible) continue;
                    if (w.getX() < 0 || w.getY() < 0 || w.getRight() > screen.width || w.getBottom() > screen.height)
                        throw new AssertionError("Outside screen " + w + " " + w.getX() + " " + w.getY());
                }
            }
            case "TYPE_QUERY" -> {
                if (screen == null) return;
                type(screen, "search", args[1]);
            }
            case "MODEL_SEARCH" -> {
                if (!(screen instanceof AbstractModelGui<?, ?>)) return;
                type(screen, "searchBox", args[1]);
                var models = (java.util.List<?>) field(screen, "filteredModelList");
                boolean found = models.stream().map(IModelInfo.class::cast).anyMatch(m -> m.getModelId().getPath().equals(args[2]));
                if (found != Boolean.parseBoolean(args[3])) throw new AssertionError("Models=" + models.size() + " " + cmd);
            }
            case "PACKS" -> {
                if (screen != null) return;
                var maid = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(5)).stream()
                        .filter(m -> m.isOwnedBy(mc.player)).findFirst().orElse(null);
                if (maid == null) return;
                // In-memory names only. No URLs or downloads.
                originalPacks = InfoGetManager.DOWNLOAD_INFO_LIST_ALL;
                var data = new com.google.gson.Gson().fromJson("""
                        [{"name":"幻想茶会","author":["樱桃"],"keyword":"神社","version":"1.1"},
                         {"name":"红魔馆","author":["铃兰"],"keyword":"咲夜","version":"1.0"},
                         {"name":"Example","author":null,"keyword":null},
                         {"name":null,"author":[],"keyword":"other"}]
                        """, DownloadInfo[].class);
                InfoGetManager.DOWNLOAD_INFO_LIST_ALL = java.util.Arrays.stream(data).map(DownloadInfo::decorate).toList();
                ScreenUtil.setScreen(new ModelDownloadGui(maid));
            }
            case "PACK_SEARCH" -> {
                if (!(screen instanceof ModelDownloadGui)) return;
                type(screen, "textField", args[1]);
                var rows = (java.util.List<?>) field(screen, "showInfos");
                if (args[2].equals("none") ? !rows.isEmpty()
                        : rows.size() != 1 || !((DownloadInfo) rows.getFirst()).getName().equals(args[2])) {
                    throw new AssertionError("Packs=" + rows.size() + " " + cmd);
                }
            }
            case "RESTORE_PACKS" -> {
                if (screen != null) return;
                InfoGetManager.DOWNLOAD_INFO_LIST_ALL = originalPacks;
                originalPacks = null;
            }
            case "HAT" -> {
                if (screen != null || !mc.player.getMainHandItem().is(InitItems.SCARLET_CHEF_HAT)) return;
                mc.options.keyShift.setDown(true);
                if (!mc.player.isShiftKeyDown()) return;
                mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
                mc.options.keyShift.setDown(false);
                mc.gui.toastManager().clear();
            }
            case "TAP_VIEW" -> {
                boolean hidden = Boolean.parseBoolean(args[1]);
                if (screen != null || hidden && mc.player.getY() < 82.4) return;
                if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
                mc.gui.toastManager().clear();
            }
            case "OPEN_TAP" -> {
                var pos = new BlockPos(9, 81, 9);
                if (screen != null || !mc.player.getMainHandItem().isEmpty() || mc.player.isShiftKeyDown()
                        || !BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(pos).getBlock()).toString()
                        .equals("kaleidoscope_tavern:tap")) return;
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
                if (!mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit).consumesAction()) {
                    throw new AssertionError("Tap interaction ignored");
                }
            }
            case "TANK_RICE" -> {
                if (!(screen instanceof ChefHatScreen book) || book == previousBook || (boolean) field(book, "refreshing")) return;
                var all = (java.util.List<?>) field(book, "entries");
                var recipe = all.stream().map(ChefCatalogPackage.Entry.class::cast)
                        .filter(e -> e.id().toString().equals("kaleidoscope_cookery:stockpot/rice_1")).findFirst().orElseThrow();
                var base = recipe.needs().stream().filter(n -> n.role() == ChefCatalogPackage.Need.BASE).findFirst().orElseThrow();
                boolean ready = Boolean.parseBoolean(args[1]);
                if (recipe.ready() != ready || base.required() != 1 || base.available() != (ready ? 1 : 0))
                    throw new AssertionError("Tank preview " + recipe.needs());
                System.out.println("TLM_WATER tank ready=" + recipe.ready() + " available=" + base.available());
            }
            case "STOCKPOT" -> {
                if (!(screen instanceof ChefHatScreen book) || book == previousBook || (boolean) field(book, "refreshing")) return;
                var all = (java.util.List<?>) field(book, "entries");
                var recipe = all.stream().map(ChefCatalogPackage.Entry.class::cast)
                        .filter(e -> e.id().toString().equals("kaleidoscope_cookery:stockpot/rice_1")).findFirst().orElseThrow();
                var base = recipe.needs().stream().anyMatch(n -> n.role() == ChefCatalogPackage.Need.BASE);
                if (base == Boolean.parseBoolean(args[1]) || recipe.ready() != Boolean.parseBoolean(args[1])) {
                    throw new AssertionError("Water and hat " + cmd + " " + recipe.needs());
                }
                System.out.println("TLM_WATER hat ready=" + recipe.ready() + " needs bucket=" + base);
            }
            case "BIND" -> {
                BlockPos pos = new BlockPos(9, 80, 9);
                if (screen != null || !mc.player.getMainHandItem().is(InitItems.SCARLET_CHEF_HAT)
                        || mc.player.isShiftKeyDown() || mc.level.getBlockEntity(pos) == null) return;
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atBottomCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false));
            }
            case "TASK" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?>)) return;
                var tabs = screen.children().stream().filter(MaidTabButton.class::isInstance).map(MaidTabButton.class::cast).toList();
                click(tabs.get(1));
            }
            case "COOKBOOK" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?>)) return;
                var book = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(b -> b.getMessage().equals(text("chef.open"))).findFirst();
                if (book.isEmpty()) return;
                click(book.get());
            }
            case "SCALE" -> {
                if (screen == null) return;
                mc.options.guiScale().set(Integer.parseInt(args[1]));
                mc.resizeGui();
            }
            case "LAYOUT" -> {
                if (screen == null || screen.width != Integer.parseInt(args[1])
                        || screen.height != Integer.parseInt(args[2])) return;
                try {
                    var move = mc.mouseHandler.getClass().getDeclaredMethod("onMove", long.class, double.class, double.class);
                    move.setAccessible(true);
                    move.invoke(mc.mouseHandler, mc.getWindow().handle(), 5.0, 5.0);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
                var widgets = screen.children().stream().filter(net.minecraft.client.gui.components.AbstractWidget.class::isInstance)
                        .map(net.minecraft.client.gui.components.AbstractWidget.class::cast).filter(b -> b.visible).toList();
                int adminTabs = 0;
                for (var a : widgets) {
                    if (a instanceof com.github.tartaricacid.touhoulittlemaid.client.gui.admin.AdminUi.Key key
                            && key.getMessage().getContents() instanceof TranslatableContents t && t.getKey().contains(".op.tab.")) {
                        adminTabs++;
                        if (mc.font.width(key.getMessage()) > key.getWidth() - 4 - (key.icon.isEmpty() ? 0 : 19)) {
                            throw new AssertionError("Clipped tab " + key.getMessage());
                        }
                    }
                    if (a.getX() < 0 || a.getY() < 0 || a.getRight() > screen.width || a.getBottom() > screen.height)
                        throw new AssertionError("Outside panel " + a.getMessage());
                    for (var b : widgets) {
                        if (a != b && a.getX() < b.getRight() && b.getX() < a.getRight() && a.getY() < b.getBottom() && b.getY() < a.getBottom())
                            throw new AssertionError("Overlap " + a.getMessage() + " " + b.getMessage());
                    }
                }
                if (adminTabs > 0 && adminTabs != 9) throw new AssertionError("Admin tabs " + adminTabs);
                System.out.println("TLM_GRID " + screen.width + "x" + screen.height + " widgets=" + widgets.size());
            }
            case "DETAIL_SCROLL" -> {
                if (!(screen instanceof ChefHatScreen book) || screen == previousBook) return;
                int x = screen.width - 56;
                for (int i = 0; i < 20; i++) screen.mouseScrolled(x, 164, 0, -1);
                try {
                    var first = ChefHatScreen.class.getDeclaredField("firstLine");
                    first.setAccessible(true);
                    if (first.getInt(book) <= 0) throw new AssertionError("Missing list did not scroll");
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
            case "SOURCE_NAME", "SOURCE_RIGHT", "SOURCE", "SOURCE_BACK" -> {
                if (!(screen instanceof ChefHatScreen) || screen == previousBook) return;
                if (cmd.equals("SOURCE_RIGHT")) {
                    if (!screen.mouseClicked(new MouseButtonEvent(210, 160, new MouseButtonInfo(1, 0)), false))
                        throw new AssertionError("Right click did not go back");
                } else if (cmd.startsWith("SOURCE_NAME ")) {
                    int row = Integer.parseInt(args[1]);
                    if (!screen.mouseClicked(new MouseButtonEvent(336, 35 + 115 + 22 + row * 11 + 4,
                            new MouseButtonInfo(0, 0)), false)) throw new AssertionError("Ingredient name click");
                } else if (cmd.equals("SOURCE_BACK")) {
                    var back = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(b -> b.visible && b.getMessage().getString().startsWith("< ")).findFirst().orElseThrow();
                    click(back);
                } else {
                    int width = Math.min(430, screen.width - 8);
                    int cols = Math.max(5, (width - 161) / 22);
                    int x = (screen.width - width) / 2 + 16 + cols * 22 + 8 + Integer.parseInt(args[1]) * 22 + 9;
                    int y = (screen.height - Math.min(290, screen.height - 8)) / 2 + 114 + 9;
                    if (!screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0)), false))
                        throw new AssertionError("Ingredient click");
                }
            }
            case "CHEF_PATH", "CHEF_PATH_NEW" -> {
                if (!(screen instanceof ChefHatScreen book) || screen == previousBook || (boolean) field(book, "refreshing")
                        || args[0].equals("CHEF_PATH_NEW") && book == lastPath) return;
                var trail = (java.util.ArrayDeque<?>) field(book, "history");
                if (trail.size() != Integer.parseInt(args[1])) throw new AssertionError("Recipe path depth " + trail.size());
                var menu = (ChefCatalogPackage) field(book, "menu");
                if (menu.refreshOf().isEmpty()) throw new AssertionError("Expected a refreshed book");
                lastPath = book;
                System.out.println("TLM_GRID recipe path " + trail.size());
            }
            case "BOOK_CHANGE" -> {
                if (!(screen instanceof ChefHatScreen book) || screen == previousBook || (boolean) field(book, "refreshing")) return;
                var menu = (ChefCatalogPackage) field(book, "menu");
                if (previousBook != null && menu.refreshOf().isPresent()
                        && !menu.refreshOf().get().equals(((ChefCatalogPackage) field(previousBook, "menu")).token()))
                    throw new AssertionError("Wrong preceding chef menu");
                if (!args[1].equals(((EditBox) field(book, "search")).getValue())) throw new AssertionError("Lost search");
                var choices = (java.util.List<?>) field(book, "filtered");
                if (choices.size() != Integer.parseInt(args[2])) throw new AssertionError("Results " + choices.size());
                if (!choices.isEmpty()) {
                    var entries = (java.util.List<?>) field(book, "entries");
                    var first = (ChefCatalogPackage.Entry) entries.get((int) choices.getFirst());
                    if (!first.id().toString().equals(args[1]) || first.count() != Integer.parseInt(args[4])
                            || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(first.item()).toString().equals(args[3]))
                        throw new AssertionError("Unexpected result " + first);
                }
                if (args.length > 5 && menu.hat() != Integer.parseInt(args[5])) throw new AssertionError("Wrong hat");
                previousBook = book;
                System.out.println("TLM_GRID refresh " + cmd + " worn=" + menu.hat() + " update=" + menu.refreshOf().isPresent());
            }
            case "START_RECIPE_TRACKING" -> tagUpdates = 0;
            case "RECIPE_SYNC" -> {
                int n = Integer.parseInt(args[1]);
                if (recipeUpdates < n) return;
                if (tagUpdates != n || recipeUpdates != n || !args[2].equals(lastAlternative))
                    throw new AssertionError("Unexpected recipe update " + tagUpdates + "/" + recipeUpdates + " " + lastAlternative);
                System.out.println("TLM_GRID synchronized tags=" + tagUpdates + " recipes=" + recipeUpdates + " last=" + lastAlternative);
                if (lastAlternative.equals("-")) tagUpdates = -1;
            }
            case "FOOD_SOURCE" -> {
                if (!(screen instanceof ChefHatScreen book) || book != previousBook || (boolean) field(book, "refreshing")) return;
                var entries = (java.util.List<?>) field(book, "entries");
                int selected = (int) field(book, "selected");
                var dish = (ChefCatalogPackage.Entry) entries.get(selected);
                var food = dish.needs().stream().filter(need -> need.tag() != null
                        && need.tag().location().toString().equals("summer_market:orchard")).findFirst().orElseThrow();
                if (food.examples().size() != 12 || food.examples().stream()
                        .anyMatch(it -> BuiltInRegistries.ITEM.getKey(it).getPath().equals(args[1])))
                    throw new AssertionError("Expected an alternative outside the preview");
                int x = (int) field(book, "split") + 17 + dish.needs().indexOf(food) * 22;
                int y = (int) field(book, "top") + 123;
                if (!book.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0)), false))
                    throw new AssertionError("Large ingredient tag click");
                var choices = (java.util.List<?>) field(book, "filtered");
                var sources = choices.stream().map(n -> ((ChefCatalogPackage.Entry) entries.get((int) n)).id().toString())
                        .filter(name -> name.startsWith("summer_market:source_")).toList();
                if (!sources.equals(java.util.List.of("summer_market:source_" + args[1])))
                    throw new AssertionError("Wrong ingredient sources " + sources);
                if (!book.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(1, 0)), false)
                        || selected != (int) field(book, "selected")) throw new AssertionError("Source path lost");
                System.out.println("TLM_GRID tag source " + sources + " preview=" + food.examples().size());
            }
            case "PREVIEW_FOOD" -> {
                if (!(screen instanceof ChefHatScreen book) || book != previousBook || (boolean) field(book, "refreshing")) return;
                var input = (EditBox) field(book, "search");
                input.setValue(args.length == 1 ? "summer_market:picnic" : "picnic " + args[1]);
                if (args.length > 1) {
                    var cells = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(b -> b.visible && b.getMessage().getString().contains("summer_market:picnic")).toList();
                    if (cells.size() != 1 || !cells.getFirst().getMessage().getString().contains(args[2] + " +14"))
                        throw new AssertionError("Preview " + cells.stream().map(b -> b.getMessage().getString()).toList());
                }
                if ((int) field(input, "displayPos") != 0) throw new AssertionError("Clipped search text");
            }
            case "FOOD_SEARCH" -> {
                if (!(screen instanceof ChefHatScreen book) || book != previousBook || (boolean) field(book, "refreshing")) return;
                var input = (EditBox) field(book, "search");
                String original = input.getValue();
                input.setValue(original + " " + args[1]);
                var choices = (java.util.List<?>) field(book, "filtered");
                int hits = choices.size();
                if (hits != Integer.parseInt(args[2])) throw new AssertionError("Food alternatives " + cmd + " yielded " + hits);
                input.setValue(original);
                System.out.println("TLM_GRID alternatives " + args[1] + " hits=" + hits);
            }
            case "GRADE" -> {
                if (!(screen instanceof ChefHatScreen book) || screen == previousBook || (boolean) field(book, "refreshing")) return;
                var quality = (Button) field(book, "quality");
                var apply = (Button) field(book, "apply");
                int expected = Integer.parseInt(args[1]);
                if (expected == 0) {
                    if (quality.visible) throw new AssertionError("Unexpected bottling control");
                } else {
                    if (!quality.visible || !quality.active || quality.getX() + quality.getWidth() >= apply.getX()
                            || !apply.active || quality.getY() != apply.getY()
                            || (int) field(book, "brewLevel") != expected)
                        throw new AssertionError("Bottling grade " + field(book, "brewLevel") + " vs " + expected);
                    System.out.println("TLM_PROBE quality " + quality.getMessage().getString());
                    if (args.length >= 3) click(quality);
                }
            }
            case "CLOSED_BOOK" -> {
                if (screen != null) throw new AssertionError("Menu reopened " + screen);
            }
            case "SEARCH", "CHOOSE", "GRID", "FILTER", "HAT_NEXT", "SCROLL", "FRESH", "UNBIND", "UNSELECT" -> {
                if (!(screen instanceof ChefHatScreen book) || screen == previousBook) return;
                if (cmd.startsWith("SEARCH ")) {
                    var field = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                    long start = System.nanoTime();
                    field.setValue(cmd.substring(7));
                    System.out.println("TLM_SEARCH chef ns=" + (System.nanoTime() - start));
                } else if (cmd.equals("SCROLL")) {
                    screen.mouseScrolled(100, 150, 0, -1);
                } else if (cmd.startsWith("GRID ")) {
                    var cells = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(b -> b.visible && b.getMessage().getString().contains(" × ")).toList();
                    if (cells.size() < Integer.parseInt(args[1])) throw new AssertionError("Only " + cells.size() + " items");
                    if (args.length > 2) {
                        var result = cells.stream().filter(b -> b.getMessage().getString().contains(args[2])).findFirst().orElseThrow();
                        if (!screen.mouseClicked(new MouseButtonEvent(result.getX() + 9, result.getY() + 9, new MouseButtonInfo(0, 0)), false))
                            throw new AssertionError("Grid click");
                    }
                } else {
                    String label = switch (cmd) {
                        case "HAT_NEXT" -> ">";
                        case "FILTER" -> text("chef.ready").getString();
                        case "FRESH" -> "↻";
                        case "UNBIND" -> text("chef.clear_station").getString();
                        case "UNSELECT" -> text("chef.clear_recipe").getString();
                        default -> text("chef.choose").getString();
                    };
                    var button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(b -> b.getMessage().getString().equals(label)).findFirst().orElseThrow();
                    if (!cmd.equals("FILTER")) previousBook = book;
                    click(button);
                }
            }
            case "GLOBAL" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?>)) return;
                var tabs = screen.children().stream().filter(MaidSideTabButton.class::isInstance).map(MaidSideTabButton.class::cast).toList();
                click(tabs.get(1));
            }
            case "AUTO" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui)) return;
                Button button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(b -> b.getMessage().equals(text("auto.button"))).findFirst().orElseThrow();
                int x = button.getX() - (screen.width - 256) / 2;
                int y = button.getY() - (screen.height - 256) / 2;
                if (button.getWidth() > 18 || button.getHeight() > 18) throw new AssertionError("Oversized button");
                for (var s : gui.getMenu().slots) {
                    if (s.x - 1 < x + button.getWidth() && s.x + 17 > x && s.y - 1 < y + button.getHeight() && s.y + 17 > y)
                        throw new AssertionError("Overlapping slot " + s.index);
                }
                System.out.println("TLM_AUTO " + gui.getMenu().getClass().getSimpleName() + " " + x + "," + y + " slots=" + gui.getMenu().slots.size());
                if (!screen.mouseClicked(new MouseButtonEvent(button.getX() + 8, button.getY() + 8, new MouseButtonInfo(0, 0)), false))
                    throw new AssertionError("Button click ignored");
            }
            case "TANK_BUTTON", "TANK_WAIT" -> {
                if (!(screen instanceof MultiButtonDialogScreen)) return;
                var buttons = new java.util.ArrayList<Button>();
                dialogButtons(screen, buttons);
                var label = switch (args[1]) {
                    case "on", "off" -> text("auto.toggle").append(" · ")
                            .append(net.minecraft.network.chat.Component.translatable("options." + args[1])).getString();
                    case "water" -> "+ " + net.minecraft.world.item.Items.WATER_BUCKET.getDefaultInstance().getHoverName().getString();
                    case "lava", "checked" -> (args[1].equals("lava") ? "+ " : "✓ ")
                            + net.minecraft.world.item.Items.LAVA_BUCKET.getDefaultInstance().getHoverName().getString();
                    default -> text("auto.filter", Integer.parseInt(args[1])).getString();
                };
                var button = buttons.stream().filter(b -> b.visible && b.active && b.getMessage().getString().equals(label)).findFirst();
                if (button.isEmpty()) {
                    if (waiting % 20 == 0) System.out.println("TLM_PROBE waiting " + label + " in "
                            + buttons.stream().map(b -> b.getMessage().getString()).toList());
                    return;
                }
                if (args[0].equals("TANK_BUTTON")) click(button.get());
            }
            case "DIALOG" -> {
                if (!(screen instanceof MultiButtonDialogScreen)) return;
                if (!screen.getTitle().getString().equals(text(args[1]).getString())) throw new AssertionError(screen.getTitle().getString());
                screen.onClose();
            }
            case "CLOSE" -> {
                if (screen == null) return;
                screen.onClose();
            }
            case "FAR_WORKER" -> {
                var workers = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(65));
                if (workers.size() != 1 || !workers.getFirst().isOwnedBy(mc.player) || workers.getFirst().distanceTo(mc.player) < 49) return;
                System.out.println("TLM_PROBE tracked worker=" + workers.getFirst().getId() + " distance=" + workers.getFirst().distanceTo(mc.player));
            }
            case "WORK_VIEW" -> {
                if (screen != null) return;
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                mc.gui.toastManager().clear();
            }
            case "WORK_SLOT", "WORK_SWAP" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> gui)) return;
                var menu = gui.getMenu();
                var maid = menu.getMaid();
                var held = menu.getSlot(40).getItem();
                var name = BuiltInRegistries.ITEM.getKey(held.getItem()).getPath();
                if (!name.equals(args[1]) || !net.minecraft.world.item.ItemStack.matches(held, maid.equippedMainHand())) return;
                System.out.println("TLM_PROBE backpack main " + name + " count=" + held.getCount());
                if ("WORK_SWAP".equals(args[0])) mc.gameMode.handleContainerInput(menu.containerId, 40, 7,
                        net.minecraft.world.inventory.ContainerInput.SWAP, mc.player);
            }
            case "WORK_HAND" -> {
                if (screen != null || !mc.gui.hud.isHidden()) return;
                var maid = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(12)).stream()
                        .filter(m -> m.isOwnedBy(mc.player)).findFirst().orElse(null);
                if (maid == null) return;
                var equipped = maid.getMainHandItem();
                var renderer = mc.getEntityRenderDispatcher();
                var state = (EntityMaidRenderState) renderer.extractEntity(maid, 1);
                var held = state.getMainHandItemStack();
                var worn = BuiltInRegistries.ITEM.getKey(equipped.getItem()).getPath();
                var shown = BuiltInRegistries.ITEM.getKey(held.getItem()).getPath();
                if (equipped != maid.getMainHandItem() || maid.equippedMainHand() != equipped) {
                    throw new AssertionError("Render mutated equipment");
                }
                if (!shown.matches(args[1]) || !worn.matches(args[2])) {
                    if (waiting % 20 == 0) System.out.println("TLM_PROBE waiting for hand " + shown + "/" + worn);
                    return;
                }
                if (held.isEmpty() != state.getMainHandItemState().isEmpty()) throw new AssertionError("Missing hand model " + shown);
                System.out.println("TLM_PROBE hand t=" + maid.tickCount + " shown=" + shown + " equipped=" + worn
                        + " model=" + state.modelType + " swing=" + state.swingTime);
            }
            case "TUB" -> {
                if (screen != null || !mc.gui.hud.isHidden()) return;
                var pos = new BlockPos(9, 80, 9);
                if (!(mc.level.getBlockEntity(pos) instanceof net.minecraft.world.Container tub)
                        || tub.getItem(0).getCount() != Integer.parseInt(args[1])) return;
                var workers = mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(8));
                if (workers.size() != 1 || !workers.getFirst().isOwnedBy(mc.player)) return;
                System.out.println("TLM_PROBE tub fruit=" + tub.getItem(0).getCount() + " maidY=" + workers.getFirst().getY());
            }
            case "FLOWING" -> {
                if (screen != null || !mc.gui.hud.isHidden()) return;
                var outlet = mc.level.getBlockState(new BlockPos(9, 81, 9));
                if (!outlet.getValueOrElse(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN, false)
                        || !mc.level.getBlockState(new BlockPos(9, 80, 9)).is(net.minecraft.world.level.block.Blocks.CAULDRON)
                        || mc.level.getEntitiesOfClass(EntityMaid.class, mc.player.getBoundingBox().inflate(8)).stream()
                        .noneMatch(maid -> maid.isOwnedBy(mc.player)
                                && BuiltInRegistries.ITEM.getKey(maid.equippedMainHand().getItem()).getPath().equals(args[1]))) return;
            }
            case "MUSHROOMS" -> {
                if (screen != null || !mc.gui.hud.isHidden()) return;
                int red = 0, brown = 0;
                for (var pos : BlockPos.betweenClosed(6, 80, 6, 10, 80, 10)) {
                    var crop = mc.level.getBlockState(pos);
                    if (pos.getZ() == 8) {
                        if (!crop.isAir()) throw new AssertionError("Planted outside the mushroom beds");
                    } else if (crop.is(net.minecraft.world.level.block.Blocks.RED_MUSHROOM)) red++;
                    else if (crop.is(net.minecraft.world.level.block.Blocks.BROWN_MUSHROOM)) brown++;
                }
                if (red != 10 || brown != 10) return;
            }
            case "FIELD" -> {
                if (screen != null || mc.player.getY() < 82.9 || mc.level.getEntitiesOfClass(EntityMaid.class,
                        mc.player.getBoundingBox().inflate(10)).stream().noneMatch(maid -> maid.isOwnedBy(mc.player)
                        && maid.getMainHandItem().is(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(
                                net.minecraft.resources.Identifier.parse("kaleidoscope_cookery:sickle"))))) return;
                if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                mc.gui.toastManager().clear();
            }
            case "YSM_SWITCH" -> {
                if (!(screen instanceof MaidBrowserScreen browser)) return;
                var page = browserPage(browser);
                var entity = mc.level.getEntity(page.rows().get(page.selected()).id());
                if (!(entity instanceof EntityMaid maid)) return;
                try {
                    var api = Class.forName("org.openysm.showcase.publication.client.ShowcaseMaidClient");
                    var mode = Class.forName("org.openysm.showcase.publication.LookProtocol$Mode");
                    var target = api.getMethod("bind", net.minecraft.world.entity.LivingEntity.class).invoke(null, maid);
                    if (target == null) throw new AssertionError("No nearby YSM target");
                    if (appearanceRequest == 0) {
                        appearanceRequest = (long) target.getClass().getMethod("setMode", mode).invoke(target, mode.getField(args[1]).get(null));
                        if (appearanceRequest <= 0) throw new AssertionError("Cannot set mode");
                        return;
                    }
                    if ((boolean) api.getMethod("pending", long.class).invoke(null, appearanceRequest)) return;
                    var actual = target.getClass().getMethod("mode").invoke(target);
                    if (!args[1].equals(actual.toString())) throw new AssertionError("Change rejected " + actual);
                    appearanceRequest = 0;
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
            case "YSM", "YSM_PREVIEW", "YSM_WORLD", "YSM_ABSENT", "YSM_REVOKE_PLAYER" -> {
                if (args[0].equals("YSM_REVOKE_PLAYER")) {
                    try {
                        var api = Class.forName("org.openysm.showcase.publication.client.ShowcaseClient");
                        var saved = api.getMethod("manager").invoke(null);
                        if (saved == null) {
                            if (delay < -10) {
                                api.getMethod("manage", int.class).invoke(null, 0);
                                delay = 5;
                            }
                            return;
                        }
                        var rows = (java.util.List<?>) saved.getClass().getMethod("rows").invoke(saved);
                        if (rows.size() != 1) throw new AssertionError("Expected one saved player " + rows.size());
                        var row = rows.getFirst();
                        var id = (java.util.UUID) row.getClass().getMethod("player").invoke(row);
                        if (!id.equals(java.util.UUID.fromString(args[1]))) throw new AssertionError("Unexpected test identity");
                        api.getMethod("revoke", int.class, java.util.UUID.class, long.class).invoke(null,
                                0, id, row.getClass().getMethod("revision").invoke(row));
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError(e);
                    }
                    break;
                }
                if (!(screen instanceof MaidBrowserScreen browser) || (int) field(browser, "waiting") != 0) return;
                var page = browserPage(browser);
                var look = page.detail().flatMap(MaidBrowserPackage.Detail::ysm).orElse(null);
                if (args[0].equals("YSM_ABSENT")) {
                    if (look != null || screen.children().stream().anyMatch(w -> w instanceof Button b && b.getMessage().getString().equals("YSM"))) {
                        throw new AssertionError("Unexpected YSM controls " + look);
                    }
                    break;
                }
                if (look == null) throw new AssertionError("No YSM detail for " + page.rows());
                if (args[0].equals("YSM")) {
                    if (!look.model().equals(args[1]) || !look.texture().equals(args[2])
                            || look.canRevoke() != Boolean.parseBoolean(args[3]) || look.uploaded() != Boolean.parseBoolean(args[4])
                            || !look.defaultModel().equals(args[5]) || !look.defaultTexture().equals(args[6])) {
                        throw new AssertionError("Wrong YSM detail " + look);
                    }
                    System.out.println("TLM_SETTINGS " + look);
                } else if (args[0].equals("YSM_PREVIEW")) {
                    var preview = field(browser, "preview");
                    if (preview == null || (boolean) field(preview, "failed")) throw new AssertionError("YSM preview unavailable "
                            + look + " age=" + (preview == null ? -1 : field(preview, "age")));
                    var widget = (AbstractWidget) field(preview, "widget");
                    if (!widget.visible || !widget.active || field(widget, "assembly") == null) return;
                    if ((Long.parseLong(args[1]) == 0) != ((long) field(preview, "request") == 0)) throw new AssertionError("Inspection mode");
                    if ((boolean) field(preview, "expanded") != Boolean.parseBoolean(args[2])) throw new AssertionError("Size");
                    if (args.length > 3 && !screen.mouseScrolled(widget.getX() + 10, widget.getY() + 12, 0, -1)) {
                        throw new AssertionError("Cannot zoom");
                    }
                } else {
                    var e = mc.level.getEntity(page.rows().get(page.selected()).id());
                    if (!(e instanceof EntityMaid m)) return;
                    try {
                        var type = Class.forName("org.openysm.showcase.publication.client.ShowcaseMaidClient");
                        var actual = type.getMethod("peekLook", net.minecraft.world.entity.LivingEntity.class).invoke(null, m);
                        if (actual == null) return;
                        var key = (String) actual.getClass().getMethod("model").invoke(actual);
                        var texture = (String) actual.getClass().getMethod("texture").invoke(actual);
                        if (!key.startsWith(args[1]) || !texture.equals(args[2])) return;
                        System.out.println("TLM_SETTINGS world " + args[1] + " " + texture);
                    } catch (ReflectiveOperationException e1) {
                        throw new AssertionError(e1);
                    }
                }
            }
            case "TOOL_ICON" -> {
                if (!(screen instanceof MaidBrowserScreen browser)) return;
                var tool = browserPage(browser).detail().orElseThrow().slots().getFirst();
                if (!tool.name().equals("Aster Tool") || tool.damage() != 12 || tool.maxDamage() < 12 || !tool.enchanted()) {
                    throw new AssertionError("Tool preview " + tool);
                }
            }
            case "BROWSE", "FILTERED", "NAMES", "FIND", "HIT", "ROLL", "BOOKMARK", "LOCAL" -> {
                if (!(screen instanceof MaidBrowserScreen browser)) return;
                var page = browserPage(browser);
                if (args[0].equals("BROWSE")) {
                    if ((int) field(browser, "waiting") != 0) return;
                    if (page.mode() != Integer.parseInt(args[1]) || page.total() != Integer.parseInt(args[2])
                            || page.offset() != Integer.parseInt(args[3]) || page.selected() != Integer.parseInt(args[4])
                            || page.pending() != Integer.parseInt(args[5])) return;
                    int count = page.detail().map(d -> d.slots().size()).orElse(-1);
                    if (count != Integer.parseInt(args[6])) throw new AssertionError("slots=" + count + " " + page.rows());
                    System.out.println("TLM_SETTINGS browser " + page.rows().size() + " rows, " + count + " slots");
                } else if (args[0].equals("FILTERED")) {
                    if (!page.query().equals(args[1]) || (int) field(browser, "waiting") != 0 || (boolean) field(browser, "recheck")
                            || page.total() != Integer.parseInt(args[2])) return;
                    if (args.length > 3 && page.rows().stream().noneMatch(row -> row.name().equals(args[3]))) {
                        throw new AssertionError("Unexpected page " + page.rows());
                    }
                } else if (args[0].equals("NAMES")) {
                    var index = field(browser, "directory");
                    if (args[1].equals("none")) {
                        if (index != null) throw new AssertionError("Unnecessary names");
                    } else if (args[1].equals("new")) {
                        if (index == lastDirectory || index == null) return;
                        lastDirectory = index;
                    } else if (index == null || index != lastDirectory) throw new AssertionError("Duplicate names");
                } else if (args[0].equals("BOOKMARK")) {
                    previousPage = page;
                } else if (args[0].equals("LOCAL")) {
                    if (page != previousPage) throw new AssertionError("Unexpected server refresh");
                } else if (args[0].equals("FIND")) {
                    var box = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                    box.setValue(args.length > 1 ? args[1] : "");
                } else if (args[0].equals("ROLL")) {
                    if (!screen.mouseScrolled(screen.width * (args[1].equals("left") ? 0.2 : 0.74), screen.height / 2.0 + 12,
                            0, Double.parseDouble(args[2]))) throw new AssertionError("Cannot scroll");
                } else press(screen, cmd.substring(4));
            }
            case "FIELD_SNAP", "SNAP" -> {
                if (args[0].equals("SNAP") != (screen != null)) return;
                // At low FPS several client ticks can run in a single frame.
                // Give extraction and rendering a chance to publish the new screen.
                if (mc.getFrameTimeNs() == captureFrame) return;
                captureFrame = mc.getFrameTimeNs();
                if (++captureFrames < 3) return;
                captureFrames = 0;
                captureFrame = -1;
                commands.remove();
                Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                        ignored -> System.out.println("TLM_SETTINGS done " + cmd));
                return;
            }
            case "CLICK", "QUERY", "CHECK_SAVE", "BAD", "PAIR", "FLIP", "FOCUS", "FOCUSED", "SHOWN", "HIDDEN" -> {
                if (!(screen instanceof AbstractConfigScreen config)) return;
                if (args[0].equals("CLICK")) {
                    press(screen, cmd.substring(6));
                } else if (args[0].equals("QUERY")) {
                    var box = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                    box.setValue("");
                    screen.setFocused(screen.children().stream().filter(EditBox.class::isInstance).findFirst().orElseThrow());
                    if (args.length > 1) {
                        for (int cp : args[1].codePoints().toArray()) {
                            if (!screen.charTyped(new net.minecraft.client.input.CharacterEvent(cp))) throw new AssertionError("Lost focus " + args[1]);
                        }
                        var current = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                        if (!current.getValue().equals(args[1])) throw new AssertionError("Search " + current.getValue());
                    }
                } else if (args[0].equals("CHECK_SAVE")) {
                    for (String label : java.util.List.of("op.save", "owners")) {
                        var button = config.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                                .filter(b -> b.getMessage().getString().equals(text(label).getString())).findFirst().orElseThrow(
                                        () -> new AssertionError(label + " in " + config.children().stream().filter(Button.class::isInstance)
                                                .map(Button.class::cast).map(b -> b.getMessage().getString()).toList()));
                        if (button.active != Boolean.parseBoolean(args[label.equals("op.save") ? 1 : 2])) throw new AssertionError(cmd + " " + label);
                    }
                } else if (args[0].equals("FLIP")) {
                    var row = config.getCategorizedEntries().entrySet().stream()
                            .filter(c -> c.getKey().getString().equals(text(args[1]).getString())).findFirst().orElseThrow().getValue().getFirst();
                    var button = row.children().stream().filter(Button.class::isInstance).map(Button.class::cast).findFirst().orElseThrow();
                    if (!config.children().contains(button)) throw new AssertionError("Hidden toggle");
                    click(button);
                    if (!row.getValue().equals(Boolean.valueOf(args[2]))) throw new AssertionError("No change " + cmd);
                } else if (args[0].equals("PAIR")) {
                    var row = config.getCategorizedEntries().entrySet().stream()
                            .filter(c -> c.getKey().getString().equals(text("games").getString())).findFirst().orElseThrow().getValue().get(1);
                    var box = row.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                    if (!config.children().contains(box)) throw new AssertionError("Hidden XP");
                    box.setValue(args[1]);
                    if (!row.getValue().equals(Integer.valueOf(args[1]))) throw new AssertionError("XP " + row.getValue());
                } else {
                    var row = entry(config, args[1]);
                    var child = row.children().getFirst();
                    if (config.children().contains(child) == args[0].equals("HIDDEN")) throw new AssertionError("Wrong visibility " + cmd);
                    if (args[0].equals("BAD")) {
                        ((EditBox) child).setValue(args[2]);
                        if (row.getConfigError().isEmpty()) throw new AssertionError("No error " + cmd);
                    } else if (args[0].equals("FOCUS")) {
                        var edit = (EditBox) child;
                        mouse(screen, edit.getX() + 4, edit.getY() + 5);
                        if (screen.getFocused() != child || !edit.isFocused()) throw new AssertionError("Focus " + cmd);
                    } else if (args[0].equals("FOCUSED") && screen.getFocused() != child) throw new AssertionError("Focus " + cmd);
                }
            }
            case "CHECK", "EDIT", "PRESS", "SAVE", "SAVE_LOCAL", "NOSHORTCUT" -> {
                if (!(screen instanceof AbstractConfigScreen config)) return;
                if (cmd.equals("SAVE") || cmd.equals("SAVE_LOCAL")) {
                    if (!config.isEdited()) throw new AssertionError("Expected pending edits");
                    var done = config.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(b -> b.getMessage().getString().equals(text("op.save").getString())).findFirst();
                    if (done.isEmpty()) throw new AssertionError("Missing save button " + config.children());
                    click(done.get());
                    if (cmd.equals("SAVE_LOCAL")) {
                        if (!(mc.gui.screen() instanceof AbstractConfigScreen local) || local == config) {
                            throw new AssertionError("Did not return to local settings " + mc.gui.screen());
                        }
                        entry(local, "admin_shortcut");
                        local.onClose();
                    }
                } else if (cmd.equals("NOSHORTCUT")) {
                    if (config.getCategorizedEntries().values().stream().flatMap(java.util.List::stream)
                            .anyMatch(e -> e.getFieldName().getString().equals(text("admin_shortcut").getString()))) throw new AssertionError("OP shortcut exposed");
                    long notices = config.getCategorizedEntries().values().stream().flatMap(java.util.List::stream)
                            .filter(e -> e instanceof me.shedaniel.clothconfig2.gui.entries.TextListEntry
                                    && field(e, "text").equals(net.minecraft.network.chat.Component.translatable(
                                    "config.touhou_little_maid.local_settings_notice"))).count();
                    if (notices != 2) {
                        throw new AssertionError("Expected local versus server notice in maid and AI settings, got " + notices);
                    }
                    var sound = translatedEntry(config, "config.touhou_little_maid.maid.global_maid_sound_frequency");
                    var bubble = translatedEntry(config, "config.touhou_little_maid.maid.global_maid_show_chat_bubble");
                    if (sound == null || bubble == null || !(bubble.getValue() instanceof Boolean)
                            || bubble.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .noneMatch(button -> button.active && button.visible)) {
                        throw new AssertionError("Connected non-OP lost editable personal maid settings");
                    }
                    boolean before = (Boolean) bubble.getValue();
                    boolean wasEdited = config.isEdited();
                    var toggle = bubble.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(button -> button.active && button.visible).findFirst().orElseThrow();
                    click(toggle);
                    if (bubble.getValue().equals(before)) throw new AssertionError("Personal maid setting did not respond");
                    click(toggle);
                    if (!bubble.getValue().equals(before) || bubble.isEdited() || config.isEdited() != wasEdited) {
                        throw new AssertionError("Personal maid setting not restored: " + before
                                + "/" + bubble.getValue() + " edited " + wasEdited + "/" + config.isEdited());
                    }
                    if (translatedEntry(config, "config.touhou_little_maid.maid.maid_work_range") != null
                            || translatedEntry(config, "config.touhou_little_maid.maid.enable_maid_curios") != null) {
                        throw new AssertionError("Connected non-OP can see server maid settings");
                    }
                    var serverFields = java.util.List.of("mend_with_stored_xp", "mend_interval", "mend_min", "mend_max",
                            "activity_work", "activity_play", "activity_interval", "activity_power_chance",
                            "activity_power_min", "activity_power_max", "activity_favor_chance",
                            "activity_favor_min", "activity_favor_max");
                    if (config.getCategorizedEntries().values().stream().flatMap(java.util.List::stream)
                            .anyMatch(e -> serverFields.stream().anyMatch(key -> e.getFieldName().equals(text(key))))) {
                        throw new AssertionError("Connected non-OP can see server repair or activity reward settings");
                    }
                } else {
                    var e = entry(config, args[1]);
                    if (args[0].equals("PRESS") || args[0].equals("EDIT") && e.getValue() instanceof Boolean) {
                        click(e.children().stream().filter(Button.class::isInstance).map(Button.class::cast).findFirst().orElseThrow());
                    } else if (args[0].equals("EDIT")) {
                        var box = e.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                        box.setValue(args[2]);
                    }
                    if (args.length == 3 && !String.valueOf(e.getValue()).equals(args[2])) throw new AssertionError(cmd + " got " + e.getValue());
                }
            }
            default -> {
                if (!extraCommand(mc, args)) return;
            }
        }
        commands.remove();
        if (cmd.equals("TREE user") || cmd.equals("TREE op")) mc.gui.toastManager().clear();
        delay = switch (cmd) {
            case "FIELD" -> 28;
            case "BELL_DOUBLE", "HIT 确认召回" -> 0;
            default -> 5;
        };
        System.out.println("TLM_SETTINGS done " + cmd);
    }
}
