package dev.liequan.smoke;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.concurrent.LinkedBlockingQueue;

/** Disposable client: provide a hit, leave hand selection, prediction and packets to vanilla. */
public final class ItemUseProbe implements ClientModInitializer {
    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientReceiveMessageEvents.GAME.register((msg, overlay) -> {
            if (msg.getContents() instanceof TranslatableContents text && text.getKey().equals("commands.list.players")) {
                System.out.println("TLM_USE fence");
            }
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

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        String cmd = commands.peek();
        if (cmd == null || mc.player == null || mc.level == null || mc.gui.screen() != null) return;
        String[] a = cmd.split(" ");
        var pos = new BlockPos(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
        if (!BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(pos).getBlock()).toString().equals(a[4])) return;
        if (a[0].equals("USE")) {
            if (!BuiltInRegistries.ITEM.getKey(mc.player.getMainHandItem().getItem()).toString().equals(a[5])
                    || !BuiltInRegistries.ITEM.getKey(mc.player.getOffhandItem().getItem()).toString().equals(a[6])
                    || mc.player.isCreative() != Boolean.parseBoolean(a[7])) return;
            var face = Direction.valueOf(a[8]);
            var hit = Vec3.atCenterOf(pos).add(face.getStepX() * .5, Double.parseDouble(a[9]), face.getStepZ() * .5);
            var previous = mc.hitResult;
            try {
                mc.hitResult = new BlockHitResult(hit, face, pos, false);
                var use = Minecraft.class.getDeclaredMethod("startUseItem");
                use.setAccessible(true);
                use.invoke(mc);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            } finally {
                mc.hitResult = previous;
            }
        } else if (!a[0].equals("VIEW")) throw new AssertionError(cmd);
        commands.remove();
        System.out.println("TLM_USE done " + cmd);
        mc.player.connection.sendCommand("list");
    }
}
