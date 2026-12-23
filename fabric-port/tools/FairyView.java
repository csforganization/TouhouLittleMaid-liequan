package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.entity.monster.EntityFairy;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.EntityHitResult;

final class FairyView implements SessionProbe.Scenario {
    private String pending;

    void request(String command) {
        if (pending != null) throw new AssertionError(pending);
        pending = command;
    }

    @Override
    public void tick(Minecraft mc) {
        if (pending == null || mc.level == null || mc.player == null || mc.gameMode == null) return;
        var args = pending.split(" ");
        var fairies = mc.level.getEntitiesOfClass(EntityFairy.class, mc.player.getBoundingBox().inflate(12),
                f -> f.getName().getString().equals(args[1]));
        if (fairies.size() != 1) return;
        var fairy = fairies.getFirst();
        if (args[0].equals("use")) {
            var hand = InteractionHand.valueOf(args[2]);
            var stack = mc.player.getItemInHand(hand);
            if (!stack.is(InitItems.FAIRY_SPAWN_EGG) || stack.getCount() != 2) return;
            mc.gameMode.interact(mc.player, fairy, new EntityHitResult(fairy), hand);
            System.out.println("TLM_EGG_USE " + hand);
        } else if (args[0].equals("read")) {
            if (!fairy.isBaby() || fairy.getFairyTypeOrdinal() != Integer.parseInt(args[2])) return;
            System.out.println("TLM_EGG_VIEW " + args[1] + " " + fairy.getUUID() + " "
                    + fairy.getFairyTypeOrdinal() + " " + fairy.getBbHeight());
        } else throw new AssertionError(pending);
        pending = null;
    }
}
