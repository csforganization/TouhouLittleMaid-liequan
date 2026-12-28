package com.github.tartaricacid.touhoulittlemaid.migration;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemStacksResourceHandler;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ResourceHandlerSlot;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.MaidMainContainer;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.ValueInput;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static com.github.tartaricacid.touhoulittlemaid.migration.LegacyAudit.*;
import static com.github.tartaricacid.touhoulittlemaid.migration.WorldFiles.require;

/** 服务器已拿到的实物才是来源。没有世界遍历、区块票、离线玩家查询或逐刻扫描。 */
public final class LegacyEncounter {
    private LegacyEncounter() {}

    public static final String CONVERTED = "LiequanCarrierVersion";
    private static final String MESSAGE = "message.touhou_little_maid.migration.";
    private enum Change { UPDATED, REPAIRED, UNCHANGED, INVALID, LOCATION, CONFLICT }
    private static final String FILM = NS + "film";
    private static final String SLAB = NS + "smart_slab_has_maid";
    private static final String PHOTO = NS + "photo";
    private static final int MAX_DEPTH = 32;
    private static final int MAX_ITEMS = 4096;
    private static final AtomicLong NEXT_WARNING = new AtomicLong();

    public interface Menu {
        void tlm$observeFor(ServerPlayer player);
    }

    /** 普通开箱在初次同步时完成。密集箱子借用原版后续同步，每次仅取已出现的槽号。 */
    public static final class VisibleSlots {
        // 原版在服务端主线程同步所有界面。共享计数器只包含两个整数，不持有服务器、菜单或玩家。
        private static final int PER_MENU = 4;
        private static final int PER_SERVER = 8;
        private static final ThreadLocal<Budget> SERVER_WORK = ThreadLocal.withInitial(Budget::new);

        private static final class Budget {
            int tick;
            int remaining = PER_SERVER;
        }

        private final ServerPlayer viewer;
        private final Budget shared = SERVER_WORK.get();
        private int tick;
        private int remaining = PER_MENU;
        @Nullable private BitSet pending;

        public VisibleSlots(ServerPlayer viewer) {
            this.viewer = viewer;
        }

        private void resetBudget() {
            int now = viewer.level().getServer().getTickCount();
            if (tick != now) {
                tick = now;
                remaining = PER_MENU;
            }
            if (shared.tick != now) {
                shared.tick = now;
                shared.remaining = PER_SERVER;
            }
        }

        public void changed(AbstractContainerMenu menu, Slot slot, ItemStack stack) {
            if (pending != null) pending.clear(slot.index);
            if (stack.isEmpty() || slot.isFake() || !candidate(stack)) return;
            // 排除合成结果、预览、商店、管理面板等非实物。重新取槽防止排队期间被移走或替换。
            if (!physical(menu, slot, stack)) return;
            resetBudget();
            if (remaining <= 0 || shared.remaining <= 0) {
                if (pending == null) pending = new BitSet();
                pending.set(slot.index);
                return;
            }
            var result = upgrade(viewer.level(), stack);
            if (result != Change.UNCHANGED) {
                remaining--;
                shared.remaining--;
            }
            if (result == Change.UPDATED) slot.setChanged();
        }

        private boolean physical(AbstractContainerMenu menu, Slot slot, ItemStack stack) {
            Container storage = slot.container;
            if (storage != viewer.getInventory() && storage != viewer.getEnderChestInventory()
                    && !(storage instanceof BlockEntity) && !(storage instanceof CompoundContainer)
                    && !(storage instanceof ContainerEntity)) {
                if (!(menu instanceof MaidMainContainer panel)) return false;
                var maid = panel.getMaid();
                if (maid == null || !maid.isAddedToLevel() || maid.legacyBlocked()) return false;
                // 女仆普通槽由 StackCopySlot 在 setChanged 时写回。功能槽必须仍是这只女仆的当前实物。
                if (slot instanceof ResourceHandlerSlot) return true;
                if (storage != maid.getBackpackManager().loadedUtilityInventory()) return false;
            }
            int position = slot.getContainerSlot();
            return position >= 0 && position < storage.getContainerSize() && storage.getItem(position) == stack;
        }

        public void resume(AbstractContainerMenu menu) {
            if (pending == null) return;
            resetBudget();
            while (remaining > 0 && shared.remaining > 0) {
                int index = pending.nextSetBit(0);
                if (index < 0) break;
                pending.clear(index);
                if (index < menu.slots.size()) {
                    var slot = menu.getSlot(index);
                    changed(menu, slot, slot.getItem());
                }
            }
            if (pending.isEmpty()) pending = null;
        }
    }

    /** 世界加载、方块交互和物品使用入口都走同一套校验。失败时不消费，不修改原栈。 */
    public static boolean ready(ServerLevel level, ItemStack stack, @Nullable Player viewer) {
        Change result;
        try {
            var data = stack.get(InitDataComponent.MAID_INFO);
            if (data == null || stack.getCount() != 1) {
                result = Change.INVALID;
            } else if (LegacyMigration.onEncounter(level.getServer()) && needsUpgrade(level, stack)) {
                result = upgrade(level, stack);
            } else {
                // 已完成预检、已转换和当前版本的载体也可能在后续存档中损坏。
                var raw = LegacyRecord.source(data);
                if (!validSnapshot(level, raw, stack.is(InitItems.FILM))) {
                    result = Change.INVALID;
                } else if (MaidArchive.get(level).heldWrite(LegacyRecord.uuid(raw, Entity.TAG_UUID))) {
                    result = Change.CONFLICT;
                } else if (!raw.contains(CONVERTED)) {
                    return true;
                } else {
                    // 开箱后到真正使用之间可能又读过一次存档。已签收的旧载体只认首次登记的原件。
                    String state = stack.is(InitItems.FILM) ? "film" : stack.is(InitItems.PHOTO) ? "photo" : "slab";
                    var claim = MaidArchive.get(level).claim(level, LegacyRecord.uuid(raw, Entity.TAG_UUID),
                            LegacyRecord.uuid(raw, "Owner"), state, raw);
                    if (claim == MaidArchive.LegacyClaim.SAME) return true;
                    result = claim == MaidArchive.LegacyClaim.LOCATION ? Change.LOCATION : Change.CONFLICT;
                }
            }
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            warn(null, failure);
            result = Change.INVALID;
        }
        if (result == Change.UPDATED || result == Change.REPAIRED) return true;
        if (viewer != null) {
            var key = switch (result) {
                case LOCATION -> "location";
                case CONFLICT -> "conflict";
                default -> "invalid";
            };
            viewer.sendSystemMessage(Component.translatable(MESSAGE + key));
        }
        return false;
    }

    public static void admitted(Entity entity, boolean fromDisk) {
        if (!(entity.level() instanceof ServerLevel level) || !LegacyMigration.onEncounter(level.getServer())) return;
        if (entity instanceof ItemEntity drop) {
            var item = drop.getItem();
            if (candidate(item)) {
                var updated = item.copy();
                if (upgrade(level, updated) == Change.UPDATED) drop.setItem(updated);
            }
        } else if (fromDisk && entity instanceof EntityTombstone grave && !grave.legacyBlocked()) {
            var world = MaidWorldData.get(level);
            if (world != null) world.encounterTombstone(grave);
            inventory(level, grave.getItems());
        } else if (fromDisk && entity instanceof ArmorStand stand) {
            equipment(level, stand);
        } else if (fromDisk && entity instanceof ItemFrame frame && candidate(frame.getItem())) {
            var item = frame.getItem().copy();
            if (upgrade(level, item) == Change.UPDATED) frame.setItem(item, false);
        }
    }

    public static void contents(ServerLevel level, EntityMaid maid) {
        inventory(level, maid.getMaidInv());
        inventory(level, maid.getMaidBauble());
        inventory(level, maid.getItemManager().getHideInv());
        inventory(level, maid.getItemManager().getTaskInv());
        var utility = maid.getBackpackManager().loadedUtilityInventory();
        if (utility != null) {
            // 两种功能槽都返回实物。重复 setItem 会触发储罐灌装或重置熔炉进度。
            for (int i = 0; i < utility.getContainerSize(); i++) {
                var stack = utility.getItem(i);
                if (candidate(stack)) upgrade(level, stack);
            }
        }
        equipment(level, maid);
    }

    private static void equipment(ServerLevel level, LivingEntity entity) {
        for (var slot : EquipmentSlot.values()) {
            var stack = entity.getItemBySlot(slot);
            if (candidate(stack)) upgrade(level, stack);
        }
    }

    private static void inventory(ServerLevel level, ItemStacksResourceHandler slots) {
        for (int i = 0; i < slots.size(); i++) {
            if (slots.getResource(i).isBlank()) continue;
            var item = ItemUtil.getStack(slots, i);
            if (candidate(item) && upgrade(level, item) == Change.UPDATED) ItemsUtil.setStackInSlot(slots, i, item);
        }
    }

    /** 区分首次出现的世界数据和物品放出。预建索引只跳过登记，仍然校验实际载入的记录。 */
    public static boolean original(CompoundTag tag, boolean grave) {
        if (grave) return !tag.contains("MaidId");
        return old(tag) && (tag.contains("MaidInventory") || tag.contains("MaidBaubleInventory")
                || tag.contains("MaidSchedulePos") || tag.getCompoundOrEmpty(ATTACHMENTS).contains(LegacyBackpack.KEY));
    }

    @Nullable
    public static CompoundTag original(ValueInput input, boolean grave) {
        var tag = LegacyRecord.source(input);
        return tag != null && original(tag, grave) ? tag : null;
    }

    public static boolean valid(ServerLevel level, CompoundTag tag, boolean grave) {
        return validate(level, tag, grave, false, true);
    }

    public static boolean validSnapshot(ServerLevel level, CompoundTag tag, boolean film) {
        return validate(level, tag, false, film, false);
    }

    private static boolean validate(ServerLevel level, CompoundTag tag, boolean grave, boolean film, boolean world) {
        try {
            identity(tag, "UUID");
            if (world) {
                require(tag.contains(Entity.TAG_POS), "坐标缺失");
                LegacyRecord.passengers(tag);
            }
            var conversion = new Conversion(level);
            if (grave) {
                identity(tag, "OwnerId");
                LegacyRecord.entity(tag, conversion.audit.ops);
                LegacyRecord.name(tag, "MaidName", conversion.audit.ops);
                if (tag.contains("MaidId")) identity(tag, "MaidId");
                for (Tag slot : LegacyAudit.checkSlots(tag, "TombstoneItems", 256)) {
                    conversion.item((CompoundTag) slot, 0, false);
                }
            } else {
                if (!world || tag.contains("Owner")) identity(tag, "Owner");
                if (!world) {
                    require(MaidItemStorageHelper.isStoredMaid(tag), "invalid carrier");
                    require(film || tag.getFloatOr("Health", 20) > 0, "invalid carrier health");
                    require(!tag.contains(Entity.TAG_PASSENGERS) || tag.get(Entity.TAG_PASSENGERS) instanceof ListTag list
                            && list.isEmpty(), "carrier contains passengers");
                }
                if (old(tag) || tag.contains(CONVERTED)) {
                    conversion.maid(tag, film, 0, false);
                } else {
                    // 洌泉自身的存档仍允许按槽恢复缺失模组的物品，不让一个坏槽拖累整个背包。
                    LegacyRecord.maid(tag, conversion.audit.ops);
                    conversion.audit.maidAttachments(tag.getCompoundOrEmpty(ATTACHMENTS));
                }
            }
            return true;
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError failure) {
            failed(tag, failure);
            return false;
        }
    }

    public static void snapshotFailed(EntityMaid maid, Throwable failure) {
        warn(maid.getUUID(), failure);
    }

    public static void failed(CompoundTag tag, Throwable failure) {
        warn(LegacyRecord.uuid(tag, "UUID"), failure);
    }

    /** 召回或放出已经提交，外观等后续通知异常不能中断扣除载体和同步。 */
    public static void notificationFailed(EntityMaid maid, Throwable failure) {
        TouhouLittleMaid.LOGGER.warn("Liequan carrier notification failed for {} ({})",
                maid.getUUID(), failure.getClass().getSimpleName());
    }

    private static void warn(@Nullable UUID id, Throwable error) {
        // 批量坏记录或反复开箱不能刷屏。编解码器异常可能包含聊天等内容，只记类型和 UUID。
        long now = Util.getMillis();
        long previous = NEXT_WARNING.get();
        if (previous > now || !NEXT_WARNING.compareAndSet(previous, now + 10_000L)) return;
        TouhouLittleMaid.LOGGER.warn("Liequan kept original legacy data for {} ({})",
                id == null ? "unidentified carrier" : id, error.getClass().getSimpleName());
    }

    private static boolean old(CompoundTag data) {
        return !data.contains("MaidAutomation") && !data.contains(CONVERTED)
                && !data.contains(MaidArchive.GENERATION) && !data.contains(MaidArchive.REVISION);
    }

    private static boolean needsUpgrade(ServerLevel level, ItemInstance stack) {
        var data = stack.get(InitDataComponent.MAID_INFO);
        if (data == null || !stack.is(InitItems.SMART_SLAB_HAS_MAID) && !stack.is(InitItems.PHOTO) && !stack.is(InitItems.FILM)) {
            return false;
        }
        var tag = LegacyRecord.source(data);
        return old(tag) || orphaned(level, tag);
    }

    private static boolean orphaned(ServerLevel level, CompoundTag tag) {
        if (tag.getIntOr(CONVERTED, 0) != 1) return false;
        var id = LegacyRecord.uuid(tag, Entity.TAG_UUID);
        return id == null || MaidArchive.get(level).needsEncounter(level, id);
    }

    private static boolean candidate(ItemStack stack) {
        return !stack.isEmpty() && (stack.has(InitDataComponent.MAID_INFO)
                || stack.has(DataComponents.CONTAINER) || stack.has(DataComponents.BUNDLE_CONTENTS)
                || stack.has(DataComponents.CHARGED_PROJECTILES));
    }

    /** 先读不可变模板。空盒和已完成的载体不复制 NBT，已转换物品只查其 UUID 的索引。 */
    private static boolean contains(ServerLevel level, ItemInstance stack, int depth, int[] left) throws IOException {
        require(depth <= MAX_DEPTH && --left[0] >= 0, "container limit");
        if (needsUpgrade(level, stack)) return true;
        var box = stack.get(DataComponents.CONTAINER);
        if (box != null) {
            for (var child : box.nonEmptyItems()) if (contains(level, child, depth + 1, left)) return true;
        }
        var bag = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bag != null) {
            for (var child : bag.items()) if (contains(level, child, depth + 1, left)) return true;
        }
        var chamber = stack.get(DataComponents.CHARGED_PROJECTILES);
        if (chamber != null) {
            for (var child : chamber.items()) if (contains(level, child, depth + 1, left)) return true;
        }
        return false;
    }

    private static Change upgrade(ServerLevel level, ItemStack stack) {
        Conversion conversion = null;
        try {
            if (!contains(level, stack, 0, new int[]{MAX_ITEMS})) return Change.UNCHANGED;
            conversion = new Conversion(level);
            var next = stack.copy();
            boolean rewritten = conversion.plan(next, 0);
            if (conversion.rows.isEmpty()) return Change.UNCHANGED;
            var archive = MaidArchive.get(level);
            for (var row : conversion.rows.values()) {
                var status = archive.claim(level, row.id, row.owner, row.state, row.snapshot);
                if (status == MaidArchive.LegacyClaim.LOCATION) return Change.LOCATION;
                if (status == MaidArchive.LegacyClaim.CONFLICT) return Change.CONFLICT;
            }
            // 验证整组以后才提交。容器及相邻物品保持原槽号，完全不经过抽取、插入或掉落逻辑。
            if (rewritten) {
                // 只提交实际变化的组件。其他模组的运行时组件不经过存档编解码器。
                copyChange(stack, next, InitDataComponent.MAID_INFO);
                copyChange(stack, next, DataComponents.CONTAINER);
                copyChange(stack, next, DataComponents.BUNDLE_CONTENTS);
                copyChange(stack, next, DataComponents.CHARGED_PROJECTILES);
            }
            for (var row : conversion.rows.values()) {
                archive.encounter(level, row.id, row.owner, row.state, row.name, row.snapshot);
            }
            return rewritten ? Change.UPDATED : Change.REPAIRED;
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError failure) {
            warn(conversion == null ? null : conversion.checking, failure);
            return Change.INVALID;
        }
    }

    private static <T> void copyChange(ItemStack stack, ItemStack next, DataComponentType<T> type) {
        var changed = next.get(type);
        if (changed != stack.get(type)) stack.set(type, changed);
    }

    private static UUID identity(CompoundTag tag, String key) throws IOException {
        var id = LegacyRecord.uuid(tag, key);
        require(id != null && !id.equals(Util.NIL_UUID), "invalid identity");
        return id;
    }

    private record Row(UUID id, UUID owner, String state, String name, CompoundTag snapshot) {}

    private static final class Conversion {
        private final ServerLevel level;
        private final LegacyAudit audit;
        private final Map<UUID, Row> rows = new LinkedHashMap<>();
        private int remaining = MAX_ITEMS;
        @Nullable private UUID checking;

        private Conversion(ServerLevel level) {
            this.level = level;
            audit = new LegacyAudit(level.registryAccess());
        }

        /** 只重建通往旧载体的那条容器路径，保留槽号、非持久化组件和每层收纳袋的选中位置。 */
        private boolean plan(ItemStack stack, int depth) throws IOException {
            if (stack.isEmpty()) return false;
            require(depth <= MAX_DEPTH && --remaining >= 0, "container limit");
            boolean changed = false;
            if (needsUpgrade(level, stack)) {
                var data = stack.get(InitDataComponent.MAID_INFO);
                require(LegacyRecord.bounded(LegacyRecord.source(data)), "carrier limit");
                var tag = data.copyTag();
                changed = old(tag);
                String type = stack.is(InitItems.FILM) ? FILM : stack.is(InitItems.PHOTO) ? PHOTO : SLAB;
                carrier(tag, type, stack.getCount(), depth, true);
                if (changed) stack.set(InitDataComponent.MAID_INFO, CustomData.of(tag));
            }
            var box = stack.get(DataComponents.CONTAINER);
            if (box != null) {
                var slots = box.allItemsCopyStream().toList();
                boolean replaced = false;
                for (var child : slots) replaced |= plan(child, depth + 1);
                if (replaced) {
                    stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(slots));
                    changed = true;
                }
            }
            var bag = stack.get(DataComponents.BUNDLE_CONTENTS);
            if (bag != null) {
                ArrayList<ItemStackTemplate> items = null;
                for (int i = 0; i < bag.items().size(); i++) {
                    var child = bag.items().get(i).create();
                    if (!plan(child, depth + 1)) continue;
                    if (items == null) items = new ArrayList<>(bag.items());
                    items.set(i, ItemStackTemplate.fromNonEmptyStack(child));
                }
                if (items != null) {
                    var updated = new BundleContents(items);
                    if (bag.getSelectedItemIndex() >= 0) {
                        var mutable = new BundleContents.Mutable(updated);
                        mutable.toggleSelectedItem(bag.getSelectedItemIndex());
                        updated = mutable.toImmutable();
                    }
                    stack.set(DataComponents.BUNDLE_CONTENTS, updated);
                    changed = true;
                }
            }
            var chamber = stack.get(DataComponents.CHARGED_PROJECTILES);
            if (chamber != null) {
                var items = chamber.itemCopies();
                boolean replaced = false;
                for (var child : items) replaced |= plan(child, depth + 1);
                if (replaced) {
                    stack.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.ofNonEmpty(items));
                    changed = true;
                }
            }
            return changed;
        }

        private void carrier(CompoundTag tag, String type, int count, int depth, boolean rewrite) throws IOException {
            require(count == 1 && MaidItemStorageHelper.isStoredMaid(tag), "invalid carrier");
            boolean original = old(tag);
            var id = identity(tag, "UUID");
            checking = id;
            var owner = identity(tag, "Owner");
            boolean film = type.equals(FILM);
            require(film || tag.getFloatOr("Health", 20) > 0, "invalid carrier health");
            require(!tag.contains(Entity.TAG_PASSENGERS) || tag.get(Entity.TAG_PASSENGERS) instanceof ListTag list
                    && list.isEmpty(), "carrier contains passengers");
            if (!original && (!rewrite || !orphaned(level, tag))) {
                if (tag.contains(CONVERTED)) {
                    maid(tag, film, depth, false);
                } else {
                    LegacyRecord.maid(tag, audit.ops);
                    audit.maidAttachments(tag.getCompoundOrEmpty(ATTACHMENTS));
                }
                return;
            }
            maid(tag, film, depth, rewrite);
            if (!rewrite) return;
            if (original) {
                if (film) MaidItemStorageHelper.sanitizeFilmMaidData(tag);
                else LegacyBackpack.upgradeCarrier(level, tag, audit);
                tag.putInt(CONVERTED, 1);
            }
            var snapshot = tag.copy();
            snapshot.remove(Entity.TAG_PASSENGERS);
            String name = tag.contains(Entity.TAG_CUSTOM_NAME)
                    ? ComponentSerialization.CODEC.parse(audit.ops, tag.get(Entity.TAG_CUSTOM_NAME)).getOrThrow().getString()
                    : "女仆";
            String state = film ? "film" : type.equals(PHOTO) ? "photo" : "slab";
            require(rows.putIfAbsent(id, new Row(id, owner, state, name, snapshot)) == null, "duplicate carrier");
        }

        private void maid(CompoundTag tag, boolean film, int depth, boolean rewrite) throws IOException {
            audit.maid(tag, film, tag.getIntOr(CONVERTED, 0) == 1);
            var state = tag.getCompoundOrEmpty("MaidBackpackState");
            for (var child : state.values()) {
                for (var entry : ((CompoundTag) child).getListOrEmpty("Items")) item((CompoundTag) entry, depth + 1, rewrite);
            }
            for (String key : INVENTORIES.keySet()) {
                for (var slot : tag.getCompoundOrEmpty(key).getListOrEmpty("stacks")) {
                    item((CompoundTag) slot, depth + 1, rewrite);
                }
            }
            for (var value : tag.getCompoundOrEmpty("equipment").values()) item((CompoundTag) value, depth + 1, rewrite);
            var bag = tag.getCompoundOrEmpty(ATTACHMENTS).getCompoundOrEmpty(LegacyBackpack.KEY);
            for (var slot : bag.getListOrEmpty("Items")) item((CompoundTag) slot, depth + 1, rewrite);
        }

        private void item(CompoundTag stack, int depth, boolean rewrite) throws IOException {
            if (stack.isEmpty()) return;
            require(depth <= MAX_DEPTH && --remaining >= 0, "container limit");
            var type = stack.getStringOr("id", "");
            audit.item(stack, type);
            var components = stack.getCompoundOrEmpty("components");
            if (type.equals(FILM) || type.equals(SLAB) || type.equals(PHOTO)) {
                var tag = components.getCompoundOrEmpty(INFO);
                carrier(tag, type, stack.getIntOr("count", 1), depth, rewrite);
            }
            for (var row : components.getListOrEmpty("minecraft:container")) {
                item(((CompoundTag) row).getCompoundOrEmpty("item"), depth + 1, rewrite);
            }
            for (var row : components.getListOrEmpty("minecraft:bundle_contents")) item((CompoundTag) row, depth + 1, rewrite);
            for (var row : components.getListOrEmpty("minecraft:charged_projectiles")) item((CompoundTag) row, depth + 1, rewrite);
        }
    }
}
