package com.github.tartaricacid.touhoulittlemaid.client.gui.entity.model;

import cn.sh1rocu.touhoulittlemaid.mixin.accessor.ScreenAccessor;
import com.github.tartaricacid.touhoulittlemaid.util.IdentifierUtil;
import com.github.tartaricacid.touhoulittlemaid.client.gui.SearchQuery;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.ImageButtonWithId;
import com.github.tartaricacid.touhoulittlemaid.client.gui.widget.button.TouhouImageButton;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.texture.SizeTexture;
import com.github.tartaricacid.touhoulittlemaid.client.resource.loader.CustomPackLoader;
import com.github.tartaricacid.touhoulittlemaid.client.resource.pojo.CustomModelPack;
import com.github.tartaricacid.touhoulittlemaid.client.resource.pojo.IModelInfo;
import com.github.tartaricacid.touhoulittlemaid.config.CommonConfig;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.MiscConfig;
import com.github.tartaricacid.touhoulittlemaid.util.GuiTools;
import com.github.tartaricacid.touhoulittlemaid.util.ParseI18n;
import com.google.common.collect.Lists;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.NonNull;

import java.util.*;
import java.util.stream.Collectors;

import static com.github.tartaricacid.touhoulittlemaid.client.resource.pojo.MaidModelInfo.ENCRYPT_EGG_NAME;
import static com.github.tartaricacid.touhoulittlemaid.client.resource.pojo.MaidModelInfo.NORMAL_EGG_NAME;

public abstract class AbstractModelGui<T extends LivingEntity, E extends IModelInfo> extends Screen {
    public static final Button.OnPress NO_PRESS = (b) -> {
    };

    private static final Identifier BG = IdentifierUtil.modLoc("textures/gui/skin_select.png");
    private static final Identifier SIDE = IdentifierUtil.modLoc("textures/gui/skin_select_side.png");
    private static final Identifier EMPTY_ICON = IdentifierUtil.modLoc("textures/gui/empty_model_pack_icon.png");

    private static final SimpleTexture EMPTY_ICON_TEXTURE = new SimpleTexture(EMPTY_ICON);

    protected final T entity;
    private final SkinGuiNumber<E> guiNumber;
    private final List<CustomModelPack<E>> modelPackList;
    private final ModelIconRenderer.Icon[] icons = new ModelIconRenderer.Icon[ModelIconRenderer.PAGE_SIZE];
    private int packGeneration;

    private EditBox searchBox;
    private String searchText = "";
    private List<E> filteredModelList = null;
    /**
     * 是否处于搜索模式
     */
    private boolean isSearchMode = false;
    /**
     * 所有 pack 中的模型列表
     */
    private final List<E> allModelsList = Lists.newArrayList();
    /**
     * 是否正在拖拽滚动条
     */
    private boolean scrolling = false;

    public AbstractModelGui(T entity, List<CustomModelPack<E>> listPack) {
        super(Component.literal("Custom Model GUI"));
        this.entity = entity;
        this.modelPackList = listPack;
        this.guiNumber = new SkinGuiNumber<>(modelPackList);
        refreshModels();
    }

    private void refreshModels() {
        packGeneration = CustomPackLoader.generation();
        setPageIndex(Mth.clamp(getPageIndex(), 0, guiNumber.getPageSize() - 1));
        setPackIndex(Mth.clamp(getPackIndex(), 0, guiNumber.getPackSize() - 1));
        setRowIndex(isSearchMode ? 0 : Mth.clamp(getRowIndex(), 0, guiNumber.getRowSize(getPackIndex())));

        allModelsList.clear();
        for (CustomModelPack<E> pack : modelPackList) {
            allModelsList.addAll(pack.getModelList());
        }
    }

    /**
     * 绘制左侧示例实体
     *
     * @param middleX 屏幕参考中点
     * @param middleY 屏幕参考中点
     * @param mouseX  鼠标 x 坐标
     * @param mouseY  鼠标 Y 坐标
     */
    protected abstract void drawLeftEntity(GuiGraphicsExtractor graphics, int middleX, int middleY, float mouseX, float mouseY);

    /**
     * 绘制右侧示例实体
     *
     * @param posX      实体所在的 x 坐标
     * @param posY      实体所在的 y 坐标
     * @param modelItem 该实体应该对应的模型数据
     */
    protected abstract void drawRightEntity(GuiGraphicsExtractor graphics, int posX, int posY, E modelItem);

    /**
     * 打开详情界面
     *
     * @param entity    实体
     * @param modelInfo 该实体应该对应的模型数据
     */
    protected abstract void openDetailsGui(T entity, E modelInfo);

    /** 详情页显示时原选模页不会 tick，仍需由入口检查其编辑对象。 */
    public boolean closeIfInvalid() {
        return false;
    }

    /**
     * 发包通知模型更改
     *
     * @param entity    实体
     * @param modelInfo 该实体应该对应的模型数据
     */
    protected abstract void notifyModelChange(T entity, E modelInfo);

    protected abstract void addModelCustomTips(E modelItem, List<Component> tooltips);

    protected abstract int getPackIndex();

    protected abstract void setPackIndex(int packIndex);

    protected abstract int getRowIndex();

    protected abstract void setRowIndex(int rowIndex);

    protected abstract int getPageIndex();

    protected abstract void setPageIndex(int packIndex);

    private int gridCenterY() {
        // 分页标记向上延伸 118 像素，搜索标签向下延伸 122 像素。
        return Math.min(height / 2, height - 122);
    }

    private int gridCenterX() {
        return Math.min(width / 2 + 50, width - 149);
    }

    @Override
    public void init() {
        boolean focusSearch = isSearchMode && (searchBox == null || !searchBox.isVisible() || searchBox.isFocused());
        this.clearWidgets();
        Arrays.fill(icons, null);
        if (packGeneration != CustomPackLoader.generation()) {
            refreshModels();
        }

        // 初始化时更新过滤列表
        this.updateFilteredModelList();

        int startX = gridCenterX();
        int startY = gridCenterY();

        // 模型包的分栏按钮
        for (int index = 0; index < 7; index++) {
            addTabButton(startX, startY, index);
        }

        // 关闭当前界面的按键
        this.addRenderableWidget(new TouhouImageButton(startX + 122, startY - 97, 21, 17,
                58, 201, 18, BG, b -> this.onClickCloseButton()));

        // 添加切换页面的按钮
        addPageButton(startX, startY);

        // 添加切换模型的按钮
        addModelButton(startX, startY);

        // 模型包翻页
        addScrollButton(startX, startY);

        int leftWidth = startX - 128;
        var cacheLabel = Component.translatable("gui.touhou_little_maid.skin.enable_cache");
        boolean compact = leftWidth < font.width(cacheLabel) + 28;
        Checkbox cache = Checkbox.builder(compact ? Component.empty() : cacheLabel, font)
                .maxWidth(leftWidth - 4).selected(MiscConfig.MODEL_ICON_CACHE.get())
                .onValueChange((box, enabled) -> {
                    Arrays.fill(icons, null);
                    MiscConfig.MODEL_ICON_CACHE.set(enabled);
                    CommonConfig.CONFIG.save();
                }).build();
        if (compact) cache.setTooltip(net.minecraft.client.gui.components.Tooltip.create(cacheLabel));
        cache.setX((leftWidth - cache.getWidth()) / 2);
        cache.setY(Math.max(2, startY - 81 - cache.getHeight()));
        this.addRenderableWidget(cache);

        // 刷新模型网格时保留同一个输入框，连续输入和在词中间编辑都不丢焦点、光标和选区。
        if (searchBox == null) {
            searchBox = new EditBox(font, 216, 18, Component.translatable("gui.touhou_little_maid.skin.search"));
            searchBox.setMaxLength(48);
            SearchQuery.hint(searchBox);
            searchBox.setTextColor(0xFFFFFFFF);
            searchBox.setHint(Component.translatable("gui.touhou_little_maid.skin.search.hint")
                    .withStyle(ChatFormatting.DARK_GRAY));
            searchBox.setResponder(this::onSearchTextChanged);
        }
        if (!searchBox.getValue().equals(searchText)) searchBox.setValue(searchText);
        searchBox.setPosition(startX - 96, startY + 101);
        searchBox.setVisible(isSearchMode);
        addRenderableWidget(searchBox);
        if (focusSearch) setFocused(searchBox);

        // 添加搜索标签（独立的标签，位于左下角）
        this.addSearchTabButton(startX, startY);
    }

    private void addModelButton(int startX, int startY) {
        // 使用过滤后的列表
        List<E> displayList = getDisplayModelList();

        // 起始坐标
        int offsetX = -100;
        int offsetY = -35;

        // 切割列表，让其一页最多显示 55 个模型（11列 x 5行），但是又不至于溢出
        int fromIndex = guiNumber.modelFromIndex(getRowIndex());
        // 确保 fromIndex 不超出列表范围
        if (fromIndex >= displayList.size()) {
            return;
        }

        int toIndex = Math.min(
                fromIndex + ModelIconRenderer.PAGE_SIZE,
                displayList.size()  // 确保不超出过滤列表的大小
        );

        // 开始添加按键，顺便装填按键对应模型的索引
        for (E modelItem : displayList.subList(fromIndex, toIndex)) {
            this.addRenderableWidget(new TouhouImageButton(startX + offsetX - 8, startY + offsetY - 26, 15,
                    24, 41, 201, 24, BG, onModelButtonClick(modelItem)));

            // 往右绘制
            offsetX = offsetX + 20;

            // 如果超出一定限制，换行
            if (offsetX > 105) {
                offsetX = -100;
                offsetY = offsetY + 30;
            }
        }
    }

    private void addScrollButton(int startX, int startY) {
        TouhouImageButton upButton = new TouhouImageButton(startX - 256 / 2 + 253, startY - 73, 14,
                10, 24, 15, 10, SIDE, b -> {
            int row = Mth.clamp(getRowIndex() - 1, 0, getDisplayRowSize());
            if (row != getRowIndex()) {
                setRowIndex(row);
                this.init();
            }
        });
        Button downButton = new TouhouImageButton(startX - 256 / 2 + 253, startY - 73 + 156, 14,
                10, 38, 15, 10, SIDE, b -> {
            int row = Mth.clamp(getRowIndex() + 1, 0, getDisplayRowSize());
            if (row != getRowIndex()) {
                setRowIndex(row);
                this.init();
            }
        });
        this.addRenderableWidget(upButton);
        this.addRenderableWidget(downButton);
    }

    private Button.OnPress onModelButtonClick(E modelItem) {
        return (button) -> {
            if (Screens.getMinecraft(this).hasShiftDown()) {
                openDetailsGui(entity, modelItem);
            } else {
                notifyModelChange(entity, modelItem);
            }
        };
    }

    private void addPageButton(int startX, int startY) {
        Button prePage = Button.builder(Component.literal("<"), b -> {
            setRowIndex(0);
            setPageIndex(Mth.clamp(getPageIndex() - 1, 0, guiNumber.getPageSize() - 1));
            setPackIndex(guiNumber.tabToPackIndex(0, getPageIndex()));
            this.init();
        }).pos(startX - 119, startY - 101).size(20, 20).build();
        Button nextPage = Button.builder(Component.literal(">"), b -> {
            setRowIndex(0);
            setPageIndex(Mth.clamp(getPageIndex() + 1, 0, guiNumber.getPageSize() - 1));
            setPackIndex(guiNumber.tabToPackIndex(0, getPageIndex()));
            this.init();
        }).pos(startX + 99, startY - 101).size(20, 20).build();
        if (getPageIndex() == 0) {
            prePage.active = false;
        }
        if (getPageIndex() == guiNumber.getPageSize() - 1) {
            nextPage.active = false;
        }
        this.addRenderableWidget(prePage);
        this.addRenderableWidget(nextPage);
    }

    private void addTabButton(int startX, int startY, int index) {
        // 当前选中标签
        if (index == guiNumber.getTabIndex(getPackIndex()) && !isSearchMode) {
            // 当前选中的标签（选中状态）
            this.addRenderableWidget(new TouhouImageButton(startX - 98 + 28 * index, startY - 108,
                    28, 31, 116, 224, 0, BG, NO_PRESS));
            return;
        }

        // 其他标签
        if (index < guiNumber.getTabSize(getPackIndex())) {
            this.addRenderableWidget(new ImageButtonWithId(index, startX - 98 + 28 * index, startY - 105,
                    28, 25, 116, 194, 0, BG, b -> {
                ImageButtonWithId imageButton = (ImageButtonWithId) b;
                int packIndex = guiNumber.tabToPackIndex(imageButton.getIndex(), getPageIndex());
                setRowIndex(0);
                setPackIndex(packIndex);

                // 当点击其他标签页时，清空搜索状态
                isSearchMode = false;
                searchText = "";
                this.init();
            }));
        }
    }

    /**
     * 添加搜索标签按钮（独立的标签，位于左下角）
     */
    private void addSearchTabButton(int startX, int startY) {
        // 搜索标签位置：右侧UI的左下角
        int searchTabX = startX - 121;
        int searchTabY = startY + 100;

        if (isSearchMode) {
            this.addRenderableWidget(new TouhouImageButton(searchTabX, searchTabY - 4, 24, 26,
                    145, 194, 0, BG, NO_PRESS));
        } else {
            this.addRenderableWidget(new TouhouImageButton(searchTabX, searchTabY, 24, 21,
                    145, 220, 0, BG, b -> {
                // 切换到搜索模式
                setRowIndex(0);
                isSearchMode = true;
                this.init();
            }));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        if (packGeneration != CustomPackLoader.generation()) {
            init(); // 原列表被原地重载，搜索结果、点击目标和缩略图必须一起更新。
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTicks);
        // 中心点
        int middleX = gridCenterX();
        int middleY = gridCenterY();

        // 绘制 GUI 背景
        GuiTools.guiBlit(graphics, BG, middleX - 256 / 2, middleY - 80, 0, 0, 256, 180);
        GuiTools.guiBlit(graphics, SIDE, middleX - 256 / 2 + 250, middleY - 80, 0, 0, 24, 180);

        // 绘制侧边的滚动条
        drawScrollSide(graphics, middleX, middleY);

        // 调用父类方法绘制按钮列表、标签列表
        drawButton(graphics, mouseX, mouseY, partialTicks);

        // 绘制标签栏图标
        drawTabIcon(graphics, middleX, middleY);

        // 绘制左边示例实体
        drawLeftEntity(graphics, middleX, middleY, mouseX, mouseY);

        // 绘制实体，绘制完毕后绘制文本提示
        drawEntity(graphics, middleX, middleY);

        // 绘制其他文本提示
        drawTooltips(graphics, mouseX, mouseY, middleX, middleY);
    }

    private void drawButton(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
        for (Renderable button : ((ScreenAccessor) this).tlm$getRenderables()) {
            button.extractRenderState(graphics, mouseX, mouseY, partialTicks);
        }
    }

    private void drawScrollSide(GuiGraphicsExtractor graphics, int middleX, int middleY) {
        if (canScrollCurrentList()) {
            GuiTools.guiBlit(graphics, SIDE, middleX - 256 / 2 + 254,
                    (middleY - 61) + (int) (127 * getCurrentScrollPosition()),
                    24, 0, 12, 15);
        } else {
            GuiTools.guiBlit(graphics, SIDE, middleX - 256 / 2 + 254,
                    middleY - 61 + (int) (127 * getCurrentScrollPosition()),
                    36, 0, 12, 15);
        }
    }

    private void drawTabIcon(GuiGraphicsExtractor graphics, int middleX, int middleY) {
        // 模型包的分栏按钮图标
        int size = guiNumber.getTabSize(getPackIndex());
        for (int index = 0; index < size; index++) {
            CustomModelPack<E> pack = modelPackList.get(guiNumber.tabToPackIndex(index, getPageIndex()));
            Identifier icon = pack.getIcon();
            if (icon != null) {
                AbstractTexture iconTexture = Minecraft.getInstance().getTextureManager().getTexture(icon);
                if (EMPTY_ICON_TEXTURE.equals(iconTexture)) {
                    icon = EMPTY_ICON;
                }
                if (pack.getIconAnimation() == CustomModelPack.AnimationState.UNCHECK) {
                    checkIconAnimation(pack, icon);
                }
                if (pack.getIconAnimation() == CustomModelPack.AnimationState.FALSE) {
                    GuiTools.guiBlit(graphics, icon, middleX - 92 + 28 * index, middleY - 98,
                            0, 0, 16, 16, 16, 16);
                } else {
                    int time = getTickTime() / pack.getIconDelay();
                    int iconIndex = time % pack.getIconAspectRatio();
                    GuiTools.guiBlit(graphics, icon, middleX - 92 + 28 * index, middleY - 98,
                            0, iconIndex * 16, 16,
                            16, 16, 16 * pack.getIconAspectRatio());
                }
            }
        }
    }

    private int getTickTime() {
        return (int) System.currentTimeMillis() / 50;
    }

    private void checkIconAnimation(CustomModelPack<E> pack, Identifier icon) {
        AbstractTexture iconText = Screens.getMinecraft(this).getTextureManager().getTexture(icon);
        if (iconText instanceof SizeTexture sizeTexture) {
            int width = sizeTexture.getWidth();
            int height = sizeTexture.getHeight();
            if (width >= height) {
                pack.setIconAnimation(CustomModelPack.AnimationState.FALSE);
            } else {
                pack.setIconAnimation(CustomModelPack.AnimationState.TRUE);
                pack.setIconAspectRatio(height / width);
            }
        } else {
            pack.setIconAnimation(CustomModelPack.AnimationState.FALSE);
        }
    }

    /**
     * 绘制所有的模型实体图案
     */
    private void drawEntity(GuiGraphicsExtractor graphics, int middleX, int middleY) {
        // 绘制包信息或搜索模式提示
        if (!isSearchMode) {
            // 获取当前包索引得到的模型列表
            CustomModelPack<E> pack = modelPackList.get(getPackIndex());
            // 绘制包信息
            drawPackInfoText(graphics, pack, middleX, middleY);
        }

        // 使用过滤后的列表
        List<E> displayList = getDisplayModelList();

        // 起始坐标
        int offsetX = -100;
        int offsetY = -38;

        // 切割列表，让其一页最多显示 55 个模型（11列 x 5行），但是又不至于溢出
        int fromIndex = guiNumber.modelFromIndex(getRowIndex());
        // 确保 fromIndex 不超出列表范围
        if (fromIndex >= displayList.size()) {
            if (isSearchMode) graphics.centeredText(font, Component.translatable("gui.touhou_little_maid.search.empty"),
                    middleX, middleY, 0xFFDDDDDD);
            return;
        }

        int toIndex = Math.min(
                fromIndex + ModelIconRenderer.PAGE_SIZE,
                displayList.size()
        );

        // 开始绘制实体图案，并往上添加对应模型和材质
        boolean cache = MiscConfig.MODEL_ICON_CACHE.get();
        for (int i = fromIndex; i < toIndex; i++) {
            E modelItem = displayList.get(i);
            int x = middleX + offsetX, y = middleY + offsetY;
            if (cache) {
                drawIcon(graphics, i - fromIndex, x, y, modelItem);
            } else {
                drawRightEntity(graphics, x, y, modelItem);
            }
            // 往右绘制
            offsetX = offsetX + 20;
            // 如果超出一定限制，换行
            if (offsetX > 105) {
                offsetX = -100;
                offsetY = offsetY + 30;
            }
        }
    }

    private void drawIcon(GuiGraphicsExtractor graphics, int index, int x, int y, E modelItem) {
        if (icons[index] == null) {
            // 复用三种列表原有的实体姿态、彩蛋遮罩和裁剪，不重新实现原版抽取算法。
            GuiRenderState scratch = new GuiRenderState();
            drawRightEntity(new GuiGraphicsExtractor(minecraft, scratch, 0, 0), x, y, modelItem);
            scratch.forEachPictureInPicture(state -> {
                if (state instanceof GuiEntityRenderState entityState) {
                    icons[index] = new ModelIconRenderer.Icon(index, entityState);
                }
            });
        }
        if (icons[index] != null) {
            graphics.guiRenderState.addPicturesInPictureState(icons[index]);
        }
    }

    /**
     * 绘制包的文本信息
     */
    private void drawPackInfoText(GuiGraphicsExtractor graphics, CustomModelPack<E> pack, int middleX, int middleY) {
        int offsetY = -80;
        int sideMiddleX = (middleX - 256 / 2) / 2;
        if (sideMiddleX < 45) {
            graphics.centeredText(font, (getPageIndex() + 1) + "/" + guiNumber.getPageSize(), middleX, middleY - 118, 0xFFFFFFFF);
            return;
        }

        // 绘制包名
        MutableComponent packName = ParseI18n.parse(pack.getPackName());
        List<FormattedText> packSplitName = font.getSplitter().splitLines(packName, (middleX - 256 / 2) - 20, Style.EMPTY);
        for (FormattedText properties : packSplitName) {
            offsetY += 10;
            graphics.centeredText(font, properties.getString(), sideMiddleX, middleY + offsetY, 0xFFffffff);
        }

        // 如果描述不为空，逐行绘制描述
        for (Component str : ParseI18n.parse(pack.getDescription())) {
            List<FormattedText> split = font.getSplitter().splitLines(str, (middleX - 256 / 2) - 20, Style.EMPTY);
            for (FormattedText properties : split) {
                offsetY += 10;
                graphics.centeredText(font, properties.getString(), sideMiddleX, middleY + offsetY, 0xFF777777);
            }
        }

        // 绘制作者列表
        if (!pack.getAuthor().isEmpty()) {
            for (List<String> textList : Lists.partition(pack.getAuthor(), 2)) {
                offsetY += 10;
                graphics.centeredText(font, Component.literal(textList.toString()).withStyle(ChatFormatting.GOLD),
                        sideMiddleX, middleY + offsetY, 0xFFffffff);
            }
        }

        // 绘制版本信息
        if (pack.getVersion() != null) {
            offsetY += 10;
            graphics.centeredText(font, Component.translatable("gui.touhou_little_maid.skin.text.version", pack.getVersion())
                            .withStyle(ChatFormatting.DARK_AQUA),
                    sideMiddleX, middleY + offsetY, 0xFFffffff);
        }

        // 绘制日期信息
        if (pack.getDate() != null) {
            offsetY += 10;
            graphics.centeredText(font, Component.translatable("gui.touhou_little_maid.skin.text.date", pack.getDate())
                            .withStyle(ChatFormatting.GREEN),
                    sideMiddleX, middleY + offsetY, 0xFFffffff);
        }

        // 绘制最后的翻页数
        graphics.centeredText(font, String.format("%s/%s", getPageIndex() + 1, guiNumber.getPageSize()), middleX, middleY - 118, 0xFFffffff);
    }

    /**
     * 绘制模型对应的文本提示<br>
     * 用遍历方式绘制文本提示，因为绝大多数情况下是空循环体（可能就涉及几个简单的 int 运算）<br>
     * 应该不会存在性能问题<br>
     */
    private void drawTooltips(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int middleX, int middleY) {
        // 使用过滤后的列表
        List<E> displayList = getDisplayModelList();

        // 起始坐标
        int offsetX = -100;
        int offsetY = -35;

        // 切割列表，让其一页最多显示 55 个模型（11列 x 5行），但是又不至于溢出
        int fromIndex = guiNumber.modelFromIndex(getRowIndex());
        // 确保 fromIndex 不超出列表范围
        if (fromIndex < displayList.size()) {
            int toIndex = Math.min(
                    fromIndex + 55,  // 每页最多显示 55 个模型（11列 x 5行）
                    displayList.size()
            );

            // 开始绘制实体图案，并往上添加对应模型和材质
            for (E modelItem : displayList.subList(fromIndex, toIndex)) {
                // 判定鼠标所在的位置
                boolean isxInRange = middleX + offsetX - 8 < mouseX && mouseX < middleX + offsetX + 7;
                boolean isyInRange = middleY + offsetY - 23 < mouseY && mouseY < middleY + offsetY + 1;

                // 在位置内，就绘制文本提示
                if (isxInRange && isyInRange) {
                    // 绘制的文本
                    List<String> str = new ArrayList<>();
                    // 塞入模型名称
                    str.add(modelItem.getName());
                    // 塞入描述
                    str.addAll(modelItem.getDescription());
                    // 转换为 ITextComponent
                    List<Component> tooltips = ParseI18n.parse(str);
                    // 添加额外的提示
                    addModelCustomTips(modelItem, tooltips);
                    // 塞入提示语
                    if (!modelItem.getName().equals(ENCRYPT_EGG_NAME) && !modelItem.getName().equals(NORMAL_EGG_NAME)) {
                        tooltips.add(Component.translatable("gui.touhou_little_maid.skin.tooltips.show_details")
                                .withStyle(ChatFormatting.DARK_PURPLE));
                    }
                    // 当开启显示更多物品信息功能时，显示模型 ID
                    if (Screens.getMinecraft(this).options.advancedItemTooltips) {
                        tooltips.add(Component.literal(modelItem.getModelId().toString()).withStyle(ChatFormatting.DARK_GRAY));
                    }
                    // 添加包名（搜索模式下需要查找模型所属的pack）
                    if (isSearchMode) {
                        CustomModelPack<E> modelPack = findPackForModel(modelItem);
                        if (modelPack != null) {
                            tooltips.add(ParseI18n.parse(modelPack.getPackName()).withStyle(ChatFormatting.BLUE));
                        }
                    } else {
                        CustomModelPack<E> pack = modelPackList.get(getPackIndex());
                        tooltips.add(ParseI18n.parse(pack.getPackName()).withStyle(ChatFormatting.BLUE));
                    }
                    // 绘制解析过的文本提示
                    graphics.setTooltipForNextFrame(font, tooltips, Optional.empty(), mouseX, mouseY);
                }

                // 往右绘制
                offsetX = offsetX + 20;

                // 如果超出一定限制，换行
                if (offsetX > 105) {
                    offsetX = -100;
                    offsetY = offsetY + 30;
                }
            }
        }

        // 绘制标签页的文本提示
        int size = guiNumber.getTabSize(getPackIndex());
        for (int index = 0; index < size; index++) {
            boolean isxInRange = middleX - 98 + 28 * index < mouseX && mouseX < middleX - 98 + 28 * index + 28;
            boolean isyInRange = middleY - 108 < mouseY && mouseY < middleY - 108 + 31;
            if (isxInRange && isyInRange) {
                CustomModelPack<E> hoverPack = modelPackList.get(guiNumber.tabToPackIndex(index, getPageIndex()));
                graphics.setTooltipForNextFrame(font, ParseI18n.parse(hoverPack.getPackName()), mouseX, mouseY);
            }
        }

        // 绘制关闭按钮的文本提示
        boolean xInRange = (middleX + 122) < mouseX && mouseX < (middleX + 143);
        boolean yInRange = (middleY - 97) < mouseY && mouseY < (middleY - 80);
        if (xInRange && yInRange) {
            graphics.setTooltipForNextFrame(font, Component.translatable("gui.touhou_little_maid.skin.button.close"), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (deltaY != 0) {
            int index = 0;
            // 向上滚
            if (deltaY > 0) {
                index = 1;
            }
            // 向下滚
            if (deltaY < 0) {
                index = -1;
            }
            int row = Mth.clamp(getRowIndex() - index, 0, getDisplayRowSize());
            if (row != getRowIndex()) {
                setRowIndex(row);
                this.init();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        // 处理搜索框的点击事件
        if (this.searchBox != null && this.searchBox.mouseClicked(event, doubleClick)) {
            this.setFocused(this.searchBox);
            return true;
        }
        // 检测是否点击了滚动条区域，开始拖拽
        if (canScrollCurrentList() && isOverScrollbar(event.x(), event.y())) {
            this.scrolling = true;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        // 处理搜索框的键盘输入
        if (this.searchBox != null && this.searchBox.isFocused()) {
            if (this.searchBox.keyPressed(event)) {
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        return super.keyReleased(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        // 处理搜索框的字符输入
        if (this.searchBox != null && this.searchBox.isFocused()) {
            if (this.searchBox.charTyped(event)) {
                return true;
            }
        }
        return super.charTyped(event);
    }

    @Override
    public boolean mouseDragged(@NonNull MouseButtonEvent event, double dx, double dy) {
        if (this.scrolling) {
            int totalRows = getDisplayRowSize();
            if (totalRows <= 0) {
                return true;
            }
            // 滚动条区域：middleY - 61 到 middleY + 66，总高 127，滑块高 15
            int middleY = gridCenterY();
            int scrollTop = middleY - 61;
            int trackHeight = 127;
            int thumbHeight = 15;
            double dragRange = trackHeight - thumbHeight;
            if (dragRange <= 0) {
                return true;
            }
            double progress = Mth.clamp((event.y() - scrollTop - thumbHeight / 2.0) / dragRange, 0.0, 1.0);
            int newRow = Mth.clamp((int) Math.round(progress * totalRows), 0, totalRows);
            if (newRow != getRowIndex()) {
                setRowIndex(newRow);
                this.init();
            }
            return true;
        } else {
            return super.mouseDragged(event, dx, dy);
        }
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        this.scrolling = false;
        return super.mouseReleased(event);
    }

    /**
     * 搜索文本变化时的回调
     *
     * @param text 新的搜索文本
     */
    private void onSearchTextChanged(String text) {
        if (!this.searchText.equals(text)) {
            this.searchText = text;
            this.setRowIndex(0);
            this.init();
        }
    }

    /**
     * 根据搜索文本更新过滤后的模型列表
     */
    private void updateFilteredModelList() {
        if (isSearchMode) {
            // 搜索模式下，从所有模型列表中过滤
            if (StringUtils.isBlank(searchText)) {
                // 无搜索文本时，显示所有模型
                filteredModelList = allModelsList;
            } else {
                // 有搜索文本时，从所有模型中过滤
                var matcher = new SearchQuery(searchText);
                filteredModelList = allModelsList.stream()
                        .filter(model -> filterKeyWord(model, matcher))
                        .collect(Collectors.toList());
            }
        } else {
            // 非搜索模式下，置空
            filteredModelList = null;
        }
    }

    /**
     * 判断当前模型信息是否包含关键词。不区分大小写。
     *
     * @param model   模型
     * @param matcher 当前搜索条件
     */
    private boolean filterKeyWord(E model, SearchQuery matcher) {
        // 先尝试匹配模型名
        String modelName = ParseI18n.getI18nValue(model.getName());
        if (matcher.matches(modelName)) {
            return true;
        }

        // 然后是描述
        for (String desc : model.getDescription()) {
            String descText = ParseI18n.getI18nValue(desc);
            if (matcher.matches(descText)) {
                return true;
            }
        }

        // 最后是 ID 匹配
        return matcher.matchesLowercase(model.getModelId().toString());
    }

    /**
     * 获取当前应该显示的模型列表（原始列表或过滤后的列表）
     *
     * @return 显示的模型列表
     */
    private List<E> getDisplayModelList() {
        if (isSearchMode) {
            // 搜索模式下，使用所有模型列表或过滤后的列表
            return Objects.requireNonNullElseGet(filteredModelList, () ->
                    Objects.requireNonNullElse(allModelsList, Collections.emptyList()));
        } else {
            // 正常模式下，使用当前包的模型列表或过滤后的列表
            return modelPackList.get(getPackIndex()).getModelList();
        }
    }

    /**
     * 获取当前显示列表的实际行数
     */
    private int getDisplayRowSize() {
        List<E> displayList = getDisplayModelList();
        if (displayList == null || displayList.isEmpty()) {
            return 0;
        }
        int row = (displayList.size() - 1) / 11 + 1;  // 11 是每行模型数
        return Math.max(row - 5, 0);  // 5 是可见行数，超过5行才能滚动
    }

    /**
     * 在所有pack中查找包含指定模型的pack
     *
     * @param model 要查找的模型
     * @return 包含该模型的pack，如果未找到则返回null
     */
    private CustomModelPack<E> findPackForModel(E model) {
        for (CustomModelPack<E> pack : modelPackList) {
            if (pack.getModelList().contains(model)) {
                return pack;
            }
        }
        return null;
    }

    /**
     * 判断当前列表是否可以滚动
     */
    private boolean canScrollCurrentList() {
        if (isSearchMode) {
            List<E> displayList = getDisplayModelList();
            int modelSize = displayList.size() - 11 * getRowIndex();
            return modelSize > 5 * 11;  // 超过55个（5行x11列）才能滚动
        } else {
            return guiNumber.canScroll(getPackIndex(), getRowIndex());
        }
    }

    /**
     * 获取当前滚动条位置（0.0-1.0）
     */
    private float getCurrentScrollPosition() {
        if (isSearchMode) {
            List<E> displayList = getDisplayModelList();
            if (displayList.isEmpty()) {
                return 0;
            }
            int totalRows = (displayList.size() - 1) / 11;
            int maxScroll = Math.max(totalRows - 4, 0);
            if (maxScroll == 0) {
                return 0;
            }
            return Mth.clamp((float) (getRowIndex() * (1.0 / maxScroll)), 0, 1);
        } else {
            return guiNumber.getCurrentScroll(getPackIndex(), getRowIndex());
        }
    }

    /**
     * 判断鼠标坐标是否在滚动条区域内
     */
    private boolean isOverScrollbar(double mouseX, double mouseY) {
        int middleX = gridCenterX();
        int middleY = gridCenterY();
        // 滚动条 X：middleX - 256/2 + 254，宽度 12
        int scrollBarX = middleX - 256 / 2 + 254;
        // 滚动条 Y：middleY - 61 到 middleY + 66
        int scrollBarTop = middleY - 61;
        int scrollBarBottom = middleY + 66;
        return mouseX >= scrollBarX && mouseX <= scrollBarX + 12
                && mouseY >= scrollBarTop && mouseY < scrollBarBottom;
    }

    protected void onClickCloseButton() {
        this.onClose();
    }
}
