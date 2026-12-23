package com.github.tartaricacid.touhoulittlemaid.network.client;

import com.github.tartaricacid.touhoulittlemaid.api.game.gomoku.Point;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidGomokuAI;
import com.github.tartaricacid.touhoulittlemaid.network.message.GomokuClientPackage;
import com.github.tartaricacid.touhoulittlemaid.network.message.GomokuServerPackage;

public final class GomokuClientPackageProxy {
    public static void handle(GomokuClientPackage message) {
        if (message.chessData().size() != 15 || message.chessData().stream().anyMatch(row -> row.length != 15)) return;
        BoardSearch.reply((int) (Math.random() * 1250) + 250, () -> {
            // Each difficulty currently shares one mutable search engine across boards.
            var service = MaidGomokuAI.getService(message.count());
            synchronized (service) {
                Point point = service.getPoint(message.chessData().toArray(byte[][]::new), message.point());
                return new GomokuServerPackage(message.pos(), point, message.requestId());
            }
        });
    }
}
