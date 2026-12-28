package com.github.tartaricacid.touhoulittlemaid.client.renderer;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyRecord;
import com.github.tartaricacid.touhoulittlemaid.util.EntityCacheUtil;
import com.github.tartaricacid.touhoulittlemaid.util.migrate.EntityTypeUtil;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** 仅供客户端装饰品预览。按只读 NBT 的对象身份短暂缓存结果，坏记录也只尝试一次。 */
public final class LegacyPreview {
    private static final Cache<CompoundTag, Optional<EntityType<?>>> CHECKED = CacheBuilder.newBuilder()
            .weakKeys().maximumSize(512).expireAfterWrite(30, TimeUnit.SECONDS).build();

    private LegacyPreview() {}

    public static Optional<EntityType<?>> type(CompoundTag data, Level level) {
        var known = CHECKED.getIfPresent(data);
        if (known != null) return known;
        var id = data.getStringOr("id", "");
        var result = EntityTypeUtil.byString(id)
                .filter(type -> LegacyRecord.preview(data, level.registryAccess(), type == InitEntities.MAID));
        CHECKED.put(data, result);
        return result;
    }

    public static void failed(CompoundTag data, EntityType<?> type, @Nullable BlockPos pos, Throwable failure) {
        CHECKED.put(data, Optional.empty());
        // load 失败可能已经改变共享预览实体。下一个好模型必须拿到新实例。
        if (pos != null && type == InitEntities.MAID) EntityCacheUtil.STATUE_CACHE.invalidate(pos.asLong());
        else EntityCacheUtil.ENTITY_CACHE.invalidate(type);
        TouhouLittleMaid.LOGGER.warn("Skipped damaged decoration preview ({})", failure.getClass().getSimpleName());
    }
}
