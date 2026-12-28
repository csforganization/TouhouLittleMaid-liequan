package dev.liequan.smoke;

import com.google.gson.Gson;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/** One disposable JVM per player. Only the parent test's stdin pipe controls reconnects. */
public final class SessionProbe implements ClientModInitializer {
    interface Scenario {
        void tick(Minecraft mc);

        default void message(Component message) {}
    }

    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private Scenario active;
    private String address;
    private boolean reportedDisconnect;
    private String observation;
    private int stableTicks;

    @Override
    public void onInitializeClient() {
        active = start(System.getProperty("tlm.smoke"));
        // Reconnects can enter PATH for the first time long after CLIENT_STARTED.
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> PathProbe.observeReceiver(() -> active));
        // A vanilla "Connecting to" line precedes even the login handshake. Keep the last
        // phase visible when a reused client fails to rejoin; never reconnect on its behalf.
        ClientLoginConnectionEvents.INIT.register((listener, mc) -> System.out.println("TLM_SESSION login"));
        ClientConfigurationConnectionEvents.INIT.register((listener, mc) -> System.out.println("TLM_SESSION config"));
        ClientPlayConnectionEvents.INIT.register((listener, mc) -> System.out.println("TLM_SESSION play"));
        ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (active instanceof MaidSmokeClient && entity instanceof Snowball) {
                System.out.println("TLM_TEST snowball spawned");
            }
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (active != null) active.message(message);
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        Thread.startVirtualThread(() -> {
            try (var input = new BufferedReader(new InputStreamReader(System.in))) {
                for (String line; (line = input.readLine()) != null; ) commands.add(line);
            } catch (IOException e) {
                System.err.println("Test parent disconnected: " + e);
            } finally {
                commands.add("STOP");
            }
        });
        System.out.println("TLM_TEST ready");
    }

    private static Scenario start(String name) {
        System.out.println("TLM_SESSION start " + name);
        if (name.equals("ALTAR")) return new AltarProbe();
        if (name.equals("BEACON") || name.equals("BEACON_GUEST")) return new BeaconProbe();
        if (name.equals("SWITCHER") || name.equals("SWITCHER_GUEST")) return new SwitcherProbe();
        if (name.startsWith("TAGS_")) return new TagProbe();
        if (name.startsWith("FAIRY_")) return new FairyView();
        if (name.startsWith("BOARD_")) return new BoardProbe();
        if (name.equals("ADMIN") || name.equals("ADMIN_GUEST")) return new AdminProbe();
        if (name.startsWith("PATH_")) return new PathProbe(name.equals("PATH_GUEST"));
        if (name.equals("BACKUP")) return new BackupProbe();
        if (name.equals("LOCATE")) return new LocatorProbe();
        if (name.equals("STORE") || name.equals("TOMB") || name.equals("REVIVE")) return new StorageProbe(name);
        if (name.startsWith("MENU_")) return new MenuProbe();
        if (name.startsWith("TRANSFER_")) return new TransferProbe();
        if (name.startsWith("MODEL_")) return new ModelProbe();
        if (name.startsWith("TOMB_")) return new TombstoneProbe(name);
        if (name.startsWith("FARM_")) return new FarmProbe(name);
        return new MaidSmokeClient(name);
    }

    // Observe without using any screen controls. In particular, this must also work after the
    // block entity disappears, when the normal lamp/switcher input probes no longer run.
    private void observeScreen(Minecraft mc) {
        if (mc.player == null || mc.level == null) return;
        var args = observation.split(" ");
        var pos = active instanceof BeaconProbe ? new BlockPos(8, 81, 8) : new BlockPos(15, 80, 8);
        boolean present = mc.level.getBlockEntity(pos) != null;
        boolean far = mc.player.getX() > 25;
        if (present == args[2].equals("gone") || far != args[2].equals("far")) {
            stableTicks = 0;
            return;
        }
        if (++stableTicks < 12) return;
        var gui = mc.gui.screen();
        String row = "TLM_SCREEN " + args[1] + " " + args[2] + " " + (gui == null ? "none" : gui.getClass().getSimpleName())
                + " present=" + present + " x=" + mc.player.getX();
        observation = null;
        if (args.length == 4) {
            Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1,
                    ignored -> System.out.println(row));
        } else System.out.println(row);
    }

    private void tick(Minecraft mc) {
        if (active != null && !reportedDisconnect && mc.gui.screen() instanceof DisconnectedScreen failure) {
            reportedDisconnect = true;
            System.out.println("TLM_SESSION disconnect reason: " + failure.getNarrationMessage().getString());
        }
        String command = commands.poll();
        if (command == null) {
            if (observation != null) observeScreen(mc);
            else if (active != null) active.tick(mc);
        } else if (command.startsWith("SCREEN ") && (active instanceof SwitcherProbe || active instanceof BeaconProbe)) {
            observation = command;
            stableTicks = 0;
        } else if (command.equals("STOP")) {
            mc.stop();
        } else if (command.equals("LEAVE")) {
            var server = mc.getCurrentServer();
            if (active == null || mc.level == null || server == null || !server.ip.matches("127\\.0\\.0\\.1:\\d+")) {
                throw new AssertionError("Not connected to the isolated server");
            }
            address = server.ip;
            active = null;
            observation = null;
            var waiting = Component.literal("Waiting for next test");
            mc.level.disconnect(waiting);
            mc.disconnect(new GenericMessageScreen(waiting), false);
            mc.getFramerateLimitTracker().setFramerateLimit(2);
            System.out.println("TLM_SESSION disconnected");
        } else if (active instanceof AltarProbe altar && command.startsWith("WAIT_PREVIEW ")) {
            altar.delayedPreview(mc, commands, command.substring("WAIT_PREVIEW ".length()));
        } else if (active instanceof AltarProbe altar) {
            altar.request(command);
        } else if (active instanceof BeaconProbe beacon) {
            beacon.request(command);
        } else if (active instanceof SwitcherProbe switcher && (command.equals("CHAIR_WAIT") || command.equals("MAID_WAIT"))) {
            switcher.delayedClick(mc, commands, command.equals("CHAIR_WAIT"));
        } else if (active instanceof SwitcherProbe switcher) {
            switcher.request(command);
        } else if (active instanceof TagProbe tags) {
            tags.request(command);
        } else if (active instanceof FairyView fairies) {
            fairies.request(command);
        } else if (active instanceof BoardProbe board) {
            board.request(command);
        } else if (active instanceof AdminProbe && command.startsWith("NAMES ")) {
            // Read just this locale, without English fallback or changing the global game language.
            var request = command.split(" ", 3);
            var language = ClientLanguage.loadFrom(mc.getResourceManager(), List.of(request[1]), false);
            var gson = new Gson();
            var keys = gson.fromJson(request[2], String[].class);
            var labels = new String[keys.length];
            for (int i = 0; i < keys.length; i++) {
                labels[i] = language.getOrDefault(keys[i], "");
            }
            System.out.println("TLM_LOCALE " + request[1] + " " + gson.toJson(labels));
        } else if (active instanceof AdminProbe admin) {
            admin.request(command);
        } else if (active instanceof BackupProbe backup) {
            backup.request(command);
        } else if (active instanceof LocatorProbe locator) {
            locator.request(command);
        } else if (active instanceof StorageProbe storage) {
            storage.request(command);
        } else if (active instanceof MenuProbe menu) {
            menu.request(command);
        } else if (active instanceof TransferProbe transfer) {
            transfer.request(command);
        } else if (active instanceof ModelProbe model) {
            model.request(command);
        } else if (active instanceof MaidSmokeClient maid && command.startsWith("TASK ")) {
            maid.selectTask(command.substring(5));
        } else if (active instanceof MaidSmokeClient maid && (command.equals("PLACE_BOARD") || command.equals("PLAY_BOARD"))) {
            maid.board(command.equals("PLACE_BOARD"));
        } else {
            if (active != null || address == null || mc.level != null || mc.getConnection() != null) {
                throw new AssertionError("Previous session has not ended");
            }
            reportedDisconnect = false;
            active = start(command);
            mc.getFramerateLimitTracker().setFramerateLimit(Math.min(20, mc.options.framerateLimit().get()));
            var server = new ServerData("TLM test", address, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(address), server, true, null);
        }
    }
}
