package com.github.tartaricacid.touhoulittlemaid.entity.passive;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidDeathEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTombstoneEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.function.Consumer;

@MaidManagerDef(alias = "deathManager", exposeView = true)
public class MaidDeathManager {
    private static final String TOMBSTONE_HANDLED = "MaidTombstoneHandled";
    private final EntityMaid maid;
    private TombstoneState tombstoneState = TombstoneState.READY;

    private enum TombstoneState { READY, COLLECTING, HANDLED }

    public MaidDeathManager(EntityMaid maid) {
        this.maid = maid;
    }

    void save(ValueOutput output) {
        // 死亡动画结束前可能存档。恢复后 remove(KILLED) 不能再次交付背包和胶片。
        if (tombstoneState == TombstoneState.HANDLED) {
            output.putBoolean(TOMBSTONE_HANDLED, true);
        }
    }

    void read(ValueInput input, boolean legacy) {
        // 1.0.24 在死亡动画开始前就已交接物品，却没有持久化 alreadyDropped。
        tombstoneState = maid.isDeadOrDying() && (legacy || input.getBooleanOr(TOMBSTONE_HANDLED, false))
                ? TombstoneState.HANDLED : TombstoneState.READY;
    }

    void die(DamageSource cause, Consumer<DamageSource> superDie) {
        if (maid.getMaidBauble().fireEvent((b, s) -> b.onDeath(maid, s, cause))) {
            return;
        }
        var event = new MaidDeathEvent(maid, cause);
        MaidDeathEvent.CALLBACK.invoker().post(event);
        if (!event.isCanceled()) {
            // 清除死亡时需要清除的内容
            maid.clearFire();
            maid.setTicksFrozen(0);
            maid.setSharedFlagOnFire(false);
            maid.removeAllEffects();
            // 最后父类方法
            superDie.accept(cause);
            // 额外发送女仆所处坐标
            this.sendMaidPos();
        }
    }

    void dropEquipment(ServerLevel level) {
        if (tombstoneState != TombstoneState.READY) {
            return;
        }
        var owner = maid.getOwnerReference();
        if (owner != null) {
            // 背包和胶片的扩展回调也可能触发 remove(KILLED)。组装期间防重入，但不把死亡标记写进胶片。
            tombstoneState = TombstoneState.COLLECTING;
            // 掉出世界的判断
            Vec3 position = Vec3.atBottomCenterOf(maid.blockPosition());
            // 防止卡在基岩里？
            if (maid.getY() < maid.level.getMinY() + 5) {
                position = new Vec3(position.x, maid.level.getMinY() + 5, position.z);
            }
            if (maid.getY() > maid.level.getMaxY()) {
                position = new Vec3(position.x, maid.level.getMaxY(), position.z);
            }
            EntityTombstone tombstone = new EntityTombstone(level, owner.getUUID(), position);
            tombstone.setMaidName(maid.getDisplayName());
            tombstone.linkMaid(maid.getUUID(), maid.archiveGeneration);

            maid.getItemManager().addItemsToTomb(tombstone);
            tombstoneState = TombstoneState.HANDLED;

            // 物品已从女仆身上移出。回调若中途改坏物品再抛错，只能在尚未交付时恢复原内容。
            var callback = MaidTombstoneEvent.CALLBACK.invoker();
            if (callback != MaidTombstoneEvent.EMPTY) {
                var items = tombstone.getItems();
                var before = new ArrayList<ItemStackWithSlot>();
                for (int i = 0; i < items.size(); i++) {
                    if (items.getAmountAsInt(i) > 0) before.add(new ItemStackWithSlot(i, ItemUtil.getStack(items, i)));
                }
                var event = new MaidTombstoneEvent(maid, tombstone);
                try {
                    callback.onTombstone(event);
                } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                    TouhouLittleMaid.LOGGER.warn("Tombstone callback failed for {} ({})",
                            maid.getUUID(), failure.getClass().getSimpleName());
                    if (!event.isCanceled() && !tombstone.isRemoved() && tombstone.levelCallback == EntityInLevelCallback.NULL) {
                        var replacement = new EntityTombstone(level, owner.getUUID(), position);
                        replacement.setMaidName(maid.getDisplayName());
                        replacement.linkMaid(maid.getUUID(), maid.archiveGeneration);
                        for (var slot : before) ItemsUtil.setStackInSlot(replacement.getItems(), slot.slot(), slot.stack());
                        tombstone = replacement;
                    }
                }
                if (event.isCanceled() || tombstone.isRemoved()) return;
            }

            if (!placeTombstone(level, tombstone)) {
                TouhouLittleMaid.LOGGER.error("Could not place tombstone {} for maid {} at {} in {}",
                        tombstone.getUUID(), maid.getUUID(), tombstone.blockPosition(), level.dimension());
                return;
            }
            // 全局记录
            MaidWorldData maidWorldData = MaidWorldData.get(level);
            if (maidWorldData != null) {
                maidWorldData.addTombstones(maid, tombstone);
            }
        }
    }

    private static boolean placeTombstone(ServerLevel level, EntityTombstone tombstone) {
        // getEntity 只看可见实体。用原版入场登记表判断占用，用区段回调辨认扩展已放入的同一实例。
        boolean occupied = level.entityManager.isLoaded(tombstone.getUUID());
        if (tombstone.levelCallback != EntityInLevelCallback.NULL) {
            return tombstone.level() == level && occupied;
        }
        if (occupied) {
            tombstone.setUUID(Mth.createInsecureUUID(tombstone.getRandom()));
        }
        return level.addFreshEntity(tombstone);
    }

    void remove(Entity.RemovalReason reason) {
        if (reason == Entity.RemovalReason.KILLED && maid.level instanceof ServerLevel level) {
            this.dropEquipment(level);
        }
    }

    private void sendMaidPos() {
        if (maid.isDead() && maid.level instanceof ServerLevel level
                && level.getGameRules().get(GameRules.SHOW_DEATH_MESSAGES)
                && maid.getOwner() instanceof ServerPlayer serverPlayer) {
            // 支持旅行地图格式
            // [name:"name", x:-136, y:36, z:48, dim:minecraft:the_nether]
            BlockPos blockPos = maid.blockPosition();
            Identifier model = Identifier.tryParse(maid.getModelId());
            String name = model == null ? EntityMaid.ENTITY_ID.getPath() : model.getPath();
            String msg = """
                    [name:"%s", x:%d, y:%d, z:%d, dim:%s]""".formatted(
                    name,
                    blockPos.getX(), blockPos.getY(), blockPos.getZ(),
                    maid.level.dimension().identifier().toString()
            );
            OutgoingChatMessage message = OutgoingChatMessage.create(PlayerChatMessage.system(msg));
            serverPlayer.sendChatMessage(message, false, ChatType.bind(ChatType.CHAT, serverPlayer));
        }
    }

    interface View {
        MaidDeathManager getDeathManager();
    }
}
