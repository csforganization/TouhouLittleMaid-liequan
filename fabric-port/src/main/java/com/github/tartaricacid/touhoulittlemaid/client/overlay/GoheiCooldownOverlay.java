package com.github.tartaricacid.touhoulittlemaid.client.overlay;

import com.github.tartaricacid.touhoulittlemaid.config.ServerConfig;
import com.github.tartaricacid.touhoulittlemaid.item.ItemGohei;
import net.fabricmc.fabric.api.client.rendering.v1.ExtractItemDecorationsCallback;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

/** 准星与物品图标共用服务端下发的本轮冷却，换手时不重新计时。 */
public final class GoheiCooldownOverlay implements HudElement, ExtractItemDecorationsCallback {
    public static final GoheiCooldownOverlay INSTANCE = new GoheiCooldownOverlay();
    private static final Identifier BACKGROUND = Identifier.withDefaultNamespace("hud/crosshair_attack_indicator_background");
    private static final Identifier PROGRESS = Identifier.withDefaultNamespace("hud/crosshair_attack_indicator_progress");
    private static final int WIDTH = 16;
    private static final int HEIGHT = 4;
    private static final int ICON_WIDTH = 13;

    private GoheiCooldownOverlay() {}

    @Override
    public void extractRenderState(@NotNull GuiGraphicsExtractor graphics, @NotNull DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.gui.hud.isHidden() || mc.gui.screen() != null || !mc.options.getCameraType().isFirstPerson()
                || player.isSpectator() || !player.isAlive()) {
            return;
        }
        ItemStack stack = heldGohei(player);
        if (stack.isEmpty()) return;
        int filled = filledWidth(player, stack, delta, WIDTH);
        if (filled < 0) return;

        int x = graphics.guiWidth() / 2 - WIDTH / 2;
        int y = graphics.guiHeight() / 2 + 9 + meleeOffset(mc, player);
        graphics.blitSprite(RenderPipelines.CROSSHAIR, BACKGROUND, x, y, WIDTH, HEIGHT);
        if (filled > 0) {
            graphics.blitSprite(RenderPipelines.CROSSHAIR, PROGRESS, WIDTH, HEIGHT, 0, 0, x, y, filled, HEIGHT);
        }
    }

    static ItemStack heldGohei(Player player) {
        ItemStack main = player.getMainHandItem();
        if (ItemGohei.isGohei(main) && ServerConfig.canFireGohei(InteractionHand.MAIN_HAND)) return main;
        ItemStack off = player.getOffhandItem();
        return ItemGohei.isGohei(off) && ServerConfig.canFireGohei(InteractionHand.OFF_HAND) ? off : ItemStack.EMPTY;
    }

    @Override
    public void onExtractItemDecorations(@NotNull GuiGraphicsExtractor graphics, @NotNull Font font,
                                         @NotNull ItemStack stack, int x, int y) {
        if (!ItemGohei.isGohei(stack)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        int filled = filledWidth(mc.player, stack, mc.getDeltaTracker(), ICON_WIDTH);
        if (filled < 0) return;

        // 图标上沿显示进度，下沿仍留给耐久，保留原版从上往下消退的冷却遮罩。
        int left = x + 2;
        graphics.fill(left, y, left + ICON_WIDTH, y + 2, 0xFF10202A);
        if (filled > 0) graphics.fill(left, y, left + filled, y + 1, 0xFF65EBFF);
    }

    private static int filledWidth(Player player, ItemStack stack, DeltaTracker delta, int width) {
        // 与原版物品冷却遮罩使用相同的帧内插值。负数表示就绪，0 表示刚发射。
        float remaining = player.getCooldowns().getCooldownPercent(stack, delta.getGameTimeDeltaPartialTick(true));
        return remaining > 0 ? (int) ((1 - remaining) * (width + 1)) : -1;
    }

    // 保留原版近战条和满蓄力图标的位置，副手御币也不会遮住主手剑的提示。
    private static int meleeOffset(Minecraft mc, Player player) {
        if (mc.options.attackIndicator().get() != AttackIndicatorStatus.CROSSHAIR
                || mc.debugEntries.isCurrentlyEnabled(DebugScreenEntries.THREE_DIMENSIONAL_CROSSHAIR)) return 0;
        if (player.getAttackStrengthScale(0) < 1) return HEIGHT + 2;
        if (mc.crosshairPickEntity instanceof LivingEntity target && target.isAlive()
                && player.getCurrentItemAttackStrengthDelay() > 5) return 16 + 2;
        return 0;
    }
}
