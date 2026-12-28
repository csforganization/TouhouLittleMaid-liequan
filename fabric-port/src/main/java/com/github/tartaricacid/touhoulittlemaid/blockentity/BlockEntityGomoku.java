package com.github.tartaricacid.touhoulittlemaid.blockentity;

import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Statue;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.network.message.GomokuClientPackage;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;

public class BlockEntityGomoku extends BlockEntityBoard {
    private static final String CHESS_DATA = "ChessData";
    private static final String STATUE = "Statue";
    private static final String PLAYER_TURN = "PlayerTurn";
    private static final String CHESS_COUNTER = "ChessCounter";
    private static final String LATEST_CHESS_POINT = "LatestChessPoint";

    private byte[][] chessData = new byte[15][15];
    private int statue = Statue.IN_PROGRESS.ordinal();
    private boolean playerTurn = true;
    private int chessCounter = 0;
    private Point latestChessPoint = Point.NULL;

    public BlockEntityGomoku(BlockPos pos, BlockState blockState) {
        super(InitBlocks.GOMOKU_BE, pos, blockState);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        output.store(CHESS_DATA, ChessData.CODEC, new ChessData(chessData));
        output.putInt(STATUE, this.statue);
        output.putBoolean(PLAYER_TURN, this.playerTurn);
        output.putInt(CHESS_COUNTER, this.chessCounter);
        Point.toTag(this.latestChessPoint, output.child(LATEST_CHESS_POINT));
        super.saveAdditional(output);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var raw = LegacyRecord.source(input);
        if (raw != null && !validData(raw)) {
            recoverBoard(input);
            return;
        }
        this.chessData = new byte[15][15];
        input.read(CHESS_DATA, ChessData.CODEC).ifPresent(data -> this.chessData = data.grid);
        this.statue = input.getIntOr(STATUE, Statue.IN_PROGRESS.ordinal());
        this.playerTurn = input.getBooleanOr(PLAYER_TURN, true);
        this.chessCounter = input.getIntOr(CHESS_COUNTER, 0);
        this.latestChessPoint = input.child(LATEST_CHESS_POINT).map(Point::fromTag).orElse(Point.NULL);
    }

    private static boolean validData(CompoundTag raw) {
        if (raw.contains(CHESS_COUNTER) && !LegacyRecord.integer(raw.get(CHESS_COUNTER), 0, ChessData.TOTAL_SIZE)
                || raw.contains(STATUE) && !LegacyRecord.integer(raw.get(STATUE), 0, Statue.values().length - 1)
                || raw.contains(PLAYER_TURN) && !LegacyRecord.integer(raw.get(PLAYER_TURN), 0, 1)) return false;
        if (raw.get(CHESS_DATA) instanceof ByteArrayTag bytes) {
            if (bytes.size() != ChessData.TOTAL_SIZE) return false;
            for (byte cell : bytes.getAsByteArray()) if (cell < Point.EMPTY || cell > Point.WHITE) return false;
        } else if (raw.get(CHESS_DATA) instanceof ListTag list) {
            if (list.size() != ChessData.TOTAL_SIZE) return false;
            for (var cell : list) if (!LegacyRecord.integer(cell, Point.EMPTY, Point.WHITE)) return false;
        } else if (raw.contains(CHESS_DATA)) return false;
        if (!raw.contains(LATEST_CHESS_POINT)) return true;
        if (!(raw.get(LATEST_CHESS_POINT) instanceof CompoundTag point)) return false;
        if (!LegacyRecord.integer(point.get("x"), -1, ChessData.SIZE - 1)
                || !LegacyRecord.integer(point.get("y"), -1, ChessData.SIZE - 1)
                || !LegacyRecord.integer(point.get("type"), Point.EMPTY, Point.WHITE)) return false;
        int x = point.getIntOr("x", -1);
        int y = point.getIntOr("y", -1);
        return x >= 0 && y >= 0 || x == -1 && y == -1 && point.getIntOr("type", -1) == Point.EMPTY;
    }

    @Override
    protected boolean applyPosition(BoardPosition position) {
        if (!(position instanceof BoardPosition.Gomoku game)) return false;
        cancelSearch();
        chessData = game.board();
        chessCounter = game.turns();
        latestChessPoint = game.latest();
        playerTurn = game.playerTurn();
        setStatue(Statue.IN_PROGRESS);
        return true;
    }

    @Override
    protected GomokuClientPackage searchRequest(UUID id, EntityMaid maid) {
        return new GomokuClientPackage(getBlockPos(), chessData, latestChessPoint, maid.getGameManager().getGomokuWinCount(), id);
    }

    @Override
    public void reset() {
        match().clear(false);
        cancelSearch();
        this.chessData = new byte[15][15];
        this.statue = Statue.IN_PROGRESS.ordinal();
        this.playerTurn = true;
        this.chessCounter = 0;
        this.latestChessPoint = Point.NULL;
    }

    public byte[][] getChessData() {
        return chessData;
    }

    public void setChessData(List<byte[]> arrayList) {
        cancelSearch();
        for (int i = 0; i < arrayList.size(); i++) {
            this.chessData[i] = arrayList.get(i);
        }
    }

    public void setChessData(int x, int y, int type) {
        cancelSearch();
        this.chessData[x][y] = (byte) type;
        this.latestChessPoint = new Point(x, y, type);
        this.chessCounter += 1;
    }

    // 调试功能，铺满棋盘，只剩三个位置
    public void clickWithDebug() {
        match().clear(true);
        cancelSearch();
        byte[][] drawBoard = new byte[15][15];
        for (int x = 0; x < 15; x++) {
            boolean blackFirst = (x / 2) % 2 == 0;
            for (int y = 0; y < 15; y++) {
                // 14,(12-14) 留空
                if (x == 14 && 12 <= y) {
                    drawBoard[x][y] = Point.EMPTY;
                    continue;
                }
                // 奇偶交替填充，避免出现五连
                if (blackFirst) {
                    drawBoard[x][y] = (y % 2 == 0) ? (byte) Point.BLACK : (byte) Point.WHITE;
                } else {
                    drawBoard[x][y] = (y % 2 == 0) ? (byte) Point.WHITE : (byte) Point.BLACK;
                }
            }
        }
        this.chessData = drawBoard;
        this.latestChessPoint = new Point(14, 10, Point.WHITE);
        this.chessCounter = 15 * 15 - 3;
        this.statue = Statue.IN_PROGRESS.ordinal();
        this.playerTurn = true;
    }

    @Override
    public boolean isGameOver() {
        return getStatue() != Statue.IN_PROGRESS;
    }

    public boolean isPlayerTurn() {
        return playerTurn;
    }

    public void setPlayerTurn(boolean playerTurn) {
        this.playerTurn = playerTurn;
    }

    public void setStatue(Statue statue) {
        this.statue = statue.ordinal();
    }

    public Statue getStatue() {
        return Statue.values()[Mth.clamp(statue, 0, Statue.values().length - 1)];
    }

    public int getChessCounter() {
        return chessCounter;
    }

    public Point getLatestChessPoint() {
        return latestChessPoint;
    }

    private record ChessData(byte[][] grid) {
        private static final int SIZE = 15;
        private static final int TOTAL_SIZE = SIZE * SIZE;

        private static final Codec<ChessData> CODEC = Codec.BYTE_BUFFER.xmap(
                buffer -> {
                    byte[] bytes = new byte[TOTAL_SIZE];
                    if (buffer.remaining() == TOTAL_SIZE) buffer.get(bytes);

                    byte[][] grid = new byte[SIZE][SIZE];
                    for (int i = 0; i < TOTAL_SIZE; i++) {
                        grid[i / SIZE][i % SIZE] = bytes[i];
                    }
                    return new ChessData(grid);
                },
                data -> {
                    byte[] flattened = new byte[TOTAL_SIZE];
                    for (int x = 0; x < SIZE; x++) {
                        System.arraycopy(data.grid[x], 0, flattened, x * 15, SIZE);
                    }
                    return ByteBuffer.wrap(flattened);
                }
        );
    }
}
