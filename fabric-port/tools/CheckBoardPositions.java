import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition;
import com.github.tartaricacid.touhoulittlemaid.api.game.BoardPosition.Type;
import com.github.tartaricacid.touhoulittlemaid.api.game.chess.Position;
import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Statue;
import com.github.tartaricacid.touhoulittlemaid.util.CChessUtil;
import com.github.tartaricacid.touhoulittlemaid.util.WChessUtil;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Run with -ea from the repository root against the built Fabric classes and their dependencies. */
public class CheckBoardPositions {
    private static int rejected;

    public static void main(String[] args) throws Exception {
        if (!CheckBoardPositions.class.desiredAssertionStatus()) throw new IllegalStateException("Use -ea");
        for (Type type : Type.values()) {
            String name = "data/touhou_little_maid/board_states/" + type.name().toLowerCase(Locale.ROOT) + ".json";
            JsonArray source = JsonParser.parseString(Files.readString(Path.of("src/main/resources", name))).getAsJsonArray();
            JsonArray port;
            try (var input = CheckBoardPositions.class.getResourceAsStream("/" + name)) {
                port = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonArray();
            }
            assert source.size() == 5 && port.size() == 5;
            for (int i = 0; i < source.size(); i++) {
                var entry = source.get(i).getAsJsonObject();
                String original = entry.get("data").getAsString();
                if (type == Type.XIANGQI && i == 2) entry.addProperty("data", original.replaceFirst("^49/", "9/"));
                assert entry.equals(port.get(i));
                String data = entry.get("data").getAsString();
                BoardPosition parsed = type.decode(data).orElseThrow(() -> new AssertionError(data));
                for (Type other : Type.values()) if (type != other) reject(other, data);
                switch (parsed) {
                    case BoardPosition.Gomoku game -> checkGomoku(original, game);
                    case BoardPosition.Chess game -> {
                        Position ref = new Position();
                        ref.fromFen(original);
                        assert game.position().sdPlayer == ref.sdPlayer && Arrays.equals(game.position().squares, ref.squares);
                        assert !game.position().isMate();
                    }
                    case BoardPosition.Xiangqi game -> {
                        var ref = new com.github.tartaricacid.touhoulittlemaid.api.game.xqwlight.Position();
                        ref.fromFen(original);
                        assert game.position().sdPlayer == ref.sdPlayer && Arrays.equals(game.position().squares, ref.squares);
                        assert !game.position().isMate();
                    }
                }
            }
            System.out.println("PASS: " + type + " 5/5 layouts, side to move and metadata");
            reject(type, null, "", "   ", "a".repeat(1025));
        }
        checkBadPlanes();
        checkFive();
        checkRepetition();
        String layout = "8/8/2k5/8/8/5NB1/4K3/8";
        reject(Type.CHESS, layout + " x", layout + " w K -", layout + " w KKK -", layout + " b - i6",
                layout + " w - h6", layout + " b - a9 0 1", layout + " w - - -1 0", layout + " w -",
                layout.replace('B', 'A'), layout.replace('N', 'K'), layout.replace('k', '1'), layout + "/8",
                "P7" + layout.substring(1), "81" + layout.substring(1), "7" + layout.substring(1));
        String xiangqi = "4k4/4a4/4P4/9/9/9/9/9/9/5K3";
        reject(Type.XIANGQI, xiangqi.replaceFirst("9/", "49/"), xiangqi + " b - b3", xiangqi + " r",
                xiangqi.replace('a', 'Q'), xiangqi.replace("4k4", "k8"), xiangqi.replace('K', 'A'));
        assert Type.XIANGQI.decode("rheakaehr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RHEAKAEHR b").isPresent();
        assert Type.CHESS.decode("r3k2r/8/8/8/8/8/8/R3K2R b KQkq - 0 1").isPresent();
        assert Type.CHESS.decode("4k3/8/8/2Pp4/8/8/8/4K3 w - d6 0 2").isPresent();
        reject(Type.CHESS, "k7/8/8/8/8/8/8/R6K w", "k7/1Q6/2K5/8/8/8/8/8 b");
        reject(Type.XIANGQI, "4k4/9/9/9/9/9/9/9/9/4K4 w");
        reject(Type.XIANGQI, "4k4/3A5/9/9/9/9/9/9/9/5K3 w", "4k4/9/2B6/9/9/9/9/9/9/5K3 w",
                "4k4/9/9/9/9/9/9/2e6/9/4K4 b", "4k4/9/9/9/9/9/9/9/3a5/5K3 b",
                "4k4/3a5/9/9/9/9/9/9/9/5K3 w", "4k4/9/1b7/9/9/9/9/9/9/5K3 w",
                "4k4/9/9/9/9/9/1P7/9/9/5K3 w");
        assert Type.XIANGQI.decode("2b1ka3/9/b8/9/9/9/9/8B/4A4/2B2K3 w").isPresent();
        var promoted = (BoardPosition.Chess) Type.CHESS.decode("k7/3Q4/1Q4Q1/4Q3/7Q/1Q6/3Q4/3Q1Q1K w - -").orElseThrow();
        assert promoted.position().generateAllMoves(new int[Position.MAX_GEN_MOVES]) == 174;
        assert !promoted.position().isMate();
        System.out.println("PASS: nine queens generate 174 moves, capacity=" + Position.MAX_GEN_MOVES);
        System.out.println("PASS: " + rejected + " invalid / cross-game inputs rejected; aliases, castling, en passant");
    }

    private static void checkGomoku(String data, BoardPosition.Gomoku game) throws Exception {
        String[] parts = data.split(", ");
        byte[] raw;
        try (var stream = new InflaterInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(parts[0])))) {
            raw = stream.readAllBytes();
        }
        assert raw.length == 450 && game.turns() == Integer.parseInt(parts[1]);
        for (int i = 0; i < 225; i++) assert game.board()[i / 15][i % 15] == raw[i] + 2 * raw[225 + i];
        assert (game.latest().x + "_" + game.latest().y).equals(parts[2]) && game.latest().type == 2;
        game.board()[game.latest().x][game.latest().y] = 0;
        var fresh = (BoardPosition.Gomoku) Type.GOMOKU.decode(data).orElseThrow();
        assert fresh.board()[game.latest().x][game.latest().y] == 2;
    }

    private static void checkBadPlanes() throws Exception {
        byte[] planes = new byte[450];
        planes[0] = planes[226] = 1;
        byte[] compressed = compress(planes);
        String payload = encode(compressed);
        String tail = ", 2, 0_1";
        assert Type.GOMOKU.decode(payload + tail).isPresent();
        reject(Type.GOMOKU, payload + ",1,0_1", payload + ",2,15_1", payload + ",2,-1_1", payload + ",2,0_2",
                payload + ",2,0_0", payload + tail + ",", "a" + tail, "*" + tail,
                encode(Arrays.copyOf(compressed, compressed.length - 1)) + tail,
                encode(Arrays.copyOf(compressed, compressed.length + 1)) + tail,
                encode(compress(Arrays.copyOf(planes, 449))) + tail,
                encode(compress(Arrays.copyOf(planes, 451))) + tail,
                encode(compress(Arrays.copyOf(planes, 100000))) + tail);
        planes[225] = 1;
        reject(Type.GOMOKU, encode(compress(planes)) + tail);
        planes[225] = 0;
        planes[2] = 2;
        reject(Type.GOMOKU, encode(compress(planes)) + tail);
    }

    private static void checkFive() throws Exception {
        for (int[] dir : new int[][]{{1, 0}, {0, 1}, {1, 1}, {1, -1}}) {
            byte[][] board = new byte[15][15];
            byte[] planes = new byte[450];
            for (int i = 0; i < 5; i++) {
                int x = 7 + (i - 2) * dir[0], y = 7 + (i - 2) * dir[1];
                board[x][y] = planes[x * 15 + y] = 1;
                if (i < 4) planes[225 + 2 * 15 + 2 + 2 * i] = 1;
                if (i == 3) {
                    assert !Statue.hasFive(board, 7, 7);
                    assert Type.GOMOKU.decode(encode(compress(planes)) + ",8,2_8").isPresent();
                } else if (i == 4) {
                    assert Statue.hasFive(board, x, y) && Statue.hasFive(board, 7, 7);
                    reject(Type.GOMOKU, encode(compress(planes)) + ",9," + x + "_" + y);
                    planes[225 + 2 * 15 + 10] = 1;
                    reject(Type.GOMOKU, encode(compress(planes)) + ",10,2_10");
                    byte[] swapped = new byte[450];
                    for (int n = 0; n < 450; n++) swapped[(n + 225) % 450] = planes[n];
                    reject(Type.GOMOKU, encode(compress(swapped)) + ",10," + x + "_" + y);
                }
            }
        }
        System.out.println("PASS: four axes, both colors, older and last-move wins, four remains playable");
    }

    private static void checkRepetition() {
        int[] western = {Position.PARSE_MOVE("g1f3"), Position.PARSE_MOVE("g8f6"),
                Position.PARSE_MOVE("f3g1"), Position.PARSE_MOVE("f6g8")};
        int[] chinese = {196 + (165 << 8), 52 + (85 << 8), 165 + (196 << 8), 85 + (52 << 8)};
        var w = ((BoardPosition.Chess) Type.CHESS.decode(WChessUtil.INIT).orElseThrow()).position();
        var c = ((BoardPosition.Xiangqi) Type.XIANGQI.decode(CChessUtil.INIT).orElseThrow()).position();
        assert !WChessUtil.replay(w, new int[101]) && !CChessUtil.replay(c, new int[61]);
        for (int move : new int[]{0, -1, Integer.MAX_VALUE}) {
            assert !WChessUtil.replay(w, new int[]{move}) && !CChessUtil.replay(c, new int[]{move});
        }
        assert !WChessUtil.replay(w, new int[]{Position.PARSE_MOVE("e2e4")});
        assert WChessUtil.replay(w, western) && !WChessUtil.isRepeat(w);
        assert WChessUtil.replay(w, western) && WChessUtil.isRepeat(w);
        assert CChessUtil.replay(c, chinese) && CChessUtil.replay(c, chinese) && !CChessUtil.isRepeat(c);
        assert CChessUtil.replay(c, chinese) && CChessUtil.isRepeat(c);
        assert !WChessUtil.replay(w, western) && !CChessUtil.replay(c, chinese);
        for (int rank : new int[]{6, 7}) {
            Position p = ((BoardPosition.Chess) Type.CHESS.decode("k7/8/2K5/1Q6/8/8/8/8 w - -").orElseThrow()).position();
            int move = Position.PARSE_MOVE("b5b" + rank);
            assert WChessUtil.legalMove(p, move) && p.makeMove(move);
            assert p.isMate() && p.inCheck() == (rank == 7);
        }
        System.out.println("PASS: bounded reversible moves, invalid replies, repetitions, Qb6 draw vs Qb7 mate");
    }

    private static void reject(Type type, String... cases) {
        for (String data : cases) {
            assert type.decode(data).isEmpty() : type + " accepted " + data;
            rejected++;
        }
    }

    private static byte[] compress(byte[] input) throws Exception {
        var output = new ByteArrayOutputStream();
        try (var stream = new DeflaterOutputStream(output)) {
            stream.write(input);
        }
        return output.toByteArray();
    }

    private static String encode(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }
}
