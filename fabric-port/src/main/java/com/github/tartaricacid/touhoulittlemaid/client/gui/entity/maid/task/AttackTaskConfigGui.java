package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.task;

import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.MonsterListButton;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.TouhouImageButton;
import com.github.tartaricacid.touhoulittlemaid.entity.misc.MonsterType;
import com.github.tartaricacid.touhoulittlemaid.init.InitDataAttachment;
import com.github.tartaricacid.touhoulittlemaid.inventory.container.task.TaskConfigContainer;
import com.github.tartaricacid.touhoulittlemaid.network.message.SetAttackListPackage;
import com.github.tartaricacid.touhoulittlemaid.util.GuiTools;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.google.common.collect.Lists;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import org.anti_ad.mc.ipn.api.IPNButton;
import org.anti_ad.mc.ipn.api.IPNGuiHint;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.apache.commons.lang3.StringUtils;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil.isValid;

@IPNPlayerSideOnly
@IPNGuiHint(button = IPNButton.SORT, horizontalOffset = -36, bottom = -12)
@IPNGuiHint(button = IPNButton.SORT_COLUMNS, horizontalOffset = -24, bottom = -24)
@IPNGuiHint(button = IPNButton.SORT_ROWS, horizontalOffset = -12, bottom = -36)
@IPNGuiHint(button = IPNButton.SHOW_EDITOR, horizontalOffset = -5)
@IPNGuiHint(button = IPNButton.SETTINGS, horizontalOffset = -5)
public class AttackTaskConfigGui extends MaidTaskConfigGui<TaskConfigContainer> {
    private static final Identifier BG = IdentifierUtil.modLoc("textures/gui/attack_task_config.png");
    private static final int ROWS_PER_PAGE = 7;

    private final Map<Identifier, MonsterType> attackGroups;
    private final List<TargetRow> visibleTargets = Lists.newArrayList();
    private EditBox inputField;
    private int page = 0;

    private record TargetRow(Identifier id, Component name) {}

    public AttackTaskConfigGui(TaskConfigContainer screenContainer, Inventory inv, Component titleIn) {
        super(screenContainer, inv, titleIn);
        this.attackGroups = new HashMap<>(this.getMaid().getAttachedOrCreate(InitDataAttachment.ATTACK_LIST).attackGroups());
        this.rebuildTargets();
    }

    private void rebuildTargets() {
        visibleTargets.clear();
        List<TargetRow> neutral = Lists.newArrayList();
        List<TargetRow> friendly = Lists.newArrayList();
        for (var entry : attackGroups.entrySet()) {
            var rows = switch (entry.getValue()) {
                case HOSTILE -> visibleTargets;
                case NEUTRAL -> neutral;
                case FRIENDLY -> friendly;
            };
            // 已卸载模组的实体仍保留在保存列表中，但不占用显示行或页数。
            Identifier id = entry.getKey();
            BuiltInRegistries.ENTITY_TYPE.get(id).ifPresent(type ->
                    rows.add(new TargetRow(id, type.value().getDescription())));
        }
        visibleTargets.addAll(neutral);
        visibleTargets.addAll(friendly);
        page = Mth.clamp(page, 0, lastPage());
    }

    private int lastPage() {
        return Math.max(0, visibleTargets.size() - 1) / ROWS_PER_PAGE;
    }

    @Override
    protected void initAdditionWidgets() {
        int startLeft = leftPos + 87;
        int startTop = topPos + 36;

        this.inputField = new EditBox(this.font, startLeft, startTop, 117, 16, Component.literal("Monster List"));
        this.inputField.setMaxLength(256);
        this.addWidget(this.inputField);

        this.addRenderableWidget(Button.builder(Component.translatable("gui.touhou_little_maid.monster_type.add"), b -> addMonsterType())
                .pos(startLeft + 119, startTop - 1).size(44, 18).build());

        this.addRenderableWidget(new TouhouImageButton(startLeft + 121, startTop + 20, 5, 9, 0, 176, 9, BG, b -> {
            this.page = Math.max(0, page - 1);
            this.init();
        }));
        this.addRenderableWidget(new TouhouImageButton(startLeft + 156, startTop + 20, 5, 9, 5, 176, 9, BG, b -> {
            this.page = Math.min(lastPage(), page + 1);
            this.init();
        }));

        for (int i = 0; i < ROWS_PER_PAGE; i++) {
            int index = page * ROWS_PER_PAGE + i;
            if (index >= visibleTargets.size()) {
                return;
            }
            TargetRow row = visibleTargets.get(index);
            int yOffset = startTop + 31 + 13 * i;
            this.addRenderableWidget(new MonsterListButton(row.name(), startLeft - 1, yOffset, row.id(), this));
        }
    }

    private void addMonsterType() {
        String value = this.inputField.getValue();
        if (StringUtils.isBlank(value)) {
            return;
        }
        if (!isValid(value)) {
            return;
        }
        Identifier id = Identifier.parse(value);
        if (BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
            if (this.attackGroups.put(id, MonsterType.NEUTRAL) != MonsterType.NEUTRAL) {
                syncAttackGroups();
            }
            this.rebuildTargets();
            super.init();
        }
    }

    public void removeMonsterType(Identifier id) {
        if (this.attackGroups.remove(id) == null) return;
        syncAttackGroups();
        this.rebuildTargets();
        super.init();
    }

    public void cycleMonsterType(Identifier id, boolean forward) {
        MonsterType type = attackGroups.get(id);
        if (type == null) return;
        attackGroups.put(id, forward ? type.getNext() : type.getPrevious());
        syncAttackGroups();
    }

    private void syncAttackGroups() {
        // 切换标签或任务会直接替换界面，不保证调用 onClose。只在编辑时提交独立快照。
        ClientPlayNetworking.send(new SetAttackListPackage(getMaid().getId(), menu.containerId, Map.copyOf(attackGroups)));
    }

    @Override
    public void resize(int width, int height) {
        String value = this.inputField.getValue();
        super.resize(width, height);
        this.inputField.setValue(value);
    }

    @Override
    protected void renderAddition(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        this.inputField.extractRenderState(graphics, mouseX, mouseY, partialTicks);

        MutableComponent pageText = Component.literal(String.format("%d/%d", this.page + 1, lastPage() + 1));
        graphics.centeredText(font, pageText, leftPos + 228, topPos + 57, 0xFFFFFFFF);
        graphics.centeredText(font, Component.translatable("gui.touhou_little_maid.monster_type.title"), leftPos + 147, topPos + 57, 0xFFFFFFFF);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        super.extractBackground(graphics, mouseX, mouseY, a);
        GuiTools.guiBlit(graphics, BG, leftPos + 80, topPos + 28, 0, 0, imageWidth, 137);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            return super.keyPressed(event);
        }
        return this.inputField.keyPressed(event) || this.inputField.canConsumeInput() || super.keyPressed(event);
    }

    public Map<Identifier, MonsterType> getAttackGroups() {
        return attackGroups;
    }
}
