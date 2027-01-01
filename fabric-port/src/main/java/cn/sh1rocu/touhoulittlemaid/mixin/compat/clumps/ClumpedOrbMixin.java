package cn.sh1rocu.touhoulittlemaid.mixin.compat.clumps;

import com.github.tartaricacid.touhoulittlemaid.compat.clumps.ClumpedOrb;
import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;

/** 复用 Clumps 已注入的公开方法，不重定向经验球自身的合并或玩家拾取。 */
@Mixin(ExperienceOrb.class)
public abstract class ClumpedOrbMixin implements ClumpedOrb {}
