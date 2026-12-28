package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.api.game.chess.Position;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.network.message.WChessToClientPackage;
import com.github.tartaricacid.touhoulittlemaid.util.WChessUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.UUID;

public class BlockEntityWChess extends BlockEntityBoard {
    private static final String CHESS_DATA = "ChessData";
    private static final String CHESS_COUNTER = "ChessCounter";
    private static final String SELECT_CHESS_POINT = "SelectChessPoint";

    // 棋局数据
    private Position chessData;
    private final ChessHistory history = new ChessHistory();

    // 回合计数器
    private int chessCounter = 0;
    // 当前选中的棋子
    private int selectChessPoint = 0;
    private ChessOutcome outcome = ChessOutcome.PLAYING;

    public BlockEntityWChess(BlockPos pos, BlockState blockState) {
        super(InitBlocks.WCHESS_BE, pos, blockState);
        this.chessData = new Position();
        reset();
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putString(CHESS_DATA, chessData.toFen());
        history.save(output, chessData.mvList, chessData.moveNum);
        output.putInt(CHESS_COUNTER, chessCounter);
        output.putInt(SELECT_CHESS_POINT, selectChessPoint);
        outcome.save(output);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        chessCounter = input.getIntOr(CHESS_COUNTER, 0);
        selectChessPoint = input.getIntOr(SELECT_CHESS_POINT, 0);
        String fen = input.getStringOr(CHESS_DATA, WChessUtil.INIT);
        outcome = ChessOutcome.load(input);
        if (history.load(input, BoardPosition.Type.CHESS, fen, chessCounter, outcome) instanceof BoardPosition.Chess game) {
            chessData = game.position();
        } else {
            recoverBoard(input);
        }
    }

    @Override
    protected WChessToClientPackage searchRequest(UUID id, EntityMaid maid) {
        return new WChessToClientPackage(getBlockPos(), chessData.toFen(), id);
    }

    @Override
    protected boolean applyPosition(BoardPosition position) {
        if (!(position instanceof BoardPosition.Chess game)) return false;
        this.chessData = game.position();
        resetFlags();
        return true;
    }

    @Override
    public void reset() {
        match().clear(false);
        this.chessData.fromFen(WChessUtil.INIT);
        resetFlags();
    }

    private void resetFlags() {
        cancelSearch();
        history.begin(chessData.toFen());
        this.chessCounter = 0;
        this.selectChessPoint = 0;
        this.outcome = ChessOutcome.PLAYING;
    }

    public Position getChessData() {
        return chessData;
    }

    public boolean isCheckmate() {
        return outcome.noMoves() && chessData.inCheck();
    }

    public boolean isStalemate() {
        return outcome.noMoves() && !chessData.inCheck();
    }

    public boolean isGameOver() {
        return outcome.ended();
    }

    public void finishMove(int dst, int movedPiece) {
        cancelSearch();
        if (chessData.captured() || Position.PIECE_TYPE(movedPiece) == Position.PIECE_PAWN) {
            chessData.setIrrev();
            history.begin(chessData.toFen());
        }
        selectChessPoint = dst;
        outcome = ChessOutcome.evaluate(chessData);
    }

    public boolean isPlayerTurn() {
        return WChessUtil.isPlayer(this.chessData);
    }

    public int getChessCounter() {
        return chessCounter;
    }

    public void addChessCounter() {
        this.chessCounter += 1;
    }

    public int getSelectChessPoint() {
        return selectChessPoint;
    }

    public void setSelectChessPoint(int selectChessPoint) {
        this.selectChessPoint = selectChessPoint;
    }

    public boolean isRepeat() {
        return outcome.repeat();
    }

    public boolean isMoveNumberLimit() {
        return outcome.limit();
    }
}
