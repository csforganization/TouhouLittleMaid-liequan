package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTaskEnableEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBowAttack;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.item.ItemKappaCompass;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/** Isolated server only. Observe real menus; optionally start sleep or dismiss the tagged fixture's menu. */
public final class AppearanceProbe implements DedicatedServerModInitializer {
    private static final Map<Integer, Integer> REFRESHES = new HashMap<>();

    public static void refreshed(EntityMaid maid) {
        REFRESHES.merge(maid.getId(), 1, Integer::sum);
        System.out.println("TLM_REFRESH maid=" + maid.getUUID() + " id=" + maid.getId() + " paused=" + maid.guiOpening);
    }

    @Override
    public void onInitializeServer() {
        MaidTaskEnableEvent.CALLBACK.register(event -> {
            var maid = event.getEntityMaid();
            if (!maid.entityTags().contains("tlm_cancel_bow")) return;
            var uid = event.getTargetTask().getUid();
            if (TaskBowAttack.UID.equals(uid)) event.setCanceled(true);
            System.out.println("TLM_TASK_EVENT id=" + maid.getId() + " task=" + uid + " denied=" + event.isCanceled());
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
                dispatcher.register(Commands.literal("tlm_appearance").requires(src -> src.getEntity() == null)
                        .executes(ctx -> observe(ctx.getSource().getLevel(), "state"))
                        .then(Commands.literal("close").executes(ctx -> observe(ctx.getSource().getLevel(), "close")))
                        .then(Commands.literal("home").executes(ctx -> observe(ctx.getSource().getLevel(), "home")))
                        .then(Commands.literal("second").executes(ctx -> observe(ctx.getSource().getLevel(), "second")))
                        .then(Commands.literal("compass").executes(ctx -> compass(ctx.getSource().getLevel())))
                        .then(Commands.literal("sleep").executes(ctx -> observe(ctx.getSource().getLevel(), "sleep")))));
    }

    private static int compass(ServerLevel level) {
        var stack = new ItemStack(InitItems.KAPPA_COMPASS);
        var dimension = level.dimension().identifier();
        var work = new BlockPos(10, 79, 9);
        var idle = work.west();
        ItemKappaCompass.addDimension(dimension, stack);
        ItemKappaCompass.addPoint(Activity.WORK, work, stack);
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        var loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();
        var copy = stack.copy();
        ItemKappaCompass.addPoint(Activity.IDLE, idle, copy);
        boolean isolated = ItemKappaCompass.getRecordCount(stack) == 1 && ItemKappaCompass.getRecordCount(copy) == 2
                && work.equals(ItemKappaCompass.getPoint(Activity.REST, stack))
                && idle.equals(ItemKappaCompass.getPoint(Activity.REST, copy));
        String result;
        try {
            ItemKappaCompass.addPoint(Activity.IDLE, idle, loaded);
            ItemKappaCompass.addPoint(Activity.REST, idle.west(), loaded);
            var again = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, loaded).getOrThrow()).getOrThrow();
            result = dimension.equals(ItemKappaCompass.getDimension(again))
                    && work.equals(ItemKappaCompass.getPoint(Activity.WORK, again))
                    && idle.equals(ItemKappaCompass.getPoint(Activity.IDLE, again))
                    && idle.west().equals(ItemKappaCompass.getPoint(Activity.REST, again)) ? "ok" : "wrong";
        } catch (UnsupportedOperationException e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println("TLM_COMPASS isolated=" + isolated + " resume=" + result);
        return 1;
    }

    private static int observe(ServerLevel level, String action) {
        String tag = action.equals("second") ? "tlm_second" : "tlm_test";
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof EntityMaid maid) || !maid.entityTags().contains(tag)) continue;
            if (action.equals("sleep")) maid.startSleeping(maid.blockPosition());
            int open = 0;
            int container = -1;
            for (var other : level.getAllEntities()) {
                if (other instanceof ServerPlayer player && player.containerMenu instanceof AbstractMaidContainer menu
                        && menu.getMaid() == maid) {
                    if (action.equals("close")) player.closeContainer();
                    if (player.containerMenu == menu) {
                        open++;
                        container = menu.containerId;
                    }
                }
            }
            if (action.equals("home") || action.equals("second")) {
                var pos = maid.getSchedulePos();
                var nearest = pos.getNearestPos(maid);
                var center = maid.getHomePosition();
                System.out.println("TLM_HOME " + tag + " id=" + maid.getId() + " menu=" + container
                        + " open=" + open + " paused=" + maid.guiOpening + " home=" + maid.isHomeModeEnable()
                        + " dimension=" + pos.getDimension() + " distance2="
                        + (nearest == null ? -1 : (int) nearest.distSqr(maid.blockPosition()))
                        + " center=" + center.getX() + "," + center.getY() + "," + center.getZ()
                        + " radius=" + maid.getHomeRadius() + " refresh=" + REFRESHES.getOrDefault(maid.getId(), 0)
                        + " target=" + (maid.getTarget() == null ? "-" : maid.getTarget().getUUID()));
                return 1;
            }
            System.out.println("TLM_APPEARANCE open=" + open + " paused=" + maid.guiOpening + " sleeping="
                    + maid.isSleeping() + " id=" + maid.getId() + " profile=" + maid.getModelId() + "/" + maid.getSoundPackId());
            return 1;
        }
        System.out.println("TLM_APPEARANCE missing");
        return 0;
    }
}
