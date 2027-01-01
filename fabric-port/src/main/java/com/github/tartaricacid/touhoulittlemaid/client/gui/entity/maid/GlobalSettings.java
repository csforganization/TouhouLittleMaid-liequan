package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.config.CommonConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.ConfigurationScreen.ConfigurationSectionScreen;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 联机时只展示本机确实使用的配置。服务器规则统一经由 /tlm admin 读写。 */
public final class GlobalSettings {
    private static final Map<String, Set<String>> LOCAL = Map.of(
            "maid", Set.of("GlobalMaidSoundFrequency", "GlobalMaidShowChatBubble"),
            "misc", Set.of("CloseOptifineWarning", "EnableModelIconCache", "UseNewMaidFairyModel", "InvulnerableParticleEffect"),
            "ai", Set.of("LLMEnabled", "STTEnabled", "STTType", "STTMicrophone", "MaidCanChatDistance", "STTProxyAddress"));

    private GlobalSettings() {}

    public static boolean remote() {
        var minecraft = Minecraft.getInstance();
        return minecraft.getConnection() != null && !minecraft.hasSingleplayerServer();
    }

    public static Screen fallback(Screen parent) {
        if (!remote()) return new ConfigurationScreen(TouhouLittleMaid.FABRIC_ID, parent);
        // FCP 的单项过滤器不处理分类，且整页重置会遍历该页的全部原始条目。
        // 在创建子页之前筛选引用，保留 FCP 原有的保存、撤销和重置机制。
        return new ConfigurationScreen(TouhouLittleMaid.FABRIC_ID, parent, (screen, type, config, title) ->
                new ConfigurationSectionScreen(screen, type, config, title, (ctx, key, entry) -> ctx.keylist().isEmpty() ? null : entry) {
                    @Override
                    protected Element createSection(String group, UnmodifiableConfig specs, UnmodifiableConfig values) {
                        if (context.modSpec() != CommonConfig.CONFIG) return null;
                        if (group.equals("render")) return super.createSection(group, specs, values);
                        var keys = LOCAL.get(group);
                        if (keys == null) return null;
                        var local = Config.of(LinkedHashMap::new, values.configFormat());
                        for (var entry : values.entrySet()) {
                            if (keys.contains(entry.getKey())) local.set(entry.getKey(), entry.getRawValue());
                        }
                        return super.createSection(group, specs, local);
                    }
                });
    }
}
