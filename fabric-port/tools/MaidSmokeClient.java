package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGomoku;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.SmallBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskBowAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskCrossBowAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskDanmakuAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskTridentAttack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskShears;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskTorch;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskMilk;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskHoney;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.BigBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.CraftingTableBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.EnderChestBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.EmptyBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.MiddleBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.SmallBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.TankBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidTaskPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** Compiled only into the disposable client. All world changes go through normal player actions. */
final class MaidSmokeClient implements SessionProbe.Scenario {
    private enum Step {
        TAME, OWNED, EQUIP, TASK, TASK_MENU, TASK_SYNC, STORE, VERIFY, FINISH,
        GUEST, DENIED, OBSERVE,
        REMOVE, PICKUP_OFF, SHEAR, REMOVED, PICKUP, PICKUP_ON, REOPEN, RETRIEVE, RETURNED,
        EQUIP_LARGER, OPEN_LARGER, CHECK_LARGER,
        FUNCTIONAL, FUNCTIONAL_CRAFT_EQUIPPED, FUNCTIONAL_OPEN_CRAFT, FUNCTIONAL_WAIT_LOG,
        FUNCTIONAL_WAIT_RESULT, FUNCTIONAL_PLACE_RESULT, FUNCTIONAL_WAIT_ENDER,
        FUNCTIONAL_ENDER_EQUIPPED, FUNCTIONAL_OPEN_ENDER, FUNCTIONAL_WAIT_EMERALD,
        FUNCTIONAL_STORE_ENDER, FUNCTIONAL_DONE,
        FUNCTIONAL_GUEST, FUNCTIONAL_GUEST_DENIED, WAIT_FOR_CHECK, BOARD_PLACE, BOARD_READY, BOARD_MOVE, BOARD_REPLY,
        FUNCTIONAL_REOPEN, FUNCTIONAL_REOPEN_OPEN,
        FURNACE, FURNACE_OPEN, FURNACE_MENU, FURNACE_INPUT, FURNACE_FUEL, FURNACE_BURNING,
        FURNACE_REOPEN, FURNACE_TAKE, FURNACE_EMPTY,
        TANK, TANK_OPEN, TANK_MENU, TANK_INPUT, TANK_CHECK, TANK_MIX, TANK_CLOSE,
        TANK_GUEST, TANK_REOPEN, TANK_RECOVER, TANK_SHEAR, TANK_RETURNED,
        TANK_REEQUIP, TANK_REEQUIPPED, TANK_DRAIN, TANK_DRAINED
    }

    private Step step;
    private Identifier selectedTask;
    private final boolean taskProbe;
    private boolean big;
    private int delay;
    private String previousScreen = "";

    MaidSmokeClient(String scenario) {
        selectedTask = switch (scenario) {
            case "RANGED_BOW" -> TaskBowAttack.UID;
            case "RANGED_CROSSBOW" -> TaskCrossBowAttack.UID;
            case "RANGED_DANMAKU" -> TaskDanmakuAttack.UID;
            case "RANGED_TRIDENT" -> TaskTridentAttack.UID;
            case "WORK_SHEARS" -> TaskShears.UID;
            case "WORK_TORCH" -> TaskTorch.UID;
            case "WORK_MILK" -> TaskMilk.UID;
            case "WORK_HONEY" -> TaskHoney.UID;
            default -> TaskAttack.UID;
        };
        taskProbe = scenario.startsWith("RANGED_") || scenario.startsWith("WORK_");
        step = taskProbe ? Step.TAME : Step.valueOf(scenario);
    }

    void selectTask(String path) {
        if (step != Step.WAIT_FOR_CHECK || !taskProbe) {
            throw new IllegalStateException("Not ready for a task change");
        }
        selectedTask = IdentifierUtil.modLoc(path);
        step = Step.TASK;
        delay = 0;
    }

    void board(boolean place) {
        if (!taskProbe || step != Step.WAIT_FOR_CHECK || !selectedTask.getPath().equals("board_games")) {
            throw new IllegalStateException("Board request outside board task");
        }
        step = place ? Step.BOARD_PLACE : Step.BOARD_MOVE;
    }

    private void playGomoku(Minecraft mc) {
        BlockPos center = new BlockPos(8, 80, 8);
        var hand = mc.player.getMainHandItem();
        if (step == Step.BOARD_PLACE) {
            if (!hand.is(InitItems.GOMOKU) || !mc.level.isEmptyBlock(center)) return;
            var hit = new BlockHitResult(Vec3.atBottomCenterOf(center), Direction.UP, center.below(), false);
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            step = Step.BOARD_READY;
        } else if (mc.level.getBlockEntity(center) instanceof BlockEntityGomoku board && hand.isEmpty()) {
            if (step == Step.BOARD_MOVE) {
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(center).add(0, 0.125, 0), Direction.UP, center, false);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
                step = Step.BOARD_REPLY;
                return;
            }
            if (step == Step.BOARD_REPLY && (board.getChessCounter() != 2 || !board.isPlayerTurn())) return;
            System.out.println("TLM_TEST gomoku " + board.getChessCounter());
            step = Step.WAIT_FOR_CHECK;
        }
    }

    @Override
    public void tick(Minecraft mc) {
        var screen = mc.gui.screen();
        String name = screen == null ? "none" : screen.getClass().getSimpleName();
        if (!name.equals(previousScreen)) {
            System.out.println("TLM_SCREEN " + name);
            previousScreen = name;
        }
        if (mc.level == null || mc.player == null || mc.gameMode == null) {
            return;
        }
        if ((step == Step.DENIED || step == Step.OBSERVE || step == Step.FUNCTIONAL_GUEST_DENIED
                || step == Step.WAIT_FOR_CHECK) && mc.player.containerMenu instanceof AbstractMaidContainer) {
            throw new AssertionError("Non-owner opened a maid menu");
        }
        if (step == Step.WAIT_FOR_CHECK) return;
        if (step == Step.BOARD_PLACE || step == Step.BOARD_READY || step == Step.BOARD_MOVE || step == Step.BOARD_REPLY) {
            playGomoku(mc);
            return;
        }
        if (delay > 0) {
            delay--;
            return;
        }
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof EntityMaid maid && maid.distanceTo(mc.player) < 3.0F) {
                advance(mc, maid);
                return;
            }
        }
    }

    private void advance(Minecraft mc, EntityMaid maid) {
        var hand = mc.player.getMainHandItem();
        switch (step) {
            case TAME -> {
                if (mc.gui.screen() != null || hand.getItem() != Items.CAKE || maid.isTame()) return;
                interact(mc, maid);
                if (maid.isTame() || hand.isEmpty()) throw new AssertionError("Client changed ownership before sync");
                step = Step.OWNED;
            }
            case OWNED -> {
                if (!maid.isOwnedBy(mc.player) || !hand.isEmpty()) return;
                // The probe compiles against vanilla, before Fabric injects AttachmentTarget.
                var count = ((AttachmentTarget) mc.player).getAttached(InitDataAttachment.MAID_NUM);
                if (count == null || count.get() != 1) return;
                System.out.println("TLM_TEST tamed " + maid.getUUID());
                step = Step.EQUIP;
            }
            case EQUIP -> {
                if (hand.getItem() != InitItems.MAID_BACKPACK_SMALL) return;
                interact(mc, maid);
                if (maid.hasBackpack() || hand.isEmpty()) throw new AssertionError("Client equipped before sync");
                step = Step.TASK;
            }
            case TASK -> {
                if (!maid.isOwnedBy(mc.player) || !maid.getMaidBackpackType().getId().equals(SmallBackpack.ID) || !hand.isEmpty()) return;
                System.out.println("TLM_TEST equipped");
                interact(mc, maid);
                step = Step.TASK_MENU;
            }
            case TASK_MENU -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                        || !(screen.getMenu() instanceof SmallBackpackContainer menu)
                        || mc.player.containerMenu != menu || menu.getMaid() != maid) return;
                ClientPlayNetworking.send(new MaidTaskPackage(menu, selectedTask));
                step = Step.TASK_SYNC;
            }
            case TASK_SYNC -> {
                if (!maid.getTask().getUid().equals(selectedTask)) return;
                // An open inventory pauses AI. Keep it open only for the storage test.
                if (taskProbe) mc.player.closeContainer();
                System.out.println("TLM_TEST synced " + selectedTask.getPath());
                step = taskProbe ? Step.WAIT_FOR_CHECK : Step.STORE;
            }
            case STORE -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                        || !(screen.getMenu() instanceof SmallBackpackContainer menu)) return;
                if (menu.getMaid() != maid || hand.getItem() != Items.DIAMOND || hand.getCount() != 3) return;
                System.out.println("TLM_TEST menu slots=" + menu.slots.size());
                Slot target = extraSlot(menu);
                mc.gameMode.handleContainerInput(menu.containerId, target.index, 0, ContainerInput.SWAP, mc.player);
                step = Step.VERIFY;
            }
            case VERIFY -> {
                if (!(mc.player.containerMenu instanceof SmallBackpackContainer menu) || !hand.isEmpty()) return;
                Slot target = extraSlot(menu);
                if (target.getItem().getItem() != Items.DIAMOND || target.getItem().getCount() != 3) return;
                Screenshot.grab(mc.gameDirectory, "backpack.png", mc.gameRenderer.mainRenderTarget(), 1,
                        ignored -> System.out.println("TLM_TEST screenshot"));
                step = Step.FINISH;
            }
            case FINISH -> {
                mc.player.closeContainer();
                System.out.println("TLM_TEST complete");
                step = Step.WAIT_FOR_CHECK;
            }
            case GUEST -> {
                if (mc.gui.screen() != null || !maid.isTame() || maid.isOwnedBy(mc.player)
                        || !maid.hasBackpack() || !maid.getTask().getUid().equals(TaskAttack.UID)) return;
                interact(mc, maid);
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.DENIED;
            }
            case DENIED -> {
                System.out.println("TLM_TEST guest no menu");
                step = Step.OBSERVE;
            }
            case OBSERVE -> {
                if (maid.hasBackpack()) return;
                System.out.println("TLM_TEST guest saw removal");
                step = Step.WAIT_FOR_CHECK;
            }
            case FUNCTIONAL -> {
                if (mc.gui.screen() != null || !maid.isOwnedBy(mc.player)
                        || !hand.is(InitItems.CRAFTING_TABLE_BACKPACK)) return;
                interact(mc, maid);
                step = Step.FUNCTIONAL_CRAFT_EQUIPPED;
            }
            case FUNCTIONAL_CRAFT_EQUIPPED -> {
                if (!hand.isEmpty() || !maid.getMaidBackpackType().getId().getPath().equals("crafting_table_backpack")) return;
                System.out.println("TLM_TEST crafting equipped");
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.FUNCTIONAL_OPEN_CRAFT;
            }
            case FUNCTIONAL_OPEN_CRAFT -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                        || !(screen.getMenu() instanceof CraftingTableBackpackContainer menu)) return;
                if (menu.getMaid() != maid) throw new AssertionError("Wrong maid in crafting menu");
                System.out.println("TLM_TEST crafting menu");
                step = Step.FUNCTIONAL_WAIT_LOG;
            }
            case FUNCTIONAL_WAIT_LOG -> {
                if (!(mc.player.containerMenu instanceof CraftingTableBackpackContainer menu)
                        || !hand.is(Items.OAK_LOG) || hand.getCount() != 2) return;
                Slot grid = menu.slots.stream().filter(slot -> slot.x == 152 && slot.y == 101).findFirst().orElseThrow();
                mc.gameMode.handleContainerInput(menu.containerId, grid.index, 0, ContainerInput.SWAP, mc.player);
                step = Step.FUNCTIONAL_WAIT_RESULT;
            }
            case FUNCTIONAL_WAIT_RESULT -> {
                if (!(mc.player.containerMenu instanceof CraftingTableBackpackContainer menu)) return;
                Slot result = menu.slots.stream().filter(slot -> slot.x == 229 && slot.y == 119).findFirst().orElseThrow();
                if (!result.getItem().is(Items.OAK_PLANKS) || result.getItem().getCount() != 4) return;
                System.out.println("TLM_TEST crafting result");
                mc.gameMode.handleContainerInput(menu.containerId, result.index, 0, ContainerInput.PICKUP, mc.player);
                step = Step.FUNCTIONAL_PLACE_RESULT;
            }
            case FUNCTIONAL_PLACE_RESULT -> {
                if (!(mc.player.containerMenu instanceof CraftingTableBackpackContainer menu)
                        || !mc.player.containerMenu.getCarried().is(Items.OAK_PLANKS)
                        || mc.player.containerMenu.getCarried().getCount() != 4) return;
                int hotbar = 27 + mc.player.getInventory().getSelectedSlot();
                mc.gameMode.handleContainerInput(menu.containerId, hotbar, 0, ContainerInput.PICKUP, mc.player);
                Slot grid = menu.slots.stream().filter(slot -> slot.x == 152 && slot.y == 101).findFirst().orElseThrow();
                if (!mc.player.containerMenu.getCarried().isEmpty() || grid.getItem().getCount() != 1) return;
                mc.player.closeContainer();
                System.out.println("TLM_TEST crafting closed");
                step = Step.FUNCTIONAL_WAIT_ENDER;
            }
            case FUNCTIONAL_WAIT_ENDER -> {
                if (mc.gui.screen() != null || !hand.is(InitItems.ENDER_CHEST_BACKPACK)) return;
                interact(mc, maid);
                step = Step.FUNCTIONAL_ENDER_EQUIPPED;
            }
            case FUNCTIONAL_ENDER_EQUIPPED -> {
                if (!hand.isEmpty() || !maid.getMaidBackpackType().getId().getPath().equals("ender_chest_backpack")) return;
                System.out.println("TLM_TEST ender equipped");
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.FUNCTIONAL_OPEN_ENDER;
            }
            case FUNCTIONAL_OPEN_ENDER -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                        || !(screen.getMenu() instanceof EnderChestBackpackContainer)) return;
                System.out.println("TLM_TEST ender menu");
                step = Step.FUNCTIONAL_WAIT_EMERALD;
            }
            case FUNCTIONAL_WAIT_EMERALD -> {
                if (!(mc.player.containerMenu instanceof EnderChestBackpackContainer menu)
                        || !hand.is(Items.EMERALD) || hand.getCount() != 5) return;
                Slot firstEnder = menu.slots.stream().filter(slot -> slot.x == 143 && slot.y == 61).findFirst().orElseThrow();
                mc.gameMode.handleContainerInput(menu.containerId, firstEnder.index, 0, ContainerInput.SWAP, mc.player);
                step = Step.FUNCTIONAL_STORE_ENDER;
            }
            case FUNCTIONAL_STORE_ENDER -> {
                if (!(mc.player.containerMenu instanceof EnderChestBackpackContainer menu) || !hand.isEmpty()) return;
                Slot firstEnder = menu.slots.stream().filter(slot -> slot.x == 143 && slot.y == 61).findFirst().orElseThrow();
                if (!firstEnder.getItem().is(Items.EMERALD) || firstEnder.getItem().getCount() != 5) return;
                System.out.println("TLM_TEST ender stored");
                mc.player.closeContainer();
                step = Step.FUNCTIONAL_DONE;
            }
            case FUNCTIONAL_DONE -> {
                System.out.println("TLM_TEST functional complete");
                step = Step.WAIT_FOR_CHECK;
            }
            case FUNCTIONAL_GUEST, TANK_GUEST -> {
                String expected = step == Step.TANK_GUEST ? "tank" : "ender_chest_backpack";
                if (mc.gui.screen() != null || maid.isOwnedBy(mc.player)
                        || !maid.getMaidBackpackType().getId().getPath().equals(expected)) return;
                if (maid.getMaidBackpackType().getRenderData().getBackpackModel() == null) {
                    throw new AssertionError("Missing observed backpack model: " + expected);
                }
                interact(mc, maid);
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.FUNCTIONAL_GUEST_DENIED;
            }
            case FUNCTIONAL_GUEST_DENIED -> {
                System.out.println("TLM_TEST functional guest denied");
                step = Step.WAIT_FOR_CHECK;
            }
            case FUNCTIONAL_REOPEN -> {
                if (mc.gui.screen() != null || !maid.isOwnedBy(mc.player)
                        || !maid.getMaidBackpackType().getId().getPath().equals("ender_chest_backpack")) return;
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.FUNCTIONAL_REOPEN_OPEN;
            }
            case FUNCTIONAL_REOPEN_OPEN -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                        || !(screen.getMenu() instanceof EnderChestBackpackContainer menu)) return;
                Slot firstEnder = menu.slots.stream().filter(slot -> slot.x == 143 && slot.y == 61).findFirst().orElseThrow();
                if (!firstEnder.getItem().is(Items.EMERALD) || firstEnder.getItem().getCount() != 5) return;
                System.out.println("TLM_TEST ender restored");
                mc.player.closeContainer();
                step = Step.FURNACE;
            }
            case REMOVE, PICKUP_OFF, SHEAR, REMOVED, PICKUP, PICKUP_ON, REOPEN, RETRIEVE, RETURNED,
                    EQUIP_LARGER, OPEN_LARGER, CHECK_LARGER -> {
                afterRestart(mc, maid);
                return;
            }
            default -> {
                machines(mc, maid);
                return;
            }
        }
        delay = 15;
    }

    private void machines(Minecraft mc, EntityMaid maid) {
        if (!maid.isOwnedBy(mc.player)) return;
        var hand = mc.player.getMainHandItem();
        var menu = mc.player.containerMenu;
        int selected = mc.player.getInventory().getSelectedSlot();
        switch (step) {
            case FURNACE, TANK, TANK_REEQUIP -> {
                if (mc.gui.screen() != null || !hand.is(step == Step.FURNACE
                        ? InitItems.FURNACE_BACKPACK : InitItems.TANK_BACKPACK)) return;
                interact(mc, maid);
                step = step == Step.FURNACE ? Step.FURNACE_OPEN : step == Step.TANK ? Step.TANK_OPEN : Step.TANK_REEQUIPPED;
            }
            case FURNACE_OPEN, FURNACE_REOPEN, TANK_OPEN, TANK_REOPEN, TANK_REEQUIPPED -> {
                boolean furnace = step == Step.FURNACE_OPEN || step == Step.FURNACE_REOPEN;
                if (mc.gui.screen() != null || !hand.isEmpty() || !maid.getMaidBackpackType().getId().getPath()
                        .equals(furnace ? "furnace_backpack" : "tank")) return;
                if (maid.getMaidBackpackType().getRenderData().getBackpackModel() == null) {
                    throw new AssertionError("Missing equipped model: " + maid.getMaidBackpackType().getId());
                }
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = switch (step) {
                    case FURNACE_OPEN -> Step.FURNACE_MENU;
                    case FURNACE_REOPEN -> Step.FURNACE_TAKE;
                    case TANK_REOPEN -> Step.TANK_RECOVER;
                    case TANK_REEQUIPPED -> Step.TANK_DRAIN;
                    default -> Step.TANK_MENU;
                };
            }
            case FURNACE_MENU -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                        || !(screen.getMenu() instanceof FurnaceBackpackContainer furnace)) return;
                if (furnace.getMaid() != maid || furnace.slots.size() != 63) throw new AssertionError("Furnace layout");
                System.out.println("TLM_TEST furnace menu");
                step = Step.FURNACE_INPUT;
            }
            case FURNACE_INPUT -> {
                if (!hand.is(Items.RAW_GOLD) || hand.getCount() != 2) return;
                mc.gameMode.handleContainerInput(menu.containerId, 60, selected, ContainerInput.SWAP, mc.player);
                System.out.println("TLM_TEST furnace input");
                step = Step.FURNACE_FUEL;
            }
            case FURNACE_FUEL -> {
                if (!hand.is(Items.COAL) || !menu.getSlot(60).getItem().is(Items.RAW_GOLD)) return;
                mc.gameMode.handleContainerInput(menu.containerId, 61, selected, ContainerInput.SWAP, mc.player);
                step = Step.FURNACE_BURNING;
            }
            case FURNACE_BURNING -> {
                if (!(menu instanceof FurnaceBackpackContainer furnace) || !furnace.isLit()
                        || furnace.getBurnProgress() < 5 || furnace.getLitProgress() <= 0) return;
                Screenshot.grab(mc.gameDirectory, "furnace.png", mc.gameRenderer.mainRenderTarget(), 1,
                        ignored -> System.out.println("TLM_TEST furnace burning"));
                step = Step.FINISH;
            }
            case FURNACE_TAKE -> {
                if (!(menu instanceof FurnaceBackpackContainer furnace) || !furnace.isLit()) return;
                var result = menu.getSlot(62).getItem();
                if (!result.is(Items.GOLD_INGOT) || result.getCount() != 2 || menu.getSlot(60).hasItem()
                        || menu.getSlot(61).hasItem()) return;
                mc.gameMode.handleContainerInput(menu.containerId, 62, 0, ContainerInput.QUICK_MOVE, mc.player);
                step = Step.FURNACE_EMPTY;
            }
            case FURNACE_EMPTY -> {
                if (menu.getSlot(62).hasItem()) return;
                mc.player.closeContainer();
                System.out.println("TLM_TEST gold taken");
                step = Step.TANK;
            }
            case TANK_MENU -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)
                        || !(screen.getMenu() instanceof TankBackpackContainer tank)) return;
                if (tank.getMaid() != maid || tank.slots.size() != 62 || tank.getFluidCount() != 0) {
                    throw new AssertionError("New tank state");
                }
                System.out.println("TLM_TEST tank menu");
                step = Step.TANK_INPUT;
            }
            case TANK_INPUT -> {
                if (!hand.is(Items.WATER_BUCKET)) return;
                mc.gameMode.handleContainerInput(menu.containerId, 60, selected, ContainerInput.SWAP, mc.player);
                step = Step.TANK_CHECK;
            }
            case TANK_CHECK -> {
                if (!water(menu) || menu.getSlot(60).hasItem() || !hand.isEmpty()) return;
                System.out.println("TLM_TEST water stored");
                step = Step.TANK_MIX;
            }
            case TANK_MIX -> {
                if (!hand.is(Items.LAVA_BUCKET)) return;
                mc.gameMode.handleContainerInput(menu.containerId, 60, selected, ContainerInput.SWAP, mc.player);
                step = Step.TANK_CLOSE;
            }
            case TANK_CLOSE, TANK_RECOVER -> {
                if (!water(menu) || !menu.getSlot(60).getItem().is(Items.LAVA_BUCKET)) return;
                if (step == Step.TANK_CLOSE) {
                    Screenshot.grab(mc.gameDirectory, "tank.png", mc.gameRenderer.mainRenderTarget(), 1,
                            ignored -> System.out.println("TLM_TEST lava retained"));
                    step = Step.FINISH;
                } else {
                    mc.gameMode.handleContainerInput(menu.containerId, 60, 0, ContainerInput.QUICK_MOVE, mc.player);
                    mc.player.closeContainer();
                    System.out.println("TLM_TEST tank restored");
                    step = Step.TANK_SHEAR;
                }
            }
            case TANK_SHEAR -> {
                if (!hand.is(Items.SHEARS)) return;
                interact(mc, maid);
                step = Step.TANK_RETURNED;
            }
            case TANK_RETURNED -> {
                if (maid.hasBackpack()) return;
                Slot returned = menu.slots.stream().filter(s -> s.getItem().is(InitItems.TANK_BACKPACK))
                        .findFirst().orElseThrow();
                mc.gameMode.handleContainerInput(menu.containerId, returned.index, selected, ContainerInput.SWAP, mc.player);
                System.out.println("TLM_TEST tank removed");
                step = Step.TANK_REEQUIP;
            }
            case TANK_DRAIN -> {
                if (!water(menu)) return;
                // Reuse the empty bucket returned to the maid, rather than creating another one.
                Slot bucket = menu.slots.subList(42, 60).stream().filter(s -> s.getItem().is(Items.BUCKET))
                        .findFirst().orElseThrow();
                mc.gameMode.handleContainerInput(menu.containerId, bucket.index, 0, ContainerInput.PICKUP, mc.player);
                mc.gameMode.handleContainerInput(menu.containerId, 61, 0, ContainerInput.PICKUP, mc.player);
                step = Step.TANK_DRAINED;
            }
            case TANK_DRAINED -> {
                if (!(menu instanceof TankBackpackContainer tank) || tank.getFluidCount() != 0
                        || !tank.getFluid().isBlank() || menu.getSlot(61).hasItem() || !menu.getCarried().isEmpty()) return;
                System.out.println("TLM_TEST water recovered");
                step = Step.FINISH;
            }
            default -> throw new IllegalStateException("Unexpected machine step: " + step);
        }
        delay = 15;
    }

    private static boolean water(AbstractContainerMenu menu) {
        return menu instanceof TankBackpackContainer tank && tank.getFluidCount() == 1000
                && tank.getFluid().getFluid() == Fluids.WATER;
    }

    private void afterRestart(Minecraft mc, EntityMaid maid) {
        var hand = mc.player.getMainHandItem();
        switch (step) {
            case REMOVE -> {
                if (mc.gui.screen() != null || !maid.isOwnedBy(mc.player) || !maid.hasBackpack()
                        || hand.getItem() != Items.SHEARS) return;
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.PICKUP_OFF;
            }
            case PICKUP_OFF, PICKUP_ON -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)) return;
                boolean on = step == Step.PICKUP_ON;
                if (on ? !(screen.getMenu() instanceof EmptyBackpackContainer) : !(screen.getMenu() instanceof SmallBackpackContainer)) return;
                if (mc.player.containerMenu != screen.getMenu() || ((AbstractMaidContainer) screen.getMenu()).getMaid() != maid
                        || maid.isPickup() == on) throw new AssertionError("Unexpected pickup state or menu");
                SwitcherProbe.configure(screen, "P");
                mc.player.closeContainer();
                step = on ? Step.REOPEN : Step.SHEAR;
            }
            case SHEAR -> {
                if (maid.isPickup()) return;
                interact(mc, maid);
                if (!maid.hasBackpack()) throw new AssertionError("Client unequipped before sync");
                step = Step.REMOVED;
            }
            case REMOVED -> {
                System.out.println("TLM_TEST after shears " + maid.getMaidBackpackType().getId());
                step = Step.PICKUP;
            }
            case PICKUP -> {
                // The server supplies the stick only after checking the dropped stack.
                if (hand.getItem() != Items.STICK) return;
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.PICKUP_ON;
            }
            case REOPEN -> {
                if (!maid.isPickup()) return;
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.RETRIEVE;
            }
            case RETRIEVE -> {
                if (!(mc.player.containerMenu instanceof EmptyBackpackContainer menu)) return;
                Slot slot = menu.getSlot(42);
                if (!slot.getItem().is(Items.DIAMOND) || slot.getItem().getCount() != 3) return;
                System.out.println("TLM_TEST pickup slots=" + menu.slots.size());
                mc.gameMode.handleContainerInput(menu.containerId, slot.index, 0, ContainerInput.QUICK_MOVE, mc.player);
                step = Step.RETURNED;
            }
            case RETURNED -> {
                if (mc.player.containerMenu.getSlot(42).hasItem()) return;
                mc.player.closeContainer();
                System.out.println("TLM_TEST retrieved");
                step = Step.EQUIP_LARGER;
            }
            case EQUIP_LARGER -> {
                if (hand.getItem() != (big ? InitItems.MAID_BACKPACK_BIG : InitItems.MAID_BACKPACK_MIDDLE)) return;
                interact(mc, maid);
                step = Step.OPEN_LARGER;
            }
            case OPEN_LARGER -> {
                if (!hand.isEmpty() || !maid.hasBackpack()) return;
                ClientPlayNetworking.send(new OpenMaidGuiPackage(maid.getId()));
                step = Step.CHECK_LARGER;
            }
            case CHECK_LARGER -> {
                if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)) return;
                var menu = screen.getMenu();
                if (big ? !(menu instanceof BigBackpackContainer) : !(menu instanceof MiddleBackpackContainer)) return;
                mc.player.closeContainer();
                System.out.println("TLM_TEST " + (big ? "big" : "middle") + " slots=" + menu.slots.size());
                step = big ? Step.WAIT_FOR_CHECK : Step.EQUIP_LARGER;
                big = true;
            }
            default -> throw new IllegalStateException("Unexpected step: " + step);
        }
        delay = 15;
    }

    private static Slot extraSlot(SmallBackpackContainer menu) {
        return menu.slots.stream().filter(s -> s.x == 143 && s.y == 59).findFirst().orElseThrow();
    }

    private static void interact(Minecraft mc, EntityMaid maid) {
        mc.gameMode.interact(mc.player, maid, new EntityHitResult(maid), InteractionHand.MAIN_HAND);
    }
}
