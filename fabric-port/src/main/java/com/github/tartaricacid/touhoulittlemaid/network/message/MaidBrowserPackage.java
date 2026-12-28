package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.client.gui.admin.MaidBrowserScreen;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.Item;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

/** 每次最多一页索引和一只女仆的摘要。绝不把实体、物品组件或嵌套库存发给客户端。 */
public record MaidBrowserPackage(UUID previous, UUID token, int mode, String query, int offset, int total,
                                 List<Row> rows, int selected, Optional<Detail> detail, int pending,
                                 String notice) implements CustomPacketPayload {
    public static final int ALL = 0, OWNERS = 1, FAMILY = 2, BELL = 3;
    public static final int NONE = -1, RECALL = -2, REGISTER = -3, PURGE = -4, REVOKE_YSM = -5;
    public static final int PAGE_SIZE = 6;
    public static final List<String> STATES = List.of("active", "unloaded", "photo", "slab", "film", "stored", "legacy");
    public static final UUID OPEN = new UUID(0, 0);
    public static final Type<MaidBrowserPackage> TYPE = new Type<>(modLoc("maid_browser"));

    public record Row(UUID id, UUID owner, String name, String ownerName, String state, int count, List<Integer> totals) {
        static final StreamCodec<RegistryFriendlyByteBuf, Row> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Row::id, UUIDUtil.STREAM_CODEC, Row::owner,
                ByteBufCodecs.stringUtf8(96), Row::name, ByteBufCodecs.stringUtf8(48), Row::ownerName,
                ByteBufCodecs.stringUtf8(16), Row::state, ByteBufCodecs.VAR_INT, Row::count,
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(STATES.size())), Row::totals, Row::new);
    }

    public record Slot(String group, int index, Item item, int count, String name, int damage, int maxDamage, boolean enchanted) {
        static final StreamCodec<RegistryFriendlyByteBuf, Slot> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(16), Slot::group, ByteBufCodecs.VAR_INT, Slot::index,
                ByteBufCodecs.registry(Registries.ITEM), Slot::item, ByteBufCodecs.VAR_INT, Slot::count,
                ByteBufCodecs.stringUtf8(64), Slot::name, ByteBufCodecs.VAR_INT, Slot::damage,
                ByteBufCodecs.VAR_INT, Slot::maxDamage, ByteBufCodecs.BOOL, Slot::enchanted, Slot::new);
    }

    /** 保存的公开外观与撤下后的目标。模型包只走 YSM 的 OP 预览通道。 */
    public record YsmLook(String model, String texture, String defaultModel, String defaultTexture, long revision,
                          boolean uploaded, boolean published, boolean awaitingRevival) {
        static final StreamCodec<RegistryFriendlyByteBuf, YsmLook> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(128), YsmLook::model, ByteBufCodecs.stringUtf8(128), YsmLook::texture,
                ByteBufCodecs.stringUtf8(128), YsmLook::defaultModel, ByteBufCodecs.stringUtf8(128), YsmLook::defaultTexture,
                ByteBufCodecs.VAR_LONG, YsmLook::revision, ByteBufCodecs.BOOL, YsmLook::uploaded,
                ByteBufCodecs.BOOL, YsmLook::published, ByteBufCodecs.BOOL, YsmLook::awaitingRevival, YsmLook::new);

        public boolean canRevoke() {
            return revision > 0 && !awaitingRevival;
        }
    }

    public record Detail(String model, String task, int favor, int experience, List<Slot> slots, Optional<YsmLook> ysm) {
        static final StreamCodec<RegistryFriendlyByteBuf, Detail> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(256), Detail::model, ByteBufCodecs.stringUtf8(256), Detail::task,
                ByteBufCodecs.VAR_INT, Detail::favor, ByteBufCodecs.VAR_INT, Detail::experience,
                Slot.CODEC.apply(ByteBufCodecs.list(128)), Detail::slots, ByteBufCodecs.optional(YsmLook.CODEC), Detail::ysm,
                Detail::new);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, MaidBrowserPackage> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, MaidBrowserPackage::previous, UUIDUtil.STREAM_CODEC, MaidBrowserPackage::token,
            ByteBufCodecs.VAR_INT, MaidBrowserPackage::mode, ByteBufCodecs.stringUtf8(64), MaidBrowserPackage::query,
            ByteBufCodecs.VAR_INT, MaidBrowserPackage::offset, ByteBufCodecs.VAR_INT, MaidBrowserPackage::total,
            Row.CODEC.apply(ByteBufCodecs.list(PAGE_SIZE)), MaidBrowserPackage::rows,
            ByteBufCodecs.VAR_INT, MaidBrowserPackage::selected, ByteBufCodecs.optional(Detail.CODEC), MaidBrowserPackage::detail,
            ByteBufCodecs.VAR_INT, MaidBrowserPackage::pending, ByteBufCodecs.stringUtf8(32), MaidBrowserPackage::notice,
            MaidBrowserPackage::new);

    @Override
    public Type<MaidBrowserPackage> type() {
        return TYPE;
    }

    public static void handle(MaidBrowserPackage message, ClientPlayNetworking.Context context) {
        context.client().execute(() -> MaidBrowserScreen.receive(message));
    }
}
