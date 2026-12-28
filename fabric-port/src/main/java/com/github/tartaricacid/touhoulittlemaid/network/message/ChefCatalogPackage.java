package com.github.tartaricacid.touhoulittlemaid.network.message;

import com.github.tartaricacid.touhoulittlemaid.client.gui.item.ChefHatScreen;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.modLoc;

/** 只发送用于绘制配方的注册表项和计数。背包内的物品组件留在服务器。 */
public record ChefCatalogPackage(UUID token, Optional<UUID> refreshOf, int part, boolean last, int hat, int hats, int selected, int stationKind,
                                 String station, String status, int brewLevel, List<Entry> entries) implements CustomPacketPayload {
    public static final int PART_SIZE = 96;
    public static final Type<ChefCatalogPackage> TYPE = new Type<>(modLoc("chef_catalog"));
    private static final StreamCodec<RegistryFriendlyByteBuf, Item> ITEM = ByteBufCodecs.registry(Registries.ITEM);

    public record Need(int role, int required, int available, List<Item> examples, @Nullable TagKey<Item> tag) {
        public static final int FOOD = 0, TOOL = 1, BASE = 2, CONTAINER = 3, FUEL = 4;
        public static final int MAX_EXAMPLES = 12;
        private static final int ROLE = 7, HAS_COUNT = 8, HAS_STOCK = 16, HAS_TAG = 32;
        private static final StreamCodec<ByteBuf, TagKey<Item>> TAG = TagKey.streamCodec(Registries.ITEM);
        private static final StreamCodec<RegistryFriendlyByteBuf, List<Item>> EXAMPLES = ITEM.apply(ByteBufCodecs.list(MAX_EXAMPLES));

        public Need(int role, int required, int available, List<Item> examples) {
            this(role, required, available, examples, null);
        }

        // 大标签沿用原版已同步的成员。常见的「需要 1、持有 0」只占一字节，预览仍有硬上限。
        static final StreamCodec<RegistryFriendlyByteBuf, Need> CODEC = StreamCodec.of((buf, need) -> {
            if ((need.role & ~ROLE) != 0) throw new IllegalArgumentException("Invalid ingredient role");
            buf.writeByte(need.role | (need.required == 1 ? 0 : HAS_COUNT)
                    | (need.available == 0 ? 0 : HAS_STOCK) | (need.tag == null ? 0 : HAS_TAG));
            if (need.required != 1) buf.writeVarInt(need.required);
            if (need.available != 0) buf.writeVarInt(need.available);
            if (need.tag != null) TAG.encode(buf, need.tag);
            EXAMPLES.encode(buf, need.examples);
        }, buf -> {
            int header = buf.readUnsignedByte();
            int count = (header & HAS_COUNT) != 0 ? buf.readVarInt() : 1;
            int stock = (header & HAS_STOCK) != 0 ? buf.readVarInt() : 0;
            var tag = (header & HAS_TAG) != 0 ? TAG.decode(buf) : null;
            return new Need(header & ROLE, count, stock, EXAMPLES.decode(buf), tag);
        });
    }

    public record Entry(Identifier id, int kind, Item item, int count, boolean flexible, boolean wet, List<Need> needs) {
        static final StreamCodec<RegistryFriendlyByteBuf, Entry> CODEC = StreamCodec.composite(
                Identifier.STREAM_CODEC, Entry::id, ByteBufCodecs.VAR_INT, Entry::kind, ITEM, Entry::item,
                ByteBufCodecs.VAR_INT, Entry::count, ByteBufCodecs.BOOL, Entry::flexible, ByteBufCodecs.BOOL, Entry::wet,
                Need.CODEC.apply(ByteBufCodecs.list(36)), Entry::needs, Entry::new);

        public boolean ready() {
            return needs.stream().allMatch(n -> n.available() >= n.required());
        }
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, ChefCatalogPackage> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, ChefCatalogPackage::token,
            ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), ChefCatalogPackage::refreshOf, ByteBufCodecs.VAR_INT, ChefCatalogPackage::part,
            ByteBufCodecs.BOOL, ChefCatalogPackage::last, ByteBufCodecs.VAR_INT, ChefCatalogPackage::hat,
            ByteBufCodecs.VAR_INT, ChefCatalogPackage::hats, ByteBufCodecs.VAR_INT, ChefCatalogPackage::selected,
            ByteBufCodecs.VAR_INT, ChefCatalogPackage::stationKind, ByteBufCodecs.stringUtf8(256), ChefCatalogPackage::station,
            ByteBufCodecs.stringUtf8(128), ChefCatalogPackage::status, ByteBufCodecs.VAR_INT, ChefCatalogPackage::brewLevel,
            Entry.CODEC.apply(ByteBufCodecs.list(PART_SIZE)),
            ChefCatalogPackage::entries, ChefCatalogPackage::new);

    @Override
    public Type<ChefCatalogPackage> type() {
        return TYPE;
    }

    public static void handle(ChefCatalogPackage message, ClientPlayNetworking.Context context) {
        context.client().execute(() -> ChefHatScreen.receive(message));
    }
}
