![夕阳下的酒狐女仆](fabric-port/src/main/resources/logo.png)

# 车万女仆：洌泉

[![正式版 1.8.0](docs/images/badges/release.svg)](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/latest) [![Minecraft 26.2](docs/images/badges/minecraft.svg)](#安装与升级) [![Fabric Loader 0.19.3 及以上](docs/images/badges/fabric.svg)](https://fabricmc.net/use/installer/) [![Java 25 及以上](docs/images/badges/java.svg)](docs/installation.md) [![代码许可 MIT](docs/images/badges/code.svg)](fabric-port/LICENSE-MIT) [![资源许可 CC BY-NC-SA 4.0](docs/images/badges/assets.svg)](fabric-port/LICENSE-CC)

**用一个蛋糕，邀请一位女仆住进你的世界。** 出门时，她能带上御币陪你打怪。回到家，给她几粒种子和一片耕地，她就能播种、收获、补种。装上森罗物语后，你还能给她安排菜单。等汤煮开的工夫，她可以先把另一道菜炒好。

[下载通用包](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/latest) · [安装](#安装与升级) · [召唤女仆](#第一位女仆) · [工作](#安排工作) · [联动](#模组联动) · [服主指南](#服主指南) · [版本记录](CHANGELOG.md) · [服务器推荐](#服务器推荐)

| [沃土种菇](docs/work.md#农务与取材) | [龙头接水](docs/cooking.md#收集液体) | [果盆榨汁](docs/cooking.md#酒馆果盆和酿酒) |
| :---: | :---: | :---: |
| ![女仆在农夫乐事的沃土上照料两种蘑菇](docs/images/farm.jpg) | ![女仆拿着桶在酒馆龙头旁接水](docs/images/tap.jpg) | ![女仆跳起踩压果盆里的水果](docs/images/tavern.jpg) |

## 安装与升级

[正式版 1.8.0](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/tag/v1.8.0%2Bmc26.2) 修复了雪原跟随和雪球自撞，新增存量经验修补、工作与游戏奖励。升级时请**保留 Clumps 本体，移除旧独立补丁 `liequan_maid_clumps` 1.0.x**。详见[升级说明](docs/installation.md#从洌泉-1712-升级到-180)和[版本记录](CHANGELOG.md)。

需要 **Minecraft Java 版 26.2** 和 **Java 25**。支持简体中文、繁体中文、日语和英语。单人游戏只装在自己的实例里。多人游戏请服主和每位玩家都按以下步骤安装。

1. 安装 [Fabric Loader](https://fabricmc.net/use/installer/) 0.19.3 或更新的兼容版本。
2. 在 `mods/` 放入适用于 26.2 的 [Fabric API](https://modrinth.com/mod/fabric-api) 0.154.0 及以上，以及 [Forge Config API Port](https://modrinth.com/mod/forge-config-api-port) **Fabric 版** 26.2.1 及以上。
3. 下载 [TouhouLittleMaid-liequan](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/latest)，将同一份 JAR 放进各自的 `mods/`。每端只留一份，中文前缀版和原名版选其一。

> **已有女仆存档？** 换包前先退出游戏或保存停服，备份世界、配置和模型。原项目 Fabric 1.0.24 的服主请先读[旧服迁移指南](docs/legacy-migration.md)，在副本上移走旧包再装洌泉。旧女仆和墓碑随区块加载迁移，背包和箱内的载体在同步或开箱时处理，无需先扫描全图。旧配置和密钥请按[迁移表](docs/installation.md#配置迁移表)单独核对。

## 第一位女仆

1. **搭祭坛。** 先备好 2 颗钻石，用其中 1 颗、2 张纸和 2 根木棍合成御币。按[工作台配方和祭坛摆法图](docs/altar.md)摆好鸟居和六根供柱，用御币右键下方横梁正中的任一格。
2. **召唤蛋糕盒。** 手持首次建成祭坛奖励的 P 点物品，右键丢出，靠近吸收。攒够 **0.5 P** 后，在六根柱子上各放一件祭品。放入另 1 颗钻石和金锭、铁锭、青金石、红石粉、煤炭各一份，顺序不限。
3. **邀请她加入。** 对蛋糕盒右键三次，手持蛋糕右键女仆。首次召唤的进度会送你一个蛋糕。驯服后空手右键她，就能打开背包、切换工作、安排日程。

## 安排工作

想让女仆陪你出门，关闭 Home 模式并解除待命。想让她留在农场，在田边开启 Home 模式。她只在工作日程里干活，安排好任务后记得关掉背包。

- **[照看农场](docs/work.md#农务与取材)**　选「农场」，把种子交给她。装了森罗物语，还可以给她一把镰刀成片收割。
- **[取料和存放成品](docs/work.md#库存星盘与背包存取)**　给她戴上库存星盘，把潜影盒或收纳袋放进她的背包。她能从中取材料，也能把产物放回去。
- **[做饭、泡茶和酿酒](docs/cooking.md)**　选「烹饪」，在「菜谱与厨帽」看还缺什么。不戴帽子会自动选菜，戴上红魔馆的厨帽就能指定菜谱和厨具。
- **[补充液体](docs/cooking.md#储罐自动存取)**　给她储罐背包、伊吹瓢和空铁桶，打开「储罐自动存取」。做饭缺水时，她会拿桶从罐里接。
- **[一起战斗](docs/admin.md#女仆御币)**　把御币放在女仆主手，选择「弹幕攻击」。玩家自己也能右键发射，准星下方和物品图标会显示冷却。
- **[积攒好感和修补装备](docs/admin.md#存量经验修补和活动奖励)**　从 1.8.0 起，女仆收割、翻炒、落子或击球时有机会增加好感度，在身边掉出 P 点。每位女仆两次判定默认至少间隔 60 秒，停手等待时不会触发。默认每 20 秒，她还会从双手、护甲和饰品中随机挑一件带经验修补的受损装备，花自己的经验修补 2～4 点耐久。

**找不到女仆了？** [归影铃](docs/altar.md#归影铃)可以把有完整档案的自家女仆召回成手里的照片，即使她所在的区块还没加载。制铃和使用各需一次满额 P 点。正常死亡后，也可以从墓碑取回胶片，在[神龛或祭坛复活](docs/altar.md#召唤与复活)。

## 模组联动

方庭球韵和 OpenYSM Showcase 都是可选模组。它们的女仆联动已从上游 Touhou Little Maid 切换到 **车万女仆：洌泉**（`touhoulittlemaid-liequan`）。上游女仆包不能代替洌泉，也不能与洌泉同时安装。

### 和女仆打球、下棋

[方庭球韵：洌泉](https://github.com/csforganization/rhythm-of-the-racket-liequan)（`ballsports-liequan`）的客户端和专服使用[同一份球韵 JAR](https://github.com/csforganization/rhythm-of-the-racket-liequan/releases/latest)。请移走旧 ID 为 `ballsports` 的球韵包，避免重复安装。

打乒乓球或羽毛球时，先让女仆拿上对应的球拍，选择「方庭球韵」任务，在同名选项卡里调难度，再到记分牌旁绑定。想下棋或打牌，把女仆带到桌边，在对应的棋盘或牌桌安排座位。

游戏奖励需要双方都支持。女仆 1.8.0 已与方庭球韵 1.1.0-beta.3 和 beta.4 联测，发球、击球和落子与本体工作、游戏共用奖励间隔。旧版联动和象棋超时的区别见[升级说明](docs/installation.md#从洌泉-1712-升级到-180)。

**找不到羽毛球选项？** 新年乐事的羽球拍用「游戏」任务，方庭球韵的羽毛球拍用「方庭球韵」任务。

### 给女仆换模型

[OpenYSM Showcase](https://github.com/csforganization/openysm_showcase) 提供女仆模型、材质和动作。装好[通用客户端](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-client-1.2.6)后，在女仆面板「声音包」左侧打开「OpenYSM 女仆外观」。选「仅本地」就能自己看。

想让朋友也看到，服主需要安装[对应平台的 Showcase 专服包](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.6)，朋友也要装 Showcase 客户端。选择「公开」并按提示确认。请勿混装原版 Yes Steve Model。

三者一起使用时，洌泉女仆负责工作和存档，方庭球韵负责比赛与运动姿势，Showcase 负责显示模型。只想在牌桌上看到玩家的模型手，安装方庭球韵和 Showcase 就够了。

### 查配方和搜物品

在客户端安装 JEI 查祭坛配方，或用 [Just Enough Characters](docs/installation.md#拼音搜索) 输入全拼、首字母搜索。厨房和种植支持哪些附属，请看[厨具清单](docs/cooking.md#支持的厨具和联动)和[作物标签](docs/work.md#新增作物饮品与食材)。

## 服主指南

OP 输入 `/tlm admin`，装有 Cloth Config 时也可在女仆背包右侧打开「全局设置」→「洌泉管理 · OP 设置」。在「玩法设置」调整[存量修补、工作和游戏奖励](docs/admin.md#存量经验修补和活动奖励)，在「全局规则」调整工作范围、女仆数量上限等。普通玩家可修改本机的声音、气泡和渲染偏好。

- [御币、附魔和女仆管理](docs/admin.md) · [YSM 外观撤回与复活](docs/admin.md#ysm-外观管理)
- [满 P 祭坛配方](docs/altar.md#满-p-祭坛配方) · [全服 P 点上限](docs/altar.md#调整全服上限) · [工作频率和服务器开销](docs/admin.md#服务器上的计算频率)
- [安装与配置](docs/installation.md) · [旧服迁移与回滚](docs/legacy-migration.md) · [构建与隔离验证](docs/development.md) · [反馈问题](https://github.com/csforganization/TouhouLittleMaid-liequan/issues)

## 上游项目与许可

《车万女仆：洌泉》在 [TartaricAcid 的 Touhou Little Maid](https://github.com/TartaricAcid/TouhouLittleMaid)（[Forge 1.20](https://github.com/TartaricAcid/TouhouLittleMaid/commit/8a3ac5e9eacf0c6d63adf8832949f3ce81484fe6)）和 [TouhouLittleMaid-Tsumugi](https://github.com/gege-tlph/TouhouLittleMaid-Tsumugi)（[Fabric 26.2](https://github.com/gege-tlph/TouhouLittleMaid-Tsumugi/commit/2bfb864b9130c1825392407169a9e3ef3e87e134)）基础上独立维护，扩展了女仆工作、背包自动化、旧服迁移和多人管理。为保留原存档和资源，方块、物品和模型 ID 继续使用 `touhou_little_maid` 命名空间。

感谢 TartaricAcid、Sh1roCu 和各上游项目的贡献者。[代码许可 MIT](fabric-port/LICENSE-MIT) · [资源许可 CC BY-NC-SA 4.0](fabric-port/LICENSE-CC) · [第三方声明](fabric-port/src/main/resources/licenses/)

## 服务器推荐

### 洌泉 MC 生存服务器｜来方块世界，建一处自己的家

想在熟悉的方块世界里开垦一片天地、搭起自己的家园，再和伙伴们一起探索与生活？欢迎来「洌泉」开启你的生存日常：从第一份物资、第一间小屋开始，把喜欢的风景一点点变成自己的世界。

**种田建造 · 结伴探索 · 书写你的生存故事**

➡️ **[访问洌泉服务器官网](https://洌泉.cn/)**，了解服务器详情与加入方式。

[![洌泉 MC 生存服务器宣传海报](docs/images/liequan-server-poster.jpg)](https://洌泉.cn/)
