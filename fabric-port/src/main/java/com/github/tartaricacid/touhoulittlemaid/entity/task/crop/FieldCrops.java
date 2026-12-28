package com.github.tartaricacid.touhoulittlemaid.entity.task.crop;

import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.WorkInventory;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.WorkHand;
import com.github.tartaricacid.touhoulittlemaid.util.MaidInteraction;
import com.github.tartaricacid.touhoulittlemaid.util.TaskEquipUtil;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.function.Predicate;

/** 普通作物使用 CropBlock 和种子标签。特种植株由联动或数据包指定采摘方式。 */
public final class FieldCrops {
    private static final Identifier VINE = Identifier.parse("kaleidoscope_tavern:grapevine");
    private static final Identifier TRELLIS = Identifier.parse("kaleidoscope_tavern:trellis");
    private static final Identifier TEA = Identifier.parse("kaleidoscope_cookery:tea_tree");
    private static final Identifier LEMONGRASS = Identifier.parse("ubesdelight:lemongrass_stalk_crop");
    private static final Identifier CANTALOUPE = Identifier.parse("kaleidoscope_orchard:cantaloupe");
    private static final Identifier CANTALOUPE_SLICE = Identifier.parse("kaleidoscope_orchard:cantaloupe_slice");
    private static final Identifier ATTACHED = Identifier.parse("kaleidoscope_orchard:attached_cantaloupe_stem");
    private static final Identifier PINEAPPLE = Identifier.parse("kaleidoscope_orchard:pineapple_plant");
    private static final TagKey<Block> GRAPE_SOIL = grapeSoil("grape");
    private static final TagKey<Block> GOLD_SOIL = grapeSoil("gold_grape");
    private static final TagKey<Block> ICE_SOIL = grapeSoil("ice_grape");
    private static final TagKey<Block> MUSHROOM_SOIL = TagKey.create(Registries.BLOCK, Identifier.parse("farmersdelight:grows_mushroom_colonies"));
    private static final TagKey<Item> MUSHROOM_COLONIES = TagKey.create(Registries.ITEM, Identifier.parse("farmersdelight:mushroom_colonies"));
    private static final TagKey<Item> KNIVES = TagKey.create(Registries.ITEM, Identifier.parse("farmersdelight:tools/knives"));
    private static final TagKey<Block> MINT_SOIL = TagKey.create(Registries.BLOCK, Identifier.parse("kaleidoscope_end:end_stone_growable"));
    private static final Set<String> ORCHARD = Set.of("apple_leaves", "orange_leaves", "kiwi_leaves", "lemon_leaves",
            "pear_leaves", "peach_leaves", "mango_leaves", "cherry_leaves", "bayberry_leaves", "fig_leaves",
            "hawberry_leaves", "lychee_leaves", "mangosteen_leaves", "persimmon_leaves", "durian_fruit");

    private FieldCrops() {}

    private static Identifier id(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock());
    }

    public static boolean isVine(ItemStack seed) {
        return !seed.isEmpty() && VINE.equals(BuiltInRegistries.ITEM.getKey(seed.getItem()));
    }

    public static boolean possibleSeed(Item item) {
        return item instanceof BlockItem || SpecialCropManager.getItemSeedHandlers().containsKey(item)
                || VINE.equals(BuiltInRegistries.ITEM.getKey(item));
    }

    public static boolean mushroom(ItemStack seed) {
        return seed.is(Items.RED_MUSHROOM) || seed.is(Items.BROWN_MUSHROOM) || seed.is(MUSHROOM_COLONIES);
    }

    public static boolean extraSeed(ItemStack seed) {
        if (isVine(seed)) return true;
        if (!(seed.getItem() instanceof BlockItem item)) return false;
        if (mushroom(seed)) return true;
        var key = BuiltInRegistries.BLOCK.getKey(item.getBlock());
        return switch (key.toString()) {
            case "kaleidoscope_grilling:canola_crop", "kaleidoscope_grilling:houttuynia_crop",
                    "kaleidoscope_grilling:onion_crop", "kaleidoscope_grilling:sweet_potato_crop",
                    "kaleidoscope_orchard:cantaloupe_stem", "kaleidoscope_orchard:strawberry_plant",
                    "kaleidoscope_orchard:pineapple_plant", "kaleidoscope_orchard:blueberry_bush",
                    "kaleidoscope_orchard:cranberry_bush", "newyearsdelight:mikan_bush", "kaleidoscope_end:ender_mint",
                    "farmersdelight:onions", "ubesdelight:garlic_crop", "ubesdelight:ube_crop",
                    "ubesdelight:ginger_crop", "ubesdelight:lemongrass_stalk_crop" -> true;
            default -> false;
        };
    }

    // 未显式声明的普通作物只补种在耕地上。声明过的特殊土壤交给方块自身的存活判定。
    public static boolean inferredSeed(ItemStack seed) {
        return seed.getItem() instanceof BlockItem bi && bi.getBlock() instanceof CropBlock
                && !seed.is(TagItem.MAID_PLANTABLE_SEEDS) && !extraSeed(seed);
    }

    private static TagKey<Block> grapeSoil(String variety) {
        return TagKey.create(Registries.BLOCK, Identifier.parse("kaleidoscope_tavern:can_grow_" + variety));
    }

    public static boolean trellisSoil(BlockState base) {
        return base.is(BlockTags.SUPPORTS_VEGETATION) || base.is(GRAPE_SOIL) || base.is(GOLD_SOIL) || base.is(ICE_SOIL);
    }

    public static boolean emptyTrellis(BlockState state) {
        if (!TRELLIS.equals(id(state))) return false;
        var type = state.getBlock().getStateDefinition().getProperty("type");
        return type != null && state.getValue(type).toString().equalsIgnoreCase("single");
    }

    public static boolean isGrape(BlockState state) {
        var key = id(state);
        return key.getNamespace().equals("kaleidoscope_tavern") && switch (key.getPath()) {
            case "grape_crop", "gold_grape_crop", "ice_grape_crop" -> true;
            default -> false;
        };
    }

    public static boolean isTea(BlockState state) {
        return TEA.equals(id(state));
    }

    public static boolean handPick(BlockState state) {
        if (state.is(TagBlock.MAID_HAND_PICK_CROPS)) return true;
        var key = id(state);
        return switch (key.getNamespace()) {
            case "farmersdelight" -> key.getPath().equals("tomatoes") || key.getPath().equals("tomatoes_on_rope");
            case "kaleidoscope_cookery" -> key.getPath().equals("chili_crop");
            default -> false;
        };
    }

    private static boolean bush(Identifier key) {
        return key.getNamespace().equals("kaleidoscope_orchard")
                && (key.getPath().equals("blueberry_bush") || key.getPath().equals("cranberry_bush"))
                || key.getNamespace().equals("newyearsdelight") && key.getPath().equals("mikan_bush");
    }

    public static boolean orchardSeed(ItemStack seed) {
        return seed.getItem() instanceof BlockItem bi && bush(BuiltInRegistries.BLOCK.getKey(bi.getBlock()));
    }

    /** 一次搜索只算一次，可安全排除完全没有种植条件的区段。外部自定义种子保留原判定。 */
    public enum Soil {
        FARM, WART, PADDY, TEA_TREE, MINT, TRELLIS_BLOCK, PINEAPPLE_PLANT, HOUTTUYNIA, CUSTOM, VEGETATION, MUSHROOM;

        // 只按实际继承的两条原版存活规则预筛。覆写任一方法的未知作物逐点复核。
        // 每个方块类只分类一次，不缓存标签内容、光照或某块田地的状态。
        private static final ClassValue<Soil> DEFAULTS = new ClassValue<>() {
            @Override
            protected Soil computeValue(Class<?> type) {
                if (!VegetationBlock.class.isAssignableFrom(type)) return CUSTOM;
                var base = CropBlock.class.isAssignableFrom(type) ? CropBlock.class : VegetationBlock.class;
                try {
                    base.getDeclaredMethod("mayPlaceOn", BlockState.class, BlockGetter.class, BlockPos.class);
                    base.getDeclaredMethod("canSurvive", BlockState.class, LevelReader.class, BlockPos.class);
                    for (Class<?> parent = type; parent != base; parent = parent.getSuperclass()) {
                        for (var method : parent.getDeclaredMethods()) {
                            if (method.getName().equals("mayPlaceOn") || method.getName().equals("canSurvive")) return CUSTOM;
                        }
                    }
                    return base == CropBlock.class ? FARM : VEGETATION;
                } catch (ReflectiveOperationException | SecurityException | LinkageError ignored) {
                    return CUSTOM;
                }
            }
        };

        public static Soil of(ItemStack seed) {
            var item = seed.getItem();
            var special = SpecialCropManager.getItemSeedHandlers().get(item);
            if (special instanceof NetherWartCropHandler) return WART;
            if (special instanceof com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.crop.RiceCropHandler) return PADDY;
            if (special != null || !(item instanceof BlockItem bi)) return CUSTOM;
            if (isVine(seed)) return TRELLIS_BLOCK;
            if (mushroom(seed)) return MUSHROOM;
            if (inferredSeed(seed) || orchardSeed(seed)) return FARM;
            var key = BuiltInRegistries.BLOCK.getKey(bi.getBlock());
            return switch (key.toString()) {
                case "kaleidoscope_cookery:tea_tree" -> TEA_TREE;
                case "kaleidoscope_end:ender_mint" -> MINT;
                case "kaleidoscope_orchard:pineapple_plant" -> PINEAPPLE_PLANT;
                case "kaleidoscope_grilling:houttuynia_crop" -> HOUTTUYNIA;
                case "minecraft:wheat", "minecraft:carrots", "minecraft:potatoes", "minecraft:beetroots",
                        "minecraft:melon_stem", "minecraft:pumpkin_stem", "minecraft:torchflower_crop",
                        "minecraft:pitcher_crop", "ubesdelight:lemongrass_stalk_crop" -> FARM;
                // 不能按整个模组猜土壤。后续版本可能新增沙地、水边或其他特殊种类。
                default -> DEFAULTS.get(bi.getBlock().getClass());
            };
        }

        public boolean accepts(BlockState state) {
            return switch (this) {
                case FARM -> state.is(BlockTags.SUPPORTS_CROPS) || state.getBlock() instanceof FarmlandBlock;
                case VEGETATION -> state.is(BlockTags.SUPPORTS_VEGETATION);
                // 能在暗处存活不代表这里是菇田。仅认农夫乐事声明的菌落生长基底，随数据包重载。
                case MUSHROOM -> state.is(MUSHROOM_SOIL) && !state.is(TagBlock.MAID_FARM_EXCLUDED);
                case WART -> state.is(Blocks.SOUL_SAND);
                case PADDY -> state.is(Blocks.WATER);
                case TEA_TREE -> state.is(BlockTags.DIRT) || state.is(BlockTags.GRASS_BLOCKS);
                case MINT -> state.is(MINT_SOIL);
                case TRELLIS_BLOCK -> TRELLIS.equals(id(state));
                case PINEAPPLE_PLANT -> state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(Blocks.FARMLAND);
                case HOUTTUYNIA -> state.is(Blocks.SOUL_SAND) || state.getBlock() instanceof FarmlandBlock;
                case CUSTOM -> true;
            };
        }
    }

    public static boolean specialHarvest(BlockState state) {
        if (state.is(TagBlock.MAID_HAND_PICK_CROPS)) return true;
        var key = id(state);
        return switch (key.getNamespace()) {
            case "kaleidoscope_tavern" -> isGrape(state);
            case "kaleidoscope_cookery" -> isTea(state);
            case "kaleidoscope_orchard" -> ORCHARD.contains(key.getPath()) || bush(key) || key.equals(PINEAPPLE) || key.equals(CANTALOUPE);
            case "newyearsdelight" -> bush(key);
            case "kaleidoscope_end" -> key.getPath().equals("dream_berry_head") || key.getPath().equals("dream_berry_plant");
            case "farmersdelight" -> colony(key);
            default -> false;
        };
    }

    public static boolean colony(BlockState state) {
        return colony(id(state));
    }

    private static boolean colony(Identifier key) {
        return key.getNamespace().equals("farmersdelight") && (key.getPath().equals("brown_mushroom_colony")
                || key.getPath().equals("red_mushroom_colony"));
    }

    private static boolean cutter(ItemStack stack) {
        return stack.is(Items.SHEARS) || stack.is(ConventionalItemTags.SHEAR_TOOLS) || stack.is(KNIVES);
    }

    public static @Nullable Predicate<ItemStack> harvestTool(BlockState state) {
        if (state.is(TagBlock.MAID_HAND_PICK_CROPS)) return null;
        if (isGrape(state)) return stack -> stack.is(Items.SHEARS);
        if (isCantaloupe(state)) return stack -> stack.is(ItemTags.AXES);
        return colony(state) ? FieldCrops::cutter : null;
    }

    public static boolean offhandCutter(EntityMaid maid, BlockState state) {
        if (state.is(TagBlock.MAID_HAND_PICK_CROPS)) return false;
        if (colony(state)) return !cutter(maid.getMainHandItem()) && cutter(maid.getOffhandItem());
        return isGrape(state) && !maid.getMainHandItem().is(Items.SHEARS) && maid.getOffhandItem().is(Items.SHEARS);
    }

    public static boolean melonSlice(ItemStack stack) {
        return stack.is(Items.MELON_SLICE) || CANTALOUPE_SLICE.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static boolean isCantaloupe(BlockState state) {
        return CANTALOUPE.equals(id(state));
    }

    public static boolean cantaloupe(EntityMaid maid, BlockPos pos, BlockState state) {
        if (!CANTALOUPE.equals(id(state))) return false;
        for (var d : Direction.Plane.HORIZONTAL) {
            var stemPos = pos.relative(d);
            if (!maid.level().isLoaded(stemPos)) continue;
            var stem = maid.level().getBlockState(stemPos);
            if (ATTACHED.equals(id(stem)) && stem.getValueOrElse(BlockStateProperties.HORIZONTAL_FACING, d) == d.getOpposite()) return true;
        }
        return false;
    }

    public static boolean ready(EntityMaid maid, BlockPos pos, BlockState state) {
        if (state.is(TagBlock.MAID_HAND_PICK_CROPS) && state.getBlock() instanceof CropBlock crop) return crop.isMaxAge(state);
        var key = id(state);
        if (CANTALOUPE.equals(key)) return cantaloupe(maid, pos, state);
        if (state.hasProperty(BlockStateProperties.BERRIES)) return state.getValue(BlockStateProperties.BERRIES);
        return mature(state) && (!colony(key) || !WorkInventory.peek(maid, maid.getAvailableInv(true), FieldCrops::cutter).isEmpty());
    }

    public static boolean mature(BlockState state) {
        return state.getBlock().getStateDefinition().getProperty("age") instanceof IntegerProperty age
                && state.getValue(age).equals(age.getPossibleValues().getLast());
    }

    public static boolean skipBase(BlockState state) {
        return LEMONGRASS.equals(id(state));
    }

    public static boolean harvest(EntityMaid maid, BlockPos pos, BlockState state) {
        if (state.is(TagBlock.MAID_HAND_PICK_CROPS)) {
            pick(maid, pos);
            return true;
        }
        var key = id(state);
        if (isGrape(state)) {
            // 酒馆只认原版剪刀。没有时保持旧的采收方式，不消耗其他工具。
            if (!cut(maid, pos, state, stack -> stack.is(Items.SHEARS))) {
                TaskEquipUtil.harvestBlock(maid, pos, state, null, true);
            }
            return true;
        }
        if (CANTALOUPE.equals(key) || PINEAPPLE.equals(key)) {
            if (ready(maid, pos, state)) {
                TaskEquipUtil.harvestBlock(maid, pos, state, CANTALOUPE.equals(key)
                        ? stack -> stack.is(ItemTags.AXES) : null, true);
            }
            return true;
        }
        if (colony(key)) {
            cut(maid, pos, state, FieldCrops::cutter);
            return true;
        }
        if (!handPick(state) && !specialHarvest(state)) return false;
        pick(maid, pos);
        return true;
    }

    /** 刀剪的耐久和采收结果由联动方块处理。借出的工具先归还，随后拾取本次掉落。 */
    private static boolean cut(EntityMaid maid, BlockPos pos, BlockState state, Predicate<ItemStack> accepts) {
        var slot = offhandCutter(maid, state) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        var equipped = maid.getItemInHand(slot);
        if (accepts.test(equipped)) {
            MaidInteraction.collectDrops(maid, new AABB(pos).inflate(1.5), () -> {
                var rest = MaidInteraction.use(maid, pos, equipped, false);
                if (rest != equipped) maid.setItemInHand(slot, rest);
                return ItemStack.EMPTY;
            });
            return true;
        }
        var tool = WorkInventory.extract(maid, maid.getAvailableBackpackInv(), accepts, 1, null);
        if (tool.isEmpty()) return false;
        MaidInteraction.collectDrops(maid, new AABB(pos).inflate(1.5), () -> {
            var rest = tool;
            try (var hand = WorkHand.hold(maid, tool)) {
                rest = MaidInteraction.use(maid, pos, tool, false);
                if (maid.level().getBlockState(pos) != state) hand.swing();
            } finally {
                if (!rest.isEmpty()) WorkInventory.give(maid, rest);
            }
            return ItemStack.EMPTY;
        });
        return true;
    }

    private static void pick(EntityMaid maid, BlockPos pos) {
        try (var hand = WorkHand.hold(maid, ItemStack.EMPTY)) {
            var before = maid.level().getBlockState(pos);
            MaidInteraction.collectDrops(maid, new AABB(pos).inflate(1.5),
                    () -> MaidInteraction.use(maid, pos, ItemStack.EMPTY, false));
            if (maid.level().getBlockState(pos) != before) hand.swing();
        }
    }
}
