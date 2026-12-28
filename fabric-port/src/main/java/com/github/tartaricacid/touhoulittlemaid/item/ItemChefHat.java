package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.ChefMenu;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Cookbook;
import com.github.tartaricacid.touhoulittlemaid.entity.task.cooking.Kitchen;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;

public final class ItemChefHat extends ItemNormalBauble {
    private static final String RECIPE = "LiequanRecipe";
    private static final String RESULT = "LiequanResult";
    private static final String BREW_LEVEL = "LiequanBrewLevel";
    private static final String STATION = "LiequanStation";

    public ItemChefHat(Identifier id) {
        super(id);
    }

    public static void init() {
        Cookbook.init();
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            var stack = player.getItemInHand(hand);
            if (player.isSpectator() || !stack.is(InitItems.SCARLET_CHEF_HAT)) return InteractionResult.PASS;
            if (player.isShiftKeyDown()) return stack.getItem().use(level, player, hand);
            var clicked = hit.getBlockPos();
            if (!level.isLoaded(clicked) || !clicked.closerToCenterThan(player.position(), 7)) return InteractionResult.FAIL;
            var pos = Kitchen.Kind.station(level, clicked);
            var kind = Kitchen.Kind.at(level, pos);
            if (kind == null) return InteractionResult.PASS;
            if (player instanceof ServerPlayer server) {
                var book = Cookbook.get(server.level());
                var dish = book.find(recipe(stack));
                if (book.dishes(kind).isEmpty() || dish != null && dish.kind() != kind) {
                    server.sendSystemMessage(text("chef.wrong"));
                    return InteractionResult.FAIL;
                }
                bind(stack, level, pos);
                server.sendSystemMessage(text("chef.bound", pos.toShortString()));
            }
            return InteractionResult.SUCCESS;
        });
    }

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    /** 选菜和绑定只读一次物品数据。损坏的配方、跨维度的站位不能被当作未设置。 */
    public record Selection(boolean hasSelection, @Nullable Identifier recipe, String result,
                            boolean bound, @Nullable BlockPos position) {
        private static final Selection EMPTY = new Selection(false, null, "", false, null);

        public boolean matchesResult(Kitchen.Dish dish) {
            return ItemChefHat.matchesResult(result, dish);
        }
    }

    public static Selection selection(ItemStack stack, Level level) {
        var component = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        if (component.isEmpty()) return Selection.EMPTY;
        var tag = component.copyTag();
        boolean bound = tag.contains(STATION);
        return new Selection(tag.contains(RECIPE), recipe(tag), tag.getStringOr(RESULT, ""),
                bound, bound ? position(tag, level) : null);
    }

    public static Identifier recipe(ItemStack stack) {
        return stack.isEmpty() ? null : recipe(data(stack));
    }

    private static Identifier recipe(CompoundTag tag) {
        var value = tag.getStringOr(RECIPE, "");
        return value.isBlank() ? null : Identifier.tryParse(value);
    }

    public static boolean hasSelection(ItemStack stack) {
        return !stack.isEmpty() && data(stack).contains(RECIPE);
    }

    /** 旧厨帽只绑定配方编号。新厨帽还记录了玩家选择的成品，防止同名配方换菜后误用库存。 */
    public static boolean matchesResult(ItemStack stack, Kitchen.Dish dish) {
        return matchesResult(data(stack).getStringOr(RESULT, ""), dish);
    }

    private static boolean matchesResult(String result, Kitchen.Dish dish) {
        return result.isEmpty() || result.equals(BuiltInRegistries.ITEM.getKey(dish.result().getItem()).toString());
    }

    public static int brewLevel(ItemStack stack) {
        return Math.clamp(data(stack).getIntOr(BREW_LEVEL, 6), 1, 6);
    }

    public static void setBrewLevel(ItemStack stack, int level) {
        if (level < 1 || level > 6) throw new IllegalArgumentException("Invalid brewing level");
        CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.putInt(BREW_LEVEL, level));
    }

    public static boolean bound(ItemStack stack) {
        return !stack.isEmpty() && data(stack).contains(STATION);
    }

    public static BlockPos position(ItemStack stack, Level level) {
        return stack.isEmpty() ? null : position(data(stack), level);
    }

    private static BlockPos position(CompoundTag data, Level level) {
        var tag = data.getCompoundOrEmpty(STATION);
        if (!level.dimension().identifier().toString().equals(tag.getStringOr("dimension", ""))) return null;
        return tag.read("pos", BlockPos.CODEC).orElse(null);
    }

    public static void bind(ItemStack stack, Level level, BlockPos pos) {
        var tag = new CompoundTag();
        tag.putString("dimension", level.dimension().identifier().toString());
        tag.store("pos", BlockPos.CODEC, pos);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.put(STATION, tag));
    }

    public static void select(ItemStack stack, Identifier id) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString(RECIPE, id.toString());
            tag.remove(RESULT);
        });
    }

    public static void select(ItemStack stack, Kitchen.Dish dish) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString(RECIPE, dish.id().toString());
            tag.putString(RESULT, BuiltInRegistries.ITEM.getKey(dish.result().getItem()).toString());
        });
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!player.isShiftKeyDown() || player.isSpectator()) return InteractionResult.PASS;
        if (player instanceof ServerPlayer server) ChefMenu.open(server, hand);
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
        lines.accept(text("chef.hint"));
        var data = data(stack);
        var recipe = recipe(data);
        if (recipe != null) {
            var result = Identifier.tryParse(data.getStringOr(RESULT, ""));
            var item = result == null ? null : BuiltInRegistries.ITEM.getOptional(result).orElse(null);
            if (item != null) lines.accept(text("chef.selected", item.getDefaultInstance().getHoverName()));
            if (item == null || flag.isAdvanced()) lines.accept(Component.literal(recipe.toString()));
        }
        if (data.contains(BREW_LEVEL)) lines.accept(text("chef.quality", brewLevel(stack)));
        var tag = data.getCompoundOrEmpty(STATION);
        tag.read("pos", BlockPos.CODEC).ifPresent(pos -> lines.accept(text("chef.bound", pos.toShortString())));
    }

    public static void clear(ItemStack hat, boolean station) {
        CustomData.update(DataComponents.CUSTOM_DATA, hat, data -> {
            data.remove(station ? STATION : RECIPE);
            if (!station) data.remove(RESULT);
        });
    }
}
