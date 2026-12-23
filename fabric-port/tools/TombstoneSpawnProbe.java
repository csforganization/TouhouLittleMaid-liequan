package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent;
import com.github.tartaricacid.touhoulittlemaid.api.event.MaidTombstoneEvent;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.UUID;

/** Only the tagged fixtures in tombstone_smoke.py. Leave vanilla world admission untouched. */
public final class TombstoneSpawnProbe implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        MaidAndItemTransformEvent.TO_ITEM.register(event -> {
            var maid = event.getMaid();
            if (maid.entityTags().contains("tlm_film_reenter") && maid.addTag("tlm_attempted")) {
                System.out.println("TLM_FILM_REMOVE maid=" + maid.getUUID());
                maid.remove(Entity.RemovalReason.KILLED);
            }
        });
        MaidTombstoneEvent.CALLBACK.register(event -> {
            var maid = event.getMaid();
            if (!maid.entityTags().contains("tlm_tomb_probe")) return;
            var tomb = event.getTombstone();
            var items = tomb.getItems();
            int filled = 0;
            for (int i = 0; i < items.size(); i++) {
                if (items.getAmountAsInt(i) > 0) filled++;
            }
            boolean conflict = maid.entityTags().contains("tlm_conflict") && maid.addTag("tlm_attempted");
            if (conflict) {
                // A first delivery has both a unique event contribution and an occupied entity UUID.
                tomb.insertItem(new ItemStack(Items.GOLD_INGOT, 9));
                tomb.setUUID(maid.getUUID());
            }
            if (maid.entityTags().contains("tlm_cancel")) event.setCanceled(true);
            if (maid.entityTags().contains("tlm_discard")) tomb.discard();
            if (maid.entityTags().contains("tlm_preplaced")) {
                tomb.setUUID(new UUID(0, 5100));
                if (!maid.level().addFreshEntity(tomb)) throw new IllegalStateException("Fixture admission failed");
            }
            if (maid.entityTags().contains("tlm_custom")) tomb.setUUID(new UUID(0, 5101));
            if (maid.entityTags().contains("tlm_hidden")) {
                // Registered in a hidden section: an ordinary lookup cannot see this occupied UUID.
                var other = new ArmorStand(maid.level(), 2048.5, 80.0, 2048.5);
                other.setUUID(new UUID(0, 5102));
                if (!maid.level().addFreshEntity(other) || maid.level().getEntity(other.getUUID()) != null) {
                    throw new IllegalStateException("Expected registered, untracked armor stand");
                }
                System.out.println("TLM_HIDDEN_ID " + other.getUUID());
                tomb.insertItem(new ItemStack(Items.GOLD_INGOT, 9));
                tomb.setUUID(other.getUUID());
            }
            if (maid.entityTags().contains("tlm_reenter") && maid.addTag("tlm_attempted")) {
                maid.remove(Entity.RemovalReason.KILLED);
            }
            System.out.println("TLM_TOMB_EVENT maid=" + maid.getUUID() + " filled=" + filled
                    + " conflict=" + conflict + " canceled=" + event.isCanceled() + " tomb=" + tomb.getUUID());
        });
    }
}
