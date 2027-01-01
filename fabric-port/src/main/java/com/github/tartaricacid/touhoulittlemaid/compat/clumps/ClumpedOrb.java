package com.github.tartaricacid.touhoulittlemaid.compat.clumps;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ExperienceOrbAccessor;
import net.minecraft.world.entity.ExperienceOrb;

import java.util.HashMap;
import java.util.Map;

/** 两个方法由 Clumps 26.2.1 的 IClumpedOrb 实现。没有安装该版本时经验球不实现此接口。 */
public interface ClumpedOrb {
    Map<Integer, Integer> clumps$getClumpedMap();

    void clumps$setClumpedMap(Map<Integer, Integer> values);

    /** 大额女仆掉落从一开始就有多份。显式记录分布，不能等原版 merge 累加 count 后再推断。 */
    static void stack(ExperienceOrb orb, int count) {
        ((ExperienceOrbAccessor) orb).tlm$setCount(count);
        if (orb instanceof ClumpedOrb clumped) {
            clumped.clumps$setClumpedMap(new HashMap<>(Map.of(orb.getValue(), count)));
        }
    }

    /** Clumps 的 getValue 是总额。每次只取最小的一份，其余分布同时供玩家、其他女仆和存档使用。 */
    default int tlm$takeOne() {
        var values = clumps$getClumpedMap();
        long count = 0;
        int face = 0;
        for (var entry : values.entrySet()) {
            int value = entry.getKey();
            if (value <= 0 || entry.getValue() <= 0) continue;
            count += entry.getValue();
            if (face == 0 || value < face) face = value;
        }
        if (count <= 1) {
            ((ExperienceOrb) this).discard();
        } else {
            var rest = new HashMap<>(values);
            int left = rest.get(face) - 1;
            if (left == 0) rest.remove(face);
            else rest.put(face, left);
            clumps$setClumpedMap(rest);
            ((ExperienceOrbAccessor) this).tlm$setCount((int) Math.min(Integer.MAX_VALUE, count - 1));
        }
        return face;
    }
}
