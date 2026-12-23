package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/** Console-only observer in a disposable dedicated server; never included in the mod. */
public final class AltarTemplateProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
                Commands.literal("tlm_template_test").requires(source -> source.getEntity() == null).executes(ctx -> {
                    check(ctx.getSource().getLevel(), BlockPos.containing(ctx.getSource().getPosition()));
                    return 1;
                })));
    }

    private static String south(ServerLevel level) {
        var template = level.getStructureManager().get(IdentifierUtil.modLoc("altar_south"));
        if (template.isEmpty()) return "missing";
        // The product widens this field at runtime; javac sees the raw vanilla server.
        try {
            var palettes = (List<?>) StructureTemplate.class.getField("palettes").get(template.get());
            return palettes.isEmpty() ? "no_palette" : "blocks_" + ((StructureTemplate.Palette) palettes.getFirst()).blocks().size();
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    private static void check(ServerLevel level, BlockPos hit) {
        var before = new HashMap<BlockPos, BlockState>();
        for (var p : BlockPos.betweenClosed(0, hit.getY() - 3, 0, 15, hit.getY() + 2, 15)) {
            before.put(p.immutable(), level.getBlockState(p));
        }
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "AltarTest"),
                ClientInformation.createDefault());
        var item = hit.getX() % 2 == 0 ? InitItems.HAKUREI_GOHEI : InitItems.SANAE_GOHEI;
        var stack = new ItemStack(item);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var ctx = new UseOnContext(player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(hit), Direction.UP, hit, false));
        var source = south(level);
        String result;
        try {
            result = stack.useOn(ctx).getClass().getSimpleName();
        } catch (RuntimeException ex) {
            ex.printStackTrace(System.out);
            result = ex.getClass().getSimpleName();
        }
        int writes = 0, altars = 0, centers = 0, posts = 0;
        for (var pos : before.keySet()) {
            if (before.get(pos) != level.getBlockState(pos)) writes++;
            if (level.getBlockEntity(pos) instanceof BlockEntityAltar altar) {
                altars++;
                if (altar.isRender()) centers++;
                if (altar.isCanPlaceItem()) posts++;
            }
        }
        System.out.printf("TLM_TEMPLATE y=%d source=%s after=%s result=%s stat=%d writes=%d altars=%d centers=%d posts=%d%n",
                hit.getY(), source, south(level), result, player.getStats().getValue(Stats.ITEM_USED, item), writes, altars, centers, posts);
    }
}
