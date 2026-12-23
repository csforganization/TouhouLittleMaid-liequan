package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.client.gui.block.MaidBeaconGui;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import snownee.jade.api.Accessor;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.EntityAccessor;
import snownee.jade.api.JadeIds;
import snownee.jade.api.view.ViewGroup;
import snownee.jade.impl.WailaClientRegistration;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;

/** Observe the actual Jade callback, never invoke a TLM provider or send a Jade request. */
public final class JadeProbe implements ClientModInitializer {
    private final ConcurrentLinkedQueue<String> commands = new ConcurrentLinkedQueue<>();
    private String label;
    private String target;
    private String previous;
    private int elapsed;
    private int changed;
    private int last;
    private boolean registered;
    private BlockEntityMaidBeacon opened;
    private boolean pending;
    private volatile boolean saved;

    @Override
    public void onInitializeClient() {
        Thread.startVirtualThread(() -> {
            try (var reader = new BufferedReader(new InputStreamReader(System.in))) {
                for (String line; (line = reader.readLine()) != null; ) commands.add(line);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (message.getContents() instanceof TranslatableContents text
                    && text.getKey().equals("message.touhou_little_maid.tombstone.not_yours.1")) {
                System.out.println("TLM_JADE server denied");
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        System.out.println("TLM_TEST ready");
    }

    private static String items(Accessor<?> accessor) {
        var tag = accessor.getServerData().get(JadeIds.UNIVERSAL_ITEM_STORAGE.toString());
        if (tag == null) return "none";
        var group = accessor.decodeFromNbt(ViewGroup.listCodec(ItemStack.OPTIONAL_STREAM_CODEC), tag).orElseThrow();
        return group.getKey() + "=" + group.getValue().stream().flatMap(view -> view.views.stream())
                .map(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()) + "*" + stack.getCount())
                .sorted().collect(Collectors.joining(","));
    }

    private void observe(Accessor<?> accessor, String text) {
        String hit = accessor instanceof BlockAccessor block ? block.getPosition().toShortString().replace(" ", "")
                : accessor instanceof EntityAccessor entity && entity.getEntity() instanceof EntityTombstone ? "grave" : "other";
        if (!hit.equals(target)) return;
        last = elapsed;
        String row = hit + " normal=" + !accessor.showDetails() + " items=" + items(accessor)
                + " hud=" + text.replace('\n', ' ').replace('\r', ' ');
        if (!row.equals(previous)) {
            changed = elapsed;
            previous = row;
            System.out.println("TLM_JADE view " + label + " " + row);
        }
    }

    private void tick(Minecraft mc) {
        if (Files.exists(mc.gameDirectory.toPath().resolve("checked"))) {
            mc.stop();
            return;
        }
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;
        if (opened != null) {
            if (mc.gui.screen() instanceof MaidBeaconGui && ++elapsed == 12) {
                String data = " cost=" + opened.getEffectCost() * 900 + " capacity=" + opened.getMaxStorage()
                        + " stored=" + opened.getStoragePower();
                Screenshot.grab(mc.gameDirectory, "config.png", mc.gameRenderer.mainRenderTarget(), 1,
                        result -> System.out.println("TLM_JADE gui" + data));
            }
            return;
        }
        if (mc.gui.screen() != null) return;
        if (!registered) {
            WailaClientRegistration.instance().addTooltipCollectedCallback((box, accessor) -> {
                if (label != null && !pending) observe(accessor, box.getTooltip().getNarration());
            });
            registered = true;
        }
        if (saved) {
            System.out.println("TLM_JADE shot " + label + " " + previous);
            pending = saved = false;
            label = null;
        }
        if (label == null) {
            String command = commands.poll();
            if (command == null) return;
            if (command.equals("open")) {
                if (!(mc.hitResult instanceof BlockHitResult hit)
                        || !(mc.level.getBlockEntity(hit.getBlockPos()) instanceof BlockEntityMaidBeacon lamp)) {
                    throw new AssertionError("Not targeting lamp");
                }
                opened = lamp;
                elapsed = 0;
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                return;
            }
            if (command.equals("take")) {
                if (!(mc.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof EntityTombstone stone)
                        || !mc.player.getMainHandItem().isEmpty()) throw new AssertionError("Not targeting grave empty-handed");
                mc.gameMode.interact(mc.player, stone, hit, InteractionHand.MAIN_HAND);
                System.out.println("TLM_JADE take " + stone.getUUID());
                return;
            }
            String[] args = command.split(" ");
            label = args[0];
            target = args[1];
            elapsed = last = changed = 0;
            previous = null;
        }
        if (++elapsed == 300) throw new AssertionError("No stable Jade hit for " + label + ": " + mc.hitResult + " / " + previous);
        // Keep join notifications away from the right side of the first tooltip.
        if (!pending && previous != null && elapsed - changed >= 32 && elapsed - last <= 3 && mc.player.tickCount >= 190) {
            pending = true;
            Screenshot.grab(mc.gameDirectory, label + ".png", mc.gameRenderer.mainRenderTarget(), 1, result -> saved = true);
        }
    }
}
