package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.block.BlockAltar;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipeSerializer;
import com.github.tartaricacid.touhoulittlemaid.data.PowerAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** Dedicated server only. Inputs go through normal item and altar use; each trial gets a new site. */
public final class AltarDomainProbe implements DedicatedServerModInitializer {
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private static final List<Item> MATERIAL = List.of(Items.STICK, Items.CLOCK, Items.COMPASS, Items.SUGAR,
            Items.SPONGE, Items.FEATHER, Items.STRING, Items.CLOCK, Items.CLOCK, Items.FURNACE);

    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_domain").requires(source -> source.getEntity() == null).executes(ctx -> {
                    var level = ctx.getSource().getLevel();
                    int y = BlockPos.containing(ctx.getSource().getPosition()).getY();
                    inspect(level);
                    trial(level, y, (y - 80) / 10);
                    return 1;
                })));
    }

    private static void inspect(ServerLevel level) {
        int base = 0;
        for (var holder : level.recipeAccess().getRecipes()) {
            if (!(holder.value() instanceof AltarRecipe recipe)) continue;
            var key = holder.id().identifier();
            if (key.getNamespace().equals("domain")) {
                System.out.println("TLM_CUSTOM " + key.getPath() + " " + recipe.getIngredients().size() + " " + recipe.getPower());
            } else base++;
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                AltarRecipeSerializer.STREAM_CODEC.encode(buffer, recipe);
                var copy = AltarRecipeSerializer.STREAM_CODEC.decode(buffer);
                if (buffer.isReadable() || copy.getPower() != recipe.getPower()
                        || !copy.getIngredients().equals(recipe.getIngredients()) || !copy.getEntityType().equals(recipe.getEntityType())
                        || !copy.getLangKey().equals(recipe.getLangKey()) || !ItemStack.matches(copy.getResult().create(), recipe.getResult().create())) {
                    throw new IllegalStateException("Recipe roundtrip changed " + key);
                }
            } finally {
                buffer.release();
            }
        }
        System.out.println("TLM_BASE " + base);
    }

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
    }

    private static void click(ServerLevel level, FakePlayer player, BlockPos pos) {
        var state = level.getBlockState(pos);
        ((BlockAltar) state.getBlock()).useItemOn(player.getMainHandItem(), state, level, pos, player, HAND, hit(pos));
    }

    private static void trial(ServerLevel level, int y, int index) {
        var player = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), "Domain" + index));
        if (player.isCreative()) throw new IllegalStateException("Creative test player");
        var tool = new ItemStack(InitItems.HAKUREI_GOHEI);
        player.setItemInHand(HAND, tool);
        tool.useOn(new UseOnContext(player, HAND, hit(new BlockPos(8, y + 3, 4))));
        var posts = ((BlockEntityAltar) level.getBlockEntity(new BlockPos(4, y + 2, 6))).getCanPlaceItemPosList().getData();
        if (posts.size() != 6) throw new IllegalStateException("Not six posts");
        var target = (AttachmentTarget) player;
        target.setAttached(InitDataAttachment.POWER_NUM, new PowerAttachment(4.5f));
        int count = index == 4 || index == 6 ? 6 : index == 9 ? 2 : 1;
        for (int i = 0; i < count; i++) {
            var input = index == 9 && i == 0 ? InitItems.MAID_BACKPACK_MIDDLE : MATERIAL.get(index);
            player.setItemInHand(HAND, new ItemStack(input));
            click(level, player, posts.get(i));
            if (!player.getMainHandItem().isEmpty()) throw new IllegalStateException("Not deposited");
        }
        if (index == 0) click(level, player, posts.getFirst());
        var stored = posts.stream().map(p -> ((BlockEntityAltar) level.getBlockEntity(p)).getStorageItem())
                .filter(s -> !s.isEmpty()).mapToInt(ItemStack::getCount).sum();
        var output = level.getEntitiesOfClass(ItemEntity.class, new AABB(0, y, 0, 16, y + 8, 16)).stream()
                .map(ItemEntity::getItem).map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()) + "*" + s.getCount()).toList();
        System.out.println("TLM_DOMAIN " + index + " power=" + target.getAttached(InitDataAttachment.POWER_NUM).get()
                + " stored=" + stored + " returned=" + player.getInventory().countItem(Items.STICK) + " result=" + output);
    }
}
