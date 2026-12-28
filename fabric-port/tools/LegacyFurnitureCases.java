package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBox;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityChair;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntitySit;
import com.github.tartaricacid.touhoulittlemaid.entity.monster.EntityFairy;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChair;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyStack;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static dev.liequan.smoke.LegacyWorldProbe.*;

final class LegacyFurnitureCases {
    private static final String HELD = "LiequanHeldEntityData";
    private static final String BAD_TEXT = "a".repeat(40_000);
    private static final BlockPos AT = new BlockPos(4, 121, 7);
    private static final BlockPos FAR = new BlockPos(24157, 121, 24585);

    private static final class Chair extends EntityChair {
        Chair(ServerLevel level) {
            super(level);
        }

        ItemStack drop() {
            return getKilledStack();
        }
    }

    private static CompoundTag save(Entity entity) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, entity.registryAccess());
        entity.saveWithoutId(output);
        return output.buildResult();
    }

    private static boolean contains(CompoundTag root, CompoundTag original) {
        var held = root.getCompoundOrEmpty(HELD);
        return !held.contains(HELD) && original.entrySet().stream().allMatch(e -> e.getValue().equals(held.get(e.getKey())));
    }

    private static void load(Entity entity, CompoundTag fields, List<String> problems) {
        var name = entity.getClass().getSimpleName();
        entity.setPos(Vec3.atBottomCenterOf(AT));
        var raw = save(entity);
        raw.merge(fields);
        var original = raw.copy();
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), entity.registryAccess());
        try {
            entity.load(TagValueInput.create(ProblemReporter.DISCARDING, entity.registryAccess(), raw));
            if (!raw.equals(original)) problems.add(name + "-mutated");
            var written = save(entity);
            if (!contains(written, fields)) problems.add(name + "-lost");
            entity.load(TagValueInput.create(ProblemReporter.DISCARDING, entity.registryAccess(), written));
            if (!contains(save(entity), fields)) problems.add(name + "-resaved");
            var values = entity.getEntityData().getNonDefaultValues();
            if (values != null) {
                ClientboundSetEntityDataPacket.STREAM_CODEC.encode(buf, new ClientboundSetEntityDataPacket(entity.getId(), values));
                var data = ClientboundSetEntityDataPacket.STREAM_CODEC.decode(buf);
                if (buf.isReadable() || data.id() != entity.getId()) problems.add(name + "-packet");
            }
        } catch (RuntimeException | StackOverflowError error) {
            problems.add(name + "-" + error.getClass().getSimpleName());
        } finally {
            buf.release();
        }
    }

    static void otherFields(ServerLevel level, List<String> problems) {
        var owner = new CompoundTag();
        owner.putIntArray("Owner", new int[]{15, 37});
        load(new EntityBroom(level), owner, problems);
        var seat = new Chair(level);
        load(seat, owner, problems);
        var placed = ItemChair.getSpawnChair(level, owner(level), seat.drop(), AT, 0);
        if (placed == null || !contains(save(placed), owner) || placed.getOwnerReference() == null
                || !placed.getOwnerReference().matches(owner(level))) {
            problems.add("chair-owner-after-drop");
        }
        var height = new CompoundTag();
        height.putDouble("mounted_height", 1.0e30);
        load(new Chair(level), height, problems);
        var box = new EntityBox(level);
        var stage = new CompoundTag();
        stage.putLong("OpenStage", 4294967298L);
        stage.putInt("TextureIndex", -41);
        load(box, stage, problems);
        if (box.getOpenStage() != EntityBox.FIRST_STAGE || box.getTextureIndex() < 0
                || box.getTextureIndex() >= EntityBox.MAX_TEXTURE_SIZE) problems.add("box-state");
        var fairy = new EntityFairy(level);
        var style = new CompoundTag();
        style.putLong("FairyType", 4294967400L);
        style.putInt("IsBaby", 2);
        load(fairy, style, problems);
        if (fairy.isBaby() || fairy.getFairyTypeOrdinal() != new EntityFairy(level).getFairyTypeOrdinal()) {
            problems.add("fairy-state");
        }
        for (int index = 0; index < EntityBox.MAX_TEXTURE_SIZE; index++) {
            var healthy = new EntityBox(level);
            healthy.setPos(Vec3.atBottomCenterOf(AT));
            var raw = save(healthy);
            raw.putInt("OpenStage", index % 3);
            raw.putInt("TextureIndex", index);
            healthy.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), raw));
            if (healthy.getTextureIndex() != index || healthy.getOpenStage() != index % 3 || save(healthy).contains(HELD)) {
                problems.add("healthy-box-" + index);
            }
        }
    }

    static void run(ServerLevel level) {
        var problems = new ArrayList<String>();
        var data = new CompoundTag();
        data.putString("model_id", BAD_TEXT);
        data.putFloat("mounted_height", Float.NaN);
        var chair = new Chair(level);
        load(chair, data, problems);
        if (!chair.getModelId().equals("touhou_little_maid:cushion") || !Float.isFinite(chair.getMountedHeight())) {
            problems.add("chair-display");
        } else {
            var drop = chair.drop();
            var replaced = ItemChair.getSpawnChair(level, owner(level), drop, AT, 0);
            if (!LegacyStack.displayOnly(drop) || replaced == null || !contains(save(replaced), data)) problems.add("chair-drop");
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                ItemStack.STREAM_CODEC.encode(buf, drop);
                var remote = ItemStack.STREAM_CODEC.decode(buf);
                if (buf.isReadable() || !LegacyStack.displayOnly(remote) || buf.writerIndex() > 512
                        || remote.getOrDefault(InitDataComponent.STORAGE_DATA_TAG, new CompoundTag()).contains(HELD)) {
                    problems.add("chair-drop-wire");
                }
            } finally {
                buf.release();
            }
        }
        var seat = new EntitySit(EntitySit.TYPE, level);
        var sitting = new CompoundTag();
        sitting.putString("SitJoyType", BAD_TEXT);
        sitting.store("AssociatedBlockPos", BlockPos.CODEC, FAR);
        load(seat, sitting, problems);
        if (!seat.getJoyType().isEmpty() || seat.getAssociatedBlockPos().equals(FAR) || level.hasChunkAt(FAR)) {
            problems.add("seat-reference");
        }
        for (long n : List.of(-95L, 65537L, 4294967321L)) {
            var orb = new EntityPowerPoint(EntityPowerPoint.TYPE, level);
            var value = new CompoundTag();
            value.putLong("Value", n);
            load(orb, value, problems);
            if (orb.getValue() != 0) problems.add("invalid-power-" + n);
        }
        var healthy = new Chair(level);
        healthy.setPos(Vec3.atBottomCenterOf(AT));
        healthy.setModelId("custom_pack:old_chair");
        healthy.setMountedHeight(1.5f);
        healthy.setOwner(owner(level));
        var clean = save(healthy);
        healthy.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), clean));
        if (save(healthy).contains(HELD) || !healthy.getModelId().equals("custom_pack:old_chair")
                || healthy.getMountedHeight() != 1.5f || !healthy.getOwnerReference().matches(owner(level))) {
            problems.add("healthy-chair");
        }
        System.out.println("TLM_PROBE CHECK chair and seat wire, drops, 3 power values, valid owner " + problems);
        check(problems.isEmpty(), "old auxiliary entities " + problems);
    }
}
