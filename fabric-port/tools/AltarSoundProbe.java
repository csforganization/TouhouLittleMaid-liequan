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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/** Observe real block events at the selected coordinate on both sides of a survival break. */
public final class AltarSoundProbe implements ClientModInitializer {
    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private final List<String> heard = new ArrayList<>();
    private BlockPos target;
    private String pending;
    private int ticks;
    private final SoundEventListener listener = (sound, event, range) -> {
        if (!BlockPos.containing(sound.getX(), sound.getY(), sound.getZ()).equals(target)) return;
        String id = sound.getIdentifier().toString();
        System.out.println("TLM_AUDIO sound " + id + " " + sound.getSource() + " " + sound.getX() + " "
                + sound.getY() + " " + sound.getZ() + " " + sound.getVolume() + " " + sound.getPitch());
        if (id.endsWith(".hit") || id.endsWith(".break")) heard.add(id);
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
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) return;
        if (pending == null) {
            pending = commands.poll();
            ticks = 0;
        }
        if (pending == null) return;
        if (mc.player.isCreative()) throw new AssertionError("Expected survival");
        var words = pending.split(" ");
        String hand = BuiltInRegistries.ITEM.getKey(mc.player.getMainHandItem().getItem()).toString();
        switch (words[0]) {
            case "USE", "WATCH" -> {
                var pos = new BlockPos(Integer.parseInt(words[1]), Integer.parseInt(words[2]), Integer.parseInt(words[3]));
                var state = mc.level.getBlockState(pos);
                if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(words[4])) return;
                if (words[0].equals("USE")) {
                    if (!hand.equals(words[5]) || mc.player.distanceToSqr(Vec3.atCenterOf(pos)) > 20.25) return;
                    var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
                    mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                } else {
                    if (target != null) throw new AssertionError("Previous listener not removed");
                    if (mc.level.getBlockEntity(pos) instanceof BlockEntityAltar altar) state = altar.getStorageState();
                    if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(words[5])) return;
                    target = pos;
                    heard.clear();
                    mc.getSoundManager().addListener(listener);
                }
            }
            case "MINE" -> {
                if (mc.level.getBlockState(target).isAir()) {
                    if (ticks == 0) throw new AssertionError("Already broken");
                    mc.gameMode.stopDestroyBlock();
                } else {
                    if (!hand.equals(words[1]) || mc.player.distanceToSqr(Vec3.atCenterOf(target)) > 20.25) return;
                    if (ticks++ == 0) mc.gameMode.startDestroyBlock(target, Direction.SOUTH);
                    else mc.gameMode.continueDestroyBlock(target, Direction.SOUTH);
                    return;
                }
            }
            case "REPORT" -> {
                if (!mc.level.getBlockState(target).isAir() || ++ticks < 10) return;
                mc.getSoundManager().removeListener(listener);
                System.out.println("TLM_AUDIO events " + words[1] + " [" + String.join(",", heard) + "]");
                target = null;
            }
            default -> throw new AssertionError(pending);
        }
        System.out.println("TLM_AUDIO done " + pending);
        pending = null;
    }
}
