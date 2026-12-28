package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidWorkSections;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkGrip;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Need;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.ysbbbbbb.kaleidoscopecookery.block.kitchen.EnamelBasinBlock;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.KitchenwareRacksBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.blockentity.kitchen.OilPotBlockEntity;
import com.github.ysbbbbbb.kaleidoscopecookery.init.ModBlocks;
import com.github.ysbbbbbb.kaleidoscopecookery.init.ModItems;
import com.github.ysbbbbbb.kaleidoscopecookery.init.tag.TagMod;
import com.github.ysbbbbbb.kaleidoscopecookery.item.KitchenShovelItem;
import com.google.common.hash.Hashing;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** 只借厨具，不把架上物品并入可消耗的食材。所有取放都由原方块消费真实主手。 */
final class KitchenSupplies {
    static final String TAG = "CookingUtensils";
    private static final int LIMIT = 8;
    private final List<Loan> loans = new ArrayList<>();
    private List<BlockPos> furniture = List.of();
    private BlockPos center;
    private int radius;
    private Identifier dimension;
    private long refresh;
    private boolean withBasins;
    private Chore cleanup;

    private enum Action { TAKE, RETURN, OPEN, DIP, CLOSE, POUR, REFILL }
    private record Loan(BlockPos pos, boolean left, Identifier dimension, int slot, Identifier recipe,
                        Identifier item, String identity) {}
    private record Chore(BlockPos pos, Identifier dimension, boolean close, int amount, int slot) {}

    record Request(BlockPos pos, int slot, Action action, boolean left, ItemStack tool, Loan loan) {
        Kitchen.State state() {
            return switch (action) {
                case TAKE -> Kitchen.State.BORROWING;
                case RETURN -> Kitchen.State.RETURNING;
                default -> Kitchen.State.OILING;
            };
        }

        boolean same(Request other) {
            return other != null && other.action == action && other.slot == slot && other.pos.equals(pos)
                    && left == other.left && ItemStack.matches(tool, other.tool);
        }

        boolean returning() {
            return action == Action.CLOSE || action == Action.REFILL || action == Action.RETURN;
        }
    }

    static boolean supported(Kitchen.Dish dish) {
        return dish.kind() == Kitchen.Kind.WOK || dish.kind().cutting() || dish.kind() == Kitchen.Kind.MAT;
    }

    private List<BlockPos> nearby(ServerLevel level, EntityMaid maid, boolean oil) {
        var here = KitchenRoute.center(maid);
        int range = Math.clamp(maid.getHomeRadius(), 4, 32);
        long now = level.getGameTime();
        if (level.dimension().identifier().equals(dimension) && here.equals(center) && range == radius
                && now < refresh && (!oil || withBasins)) return furniture;
        var found = new ArrayList<BlockPos>();
        for (int x = (here.getX() - range) >> 4; x <= (here.getX() + range) >> 4; x++) {
            for (int z = (here.getZ() - range) >> 4; z <= (here.getZ() + range) >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (var entry : chunk.getBlockEntities().entrySet()) {
                    if (!(entry.getValue() instanceof KitchenwareRacksBlockEntity)
                            && !(entry.getValue() instanceof OilPotBlockEntity)) continue;
                    var pos = entry.getKey();
                    if (Math.abs(pos.getY() - here.getY()) <= 6 && KitchenRoute.inRange(maid, pos)) found.add(pos);
                }
                if (oil) MaidWorkSections.blocks(level, chunk, here, range, 6, s -> s.is(ModBlocks.ENAMEL_BASIN),
                        pos -> { if (maid.isWithinHome(pos)) found.add(pos); });
            }
        }
        found.sort(Comparator.comparingDouble(pos -> pos.distToCenterSqr(maid.position())));
        center = here.immutable();
        radius = range;
        dimension = level.dimension().identifier();
        refresh = now + 60;
        withBasins = oil;
        furniture = found;
        return found;
    }

    /** 一轮选菜共用现场视图。只计划能取到的工具、油，物品和方块都不跨刻缓存。 */
    final class View {
        private final ServerLevel level;
        private final EntityMaid maid;
        private final Map<BlockPos, Long> blocked;
        private List<Request> tools;
        private Request oil;
        private boolean checkedOil;

        View(ServerLevel level, EntityMaid maid, Map<BlockPos, Long> blocked) {
            this.level = level;
            this.maid = maid;
            this.blocked = blocked;
        }

        private void inspect(boolean needOil) {
            if (tools != null && (!needOil || checkedOil)) return;
            tools = new ArrayList<>();
            checkedOil = needOil;
            for (var pos : nearby(level, maid, needOil)) {
                if (!level.isLoaded(pos) || !KitchenRoute.inRange(maid, pos)
                        || blocked.getOrDefault(pos, 0L) > level.getGameTime()) continue;
                var block = level.getBlockEntity(pos);
                if (block instanceof KitchenwareRacksBlockEntity rack) {
                    add(pos, true, rack.getItemLeft());
                    add(pos, false, rack.getItemRight());
                } else if (needOil && oil == null) {
                    if (block instanceof OilPotBlockEntity pot && pot.getOilCount() > 0) {
                        oil = new Request(pos, 0, Action.POUR, false, ItemStack.EMPTY, null);
                    } else {
                        var state = level.getBlockState(pos);
                        if (state.is(ModBlocks.ENAMEL_BASIN) && state.getValue(EnamelBasinBlock.OIL_COUNT) > 0)
                            oil = new Request(pos, 0, state.getValue(EnamelBasinBlock.HAS_LID) ? Action.OPEN : Action.DIP,
                                    false, ItemStack.EMPTY, null);
                    }
                }
            }
        }

        private void add(BlockPos pos, boolean left, ItemStack stack) {
            if (stack.isDamageableItem() && stack.getCount() == 1 && loans.size() < LIMIT)
                tools.add(new Request(pos, 0, Action.TAKE, left, stack, null));
        }

        private Request find(Predicate<ItemStack> predicate) {
            inspect(false);
            for (var tool : tools) if (predicate.test(tool.tool)) return tool;
            return null;
        }

        private Request oiledShovel(Kitchen.Dish dish) {
            inspect(true);
            for (var rack : tools) if (dish.tool().test(rack.tool) && dish.base().test(rack.tool)) return rack;
            return null;
        }

        Kitchen.Dish plan(Kitchen.Dish dish, KitchenStock stock) {
            if (!supported(dish)) return dish;
            boolean tool = stock.has(dish.tool());
            boolean base = stock.has(dish.base());
            if (tool && base) return dish;
            boolean oilNeeded = dish.kind() == Kitchen.Kind.WOK && !base;
            // 可直接取架上带油的锅铲。自己已有干铲时，优先配合附近油壶或搪瓷盆。
            if (oilNeeded) {
                inspect(true);
                if (oil == null && oiledShovel(dish) == null) return dish;
            }
            if (!tool && find(dish.tool()) == null) return dish;
            return new Kitchen.Dish(dish.id(), dish.kind(), dish.ingredients(), dish.result(), tool ? dish.tool() : null,
                    dish.carrier(), oilNeeded ? null : dish.base(), dish.flexible(), dish.wet(), dish.stirs());
        }

        void preview(List<Need> needs, Kitchen.Dish dish) {
            if (!supported(dish)) return;
            for (int i = 0; i < needs.size(); i++) {
                var need = needs.get(i);
                if (need.available() != 0) continue;
                if (need.role() == Need.TOOL && dish.tool() != null) {
                    var rack = find(dish.tool());
                    if (rack != null) needs.set(i, new Need(
                            need.role(), 1, 1, List.of(rack.tool.getItem())));
                } else if (need.role() == Need.BASE && dish.kind() == Kitchen.Kind.WOK) {
                    inspect(true);
                    if (oil != null || oiledShovel(dish) != null)
                        needs.set(i, new Need(need.role(), 1, 1, List.of(ModItems.OIL)));
                }
            }
        }

        Request next(int slot, Kitchen.Dish dish, boolean started) {
            var tool = CookingItems.preview(maid, dish.tool());
            boolean needOil = !started && dish.kind() == Kitchen.Kind.WOK && CookingItems.preview(maid, dish.base()).isEmpty();
            if (needOil) inspect(true);
            if ((dish.tool() != null && tool.isEmpty()) || (needOil && oil == null)) {
                var rack = needOil ? oiledShovel(dish) : null;
                if (rack == null && (!needOil || oil != null)) rack = find(dish.tool());
                if (rack != null) return new Request(rack.pos, slot, Action.TAKE, rack.left, rack.tool.copy(), null);
                return null;
            }
            if (!needOil || oil == null) return null;
            return new Request(oil.pos, slot, oil.action, false, oil.action == Action.DIP ? tool : ItemStack.EMPTY, null);
        }
    }

    /**
     * 保存的是来源与指纹，绝不凭记录生成物品。排除工作本身会改变的磨损和铲上余油，
     * 仍要求名称、附魔及其他自定义组件完全一致。
     */
    private static String identity(ServerLevel level, ItemStack stack) {
        var normalized = stack.copyWithCount(1);
        normalized.setDamageValue(0);
        if (normalized.is(TagMod.KITCHEN_SHOVEL)) KitchenShovelItem.setHasOil(normalized, false);
        var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        var json = ItemStack.CODEC.encodeStart(ops, normalized).result().orElseThrow();
        return Hashing.sha256().hashString(GsonHelper.toStableString(json), StandardCharsets.UTF_8).toString();
    }

    private static ItemStack onRack(ServerLevel level, BlockPos pos, boolean left) {
        if (!(level.getBlockEntity(pos) instanceof KitchenwareRacksBlockEntity rack)) return ItemStack.EMPTY;
        return left ? rack.getItemLeft() : rack.getItemRight();
    }

    private static BlockHitResult hit(ServerLevel level, BlockPos pos, boolean left) {
        var facing = level.getBlockState(pos).getValue(BlockStateProperties.HORIZONTAL_FACING);
        float angle = (float) Math.toRadians(-facing.getOpposite().toYRot());
        var location = Vec3.atCenterOf(pos).add(new Vec3(left ? 0.24 : -0.24, 0.20, 0).yRot(angle))
                .relative(facing, -0.38);
        return new BlockHitResult(location, facing, pos, false);
    }

    boolean pending() {
        return cleanup != null || !loans.isEmpty();
    }

    Request restore(ServerLevel level, EntityMaid maid, BiPredicate<Integer, Identifier> active) {
        if (cleanup != null) {
            var pos = cleanup.pos;
            if (valid(level, maid, pos, cleanup.dimension)) {
                var state = level.getBlockState(pos);
                if (cleanup.close && state.is(ModBlocks.ENAMEL_BASIN) && !state.getValue(EnamelBasinBlock.HAS_LID)) {
                    if (cleanup.amount != 0 && active.test(cleanup.slot, null)) return null;
                    return new Request(pos, cleanup.slot, Action.CLOSE, false, ItemStack.EMPTY, null);
                }
                if (!cleanup.close && level.getBlockEntity(pos) instanceof OilPotBlockEntity pot && pot.getOilCount() < 256) {
                    var oil = ModItems.OIL.getDefaultInstance();
                    int count = Math.min(cleanup.amount, WorkInventory.available(maid, maid.getAvailableInv(false), oil) - 1);
                    if (count > 0) return new Request(pos, cleanup.slot, Action.REFILL, false,
                            oil.copyWithCount(Math.min(256 - pot.getOilCount(), count)), null);
                }
            }
            cleanup = null;
        }
        for (var it = loans.iterator(); it.hasNext();) {
            var loan = it.next();
            if (active.test(loan.slot, loan.recipe)) continue;
            var pos = loan.pos;
            if (valid(level, maid, pos, loan.dimension) && level.getBlockEntity(pos) instanceof KitchenwareRacksBlockEntity
                    && onRack(level, pos, loan.left).isEmpty()) {
                var tool = WorkInventory.peek(maid, maid.getAvailableInv(true), item -> loan.item.equals(BuiltInRegistries.ITEM.getKey(item)),
                        stack -> stack.isDamageableItem() && loan.identity.equals(identity(level, stack)));
                if (!tool.isEmpty()) return new Request(pos, loan.slot, Action.RETURN, loan.left, tool, loan);
            }
            it.remove();
        }
        return null;
    }

    private static boolean valid(ServerLevel level, EntityMaid maid, BlockPos pos, Identifier dimension) {
        return dimension.equals(level.dimension().identifier()) && level.isLoaded(pos) && KitchenRoute.inRange(maid, pos);
    }

    void cancel(Request request) {
        if (request.loan != null) loans.remove(request.loan);
        if (request.action == Action.REFILL || request.action == Action.CLOSE) cleanup = null;
    }

    boolean room(EntityMaid maid, Request request) {
        if (request.action != Action.TAKE && request.action != Action.POUR) return true;
        ItemStack fetched;
        if (request.action == Action.TAKE) fetched = request.tool;
        else {
            if (!(maid.level().getBlockEntity(request.pos) instanceof OilPotBlockEntity pot)) return false;
            fetched = new ItemStack(ModItems.OIL, Math.min(pot.getOilCount(), 64));
        }
        return WorkInventory.store(maid, maid.getAvailableBackpackInv(), fetched.copy(), true, null).isEmpty();
    }

    boolean stage(EntityMaid maid, Request request) {
        var stack = request.action == Action.TAKE ? ItemStack.EMPTY : request.tool;
        return WorkGrip.draw(maid, stack, stack.getCount());
    }

    boolean use(ServerLevel level, EntityMaid maid, Request request, Identifier recipe) {
        var pos = request.pos;
        var state = level.getBlockState(pos);
        var dim = level.dimension().identifier();
        var main = maid.equippedMainHand();
        switch (request.action) {
            case TAKE, RETURN -> {
                if (!(level.getBlockEntity(pos) instanceof KitchenwareRacksBlockEntity)) return false;
                var hit = hit(level, pos, request.left);
                if (!MaidInteraction.visible(maid, maid.getEyePosition(), pos, hit.getLocation())) return false;
                var stack = onRack(level, pos, request.left);
                if (request.action == Action.RETURN) {
                    if (!stack.isEmpty() || !ItemStack.matches(main, request.tool)) return false;
                    boolean ok = CookingItems.useAt(maid, pos, s -> CookingItems.same(s, request.tool), 1, false, hit);
                    return ok && ItemStack.matches(onRack(level, pos, request.left), request.tool);
                }
                if (!main.isEmpty() || !ItemStack.matches(stack, request.tool) || loans.size() >= LIMIT) return false;
                var loan = new Loan(pos, request.left, dim, request.slot, recipe, BuiltInRegistries.ITEM.getKey(stack.getItem()),
                        identity(level, stack));
                if (!CookingItems.useAt(maid, pos, null, 0, false, hit) || !onRack(level, pos, request.left).isEmpty()) return false;
                loans.add(loan);
                return true;
            }
            case OPEN, CLOSE -> {
                boolean open = request.action == Action.OPEN;
                if (!main.isEmpty() || !state.is(ModBlocks.ENAMEL_BASIN)
                        || state.getValue(EnamelBasinBlock.HAS_LID) != open || !Kitchen.use(maid, pos, null, 0)) return false;
                if (!level.getBlockState(pos).is(ModBlocks.ENAMEL_BASIN)
                        || level.getBlockState(pos).getValue(EnamelBasinBlock.HAS_LID) == open) return false;
                if (open) cleanup = new Chore(pos, dim, true, 1, request.slot);
                return true;
            }
            case DIP -> {
                if (!main.is(TagMod.KITCHEN_SHOVEL) || KitchenShovelItem.hasOil(main) || !state.is(ModBlocks.ENAMEL_BASIN)
                        || state.getValue(EnamelBasinBlock.HAS_LID) || state.getValue(EnamelBasinBlock.OIL_COUNT) == 0) return false;
                if (cleanup != null && cleanup.close && cleanup.pos.equals(pos)) {
                    cleanup = new Chore(pos, dim, true, 0, request.slot);
                }
                return Kitchen.use(maid, pos, s -> CookingItems.same(s, request.tool), 1)
                        && KitchenShovelItem.hasOil(maid.equippedMainHand());
            }
            case POUR -> {
                if (!main.isEmpty() || !(level.getBlockEntity(pos) instanceof OilPotBlockEntity pot)) return false;
                int before = pot.getOilCount();
                int count = Math.min(before, 64);
                if (count < 1 || !Kitchen.use(maid, pos, null, 0) || pot.getOilCount() != before - count) return false;
                if (count > 1) cleanup = new Chore(pos, dim, false, count - 1, request.slot);
                return true;
            }
            case REFILL -> {
                if (!(level.getBlockEntity(pos) instanceof OilPotBlockEntity pot) || !ItemStack.matches(main, request.tool)) return false;
                int before = pot.getOilCount();
                return Kitchen.use(maid, pos, stack -> stack.is(ModItems.OIL), request.tool.getCount())
                        && pot.getOilCount() == before + request.tool.getCount();
            }
        }
        return false;
    }

    void save(ValueOutput output) {
        if (!pending()) return;
        var data = output.child(TAG);
        if (cleanup != null) {
            var child = data.child("cleanup");
            child.store("pos", BlockPos.CODEC, cleanup.pos);
            child.putString("dimension", cleanup.dimension.toString());
            child.putBoolean("close", cleanup.close);
            child.putInt("amount", cleanup.amount);
            child.putInt("slot", cleanup.slot);
        }
        var list = data.childrenList("loans");
        for (var loan : loans) {
            var item = list.addChild();
            item.store("pos", BlockPos.CODEC, loan.pos);
            item.putString("dimension", loan.dimension.toString());
            item.putBoolean("left", loan.left);
            item.putInt("slot", loan.slot);
            item.putString("recipe", loan.recipe.toString());
            item.putString("item", loan.item.toString());
            item.putString("identity", loan.identity);
        }
    }

    void read(ValueInput data) {
        data.child("cleanup").ifPresent(child -> {
            var pos = child.read("pos", BlockPos.CODEC).orElse(null);
            var dim = Identifier.tryParse(child.getStringOr("dimension", ""));
            if (pos != null && dim != null && !dim.getPath().isEmpty()) cleanup = new Chore(pos, dim,
                    child.getBooleanOr("close", false), Math.clamp(child.getIntOr("amount", 0), 0, 63),
                    child.getIntOr("slot", -1));
        });
        for (var child : data.childrenListOrEmpty("loans")) {
            if (loans.size() >= LIMIT) break;
            var pos = child.read("pos", BlockPos.CODEC).orElse(null);
            var dim = Identifier.tryParse(child.getStringOr("dimension", ""));
            var recipe = Identifier.tryParse(child.getStringOr("recipe", ""));
            var item = Identifier.tryParse(child.getStringOr("item", ""));
            var key = child.getStringOr("identity", "");
            if (pos != null && dim != null && recipe != null && item != null && key.matches("[0-9a-f]{64}"))
                loans.add(new Loan(pos, child.getBooleanOr("left", false), dim, child.getIntOr("slot", -1), recipe, item, key));
        }
    }
}
