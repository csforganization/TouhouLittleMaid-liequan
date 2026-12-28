package com.github.tartaricacid.touhoulittlemaid.client.gui.block;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ScreenAccessor;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEditorAccess;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBeacon;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityMaidBeacon.BeaconEffect;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.BeaconEffectButton;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.network.message.SetBeaconOverflowPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.StorageAndTakePowerPackage;
import com.github.tartaricacid.touhoulittlemaid.util.GuiTools;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.text.DecimalFormat;

public class MaidBeaconGui extends Screen {
    private static final Identifier BG = IdentifierUtil.modLoc("textures/gui/maid_beacon.png");
    private static final DecimalFormat DECIMAL_FORMAT = new DecimalFormat("0.00");
    private static final Component DELETE_OVERFLOW = Component.translatable("gui.touhou_little_maid.maid_beacon.overflow_delete_true");
    private static final Component KEEP_OVERFLOW = Component.translatable("gui.touhou_little_maid.maid_beacon.overflow_delete_false");
    private final BlockEntityMaidBeacon beacon;

    protected int imageWidth = 300;
    protected int imageHeight = 113;
    protected int leftPos;
    protected int topPos;
    private Button overflowButton;

    public MaidBeaconGui(BlockEntityMaidBeacon beacon) {
        super(Component.literal("Maid Beacon GUI"));
        this.beacon = beacon;
    }

    @Override
    protected void init() {
        this.clearWidgets();
        this.leftPos = (this.width - this.imageWidth) / 2;
        this.topPos = (this.height - this.imageHeight) / 2;

        for (BeaconEffect effect : BeaconEffect.values()) {
            int x = leftPos + 146 + 26 * effect.ordinal();
            this.addRenderableWidget(new BeaconEffectButton(effect, x, topPos + 19, beacon));
        }
        this.addStorageAndTakeButton();
        this.overflowButton = this.addRenderableWidget(Button.builder(getOverflowDeleteButtonText(), b ->
                ClientPlayNetworking.send(new SetBeaconOverflowPackage(beacon.getBlockPos(), !beacon.isOverflowDelete())))
                .pos(leftPos + 118, topPos + 94).size(154, 20).build());
    }

    private void addStorageAndTakeButton() {
        this.addRenderableWidget(Button.builder(Component.translatable("gui.touhou_little_maid.maid_beacon.add_one")
                , b -> ClientPlayNetworking.send(new StorageAndTakePowerPackage(beacon.getBlockPos(), 1, true))).pos(leftPos + 118, topPos + 72).size(76, 20).build());

        this.addRenderableWidget(Button.builder(Component.translatable("gui.touhou_little_maid.maid_beacon.min_one")
                , b -> ClientPlayNetworking.send(new StorageAndTakePowerPackage(beacon.getBlockPos(), 1, false))).pos(leftPos + 196, topPos + 72).size(76, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        // 其他玩家也能操作同一盏灯，控件与费用都读服务端同步后的状态。
        this.overflowButton.setMessage(getOverflowDeleteButtonText());
        super.extractRenderState(graphics, mouseX, mouseY, partialTicks);
        GuiTools.guiBlit(graphics, BG, leftPos, topPos + 2, 0, 0, 142, 111);
        GuiTools.guiBlit(graphics, BG, leftPos + 118, topPos + 1, 44, 111, 154, 15);

        GuiTools.guiBlit(graphics, BG, leftPos + 224, topPos + 44, 44, 126, 12, 12);
        GuiTools.guiBlit(graphics, BG, leftPos + 224, topPos + 58, 44, 138, 12, 12);

        GuiTools.guiBlit(graphics, BG, leftPos + 146, topPos + 46, 58, 128, 74, 9);
        GuiTools.guiBlit(graphics, BG, leftPos + 146, topPos + 59, 58, 128, 74, 9);
        float capacity = beacon.getMaxStorage();
        float stored = beacon.getStoragePower();
        // 降容不抹去旧余额。容量为零时，有余额就显示满格，空灯仍显示空格。
        float percent = stored <= 0 ? 0 : stored >= capacity ? 1 : stored / capacity;
        GuiTools.guiBlit(graphics, BG, leftPos + 146, topPos + 48, 58, 138, (int) (74 * percent), 5);

        this.renderPlayerPower(graphics);
        graphics.text(font, DECIMAL_FORMAT.format(beacon.getStoragePower()), leftPos + 240, topPos + 46, 0xFFffffff);
        if (beacon.getPotionIndex() == -1) {
            this.drawCenteredString(graphics, font, I18n.get("gui.touhou_little_maid.maid_beacon.cost_power", DECIMAL_FORMAT.format(0)),
                    leftPos + 195, topPos + 5, 0xFF555555);
        } else {
            this.drawCenteredString(graphics, font, Component.translatable("gui.touhou_little_maid.maid_beacon.cost_power", DECIMAL_FORMAT.format(beacon.getEffectCost() * 900)).withStyle(ChatFormatting.RED),
                    leftPos + 195, topPos + 5, 0xFFffffff);
        }
        ((ScreenAccessor) this).tlm$getRenderables().stream().filter(b -> b instanceof BeaconEffectButton).forEach(b -> ((BeaconEffectButton) b)
                .renderToolTip(graphics, this, mouseX, mouseY));
    }

    @Override
    public void tick() {
        if (!BlockEditorAccess.stillValid(beacon, minecraft.player)) {
            this.onClose();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        InputConstants.Key mouseKey = InputConstants.getKey(event);
        if (this.minecraft != null && this.minecraft.options.keyInventory.matches(event)/*isActiveAndMatches(mouseKey)*/) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    private void renderPlayerPower(GuiGraphicsExtractor graphics) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            PowerAttachment power = player.getAttachedOrCreate(InitDataAttachment.POWER_NUM, () -> new PowerAttachment(0));
            float percent = power.get() / PowerAttachment.maximum(player);
            GuiTools.guiBlit(graphics, BG, leftPos + 146, topPos + 61, 58, 143, (int) (74 * percent), 5);
            graphics.text(font, DECIMAL_FORMAT.format(power.get()), leftPos + 240, topPos + 60, 0xFFffffff);
        }
    }

    private Component getOverflowDeleteButtonText() {
        return beacon.isOverflowDelete() ? DELETE_OVERFLOW : KEEP_OVERFLOW;
    }

    private void drawCenteredString(GuiGraphicsExtractor graphics, Font font, String text, int pX, int pY, int color) {
        graphics.text(font, text, pX - font.width(text) / 2, pY, color, false);
    }

    private void drawCenteredString(GuiGraphicsExtractor graphics, Font font, Component text, int pX, int pY, int color) {
        graphics.text(font, text, pX - font.width(text) / 2, pY, color, false);
    }
}
