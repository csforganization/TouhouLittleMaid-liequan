package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.api.MaidActivityRewards;
import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import cn.sh1rocu.touhoulittlemaid.util.transfer.SafeItemStacks;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidWorkSections;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.InventoryAstrolabe;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen.State.*;

/** 每顶帽子保留一份工单。每轮只做一次近距离交互，正在走的路线不会被下一顶帽子改写。 */
public final class CookingWork {
    /** 工作中的掉落仍可由玩家捡走，但暂时不和附近其他物品合堆。 */
    public interface KitchenDrop {
        void tlm$keepSeparateUntil(long tick);
    }

    private record Lease(UUID maid, int slot, long until, List<UUID> drops) {}
    private static final Map<BlockEntity, Lease> CLAIMS = new WeakHashMap<>();
    private static final boolean HAS_SUPPLIES = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("kaleidoscope_cookery");
    private static final int AUTO = -1;
    private static final int SECOND = -2;
    private final Map<Integer, Job> jobs = new HashMap<>();
    private final Map<Integer, Long> nextSearch = new HashMap<>();
    private final Map<Integer, Kitchen.State> states = new HashMap<>();
    private final Map<BlockPos, Long> blocked = new HashMap<>();
    private final KitchenRoute route = new KitchenRoute();
    private Object revision;
    private int cursor;
    private boolean striking;
    private boolean idle;
    private WalkTarget stroll;
    private long nextAction;
    private static final int PREPARE_TICKS = 4;
    private Job upcoming;
    private Job staged;
    private long prepareAt;
    private long idleUntil;
    private long lastStock;
    private int lastGear;
    private int lastLimit;
    private boolean hadHat;
    private KitchenWater water;
    private KitchenSupplies utensils;
    private KitchenSupplies.Request handling;
    private long scanTick = Long.MIN_VALUE;
    private List<BlockPos> scanned = List.of();
    private boolean scannedTables;
    private BlockPos scanCenter;
    private int scanRadius;
    private Identifier scanDimension;

    private static final class Job {
        final String dimension;
        final BlockPos pos;
        final Identifier recipe;
        final List<ItemStack> plan;
        final List<ItemStack> reserve;
        final String target;
        final Identifier goal;
        final List<UUID> drops = new ArrayList<>();
        String recipeDefinition = "";
        String goalDefinition = "";
        int added;
        int turns;
        boolean started;
        boolean loaded;
        boolean finishing;
        boolean outside;
        boolean stationWater;
        boolean openedTap;
        BlockPos cauldron;
        CustomData checkedHat;
        boolean checkedBound;
        long nextPoll;
        long nextDraw;
        long approachUntil;
        TavernKitchen.Batch batch;
        // 只在本次举桶与接液之间持有。读档、关菜单和换工作均需重新核对手中实物。
        TankDraw drawing;

        TavernKitchen.Batch barrel(ItemStack hat) {
            if (batch == null) {
                batch = new TavernKitchen.Batch();
                batch.desired = ItemChefHat.brewLevel(hat);
            }
            return batch;
        }

        // 选菜和绑定都由不可变的 CUSTOM_DATA 决定。换帽或原地改选时重新核对，不保存整件饰品。
        void rememberHat(ItemStack hat, ItemChefHat.Selection choice) {
            checkedHat = hat.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
            checkedBound = choice.bound();
        }

        boolean bound(ItemStack hat) {
            return checkedHat == hat.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                    ? checkedBound : ItemChefHat.bound(hat);
        }

        boolean matches(ItemStack hat, ServerLevel level) {
            if (hat == null) return false;
            if (checkedHat == hat.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)) return true;
            var choice = ItemChefHat.selection(hat, level);
            if (choice.bound() && choice.position() == null || choice.hasSelection() && choice.recipe() == null
                    || !target.equals(target(choice.recipe(), choice.position()))) return false;
            rememberHat(hat, choice);
            if (batch != null) {
                // 已开龙头的一瓶照常收取，新目标最迟从下一瓶生效。
                batch.desired = ItemChefHat.brewLevel(hat);
                nextPoll = 0;
            }
            return true;
        }

        Job(String dimension, BlockPos pos, Identifier recipe, List<ItemStack> plan, String target, int added,
            List<ItemStack> reserve, Identifier goal, boolean started) {
            this.dimension = dimension;
            this.pos = pos;
            this.recipe = recipe;
            this.plan = plan;
            this.target = target;
            this.added = added;
            this.reserve = reserve;
            this.goal = goal;
            this.started = started;
        }

        int reserved(ItemStack stack) {
            int count = 0;
            for (int i = added; i < plan.size(); i++) {
                var input = plan.get(i);
                if (CookingItems.same(input, stack)) count += input.getCount();
            }
            for (var unit : reserve) if (CookingItems.same(unit, stack)) count += unit.getCount();
            return count;
        }

        void reserve(List<ItemStack> stock) {
            if (cauldron != null) {
                for (var stack : stock) {
                    if (stack.is(Items.BUCKET)) {
                        stack.shrink(1);
                        break;
                    }
                }
            }
            for (int i = added; i < plan.size(); i++) CookingItems.consume(stock, plan.get(i));
            for (var unit : reserve) CookingItems.consume(stock, unit);
        }

        void remember(ServerLevel level, Cookbook book) {
            recipeDefinition = book.definition(level, recipe);
            if (!goal.equals(recipe)) goalDefinition = book.definition(level, goal);
        }

        boolean canResume(ServerLevel level, Cookbook book, ItemStack hat) {
            if (!started) return false;
            var dish = book.find(recipe);
            var target = book.find(goal);
            if (dish == null || target == null || !matchesPlan(this, dish)) return false;
            if (hat != null) {
                var choice = ItemChefHat.selection(hat, level);
                if (goal.equals(choice.recipe()) && !choice.matchesResult(target)) return false;
            }
            // 旧版工单没有摘要，仍按原有的实物校验接续。已知定义更改时不追加原料或取走锅中物品。
            if (!recipeDefinition.isEmpty() && (recipeDefinition.equals("?") || !recipeDefinition.equals(book.definition(level, recipe))))
                return false;
            if (!goalDefinition.isEmpty() && (goalDefinition.equals("?") || !goalDefinition.equals(book.definition(level, goal))))
                return false;
            remember(level, book);
            nextPoll = 0;
            return true;
        }
    }

    public void save(ValueOutput output) {
        if (utensils != null) utensils.save(output);
        if (jobs.isEmpty()) return;
        var list = output.childrenList("CookingJobs");
        jobs.forEach((slot, job) -> {
            // 接水只做了规划。重启后重新检查真实水位和库存，不能把模拟的水桶记进工单。
            if (job.cauldron != null || job.openedTap && !job.started) return;
            var child = list.addChild();
            child.putInt("slot", slot);
            child.putString("dimension", job.dimension);
            child.store("pos", BlockPos.CODEC, job.pos);
            child.putString("recipe", job.recipe.toString());
            child.putString("target", job.target);
            child.putString("goal", job.goal.toString());
            child.putInt("added", job.added);
            if (job.turns > 0) child.putInt("turns", job.turns);
            child.putBoolean("started", job.started);
            if (!job.recipeDefinition.isEmpty()) child.putString("recipeDefinition", job.recipeDefinition);
            if (!job.goalDefinition.isEmpty()) child.putString("goalDefinition", job.goalDefinition);
            if (job.loaded) child.putBoolean("loaded", true);
            if (job.outside) child.putBoolean("outside", true);
            if (job.batch != null) {
                var aging = child.child("barrel");
                aging.putInt("quality", job.batch.desired);
                aging.putInt("phase", job.batch.phase);
                aging.putInt("remaining", job.batch.remaining);
                aging.putInt("previous", job.batch.levelBefore);
                if (job.batch.outlet != null) aging.store("outlet", BlockPos.CODEC, job.batch.outlet);
            }
            if (!job.drops.isEmpty()) child.store("drops", UUIDUtil.CODEC.listOf(), job.drops);
            child.store("plan", SafeItemStacks.OPTIONAL.listOf(), job.plan);
            if (!job.reserve.isEmpty()) child.store("reserve", SafeItemStacks.OPTIONAL.listOf(), job.reserve);
        });
        if (list.isEmpty()) output.discard("CookingJobs");
    }

    public void read(ValueInput input) {
        readOrders(input.childrenListOrEmpty("CookingJobs"));
        if (HAS_SUPPLIES) input.child(KitchenSupplies.TAG).ifPresent(data -> {
            utensils = new KitchenSupplies();
            utensils.read(data);
        });
    }

    public void readOrders(ValueInput.ValueInputList orders) {
        revision = null;
        utensils = null;
        handling = null;
        idle = false;
        stroll = null;
        jobs.clear();
        states.clear();
        nextSearch.clear();
        blocked.clear();
        scanned = List.of();
        scanTick = Long.MIN_VALUE;
        idleUntil = 0;
        nextAction = 0;
        upcoming = staged = null;
        water = null;
        striking = false;
        for (var child : orders) {
            int slot = child.getIntOr("slot", Integer.MIN_VALUE);
            var position = child.read("pos", BlockPos.CODEC).orElse(null);
            var id = Identifier.tryParse(child.getStringOr("recipe", ""));
            var plan = child.read("plan", SafeItemStacks.OPTIONAL.listOf()).orElse(List.of());
            int added = child.getIntOr("added", 0);
            if (slot < SECOND || slot >= 30 || id == null || id.getPath().isEmpty()
                    || position == null || !validInputs(plan) || added < 0 || added > plan.size()) continue;
            var extra = child.read("reserve", SafeItemStacks.OPTIONAL.listOf()).orElse(List.of());
            var reserve = new ArrayList<>(extra.stream().filter(s -> s.getCount() == 1).limit(512).toList());
            // 1.5 只写当前配方。空字符串也能解析成 minecraft:，不可直接用它作为缺省标识。
            var goal = Identifier.tryParse(child.getStringOr("goal", id.toString()));
            if (goal == null || goal.getPath().isEmpty()) goal = id;
            jobs.put(slot, new Job(child.getStringOr("dimension", ""), position, id, plan, child.getStringOr("target", ""),
                    added, reserve, goal, added > 0 || child.getBooleanOr("started", false)));
            jobs.get(slot).loaded = child.getBooleanOr("loaded", false);
            jobs.get(slot).outside = HAS_SUPPLIES && child.getBooleanOr("outside", false);
            child.child("barrel").ifPresent(aging -> {
                var batch = jobs.get(slot).barrel(ItemStack.EMPTY);
                batch.desired = Math.clamp(aging.getIntOr("quality", 6), 1, 6);
                batch.phase = Math.clamp(aging.getIntOr("phase", 0), 0, 2);
                batch.remaining = Math.clamp(aging.getIntOr("remaining", 0), 0, 64);
                batch.levelBefore = Math.clamp(aging.getIntOr("previous", 0), 0, 6);
                batch.outlet = aging.read("outlet", BlockPos.CODEC).orElse(null);
                if (batch.phase != 0 && batch.outlet == null) batch.phase = 0;
            });
            jobs.get(slot).recipeDefinition = child.getStringOr("recipeDefinition", "");
            jobs.get(slot).goalDefinition = child.getStringOr("goalDefinition", "");
            jobs.get(slot).turns = Math.clamp(child.getIntOr("turns", 0), 0, 4096);
            child.read("drops", UUIDUtil.CODEC.listOf()).ifPresent(list -> jobs.get(slot).drops.addAll(list.stream().limit(16).toList()));
        }
    }

    public String status(int slot) {
        Kitchen.State state = striking ? OVER_LIMIT : states.getOrDefault(slot, IDLE);
        return state.name().toLowerCase(Locale.ROOT);
    }

    public boolean busy() {
        return striking || route.active() || !jobs.isEmpty() || utensils != null && utensils.pending();
    }

    public boolean canStroll() {
        return idle && !busy();
    }

    public void rememberStroll(EntityMaid maid) {
        stroll = maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
    }

    private void stopStroll(EntityMaid maid) {
        if (stroll == null) return;
        if (maid.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == stroll) {
            maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            maid.getNavigation().stop();
        }
        stroll = null;
    }

    public static boolean working(EntityMaid maid) {
        return maid.getTaskManager().isCookingBusy() && maid.getTask() instanceof TaskCooking
                && maid.getScheduleDetail() == Activity.WORK;
    }

    /** 仅在伊吹瓢找到可倒的桶时核对。配方的汤底、待投料和其他工单预留的桶不能被移走。 */
    public int reservedBuckets(ItemStack stack) {
        int count = 0;
        for (var job : jobs.values()) count += job.reserved(stack);
        return count;
    }

    /** 暂停的工单仍要继续出餐。仅选工作餐时核对，换掉绑定厨帽或移除配方后不再占用。 */
    public boolean reservedMeal(EntityMaid maid, ItemStack stack) {
        if (jobs.isEmpty() || !(maid.level() instanceof ServerLevel level)) return false;
        var book = Cookbook.get(level);
        for (var entry : jobs.entrySet()) {
            var job = entry.getValue();
            if (!job.started) continue;
            var dish = book.find(job.recipe);
            var goal = job.recipe.equals(job.goal) ? dish : book.find(job.goal);
            if (dish == null || goal == null) continue;
            int slot = entry.getKey();
            if (slot >= 0) {
                var gear = maid.getMaidBauble();
                if (slot >= gear.size()) continue;
                var hat = ItemUtil.getStack(gear, slot);
                if (!hat.is(InitItems.SCARLET_CHEF_HAT) || !job.matches(hat, level)) continue;
            }
            if (CookingItems.same(dish.result(), stack) || CookingItems.same(goal.result(), stack)) return true;
            for (int i = job.added; i < job.plan.size(); i++) {
                if (CookingItems.same(job.plan.get(i), stack)) return true;
            }
            for (var unit : job.reserve) if (CookingItems.same(unit, stack)) return true;
        }
        return false;
    }

    public boolean striking() {
        return striking;
    }

    /** 换任务只完成已经举到架前、到点可执行的那次归还。其余实物留在库存，绝不再寻路追还。 */
    public void leaveKitchen(ServerLevel level, EntityMaid maid) {
        try {
            if (handling != null && handling.returning() && utensils != null && level.getGameTime() >= nextAction
                    && maid.isAlive() && maid.canBrainMoving() && !maid.isNoAi() && !WorkHand.busy(maid) && WorkGrip.ready(maid)
                    && level.isLoaded(handling.pos()) && KitchenRoute.inRange(maid, handling.pos())
                    && KitchenRoute.near(level, maid, handling.pos())) {
                utensils.use(level, maid, handling, null);
            }
        } catch (RuntimeException | LinkageError unavailable) {
            TouhouLittleMaid.LOGGER.warn("Cannot put away kitchen tool for {} ({})", maid.getUUID(),
                    unavailable.getClass().getSimpleName());
        } finally {
            utensils = null;
            pause(maid);
            // 只保留已与厨具发生交互的工单。光借了工具的计划不能在别的工作里继续占用厨房。
            jobs.values().removeIf(job -> !job.started);
            states.keySet().retainAll(jobs.keySet());
        }
    }

    public void pause(EntityMaid maid) {
        WorkGrip.release(maid);
        handling = null;
        idle = false;
        stopStroll(maid);
        water = null;
        scanned = List.of();
        scanTick = Long.MIN_VALUE;
        blocked.clear();
        idleUntil = 0;
        nextAction = 0;
        upcoming = staged = null;
        route.stop(maid);
        striking = false;
        nextSearch.clear();
        states.replaceAll((slot, state) -> PAUSED);
        if (maid.level() instanceof ServerLevel level) {
            jobs.forEach((slot, job) -> {
                job.drawing = null;
                release(level, maid, slot, job);
            });
        }
    }

    static Map<Integer, ItemStack> hats(EntityMaid maid) {
        var result = new LinkedHashMap<Integer, ItemStack>();
        var gear = maid.getMaidBauble();
        if (gear.containsItem(InitItems.SCARLET_CHEF_HAT)) {
            for (int slot = 0; slot < gear.size(); slot++) {
                var hat = ItemUtil.getStack(gear, slot);
                if (hat.is(InitItems.SCARLET_CHEF_HAT)) result.put(slot, hat);
            }
        }
        return result;
    }

    private void release(ServerLevel level, EntityMaid maid, int slot, Job job) {
        if (route.active() && route.slot() == slot) route.stop(maid);
        if (!job.dimension.equals(level.dimension().identifier().toString()) || !level.isLoaded(job.pos)) return;
        var block = level.getBlockEntity(job.pos);
        var lease = CLAIMS.get(block);
        if (lease != null && lease.slot == slot && lease.maid.equals(maid.getUUID())) CLAIMS.remove(block);
    }

    private void finish(ServerLevel level, EntityMaid maid, int slot, Kitchen.State state, int delay) {
        var job = jobs.remove(slot);
        if (job == staged || staged == null) {
            staged = null;
            WorkGrip.release(maid);
        }
        if (job == upcoming) upcoming = null;
        if (job != null) release(level, maid, slot, job);
        states.put(slot, state);
        nextSearch.put(slot, level.getGameTime() + delay);
    }

    private static String target(Identifier selected, BlockPos bound) {
        return Objects.toString(selected, "") + "/" + (bound == null ? "" : bound.asLong());
    }

    /** 只在备菜和交互时转向。刚结束闲逛、背对厨具时先转身，再让下一次动作使用物品。 */
    private static boolean face(EntityMaid maid, BlockPos pos) {
        var brain = maid.getBrain();
        if (brain.hasMemoryValue(MemoryModuleType.ATTACK_TARGET) || maid.isPassenger()) return true;
        if (brain.getMemory(MemoryModuleType.LOOK_TARGET).orElse(null) instanceof EntityTracker) {
            brain.eraseMemory(MemoryModuleType.LOOK_TARGET);
        }
        double x = pos.getX() + 0.5;
        double z = pos.getZ() + 0.5;
        maid.getLookControl().setLookAt(x, pos.getY() + 0.5, z, 45f, 35f);
        double dx = x - maid.getX();
        double dz = z - maid.getZ();
        if (dx * dx + dz * dz <= 0.01) return true;
        float yaw = Mth.RAD_TO_DEG * (float) Mth.atan2(dz, dx) - 90;
        float turn = Mth.wrapDegrees(yaw - maid.getYRot());
        float body = Mth.wrapDegrees(yaw - maid.yBodyRot);
        float head = Mth.wrapDegrees(yaw - maid.getYHeadRot());
        maid.setYRot(maid.getYRot() + Math.clamp(turn, -70f, 70f));
        maid.setYBodyRot(maid.yBodyRot + Math.clamp(body, -70f, 70f));
        maid.setYHeadRot(maid.getYHeadRot() + Math.clamp(head, -70f, 70f));
        return Math.abs(turn) <= 120 && Math.abs(body) <= 120 && Math.abs(head) <= 120;
    }

    private void preparing(int slot, long until) {
        states.put(slot, PREPARING);
        nextAction = until;
        cursor--;
    }

    /** 准备时即从真实槽位取出需要的份数。菜单、模型和存档都使用同一份装备。 */
    private boolean draw(EntityMaid maid, Job job, Kitchen kitchen, BlockEntity block, Kitchen.Dish dish) {
        try {
            var held = job.batch != null && job.loaded && job.batch.phase == 0
                    ? job.batch.nextBottle(block, maid, dish)
                    : kitchen.nextInHand(block, maid, dish, job.plan, job.added);
            if (held.isEmpty()) {
                if (dish.kind() == Kitchen.Kind.PRESS && !((net.minecraft.world.Container) block).isEmpty()
                        || job.batch != null && (!job.loaded || job.batch.phase != 0)) {
                    WorkGrip.draw(maid, ItemStack.EMPTY, 0);
                }
                return false;
            }
            int count = 1;
            if (job.added < job.plan.size() && CookingItems.same(job.plan.get(job.added), held)) {
                count = job.plan.get(job.added).getCount();
                if (dish.kind() == Kitchen.Kind.PRESS || dish.kind() == Kitchen.Kind.STONE_MILL)
                    count = job.plan.size() - job.added;
            }
            var current = maid.equippedMainHand();
            if (current.getCount() == count && CookingItems.same(current, held)) return false;
            if (WorkGrip.draw(maid, held, count)) {
                staged = job;
                return true;
            }
        } catch (LinkageError | RuntimeException ignored) {
            // 后续交互仍会复核方块和实物，不能依赖准备阶段的旧视图。
        }
        return false;
    }

    /** 仅在下一次动作前查一次确有需要的物品，不重新选菜、找路或展开整份库存。 */
    private void prepare(EntityMaid maid) {
        var job = upcoming;
        upcoming = null;
        if (job == null || !(maid.level() instanceof ServerLevel level) || !maid.isAlive() || maid.guiOpening
                || maid.isSleeping() || maid.isUsingItem() || !level.isLoaded(job.pos)
                || !job.dimension.equals(level.dimension().identifier().toString())
                || !job.pos.closerToCenterThan(maid.position(), 3.5)) return;
        var book = Cookbook.get(level);
        if (book.revision != revision) return;
        var dish = book.find(job.recipe);
        if (dish == null || Kitchen.Kind.at(level, job.pos) != dish.kind()) return;
        var block = level.getBlockEntity(job.pos);
        // 最后一次翻炒后只等火候，出锅时再按实际餐具挥手。
        if (dish.kind() == Kitchen.Kind.WOK && job.turns > 0 && job.turns >= dish.stirs()) return;
        face(maid, job.pos);
        draw(maid, job, book.kitchen(dish.kind()), block, dish);
    }

    // 空闲时按实体错峰。动手后仅在到达预备或实际操作时刻时做事。
    public boolean ready(EntityMaid maid, long time) {
        if (upcoming != null && time >= prepareAt) prepare(maid);
        if (nextAction != 0) return time >= nextAction;
        if ((maid.tickCount + maid.getId()) % 5 != 0) return false;
        if (time >= idleUntil) return true;
        // 空闲时保留每个工单的重试时刻。期间只比较版本，不再创建物品栈、厨帽表或路线。
        var gear = maid.getMaidBauble();
        return gear.revision() != lastGear || maid.getItemManager().backpackRevision() != lastStock
                || ServerConfig.CHEF_HAT_LIMIT.get() != lastLimit || gear.containsItem(InitItems.SCARLET_CHEF_HAT) != hadHat
                || maid.level() instanceof ServerLevel level && Cookbook.get(level).revision != revision;
    }

    private void acted(ServerLevel level, EntityMaid maid, Cookbook book, int slot) {
        int extra = ServerConfig.COOKING_ACTION_RANDOM.get();
        int ticks = ServerConfig.COOKING_ACTION_INTERVAL.get() + (extra > 0 ? maid.getRandom().nextInt(extra + 1) : 0);
        long now = level.getGameTime();
        // 每只女仆只有一双手。多帽共用间隔，已在火上的炒锅可以要求她提前回来。
        for (var job : jobs.values()) {
            if (!job.started || job.turns == 0) continue;
            var dish = book.find(job.recipe);
            if (dish != null && dish.kind() == Kitchen.Kind.WOK && job.turns < dish.stirs()) {
                ticks = Math.min(ticks, Math.clamp(job.nextPoll - now, 5, 15));
            }
        }
        nextAction = now + ticks;
        // 两口锅同时工作时不猜测下一次选哪一口，让实际交互决定手持物。
        upcoming = jobs.size() == 1 ? jobs.get(slot) : null;
        if (upcoming != null && upcoming.started && !upcoming.loaded) {
            prepareAt = Math.max(now + 1, Math.max(nextAction, upcoming.nextPoll) - PREPARE_TICKS);
        } else {
            upcoming = null;
        }
    }

    public void step(ServerLevel level, EntityMaid maid) {
        if (level.getGameTime() < nextAction || maid.guiOpening || maid.isUsingItem()) return;
        if (maid.getItemManager().holdingWorkItem() && !WorkGrip.ready(maid) && !WorkGrip.release(maid)) {
            nextAction = level.getGameTime() + 20;
            return;
        }
        // 换帽、补货或配方重载提前唤醒时，只刷新选菜，不跳过操作间隔和不可达冷却。
        if (level.getGameTime() < idleUntil) nextSearch.clear();
        idleUntil = 0;
        nextAction = 0;
        var hats = hats(maid);
        if (hats.size() > ServerConfig.CHEF_HAT_LIMIT.get()) {
            if (!striking && maid.getOwner() instanceof ServerPlayer owner) {
                owner.sendSystemMessage(MaidPanel.text("chef.strike", maid.getName(), ServerConfig.CHEF_HAT_LIMIT.get()));
            }
            striking = true;
            WorkGrip.release(maid);
            staged = null;
            stopStroll(maid);
            route.stop(maid);
            return;
        }
        striking = false;
        if (WorkHand.busy(maid) || !maid.isAlive() || !maid.canBrainMoving() || maid.getSwimManager().isGoingToBreath()) {
            route.stop(maid);
            return;
        }
        if (hats.isEmpty()) hats.put(AUTO, ItemStack.EMPTY);
        var time = level.getGameTime();
        var book = Cookbook.get(level);
        if (revision != book.revision) {
            revision = book.revision;
            nextSearch.clear();
            blocked.clear();
            if (!jobs.isEmpty()) {
                for (var entry : List.copyOf(jobs.entrySet())) {
                    int slot = entry.getKey();
                    var hat = hats.get(slot);
                    if (slot == SECOND && hats.size() == 1) hat = hats.values().iterator().next();
                    try {
                        if (entry.getValue().canResume(level, book, hat)) continue;
                    } catch (LinkageError | RuntimeException error) {
                        TouhouLittleMaid.LOGGER.warn("Cannot resume recipe {} ({})", entry.getValue().recipe, error.getClass().getSimpleName());
                    }
                    finish(level, maid, slot, INTERRUPTED, 0);
                }
            }
        }
        blocked.values().removeIf(until -> until <= time);
        // 没有其他厨帽时，利用等待时间照看第二台厨具。选菜后只做同一目标，绑定地点仍生效。
        if (hats.size() == 1) {
            var main = hats.entrySet().iterator().next();
            var current = jobs.get(main.getKey());
            if (jobs.containsKey(SECOND) || current != null
                    && (current.started && current.added == current.plan.size() || states.get(main.getKey()) == FILLING)
                    && current.nextPoll > time && current.recipe.equals(current.goal) && !current.bound(main.getValue())) {
                hats.put(SECOND, main.getValue());
            }
        }
        int urgent = Integer.MIN_VALUE;
        long earliest = Long.MAX_VALUE;
        for (var entry : List.copyOf(jobs.entrySet())) {
            int slot = entry.getKey();
            var job = entry.getValue();
            var hat = hats.get(slot);
            if (!job.dimension.equals(level.dimension().identifier().toString())) {
                finish(level, maid, slot, IDLE, 0);
                continue;
            }
            // 摘帽、换菜或新增第二顶帽子后，已经下锅的食物先做完。未开工的计划可直接撤销。
            job.finishing = !job.matches(hat, level);
            if (job.finishing) {
                if (!job.started || !KitchenRoute.inRange(maid, job.pos)) {
                    finish(level, maid, slot, IDLE, 0);
                    continue;
                }
                hats.putIfAbsent(slot, ItemStack.EMPTY);
            }
            if (level.isLoaded(job.pos)) {
                var block = level.getBlockEntity(job.pos);
                if (block != null && claimable(level, maid, slot, block)) {
                    claim(level, maid, slot, block, job);
                    var dish = book.find(job.recipe);
                    if (dish != null && dish.kind() == Kitchen.Kind.WOK && job.started && job.nextPoll <= time
                            && (job.turns < dish.stirs() || job.added < job.plan.size()) && job.nextPoll < earliest) {
                        earliest = job.nextPoll;
                        urgent = slot;
                    }
                }
            }
        }
        states.keySet().retainAll(hats.keySet());
        // 自动副工单只在空档加入。保留它的退避时间，避免每次翻炒都重新检查同一批缺料配方。
        nextSearch.keySet().removeIf(slot -> slot != SECOND && !hats.containsKey(slot));
        if (handling != null && !handling.returning() && !jobs.containsKey(handling.slot())) stopHandling(maid);
        if (route.active() && handling == null && !jobs.containsKey(route.slot())) route.stop(maid);
        if (urgent == Integer.MIN_VALUE && utensils != null && utensils.pending()) {
            try {
                var giveBack = utensils.restore(level, maid, (slot, recipe) -> {
                    var job = jobs.get(slot);
                    return job != null && (recipe == null ? job.outside : job.recipe.equals(recipe));
                });
                if (giveBack != null && handle(level, maid, book, giveBack, null)) return;
            } catch (RuntimeException | LinkageError unavailable) {
                // 不生成借出的副本。架子接口不可用时，实物留在女仆身上。
                TouhouLittleMaid.LOGGER.warn("Cannot return kitchen utensils for {} ({})", maid.getUUID(),
                        unavailable.getClass().getSimpleName());
                handling = null;
                utensils = null;
                WorkGrip.release(maid);
                route.stop(maid);
            }
        }
        // 架位刚被玩家占用、容器撤走或炒锅需要抢先翻炒时，立即收手，不能沿着旧路线追过去。
        if (handling != null && handling.returning()) stopHandling(maid);
        if (route.active() && !hats.containsKey(route.slot())) route.stop(maid);
        var slots = new ArrayList<>(hats.keySet());
        if (urgent != Integer.MIN_VALUE && route.active() && route.slot() != urgent) route.stop(maid);
        int start = urgent != Integer.MIN_VALUE ? slots.indexOf(urgent)
                : route.active() ? slots.indexOf(route.slot()) : Math.floorMod(cursor, slots.size());
        for (int n = 0; n < slots.size(); n++) {
            int index = (start + n) % slots.size();
            int slot = slots.get(index);
            var job = jobs.get(slot);
            if (job != null && time < job.nextPoll || job == null && time < nextSearch.getOrDefault(slot, 0L)) continue;
            cursor = index + 1;
            try {
                if (advance(level, maid, book, slot, hats.get(slot))) return;
            } catch (LinkageError | RuntimeException problem) {
                TouhouLittleMaid.LOGGER.warn("Cannot process kitchen slot {} for {} ({})",
                        slot, maid.getUUID(), problem.getClass().getSimpleName());
                finish(level, maid, slot, INTERRUPTED, 200);
            }
        }
        if (idle && jobs.isEmpty() || !jobs.isEmpty() && !route.active()) {
            // 长时间陈酿、蒸煮时仍在到期前续租，不为每只空等的女仆每五刻重做一次分配。
            long retry = time + (jobs.isEmpty() ? 40 : 60);
            for (var slot : slots) {
                var job = jobs.get(slot);
                retry = Math.min(retry, job == null ? nextSearch.getOrDefault(slot, time) : job.nextPoll);
            }
            if (staged == null && retry > time + 15) WorkGrip.release(maid);
            if (retry > time + 5) {
                idleUntil = retry;
                lastStock = maid.getItemManager().backpackRevision();
                lastGear = maid.getMaidBauble().revision();
                lastLimit = ServerConfig.CHEF_HAT_LIMIT.get();
                hadHat = !hats.containsKey(AUTO);
            }
        }
    }

    private boolean advance(ServerLevel level, EntityMaid maid, Cookbook book, int slot, ItemStack hat) {
        var job = jobs.get(slot);
        long time = level.getGameTime();
        if (job == null) {
            // 首轮或出锅后先选下一道菜。只有确实无事可做时，才让低优先级的闲逛启动。
            idle = true;
            nextSearch.put(slot, time + 40);
            var choice = ItemChefHat.selection(hat, level);
            var bound = choice.position();
            var selected = choice.recipe();
            var target = book.find(selected);
            if (target == null && choice.hasSelection()) {
                states.put(slot, UNKNOWN_RECIPE);
                return false;
            }
            if (target != null && !choice.matchesResult(target)) {
                states.put(slot, CHANGED_RESULT);
                return false;
            }
            if (choice.bound()) {
                if (bound == null || !level.isLoaded(bound)) {
                    states.put(slot, UNLOADED);
                    return false;
                }
                if (!KitchenRoute.inRange(maid, bound)) {
                    states.put(slot, DISTANT);
                    return false;
                }
                var kind = Kitchen.Kind.at(level, bound);
                if (kind == null || target != null && target.kind() != kind) {
                    states.put(slot, WRONG_STATION);
                    return false;
                }
            }
            job = choose(level, maid, book, slot, bound, target, target(selected, bound));
            if (job == null) return false;
            job.rememberHat(hat, choice);
            idle = false;
            stopStroll(maid);
            jobs.put(slot, job);
        }
        if (!level.isLoaded(job.pos) || !KitchenRoute.inRange(maid, job.pos)) {
            var state = level.isLoaded(job.pos) ? DISTANT : UNLOADED;
            if (job.started) defer(maid, slot, job, time, state, 40);
            else finish(level, maid, slot, state, 20);
            return false;
        }
        var block = level.getBlockEntity(job.pos);
        var dish = book.find(job.recipe);
        if (dish == null || book.find(job.goal) == null || Kitchen.Kind.at(level, job.pos) != dish.kind()
                || !claimable(level, maid, slot, block) || !matchesPlan(job, dish)) {
            finish(level, maid, slot, INTERRUPTED, 20);
            return false;
        }
        if (block != null) claim(level, maid, slot, block, job);
        var kitchen = book.kitchen(dish.kind());
        Kitchen.Action result;
        try {
            if (kitchen instanceof BeerKitchen barrel && !barrel.intact(block, dish, job.plan, job.loaded)) {
                finish(level, maid, slot, INTERRUPTED, 20);
                return false;
            }
            if (dish.kind() == Kitchen.Kind.MILL && job.started && !MillstoneWork.intact(block, job.plan.getFirst())) {
                finish(level, maid, slot, INTERRUPTED, 20);
                return false;
            }
            if (dish.kind() == Kitchen.Kind.PRESS && !PressingWork.clear(level, maid, job.pos)) {
                if (job.started) defer(maid, slot, job, time, NEED_ROOM, 60);
                else finish(level, maid, slot, NEED_ROOM, 60);
                return false;
            }
            var condition = kitchen.condition(level, block, dish);
            if (condition == IDLE && HearthKitchen.needsFuel(block) && !HearthKitchen.hasFuel(level, block, available(maid, slot))) {
                if (job.started) defer(maid, slot, job, time, NEED_FUEL, 40);
                else finish(level, maid, slot, NEED_FUEL, 20);
                return false;
            }
            if (condition == IDLE && dish.kind() == Kitchen.Kind.WOK && job.turns > 0 && job.turns >= dish.stirs()) {
                int wait = kitchen.stirDelay(block, dish, job.turns);
                if (wait > 0) {
                    defer(maid, slot, job, time, WAITING, wait);
                    return false;
                }
            }
            if (condition != IDLE || kitchen.waiting(block, dish, job.added)) {
                defer(maid, slot, job, time, condition == IDLE ? WAITING : condition, condition == IDLE && dish.kind() != Kitchen.Kind.BEER_BARREL ? 10 : 40);
                return false;
            }
            if (!job.started) {
                if (!kitchen.idle(level, block, dish) || !kitchen.allows(level, block, dish)) {
                    finish(level, maid, slot, OCCUPIED, 20);
                    return false;
                }
                if (job.stationWater && kitchen.atStation(block, dish).base() != null) {
                    finish(level, maid, slot, NEED_WATER, 10);
                    return false;
                }
                if (job.cauldron != null || job.stationWater && kitchen.needsTap(block, dish)) {
                    return fetchWater(level, maid, book, slot, job);
                }
            }
            if (job.outside && HAS_SUPPLIES) {
                var request = supplyView(maid).next(slot, dish, job.started);
                if (request != null) {
                    if (otherWokNeedsStirring(level, maid, book, slot)) return false;
                    return handle(level, maid, book, request, job);
                }
                if (handling != null && handling.slot() == slot) stopHandling(maid);
                job.outside = false;
                if (dish.tool() != null && CookingItems.preview(maid, dish.tool()).isEmpty()
                        || !job.started && dish.kind() == Kitchen.Kind.WOK && CookingItems.preview(maid, dish.base()).isEmpty()) {
                    if (job.started) defer(maid, slot, job, time, NEED_TOOL, 40);
                    else finish(level, maid, slot, NEED_TOOL, 40);
                    return false;
                }
            }
            var point = job.pos;
            if (kitchen instanceof TavernKitchen) {
                var batch = job.barrel(hat);
                if (job.loaded) {
                    var state = batch.check(level, block, dish, job.plan);
                    if (state == INTERRUPTED) {
                        finish(level, maid, slot, INTERRUPTED, 40);
                        return false;
                    }
                    if (state != IDLE) {
                        defer(maid, slot, job, time, state, state == AGING ? batch.delay(block) : 40);
                        return false;
                    }
                    point = batch.target(block);
                } else {
                    point = job.pos.above(2);
                }
                if (!level.isLoaded(point) || !KitchenRoute.inRange(maid, point)) {
                    defer(maid, slot, job, time, DISTANT, 60);
                    return false;
                }
            }
            boolean onBottleSpot = job.batch != null && job.loaded && job.batch.phase == 0
                    && maid.getBoundingBox().intersects(new AABB(point).deflate(0.125, 0, 0.125));
            if (onBottleSpot || !KitchenRoute.near(level, maid, point)) {
                if (otherWokNeedsStirring(level, maid, book, slot)) return false;
                if (!route.approach(level, maid, slot, point)) {
                    blocked.put(job.pos, time + 100);
                    if (job.started) defer(maid, slot, job, time, UNREACHABLE, 100);
                    else finish(level, maid, slot, UNREACHABLE, 5);
                    return false;
                }
                if (time >= job.nextDraw && (staged != job || !WorkGrip.ready(maid))) {
                    draw(maid, job, kitchen, block, dish);
                    job.nextDraw = time + 12;
                }
                states.put(slot, WALKING);
                return true;
            }
            route.stop(maid);
            boolean facing = face(maid, point);
            if (!job.loaded && (job.drawing != null || !job.started && dish.base() != null || job.added < job.plan.size())
                    && drawLiquid(level, maid, book, slot, job, dish, block)) return nextAction != 0;
            if (!job.started && job.nextDraw == 0 && !otherWokNeedsStirring(level, maid, book, slot)) {
                // 走来时已经拿过材料。原地开工先看向厨具、拿料，再复核工单并真正使用。
                draw(maid, job, kitchen, block, dish);
                job.nextDraw = time + 12;
                preparing(slot, time + PREPARE_TICKS);
                return true;
            }
            if (!facing) {
                preparing(slot, time + 2);
                return true;
            }
            if ((staged != job || !WorkGrip.ready(maid)) && !otherWokNeedsStirring(level, maid, book, slot)
                    && draw(maid, job, kitchen, block, dish)) {
                preparing(slot, time + PREPARE_TICKS);
                return true;
            }
            staged = null;
            // 使用原方块交互的厨具直接沿用手里的那一份。菜单类厨具按完整库存模拟交换后再提交。
            boolean menu = switch (dish.kind()) {
                case CAMPFIRE, STOVE, COOKING_POT, TABLE, BEER_BARREL, SMOKER, FURNACE, MILL -> true;
                case TEAPOT -> job.added > 0;
                default -> false;
            };
            if (menu && !WorkGrip.release(maid)) {
                defer(maid, slot, job, time, FULL, 20);
                return false;
            }
            if (kitchen instanceof TavernKitchen && job.loaded) {
                result = job.batch.serve(level, block, maid, dish);
            } else if (dish.kind() == Kitchen.Kind.MILL && !job.started) {
                result = feedMill(level, maid, job, kitchen, block, dish);
            } else {
                result = kitchen.step(level, block, maid, dish, job.plan, job.added);
            }
        } catch (LinkageError missing) {
            book.unavailable(dish.kind(), missing);
            result = Kitchen.Action.ABORT;
        }
        switch (result) {
            case MOVING -> {
                if (job.approachUntil == 0) job.approachUntil = time + 100;
                if (time > job.approachUntil) {
                    job.approachUntil = 0;
                    defer(maid, slot, job, time, UNREACHABLE, 100);
                    return false;
                }
                states.put(slot, WALKING);
                nextAction = time + 2;
                cursor--;
            }
            case JUMPED -> {
                job.approachUntil = 0;
                states.put(slot, PRESSING);
                acted(level, maid, book, slot);
                nextAction = Math.max(nextAction, time + maid.getRandom().nextIntBetweenInclusive(12, 17));
                cursor--;
            }
            case NO_FUEL -> {
                if (job.started) defer(maid, slot, job, time, NEED_FUEL, 40);
                else finish(level, maid, slot, NEED_FUEL, 20);
            }
            case WAIT, FULL, NO_TOOL, NO_VESSEL -> {
                if (result == Kitchen.Action.NO_TOOL && HAS_SUPPLIES && KitchenSupplies.supported(dish)) job.outside = true;
                var needed = switch (result) {
                    case FULL -> FULL;
                    case NO_TOOL -> NEED_TOOL;
                    case NO_VESSEL -> NEED_VESSEL;
                    default -> job.added < job.plan.size() ? NEED_FOOD : WAITING;
                };
                if (!job.started) finish(level, maid, slot, needed, 20);
                else defer(maid, slot, job, time, needed, 15);
            }
            case SEALED -> {
                job.loaded = true;
                defer(maid, slot, job, time, AGING, 40);
            }
            case PLACED -> {
                removeReserved(job, dish.carrier());
                states.put(slot, BOTTLING);
                cursor--;
            }
            case TAPPED -> defer(maid, slot, job, time, BOTTLING, 31);
            case BOTTLED -> states.put(slot, SERVING);
            case LOADED -> {
                job.loaded = true;
                for (int i = 0; i < dish.vessels(); i++) removeReserved(job, dish.carrier());
                defer(maid, slot, job, time, WAITING, 20);
            }
            case SERVED -> {
                removeReserved(job, dish.carrier());
                states.put(slot, SERVING);
            }
            case PROGRESS, STIRRED, ADDED -> {
                if (!job.started) {
                    job.remember(level, book);
                    if (!job.stationWater) removeReserved(job, dish.base());
                    if (dish.kind() == Kitchen.Kind.STONE_MILL && dish.wet() && result == Kitchen.Action.PROGRESS) {
                        job.reserve.add(new ItemStack(net.minecraft.world.item.Items.BUCKET));
                    }
                }
                job.started = true;
                if (result == Kitchen.Action.ADDED) {
                    job.added = switch (dish.kind()) {
                        case STONE_MILL -> HotpotKitchen.millInputCount(block);
                        case PRESS -> PressingWork.added(block, dish);
                        default -> job.added + 1;
                    };
                }
                states.put(slot, job.added < job.plan.size() || !job.recipe.equals(job.goal) ? PREPARING : COOKING);
                if (result == Kitchen.Action.STIRRED) {
                    job.turns++;
                    job.nextPoll = time + kitchen.stirDelay(block, dish, job.turns);
                } else if (dish.kind() == Kitchen.Kind.WOK) {
                    // 加油后连续投料；启动翻炒后再穿插处理其他厨具。
                    cursor--;
                }
            }
            case DONE, CLEARED -> {
                idle = false;
                boolean prepared = !job.recipe.equals(job.goal);
                finish(level, maid, slot, prepared ? PREPARING : FINISHED, prepared ? 5 : 15);
                if (prepared && !job.finishing) {
                    // 半成品可能有随机产量。根据实收数量重排同一道菜，在下一顶帽子选菜前预留后续用料。
                    var goal = book.find(job.goal);
                    if (goal != null) {
                        var next = choose(level, maid, book, slot, ItemChefHat.position(hat, level), goal, job.target);
                        if (next != null) {
                            jobs.put(slot, next);
                            var station = level.getBlockEntity(next.pos);
                            if (station != null) claim(level, maid, slot, station, next);
                            states.put(slot, PREPARING);
                            cursor--;
                        }
                    }
                }
            }
            case ABORT -> {
                blocked.put(job.pos, time + 80);
                finish(level, maid, slot, INTERRUPTED, 15);
            }
        }
        switch (result) {
            // 只上报实际完成的厨具操作。等火候、缺料、靠近厨具和尝试跳起都不算。
            case PROGRESS, STIRRED, ADDED, LOADED, SEALED, PLACED, TAPPED, BOTTLED, SERVED, DONE -> {
                acted(level, maid, book, slot);
                MaidActivityRewards.onWork(maid);
            }
            case CLEARED -> acted(level, maid, book, slot);
            default -> { }
        }
        return true;
    }

    private Kitchen.Action feedMill(ServerLevel level, EntityMaid maid, Job job, Kitchen kitchen, BlockEntity block,
                                    Kitchen.Dish dish) {
        var input = job.plan.getFirst();
        int requested = input.getCount();
        // 赶路期间库存可能变化。只有其他步骤还要用同一原料时，才额外复核该物品的可用总数。
        if (jobs.size() > 1 || !job.reserve.isEmpty()) {
            int reserved = 0;
            for (var other : jobs.values()) {
                if (other != job) {
                    for (int i = other.added; i < other.plan.size(); i++) {
                        var stack = other.plan.get(i);
                        if (CookingItems.same(input, stack)) reserved += stack.getCount();
                    }
                }
                for (var unit : other.reserve) if (CookingItems.same(input, unit)) reserved++;
            }
            if (reserved > 0 && WorkInventory.available(maid, maid.getAvailableInv(false), input) < requested + reserved)
                return Kitchen.Action.WAIT;
        }
        var action = kitchen.step(level, block, maid, dish, job.plan, 0);
        // 因出料空间不足而减量的备料仍属本菜，不能在石磨等待期间交给其他工单。
        if (action == Kitchen.Action.ADDED && !job.recipe.equals(job.goal)) {
            for (int n = input.getCount(); n < requested; n++) job.reserve.add(input.copyWithCount(1));
        }
        return action;
    }

    private record TankDraw(WorkGrip grip, ItemVariant liquid) {}

    /** 只补当前厨具这一步的缺口。酒桶一次只倒一桶，菜单类配方在打开前需要同时凑齐。 */
    private static int liquidNeeded(Job job, Kitchen.Dish dish, ItemVariant filled) {
        int count = 0;
        if (!job.started && !job.stationWater && dish.base() != null) {
            for (var reserved : job.reserve) {
                if (filled.matches(reserved) && dish.base().test(reserved)) {
                    count++;
                    break;
                }
            }
        }
        if (dish.kind() == Kitchen.Kind.TAVERN_BARREL) {
            // 酒桶放置时可能已经开盖，此时第一桶就是第一次交互。
            return job.added < TavernKitchen.BUCKETS && job.added < job.plan.size()
                    && filled.matches(job.plan.get(job.added)) ? 1 : 0;
        }
        for (int i = job.added; i < job.plan.size(); i++) {
            var item = job.plan.get(i);
            if (filled.matches(item)) count += item.getCount();
        }
        return count;
    }

    private boolean drawLiquid(ServerLevel level, EntityMaid maid, Cookbook book, int slot, Job job,
                               Kitchen.Dish dish, BlockEntity block) {
        var supply = maid.getBackpackManager().automation().workSupply();
        int required = supply == null ? 0 : liquidNeeded(job, dish, supply.bucket());
        if (required == 0) {
            if (job.drawing == null) return false;
            return liquidUnavailable(level, maid, slot, job, NEED_LIQUID);
        }
        if (dish.kind() == Kitchen.Kind.TAVERN_BARREL && !TavernKitchen.readyForLiquid(level, block, job.plan, job.added)) {
            job.drawing = null;
            return false; // 交还给酒桶原有的完整性检查，不能为已改变的桶口取液。
        }
        var bucket = supply.bucket();
        var bag = maid.getAvailableInv(true);
        int missing = required - WorkInventory.available(maid, bag, bucket.toStack());
        if (missing <= 0) {
            job.drawing = null;
            return false;
        }
        if (missing > supply.units()) return liquidUnavailable(level, maid, slot, job, NEED_LIQUID);
        // 让出这一轮给旁边的炒锅，不能在还没有桶时继续执行厨具交互。
        if (otherWokNeedsStirring(level, maid, book, slot)) return true;
        long time = level.getGameTime();
        if (job.drawing == null || !bucket.equals(job.drawing.liquid) || !job.drawing.grip.heldBy(maid)) {
            var empty = TankBackpackData.findWorkBucket(maid);
            if (empty.isEmpty()) return liquidUnavailable(level, maid, slot, job, NEED_BUCKET);
            var grip = WorkGrip.holdOne(maid, empty);
            if (grip == null) return liquidUnavailable(level, maid, slot, job, FULL);
            job.drawing = new TankDraw(grip, bucket);
            staged = upcoming = null;
            maid.getLookControl().setLookAt(maid.getEyePosition().add(maid.getLookAngle().scale(.6)).add(0, -.6, 0));
            nextAction = time + maid.getRandom().nextIntBetweenInclusive(5, 9);
        } else {
            var grip = job.drawing.grip;
            job.drawing = null;
            // 玩家可在举桶期间先加水、取走食材或改掉其他工作所需的库存。
            if (!job.started && !job.stationWater && dish.base() != null
                    && (dish.kind() == Kitchen.Kind.SOUP || dish.kind() == Kitchen.Kind.STONE_MILL)
                    && book.kitchen(dish.kind()).atStation(block, dish, canUseTap(maid, job.pos)).base() == null) {
                finish(level, maid, slot, IDLE, 0);
                return true;
            }
            var reason = checkSupplies(maid, slot, job, dish, bucket, supply.units());
            if (reason != IDLE) return liquidUnavailable(level, maid, slot, job, reason);
            if (!grip.fillFromTank(maid, bucket)) return liquidUnavailable(level, maid, slot, job, NEED_LIQUID);
            WorkHand.swing(maid, InteractionHand.MAIN_HAND);
            acted(level, maid, book, slot);
            // 让装好的液体实际留在主手，等下次操作才向厨具倒入。
            upcoming = null;
            staged = job;
            job.nextDraw = nextAction;
        }
        states.put(slot, DRAWING);
        cursor--;
        return true;
    }

    /** 只在即将扣罐时复核这一单剩下的材料，不重新搜索菜谱、厨具或路径。 */
    private Kitchen.State checkSupplies(EntityMaid maid, int slot, Job job, Kitchen.Dish dish, ItemVariant filled, int units) {
        var stock = available(maid, slot);
        if (dish.tool() != null && stock.stream().noneMatch(dish.tool())) return NEED_TOOL;
        for (int i = job.added; i < job.plan.size(); i++) {
            var item = job.plan.get(i);
            if (CookingItems.consume(stock, item)) continue;
            if (!filled.matches(item)) return NEED_FOOD;
            units -= item.getCount();
        }
        for (var item : job.reserve) {
            if (CookingItems.consume(stock, item)) continue;
            if (!filled.matches(item)) return Kitchen.needs(dish.carrier(), item) ? NEED_VESSEL : NEED_FOOD;
            units -= item.getCount();
        }
        return units < 0 ? NEED_LIQUID : IDLE;
    }

    private boolean liquidUnavailable(ServerLevel level, EntityMaid maid, int slot, Job job, Kitchen.State reason) {
        job.drawing = null;
        if (job.started) defer(maid, slot, job, level.getGameTime(), reason, 40);
        else finish(level, maid, slot, reason, 40);
        return true;
    }

    /** 到龙头处开关或拿一个真桶舀水。放水由龙头延迟完成，等待时让出其他工单。 */
    private boolean fetchWater(ServerLevel level, EntityMaid maid, Cookbook book, int slot, Job job) {
        long time = level.getGameTime();
        boolean direct = job.cauldron == null;
        var receiver = direct ? job.pos : job.cauldron;
        if (!direct && !KitchenWater.usable(level, maid, receiver)) {
            finish(level, maid, slot, NEED_WATER, 20);
            return false;
        }
        boolean scoop = !direct && KitchenWater.full(level.getBlockState(receiver));
        var target = scoop ? receiver : receiver.above();
        // 龙头不可达不能封锁下方的汤锅。接水锅则按整个取水点退避，改选其他来源。
        var waterPoint = direct ? target : receiver;
        if (!KitchenRoute.inRange(maid, target) || !scoop && !KitchenWater.connected(level, target)) {
            finish(level, maid, slot, NEED_WATER, 20);
            return false;
        }
        if (!scoop) {
            if (KitchenWater.open(level, target)) {
                defer(maid, slot, job, time, FILLING, 10);
                return false;
            }
            if (job.openedTap) {
                // 出水期间容器被替换、玩家关掉龙头或其他女仆已舀水。重新选点，不反复开关。
                blocked.put(waterPoint, time + 60);
                finish(level, maid, slot, NEED_WATER, 20);
                return false;
            }
        }
        if (!KitchenRoute.near(level, maid, target)) {
            if (otherWokNeedsStirring(level, maid, book, slot)) return false;
            if (!route.approach(level, maid, slot, target)) {
                blocked.put(waterPoint, time + 100);
                finish(level, maid, slot, UNREACHABLE, 5);
                return false;
            }
            states.put(slot, WALKING);
            return true;
        }
        route.stop(maid);
        if (!face(maid, target)) {
            preparing(slot, time + 2);
            return true;
        }
        if (!direct) {
            var room = CookingItems.checkSpace(maid, new ItemStack(Items.WATER_BUCKET), s -> s.is(Items.BUCKET), 1);
            if (room != Kitchen.Action.DONE) {
                finish(level, maid, slot, room == Kitchen.Action.FULL ? FULL : NEED_WATER, 40);
                return false;
            }
        }
        // 对准后先腾手开龙头，舀水前拿出一只实桶。准备期间有人取走水或桶，下次仍从现场复核。
        var hand = maid.equippedMainHand();
        if (scoop ? !hand.is(Items.BUCKET) || hand.getCount() != 1 : !hand.isEmpty()) {
            var bucket = scoop ? CookingItems.preview(maid, s -> s.is(Items.BUCKET)) : ItemStack.EMPTY;
            if (!WorkGrip.draw(maid, bucket, scoop ? 1 : 0)) {
                finish(level, maid, slot, FULL, 20);
                return false;
            }
            staged = job;
            preparing(slot, time + PREPARE_TICKS);
            return true;
        }
        staged = null;
        if (scoop) {
            if (!Kitchen.use(maid, target, s -> s.is(Items.BUCKET), 1) || !level.getBlockState(target).is(Blocks.CAULDRON)) {
                finish(level, maid, slot, NEED_WATER, 20);
                return false;
            }
            job.cauldron = null;
            job.openedTap = false;
            states.put(slot, PREPARING);
            cursor--;
        } else {
            Kitchen.use(maid, target, null, 0);
            if (!KitchenWater.open(level, target)) {
                blocked.put(waterPoint, time + 60);
                finish(level, maid, slot, NEED_WATER, 20);
                return false;
            }
            job.openedTap = true;
            defer(maid, slot, job, time, FILLING, 30);
        }
        acted(level, maid, book, slot);
        return true;
    }

    private boolean otherWokNeedsStirring(ServerLevel level, EntityMaid maid, Cookbook book, int slot) {
        for (var entry : jobs.entrySet()) {
            var other = entry.getValue();
            if (entry.getKey() == slot || !other.started || other.turns == 0
                    || states.get(entry.getKey()) != COOKING || !level.isLoaded(other.pos)
                    || !KitchenRoute.near(level, maid, other.pos)) continue;
            var dish = book.find(other.recipe);
            if (dish != null && dish.kind() == Kitchen.Kind.WOK && other.turns < dish.stirs()) return true;
        }
        return false;
    }

    private static void removeReserved(Job job, java.util.function.Predicate<ItemStack> item) {
        if (item == null) return;
        for (var it = job.reserve.iterator(); it.hasNext();) {
            if (item.test(it.next())) {
                it.remove();
                return;
            }
        }
    }

    private void defer(EntityMaid maid, int slot, Job job, long time, Kitchen.State state, int ticks) {
        if (route.active() && route.slot() == slot) route.stop(maid);
        if (staged == job || staged == null) {
            staged = null;
            if (ticks > 15 || state != WAITING) WorkGrip.release(maid);
        }
        states.put(slot, state);
        job.nextPoll = time + ticks;
    }

    /** 玩家撤料时只解除本台磨正在加工的工单，不替玩家领取后续产出。 */
    public static void millEmptied(ServerLevel level, BlockEntity station) {
        var lease = CLAIMS.get(station);
        if (lease == null || !(level.getEntity(lease.maid) instanceof EntityMaid maid)
                || !maid.getTaskManager().isCookingBusy()) return;
        var work = maid.getTaskManager().cooking();
        var job = work.jobs.get(lease.slot);
        if (job != null && job.started && job.drops == lease.drops) {
            work.finish(level, maid, lease.slot, INTERRUPTED, 20);
        }
    }

    /** 只跟踪厨具实际抛出的新物品，绝不按食物种类搜索附近的地面掉落。 */
    public static void trackDrop(BlockEntity station, ItemEntity drop) {
        var lease = CLAIMS.get(station);
        if (lease != null && lease.until >= drop.level().getGameTime() && lease.drops.size() < 16
                && drop.getOwner() == null && drop.level() == station.getLevel()) {
            if (drop instanceof KitchenDrop meal) meal.tlm$keepSeparateUntil(lease.until);
            lease.drops.add(drop.getUUID());
        }
    }

    public static void trackDrops(BlockEntity station, ItemStack meal, Runnable drop) {
        if (!(station.getLevel() instanceof ServerLevel level)) {
            drop.run();
            return;
        }
        var lease = CLAIMS.get(station);
        if (lease == null || lease.until < level.getGameTime() || lease.drops.size() >= 16) {
            drop.run();
            return;
        }
        var area = new AABB(station.getBlockPos()).inflate(1.5);
        var before = level.getEntitiesOfClass(ItemEntity.class, area);
        var product = meal.copy();
        drop.run();
        for (var entity : level.getEntitiesOfClass(ItemEntity.class, area)) {
            if (!before.contains(entity) && entity.getOwner() == null && CookingItems.same(product, entity.getItem())) {
                trackDrop(station, entity);
            }
        }
    }

    static Kitchen.Action collect(ServerLevel level, EntityMaid maid, BlockEntity station, Kitchen.Dish dish) {
        var lease = CLAIMS.get(station);
        if (lease == null || lease.drops.isEmpty() || !lease.maid.equals(maid.getUUID())) return Kitchen.Action.ABORT;
        boolean collected = false;
        for (var it = lease.drops.iterator(); it.hasNext();) {
            if (level.getEntity(it.next()) instanceof ItemEntity drop && drop.isAlive() && drop.getOwner() == null
                    && (dish.kind() == Kitchen.Kind.MILL || drop.getItem().is(dish.result().getItem()))
                    && drop.distanceToSqr(maid) < 25) {
                drop.setNoPickUpDelay();
                try (var hand = WorkHand.hold(maid, drop.getItem())) {
                    WorkInventory.collect(maid, drop);
                    if (drop.isAlive()) {
                        drop.setDefaultPickUpDelay();
                        return Kitchen.Action.FULL;
                    }
                    collected = true;
                    hand.swing();
                }
            }
            it.remove();
        }
        return collected ? Kitchen.Action.DONE : Kitchen.Action.CLEARED;
    }

    // 原单件工单仍可继续。仅单槽计划允许成叠，恢复前在 matchesPlan 中复核实际厨具类型。
    private static boolean validInputs(List<ItemStack> plan) {
        if (plan.isEmpty() || plan.size() > 32) return false;
        if (plan.size() != 1) {
            for (int i = 0; i < plan.size(); i++) {
                var stack = plan.get(i);
                if (stack.getCount() != 1 && !(i >= TavernKitchen.BUCKETS && i < TavernKitchen.BUCKETS + 4
                        && stack.getCount() == TavernKitchen.PORTION && stack.getMaxStackSize() >= TavernKitchen.PORTION)) return false;
            }
            return true;
        }
        var input = plan.getFirst();
        return !input.isEmpty() && input.getCount() <= Math.min(MillstoneWork.LIMIT, input.getMaxStackSize());
    }

    private static boolean matchesPlan(Job job, Kitchen.Dish dish) {
        if (dish.ingredients().size() != job.plan.size()) return false;
        for (int i = 0; i < job.plan.size(); i++) {
            if (dish.kind() != Kitchen.Kind.MILL && job.plan.get(i).getCount() != dish.units(i)
                    || !dish.ingredients().get(i).test(job.plan.get(i))) return false;
        }
        return true;
    }

    private static void claim(ServerLevel level, EntityMaid maid, int slot, BlockEntity station, Job job) {
        var current = CLAIMS.get(station);
        long time = level.getGameTime();
        if (current != null && current.drops == job.drops && current.until > time + 120) return;
        long until = time + 200;
        CLAIMS.put(station, new Lease(maid.getUUID(), slot, until, job.drops));
        for (var id : job.drops) {
            if (level.getEntity(id) instanceof KitchenDrop drop) drop.tlm$keepSeparateUntil(until);
        }
    }

    private static boolean claimable(ServerLevel level, EntityMaid maid, int slot, BlockEntity block) {
        var lease = CLAIMS.get(block);
        return lease == null || lease.until < level.getGameTime() || lease.maid.equals(maid.getUUID()) && lease.slot == slot;
    }

    private List<BlockPos> stations(ServerLevel level, EntityMaid maid, boolean tables) {
        var center = KitchenRoute.center(maid);
        int radius = Math.clamp(maid.getHomeRadius(), 4, 32);
        long now = level.getGameTime();
        if (scanDimension == level.dimension().identifier() && center.equals(scanCenter) && radius == scanRadius
                && now >= scanTick && now - scanTick < 20 && (!tables || scannedTables)) return scanned;
        var found = new ArrayList<BlockPos>();
        for (int x = (center.getX() - radius) >> 4; x <= (center.getX() + radius) >> 4; x++) {
            for (int z = (center.getZ() - radius) >> 4; z <= (center.getZ() + radius) >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (var entry : chunk.getBlockEntities().entrySet()) {
                    var pos = entry.getKey();
                    if (Math.abs(pos.getY() - center.getY()) > 6 || !maid.isWithinHome(pos)
                            || !pos.closerThan(center, radius + 1) || Kitchen.Kind.at(entry.getValue()) == null) continue;
                    found.add(pos);
                }
                // 自动选成菜不会用工作台。只有指定工作台配方或确实要备料才读区段。
                if (tables) MaidWorkSections.blocks(level, chunk, center, radius, 6, s -> s.is(Blocks.CRAFTING_TABLE), pos -> {
                    if (maid.isWithinHome(pos)) found.add(pos);
                });
            }
        }
        found.sort(Comparator.comparingDouble(pos -> pos.distToCenterSqr(maid.position())));
        scanTick = now;
        scanCenter = center.immutable();
        scanDimension = level.dimension().identifier();
        scanRadius = radius;
        scannedTables = tables;
        scanned = found;
        return found;
    }

    List<ItemStack> available(EntityMaid maid, int slot) {
        var inventory = CookingItems.inventory(maid);
        InventoryAstrolabe.preview(maid, inventory);
        jobs.forEach((other, job) -> {
            if (other != slot) job.reserve(inventory);
        });
        inventory.removeIf(ItemStack::isEmpty);
        return CookingItems.compact(inventory);
    }

    /** 罐中液体先扣掉别的工单尚未装出的份数。已接在背包和主手的桶不重复扣罐。 */
    KitchenTank tankView(EntityMaid maid, int slot, List<ItemStack> inventory) {
        var supply = maid.getBackpackManager().automation().workSupply();
        if (supply == null) return null;
        var bucket = supply.bucket().toStack();
        int units = supply.units();
        int reserved = 0;
        for (var entry : jobs.entrySet()) {
            if (entry.getKey() != slot) reserved += entry.getValue().reserved(bucket);
        }
        if (reserved > 0) {
            units -= Math.max(0, reserved - WorkInventory.available(maid, maid.getAvailableInv(false), bucket));
        }
        return units > 0 ? new KitchenTank(inventory, bucket, units) : null;
    }

    boolean canUseTap(EntityMaid maid, BlockPos station) {
        var tap = station.above();
        return KitchenRoute.inRange(maid, tap) && blocked.getOrDefault(tap, 0L) <= maid.level().getGameTime();
    }

    KitchenSupplies.View supplyView(EntityMaid maid) {
        if (!HAS_SUPPLIES || !(maid.level() instanceof ServerLevel level)) return null;
        if (utensils == null) utensils = new KitchenSupplies();
        return utensils.new View(level, maid, blocked);
    }

    private void stopHandling(EntityMaid maid) {
        handling = null;
        route.stop(maid);
        WorkGrip.release(maid);
    }

    /** 每一轮只点一次。即使走到架前换了工具，也必须重新对准、核对实物。 */
    private boolean handle(ServerLevel level, EntityMaid maid, Cookbook book, KitchenSupplies.Request request, Job job) {
        var pos = request.pos();
        int slot = request.slot();
        long time = level.getGameTime();
        boolean fresh = !request.same(handling);
        if (fresh) {
            staged = upcoming = null;
            if (!WorkGrip.release(maid) || !utensils.room(maid, request)) {
                if (job != null) finish(level, maid, slot, FULL, 40);
                else utensils.cancel(request);
                stopHandling(maid);
                return false;
            }
        }
        if (!utensils.stage(maid, request)) {
            if (job != null) finish(level, maid, slot, NEED_TOOL, 40);
            else utensils.cancel(request);
            stopHandling(maid);
            return false;
        }
        handling = request;
        states.put(slot, request.state());
        if (!KitchenRoute.near(level, maid, pos)) {
            if (route.approach(level, maid, slot, pos)) return true;
            blocked.put(pos, time + 100);
            route.stop(maid);
            handling = null;
            WorkGrip.release(maid);
            if (job != null) finish(level, maid, slot, UNREACHABLE, 10);
            else utensils.cancel(request);
            return false;
        }
        route.stop(maid);
        boolean facing = face(maid, pos);
        if (fresh || !facing) {
            nextAction = time + (fresh ? PREPARE_TICKS : 2);
            if (job != null) cursor--;
            return true;
        }
        handling = null;
        boolean success;
        try {
            success = utensils.use(level, maid, request, job == null ? null : job.recipe);
        } finally {
            if (request.returning()) utensils.cancel(request);
        }
        if (!success) {
            WorkGrip.release(maid);
            blocked.put(pos, time + 80);
            if (job != null) finish(level, maid, slot, INTERRUPTED, 15);
        } else if (job == null) {
            WorkGrip.release(maid);
            states.put(slot, FINISHED);
        } else cursor--;
        acted(level, maid, book, slot);
        upcoming = null;
        return true;
    }

    private Job choose(ServerLevel level, EntityMaid maid, Cookbook book, int slot, BlockPos bound, Kitchen.Dish target, String key) {
        // 针对绑定厨具先直接尝试成菜；确需预处理时才查找案板、磨盘或工作台。
        var nearby = bound == null ? stations(level, maid, target != null && target.kind() == Kitchen.Kind.TABLE) : List.of(bound);
        states.put(slot, NO_STATION);
        if (nearby.isEmpty()) return null;
        List<ItemStack> inventory = null;
        KitchenStock stock = null;
        KitchenTank tank = null;
        var view = supplyView(maid);
        Map<Kitchen.Dish, BlockPos> candidates = new LinkedHashMap<>();
        var checked = EnumSet.noneOf(Kitchen.Kind.class);
        for (var pos : nearby) {
            if (!level.isLoaded(pos) || !KitchenRoute.inRange(maid, pos)) continue;
            var block = level.getBlockEntity(pos);
            var kind = block != null ? Kitchen.Kind.at(block) : Kitchen.Kind.at(level, pos);
            if (kind == null || target != null && target.kind() != kind
                    || target == null && bound == null && (kind.cutting() || kind == Kitchen.Kind.TABLE)
                    || checked.contains(kind)) continue;
            if (blocked.containsKey(pos)) {
                states.put(slot, UNREACHABLE);
                continue;
            }
            if (!claimable(level, maid, slot, block)) {
                states.put(slot, OCCUPIED);
                continue;
            }
            var kitchen = book.kitchen(kind);
            if (kitchen == null) continue;
            try {
                var dishes = target == null ? book.dishes(kind) : List.of(target);
                if (dishes.isEmpty()) continue;
                var condition = kitchen.condition(level, block, dishes.getFirst());
                if (condition != IDLE && (target != null || condition != WEATHER)) {
                    states.put(slot, condition);
                    continue;
                }
                if (!kitchen.idle(level, block, dishes.getFirst())) {
                    states.put(slot, OCCUPIED);
                    continue;
                }
                if (!maid.onGround() && !maid.isInWater() && !maid.onClimbable() && !KitchenRoute.near(level, maid, pos)) {
                    nextSearch.put(slot, level.getGameTime() + 5);
                    continue;
                }
                if (inventory == null) {
                    inventory = available(maid, slot);
                    tank = tankView(maid, slot, inventory);
                }
                if (!HearthKitchen.hasFuel(level, block, inventory)) {
                    states.put(slot, NEED_FUEL);
                    continue;
                }
                if (kind != Kitchen.Kind.TRAY && kind != Kitchen.Kind.STONE_MILL && kind != Kitchen.Kind.SOUP) checked.add(kind);
                boolean allowTap = kind != Kitchen.Kind.SOUP || canUseTap(maid, pos);
                if (target != null) {
                    var actual = kitchen.atStation(block, target, allowTap);
                    states.put(slot, tank == null ? KitchenPlanner.missing(inventory, actual) : tank.missing(actual));
                } else if (states.get(slot) == NO_STATION) states.put(slot, NEED_FOOD);
                if (inventory.isEmpty()) continue;
                var related = target == null ? book.related(kind, tank == null ? inventory : tank.index()) : null;
                if (related != null && related.isEmpty()) continue;
                if (stock == null) stock = new KitchenStock(inventory);
                for (int i = related == null ? 0 : related.nextSetBit(0); i >= 0;
                     i = related == null ? -1 : related.nextSetBit(i + 1)) {
                    var dish = kitchen.atStation(block, dishes.get(i), allowTap);
                    if (!kitchen.allows(level, block, dish)) continue;
                    if (view != null && (target != null || KitchenPlanner.related(stock, dish))) dish = view.plan(dish, stock);
                    var step = KitchenPlanner.direct(stock, inventory, pos, dish);
                    if (step != null) return create(level, step, key, dish.id());
                    var liquid = tank == null ? null : tank.preview(dish);
                    if (liquid != null) {
                        step = KitchenPlanner.direct(liquid.stock, liquid.items, pos, dish);
                        if (step != null) return create(level, step, key, dish.id());
                    }
                    if (!kind.cutting() && stock.has(dish.tool())
                            && (target != null || liquid != null || KitchenPlanner.related(stock, dish)))
                        candidates.putIfAbsent(dish, pos);
                }
            } catch (LinkageError problem) {
                book.unavailable(kind, problem);
            }
        }
        if (candidates.isEmpty() || stock == null) return null;
        var supplies = inventory;
        var planner = new KitchenPlanner(level, book, stock, supplies, target != null ? 256 : 96,
                tables -> preparationStations(level, maid, slot, book, supplies, tables), view);
        for (var candidate : candidates.entrySet()) {
            var preparation = planner.prepare(candidate.getValue(), candidate.getKey());
            if (preparation == null) continue;
            // 先确认整道菜可做，再检查最终厨具的站位，避免无料时反复寻路。
            var goal = candidate.getValue();
            if (!preparation.station().equals(goal) && !reachable(level, maid, slot, goal)) return null;
            return create(level, preparation, key, candidate.getKey().id());
        }
        if (tank != null) {
            var step = prepareWithTank(level, maid, slot, book, key, candidates, tank);
            if (step != null) return step;
        }
        return planWater(level, maid, slot, book, key, supplies, candidates);
    }

    /** 多步菜谱可能只在做汤底或煮饭时需要水。没有实际要做的第一步，就不会预先往包里灌桶。 */
    private Job prepareWithTank(ServerLevel level, EntityMaid maid, int slot, Cookbook book, String key,
                                Map<Kitchen.Dish, BlockPos> candidates, KitchenTank tank) {
        var planners = new IdentityHashMap<KitchenTank.Preview, KitchenPlanner>();
        var budget = new KitchenPlanner.Budget(96);
        var view = supplyView(maid);
        for (var entry : candidates.entrySet()) {
            if (budget.exhausted()) break;
            var dish = entry.getKey();
            var supply = tank.preview(dish);
            if (supply == null) supply = tank.preparation();
            if (supply == null) continue;
            var planner = planners.computeIfAbsent(supply, p -> new KitchenPlanner(level, book, p.stock, p.items, budget,
                    tables -> preparationStations(level, maid, slot, book, p.items, tables), view));
            var goal = entry.getValue();
            var step = planner.prepare(goal, dish);
            if (step == null) continue;
            if (!step.station().equals(goal) && !reachable(level, maid, slot, goal)) return null;
            return create(level, step, key, dish.id());
        }
        return null;
    }

    private boolean reachable(ServerLevel level, EntityMaid maid, int slot, BlockPos pos) {
        var point = Kitchen.Kind.at(level, pos) == Kitchen.Kind.TAVERN_BARREL ? pos.above(2) : pos;
        if (KitchenRoute.stand(level, maid, point) != null) return true;
        blocked.put(pos, level.getGameTime() + 100);
        states.put(slot, UNREACHABLE);
        nextSearch.put(slot, level.getGameTime() + 5);
        return false;
    }

    private Job planWater(ServerLevel level, EntityMaid maid, int slot, Cookbook book, String key, List<ItemStack> supplies,
                          Map<Kitchen.Dish, BlockPos> candidates) {
        for (var stack : supplies) if (stack.is(Items.WATER_BUCKET)) return null;
        var filled = KitchenWater.preview(supplies);
        if (filled.isEmpty()) return null;
        KitchenStock stock = null;
        KitchenPlanner planner = null;
        for (var entry : candidates.entrySet()) {
            var dish = entry.getKey();
            if (!KitchenWater.needsBucket(dish, filled.getLast())) continue;
            if (stock == null) stock = new KitchenStock(filled);
            var step = KitchenPlanner.direct(stock, filled, entry.getValue(), dish);
            if (step == null) {
                if (planner == null) planner = new KitchenPlanner(level, book, stock, filled, 96,
                        tables -> preparationStations(level, maid, slot, book, filled, tables), supplyView(maid));
                step = planner.prepare(entry.getValue(), dish);
            }
            if (step == null) continue;
            if (water == null) water = new KitchenWater();
            var from = water.find(level, maid, blocked);
            if (from == null) {
                states.put(slot, NEED_WATER);
                return null;
            }
            // 只有备料和取水条件都满足才计算站位。不能为隔墙且无法接近的厨具消耗水源。
            var goal = entry.getValue();
            if (!reachable(level, maid, slot, goal) || !step.station().equals(goal)
                    && !reachable(level, maid, slot, step.station())) return null;
            var job = create(level, step, key, dish.id());
            job.cauldron = from;
            return job;
        }
        return null;
    }

    private List<KitchenPlanner.Station> preparationStations(ServerLevel level, EntityMaid maid, int slot,
                                                              Cookbook book, List<ItemStack> inventory, boolean tables) {
        var checked = EnumSet.noneOf(Kitchen.Kind.class);
        var result = new ArrayList<KitchenPlanner.Station>();
        for (var pos : stations(level, maid, tables)) {
            if (!level.isLoaded(pos) || !KitchenRoute.inRange(maid, pos)) continue;
            var block = level.getBlockEntity(pos);
            var kind = block != null ? Kitchen.Kind.at(block) : Kitchen.Kind.at(level, pos);
            if (kind == null || checked.contains(kind) || blocked.containsKey(pos) || !claimable(level, maid, slot, block)) continue;
            var kitchen = book.kitchen(kind);
            var recipes = book.dishes(kind);
            try {
                if (kitchen == null || recipes.isEmpty() || !kitchen.idle(level, block, recipes.getFirst())
                        || kind != Kitchen.Kind.TRAY && kitchen.condition(level, block, recipes.getFirst()) != IDLE
                        || !HearthKitchen.hasFuel(level, block, inventory)) continue;
                if (kind != Kitchen.Kind.TRAY && kind != Kitchen.Kind.STONE_MILL && kind != Kitchen.Kind.SOUP) checked.add(kind);
                result.add(new KitchenPlanner.Station(pos, block, kind, kind != Kitchen.Kind.SOUP || canUseTap(maid, pos)));
            } catch (LinkageError problem) {
                book.unavailable(kind, problem);
            }
        }
        return result;
    }

    private static Job create(ServerLevel level, KitchenPlanner.Step step, String key, Identifier goal) {
        var job = new Job(level.dimension().identifier().toString(), step.station(), step.dish().id(),
                step.plan(), key, 0, new ArrayList<>(step.reserve()), goal, false);
        job.stationWater = step.dish().kind() == Kitchen.Kind.SOUP && step.dish().base() == null;
        if (HAS_SUPPLIES && KitchenSupplies.supported(step.dish())) {
            var original = Cookbook.get(level).find(step.dish().id());
            job.outside = original != null && (original.tool() != null && step.dish().tool() == null
                    || original.base() != null && step.dish().base() == null);
        }
        return job;
    }
}
