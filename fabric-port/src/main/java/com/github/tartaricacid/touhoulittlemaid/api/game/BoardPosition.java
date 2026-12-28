package com.github.tartaricacid.touhoulittlemaid.api.game;

import com.github.tartaricacid.touhoulittlemaid.api.game.chess.Position;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Statue;

import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** A fresh, detached position for one preview or placement, never a live board or a cached engine. */
public sealed interface BoardPosition {
    int MAX_LENGTH = 1024;

    record Gomoku(byte[][] board, int turns, Point latest) implements BoardPosition {}
    record Xiangqi(com.github.tartaricacid.touhoulittlemaid.api.game.xqwlight.Position position) implements BoardPosition {}
    record Chess(Position position) implements BoardPosition {}

    default boolean playerTurn() {
        return switch (this) {
            case Gomoku game -> game.turns % 2 == 0;
            case Xiangqi game -> game.position.sdPlayer == 0;
            case Chess game -> game.position.sdPlayer == 0;
        };
    }

    enum Type {
        GOMOKU, XIANGQI, CHESS;

        private static final Pattern POINTS = Pattern.compile("([A-Za-z0-9_-]+=*),([0-9]{1,3}),([0-9]{1,2})_([0-9]{1,2})");

        public Optional<BoardPosition> decode(String data) {
            if (data == null || data.isBlank() || data.length() > MAX_LENGTH) {
                return Optional.empty();
            }
            return Optional.ofNullable(this == GOMOKU ? decodeGomoku(data) : decodeFen(data));
        }

        private static Gomoku decodeGomoku(String data) {
            var parts = POINTS.matcher(data.replaceAll("\\s", ""));
            if (!parts.matches()) return null;
            int turns = Integer.parseInt(parts.group(2));
            int x = Integer.parseInt(parts.group(3));
            int y = Integer.parseInt(parts.group(4));
            if (turns < 1 || turns >= 225 || x >= 15 || y >= 15) return null;

            // Forge uses two uncompressed planes of 225 bytes, indexed x * 15 + y.
            byte[] planes = new byte[451];
            try (Inflater inflater = new Inflater()) {
                inflater.setInput(Base64.getUrlDecoder().decode(parts.group(1)));
                if (inflater.inflate(planes) != 450 || !inflater.finished() || inflater.getRemaining() != 0) return null;
            } catch (IllegalArgumentException | DataFormatException invalid) {
                return null;
            }

            byte[][] board = new byte[15][15];
            int black = 0;
            int white = 0;
            for (int i = 0; i < 225; i++) {
                int b = planes[i];
                int w = planes[i + 225];
                if (b < 0 || w < 0 || b + w > 1) return null;
                board[i / 15][i % 15] = (byte) (b * Point.BLACK + w * Point.WHITE);
                black += b;
                white += w;
            }
            if (black != (turns + 1) / 2 || white != turns / 2) return null;
            if (board[x][y] != (black == white ? Point.WHITE : Point.BLACK)) return null;
            // The recorded last move need not be part of the winning line.
            for (int i = 0; i < 225; i++) {
                if (Statue.hasFive(board, i / 15, i % 15)) return null;
            }
            return new Gomoku(board, turns, new Point(x, y, board[x][y]));
        }

        private BoardPosition decodeFen(String data) {
            return readFen(data, false);
        }

        /** 已结束的棋局和旧摆盘也要能还原。不对存档局面尝试走子或重新判胜。 */
        public Optional<BoardPosition> restore(String data) {
            if (this == GOMOKU || data == null || data.length() > MAX_LENGTH) return Optional.empty();
            return Optional.ofNullable(readFen(data, true));
        }

        private BoardPosition readFen(String data, boolean saved) {
            String[] fields = data.strip().split("\\s+");
            if (fields.length != 1 && fields.length != 2 && fields.length != 4 && fields.length != 6) return null;
            String side = fields.length > 1 ? fields[1] : "w";
            if (!side.equals("w") && !side.equals("b")) return null;
            if (fields.length == 6 && (!fields[4].matches("[0-9]+") || !fields[5].matches("[1-9][0-9]*"))) return null;
            String layout = fields[0];
            if (this == XIANGQI) {
                layout = layout.replace('E', 'B').replace('e', 'b').replace('H', 'N').replace('h', 'n');
            }
            if (!validRanks(layout, saved)) return null;
            String castle = fields.length >= 4 ? fields[2] : "-";
            String target = fields.length >= 4 ? fields[3] : "-";
            String fen = layout + " " + side;
            if (this == XIANGQI) {
                if (!castle.equals("-") || !target.equals("-")) return null;
                var pos = new com.github.tartaricacid.touhoulittlemaid.api.game.xqwlight.Position();
                pos.fromFen(fen);
                if (!fen.equals(pos.toFen())) return null;
                if (saved) return new Xiangqi(pos);
                // The side that just moved cannot have left its own king in check.
                pos.changeSide();
                if (pos.checked()) return null;
                pos.changeSide();
                return pos.isMate() ? null : new Xiangqi(pos);
            }
            if (!castle.matches("-|K?Q?k?q?") || !target.matches(side.equals("w") ? "-|[a-h]6" : "-|[a-h]3")) return null;
            fen += " " + castle + " " + target;
            Position pos = new Position();
            pos.fromFen(fen);
            // The engine silently drops invalid castling rights, pawns or en passant targets.
            if (!fen.equals(pos.toFen())) return null;
            int ep = pos.enPassantSquare();
            if (ep != 0 && (pos.squares[ep] != 0 || pos.squares[ep - Position.FORWARD_DELTA(pos.sdPlayer)]
                    != Position.OPP_SIDE_TAG(pos.sdPlayer) + Position.PIECE_PAWN)) return null;
            if (saved) return new Chess(pos);
            pos.changeSide();
            if (pos.checked()) return null;
            pos.changeSide();
            return pos.isMate() ? null : new Chess(pos);
        }

        private boolean validRanks(String layout, boolean saved) {
            boolean xiangqi = this == XIANGQI;
            int width = xiangqi ? 9 : 8;
            String[] ranks = layout.split("/", -1);
            if (ranks.length != (xiangqi ? 10 : 8)) return false;
            String pieces = xiangqi ? "KABNRCPkabnrcp" : "KQRBNPkqrbnp";
            int[] counts = new int[128];
            int[] sides = new int[2];
            for (int row = 0; row < ranks.length; row++) {
                int column = 0;
                for (char piece : ranks[row].toCharArray()) {
                    if (piece >= '1' && piece <= '9') {
                        column += piece - '0';
                        continue;
                    }
                    if (pieces.indexOf(piece) < 0 || ++sides[piece < 'a' ? 0 : 1] > 16) return false;
                    int count = ++counts[piece];
                    if (xiangqi) {
                        if (!saved && count > (piece == 'P' || piece == 'p' ? 5 : 2)) return false;
                        if (!xiangqiSquare(piece, column, row)) return false;
                    } else if ((piece == 'P' || piece == 'p') && (row == 0 || row == 7 || count > 8)) return false;
                    column++;
                }
                if (column != width) return false;
            }
            return counts['k'] == 1 && counts['K'] == 1;
        }

        // The engine assumes advisors and elephants cannot attack the opposing king.
        private static boolean xiangqiSquare(char piece, int file, int row) {
            int rank = Character.isUpperCase(piece) ? 9 - row : row;
            return switch (Character.toLowerCase(piece)) {
                case 'k' -> rank <= 2 && file >= 3 && file <= 5;
                case 'a' -> rank == 1 ? file == 4 : (rank == 0 || rank == 2) && (file == 3 || file == 5);
                case 'b' -> rank == 2 ? file % 4 == 0 : (rank == 0 || rank == 4) && (file == 2 || file == 6);
                case 'p' -> rank >= 5 || rank >= 3 && file % 2 == 0;
                default -> true;
            };
        }
    }
}
