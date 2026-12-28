package com.github.tartaricacid.touhoulittlemaid.client.gui.admin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.function.BooleanSupplier;

/** 管理界面的边框、纸张、页签和按钮。尺寸均为游戏 GUI 像素。 */
public final class AdminUi {
    public static final int INK = 0xFF392B31, MUTED = 0xFF70594F, WINE = 0xFF792C40, RED = 0xFFA42135;
    public static final int JADE = 0xFF235E50, GOLD = 0xFFFFD68E, LIGHT = 0xFFFFF5DF, PAPER = 0xFFF2E6D0;
    public static final int TAN = 0xFFE4D3B9, LINE = 0xFFC0A488, TRIM = 0xFF91715E, SHADOW = 0xFF32202F;
    public enum Tone { PAPER, PRIMARY, WARNING, GOOD, QUIET, SELECTED }

    private AdminUi() {}

    public static void bevel(GuiGraphicsExtractor g, int x, int y, int w, int h, int color, int light, int shade) {
        g.fill(x, y, x + w, y + h, shade);
        g.fill(x, y, x + w - 1, y + h - 1, light);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, color);
    }

    public static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h, ItemStack crest) {
        g.fill(x, y + 1, x + w + 3, y + h + 3, 0x770F0916);
        g.fill(x - 2, y - 2, x + w + 2, y + h + 2, SHADOW);
        bevel(g, x, y, w, h, PAPER, 0xFFFFF8E4, TRIM);
        g.fill(x + 2, y + 2, x + w - 2, y + 29, WINE);
        g.fill(x + 2, y + 27, x + w - 2, y + 29, 0xFF522036);
        g.fill(x + 2, y + 29, x + w - 2, y + 30, 0xFFD5A65C);
        for (int i = 6; i < w - 5; i += 4) g.fill(x + i, y + 3, x + i + 2, y + 4, 0xFFA54E57);
        g.fill(x + 7, y + 5, x + 29, y + 26, 0xFF532137);
        g.outline(x + 7, y + 5, 22, 21, 0xFFB87455);
        g.item(crest, x + 10, y + 7);
        g.fill(x + 5, y + h - 30, x + w - 5, y + h - 29, LINE);
        g.fill(x + 5, y + h - 29, x + w - 5, y + h - 28, LIGHT);
    }

    public static void label(GuiGraphicsExtractor g, String value, int x, int y, int max, int color) {
        if (max <= 0) return;
        var font = Minecraft.getInstance().font;
        String shown = font.width(value) <= max ? value : font.plainSubstrByWidth(value, Math.max(0, max - font.width("…"))) + "…";
        g.text(font, shown, x, y, color, false);
    }

    public static void center(GuiGraphicsExtractor g, String value, int x, int y, int w, int color) {
        int width = Math.min(w, Minecraft.getInstance().font.width(value));
        label(g, value, x + (w - width) / 2, y, w, color);
    }

    public static EditBox input(Font font, int x, int y, int w, Component hint) {
        return style(new EditBox(font, x + 5, y + 5, w - 10, 12, hint));
    }

    public static EditBox style(EditBox box) {
        box.setBordered(false);
        box.setTextColor(INK);
        box.setTextShadow(false);
        box.setMaxLength(64);
        return box;
    }

    public static void field(GuiGraphicsExtractor g, EditBox box, Component hint, boolean error) {
        int x = box.getX() - 5, y = box.getY() - 5, width = box.getWidth() + 10;
        int line = error ? RED : box.isFocused() ? WINE : TRIM;
        bevel(g, x, y, width, 18, error ? 0xFFFFDAD1 : 0xFFFFF9E9, line, 0xFFFFFFFF);
        if (box.isFocused() || error) g.outline(x, y, width, 18, line);
        if (box.getValue().isEmpty() && !box.isFocused()) label(g, hint.getString(), x + 4, y + 5, width - 7, MUTED);
    }

    public static class Key extends Button {
        public Tone tone = Tone.PAPER;
        public ItemStack icon = ItemStack.EMPTY;
        public BooleanSupplier selected = () -> false;

        public Key(int x, int y, int w, int h, Component label, Runnable action) {
            super(x, y, w, h, label, button -> action.run(), narration -> narration.get());
        }

        public Key tone(Tone tone) {
            this.tone = tone;
            return this;
        }

        public Key tip(Component message) {
            setTooltip(Tooltip.create(message));
            return this;
        }

        public Key selected(BooleanSupplier selected) {
            this.selected = selected;
            return this;
        }

        public Key icon(ItemStack icon) {
            this.icon = icon;
            return this;
        }

        @Override
        public void extractContents(GuiGraphicsExtractor g, int mx, int my, float delta) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean hover = active && isHoveredOrFocused();
            Tone type = !active ? Tone.QUIET : selected.getAsBoolean() ? Tone.SELECTED : tone;
            boolean dark = type == Tone.PRIMARY || type == Tone.GOOD || type == Tone.SELECTED;
            int fill = switch (type) {
                case PRIMARY, SELECTED -> hover ? 0xFF9A3A4F : WINE;
                case GOOD -> hover ? 0xFF327465 : JADE;
                case QUIET -> hover ? 0xFFFAE4B9 : 0xFFE3D4BE;
                case WARNING -> hover ? 0xFFFFCDC1 : 0xFFF9DDD1;
                default -> hover ? 0xFFFFE7AB : 0xFFF8EDD6;
            };
            int border = !active ? LINE : hover ? SHADOW : dark ? type == Tone.GOOD ? 0xFF183F37 : 0xFF511B2F
                    : type == Tone.WARNING ? 0xFFB27567 : TRIM;
            g.fill(x, y, x + w, y + h, border);
            bevel(g, x + 1, y + 1, w - 2, h - 2, fill, dark ? type == Tone.GOOD ? 0xFF6EA894 : 0xFFBA6E6E
                    : 0xFFFFFAEC, dark ? border : 0xFFCCB399);
            if (type == Tone.SELECTED) g.fill(x + 2, y + h - 3, x + w - 2, y + h - 1, GOLD);
            int color = !active ? 0xFF8B7B6D : dark ? LIGHT : type == Tone.WARNING ? RED : INK;
            int space = 0;
            if (!icon.isEmpty()) {
                space = getMessage().getString().isEmpty() ? w : 19;
                g.item(icon, x + (space - 16) / 2 + (space == w ? 0 : 2), y + (h - 16) / 2);
            }
            if (space != w) center(g, getMessage().getString(), x + space + 2, y + (h - 8) / 2, w - space - 4, color);
        }
    }
}
