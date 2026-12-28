package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.IMaidMeal;
import com.github.tartaricacid.touhoulittlemaid.api.task.meal.MaidMealType;
import com.github.tartaricacid.touhoulittlemaid.block.BlockPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityPicnicMat;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidBreathAirTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidHealSelfTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidHomeMealTask;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidWorkMealTask;
import com.github.tartaricacid.touhoulittlemaid.entity.favorability.Type;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MaidMealManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;

import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Server-only fixture: inspect registered meals, then let the server finish the real item uses. */
public final class MealProbe implements ILittleMaid {
    private static final BlockPos MAT = new BlockPos(8, 80, 12);

    public MealProbe() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String name : new String[]{"start", "progress", "finish", "reload"}) {
                dispatcher.register(Commands.literal("tlm_meals_" + name).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    try {
                        if (name.equals("start")) start(level);
                        else if (name.equals("progress")) progress(level);
                        else verify(level, name);
                        System.out.println("TLM_MEALS done=" + name);
                        return 1;
                    } catch (RuntimeException e) {
                        e.printStackTrace();
                        System.out.println("TLM_MEALS failed=" + name + " " + e);
                        return 0;
                    }
                }));
            }
        });
    }

    @Override
    public void addMaidMeal(MaidMealManager manager) {
        manager.addMaidMeal(MaidMealType.HEAL_MEAL, new IMaidMeal() {
            public boolean canMaidEat(EntityMaid maid, ItemStack stack, InteractionHand hand) {
                return stack.is(Items.AMETHYST_SHARD) && stack.has(DataComponents.CONSUMABLE) && hand == OFF_HAND;
            }

            public void onMaidEat(EntityMaid maid, ItemStack stack, InteractionHand hand) {
                maid.startUsingItem(hand);
                maid.heal(1);
            }
        });
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private static ItemStack marker(int i) {
        var stack = new ItemStack(Items.EMERALD, 3);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("reserve-" + i));
        return stack;
    }

    private static EntityMaid maid(ServerLevel level, int i) {
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 4200 + i));
        maid.setPos(i == 3 ? 5.5 : i == 4 ? 7.5 : i + .5, 80, i == 3 || i == 4 ? 7.5 : 3.5);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        maid.setHealth(8);
        maid.setFavorability(0);
        maid.setItemInHand(MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        maid.setItemInHand(OFF_HAND, marker(i));
        check(level.addFreshEntity(maid), "spawn " + i);
        return maid;
    }

    private static void boundaries(ServerLevel level, boolean home, Item item, int roll) {
        var type = home ? Type.HOME_MEAL : Type.WORK_MEAL;
        var meal = MaidMealManager.getMaidMeals(home ? MaidMealType.HOME_MEAL : MaidMealType.WORK_MEAL).getFirst();
        var maid = new EntityMaid(level);
        maid.setPos(1.5, 80, 1.5);
        maid.setFavorability(0);
        maid.setItemInHand(MAIN_HAND, new ItemStack(item));
        var stack = maid.getMainHandItem();
        var food = stack.get(DataComponents.FOOD);
        check(meal.canMaidEat(maid, stack, MAIN_HAND), "default rejected " + item);
        // Select a real RNG draw at the Forge threshold, not a replacement for nextInt.
        var rng = maid.getRandom();
        int bound = home ? 15 : 100;
        int seed = 0;
        do {
            check(seed < 10000, "seed");
            rng.setSeed(++seed);
        } while (rng.nextInt(bound) != roll);
        int next = rng.nextInt();
        rng.setSeed(seed);
        meal.onMaidEat(maid, stack, MAIN_HAND);
        check(rng.nextInt() == next && maid.isUsingItem(), "unexpected RNG draws " + item + " " + type.getTypeName());
        var manager = maid.getFavorabilityManager();
        int points = maid.getFavorability();
        manager.apply(type, 10);
        for (int i = 1; i < type.getCooldown(); i++) manager.tick();
        check(maid.getFavorability() == points && !manager.canAdd(type.getTypeName()), "early cooldown");
        manager.tick();
        check(manager.canAdd(type.getTypeName()), "late cooldown");
        System.out.println("TLM_MEAL kind=" + type.getTypeName() + " item=" + item + " nutrition=" + food.nutrition()
                + " saturation=" + food.saturation() + " roll=" + roll + " points=" + points + " cooldown=" + type.getCooldown());
    }

    private static void pack(EntityMaid maid, ItemStack stack) {
        check(ItemsUtil.insertItemStacked(maid.getAvailableBackpackInv(), stack, false, null).isEmpty(), "insert " + stack);
    }

    private static void start(ServerLevel level) {
        for (var item : new Item[]{Items.COOKED_BEEF, Items.BREAD}) {
            for (int roll : new int[]{0, 10, 11, 20, 21, 99}) boundaries(level, false, item, roll);
            for (int roll : new int[]{0, 5, 6, 10, 11, 14}) boundaries(level, true, item, roll);
        }
        var inert = new ItemStack(Items.BREAD);
        inert.remove(DataComponents.CONSUMABLE);
        var instant = new ItemStack(Items.BREAD);
        instant.set(DataComponents.CONSUMABLE, Consumables.defaultFood().consumeSeconds(0).build());
        for (var type : new MaidMealType[]{MaidMealType.HEAL_MEAL, MaidMealType.WORK_MEAL, MaidMealType.HOME_MEAL}) {
            var meal = MaidMealManager.getMaidMeals(type).getFirst();
            var test = new EntityMaid(level);
            check(!meal.canMaidEat(test, new ItemStack(Items.ROTTEN_FLESH), MAIN_HAND), "blocklist");
            System.out.println("TLM_INERT type=" + type + " allowed=" + meal.canMaidEat(test, inert, MAIN_HAND)
                    + " instant=" + meal.canMaidEat(test, instant, MAIN_HAND));
        }
        long now = level.getGameTime();
        System.out.println("TLM_PROBE meal start time=" + now);
        for (int i = 1; i <= 9; i++) {
            var maid = maid(level, i);
            switch (i) {
                case 1 -> {
                    pack(maid, new ItemStack(Items.HONEY_BOTTLE, 2));
                    check(new MaidWorkMealTask().tryStart(level, maid, now), "work");
                }
                case 2 -> {
                    var block = (BlockPicnicMat) InitBlocks.PICNIC_MAT;
                    level.setBlockAndUpdate(MAT, block.defaultBlockState());
                    var mat = (BlockEntityPicnicMat) level.getBlockEntity(MAT);
                    mat.setCenterPos(MAT);
                    check(ItemsUtil.insertItemStacked(mat.getHandler(), new ItemStack(Items.COOKED_BEEF, 2), false, null).isEmpty(), "mat");
                    // The water-breathing test enclosure blocks the line from the spawn to every corner.
                    block.startMaidSit(maid, level.getBlockState(MAT), level, MAT);
                    check(!maid.isPassenger() && mat.getStorageItem(0).getCount() == 2, "ate through the wall");
                    maid.setPos(MAT.getX() + 0.5, MAT.getY(), MAT.getZ() - 1.5);
                    block.startMaidSit(maid, level.getBlockState(MAT), level, MAT);
                    check(maid.isPassenger() && new MaidHomeMealTask().tryStart(level, maid, now), "picnic");
                    maid.stopRiding();
                }
                case 3, 4, 8 -> {
                    ItemStack food = new ItemStack(Items.COOKED_BEEF);
                    if (i == 4) food.set(DataComponents.CONSUMABLE, Consumables.defaultFood().onConsume(
                            new ApplyStatusEffectsConsumeEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 1200))).build());
                    else food = PotionContents.createItemStack(Items.POTION, Potions.WATER_BREATHING);
                    if (i == 8) food.remove(DataComponents.CONSUMABLE);
                    pack(maid, food);
                    maid.setAirSupply(100);
                    check(!new MaidBreathAirTask().tryStart(level, maid, now), "air boundary");
                    maid.setAirSupply(99);
                    check(new MaidBreathAirTask().tryStart(level, maid, now), "air task");
                    check(i == 8 || maid.getSwimManager().isEatBreatheItem(), "air meal");
                }
                case 5, 6, 7, 9 -> {
                    if (i == 5) pack(maid, new ItemStack(Items.MUSHROOM_STEW));
                    if (i == 6) {
                        var special = new ItemStack(Items.AMETHYST_SHARD);
                        special.set(DataComponents.CONSUMABLE, Consumables.defaultFood().build());
                        pack(maid, special);
                        pack(maid, new ItemStack(Items.BREAD));
                    }
                    if (i == 7) pack(maid, inert);
                    if (i == 9) pack(maid, instant);
                    check(new MaidHealSelfTask().tryStart(level, maid, now), "heal");
                }
            }
            if (i < 7 || maid.isUsingItem()) {
                check(maid.isUsingItem() && maid.getUsedItemHand() == OFF_HAND && maid.getHideInv().getAmountAsInt(0) == 3, "swap " + i);
            }
            System.out.println("TLM_USING id=" + i + " item=" + maid.getUseItem().getItem() + " health=" + maid.getHealth()
                    + " points=" + maid.getFavorability() + " duration=" + maid.getUseItemRemainingTicks());
        }
    }

    private static void progress(ServerLevel level) {
        var maid = (EntityMaid) level.getEntity(new UUID(0, 4201));
        check(maid != null, "missing honey drinker");
        int elapsed = maid.tickCount;
        int remaining = maid.getUseItemRemainingTicks();
        check(elapsed >= 0 && elapsed <= 40 && remaining == 40 - elapsed, "honey progress " + elapsed + "/" + remaining);
        if (elapsed < 40) {
            check(maid.isUsingItem() && maid.getOffhandItem().is(Items.HONEY_BOTTLE)
                    && maid.getHideInv().getAmountAsInt(0) == 3, "premature finish " + elapsed);
        } else {
            check(!maid.isUsingItem() && ItemStack.matches(maid.getOffhandItem(), marker(1))
                    && maid.getHideInv().getAmountAsInt(0) == 0, "offhand not restored at 40");
        }
        System.out.println("TLM_PROBE honey elapsed=" + elapsed + " remaining=" + remaining + " time=" + level.getGameTime());
    }

    private static void verify(ServerLevel level, String stage) {
        var mat = (BlockEntityPicnicMat) level.getBlockEntity(MAT);
        check(ItemStack.matches(mat.getStorageItem(0), new ItemStack(Items.COOKED_BEEF)), "one serving left");
        for (int i = 1; i <= 9; i++) {
            var maid = (EntityMaid) level.getEntity(new UUID(0, 4200 + i));
            check(maid.getMainHandItem().is(Items.IRON_SWORD), "main hand " + i);
            if (i <= 2) check(!maid.getFavorabilityManager().canAdd((i == 1 ? Type.WORK_MEAL : Type.HOME_MEAL).getTypeName()), "cooldown " + i);
            check(maid.hasEffect(MobEffects.WATER_BREATHING) == (i == 3 || i == 4), "effect " + i);
            if (i == 3 || i == 4) check(maid.isUnderWater(), "submerged " + i);
            if (i == 1 || maid.isUsingItem()) {
                System.out.println("TLM_PROBE meal " + stage + " id=" + i + " time=" + level.getGameTime()
                        + " ticks=" + maid.tickCount + " remain=" + maid.getUseItemRemainingTicks());
            }
            var inv = maid.getAvailableBackpackInv();
            var items = new java.util.TreeMap<String, Integer>();
            for (int slot = 0; slot < inv.size(); slot++) {
                if (inv.getAmountAsInt(slot) > 0) items.merge(inv.getResource(slot).getItem().toString(), inv.getAmountAsInt(slot), Integer::sum);
            }
            System.out.println("TLM_ATE stage=" + stage + " id=" + i + " health=" + maid.getHealth() + " points=" + maid.getFavorability()
                    + " restored=" + ItemStack.matches(maid.getOffhandItem(), marker(i)) + " off=" + maid.getOffhandItem().getItem()
                    + " hidden=" + maid.getHideInv().getAmountAsInt(0) + " busy=" + (maid.isUsingItem() || maid.getSwimManager().isEatBreatheItem())
                    + " stock=" + items.toString().replace(" ", ""));
        }
    }
}
