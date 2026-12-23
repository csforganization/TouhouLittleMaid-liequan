package com.github.tartaricacid.touhoulittlemaid.network.client;

import com.github.tartaricacid.touhoulittlemaid.api.game.chess.Position;
import com.github.tartaricacid.touhoulittlemaid.api.game.chess.Search;
import com.github.tartaricacid.touhoulittlemaid.network.message.WChessToClientPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.WChessToServerPackage;

public final class WChessToClientPackageProxy {
    public static void handle(WChessToClientPackage message) {
        BoardSearch.reply(1000, () -> {
            Position position = new Position();
            position.fromFen(message.fenData());
            int move = new Search(position, 12).searchMain(1000);
            return new WChessToServerPackage(message.pos(), move, message.requestId());
        });
    }
}
