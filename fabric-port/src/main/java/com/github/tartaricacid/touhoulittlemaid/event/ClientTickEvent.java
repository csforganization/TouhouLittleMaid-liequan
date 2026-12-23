package com.github.tartaricacid.touhoulittlemaid.event;

import net.minecraft.client.Minecraft;

public class ClientTickEvent {
    private static final int DEFAULT_REFRESH_RATE = 60;
    private static int tickCount;
    private static int refreshRate = DEFAULT_REFRESH_RATE;

    public static void onClientTick(Minecraft client) {
        tickCount++;
        // GLFW 无法确定刷新率时会返回 0，不能把它用作动画更新间隔的除数。
        int reported = client.getWindow().getRefreshRate();
        refreshRate = reported > 0 ? reported : DEFAULT_REFRESH_RATE;
    }

    public static int getTickCount() {
        return tickCount;
    }

    public static int getRefreshRate() {
        return refreshRate;
    }
}
