package com.github.tartaricacid.touhoulittlemaid.client.tooltip;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.util.CChessUtil;
import com.github.tartaricacid.touhoulittlemaid.util.WChessUtil;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.resources.Identifier;

import static com.github.tartaricacid.touhoulittlemaid.util.GuiTools.guiBlit;
import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

public record ClientBoardStateTooltip(BoardPosition position) implements ClientTooltipComponent {
    private static final Identifier GOMOKU = modLoc("textures/gui/gomoku.png");
    private static final Identifier XIANGQI = modLoc("textures/gui/xiangqi.png");
    private static final Identifier CHESS = modLoc("textures/gui/chess.png");

    @Override
    public int getWidth(Font font) {
        return switch (position) {
            case BoardPosition.Gomoku ignored -> 76;
            case BoardPosition.Xiangqi ignored -> 115;
            case BoardPosition.Chess ignored -> 102;
        };
    }

    @Override
    public int getHeight(Font font) {
        return switch (position) {
            case BoardPosition.Gomoku ignored -> 80;
            case BoardPosition.Xiangqi ignored -> 132;
            case BoardPosition.Chess ignored -> 108;
        };
    }

    @Override
    public void extractImage(Font font, int x, int y, int width, int height, GuiGraphicsExtractor graphics) {
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        if (!(position instanceof BoardPosition.Xiangqi)) pose.scale(0.5f, 0.5f);
        switch (position) {
            case BoardPosition.Gomoku game -> gomoku(graphics, game.board());
            case BoardPosition.Xiangqi game -> xiangqi(graphics, game.position().squares);
            case BoardPosition.Chess game -> chess(graphics, game.position().squares);
        }
        pose.popMatrix();
    }

    private static void gomoku(GuiGraphicsExtractor graphics, byte[][] board) {
        guiBlit(graphics, GOMOKU, 0, 0, 0, 0, 151, 151);
        for (int x = 0; x < 15; x++) {
            for (int y = 0; y < 15; y++) {
                if (board[x][y] == Point.EMPTY) continue;
                int v = board[x][y] == Point.BLACK ? 151 : 160;
                guiBlit(graphics, GOMOKU, 1 + x * 10, 1 + y * 10, 0, v, 9, 9);
            }
        }
    }

    private static void xiangqi(GuiGraphicsExtractor graphics, byte[] squares) {
        // Half-resolution atlas coordinates. Leave a pixel for pieces centered on the outer lines.
        guiBlit(graphics, XIANGQI, 1, 1, 0, 0, 113, 126);
        for (int y = 0; y < 10; y++) {
            for (int x = 0; x < 9; x++) {
                byte piece = CChessUtil.piecesIndex(x + 3, y + 3, squares);
                if (piece == 0) continue;
                int v = CChessUtil.isRed(piece) ? 126 : 137;
                guiBlit(graphics, XIANGQI, x * 13, y * 13, (piece & 7) * 11, v, 11, 11);
            }
        }
    }

    private static void chess(GuiGraphicsExtractor graphics, byte[] squares) {
        guiBlit(graphics, CHESS, 0, 0, 0, 0, 204, 204);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                byte piece = WChessUtil.piecesIndex(x + 4, y, squares);
                if (piece == 0) continue;
                int v = WChessUtil.isWhite(piece) ? 204 : 228;
                guiBlit(graphics, CHESS, 6 + x * 24, 6 + y * 24, (piece & 7) * 24, v, 24, 24);
            }
        }
    }
}
