package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.IdentityHashMap;
import java.util.concurrent.LinkedBlockingQueue;

/** Test client only. Track each terrain particle from construction to its first extracted quad. */
public final class AltarDustProbe implements ClientModInitializer {
    private static final IdentityHashMap<Object, Integer> particles = new IdentityHashMap<>();
    private static BlockPos target;
    private static int serial;
    private final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
    private int ticks;
    private int held;
    private final SoundEventListener listener = (sound, event, range) -> {
        if (BlockPos.containing(sound.getX(), sound.getY(), sound.getZ()).equals(target)) {
            System.out.println("TLM_DUST sound " + sound.getIdentifier());
        }
    };

    public static void created(Object particle, BlockState state, double x, double y, double z) {
        if (target == null) return;
        x -= target.getX();
        y -= target.getY();
        z -= target.getZ();
        if (Math.max(Math.abs(x - .5), Math.max(Math.abs(y - .5), Math.abs(z - .5))) > .61) return;
        particles.put(particle, ++serial);
        System.out.println("TLM_DUST birth " + serial + " " + BuiltInRegistries.BLOCK.getKey(state.getBlock())
                + " " + x + " " + y + " " + z);
    }

    public static void extracted(Object particle, TextureAtlasSprite sprite) {
        Integer id = particles.remove(particle);
        if (id != null) System.out.println("TLM_DUST quad " + id + " " + sprite.contents().name());
    }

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
        String[] a = line.split(" ");
        if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL) throw new AssertionError("Expected survival");
        var attack = mc.options.keyAttack;
        if (++ticks > 160) {
            attack.setDown(false);
            throw new AssertionError(line + " hit=" + mc.hitResult + " player=" + mc.player.position() + " held=" + held);
        }
        String hand = BuiltInRegistries.ITEM.getKey(mc.player.getMainHandItem().getItem()).toString();
        switch (a[0]) {
            case "USE", "WATCH" -> {
                var pos = new BlockPos(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                var state = mc.level.getBlockState(pos);
                if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(a[4])) return;
                if (a[0].equals("USE")) {
                    if (!hand.equals(a[5]) || mc.player.distanceToSqr(Vec3.atCenterOf(pos)) > 20.25) return;
                    mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false));
                } else {
                    if (mc.level.getBlockEntity(pos) instanceof BlockEntityAltar altar) state = altar.getStorageState();
                    if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(a[5])) return;
                    mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos));
                    if (ticks < 5) return;
                    if (target != null || attack.isDown()) throw new AssertionError("Unfinished observation");
                    target = pos;
                    serial = 0;
                    mc.getSoundManager().addListener(listener);
                }
            }
            case "HOLD" -> {
                boolean air = mc.level.getBlockState(target).isAir();
                boolean interrupt = a[3].equals("interrupt");
                if (air || (interrupt && held == 16)) {
                    attack.setDown(false);
                    if (air == interrupt || held < 2) throw new AssertionError("Unexpected block state");
                    System.out.println("TLM_DUST released " + held + " air=" + air);
                } else {
                    if (!hand.equals(a[1]) || !mc.mouseHandler.isMouseGrabbed()
                            || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                            || !target.equals(hit.getBlockPos()) || hit.getDirection() != Direction.valueOf(a[2])) {
                        if (held == 0) return;
                        attack.setDown(false);
                        throw new AssertionError("Changed target: " + mc.hitResult);
                    }
                    if (held++ == 0) {
                        System.out.println("TLM_DUST press " + hit.getDirection() + " " + hand);
                        // A fresh press starts a target even at the same position with the same tool.
                        // Holding alone only drives continueAttack; five ticks may consume break delay.
                        attack.setDown(true);
                        KeyMapping.click(attack.getDefaultKey());
                    } else if (!mc.gameMode.isDestroying()) throw new AssertionError("Mining interrupted");
                    return;
                }
            }
            case "END" -> {
                if (ticks < 14 || mc.gameMode.isDestroying() || attack.isDown()) return;
                if (mc.level.getBlockState(target).isAir() != a[2].equals("broken")) return;
                System.out.println("TLM_DUST end " + a[1] + " count=" + serial + " unseen=" + particles.size());
                mc.getSoundManager().removeListener(listener);
                particles.clear();
                target = null;
                held = 0;
            }
            default -> throw new AssertionError(line);
        }
        commands.remove();
        ticks = 0;
        System.out.println("TLM_DUST done " + line);
    }
}
