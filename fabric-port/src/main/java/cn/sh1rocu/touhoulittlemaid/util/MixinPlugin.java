package cn.sh1rocu.touhoulittlemaid.util;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

public class MixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String s) {

    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        // Lithium 已维护自己的启动表和运行状态，不可绕过它的状态更新。
        if (mixinClassName.endsWith(".MaidBehaviorMixin")) {
            return !FabricLoader.getInstance().isModLoaded("lithium");
        }
        if (mixinClassName.endsWith(".FabricPackOutputMixin")) {
            return System.getProperty("fabric-api.datagen") != null;
        }
        if (mixinClassName.endsWith(".ClumpedOrbMixin")) {
            return FabricLoader.getInstance().getModContainer("clumps")
                    .map(mod -> mod.getMetadata().getVersion().getFriendlyString().equals("26.2.1"))
                    .orElse(false);
        }
        if (mixinClassName.endsWith(".WaterCauldronTapBehaviorMixin")) {
            return FabricLoader.getInstance().isModLoaded("kaleidoscope_tavern")
                    && FabricLoader.getInstance().isModLoaded("kaleidoscope_cookery");
        }
        if (mixinClassName.startsWith("cn.sh1rocu.touhoulittlemaid.mixin.compat.")) {
            return FabricLoader.getInstance().isModLoaded(mixinClassName.split("\\.")[5]);
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> set, Set<String> set1) {

    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String s, ClassNode classNode, String s1, IMixinInfo iMixinInfo) {

    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (!mixinClassName.endsWith(".kaleidoscope_cookery.SickleItemMixin")) return;
        // 旧版或新版森罗若没有逐格回调，关闭女仆的范围收割，仍允许原作物处理器工作。
        for (var method : targetClass.methods) {
            if (!method.name.equals("harvest")) continue;
            for (var node : method.instructions) {
                if (node instanceof MethodInsnNode call && call.owner.equals(targetClass.name) && call.name.contains("tlm$cropOnly")) {
                    targetClass.interfaces.add("com/github/tartaricacid/touhoulittlemaid/compat/kaleidoscope/crop/SickleHarvest$Guarded");
                    return;
                }
            }
        }
    }
}
