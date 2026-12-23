package com.github.tartaricacid.touhoulittlemaid.entity.ai.brain;

import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.AIService;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Statue;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.ZhiZhangAIService;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;

public final class MaidGomokuAI {
    public static final AIService EASY = new ZhiZhangAIService(new AIService.AIConfig(1, 10, false, 0, 6));
    public static final AIService NORMAL = new ZhiZhangAIService(new AIService.AIConfig(4, 10, false, 0, 6));
    public static final AIService HARD = new ZhiZhangAIService(new AIService.AIConfig(6, 10, false, 1, 8));
    public static final AIService HELL = new ZhiZhangAIService(new AIService.AIConfig(8, 10, false, 1, 10));
    public static final String GOMOKU = "Gomoku";
    public static final int EASY_COUNT = 2;
    public static final int NORMAL_COUNT = 8;
    public static final int HARD_COUNT = 24;

    public static int getRank(EntityMaid maid) {
        int maidCount = maid.getGameManager().getGomokuWinCount();
        if (maidCount <= EASY_COUNT) {
            return 1;
        } else if (maidCount <= NORMAL_COUNT) {
            return 2;
        } else if (maidCount <= HARD_COUNT) {
            return 3;
        } else {
            return 4;
        }
    }

    public static AIService getService(int winCount) {
        if (winCount <= EASY_COUNT) {
            return EASY;
        } else if (winCount <= NORMAL_COUNT) {
            return NORMAL;
        } else if (winCount <= HARD_COUNT) {
            return HARD;
        } else {
            return HELL;
        }
    }

    /**
     * 获取棋局状态
     */
    public static Statue getStatue(byte[][] chessData, Point point) {
        if (Statue.hasFive(chessData, point.x, point.y)) {
            return Statue.WIN;
        }

        // 判断棋盘是否已满
        for (byte[] row : chessData) {
            for (byte stone : row) {
                if (stone == Point.EMPTY) return Statue.IN_PROGRESS;
            }
        }

        return Statue.DRAW;
    }
}
