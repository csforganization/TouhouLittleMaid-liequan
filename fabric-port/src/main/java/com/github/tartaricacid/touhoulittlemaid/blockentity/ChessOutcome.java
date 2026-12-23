package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.util.CChessUtil;
import com.github.tartaricacid.touhoulittlemaid.util.WChessUtil;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** The three existing save flags, with identical adjudication after a live move or a validated replay. */
record ChessOutcome(boolean noMoves, boolean limit, boolean repeat) {
    static final ChessOutcome PLAYING = new ChessOutcome(false, false, false);

    static ChessOutcome evaluate(com.github.tartaricacid.touhoulittlemaid.api.game.chess.Position position) {
        return result(position.isMate(), WChessUtil.reachMoveLimit(position), WChessUtil.isRepeat(position));
    }

    static ChessOutcome evaluate(com.github.tartaricacid.touhoulittlemaid.api.game.xqwlight.Position position) {
        return result(position.isMate(), CChessUtil.reachMoveLimit(position), CChessUtil.isRepeat(position));
    }

    private static ChessOutcome result(boolean noMoves, boolean limit, boolean repeat) {
        return new ChessOutcome(noMoves, !noMoves && limit, !noMoves && !limit && repeat);
    }

    boolean ended() {
        return noMoves || limit || repeat;
    }

    static ChessOutcome load(ValueInput input) {
        // Checkmate historically means no legal moves, including stalemate in western chess.
        return new ChessOutcome(input.getBooleanOr("Checkmate", false), input.getBooleanOr("MoveNumberLimit", false),
                input.getBooleanOr("Repeat", false));
    }

    void save(ValueOutput output) {
        output.putBoolean("Checkmate", noMoves);
        output.putBoolean("MoveNumberLimit", limit);
        output.putBoolean("Repeat", repeat);
    }
}
