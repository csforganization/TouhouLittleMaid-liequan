package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.game.chess.Position;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityBoard;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityCChess;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityWChess;
import com.github.tartaricacid.touhoulittlemaid.util.CChessUtil;
import com.github.tartaricacid.touhoulittlemaid.util.WChessUtil;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.Arrays;

/** Console-only fixture. Move real block entities, save the chunk, then continue in a new server JVM. */
public final class BoardHistoryProbe implements DedicatedServerModInitializer {
    // Independent knight loops of 6 and 10 turns. The same position returns every 60 plies,
    // so neither game can reach its repetition threshold before its move limit.
    private static final int[] WHITE = {0, 33, 2, 35, 4, 18};
    private static final int[] BLACK = {0, 33, 2, 16, 34, 3, 17, 35, 4, 18};

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> {
            for (String phase : new String[]{"prepare", "resume"}) {
                dispatcher.register(Commands.literal("tlm_history_" + phase).requires(source -> source.getEntity() == null)
                        .executes(ctx -> {
                            try {
                                run(ctx.getSource().getLevel(), phase.equals("prepare"));
                                System.out.println("TLM_HISTORY PASS " + phase);
                                return 1;
                            } catch (RuntimeException ex) {
                                ex.printStackTrace();
                                System.out.println("TLM_HISTORY FAIL " + ex);
                                return 0;
                            }
                        }));
            }
        });
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException(what);
    }

    private static void play(BlockEntityBoard board, int move) {
        if (board instanceof BlockEntityWChess w) {
            var p = w.getChessData();
            int pc = p.squares[Position.SRC(move)];
            check(!w.isGameOver() && WChessUtil.legalMove(p, move) && p.makeMove(move), "western " + move + " " + p.toFen());
            if (!w.isPlayerTurn()) w.addChessCounter();
            w.finishMove(Position.DST(move), pc);
        } else {
            var c = (BlockEntityCChess) board;
            var p = c.getChessData();
            check(!c.isGameOver() && CChessUtil.legalMove(p, move) && p.makeMove(move), "chinese " + move + " " + p.toFen());
            if (!c.isPlayerTurn()) c.addChessCounter();
            c.finishMove(move >> 8);
        }
    }

    private static int knight(int ply, boolean west, boolean shortLoop) {
        boolean white = ply % 2 == 0;
        int[] loop = white ? WHITE : BLACK;
        int n = shortLoop ? 2 : loop.length;
        int source = square(loop[ply / 2 % n], west, white);
        int dest = square(loop[(ply / 2 + 1) % n], west, white);
        return source + (dest << (west ? 7 : 8));
    }

    private static int square(int offset, boolean west, boolean white) {
        if (!white) return (west ? 4 : 51) + offset;
        return west ? 116 - (offset & 0xf0) + (offset & 15) : 203 - offset;
    }

    private static CompoundTag roundTrip(ServerLevel level, BlockEntityBoard board, CompoundTag tag) {
        BlockEntityBoard copy = board instanceof BlockEntityWChess
                ? new BlockEntityWChess(board.getBlockPos(), board.getBlockState())
                : new BlockEntityCChess(board.getBlockPos(), board.getBlockState());
        copy.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        return copy.saveCustomOnly(level.registryAccess());
    }

    private static void damaged(ServerLevel level, BlockEntityBoard board, CompoundTag saved) {
        int[] moves = saved.getIntArray("ReversibleMoves").orElseThrow();
        for (String test : new String[]{"legacy", "wrong target", "bad start", "oversize", "invalid move",
                "wrong counter", "Repeat", "MoveNumberLimit", "Checkmate"}) {
            CompoundTag tag = saved.copy();
            switch (test) {
                case "legacy" -> { tag.remove("ReversibleStart"); tag.remove("ReversibleMoves"); }
                case "wrong target" -> tag.putIntArray("ReversibleMoves", Arrays.copyOf(moves, 3));
                case "bad start" -> tag.putString("ReversibleStart", "?");
                case "oversize" -> tag.putIntArray("ReversibleMoves", new int[4096]);
                case "invalid move" -> tag.putIntArray("ReversibleMoves", new int[]{moves[0], Integer.MAX_VALUE});
                case "wrong counter" -> tag.putInt("ChessCounter", 0);
                default -> tag.putBoolean(test, true);
            }
            var roundTrip = roundTrip(level, board, tag);
            tag.remove("ReversibleStart");
            tag.remove("ReversibleMoves");
            check(roundTrip.equals(tag), "bad fallback " + test + " " + roundTrip);
        }
        if (board instanceof BlockEntityCChess) {
            var raw = board.getUpdateTag(level.registryAccess());
            raw.putString("ChessData", "R3k4/1R7/2R6/3R5/4R4/5R3/6R2/7R1/8R/3K5 w");
            check(roundTrip(level, board, raw).equals(raw), "legacy load must not generate moves on raw data");
        }
    }

    private static void run(ServerLevel level, boolean prepare) {
        var lookup = level.registryAccess();
        for (boolean west : new boolean[]{true, false}) {
            for (boolean repeat : new boolean[]{true, false}) {
                var pos = new BlockPos(west ? 4 : 8, 80, repeat ? 4 : 8);
                var board = (BlockEntityBoard) level.getBlockEntity(pos);
                int limit = repeat ? (west ? 8 : 12) : (west ? 100 : 60);
                int split = repeat ? 4 : limit - 1;
                for (int i = prepare ? 0 : split; i < (prepare ? split : limit); i++) {
                    int n = west ? ((BlockEntityWChess) board).getChessData().moveNum
                            : ((BlockEntityCChess) board).getChessData().moveNum;
                    check(n == i + 1, "lost history " + pos + " expected " + (i + 1) + " got " + n);
                    play(board, knight(i, west, repeat));
                }
                int[] expected = new int[prepare ? split : limit];
                for (int i = 0; i < expected.length; i++) expected[i] = knight(i, west, repeat);
                var saved = board.saveCustomOnly(lookup);
                var update = board.getUpdateTag(lookup);
                check(!update.contains("ReversibleStart") && !update.contains("ReversibleMoves"), "history sent to client");
                check(Arrays.equals(saved.getIntArray("ReversibleMoves").orElseThrow(), expected), "wrong sequence");
                check(roundTrip(level, board, saved).equals(saved), "lost valid history " + pos);
                if (prepare && repeat) damaged(level, board, saved);
                boolean ended = west ? ((BlockEntityWChess) board).isGameOver() : ((BlockEntityCChess) board).isGameOver();
                boolean repeated = west ? ((BlockEntityWChess) board).isRepeat() : ((BlockEntityCChess) board).isRepeat();
                boolean limited = west ? ((BlockEntityWChess) board).isMoveNumberLimit() : ((BlockEntityCChess) board).isMoveNumberLimit();
                check(ended != prepare && repeated == (!prepare && repeat) && limited == (!prepare && !repeat), "wrong ending " + saved);
                System.out.println("TLM_BOARD_HISTORY " + (west ? "chess" : "xiangqi") + " plies=" + expected.length
                        + " repeat=" + repeated + " limit=" + limited + " fen=" + saved.getStringOr("ChessData", ""));
                board.refresh();
            }
        }
        var draw = (BlockEntityWChess) level.getBlockEntity(new BlockPos(12, 80, 4));
        var mate = (BlockEntityWChess) level.getBlockEntity(new BlockPos(12, 80, 8));
        if (prepare) {
            play(draw, Position.PARSE_MOVE("b5b6"));
            play(mate, Position.PARSE_MOVE("b5b7"));
            draw.refresh();
            mate.refresh();
        }
        check(draw.isGameOver() && draw.isStalemate() && !draw.isCheckmate() && !draw.isRepeat()
                && !draw.isMoveNumberLimit() && mate.isCheckmate() && !mate.isStalemate(), "Qb6 / Qb7#");
        var w = (BlockEntityWChess) level.getBlockEntity(new BlockPos(4, 80, 12));
        var c = (BlockEntityCChess) level.getBlockEntity(new BlockPos(8, 80, 12));
        if (prepare) {
            for (String move : new String[]{"g1f3", "b8c6", "e2e4"}) play(w, Position.PARSE_MOVE(move));
            check(w.getChessData().moveNum == 1 && !w.saveCustomOnly(lookup).contains("ReversibleMoves"), "pawn reset");
            play(w, Position.PARSE_MOVE("g8f6"));
            play(c, 196 + (165 << 8));
            play(c, 90 + (202 << 8));
            check(c.getChessData().moveNum == 1 && !c.saveCustomOnly(lookup).contains("ReversibleMoves"), "capture reset");
            play(c, 165 + (196 << 8));
            w.refresh();
            c.refresh();
        }
        check(w.getChessData().moveNum == 2 && c.getChessData().moveNum == 2, "wrong suffix after irreversible move");
        System.out.println("TLM_BOARD_HISTORY Qb6=stalemate Qb7=mate pawn/capture suffix=1" + (prepare ? " fallback cases=18 + raw nine rooks" : ""));
    }
}
