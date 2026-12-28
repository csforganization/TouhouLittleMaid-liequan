package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.backpack;

import com.github.tartaricacid.touhoulittlemaid.admin.AutomationPanel;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.minecraft.client.gui.components.Tooltip;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.CraftingTableBackpackContainer;
import net.minecraft.client.gui.components.Button;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.compat.curios.CuriosCompat;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.data.TankBackpackData;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.MaidMainContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.FurnaceBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.backpack.TankBackpackContainer;
import com.github.tartaricacid.touhoulittlemaid.item.ItemTankBackpack;
import com.github.tartaricacid.touhoulittlemaid.util.GuiTools;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import net.fabricmc.fabric.api.transfer.v1.client.fluid.FluidVariantRendering;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import org.anti_ad.mc.ipn.api.IPNButton;
import org.anti_ad.mc.ipn.api.IPNGuiHint;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;

import java.util.List;
import java.util.Optional;

@IPNPlayerSideOnly
@IPNGuiHint(button = IPNButton.SORT, horizontalOffset = -36, bottom = -12)
@IPNGuiHint(button = IPNButton.SORT_COLUMNS, horizontalOffset = -24, bottom = -24)
@IPNGuiHint(button = IPNButton.SORT_ROWS, horizontalOffset = -12, bottom = -36)
@IPNGuiHint(button = IPNButton.SHOW_EDITOR, horizontalOffset = -5)
@IPNGuiHint(button = IPNButton.SETTINGS, horizontalOffset = -5)
public final class UtilityBackpackContainerScreen<T extends MaidMainContainer> extends AbstractMaidContainerGui<T>
        implements IBackpackContainerScreen {
    private final Identifier background;

    public UtilityBackpackContainerScreen(T menu, Inventory inventory, Component title, String texture) {
        super(menu, inventory, title);
        this.background = IdentifierUtil.modLoc("textures/gui/" + texture + ".png");
    }

    @Override
    protected void initAdditionWidgets() {
        addRenderableWidget(getBaubleButton(menu, leftPos, topPos));
        if (menu instanceof CraftingTableBackpackContainer || menu instanceof FurnaceBackpackContainer
                || menu instanceof TankBackpackContainer) {
            var icon = (menu instanceof TankBackpackContainer ? InitItems.IBUKI_GOURD
                    : menu instanceof FurnaceBackpackContainer ? InitItems.MINI_HAKKERO : InitItems.ALICE_DOLL).getDefaultInstance();
            Component title = Component.translatable("panel.touhou_little_maid.auto.button");
            var button = new Button(leftPos + 221, topPos + 8, 18, 18, title, b -> {
                if (minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, AutomationPanel.BUTTON);
            }, message -> message.get()) {
                @Override
                public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
                    if (isHoveredOrFocused()) graphics.fill(getX(), getY(), getRight(), getBottom(), 0x80FFFFFF);
                    graphics.item(icon, getX() + 1, getY() + 1);
                }
            };
            button.setTooltip(Tooltip.create(title.copy().append(" · ").append(icon.getHoverName())));
            addRenderableWidget(button);
        }
        if (CuriosCompat.isLoadedOrEnable()) {
            addRenderableWidget(getCuriosButton(maid, leftPos, topPos));
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        GuiTools.guiBlit(graphics, background, leftPos + 85, topPos + 36, 0, 0, 165, 128);
        if (menu instanceof FurnaceBackpackContainer furnace) {
            if (furnace.isLit()) {
                int lit = furnace.getLitProgress();
                GuiTools.guiBlit(graphics, background, leftPos + 161, topPos + 134 - lit, 165, 12 - lit, 14, lit + 1);
            }
            GuiTools.guiBlit(graphics, background, leftPos + 184, topPos + 120, 165, 14, furnace.getBurnProgress() + 1, 16);
        } else if (menu instanceof TankBackpackContainer tank) {
            drawTank(graphics, tank);
        }
    }

    private void drawTank(GuiGraphicsExtractor graphics, TankBackpackContainer tank) {
        var fluid = tank.getFluid();
        if (!fluid.isBlank()) {
            int left = leftPos + 200;
            int bottom = topPos + 158;
            int height = Math.clamp(tank.getFluidCount() * 50 / TankBackpackData.CAPACITY_MB, 1, 50);
            var model = Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(fluid.getFluid().defaultFluidState());
            int color = FluidVariantRendering.getColor(fluid, Minecraft.getInstance().level, maid.blockPosition());
            graphics.enableScissor(left, bottom - height, left + 29, bottom);
            for (int y = bottom - 16; y + 16 > bottom - height; y -= 16) {
                for (int x = left; x < left + 29; x += 16) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, model.stillMaterial().sprite(), x, y, 16, 16, color);
                }
            }
            graphics.disableScissor();
        }
        GuiTools.guiBlit(graphics, background, leftPos + 197, topPos + 104, 165, 0, 34, 50);
    }

    @Override
    protected void extractTooltip(GuiGraphicsExtractor graphics, int x, int y) {
        super.extractTooltip(graphics, x, y);
        if (menu instanceof TankBackpackContainer tank && x >= leftPos + 200 && x < leftPos + 229
                && y >= topPos + 108 && y < topPos + 158) {
            graphics.setTooltipForNextFrame(font, List.of(ItemTankBackpack.contents(tank.getFluid(), tank.getFluidCount()),
                    Component.translatable("tooltips.touhou_little_maid.tank_backpack.capacity", TankBackpackData.CAPACITY_MB)),
                    Optional.empty(), x, y);
        }
    }
}
