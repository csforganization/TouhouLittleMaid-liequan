package com.github.tartaricacid.touhoulittlemaid.item;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.SpawnParticlePackage;
import com.github.tartaricacid.touhoulittlemaid.util.MaidItemStorageHelper;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.function.Consumer;

@SuppressWarnings("deprecation")
public class ItemFilm extends AbstractStoreMaidItem {
    public ItemFilm(Identifier id) {
        super((new Item.Properties())
                .setId(ResourceKey.create(Registries.ITEM, id))
                .stacksTo(1));
    }

    public static ItemStack maidToFilm(EntityMaid maid) {
        ItemStack film = InitItems.FILM.getDefaultInstance();
        if (MaidItemStorageHelper.trySaveMaid(film, maid, MaidItemStorageHelper::sanitizeFilmMaidData)) return film;
        if (maid.level() instanceof ServerLevel level) {
            try {
                var recovered = MaidArchive.get(level).fallbackFilm(maid);
                if (!recovered.isEmpty()) return recovered;
            } catch (RuntimeException | LinkageError | StackOverflowError failure) {
                LegacyEncounter.notificationFailed(maid, failure);
            }
        }
        TouhouLittleMaid.LOGGER.error("Could not recover film for {}, check the original backup", maid.getUUID());
        return ItemStack.EMPTY;
    }

    public static void filmToMaid(ItemStack film, Level worldIn, BlockPos pos, Player player) {
        tryFilmToMaid(film, worldIn, pos, player);
    }

    public static boolean tryFilmToMaid(ItemStack film, Level worldIn, BlockPos pos, Player player) {
        if (!(worldIn instanceof ServerLevel level)) {
            return false;
        }
        if (!film.has(InitDataComponent.MAID_INFO)) {
            player.sendSystemMessage(Component.translatable("tooltips.touhou_little_maid.film.no_data.desc"));
            return false;
        }
        if (!LegacyEncounter.ready(level, film, player)) return false;
        EntityMaid maid = spawnValidated(film, level, pos);
        if (maid == null) {
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.maid.restore_failed"));
            return false;
        }
        // 祭坛由联动模组监听 spawnFromFilm 的返回。神龛单独校验并向玩家反馈，通过载体事件交回胶片凭据。
        notifyReleased(maid, film);
        film.shrink(1);
        NetworkHandler.sendToNearby(maid, new SpawnParticlePackage(maid.getId(), SpawnParticlePackage.Type.EXPLOSION));
        level.playSound(null, pos, InitSounds.ALTAR_CRAFT, SoundSource.VOICE, 1.0f, 1.0f);
        return true;
    }

    /** 只生成实体；神龛与祭坛分别在成功后扣除材料。 */
    public static @Nullable EntityMaid spawnFromFilm(ItemStack film, ServerLevel level, BlockPos pos) {
        if (!LegacyEncounter.ready(level, film, null)) return null;
        return spawnValidated(film, level, pos);
    }

    private static @Nullable EntityMaid spawnValidated(ItemStack film, ServerLevel level, BlockPos pos) {
        CustomData compoundData = film.get(InitDataComponent.MAID_INFO);
        if (compoundData == null) {
            return null;
        }
        CompoundTag data = compoundData.copyTag();
        if (!MaidItemStorageHelper.isStoredMaid(data)) {
            return null;
        }
        // 旧胶片也不再恢复已掉落的经验；未转入墓碑的存量物品必须保留。
        MaidItemStorageHelper.sanitizeFilmMaidData(data);
        EntityMaid maid = new EntityMaid(level);
        if (!MaidItemStorageHelper.tryLoadMaid(film, maid, data)) return null;
        maid.snapTo(pos, 0, 0);
        return MaidItemStorageHelper.tryAddRestoredMaid(level, maid) ? maid : null;
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Item.TooltipContext worldIn, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flagIn) {
        if (!stack.has(InitDataComponent.MAID_INFO)) {
            MutableComponent msg = Component.translatable("tooltips.touhou_little_maid.film.no_data.desc");
            tooltip.accept(msg.withStyle(ChatFormatting.DARK_RED));
        }
    }
}
