package com.github.tartaricacid.touhoulittlemaid.entity.task.cooking;

import cn.sh1rocu.touhoulittlemaid.util.transfer.ItemUtil;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCooking;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.TaskConfigContainer;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChefHat;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Entry;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage.Need;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefCatalogPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.ChefChoicePackage;
import com.github.tartaricacid.touhoulittlemaid.util.ItemsUtil;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import java.util.*;

import static com.github.tartaricacid.touhoulittlemaid.admin.MaidPanel.text;
import static com.github.tartaricacid.touhoulittlemaid.network.message.ChefChoicePackage.*;

/** 手持厨帽查看玩家背包，工作页查看女仆实际库存。选择操作只能作用于打开时的那顶帽子。 */
public final class ChefMenu {
    public static final int BUTTON = 72;
    private static final int PART_SIZE = ChefCatalogPackage.PART_SIZE;
    private static final Map<ServerPlayer, Page> PAGES = new WeakHashMap<>();

    private record Page(UUID token, long expires, InteractionHand hand, UUID maid, int slot, ItemStack original,
                        ItemStack held, Object revision, List<Identifier> recipes) {}

    private ChefMenu() {}

    public static void open(ServerPlayer player, InteractionHand hand) {
        if (player.getItemInHand(hand).is(InitItems.SCARLET_CHEF_HAT)) show(player, hand, null, 0);
    }

    public static boolean open(ServerPlayer player, AbstractMaidContainer menu) {
        if (!(menu instanceof TaskConfigContainer) || menu.getMaid() == null || !menu.getCarried().isEmpty()
                || !menu.isValidFor(player, menu.getMaid().getId()) || !(menu.getMaid().getTask() instanceof TaskCooking)) return false;
        player.closeContainer();
        show(player, null, menu.getMaid(), 0);
        return true;
    }

    private static void show(ServerPlayer player, InteractionHand hand, EntityMaid maid, int index) {
        show(player, hand, maid, index, Optional.empty());
    }

    private static void show(ServerPlayer player, InteractionHand hand, EntityMaid maid, int index, Optional<UUID> refreshOf) {
        if (!ServerPlayNetworking.canSend(player, ChefCatalogPackage.TYPE)) return;
        var book = Cookbook.get(player.level());
        int slot = -1;
        int hats = 0;
        int number = -1;
        ItemStack hat;
        List<ItemStack> inventory;
        String status = "";
        if (maid == null) {
            hat = player.getItemInHand(hand);
            inventory = player.getInventory().getNonEquipmentItems().stream().filter(s -> !s.isEmpty()).toList();
        } else {
            var equipped = CookingWork.hats(maid);
            hats = equipped.size();
            number = hats == 0 ? 0 : Math.floorMod(index, hats) + 1;
            if (number > 0) slot = new ArrayList<>(equipped.keySet()).get(number - 1);
            hat = equipped.getOrDefault(slot, ItemStack.EMPTY);
            var work = maid.getTaskManager().cooking();
            inventory = work.available(maid, slot);
            status = maid.getScheduleDetail() == net.minecraft.world.entity.schedule.Activity.WORK ? work.status(slot) : "paused";
        }

        var choice = ItemChefHat.selection(hat, player.level());
        int selectedIndex = choice.hasSelection() ? -2 : -1;
        var pos = choice.position();
        var station = pos == null || !player.level().isLoaded(pos) ? null : Kitchen.Kind.at(player.level(), pos);
        int kind = station == null ? (choice.bound() ? -2 : -1) : station.ordinal();
        var block = station == null ? null : player.level().getBlockEntity(pos);
        boolean fuel = (station == Kitchen.Kind.SMOKER || station == Kitchen.Kind.FURNACE) && HearthKitchen.needsFuel(block);
        boolean allowTap = station != Kitchen.Kind.SOUP || maid == null || maid.getTaskManager().cooking().canUseTap(maid, pos);
        var view = maid == null ? null : maid.getTaskManager().cooking().supplyView(maid);
        var catalog = new ChefCatalog(book, inventory);
        var tank = maid == null ? null : maid.getTaskManager().cooking().tankView(maid, slot, inventory);
        var recipes = new ArrayList<Identifier>();
        var entries = new ArrayList<Entry>();
        boolean warned = false;
        for (var type : Kitchen.Kind.values()) {
            for (var dish : book.dishes(type)) {
                if (dish.ingredients().size() > 32) continue;
                try {
                    var actual = type == station ? book.kitchen(type).atStation(block, dish, allowTap) : dish;
                    var liquid = tank == null ? null : tank.preview(actual);
                    var needs = (liquid == null ? catalog : liquid.catalog(book)).needs(actual);
                    if (view != null) view.preview(needs, actual);
                    if (fuel && type == station) catalog.equipment(needs, Need.FUEL, HearthKitchen.COAL);
                    if (dish.id().equals(choice.recipe())) selectedIndex = choice.matchesResult(dish) ? entries.size() : -3;
                    entries.add(new Entry(dish.id(), type.ordinal(), dish.result().getItem(), dish.result().getCount(),
                            dish.flexible(), dish.wet(), needs));
                    recipes.add(dish.id());
                } catch (LinkageError | RuntimeException problem) {
                    if (!warned) TouhouLittleMaid.LOGGER.warn("Skipping recipe preview {} ({})",
                            dish.id(), problem.getClass().getSimpleName());
                    warned = true;
                }
            }
        }
        var page = new Page(UUID.randomUUID(), player.level().getGameTime() + 12000, hand,
                maid == null ? null : maid.getUUID(), slot, hat.copy(), maid == null ? hat : null, book.revision, recipes);
        PAGES.put(player, page);
        for (int start = 0; start < Math.max(1, entries.size()); start += PART_SIZE) {
            int end = Math.min(entries.size(), start + PART_SIZE);
            ServerPlayNetworking.send(player, new ChefCatalogPackage(page.token(), refreshOf, start / PART_SIZE, end == entries.size(),
                    number, hats, selectedIndex, kind, pos == null ? "" : pos.toShortString(), status, ItemChefHat.brewLevel(hat),
                    List.copyOf(entries.subList(start, end))));
        }
    }

    public static void choose(ServerPlayer player, ChefChoicePackage message) {
        var page = PAGES.get(player);
        if (page == null || !page.token.equals(message.token())) return;
        PAGES.remove(player);
        if (message.index() == CLOSE) return;
        if (!apply(player, page, message.index(), message.brewLevel())) player.sendSystemMessage(text("expired"));
    }

    private static boolean apply(ServerPlayer player, Page page, int index, int brewLevel) {
        if (brewLevel < 0 || brewLevel > 6 || index < 0 && brewLevel != 0) return false;
        if (!player.isAlive() || player.isSpectator() || page.expires < player.level().getGameTime()
                || player.containerMenu != player.inventoryMenu) return false;
        EntityMaid maid = null;
        ItemStack hat;
        int number = 0;
        if (page.maid != null) {
            if (!(player.level().getEntity(page.maid) instanceof EntityMaid entity)
                    || !AbstractMaidContainer.canInteract(player, entity) || !(entity.getTask() instanceof TaskCooking)) return false;
            maid = entity;
            var slots = new ArrayList<>(CookingWork.hats(maid).keySet());
            number = slots.indexOf(page.slot);
            if (page.slot >= 0 && number < 0) return false;
            hat = page.slot < 0 ? ItemStack.EMPTY : ItemUtil.getStack(maid.getMaidBauble(), page.slot);
        } else {
            hat = player.getItemInHand(page.hand);
            if (hat != page.held) return false;
        }
        if (!ItemStack.matches(hat, page.original)) return false;
        if (index == REFRESH || (maid != null && (index == NEXT_HAT || index == PREVIOUS_HAT))) {
            show(player, page.hand, maid, Math.max(0, number) + (index == NEXT_HAT ? 1 : index == PREVIOUS_HAT ? -1 : 0),
                    index == REFRESH ? Optional.of(page.token) : Optional.empty());
            return true;
        }
        if (!hat.is(InitItems.SCARLET_CHEF_HAT)) return false;
        var book = Cookbook.get(player.level());
        if (book.revision != page.revision) {
            player.sendSystemMessage(text("chef.changed"));
            return true;
        }
        if (index == CLEAR_RECIPE || index == CLEAR_STATION) {
            ItemChefHat.clear(hat, index == CLEAR_STATION);
        } else {
            if (index < 0 || index >= page.recipes.size()) return false;
            var dish = book.find(page.recipes.get(index));
            if (dish == null) return false;
            var choice = ItemChefHat.selection(hat, player.level());
            var pos = choice.position();
            if (choice.bound() && (pos == null || !player.level().isLoaded(pos)
                    || dish.kind() != Kitchen.Kind.at(player.level(), pos))) {
                player.sendSystemMessage(text("chef.wrong"));
                return true;
            }
            if (dish.kind() == Kitchen.Kind.TAVERN_BARREL) {
                if (brewLevel == 0) return false;
                ItemChefHat.setBrewLevel(hat, brewLevel);
            } else if (brewLevel != 0) return false;
            ItemChefHat.select(hat, dish);
            player.sendSystemMessage(text("chef.selected", dish.result().getHoverName()));
        }
        if (maid != null) ItemsUtil.setStackInSlot(maid.getMaidBauble(), page.slot, hat);
        if (index < 0) show(player, page.hand, maid, number);
        return true;
    }
}
