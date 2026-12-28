package dev.liequan.smoke;

import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent;
import com.github.tartaricacid.touhoulittlemaid.migration.LegacyEncounter;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.ArrayList;
import java.util.List;

import static dev.liequan.smoke.LegacyWorldProbe.*;

/** Real player persistence, starting with the contents of an original 1.0.24 .dat. */
final class LegacyAttachmentCases {
    private static final String TABLE = "fabric:attachments";
    private static final String NS = "touhou_little_maid:";
    private static final String HOLD = NS + "held_player_data";

    static void run(ServerLevel level, ItemStack photo, String stage) {
        var players = level.getServer().getPlayerList();
        var original = players.loadPlayerData(owner(level).nameAndId()).orElseThrow();
        var source = original.copy();
        var failures = new ArrayList<String>();
        int number = 7800;
        for (var field : List.of("power", "maid_num", "chat_tokens", "power_limit", "clean")) {
            var profile = new GameProfile(id(++number), "Data" + number);
            var player = FakePlayer.get(level, profile);
            var data = source.copy();
            data.store("UUID", UUIDUtil.CODEC, id(number));
            var fields = data.getCompoundOrEmpty(TABLE);
            var key = NS + field;
            switch (field) {
                case "power" -> fields.getCompoundOrEmpty(key).putFloat("power", Float.NaN);
                case "maid_num" -> fields.getCompoundOrEmpty(key).putLong("num", (1L << 32) + 23);
                case "chat_tokens" -> fields.getCompoundOrEmpty(key).putDouble("num", 705.25);
                case "power_limit" -> fields.putFloat(key, -7f);
            }
            var candidate = stage.equals("faults") ? data : players.loadPlayerData(player.nameAndId()).orElseThrow();
            var before = candidate.copy();
            player.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), candidate));
            var target = (AttachmentTarget) player;
            int count = target.getAttachedOrCreate(InitDataAttachment.MAID_NUM).get();
            int tokens = target.getAttachedOrCreate(InitDataAttachment.CHAT_TOKENS).get();
            float balance = target.getAttachedOrCreate(InitDataAttachment.POWER_NUM).get();
            if (!Float.isFinite(balance) || balance != (field.equals("power") ? 0 : 4.25f)
                    || count != (field.equals("maid_num") ? 0 : 20)
                    || tokens != (field.equals("chat_tokens") ? 0 : 1234)) failures.add("value-" + field);
            check(player.getInventory().getItem(31).is(Items.SHULKER_BOX)
                    && player.getEnderChestInventory().getItem(20).is(Items.BUNDLE)
                    && player.getOffhandItem().is(Items.MAP), "changed physical items " + field);
            savePlayer(player);
            var saved = players.loadPlayerData(player.nameAndId()).orElseThrow();
            var active = saved.getCompoundOrEmpty(TABLE);
            var held = active.getCompoundOrEmpty(HOLD);
            if (field.equals("clean")) {
                check(!active.contains(HOLD), "allocated backup for normal data");
            } else if (!held.contains(key) || !held.get(key).toString().equals(fields.get(key).toString())) {
                failures.add("lost-" + field);
            }
            check(before.toString().equals(candidate.toString()), "mutated input " + field);
        }
        check(original.equals(source), "source player modified");
        System.out.println("TLM_PROBE CHECK player attachments " + stage + " dirty=4 clean=1 failures=" + failures);

        for (String mode : List.of("excess_map", "game_counter", "current_profile", "current_stats",
                "current_config", "current_task", "current_bag")) {
            var tag = photo.get(InitDataComponent.MAID_INFO).copyTag();
            var fields = tag.getCompoundOrEmpty(TABLE);
            if (mode.startsWith("current")) tag.put("MaidAutomation", new CompoundTag());
            switch (mode) {
                case "excess_map", "game_counter" -> {
                    var wins = new CompoundTag();
                    if (mode.equals("game_counter")) wins.putLong("old", (1L << 32) + 5);
                    else for (int i = 0; i < 120; i++) wins.putInt("x".repeat(20000) + i, i);
                    var game = new CompoundTag();
                    game.put("win_counts", wins);
                    game.putByte("game_statue", (byte) 0);
                    fields.put(NS + "game", game);
                }
                case "current_profile" -> fields.putString(NS + "profile", "fixture-private-marker");
                case "current_stats" -> fields.getCompoundOrEmpty(NS + "stats").putLong("hunger", 1L << 36);
                case "current_config" -> fields.getCompoundOrEmpty(NS + "config").putFloat("sound_freq", Float.NaN);
                case "current_task" -> fields.getCompoundOrEmpty(NS + "task").putInt("schedule", -77);
                case "current_bag" -> fields.putInt(NS + "backpack", -33);
            }
            if (LegacyEncounter.validSnapshot(level, tag, false)) failures.add(mode);
        }
        System.out.println("TLM_PROBE CHECK maid + player attachment failures=" + failures);
        check(failures.isEmpty(), "invalid attachment accepted");
    }
}
