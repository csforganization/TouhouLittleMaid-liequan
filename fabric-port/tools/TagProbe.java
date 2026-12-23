package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagBlock;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagEntity;
import com.github.tartaricacid.touhoulittlemaid.datagen.tag.TagItem;
import com.github.tartaricacid.touhoulittlemaid.entity.monster.EntityFairy;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitDamage;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;

/** Read only the local client world; the parent compares both views to the server's controls. */
final class TagProbe implements SessionProbe.Scenario {
    private String stage;

    void request(String value) {
        if (stage != null) throw new AssertionError("Unfinished: " + stage);
        stage = value;
    }

    @Override
    public void tick(Minecraft mc) {
        if (stage == null || mc.player == null || mc.level == null) return;
        boolean normal = stage.equals("normal");
        if (mc.level.getDifficulty() != (normal ? Difficulty.NORMAL : Difficulty.PEACEFUL)) return;
        var box = mc.player.getBoundingBox().inflate(20);
        var maids = mc.level.getEntitiesOfClass(EntityMaid.class, box);
        var fairies = mc.level.getEntitiesOfClass(EntityFairy.class, box);
        if (maids.size() != 1 || fairies.size() != (normal ? 2 : 0)) return;

        // Wait for a marker in the tag packet, then report actual positive and negative samples.
        boolean stick = Items.STICK.getDefaultInstance().is(TagItem.MAID_TAMED_ITEM);
        if (stick != stage.equals("overlay")) return;
        var members = new ArrayList<String>();
        if (stick) members.add("stick");
        if (Items.CAKE.getDefaultInstance().is(TagItem.MAID_TAMED_ITEM)) members.add("cake");
        if (Items.CAKE.getDefaultInstance().is(TagItem.MAID_TEMPTATION_ITEM)) members.add("tempt");
        if (Items.PAPER.getDefaultInstance().is(TagItem.MAID_TEMPTATION_ITEM)) members.add("paper");
        if (Blocks.BRICKS.defaultBlockState().is(TagBlock.MAID_SNACK_STAND_BLOCK)) members.add("stand");
        if (Blocks.BRICKS.defaultBlockState().is(TagBlock.MAID_AVOID_BLOCK)) members.add("avoid");
        if (EntityTypes.COW.builtInRegistryHolder().is(TagEntity.MAID_FAIRY_ATTACK_GOAL)) members.add("cow");
        if (EntityTypes.IRON_GOLEM.builtInRegistryHolder().is(TagEntity.MAID_FAIRY_ATTACK_GOAL)) members.add("golem");
        var types = mc.level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE);
        if (types.getOrThrow(InitDamage.DANMAKU).is(DamageTypeTags.ALWAYS_HURTS_ENDER_DRAGONS)) members.add("shot");
        if (types.getOrThrow(InitDamage.DANMAKU_ENDER_KILLER).is(DamageTypeTags.ALWAYS_HURTS_ENDER_DRAGONS)) members.add("ender");
        var ids = fairies.stream().map(e -> e.getUUID().toString()).sorted().toList();
        System.out.println("TLM_VIEW " + stage + " " + maids.getFirst().getUUID() + " "
                + (ids.isEmpty() ? "-" : String.join(",", ids)) + " " + String.join(",", members));
        stage = null;
    }
}
