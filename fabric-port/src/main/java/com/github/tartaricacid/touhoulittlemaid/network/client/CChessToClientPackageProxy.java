package com.github.tartaricacid.touhoulittlemaid.network.client;

import com.github.tartaricacid.touhoulittlemaid.api.game.xqwlight.Position;
import com.github.tartaricacid.touhoulittlemaid.api.game.xqwlight.Search;
import com.github.tartaricacid.touhoulittlemaid.network.message.CChessToClientPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.CChessToServerPackage;

public final class CChessToClientPackageProxy {
    public static void handle(CChessToClientPackage message) {
        BoardSearch.reply(1000, () -> {
            Position position = new Position();
            position.fromFen(message.fenData());
            int move = new Search(position, 12).searchMain(1000);
            return new CChessToServerPackage(message.pos(), move, message.requestId());
        });
    }
}
