package com.github.tartaricacid.touhoulittlemaid.client.overlay;

import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

public class ShowPowerOverlay implements HudElement {
    private ItemStack powerPoint;
    private float lastPower = Float.NaN;
    private String label;

    public static final ShowPowerOverlay INSTANCE = new ShowPowerOverlay();

    @Override
    public void extractRenderState(@NotNull GuiGraphicsExtractor guiGraphics, @NotNull DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || minecraft.gui.hud.isHidden() || player.isSpectator()
                || GoheiCooldownOverlay.heldGohei(player).isEmpty()) return;
        if (powerPoint == null) powerPoint = InitItems.POWER_POINT.getDefaultInstance();
        PowerAttachment cap = player.getAttachedOrCreate(InitDataAttachment.POWER_NUM);
        if (lastPower != cap.get()) {
            lastPower = cap.get();
            label = String.format("%s×%.2f", ChatFormatting.BOLD, lastPower);
        }
        // F3 文字占用左上角，移到快捷栏左上方。
        int y = minecraft.debugEntries.isOverlayVisible() ? guiGraphics.guiHeight() - 62 : 5;
        guiGraphics.item(powerPoint, 5, y);
        guiGraphics.text(minecraft.font, label, 20, y + 5, 0xFFFFFFFF);
    }
}
