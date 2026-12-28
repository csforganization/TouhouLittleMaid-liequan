package com.github.tartaricacid.touhoulittlemaid.entity.backpack.data;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.FurnaceBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.TankBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.CookingWork;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MobBucketItem;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.*;
import java.util.function.Predicate;
import org.jetbrains.annotations.Nullable;

/** 模板只有样品，不是库存。自动化的每一步要么成功转移全部物品，要么不改变源槽。 */
public final class MaidAutomation {
    public enum Mode { COLLECT, TANK, FURNACE, CRAFT }

    private static final Map<RecipeMap, FurnaceInputs> SMELTING = new WeakHashMap<>();

    public static void init() {
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) SMELTING.clear();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> SMELTING.clear());
    }

    // 普通熔炼配方可按物品排除。Fabric 自定义原料按真实组件判断，不能用展示样品代替。
    // 改写了 matches 的配方（例如看维度和天气）保留完整查询。
    private record FurnaceInputs(Set<Item> fixed, List<Ingredient> tests, boolean fallback) {
        static final FurnaceInputs FULL = new FurnaceInputs(Set.of(), List.of(), true);

        boolean possible(ItemStack stack) {
            if (fallback || fixed.contains(stack.getItem())) return true;
            for (int i = 0; i < tests.size(); i++) {
                if (tests.get(i).test(stack)) return true;
            }
            return false;
        }
    }

    private static FurnaceInputs furnaceInputs(RecipeMap table) {
        Set<Item> items = Collections.newSetFromMap(new IdentityHashMap<>());
        var tests = new ArrayList<Ingredient>();
        for (var holder : table.byType(RecipeType.SMELTING)) {
            try {
                var recipe = holder.value();
                if (recipe.getClass() != SmeltingRecipe.class) return FurnaceInputs.FULL;
                var ingredient = recipe.input();
                if (ingredient.getClass() == Ingredient.class) {
                    for (var value : ingredient.values) items.add(value.value());
                } else {
                    tests.add(ingredient);
                }
            } catch (LinkageError | RuntimeException problem) {
                TouhouLittleMaid.LOGGER.warn("Using full furnace search after recipe {} failed to index ({})",
                        holder.id().identifier(), problem.getClass().getSimpleName());
                return FurnaceInputs.FULL;
            }
        }
        return new FurnaceInputs(items, List.copyOf(tests), false);
    }

    public static final class Rule {
        public boolean enabled;
        public int reserve;
        public final Set<String> filter = new LinkedHashSet<>();
        public final Set<String> fuels = new LinkedHashSet<>();

        public boolean accepts(ItemStack stack) {
            return accepts(stack.getItem());
        }

        public boolean accepts(Item item) {
            return filter.isEmpty() || filter.contains(BuiltInRegistries.ITEM.getKey(item).toString());
        }

        private void read(ValueInput input) {
            enabled = input.getBooleanOr("enabled", false);
            reserve = Math.clamp(input.getIntOr("reserve", 0), 0, 64);
            filter.clear();
            fuels.clear();
            for (String id : input.listOrEmpty("filter", Codec.STRING)) if (filter.size() < 32) filter.add(id);
            for (String id : input.listOrEmpty("fuels", Codec.STRING)) if (fuels.size() < 32) fuels.add(id);
        }

        private void save(ValueOutput output) {
            output.putBoolean("enabled", enabled);
            output.putInt("reserve", reserve);
            output.store("filter", Codec.STRING.listOf(), List.copyOf(filter));
            output.store("fuels", Codec.STRING.listOf(), List.copyOf(fuels));
        }
    }

    private final EntityMaid maid;
    private final Map<Mode, Rule> rules = new EnumMap<>(Mode.class);
    private CraftingTemplate template;
    private boolean pending;
    private boolean needsPickup;
    final WorkInventory.Stock stock = new WorkInventory.Stock();
    private long lastInventory = -1;
    private Object lastWork;
    private int lastSize;
    private int nextCheck;
    private boolean mainEmpty;

    public MaidAutomation(EntityMaid maid) {
        this.maid = maid;
        for (Mode mode : Mode.values()) rules.put(mode, new Rule());
    }

    public Rule rule(Mode mode) {
        return rules.get(mode);
    }

    public String recipeId() {
        return template == null ? "" : template.id;
    }

    public boolean invalidTemplate(ServerLevel level) {
        try {
            return template != null && !template.valid(level);
        } catch (RuntimeException | LinkageError problem) {
            TouhouLittleMaid.LOGGER.debug("Cannot preview crafting recipe {} ({})", recipeId(), problem.getClass().getSimpleName());
            return true;
        }
    }

    public void save(ValueOutput output) {
        rules.forEach((mode, rule) -> rule.save(output.child(mode.name())));
        output.putString("recipe", recipeId());
        output.putBoolean("pending", pending);
        if (needsPickup) output.putBoolean("needs_pickup", true);
        if (template != null) template.save(output);
    }

    public void read(ValueInput input) {
        rules.forEach((mode, rule) -> rule.read(input.childOrEmpty(mode.name())));
        template = CraftingTemplate.read(input);
        pending = template != null && input.getBooleanOr("pending", false);
        needsPickup = input.getBooleanOr("needs_pickup", false);
        lastInventory = -1;
    }

    public boolean remember(ServerLevel level, List<ItemStack> samples) {
        CraftingTemplate next;
        try {
            next = CraftingTemplate.remember(level, samples);
        } catch (RuntimeException | LinkageError problem) {
            TouhouLittleMaid.LOGGER.warn("Cannot read crafting recipe for {} ({})", maid.getUUID(), problem.getClass().getSimpleName());
            return false;
        }
        if (next == null) return false;
        template = next;
        lastInventory = -1;
        pending = needsPickup = false;
        return true;
    }

    public void clearTemplate() {
        template = null;
        pending = needsPickup = false;
    }

    public void pickedUp(ItemStack stack) {
        if (template != null && rule(Mode.CRAFT).enabled && template.count(stack) > 0) {
            pending = true;
            needsPickup = false;
        }
    }

    public void tick(ServerLevel level) {
        int ticks = maid.tickCount;
        // 同一批加载的女仆通常同龄。错开首次检查，保留每只女仆的间隔和星盘先于背包操作的顺序。
        long phase = (long) ticks + maid.getId();
        boolean periodic = phase % 10 == 0;
        boolean tank = rule(Mode.TANK).enabled && phase % ServerConfig.TANK_INTERVAL.get() == 0;
        boolean furnace = rule(Mode.FURNACE).enabled && phase % ServerConfig.FURNACE_INTERVAL.get() == 0;
        if ((!periodic && !tank && !furnace) || !maid.isAlive() || maid.guiOpening || maid.isSleeping()) return;
        if (periodic && phase % 60 == 0) maid.getItemManager().retryPutAway();
        var gear = maid.getMaidBauble();
        // 暂停会和取桶争用的星盘操作。其他配饰仍按各自频率工作。
        boolean checkStock = periodic && !maid.getItemManager().holdingBucket() && !maid.getItemManager().holdingWorkItem();
        if (checkStock && WorkInventory.active(maid)) {
            long revision = maid.getItemManager().backpackRevision();
            int size = maid.getAvailableBackpackInv().size();
            var task = maid.getTask();
            if (lastInventory != revision || size != lastSize || lastWork != task || ticks >= nextCheck
                    || mainEmpty != maid.getMainHandItem().isEmpty()) {
                lastInventory = revision;
                lastSize = size;
                lastWork = task;
                mainEmpty = maid.getMainHandItem().isEmpty();
                // 变化仍在下一轮处理，静止库存的保底复核分散到不同轮次。
                nextCheck = ticks + 60 - Math.floorMod(ticks / 10 + maid.getId(), 6) * 10;
                InventoryAstrolabe.step(maid, this);
            }
        } else if (checkStock) {
            stock.clear();
            lastInventory = -1;
        }
        if (!tank && !furnace && !(periodic && pending)) return;
        var backpack = maid.getMaidBackpackType();
        if (tank && backpack instanceof TankBackpack && gear.containsItem(InitItems.IBUKI_GOURD)) {
            fillTank(rule(Mode.TANK));
        } else if (furnace && backpack instanceof FurnaceBackpack && gear.containsItem(InitItems.MINI_HAKKERO)) {
            smelt(level, rule(Mode.FURNACE));
        } else if (periodic && pending && backpack.getItem() == InitItems.CRAFTING_TABLE_BACKPACK
                && rule(Mode.CRAFT).enabled && gear.containsItem(InitItems.ALICE_DOLL)) {
            craft(level, rule(Mode.CRAFT));
        }
    }

    static int available(EntityMaid maid, ItemStack stack) {
        int count = 0;
        var bag = maid.getAvailableBackpackInv();
        for (int i = 0; i < bag.size(); i++) {
            if (bag.getResource(i).matches(stack)) count += bag.getAmountAsInt(i);
        }
        return count;
    }

    int templateDemand(ItemStack stack) {
        if (template == null || maid.getMaidBackpackType().getItem() != InitItems.CRAFTING_TABLE_BACKPACK
                || !rule(Mode.CRAFT).enabled || !maid.getMaidBauble().containsItem(InitItems.ALICE_DOLL)) return 0;
        int count = template.count(stack);
        return count > 0 ? count + rule(Mode.CRAFT).reserve : 0;
    }

    public record TankSupply(ItemVariant bucket, int units) {}

    private boolean canUseTank() {
        return rule(Mode.TANK).enabled && maid.getMaidBackpackType() instanceof TankBackpack
                && maid.getMaidBauble().containsItem(InitItems.IBUKI_GOURD);
    }

    /** 只在工作确实选料时查询。手动放入的流体也遵守伊吹瓢的允许列表。 */
    @Nullable
    public TankSupply workSupply() {
        if (!canUseTank()) return null;
        var supply = maid.getBackpackManager().getTankData().workSupply();
        return supply != null && rule(Mode.TANK).accepts(supply.bucket.getItem()) ? supply : null;
    }

    public boolean fillWorkBucket(ItemVariant expected) {
        return canUseTank() && rule(Mode.TANK).accepts(expected.getItem())
                && maid.getBackpackManager().getTankData().fillHand(expected);
    }

    private static boolean filledBucket(Item item) {
        return item == Items.MILK_BUCKET || item instanceof BucketItem && !(item instanceof MobBucketItem) && item != Items.BUCKET;
    }

    private static boolean automaticInput(TankBackpackData tank, Rule rule, ItemStack stack) {
        return stack.getComponentsPatch().isEmpty() && tank.acceptsInput(stack.getItem()) && rule.accepts(stack);
    }

    private void fillTank(Rule rule) {
        if (maid.isUsingItem() || maid.getItemManager().holdingBucket()
                || maid.getItemManager().holdingWorkItem() && filledBucket(maid.equippedMainHand().getItem())) return;
        var tank = maid.getBackpackManager().getTankData();
        if (tank.getDataAccess().get(0) >= TankBackpackData.CAPACITY_MB) return;
        if (tank.unchangedInputs() && !filledBucket(maid.equippedMainHand().getItem())
                && !filledBucket(maid.getOffhandItem().getItem())) return;
        // 罐里已有某种液体时，跳过不相容的桶继续找，不被第一只桶卡住。
        var bag = maid.getAvailableInv(false);
        var first = WorkInventory.peek(maid, bag, MaidAutomation::filledBucket, s -> automaticInput(tank, rule, s));
        if (first.isEmpty()) {
            if (rule.filter.isEmpty()) tank.noInputs();
            return;
        }
        if (pour(rule, first)) return;
        var tried = new HashSet<ItemVariant>();
        tried.add(ItemVariant.of(first));
        while (tried.size() < 16) {
            var stack = WorkInventory.peek(maid, bag, MaidAutomation::filledBucket, s -> automaticInput(tank, rule, s)
                    && !tried.contains(ItemVariant.of(s)));
            if (stack.isEmpty() || pour(rule, stack)) return;
            tried.add(ItemVariant.of(stack));
        }
    }

    private boolean pour(Rule rule, ItemStack stack) {
        var bag = maid.getAvailableInv(false);
        int keep = rule.reserve;
        if (CookingWork.working(maid)) keep = Math.max(keep, maid.getTaskManager().cooking().reservedBuckets(stack));
        if (keep > 0 && WorkInventory.available(maid, bag, stack) <= keep) return false;
        try (Transaction tx = Transaction.openOuter()) {
            var source = WorkInventory.exact(maid, bag, stack, 1, tx);
            if (source.isEmpty() || !maid.getBackpackManager().getTankData().transfer(0, source, tx)) return false;
            try {
                tx.commit();
            } catch (RuntimeException | LinkageError failure) {
                // 结束回调在物品和储罐转移之后触发。停止本次调度，绝不二次出入库。
                if (maid.getBackpackManager().getTankData().reportInputProblem()) {
                    TouhouLittleMaid.LOGGER.warn("Tank input completion of {} for {} failed ({})",
                            BuiltInRegistries.ITEM.getKey(stack.getItem()), maid.getUUID(), failure.getClass().getSimpleName());
                }
            }
            return true;
        }
    }

    private static boolean basicFuel(Item item) {
        return item == Items.COAL || item == Items.CHARCOAL || item == Items.COAL_BLOCK;
    }

    boolean fuel(ServerLevel level, ItemStack stack) {
        if (level.fuelValues().burnDuration(stack) <= 0) return false;
        var fuels = rule(Mode.FURNACE).fuels;
        // 未指定燃料时不烧工具、木材、家具或有自定义组件的物品。
        return fuels.isEmpty() ? basicFuel(stack.getItem())
                && stack.getComponentsPatch().isEmpty() : fuels.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
    }

    boolean ingredient(ServerLevel level, ItemStack stack) {
        return rule(Mode.FURNACE).accepts(stack) && level.getServer().getRecipeManager()
                .getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(stack), level).isPresent();
    }

    private void smelt(ServerLevel level, Rule rule) {
        var furnace = maid.getBackpackManager().getFurnaceData();
        var bag = maid.getAvailableBackpackInv();
        for (int slot = 2; slot >= 1; slot--) {
            ItemStack output = furnace.getItem(slot);
            if (output.isEmpty() || slot == 1 && level.fuelValues().burnDuration(output) > 0) continue;
            var left = WorkInventory.store(maid, bag, output, false, null);
            if (left.getCount() != output.getCount()) {
                furnace.setItem(slot, left);
                return;
            }
        }
        int slot = furnace.getItem(0).isEmpty() ? 0 : 1;
        if (!furnace.getItem(slot).isEmpty() || slot == 1 && (furnace.getDataAccess().get(FurnaceBackpackData.LIT) > 0
                || !ingredient(level, furnace.getItem(0)))) return;
        // 同一轮只查询一次相同物品、组件与数量的配方。下一轮立即看到数据包、过滤及库存变化。
        FurnaceInputs inputs = slot == 0
                ? SMELTING.computeIfAbsent(level.getServer().getRecipeManager().recipes, MaidAutomation::furnaceInputs)
                : null;
        Predicate<Item> possible = inputs == null ? (rule.fuels.isEmpty() ? MaidAutomation::basicFuel : null)
                : !inputs.fallback && inputs.tests.isEmpty() ? inputs.fixed::contains : null;
        var tested = new HashSet<ItemStackTemplate>();
        var stack = WorkInventory.peek(maid, bag, possible, s -> (inputs == null || possible != null || inputs.possible(s))
                && tested.add(ItemStackTemplate.fromNonEmptyStack(s))
                && (slot == 0 ? ingredient(level, s) : fuel(level, s))
                && (rule.reserve == 0 || WorkInventory.available(maid, bag, s) > rule.reserve));
        if (stack.isEmpty()) return;
        int amount = slot == 1 ? 1 : Math.min(stack.getMaxStackSize(), WorkInventory.available(maid, bag, stack) - rule.reserve);
        var moved = WorkInventory.exact(maid, bag, stack, amount, null);
        if (!moved.isEmpty()) furnace.setItem(slot, moved);
    }

    void requestCraft() {
        if (pending || needsPickup || template == null || !rule(Mode.CRAFT).enabled || maid.getMaidBackpackType().getItem() != InitItems.CRAFTING_TABLE_BACKPACK
                || !maid.getMaidBauble().containsItem(InitItems.ALICE_DOLL)) return;
        var bag = maid.getAvailableBackpackInv();
        int reserve = rule(Mode.CRAFT).reserve;
        boolean stored = false;
        for (var entry : template.demands) {
            var sample = entry.sample();
            if (WorkInventory.available(maid, bag, sample) < entry.amount() + reserve) return;
            if (!stored && WorkInventory.safe(sample) && stock.contains(maid, sample)) stored = true;
        }
        pending = stored;
    }

    private void craft(ServerLevel level, Rule rule) {
        if (template == null || template.waiting(level, maid, rule.reserve)) return;
        var recipe = template.recipe(level);
        if (recipe == null) {
            template.pause(level);
            return;
        }
        var bag = maid.getAvailableBackpackInv();
        if (rule.reserve > 0) {
            for (var entry : template.demands) {
                if (WorkInventory.available(maid, bag, entry.sample()) < entry.amount() + rule.reserve) {
                    pending = false;
                    return;
                }
            }
        }
        try (Transaction tx = Transaction.openOuter()) {
            for (var entry : template.demands) {
                var sample = entry.sample();
                int left = entry.amount();
                while (left > 0) {
                    int amount = Math.min(left, sample.getMaxStackSize());
                    if (WorkInventory.exact(maid, bag, sample, amount, tx).isEmpty()) {
                        pending = false;
                        return;
                    }
                    left -= amount;
                }
            }
            ItemStack output;
            List<ItemStack> remains;
            try {
                var input = template.input();
                output = recipe.matches(input, level) ? recipe.assemble(input) : ItemStack.EMPTY;
                if (!template.accepts(level, output)) {
                    template.pause(level);
                    return;
                }
                remains = recipe.getRemainingItems(input);
            } catch (RuntimeException | LinkageError problem) {
                TouhouLittleMaid.LOGGER.debug("Cannot assemble recipe {} for {} ({})", recipeId(), maid.getUUID(), problem.getClass().getSimpleName());
                template.pause(level);
                return;
            }
            if (!WorkInventory.store(maid, bag, output, false, tx).isEmpty()) {
                template.full(level, maid, rule.reserve);
                return;
            }
            for (var left : remains) {
                if (!left.isEmpty() && !WorkInventory.store(maid, bag, left, false, tx).isEmpty()) {
                    template.full(level, maid, rule.reserve);
                    return;
                }
            }
            tx.commit();
            template.completed(output);
            // 能够把产物再次当作输入的配方只做一轮，等待新的拾取事件。
            if (template.count(output) > 0) {
                pending = false;
                needsPickup = true;
            }
        }
    }
}
