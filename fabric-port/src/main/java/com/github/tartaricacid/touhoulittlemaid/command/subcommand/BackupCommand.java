package com.github.tartaricacid.touhoulittlemaid.command.subcommand;

import com.github.tartaricacid.touhoulittlemaid.admin.MaidArchive;
import com.github.tartaricacid.touhoulittlemaid.world.backups.MaidBackupsManager;
import com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.netty.buffer.Unpooled;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

public class BackupCommand {
    private static final int PAGE_SIZE = 24;
    private static final String PAGE = "page";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("(MM/dd HH:mm)");
    private static final String BACKUP_NAME = "backup";
    private static final String GET_NAME = "get";
    private static final String PLAYER_NAME = "player";
    private static final String MAID_UUID = "maid_uuid";
    private static final String FILE_NAME = "file_name";

    public static LiteralArgumentBuilder<CommandSourceStack> get() {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(BACKUP_NAME);
        LiteralArgumentBuilder<CommandSourceStack> get = Commands.literal(GET_NAME);

        RequiredArgumentBuilder<CommandSourceStack, EntitySelector> player = Commands.argument(PLAYER_NAME, EntityArgument.player());
        RequiredArgumentBuilder<CommandSourceStack, UUID> maidUuid = Commands.argument(MAID_UUID, UuidArgument.uuid());
        RequiredArgumentBuilder<CommandSourceStack, String> fileName = Commands.argument(FILE_NAME, StringArgumentType.string());

        root.then(get.then(player.executes(context -> handlePlayerMaidIndex(context, 1))
                .then(maidUuid.executes(context -> handlePlayerMaid(context, 1))
                        .then(fileName.executes(BackupCommand::handlePlayerMaidFile)))));
        root.then(Commands.literal(PAGE).then(Commands.argument(PLAYER_NAME, EntityArgument.player())
                .then(Commands.argument(PAGE, IntegerArgumentType.integer(1))
                        .executes(context -> handlePlayerMaidIndex(context, IntegerArgumentType.getInteger(context, PAGE)))
                        .then(Commands.argument(MAID_UUID, UuidArgument.uuid())
                                .executes(context -> handlePlayerMaid(context, IntegerArgumentType.getInteger(context, PAGE)))))));

        return root;
    }

    private static String getFormattedTime(long timestamp) {
        LocalDateTime dateTime = LocalDateTime.ofEpochSecond(timestamp / 1000, 0, ZoneOffset.UTC);
        return dateTime.format(TIME);
    }

    private static MutableComponent pageButton(String text, int page, String suffix) {
        var click = new ClickEvent.RunCommand("/tlm backup page @s " + page + suffix);
        return Component.literal(text).withStyle(style -> style.withColor(ChatFormatting.AQUA).withClickEvent(click));
    }

    private static void navigation(ServerPlayer player, int page, int pages, String suffix) {
        if (pages < 2) return;
        var message = Component.empty();
        if (page > 1) message.append(pageButton("[←] ", page - 1, suffix));
        message.append(page + "/" + pages);
        if (page < pages) message.append(pageButton(" [→]", page + 1, suffix));
        player.sendSystemMessage(message);
    }

    private static int handlePlayerMaidIndex(CommandContext<CommandSourceStack> context, int requested) throws CommandSyntaxException {
        ServerPlayer player = EntityArgument.getPlayer(context, PLAYER_NAME);
        var maidIndexMap = MaidBackupsManager.getMaidIndexMap(player);

        // 如果没找到
        if (maidIndexMap.isEmpty()) {
            MutableComponent error = Component.translatable("message.touhou_little_maid.maid_backup.player.no_data", player.getScoreboardName());
            player.sendSystemMessage(error.withStyle(ChatFormatting.RED));
            return Command.SINGLE_SUCCESS;
        }

        // 按时间和 UUID 稳定排序。只构造当前页的聊天组件，避免一次打开向客户端推送整份旧索引。
        var entries = new ArrayList<>(maidIndexMap.entrySet());
        entries.sort(Map.Entry.<UUID, MaidBackupsManager.IndexData>comparingByValue(
                Comparator.comparingLong(MaidBackupsManager.IndexData::timestamp).reversed()).thenComparing(Map.Entry.comparingByKey()));
        int pages = Math.ceilDiv(entries.size(), PAGE_SIZE);
        int page = Math.min(pages, requested);
        int start = (page - 1) * PAGE_SIZE;
        MutableComponent separator = Component.translatable("message.touhou_little_maid.maid_backup.player.separator", player.getScoreboardName());
        player.sendSystemMessage(separator.withStyle(ChatFormatting.DARK_GREEN));
        var scratch = new RegistryFriendlyByteBuf(Unpooled.buffer(256, 4096), player.registryAccess());
        try {
            for (int i = start; i < Math.min(entries.size(), start + PAGE_SIZE); i++) {
                var entry = entries.get(i);
                var data = entry.getValue();
                String time = "§7" + getFormattedTime(data.timestamp());
                var msg = Component.literal("§7" + (i + 1) + ". ")
                        .append(MaidInfo.networkName(data.name(), scratch)).withStyle(ChatFormatting.GOLD)
                        .append(CommonComponents.SPACE).append(time);
                String dim = data.dimension();
                if (dim.length() > 256) dim = dim.substring(0, 255) + "…";
                var dimension = Component.translatable("tooltips.touhou_little_maid.fox_scroll.dimension", dim);
                var pos = Component.translatable("tooltips.touhou_little_maid.fox_scroll.position", data.pos().toShortString());
                var hover = new HoverEvent.ShowText(CommonComponents.joinLines(dimension, pos));
                var click = new ClickEvent.RunCommand("/tlm backup get @s " + entry.getKey());
                player.sendSystemMessage(msg.withStyle(style -> style.withHoverEvent(hover).withClickEvent(click)));
            }
        } finally {
            scratch.release();
        }
        navigation(player, page, pages, "");

        return Command.SINGLE_SUCCESS;
    }

    private static int handlePlayerMaid(CommandContext<CommandSourceStack> context, int requested) throws CommandSyntaxException {
        ServerPlayer player = EntityArgument.getPlayer(context, PLAYER_NAME);
        UUID uuid = UuidArgument.getUuid(context, MAID_UUID);

        var maidIndexMap = MaidBackupsManager.getMaidIndexMap(player);
        var indexData = maidIndexMap.get(uuid);
        if (indexData == null) {
            MutableComponent error = Component.translatable("message.touhou_little_maid.maid_backup.maid.not_found", uuid.toString());
            player.sendSystemMessage(error.withStyle(ChatFormatting.RED));
            return Command.SINGLE_SUCCESS;
        }

        var scratch = new RegistryFriendlyByteBuf(Unpooled.buffer(256, 4096), player.registryAccess());
        try {
            var separator = Component.translatable("message.touhou_little_maid.maid_backup.maid.separator",
                    MaidInfo.networkName(indexData.name(), scratch));
            player.sendSystemMessage(separator.withStyle(ChatFormatting.DARK_GREEN));
        } finally {
            scratch.release();
        }

        var backupFiles = MaidBackupsManager.getMaidBackupFiles(player, uuid);
        int pages = Math.max(1, Math.ceilDiv(backupFiles.size(), PAGE_SIZE));
        int page = Math.min(pages, requested);
        int start = (page - 1) * PAGE_SIZE;
        for (int i = start; i < Math.min(backupFiles.size(), start + PAGE_SIZE); i++) {
            String backupFile = backupFiles.get(i);
            MutableComponent msg = Component.literal(backupFile).withStyle(ChatFormatting.DARK_PURPLE);

            // 旧版聊天链接固定使用引号。保留这个格式，同时转义外部导入文件名中的引号和反斜线。
            String argument = StringArgumentType.escapeIfRequired(backupFile);
            if (!argument.startsWith("\"")) argument = "\"" + argument + "\"";
            String command = "/tlm backup get @s " + uuid + " " + argument;
            ClickEvent clickEvent = new ClickEvent.RunCommand(command);
            msg.withStyle(style -> style.withClickEvent(clickEvent));

            player.sendSystemMessage(msg);
        }
        navigation(player, page, pages, " " + uuid);
        return Command.SINGLE_SUCCESS;
    }

    private static int handlePlayerMaidFile(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = EntityArgument.getPlayer(context, PLAYER_NAME);
        UUID uuid = UuidArgument.getUuid(context, MAID_UUID);
        String fileName = StringArgumentType.getString(context, FILE_NAME);

        CompoundTag backupData = MaidBackupsManager.getMaidBackFile(player, uuid, fileName);
        if (backupData.isEmpty()) {
            MutableComponent error = Component.translatable("message.touhou_little_maid.maid_backup.file.not_found", fileName);
            player.sendSystemMessage(error.withStyle(ChatFormatting.RED));
            return 0;
        }

        // 照片不可堆叠。先确认有空位，再转换备份数据，满包时不掉落，也不让创造模式吞掉物品。
        var inventory = player.getInventory();
        int slot = inventory.getFreeSlot();
        if (slot < 0) {
            player.sendSystemMessage(Component.translatable("message.touhou_little_maid.maid_backup.file.full")
                    .withStyle(ChatFormatting.RED));
            return 0;
        }
        ItemStack photo = MaidArchive.get(player.level()).backupPhoto(player, uuid, backupData);
        if (photo.isEmpty()) {
            MutableComponent error = Component.translatable("message.touhou_little_maid.maid_backup.file.not_found", fileName);
            player.sendSystemMessage(error.withStyle(ChatFormatting.RED));
            return 0;
        }
        inventory.setItem(slot, photo);
        player.connection.send(inventory.createInventoryUpdatePacket(slot));

        MutableComponent success = Component.translatable("message.touhou_little_maid.maid_backup.file.success", fileName);
        player.sendSystemMessage(success.withStyle(ChatFormatting.GREEN));
        return Command.SINGLE_SUCCESS;
    }
}
