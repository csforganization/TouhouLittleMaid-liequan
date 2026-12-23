package com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button;

import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.MaidConfigPackage;
import com.github.tartaricacid.touhoulittlemaid.util.GuiTools;
import com.google.common.collect.Lists;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.schedule.Activity;

import java.text.DecimalFormat;
import java.util.List;
import java.util.Locale;

public class ScheduleButton<T extends AbstractMaidContainer> extends Button {
    private static final Identifier BUTTON = IdentifierUtil.modLoc("textures/gui/maid_gui_button.png");
    private static final DecimalFormat DECIMAL_FORMAT = new DecimalFormat("00");
    private final EntityMaid maid;
    private final T menu;

    public ScheduleButton(int x, int y, AbstractMaidContainerGui<T> gui) {
        super(x, y, 61, 13, Component.empty(), button -> {
        }, Button.DEFAULT_NARRATION);
        this.maid = gui.getMaid();
        this.menu = gui.getMenu();
    }

    @Override
    public void onPress(InputWithModifiers input) {
        ClientPlayNetworking.send(new MaidConfigPackage(menu, MaidConfigPackage.Action.SCHEDULE));
    }

    @Override
    public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        GuiTools.guiBlit(graphics, BUTTON, this.getX(), this.getY(), 82, 43 + 14 * maid.getSchedule().ordinal(), this.width, this.height);
    }

    public List<Component> getTooltips() {
        // 女仆日程在所有维度都使用主世界时钟，而不是服务器运行时长。
        int time = Math.floorMod(maid.level().getOverworldClockTime(), 24000);
        int hour = (time / 1000 + 6) % 24;
        int minute = (time % 1000) * 60 / 1000;
        Activity activity = maid.getScheduleDetail();

        List<Component> out = Lists.newArrayList();
        out.add(Component.literal(String.format("§n%s§7 %s:%s", getScheduleTransText(), DECIMAL_FORMAT.format(hour), DECIMAL_FORMAT.format(minute))));
        switch (maid.getSchedule()) {
            case ALL:
                out.add(Component.literal(String.format("§a█ 00:00-24:00 %s", getActivityTransText(Activity.WORK))));
                break;
            case NIGHT:
                if (activity == Activity.WORK) {
                    out.add(Component.literal(String.format("§a█ 18:00-06:00 %s", getActivityTransText(Activity.WORK))));
                } else {
                    out.add(Component.literal(String.format("§8█ 18:00-06:00 %s", getActivityTransText(Activity.WORK))));
                }

                if (activity == Activity.REST) {
                    out.add(Component.literal(String.format("§a█ 06:00-14:00 %s", getActivityTransText(Activity.REST))));
                } else {
                    out.add(Component.literal(String.format("§8█ 06:00-14:00 %s", getActivityTransText(Activity.REST))));
                }

                if (activity == Activity.IDLE) {
                    out.add(Component.literal(String.format("§a█ 14:00-18:00 %s", getActivityTransText(Activity.IDLE))));
                } else {
                    out.add(Component.literal(String.format("§8█ 14:00-18:00 %s", getActivityTransText(Activity.IDLE))));
                }
                break;
            case DAY:
            default:
                if (activity == Activity.WORK) {
                    out.add(Component.literal(String.format("§a█ 06:00-18:00 %s", getActivityTransText(Activity.WORK))));
                } else {
                    out.add(Component.literal(String.format("§8█ 06:00-18:00 %s", getActivityTransText(Activity.WORK))));
                }

                if (activity == Activity.IDLE) {
                    out.add(Component.literal(String.format("§a█ 18:00-22:00 %s", getActivityTransText(Activity.IDLE))));
                } else {
                    out.add(Component.literal(String.format("§8█ 18:00-22:00 %s", getActivityTransText(Activity.IDLE))));
                }

                if (activity == Activity.REST) {
                    out.add(Component.literal(String.format("§a█ 22:00-06:00 %s", getActivityTransText(Activity.REST))));
                } else {
                    out.add(Component.literal(String.format("§8█ 22:00-06:00 %s", getActivityTransText(Activity.REST))));
                }
        }
        out.add(Component.translatable("tooltips.touhou_little_maid.schedule.desc"));
        return out;
    }

    public String getScheduleTransText() {
        return I18n.get("gui.touhou_little_maid.schedule." + maid.getSchedule().name().toLowerCase(Locale.US));
    }

    public String getActivityTransText(Activity activity) {
        return I18n.get("gui.touhou_little_maid.activity." + activity.getName());
    }
}
