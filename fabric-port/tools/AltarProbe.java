package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.client.event.ClientRecipeEvent;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBox;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitCreativeTabs;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.item.ItemChair;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** The parent drives real interactions, never modifying the local inventory or the altar. */
final class AltarProbe implements SessionProbe.Scenario {
    private static final BlockPos GATE = new BlockPos(8, 83, 4);
    private static final BlockPos TABLE = new BlockPos(8, 80, 6);
    private static final List<BlockPos> POSTS = List.of(new BlockPos(4, 82, 6), new BlockPos(11, 82, 6),
            new BlockPos(4, 82, 9), new BlockPos(11, 82, 9), new BlockPos(6, 82, 11), new BlockPos(9, 82, 11));
    private static int bolts;
    static {
        ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof LightningBolt) bolts++;
        });
    }

    private String pending;
    private float lastPower = -1;

    @Override
    public void message(Component message) {
        if (message.getContents() instanceof TranslatableContents text && text.getKey().equals("commands.list.players")) {
            System.out.println("TLM_ALTAR preview fence");
        }
        if (message.getContents() instanceof TranslatableContents text
                && text.getKey().equals("message.touhou_little_maid.altar.craft_failed")) {
            System.out.println("TLM_ALTAR refused " + text.getKey());
        }
    }

    void request(String command) {
        if (pending != null) throw new AssertionError("Unfinished: " + pending);
        pending = command;
    }

    private static boolean hasOutput(String key, String type) {
        return ClientRecipeEvent.ALTAR_RECIPES.stream().anyMatch(h -> h.id().identifier().toString().equals(key)
                && h.value().getEntityType().toString().equals(type));
    }

    // Do not process inbound updates until the real useItemOn call has run against the previous view.
    void delayedPreview(Minecraft mc, BlockingQueue<String> commands, String oldType) {
        String key = "touhou_little_maid:spawn_box";
        if (pending != null || !mc.player.canUseGameMasterBlocks() || !hasOutput(key, oldType)) {
            throw new AssertionError("Wrong initial view: " + oldType);
        }
        var previous = ClientRecipeEvent.ALTAR_RECIPES;
        System.out.println("TLM_ALTAR waiting " + oldType);
        try {
            if (!"USE_PREVIEW".equals(commands.poll(12, TimeUnit.SECONDS))) {
                throw new AssertionError("Missing preview release");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
        request("PREVIEW true true " + key + " UP");
        tick(mc);
        if (pending != null || previous != ClientRecipeEvent.ALTAR_RECIPES || !hasOutput(key, oldType)) {
            throw new AssertionError("Preview did not run in the previous view");
        }
        System.out.println("TLM_ALTAR clicked with " + oldType + " master=true");
        mc.player.connection.sendCommand("list");
    }

    @Override
    public void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        var power = ((AttachmentTarget) mc.player).getAttached(InitDataAttachment.POWER_NUM);
        if (power != null && power.get() != lastPower) {
            lastPower = power.get();
            System.out.println("TLM_ALTAR client power=" + lastPower);
        }
        if (pending == null) return;
        String[] parts = pending.split(" ");
        switch (parts[0]) {
            case "TAGS" -> {
                if (!cameraSynced(parts[1])) return;
                var connection = mc.getConnection();
                CreativeModeTabs.tryRebuildTabContents(connection.enabledFeatures(), false, connection.registryAccess());
                if (InitCreativeTabs.MAIN_TAB.getDisplayItems().stream().filter(s -> s.is(InitItems.ENTITY_PLACEHOLDER)).count() != 3) {
                    throw new AssertionError("Missing entity variants without JEI");
                }
            }
            case "OUTPUT" -> {
                if (!hasOutput(parts[1], parts[2])) return;
            }
            case "OFFERING" -> {
                var matches = ClientRecipeEvent.ALTAR_RECIPES.stream()
                        .filter(h -> h.id().identifier().toString().equals("tlm_test:reload_only")).toList();
                if (parts[1].equals("absent")) {
                    if (!matches.isEmpty() || ClientRecipeEvent.ALTAR_RECIPES.size() != 54) return;
                } else {
                    if (matches.size() != 1) return;
                    var recipe = matches.getFirst().value();
                    boolean clock = parts[1].equals("clock");
                    var inputs = recipe.getIngredients();
                    if (inputs.size() != 2 || !inputs.getFirst().test(Items.SPONGE.getDefaultInstance())
                            || !inputs.get(1).test((clock ? Items.CLOCK : Items.COMPASS).getDefaultInstance())
                            || !recipe.getResult().create().is(clock ? InitItems.FURNACE_BACKPACK : InitItems.TANK_BACKPACK)
                            || recipe.getPower() != 0.2F) return;
                }
            }
            case "SELECT" -> mc.player.getInventory().setSelectedSlot(Integer.parseInt(parts[1]));
            case "MASTER" -> {
                if (!mc.player.isCreative() || mc.player.canUseGameMasterBlocks() != Boolean.parseBoolean(parts[1])) return;
            }
            case "PREVIEW" -> {
                var stack = mc.player.getMainHandItem();
                if (!stack.is(InitItems.ENTITY_PLACEHOLDER) || mc.player.isCreative() != Boolean.parseBoolean(parts[1])
                        || mc.player.canUseGameMasterBlocks() != Boolean.parseBoolean(parts[2])) return;
                var keys = stack.get(DataComponents.RECIPES);
                String ids = keys == null ? "" : keys.stream()
                        .map(k -> k.identifier().toString()).collect(Collectors.joining(","));
                if (!parts[3].equals(ids.isEmpty() ? "none" : ids)) return;
                BlockPos pos = new BlockPos(2, 79, 4);
                if (mc.level.getBlockState(pos).isAir()) return;
                Direction face = Direction.valueOf(parts[4]);
                var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(face, 0.5), face, pos, false);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                if (stack.getCount() != 1) throw new AssertionError("Client consumed entity preview");
            }
            case "BOLT" -> {
                if (bolts != 1) return;
            }
            case "BOX" -> {
                if (mc.gui.screen() != null || !mc.player.getMainHandItem().isEmpty()) return;
                int stage = Integer.parseInt(parts[1]);
                var boxes = mc.level.getEntitiesOfClass(EntityBox.class, mc.player.getBoundingBox().inflate(3),
                        box -> box.getOpenStage() == stage);
                if (boxes.size() != 1) return;
                var box = boxes.getFirst();
                mc.gameMode.interact(mc.player, box, new EntityHitResult(box), InteractionHand.MAIN_HAND);
            }
            case "GLOW" -> {
                if (!(mc.level.getEntity(UUID.fromString(parts[1])) instanceof EntityMaid maid)
                        || maid.isPassenger() || maid.isCurrentlyGlowing() != Boolean.parseBoolean(parts[2])) return;
            }
            case "POST" -> {
                if (mc.gui.screen() != null || !id(mc.player.getMainHandItem()).equals(parts[2])) return;
                int column = Integer.parseInt(parts[1]);
                if (!click(mc, column == -1 ? GATE : POSTS.get(column), column >= 0)) return;
            }
            case "OPEN" -> {
                if (mc.gui.screen() != null || !mc.player.getMainHandItem().isEmpty()) return;
                click(mc, TABLE, false);
            }
            case "GRID", "TAKE", "CLOSE" -> {
                if (!(mc.player.containerMenu instanceof CraftingMenu menu)) return;
                if (parts[0].equals("GRID")) {
                    if (!id(mc.player.getMainHandItem()).equals(parts[2])) return;
                    int slot = menu.getInputGridSlots().get(Integer.parseInt(parts[1])).index;
                    int hotbar = mc.player.getInventory().getSelectedSlot();
                    mc.gameMode.handleContainerInput(menu.containerId, slot, hotbar, ContainerInput.SWAP, mc.player);
                } else if (parts[0].equals("TAKE")) {
                    ItemStack result = menu.getResultSlot().getItem();
                    if (!id(result).equals(parts[1])) return;
                    if (result.is(InitItems.CHAIR) && !ItemChair.getData(result).equals(
                            new ItemChair.Data("touhou_little_maid:cushion", 0, true, false))) {
                        throw new AssertionError("Wrong crafted chair data");
                    }
                    mc.gameMode.handleContainerInput(menu.containerId, CraftingMenu.RESULT_SLOT, 0,
                            ContainerInput.QUICK_MOVE, mc.player);
                } else {
                    if (menu.getInputGridSlots().stream().anyMatch(slot -> !slot.getItem().isEmpty())) return;
                    mc.player.closeContainer();
                }
            }
            default -> throw new AssertionError("Unexpected command: " + pending);
        }
        System.out.println("TLM_ALTAR done " + pending);
        pending = null;
    }

    private static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static boolean cameraSynced(String phase) {
        boolean extended = switch (phase) {
            case "DEFAULT" -> false;
            case "APPEND", "REPLACE" -> true;
            default -> throw new AssertionError("Unexpected tag phase: " + phase);
        };
        if (ClientRecipeEvent.ALTAR_RECIPES.size() != 54) return false;
        var camera = ClientRecipeEvent.ALTAR_RECIPES.stream()
                .filter(h -> h.id().identifier().toString().equals("touhou_little_maid:altar_recipe/camera"))
                .findFirst().orElseThrow().value().getIngredients();
        return camera.size() == 6
                && camera.stream().filter(i -> i.test(Items.QUARTZ_BLOCK.getDefaultInstance())).count() == (phase.equals("REPLACE") ? 0 : 4)
                && camera.stream().filter(i -> i.test(Items.OBSIDIAN.getDefaultInstance())).count() == 2
                && camera.stream().noneMatch(i -> i.test(Items.CRYING_OBSIDIAN.getDefaultInstance()))
                && camera.stream().filter(i -> i.test(Items.SMOOTH_QUARTZ.getDefaultInstance())).count() == (extended ? 4 : 0)
                && Items.RABBIT_HIDE.getDefaultInstance().is(ConventionalItemTags.LEATHERS) == extended;
    }

    private static boolean click(Minecraft mc, BlockPos pos, boolean post) {
        var hand = mc.player.getMainHandItem();
        var altar = mc.level.getBlockEntity(pos) instanceof BlockEntityAltar a ? a : null;
        if (post && (altar == null || !altar.isCanPlaceItem()
                || altar.getStorageItem().isEmpty() == hand.isEmpty())) return false;
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos.above()), Direction.UP, pos, false);
        int count = hand.getCount();
        boolean empty = altar == null || altar.getStorageItem().isEmpty();
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        if (mc.player.getMainHandItem().getCount() != count || (altar != null && empty != altar.getStorageItem().isEmpty())) {
            throw new AssertionError("Client modified altar or payment before server reply at " + pos);
        }
        return true;
    }
}
