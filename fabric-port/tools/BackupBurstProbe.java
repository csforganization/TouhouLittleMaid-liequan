package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.item.ItemFilm;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;

/** Console-only fixture for the maid in backup_smoke.py. No replacement clock, writer or list implementation. */
public final class BackupBurstProbe implements DedicatedServerModInitializer {
    private static final UUID TARGET = new UUID(0, 1800);
    private static final UUID OWNER = UUID.fromString("c6de4cbd-59ca-3417-af5a-6760e70d8788");

    private static void hiddenFilm(ServerLevel level) {
        var nether = level.getServer().getLevel(Level.NETHER);
        var data = MaidWorldData.get(level);
        var pos = new BlockPos(8, 80, 8);
        var maid = new EntityMaid(level);
        maid.setUUID(TARGET);
        maid.setOwnerReference(EntityReference.of(OWNER));
        maid.setPos(4104.5, 80, 4104.5);
        if (!level.addFreshEntity(maid) || level.getEntity(TARGET) != null || !data.containsMaid(TARGET)) {
            throw new AssertionError("Hidden maid was not indexed");
        }
        var film = ItemFilm.maidToFilm(maid);
        var original = film.copy();
        if (ItemFilm.spawnFromFilm(film, nether, pos) != null) throw new AssertionError("Duplicated hidden maid");
        maid.discard();
        if (data.containsMaid(TARGET)) throw new AssertionError("Discard left a stale index");

        // No maid index can protect this case. Do both attempts in the same tick, before a save or ticket.
        var stand = new ArmorStand(level, 4104.5, 80, 4104.5);
        stand.setUUID(TARGET);
        if (!level.addFreshEntity(stand) || nether.getEntityInAnyDimension(TARGET) != null || data.containsMaid(TARGET)
                || ItemFilm.spawnFromFilm(film, level, pos) != null || ItemFilm.spawnFromFilm(film, nether, pos) != null
                || !ItemStack.matches(original, film)) throw new AssertionError("Hidden non-maid conflict");
        stand.discard();
        var restored = ItemFilm.spawnFromFilm(film, nether, pos);
        if (restored == null || nether.getEntity(TARGET) != restored || !OWNER.equals(restored.getOwnerReference().getUUID())
                || ItemFilm.spawnFromFilm(film, level, pos) != null) throw new AssertionError("Wrong retry or duplicate");
        restored.discard();
        if (data.containsMaid(TARGET)) throw new AssertionError("Visible discard left a stale index");
        System.out.println("TLM_HIDDEN_FILM hidden discard, unindexed stand, same and cross dimension, retry, visible discard");
    }

    @Override
    public void onInitializeServer() {
        // Observe actual entity ticks, not just the world clock. Never force a save in the death test.
        MaidTickEvent.CALLBACK.register(event -> {
            var maid = event.getMaid();
            if (!TARGET.equals(maid.getUUID())) return;
            long time = maid.level().getGameTime();
            if (time == 1799 || time == 1800) {
                var owner = maid.getOwnerReference();
                System.out.println("TLM_BACKUP_TICK time=" + time + " dying=" + maid.isDeadOrDying()
                        + " owner=" + (owner == null ? "none" : owner.getUUID()));
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_hidden_film").requires(source -> source.getEntity() == null).executes(ctx -> {
                    hiddenFilm(ctx.getSource().getLevel());
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_backup_state").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    var data = MaidWorldData.get(level);
                    if (data == null) throw new IllegalStateException("Missing maid world data");
                    System.out.println("TLM_BACKUP_STATE loaded=" + (level.getEntityInAnyDimension(TARGET) != null)
                            + " indexed=" + data.containsMaid(TARGET));
                    var entries = data.getInfos(OWNER);
                    if (entries != null) {
                        for (var entry : entries) {
                            System.out.println("TLM_BACKUP_ROW " + entry.ownerId() + " " + entry.entityId() + " "
                                    + entry.dimension() + " " + entry.chunkPos().toShortString());
                        }
                    }
                    return 1;
                })));
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_backup_burst").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    var server = ctx.getSource().getServer();
                    var maid = (EntityMaid) level.getEntity(TARGET);
                    var profile = new GameProfile(maid.getOwnerReference().getUUID(), "TlmTest");
                    var owner = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
                    var seen = new HashSet<>(MaidBackupsManager.getMaidBackupFiles(owner, maid.getUUID()));
                    int errors = 0;
                    long start = System.currentTimeMillis();
                    for (int xp = 1; xp <= 14; xp++) {
                        maid.setExperience(xp);
                        MaidBackupsManager.save(server, maid);
                        MaidBackupsManager.awaitPendingBackups();
                        var names = MaidBackupsManager.getMaidBackupFiles(owner, maid.getUUID());
                        var values = new ArrayList<Integer>();
                        for (String name : names) {
                            var tag = MaidBackupsManager.getMaidBackFile(owner, maid.getUUID(), name);
                            values.add(tag.getCompoundOrEmpty("fabric:attachments").getCompoundOrEmpty("touhou_little_maid:stats")
                                    .getIntOr("experience", -1));
                        }
                        boolean ok = !names.isEmpty() && seen.add(names.getFirst()) && names.size() == Math.min(seen.size(), 3);
                        for (int i = 0; i < Math.min(3, xp); i++) {
                            ok &= i < values.size() && values.get(i) == xp - i;
                        }
                        if (!ok) errors++;
                        System.out.println("TLM_BURST xp=" + xp + " ok=" + ok + " values=" + values + " files=" + names);
                    }
                    long elapsed = System.currentTimeMillis() - start;
                    // A sequence lasting less than 12 seconds must contain at least one collision.
                    System.out.println("TLM_BURST_DONE errors=" + errors + " elapsedMs=" + elapsed);
                    return errors == 0 && elapsed >= 0 && elapsed < 12000 ? 1 : 0;
                })));
    }
}
