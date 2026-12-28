package com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button;

import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.client.download.pojo.DownloadInfo;
import com.github.tartaricacid.touhoulittlemaid.client.download.pojo.DownloadStatus;
import com.github.tartaricacid.touhoulittlemaid.util.GuiTools;
import com.google.common.collect.Lists;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.List;

public class PackInfoButton extends FlatColorButton {
    private static final Identifier BG = IdentifierUtil.modLoc("textures/gui/download_background.png");
    private final DownloadInfo info;

    public PackInfoButton(int pX, int pY, DownloadInfo info, OnPress onPress) {
        super(pX, pY, 268, 46, Component.empty(), onPress);
        this.info = info;
        this.setTooltips(Lists.newArrayList(Component.translatable(info.getName()), getI18nFormatAuthor(info.getAuthor()),
                getI18nFormatDesc(info.getDesc()), getI18nFormatLicense(info.getLicense())));
    }

    @Override
    public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float pPartialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        // 背景色
        if (isSelect) {
            graphics.fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xff_1E90FF, 0xff_1E90FF);
        } else if (info.getStatus() != DownloadStatus.DOWNLOADED) {
            graphics.fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0xff_434242, 0xff_434242);
        }

        // 如果是下载状态，绘制下载进度条
        int downloadProgress = info.getDownloadProgress();
        if (info.getStatus() == DownloadStatus.DOWNLOADING && downloadProgress >= 0) {
            int widthProgress = this.width * downloadProgress / 100;
            graphics.fillGradient(this.getX(), this.getY(), this.getX() + widthProgress, this.getY() + this.height, 0xff_ff5733, 0xff_ff5733);
        }

        // 绘制需要更新的提示
        if (info.getStatus() == DownloadStatus.NEED_UPDATE) {
            GuiTools.guiBlit(graphics, BG, this.getX() + width - 28, this.getY() + 15, 48, 16, 16, 16);
        }

        // 悬浮或者选中时，显示为蓝色
        if (this.isHoveredOrFocused()) {
            graphics.fillGradient(this.getX(), this.getY() + 1, this.getX() + 1, this.getY() + this.height - 1, 0xff_F3EFE0, 0xff_F3EFE0);
            graphics.fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + 1, 0xff_F3EFE0, 0xff_F3EFE0);
            graphics.fillGradient(this.getX() + this.width - 1, this.getY() + 1, this.getX() + this.width, this.getY() + this.height - 1, 0xff_F3EFE0, 0xff_F3EFE0);
            graphics.fillGradient(this.getX(), this.getY() + this.height - 1, this.getX() + this.width, this.getY() + this.height, 0xff_F3EFE0, 0xff_F3EFE0);
        }

        // 显示成女仆、坐垫或者声音图标
        int count = info.getTypeCount();
        if (count == 3) {
            GuiTools.guiBlit(graphics, BG, this.getX() + 7, this.getY() + 7,0, 96, 32, 32);
        } else if (count == 2) {
            if (!info.hasType(DownloadInfo.TypeEnum.MAID)) {
                GuiTools.guiBlit(graphics, BG, this.getX() + 7, this.getY() + 7, 64, 64, 32, 32);
            } else if (!info.hasType(DownloadInfo.TypeEnum.CHAIR)) {
                GuiTools.guiBlit(graphics, BG, this.getX() + 7, this.getY() + 7,32, 64, 32, 32 );
            } else {
                GuiTools.guiBlit(graphics, BG, this.getX() + 7, this.getY() + 7, 0, 64, 32, 32);
            }
        } else {
            if (info.hasType(DownloadInfo.TypeEnum.MAID)) {
                GuiTools.guiBlit(graphics, BG, this.getX() + 7, this.getY() + 7, 0, 32, 32, 32);
            } else if (info.hasType(DownloadInfo.TypeEnum.CHAIR)) {
                GuiTools.guiBlit(graphics, BG, this.getX() + 7, this.getY() + 7, 32, 32, 32, 32);
            } else {
                GuiTools.guiBlit(graphics, BG, this.getX() + 7, this.getY() + 7, 64, 32, 32, 32);
            }
        }

        // 渲染文本
        //int i = getFGColor();
        int i = this.active ? 16777215 : 10526880;
        this.renderString(graphics, minecraft.font, i | Mth.ceil(this.alpha * 255.0F) << 24);

        // 下载完成，灰色遮罩
        if (info.getStatus() == DownloadStatus.DOWNLOADED) {
            graphics.fillGradient(this.getX(), this.getY(), this.getX() + this.width, this.getY() + this.height, 0x7f_232222, 0x7f_232222);
        }
    }

    @Override
    public void renderString(GuiGraphicsExtractor graphics, Font font, int pColor) {
        int startX = this.getX() + 50;
        int startY = this.getY() + 4;

        int available = width - 55 - (info.getStatus() == DownloadStatus.NEED_UPDATE ? 23 : 0);
        String version = getI18nFormatFileVersion(info.getVersion());
        int versionWidth = font.width(version);
        boolean drawVersion = versionWidth < available / 2;
        String title = fit(font, Component.translatable(info.getName()).getString(), available - (drawVersion ? versionWidth + 5 : 0));
        graphics.text(font, title, startX, startY, 0xFFFFFFFF);
        if (drawVersion) graphics.text(font, version, startX + 5 + font.width(title), startY, 0xFF55FF55);
        graphics.text(font, fit(font, getI18nFormatFileSize(info.getFormatFileSize()).getString(), available), startX, startY + 10, 0xFFFFAA00);
        graphics.text(font, fit(font, getI18nFormatAuthor(info.getAuthor()).getString(), available), startX, startY + 20, 0xFF55FFFF);
        String time = getI18nFormatFileTime(info.getFormatData()).getString();
        if (font.width(time) > available) time = info.getFormatData();
        graphics.text(font, fit(font, time, available), startX, startY + 30, 0xFFAAAAAA);
    }

    private static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, width - font.width("…")) + "…";
    }

    private String getI18nFormatFileVersion(String version) {
        return "§nv" + version;
    }

    private MutableComponent getI18nFormatAuthor(List<String> authors) {
        String str = String.join(I18n.get("gui.touhou_little_maid.resources_download.author.delimiter"), authors);
        return Component.translatable("gui.touhou_little_maid.resources_download.author", str);
    }

    private MutableComponent getI18nFormatFileSize(String size) {
        return Component.translatable("gui.touhou_little_maid.resources_download.file_size", size);
    }

    private MutableComponent getI18nFormatFileTime(String time) {
        return Component.translatable("gui.touhou_little_maid.resources_download.upload_time", time);
    }

    private MutableComponent getI18nFormatLicense(String license) {
        return Component.translatable("gui.touhou_little_maid.resources_download.license", license).withStyle(ChatFormatting.DARK_PURPLE).withStyle(ChatFormatting.ITALIC);
    }

    private MutableComponent getI18nFormatDesc(String desc) {
        return Component.translatable(desc).withStyle(ChatFormatting.GRAY);
    }
}
