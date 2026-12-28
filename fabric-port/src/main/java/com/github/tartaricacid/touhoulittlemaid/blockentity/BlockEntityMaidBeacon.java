package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityPowerPoint;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.item.ItemMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;

import java.util.List;

public class BlockEntityMaidBeacon extends BlockEntityBase {
    public static final String POTION_INDEX_TAG = "PotionIndex";
    public static final String STORAGE_POWER_TAG = "StoragePower";
    public static final String OVERFLOW_DELETE_TAG = "OverflowDelete";
    private static final String EFFECT_COST_TAG = "EffectCostPerPulse";
    private static final String MAX_STORAGE_TAG = "MaxStorage";

    private int potionIndex = -1;
    private float storagePower = 0f;
    private boolean overflowDelete = false;
    // 仅用于同步：服务端记录上次结算时的配置，客户端记录收到的值。不随区块或掉落物保存。
    private float syncedCost;
    private float syncedCapacity;

    public BlockEntityMaidBeacon(BlockPos blockPos, BlockState blockState) {
        super(InitBlocks.MAID_BEACON_BE, blockPos, blockState);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, BlockEntityMaidBeacon beacon) {
        // 按坐标错峰；每 80 刻一次，在 20 TPS 下每小时结算 900 次。
        long offset = level.getGameTime() + pos.hashCode();
        if (offset % 80 != 0) {
            return;
        }
        float cost = beacon.getEffectCost();
        float capacity = beacon.getMaxStorage();
        // 配置重载后，即使灯未开启或余额不足，也要刷新已在观察的玩家。
        if (cost != beacon.syncedCost || capacity != beacon.syncedCapacity) {
            beacon.syncedCost = cost;
            beacon.syncedCapacity = capacity;
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
        }
        if (beacon.potionIndex != -1 && beacon.storagePower >= cost) {
            if (cost > 0) {
                beacon.setStoragePower(beacon.storagePower - cost);
            }
            BeaconEffect effectByIndex = BeaconEffect.getEffectByIndex(beacon.potionIndex);
            beacon.updateBeaconEffect(level, effectByIndex.getEffect());
        }
        beacon.updateAbsorbPower(level);
    }

    private void updateBeaconEffect(Level world, Holder<MobEffect> potion) {
        AABB inflate = new AABB(getBlockPos()).inflate(8, 8, 8);
        List<EntityMaid> list = world.getEntitiesOfClass(EntityMaid.class, inflate, LivingEntity::isAlive);
        for (EntityMaid maid : list) {
            maid.addEffect(new MobEffectInstance(potion, 100, 1, true, true));
        }
    }

    private void updateAbsorbPower(Level world) {
        int range = MiscConfig.SHRINE_LAMP_MAX_RANGE.get();
        AABB inflate = new AABB(getBlockPos()).inflate(range, range, range);
        List<EntityPowerPoint> list = world.getEntitiesOfClass(EntityPowerPoint.class, inflate, Entity::isAlive);
        for (EntityPowerPoint powerPoint : list) {
            if (powerPoint.value <= 0) continue;
            float addNum = this.getStoragePower() + powerPoint.value / 100.0f;
            if (addNum <= this.getMaxStorage()) {
                this.setStoragePower(addNum);
                powerPoint.spawnExplosionParticle();
                powerPoint.discard();
            } else if (overflowDelete) {
                powerPoint.spawnExplosionParticle();
                powerPoint.discard();
            }
        }
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        components.get(InitDataComponent.STORAGE_DATA_TAG);
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putInt(POTION_INDEX_TAG, potionIndex);
        output.store(STORAGE_POWER_TAG, Codec.FLOAT, storagePower);
        output.putBoolean(OVERFLOW_DELETE_TAG, overflowDelete);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        tag.putFloat(EFFECT_COST_TAG, getEffectCost());
        tag.putFloat(MAX_STORAGE_TAG, getMaxStorage());
        return tag;
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var raw = LegacyRecord.source(input);
        if (raw != null) readValues(raw);
        else {
            int index = input.getIntOr(POTION_INDEX_TAG, -1);
            float power = input.getFloatOr(STORAGE_POWER_TAG, 0f);
            storagePower = Float.isFinite(power) && power >= 0 ? power : 0;
            potionIndex = index >= -1 && index < BeaconEffect.COUNT && storagePower == power ? index : -1;
            overflowDelete = input.getBooleanOr(OVERFLOW_DELETE_TAG, false);
        }
        if (level != null && level.isClientSide()) {
            syncedCost = input.getFloatOr(EFFECT_COST_TAG, syncedCost);
            syncedCapacity = input.getFloatOr(MAX_STORAGE_TAG, syncedCapacity);
        }
    }

    public void loadData(CompoundTag data) {
        loadHeldData(data);
        readValues(data);
    }

    private void readValues(CompoundTag data) {
        boolean index = !data.contains(POTION_INDEX_TAG) || LegacyRecord.integer(data.get(POTION_INDEX_TAG), -1, BeaconEffect.COUNT - 1);
        float power = data.getFloatOr(STORAGE_POWER_TAG, data.contains(STORAGE_POWER_TAG) ? Float.NaN : 0);
        boolean amount = Float.isFinite(power) && power >= 0;
        boolean discard = !data.contains(OVERFLOW_DELETE_TAG) || LegacyRecord.integer(data.get(OVERFLOW_DELETE_TAG), 0, 1);
        boolean valid = index && amount && discard;
        if (!valid) holdFields(data, POTION_INDEX_TAG, STORAGE_POWER_TAG, OVERFLOW_DELETE_TAG);
        potionIndex = valid ? data.getIntOr(POTION_INDEX_TAG, -1) : -1;
        // 保留降低配置上限之前已存入的余额。异常时先停止消耗和溢出删除。
        storagePower = amount ? power : 0;
        overflowDelete = valid && data.getBooleanOr(OVERFLOW_DELETE_TAG, false);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (this.level instanceof ServerLevel serverLevel) {
            ItemStack itemStack = ItemMaidBeacon.blockEntityToItemStack(serverLevel.registryAccess(), this);
            Block.popResource(serverLevel, pos, itemStack);
        }
    }

    public int getPotionIndex() {
        return potionIndex;
    }

    public void setPotionIndex(int potionIndex) {
        this.potionIndex = potionIndex >= -1 && potionIndex < BeaconEffect.COUNT ? potionIndex : -1;
        this.refresh();
    }

    public float getStoragePower() {
        return storagePower;
    }

    public void setStoragePower(float storagePower) {
        this.storagePower = storagePower;
        this.refresh();
    }

    public boolean isOverflowDelete() {
        return overflowDelete;
    }

    public void setOverflowDelete(boolean overflowDelete) {
        this.overflowDelete = overflowDelete;
        this.refresh();
    }

    public float getEffectCost() {
        if (level != null && level.isClientSide()) {
            return syncedCost;
        }
        return (float) (MiscConfig.SHRINE_LAMP_EFFECT_COST.get() / 900);
    }

    public float getMaxStorage() {
        if (level != null && level.isClientSide()) {
            return syncedCapacity;
        }
        return MiscConfig.SHRINE_LAMP_MAX_STORAGE.get().floatValue();
    }

    public enum BeaconEffect {
        SPEED(MobEffects.SPEED),
        FIRE_RESISTANCE(MobEffects.FIRE_RESISTANCE),
        STRENGTH(MobEffects.STRENGTH),
        RESISTANCE(MobEffects.RESISTANCE),
        REGENERATION(MobEffects.REGENERATION);

        private static final BeaconEffect[] EFFECTS = values();
        private static final int COUNT = EFFECTS.length;
        private final Holder<MobEffect> effect;

        BeaconEffect(Holder<MobEffect> effect) {
            this.effect = effect;
        }

        public static BeaconEffect getEffectByIndex(int index) {
            return EFFECTS[Mth.clamp(index, 0, COUNT - 1)];
        }

        public Holder<MobEffect> getEffect() {
            return effect;
        }
    }
}
