package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.util.CChessUtil;
import com.github.tartaricacid.touhoulittlemaid.util.WChessUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/** Optional reversible suffix. The live engine owns the moves and ChessData owns the saved position. */
final class ChessHistory {
    private static final String START = "ReversibleStart";
    private static final String MOVES = "ReversibleMoves";
    private String start;

    void begin(String fen) {
        start = fen;
    }

    void save(ValueOutput output, int[] moves, int moveNum) {
        if (moveNum <= 1) return;
        output.putString(START, start);
        output.putIntArray(MOVES, Arrays.copyOfRange(moves, 1, moveNum));
    }

    static void omitFromUpdate(CompoundTag tag) {
        tag.remove(START);
        tag.remove(MOVES);
    }

    /** Never replay directly on the live position: truncated or stale history must not change the board. */
    @Nullable BoardPosition load(ValueInput input, BoardPosition.Type type, String current,
                                 int playerMoves, ChessOutcome outcome) {
        start = current;
        int[] moves = input.getIntArray(MOVES).orElse(null);
        if (moves == null || moves.length == 0) return null;
        String initial = input.getStringOr(START, "");
        BoardPosition candidate = type.decode(initial).orElse(null);
        // Only the player's moves count, and a puzzle can start on either side's turn.
        if (candidate == null || moves.length / 2 + (candidate.playerTurn() ? moves.length % 2 : 0) > playerMoves) {
            return null;
        }
        boolean matches = switch (candidate) {
            case BoardPosition.Chess c -> WChessUtil.replay(c.position(), moves) && current.equals(c.position().toFen())
                    && ChessOutcome.evaluate(c.position()).equals(outcome);
            case BoardPosition.Xiangqi c -> CChessUtil.replay(c.position(), moves) && current.equals(c.position().toFen())
                    && ChessOutcome.evaluate(c.position()).equals(outcome);
            case BoardPosition.Gomoku ignored -> false;
        };
        if (!matches) return null;
        start = initial;
        return candidate;
    }
}
