package com.github.tartaricacid.touhoulittlemaid.api.game.gomoku;

public enum Statue {
    IN_PROGRESS,
    WIN,
    DRAW;

    /** The same rule applies to a move on a live board and to every stone in an imported puzzle. */
    public static boolean hasFive(byte[][] board, int x, int y) {
        return board[x][y] != Point.EMPTY && (line(board, x, y, 1, 0) || line(board, x, y, 0, 1)
                || line(board, x, y, 1, 1) || line(board, x, y, 1, -1));
    }

    private static boolean line(byte[][] board, int x, int y, int dx, int dy) {
        int count = 1;
        for (int sign = -1; sign <= 1; sign += 2) {
            int i = x, j = y;
            while (true) {
                i += dx * sign;
                j += dy * sign;
                if (i < 0 || i >= board.length || j < 0 || j >= board[i].length || board[i][j] != board[x][y]) break;
                if (++count == 5) return true;
            }
        }
        return false;
    }
}
