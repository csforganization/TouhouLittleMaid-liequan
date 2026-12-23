package com.github.tartaricacid.touhoulittlemaid.client.gui.item;

import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.FlatColorButton;
import com.github.tartaricacid.touhoulittlemaid.network.message.FoxScrollPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.SetScrollPackage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

public class FoxScrollScreen extends Screen {
    private static final int PER_PAGE_COUNT = 5;
    private static final int ROW_STEP = 42;
    private static final int PANEL_HEIGHT = PER_PAGE_COUNT * ROW_STEP - 2;
    private static final Component TRACK = Component.translatable("gui.touhou_little_maid.fox_scroll.track");
    private final Map<String, List<FoxScrollPackage.FoxScrollData>> data;
    private int topPos;
    private int rowLeft;
    private int rowRight;
    private int rowPadding;
    private int trackX;
    private int pagerCenter;
    private String selectDim;
    private int page = 0;
    private int pageCount;

    public FoxScrollScreen(Map<String, List<FoxScrollPackage.FoxScrollData>> data) {
        super(Component.literal("Red Fox Scroll"));
        this.data = data;
        if (!this.data.isEmpty()) {
            this.selectDim = this.data.keySet().stream().findFirst().get();
        }
    }

    @Override
    protected void init() {
        this.clearWidgets();
        if (data.isEmpty()) {
            return;
        }
        // Use the same logical bounds for rendering and hit testing, including at 320×240.
        int panelWidth = Math.min(400, width - 8);
        int left = (width - panelWidth) / 2;
        int dimensionWidth = panelWidth * 3 / 8;
        pageCount = Math.ceilDiv(data.get(selectDim).size(), PER_PAGE_COUNT);
        int pagerWidth = Math.max(20, font.width(pageCount + "/" + pageCount) + 2);
        topPos = (height - PANEL_HEIGHT) / 2;
        pagerCenter = left + panelWidth - pagerWidth / 2;
        rowLeft = left + dimensionWidth + 2;
        rowRight = left + panelWidth - pagerWidth - 2;
        rowPadding = panelWidth < 400 ? 4 : 8;
        int trackWidth = Math.max(font.width(TRACK) + 8, Math.clamp(rowRight - rowLeft - 150, 40, 60));
        trackX = rowRight - rowPadding - trackWidth;
        this.addDimensionButtons(left, dimensionWidth);
        this.addPointButtons(trackWidth);
    }

    private List<FoxScrollPackage.FoxScrollData> visiblePoints() {
        var points = data.get(selectDim);
        int start = page * PER_PAGE_COUNT;
        return points.subList(start, Math.min(start + PER_PAGE_COUNT, points.size()));
    }

    private void addPointButtons(int trackWidth) {
        if (pageCount > 1) {
            addRenderableWidget(new FlatColorButton(pagerCenter - 10, topPos, 20, 20, Component.literal("↑"), b -> {
                if (page > 0) {
                    page--;
                    this.init();
                }
            }));
            addRenderableWidget(new FlatColorButton(pagerCenter - 10, topPos + PANEL_HEIGHT - 20, 20, 20, Component.literal("↓"), b -> {
                if (page + 1 < pageCount) {
                    page++;
                    this.init();
                }
            }));
        }
        int y = topPos;
        for (var info : visiblePoints()) {
            addRenderableWidget(new FlatColorButton(trackX, y + 11, trackWidth, 20, TRACK,
                    b -> ClientPlayNetworking.send(new SetScrollPackage(selectDim, info.pos()))));
            y += ROW_STEP;
        }
    }

    private void addDimensionButtons(int left, int dimensionWidth) {
        int offset = this.topPos;
        for (String dim : this.data.keySet()) {
            Component name = Component.literal(dim);
            FlatColorButton dimButton = new FlatColorButton(left, offset, dimensionWidth, 19, name, b -> {
                this.selectDim = dim;
                this.page = 0;
                this.init();
            });
            if (font.width(name) > dimensionWidth - 6) {
                int limit = dimensionWidth - 6 - font.width(CommonComponents.ELLIPSIS);
                dimButton.setMessage(Component.literal(font.plainSubstrByWidth(dim, limit)).append(CommonComponents.ELLIPSIS));
                dimButton.setTooltip(Tooltip.create(name));
            }
            if (dim.equals(this.selectDim)) {
                dimButton.setSelect(true);
            }
            this.addRenderableWidget(dimButton);
            offset = offset + 21;
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int pMouseX, int pMouseY, float pPartialTick) {
        if (this.data.isEmpty()) {
            int x = this.width / 2;
            int y = this.height / 2 - 5;
            graphics.centeredText(font, Component.translatable("gui.touhou_little_maid.fox_scroll.empty"), x, y, 0xFFFF0000);
            return;
        }
        this.renderMain(graphics, pMouseX, pMouseY);
        super.extractRenderState(graphics, pMouseX, pMouseY, pPartialTick);
    }

    private void renderMain(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        boolean inSameDim = selectDim.equals(getPlayerDimension());
        BlockPos playerPos = getPlayerPos();
        int y = topPos;
        for (var info : visiblePoints()) {
            BlockPos pos = info.pos();
            Component distance = inSameDim
                    ? Component.translatable("gui.touhou_little_maid.fox_scroll.distance.same_dimension", (int) Math.sqrt(playerPos.distSqr(pos)))
                    : Component.translatable("gui.touhou_little_maid.fox_scroll.distance.different_dimension");
            Component position = Component.translatable("gui.touhou_little_maid.fox_scroll.position", pos.toShortString());
            graphics.fill(rowLeft, y, rowRight, y + 40, 0xef58626b);
            drawLine(graphics, info.name(), y + 4, 0xFFffaa00, true, mouseX, mouseY);
            drawLine(graphics, position, y + 16, 0xFFaaaaaa, false, mouseX, mouseY);
            drawLine(graphics, distance, y + 28, 0xFFaaaaaa, false, mouseX, mouseY);
            y += ROW_STEP;
        }
        if (pageCount > 1) {
            graphics.centeredText(font, (page + 1) + "/" + pageCount, pagerCenter, topPos + PANEL_HEIGHT / 2 - 5, 0xFFaaaaaa);
        }
    }

    private void drawLine(GuiGraphicsExtractor graphics, Component text, int y, int color, boolean shadow, int mouseX, int mouseY) {
        int x = rowLeft + rowPadding;
        int limit = trackX - x - 4;
        if (font.width(text) <= limit) {
            graphics.text(font, text, x, y, color, shadow);
            return;
        }
        var prefix = font.substrByWidth(text, Math.max(0, limit - font.width(CommonComponents.ELLIPSIS)));
        var clipped = FormattedText.composite(prefix, CommonComponents.ELLIPSIS);
        graphics.text(font, Language.getInstance().getVisualOrder(clipped), x, y, color, shadow);
        if (mouseX >= x && mouseX < x + limit && mouseY >= y && mouseY < y + 10) {
            graphics.setTooltipForNextFrame(font, font.split(text, width / 2 - 16), mouseX, mouseY);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private BlockPos getPlayerPos() {
        if (Screens.getMinecraft(this).player != null) {
            return Screens.getMinecraft(this).player.blockPosition();
        }
        return BlockPos.ZERO;
    }

    @Nullable
    private String getPlayerDimension() {
        if (Screens.getMinecraft(this).player != null) {
            return Screens.getMinecraft(this).player.level.dimension().identifier().toString();
        }
        return null;
    }
}
