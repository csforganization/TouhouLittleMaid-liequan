package com.github.tartaricacid.touhoulittlemaid.client.gui;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.init.registry.CompatRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Locale;

/** 客户端搜索。保留原文和 ID 的子串匹配，拼音沿用玩家在 JECh 中设置的键盘、词典和模糊音。 */
public final class SearchQuery {
    private static MethodHandle contains = findMatcher();
    private final String keyword;
    private final boolean phonetic;

    public SearchQuery(String query) {
        keyword = query.strip().toLowerCase(Locale.ROOT);
        phonetic = contains != null && canBePinyin(keyword);
    }

    private static boolean canBePinyin(String keyword) {
        if (keyword.indexOf(':') >= 0 || keyword.indexOf('/') >= 0) return false;
        boolean hasLatin = false;
        boolean hexId = keyword.length() == 36 && keyword.charAt(8) == '-';
        for (int i = 0; i < keyword.length(); i++) {
            char c = keyword.charAt(i);
            if (c != '-' && Character.digit(c, 16) < 0) hexId = false;
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN) hasLatin = true;
        }
        return hasLatin && !hexId;
    }

    public static boolean available() {
        return contains != null;
    }

    public static void hint(EditBox input) {
        if (available()) input.setTooltip(Tooltip.create(Component.translatable("gui.touhou_little_maid.search.pinyin")));
    }

    public boolean isEmpty() {
        return keyword.isEmpty();
    }

    public boolean usesPinyin() {
        return phonetic && contains != null;
    }

    public boolean matches(String text) {
        return text != null && matchesLowercase(text.toLowerCase(Locale.ROOT));
    }

    public boolean matchesLowercase(String text) {
        if (text.indexOf(keyword) >= 0) return true;
        if (!usesPinyin()) return false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= 0x3000 && Character.isIdeographic(text.codePointAt(i))) {
                return phoneticMatch(text);
            }
        }
        return false;
    }

    // JECh 仅存在于客户端。首次打开搜索界面时解析一次，缺失或接口变化时仍可用普通搜索。
    private static MethodHandle findMatcher() {
        if (!FabricLoader.getInstance().isModLoaded(CompatRegistry.JUST_ENOUGH_CHARACTERS)) return null;
        try {
            Class<?> api = Class.forName("me.towdium.jecharacters.utils.Match", false, SearchQuery.class.getClassLoader());
            return MethodHandles.publicLookup().findStatic(api, "contains",
                    MethodType.methodType(boolean.class, String.class, CharSequence.class));
        } catch (ReflectiveOperationException | LinkageError | SecurityException error) {
            warn(error);
            return null;
        }
    }

    private boolean phoneticMatch(String text) {
        try {
            return (boolean) contains.invokeExact(text, (CharSequence) keyword);
        } catch (Throwable error) {
            if (error instanceof Error fatal && !(fatal instanceof LinkageError)) throw fatal;
            contains = null;
            warn(error);
            return false;
        }
    }

    private static void warn(Throwable error) {
        TouhouLittleMaid.LOGGER.warn("Just Enough Characters search unavailable ({}), using literal search",
                error.getClass().getSimpleName());
    }
}
