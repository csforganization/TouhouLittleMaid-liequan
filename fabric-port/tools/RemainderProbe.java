package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

import java.util.TreeMap;
import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Use real server ticks, including vanilla finishUsingItem and the maid hand swap. */
public final class RemainderProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String stage : new String[]{"start", "finish", "restart"}) {
                dispatcher.register(Commands.literal("tlm_container_" + stage).requires(s -> s.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    for (int i = 1; i <= 10; i++) {
                        try {
                            if (stage.equals("start")) begin(level, i);
                            else inspect(level, i, stage);
                        } catch (RuntimeException | LinkageError error) {
                            error.printStackTrace();
                            System.out.println("TLM_CONTAINERS failed " + stage + " " + i + " " + error);
                            return 0;
                        }
                    }
                    for (var entity : level.getAllEntities()) {
                        if (entity instanceof ItemEntity drop) {
                            System.out.println("TLM_DROP " + stage + " " + drop.getItem().getItem() + " " + drop.getItem().getCount());
                        }
                    }
                    System.out.println("TLM_CONTAINERS " + stage);
                    return 1;
                }));
            }
        });
    }

    private static void begin(ServerLevel level, int i) {
        var maid = new EntityMaid(level);
        maid.setUUID(new UUID(0, 5100 + i));
        maid.setPos(i + .5, 80, 8.5);
        maid.setNoAi(true);
        maid.setPersistenceRequired();
        maid.setItemInHand(MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        maid.memoryHandItemStack(new ItemStack(Items.EMERALD, 3));
        var food = switch (i) {
            case 2, 8 -> new ItemStack(Items.BREAD, 2);
            case 3 -> new ItemStack(Items.HONEY_BOTTLE, 2);
            case 4 -> new ItemStack(Items.MUSHROOM_STEW);
            case 5, 6 -> PotionContents.createItemStack(Items.POTION, Potions.WATER_BREATHING);
            case 7 -> new ItemStack(Items.APPLE);
            case 9 -> new ItemStack(Items.COOKED_BEEF);
            case 10 -> new ItemStack(Items.MILK_BUCKET);
            default -> new ItemStack(Items.BREAD);
        };
        if (i == 6) {
            food.set(DataComponents.MAX_STACK_SIZE, 16);
            food.setCount(2);
        }
        if (i == 10) {
            food.remove(DataComponents.USE_REMAINDER);
            food.set(DataComponents.FOOD, new ItemStack(Items.BREAD).get(DataComponents.FOOD));
        }
        if (i == 9) {
            var inv = maid.getAvailableBackpackInv();
            for (int slot = 0; slot < inv.size(); slot++) {
                if (!ItemsUtil.insertItemStacked(inv, new ItemStack(Items.STONE, 64), false, null).isEmpty()) {
                    throw new IllegalStateException("Cannot fill backpack");
                }
            }
        }
        maid.setItemInHand(OFF_HAND, food);
        if (!level.addFreshEntity(maid)) throw new IllegalStateException("spawn " + i);
        maid.startUsingItem(OFF_HAND);
        if (!maid.isUsingItem()) throw new IllegalStateException("start " + i);
        if (i == 8) maid.stopUsingItem();
        System.out.println("TLM_BEGIN " + i + " " + food.getItem() + " " + food.getCount() + " native="
                + food.has(DataComponents.USE_REMAINDER) + " craft=" + (food.getItem().getCraftingRemainder() != null));
    }

    private static void inspect(ServerLevel level, int i, String stage) {
        var maid = (EntityMaid) level.getEntity(new UUID(0, 5100 + i));
        var inv = maid.getAvailableBackpackInv();
        var stock = new TreeMap<String, Integer>();
        for (int slot = 0; slot < inv.size(); slot++) {
            int n = inv.getAmountAsInt(slot);
            if (n > 0) stock.merge(inv.getResource(slot).getItem().toString(), n, Integer::sum);
        }
        if (maid.isUsingItem() || !maid.getMainHandItem().is(Items.IRON_SWORD)) {
            throw new IllegalStateException("hand " + i + " active=" + maid.isUsingItem()
                    + " ticks=" + maid.tickCount + " main=" + maid.getMainHandItem() + " off=" + maid.getOffhandItem());
        }
        var off = maid.getOffhandItem();
        System.out.println("TLM_STOCK " + stage + " " + i + " " + off.getItem() + " " + off.getCount() + " "
                + maid.getHideInv().getAmountAsInt(0) + " " + stock.toString().replace(" ", ""));
    }
}
