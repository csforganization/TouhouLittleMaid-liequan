package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.concurrent.LinkedBlockingQueue;

/** Two independent listeners; no direct sound or movement method calls. */
public final class AltarWalkProbe implements ClientModInitializer {
    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private String watch;
    private int ticks;
    private boolean airborne;

    private final SoundEventListener listener = (sound, event, range) -> {
        if (watch == null || sound.getY() < 80) return;
        System.out.println("TLM_WALK sound " + watch + " " + sound.getIdentifier() + " " + sound.getSource()
                + " " + sound.getX() + " " + sound.getY() + " " + sound.getZ() + " " + sound.getVolume()
                + " " + sound.getPitch());
    };

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        Thread.startVirtualThread(() -> {
            try (var input = new BufferedReader(new InputStreamReader(System.in))) {
                for (String line; (line = input.readLine()) != null; ) commands.add(line);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        System.out.println("TLM_TEST ready");
    }

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        String line = commands.peek();
        if (line == null || mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) return;
        var player = mc.player;
        if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL) throw new AssertionError("Not survival");
        String[] a = line.split(" ");
        switch (a[0]) {
            case "USE" -> {
                var pos = new BlockPos(8, 83, 4);
                if (!BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString().equals(a[1])
                        || player.distanceToSqr(Vec3.atCenterOf(pos)) > 20.25) return;
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false));
            }
            case "WATCH" -> {
                if (watch != null) throw new AssertionError("Overlapping samples");
                int y = Integer.parseInt(a[3]);
                for (int x = Integer.parseInt(a[2]); x <= Integer.parseInt(a[5]); x++) {
                    var pos = new BlockPos(x, y, Integer.parseInt(a[4]));
                    var state = mc.level.getBlockState(pos);
                    if (a[1].startsWith("altar_")) {
                        if (!(mc.level.getBlockEntity(pos) instanceof BlockEntityAltar altar)) return;
                        state = altar.getStorageState();
                    }
                    if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(a[6])
                            || !BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(pos.above()).getBlock()).toString().equals(a[7])) return;
                }
                watch = a[1];
                airborne = false;
                mc.getSoundManager().addListener(listener);
            }
            case "GO" -> {
                if (ticks == 0 && (!player.onGround() || Math.abs(player.getX() - 5.5) > .01
                        || Math.abs(player.getZ() - 4.5) > .01)) return;
                player.setYRot(-90);
                boolean forward = player.getX() < 9.4;
                mc.options.keyUp.setDown(forward);
                if (++ticks > 80 || player.getX() > 10.99 || player.getY() < 86) throw new AssertionError(player.position());
                if (forward || player.getDeltaMovement().horizontalDistanceSqr() > .00001) return;
            }
            case "LAND" -> {
                double target = Double.parseDouble(a[1]);
                if (!player.onGround() && player.getY() > target + 2) airborne = true;
                if (!airborne || !player.onGround() || Math.abs(player.getY() - target) > .001) return;
            }
            case "END" -> {
                if (!a[1].equals(watch)) throw new AssertionError(watch);
                if (++ticks < 14) return;
                mc.getSoundManager().removeListener(listener);
                watch = null;
            }
            default -> throw new AssertionError(line);
        }
        System.out.println("TLM_WALK done " + line + " at " + player.position() + " health " + player.getHealth());
        ticks = 0;
        commands.remove();
    }
}
