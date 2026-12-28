package com.github.tartaricacid.touhoulittlemaid.compat.cloth;

import com.github.tartaricacid.touhoulittlemaid.util.migrate.ScreenUtil;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import net.minecraft.client.Minecraft;

public final class ClothConfigCompat {
    public static void openConfigScreen() {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu != player.inventoryMenu) {
            if (!player.containerMenu.getCarried().isEmpty()) return;
            // 先通知服务器结束背包会话，避免随后打开 OP 设置时的关包消息把全局设置一起关闭。
            player.closeContainer();
        }
        ConfigBuilder configBuilder = MenuIntegration.getConfigBuilder();
        configBuilder.setGlobalizedExpanded(true);
        ScreenUtil.setScreen(configBuilder.build());
    }
}