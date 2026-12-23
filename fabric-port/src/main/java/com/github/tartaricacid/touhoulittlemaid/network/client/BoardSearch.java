package com.github.tartaricacid.touhoulittlemaid.network.client;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Util;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

final class BoardSearch {
    private BoardSearch() {}

    static void reply(int minimumMillis, Supplier<CustomPacketPayload> search) {
        Minecraft client = Minecraft.getInstance();
        var connection = client.getConnection();
        if (connection == null) return;
        // Keep the short thinking animation without parking a worker or sending into a later session.
        long start = System.nanoTime();
        CompletableFuture.supplyAsync(search, Util.backgroundExecutor()).thenCompose(packet -> {
            long remaining = minimumMillis - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            return CompletableFuture.runAsync(() -> {
                if (connection == client.getConnection()) ClientPlayNetworking.send(packet);
            }, CompletableFuture.delayedExecutor(Math.max(0, remaining), TimeUnit.MILLISECONDS, client::execute));
        }).exceptionally(error -> {
            TouhouLittleMaid.LOGGER.warn("Board move search failed", error);
            return null;
        });
    }
}
