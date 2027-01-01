package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.compat.kaleidoscope.crop.SickleHarvest;
import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskNormalFarm;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

public final class SickleProbe implements DedicatedServerModInitializer {
    private static final TaskNormalFarm FARM = new TaskNormalFarm();
    private static final BlockPos FIELD = new BlockPos(8, 80, 8);
    private static EntityMaid worker;

    @Override
    public void onInitializeServer() {
        for (String step : List.of("start", "check", "follow", "tags", "release")) {
            CommandRegistrationCallback.EVENT.register((dispatcher, ctx, env) -> dispatcher.register(
                    Commands.literal("tlm_sickle_" + step).requires(s -> s.getEntity() == null).executes(source -> {
                        try {
                            var level = source.getSource().getLevel();
                            if (step.equals("start")) start(level);
                            else if (step.equals("check")) verify(level);
                            else if (step.equals("follow")) verifyFollow(level);
                            else tags(level, step.equals("tags"));
                            System.out.println("TLM_PROBE PASS sickle " + step);
                        } catch (Throwable failure) {
                            failure.printStackTrace();
                            System.out.println("TLM_PROBE FAIL " + failure);
                        }
                        return 1;
                    })));
        }
    }

    private static void check(boolean result, String reason) {
        if (!result) throw new AssertionError(reason);
    }

    private static EntityMaid farm(ServerLevel level) {
        var maid = new EntityMaid(level);
        maid.snapTo(8.5, 80, 8.5, 0, 0);
        maid.setTame(true, false);
        maid.setOwnerReference(EntityReference.of(new UUID(0, 28478)));
        maid.setMaidBackpackType(BackpackManager.findBackpack(new ItemStack(InitItems.MAID_BACKPACK_BIG)).orElseThrow());
        maid.setSchedule(MaidSchedule.ALL);
        maid.getSchedulePos().changeHomeMode(maid, true);
        maid.setTask(FARM);
        check(level.addFreshEntity(maid), "no farmer");
        return maid;
    }

    private static ItemStack sickle() {
        var stack = BuiltInRegistries.ITEM.getOptional(Identifier.parse("kaleidoscope_cookery:sickle")).orElseThrow().getDefaultInstance();
        check(SickleHarvest.sickle(stack), "no guarded sickle");
        return stack;
    }

    private static void wheat(ServerLevel level, BlockPos pos, int age) {
        level.setBlockAndUpdate(pos.below(), Blocks.FARMLAND.defaultBlockState().setValue(BlockStateProperties.MOISTURE, 7));
        level.setBlockAndUpdate(pos, ((CropBlock) Blocks.WHEAT).getStateForAge(age));
    }

    private static int wheat(EntityMaid maid) {
        return maid.getMaidInv().copyToList().stream().filter(s -> s.is(Items.WHEAT)).mapToInt(ItemStack::getCount).sum();
    }

    private static void mixed(ServerLevel level) {
        var worker = farm(level);
        worker.setItemInHand(InteractionHand.MAIN_HAND, sickle());
        var ricePos = FIELD.west();
        var teaPos = FIELD.south();
        var vinePos = FIELD.east();
        var wetPos = FIELD.south(2);
        level.setBlockAndUpdate(ricePos.below(), Blocks.FARMLAND.defaultBlockState());
        level.setBlockAndUpdate(ricePos, Blocks.WATER.defaultBlockState());
        var rice = (CropBlock) BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_cookery:rice_crop")).orElseThrow();
        var base = rice.getStateForAge(rice.getMaxAge()).setValue(BlockStateProperties.WATERLOGGED, true);
        level.setBlockAndUpdate(ricePos, base);
        level.setBlockAndUpdate(teaPos.below(), Blocks.DIRT.defaultBlockState());
        var tea = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_cookery:tea_tree")).orElseThrow();
        var age = (IntegerProperty) tea.getStateDefinition().getProperty("age");
        level.setBlockAndUpdate(teaPos, tea.defaultBlockState().setValue(age, age.getPossibleValues().getLast()));
        level.setBlockAndUpdate(wetPos.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(wetPos, level.getBlockState(teaPos).setValue(BlockStateProperties.WATERLOGGED, true));
        var tomato = (CropBlock) BuiltInRegistries.BLOCK.getOptional(Identifier.parse("farmersdelight:tomatoes")).orElseThrow();
        wheat(level, vinePos, 0);
        level.setBlockAndUpdate(vinePos, tomato.getStateForAge(tomato.getMaxAge()));
        wheat(level, FIELD, 7);
        for (var pos : List.of(ricePos, teaPos, vinePos)) {
            check(FARM.canHarvest(worker, pos, level.getBlockState(pos)), "unharvestable " + level.getBlockState(pos));
        }
        FARM.harvest(worker, FIELD, level.getBlockState(FIELD));
        var regrown = level.getBlockState(ricePos);
        var bush = level.getBlockState(teaPos);
        var vine = level.getBlockState(vinePos);
        System.out.println("SICKLE mixed " + regrown + " " + bush + " " + vine + " "
                + worker.getMaidInv().copyToList().stream().filter(s -> !s.isEmpty()).toList());
        check(regrown.is(rice) && rice.getAge(regrown) == 0 && regrown.getValue(BlockStateProperties.WATERLOGGED), "wet rice");
        check(bush.is(tea) && !FARM.canHarvest(worker, teaPos, bush), "tea bush");
        check(FARM.canHarvest(worker, wetPos, level.getBlockState(wetPos)), "wet bush caught in sweep");
        FARM.harvest(worker, wetPos, level.getBlockState(wetPos));
        var picked = level.getBlockState(wetPos);
        check(picked.is(tea) && !FARM.canHarvest(worker, wetPos, picked)
                && picked.getValue(BlockStateProperties.WATERLOGGED), "manual waterlogged tea " + picked);
        check(vine.is(tomato) && tomato.isMaxAge(vine), "tomato caught in sweep");
        FARM.harvest(worker, vinePos, vine);
        check(level.getBlockState(vinePos).is(tomato) && !tomato.isMaxAge(level.getBlockState(vinePos)), "manual tomato");
        check(worker.getMainHandItem().getDamageValue() == 1, "manual tomato used sickle");
        var tomatoItem = BuiltInRegistries.ITEM.getOptional(Identifier.parse("farmersdelight:tomato")).orElseThrow();
        check(worker.getMaidInv().copyToList().stream().anyMatch(s -> s.is(tomatoItem)), "picked tomatoes left behind");
        worker.discard();
    }

    private static void boundary(ServerLevel level) {
        var owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "FarmOwner"));
        var maid = farm(level);
        maid.setOwner(owner);
        maid.getSchedulePos().changeHomeMode(maid, false);
        maid.setItemInHand(InteractionHand.MAIN_HAND, sickle());
        wheat(level, FIELD, 7);
        wheat(level, FIELD.east(), 7);
        owner.snapTo(0.5, 80, 8.5, 0, 0);
        FARM.harvest(maid, FIELD, level.getBlockState(FIELD));
        check(wheat(maid) == 0 && maid.getMainHandItem().getDamageValue() == 0, "stale follow target");
        owner.snapTo(1.5, 80, 8.5, 0, 0);
        FARM.harvest(maid, FIELD, level.getBlockState(FIELD));
        check(wheat(maid) == 1 && level.getBlockState(FIELD.east()).getValue(CropBlock.AGE) == 7, "follow boundary");
        maid.discard();

        // 同一维度的普通工具交互不受女仆采收范围和作物白名单影响。
        var flower = FIELD.south();
        level.setBlockAndUpdate(flower.below(), Blocks.GRASS_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(flower, Blocks.POPPY.defaultBlockState());
        owner.snapTo(8.5, 80, 8.5, 0, 0);
        owner.setItemInHand(InteractionHand.MAIN_HAND, sickle());
        var hit = new BlockHitResult(Vec3.atCenterOf(FIELD), Direction.UP, FIELD, false);
        owner.getMainHandItem().useOn(new UseOnContext(owner, InteractionHand.MAIN_HAND, hit));
        check(level.getBlockState(flower).isAir() && level.getBlockState(FIELD.east()).getValue(CropBlock.AGE) == 0,
                "player sickle affected by maid guard");
        level.getEntitiesOfClass(ItemEntity.class, new AABB(FIELD).inflate(6)).forEach(ItemEntity::discard);
        System.out.println("SICKLE follow boundary and normal player interaction passed");
    }

    private static void start(ServerLevel level) {
        ServerConfig.ACTIVITY_POWER_CHANCE.set(0);
        ServerConfig.ACTIVITY_FAVOR_CHANCE.set(100);
        var a = farm(level);
        ItemsUtil.setStackInSlot(a.getMaidInv(), 0, sickle());
        var oldDrop = new ItemEntity(level, 8.5, 80.2, 8.5, new ItemStack(Items.DIAMOND));
        level.addFreshEntity(oldDrop);
        wheat(level, FIELD, 7);
        wheat(level, FIELD.east(2), 7);
        wheat(level, FIELD.east(3), 7);
        wheat(level, FIELD.west(), 3);
        var flower = FIELD.south();
        level.setBlockAndUpdate(flower.below(), Blocks.GRASS_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(flower, Blocks.POPPY.defaultBlockState());
        var wart = FIELD.north();
        level.setBlockAndUpdate(wart.below(), Blocks.SOUL_SAND.defaultBlockState());
        level.setBlockAndUpdate(wart, Blocks.NETHER_WART.defaultBlockState().setValue(NetherWartBlock.AGE, 3));
        var onion = FIELD.north(2);
        wheat(level, onion, 0);
        var crop = (CropBlock) BuiltInRegistries.BLOCK.getOptional(Identifier.parse("farmersdelight:onions")).orElseThrow();
        level.setBlockAndUpdate(onion, crop.getStateForAge(crop.getMaxAge()));
        FARM.harvest(a, FIELD, level.getBlockState(FIELD));
        System.out.println("SICKLE hand=" + a.getMainHandItem() + " damage=" + a.getMainHandItem().getDamageValue()
                + " bag=" + a.getMaidInv().copyToList().stream().filter(s -> !s.isEmpty()).toList());
        check(SickleHarvest.sickle(a.getMainHandItem()) && a.getMainHandItem().getDamageValue() == 1, "no wear");
        check(wheat(a) == 2 && level.getBlockState(FIELD.east(2)).getValue(CropBlock.AGE) == 0, "5x5");
        check(!crop.isMaxAge(level.getBlockState(onion)), "onion");
        check(level.getBlockState(wart).getValue(NetherWartBlock.AGE) == 0, "wart");
        check(level.getBlockState(flower).is(Blocks.POPPY) && level.getBlockState(FIELD.west()).getValue(CropBlock.AGE) == 3,
                "poppy or seedling");
        check(oldDrop.isAlive(), "old drop");
        oldDrop.discard();
        wheat(level, FIELD, 7);
        FARM.harvest(a, FIELD, level.getBlockState(FIELD));
        check(wheat(a) == 2 && level.getBlockState(FIELD).getValue(CropBlock.AGE) == 7, "cooldown");
        a.discard();

        var b = farm(level);
        var tool = sickle();
        tool.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .get(Identifier.parse("kaleidoscope_cookery:sweep")).orElseThrow(), 2);
        b.setItemInHand(InteractionHand.OFF_HAND, tool);
        b.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));
        wheat(level, FIELD.east(4), 7);
        wheat(level, FIELD.east(5), 7);
        wheat(level, FIELD.west(3), 7);
        b.setHomeTo(FIELD.east(), 4);
        FARM.harvest(b, FIELD, level.getBlockState(FIELD));
        check(tool.getDamageValue() == 4 && wheat(b) == 3 && b.getMainHandItem().is(Items.APPLE), "offhand sweep II");
        check(level.getBlockState(FIELD.west(3)).getValue(CropBlock.AGE) == 7
                && level.getBlockState(FIELD.east(5)).getValue(CropBlock.AGE) == 7, "boundary");
        b.discard();

        var c = farm(level);
        var last = sickle();
        last.setDamageValue(last.getMaxDamage() - 1);
        c.setItemInHand(InteractionHand.MAIN_HAND, last);
        wheat(level, FIELD, 7);
        FARM.harvest(c, FIELD, level.getBlockState(FIELD));
        check(c.getMainHandItem().isEmpty() && wheat(c) == 1, "broken sickle");
        c.discard();

        var hoe = farm(level);
        hoe.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_HOE));
        ItemsUtil.setStackInSlot(hoe.getMaidInv(), 0, sickle());
        wheat(level, FIELD, 7);
        wheat(level, FIELD.west(), 7);
        FARM.harvest(hoe, FIELD, level.getBlockState(FIELD));
        check(hoe.getMainHandItem().is(Items.IRON_HOE) && level.getBlockState(FIELD).isAir()
                && level.getBlockState(FIELD.west()).getValue(CropBlock.AGE) == 7, "preserve hoe mode");
        hoe.discard();
        level.getEntitiesOfClass(ItemEntity.class, new AABB(FIELD).inflate(2)).forEach(ItemEntity::discard);
        mixed(level);
        boundary(level);
        for (var p : BlockPos.betweenClosed(FIELD.offset(-4, 0, -4), FIELD.offset(5, 0, 4))) {
            level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
        }
        for (var p : BlockPos.betweenClosed(FIELD.offset(-2, 0, -2), FIELD.offset(2, 0, 2))) wheat(level, p, 7);
        worker = farm(level);
        ItemsUtil.setStackInSlot(worker.getMaidInv(), 0, sickle());
    }

    private static void verify(ServerLevel level) {
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(FIELD).inflate(6));
        System.out.println("SICKLE auto harvested=" + wheat(worker) + " damage=" + worker.getMainHandItem().getDamageValue()
                + " loose=" + drops.stream().map(ItemEntity::getItem).toList());
        check(wheat(worker) == 25 && worker.getMainHandItem().getDamageValue() == 1 && drops.isEmpty(), "farm schedule");
        check(worker.getFavorability() == 1, "one work reward per sweep in home mode");
        for (var p : BlockPos.betweenClosed(FIELD.offset(-2, 0, -2), FIELD.offset(2, 0, 2)))
            check(level.getBlockState(p).is(Blocks.WHEAT) && level.getBlockState(p).getValue(CropBlock.AGE) < 7, "replant " + p);
        worker.discard();
        var owner = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "FarmOwner2"));
        owner.snapTo(8.5, 80, 6.5, 0, 0);
        for (var p : BlockPos.betweenClosed(FIELD.offset(-2, 0, -2), FIELD.offset(2, 0, 2))) wheat(level, p, 7);
        worker = farm(level);
        worker.setOwner(owner);
        worker.getSchedulePos().changeHomeMode(worker, false);
        worker.setItemInHand(InteractionHand.OFF_HAND, sickle());
        worker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_HOE));
    }

    private static void verifyFollow(ServerLevel level) {
        System.out.println("SICKLE follow harvested=" + wheat(worker) + " swing=" + worker.swingingArm
                + " wear=" + worker.getOffhandItem().getDamageValue() + " hand=" + worker.getMainHandItem());
        check(worker.swingingArm == InteractionHand.OFF_HAND && worker.getOffhandItem().getDamageValue() == 1
                && worker.getMainHandItem().is(Items.IRON_HOE) && wheat(worker) == 25, "offhand follow schedule");
        check(worker.getFavorability() == 1, "one work reward per offhand sweep in follow mode");
        worker.discard();
    }

    private static void tags(ServerLevel level, boolean protectedCrops) {
        var test = farm(level);
        test.setItemInHand(InteractionHand.MAIN_HAND, sickle());
        wheat(level, FIELD, 7);
        var wheat = level.getBlockState(FIELD);
        var teaPos = FIELD.east();
        var tea = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("kaleidoscope_cookery:tea_tree")).orElseThrow();
        var age = (IntegerProperty) tea.getStateDefinition().getProperty("age");
        level.setBlockAndUpdate(teaPos.below(), Blocks.DIRT.defaultBlockState());
        var ripe = tea.defaultBlockState().setValue(age, age.getPossibleValues().getLast());
        level.setBlockAndUpdate(teaPos, ripe);
        var wart = FIELD.west();
        level.setBlockAndUpdate(wart.below(), Blocks.SOUL_SAND.defaultBlockState());
        level.setBlockAndUpdate(wart, Blocks.NETHER_WART.defaultBlockState().setValue(NetherWartBlock.AGE, 3));
        check(FARM.isSeed(new ItemStack(Items.WHEAT_SEEDS)) != protectedCrops, "seed tag");
        check(FARM.canHarvest(test, FIELD, wheat) != protectedCrops, "harvest tag");
        if (protectedCrops) {
            FARM.harvest(test, FIELD, wheat);
            check(level.getBlockState(FIELD) == wheat && test.getMainHandItem().getDamageValue() == 0, "direct exclusion");
        }
        FARM.harvest(test, wart, level.getBlockState(wart));
        check(level.getBlockState(wart).getValue(NetherWartBlock.AGE) == 0 && test.getMainHandItem().getDamageValue() == 1,
                "ordinary sickle sweep");
        check((level.getBlockState(FIELD) == wheat) == protectedCrops && wheat(test) == (protectedCrops ? 0 : 1), "sweep exclusion");
        check((level.getBlockState(teaPos) == ripe) == protectedCrops, "sweep hand-pick");
        if (protectedCrops) {
            FARM.harvest(test, teaPos, ripe);
            check(level.getBlockState(teaPos).is(tea) && !FARM.canHarvest(test, teaPos, level.getBlockState(teaPos))
                    && test.getMainHandItem().getDamageValue() == 1, "hand pick with sickle");
        }
        test.discard();
    }
}
