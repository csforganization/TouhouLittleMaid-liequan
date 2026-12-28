# 车万女仆：洌泉

**TouhouLittleMaid-liequan** · [下载最新版本](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/latest) · [版本记录](CHANGELOG.md)

洌泉独立维护的 Minecraft 26.2 Fabric 女仆模组。客户端和专服安装同一份 JAR。支持简体中文、繁体中文、日文和英文。联动范围限洌泉已有模组。

## 安装与升级

> **原项目 Fabric 1.0.24+mc26.2 专服默认按需迁移。** 先停服做完整冷备，在副本中替换原女仆包，按正常方式启动。旧女仆、墓碑和掉落物随实体加载处理，物品在背包同步、开箱等时机转换。默认不会遍历地图或离线玩家。需要提前盘点全部已保存区块和载体时，可选用同一 JAR 的全量预检。详见[旧服迁移指南](docs/legacy-migration.md)。

构建基线使用 Java 25、Fabric Loader 0.20.1、Fabric API 0.161.2+26.2 和 Forge Config API Port（Fabric）26.2.1。成品只声明 Fabric Loader `>=0.19.3`、Fabric API `>=0.154.0` 和 Forge Config API Port `>=26.2.1`，不会把联动模组版本锁死到单个补丁版本。需要游戏内配置界面时可加装 Mod Menu 与 Cloth Config。

1. 停服并退出客户端，备份世界、配置与外部模型包。先在世界副本上验证。
2. 从每一端移走旧女仆 JAR，把[发布页](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/latest)的通用 JAR 放进各自的 `mods/`。自行构建时，成品在 `fabric-port/build/libs/`。带 `[车万女仆：洌泉]` 前缀的文件和原名文件只留一份。两端的 SHA-256 必须一致，校验值见[版本记录](CHANGELOG.md)。
3. 首次启动生成独立配置。旧文件和密钥不会被自动导入。需要沿用旧设置时，在停服或退出游戏后按下表选择性迁移，保留原件。

| 原位置 | 新位置 |
| --- | --- |
| `config/touhou_little_maid-common.toml` | `config/touhoulittlemaid-liequan-common.toml` |
| `config/touhou_little_maid-server.toml` | `config/touhoulittlemaid-liequan-server.toml` |
| `config/touhou_little_maid/sites/` | `config/touhoulittlemaid-liequan/sites/` |
| `config/touhou_little_maid/settings/` | `config/touhoulittlemaid-liequan/settings/` |
| `config/touhou_little_maid/skills/` | `config/touhoulittlemaid-liequan/skills/` |
| 游戏目录下的 `tlm_custom_pack/` | `config/touhoulittlemaid-liequan/packs/` |

多人游戏的 LLM 使用游戏服务端的 `sites/llm.json`，密钥留在服务端。外部模型、声音和人设按使用端部署。下载缓存位于 `config/touhoulittlemaid-liequan/downloads/`，可重新生成。

客户端和单人世界会解压完整的内置模型包。专服只更新内置包各命名空间下的 `maid_model.json` 和 `settings/*.yml`，内容一致时跳过写入。升级时保留旧版已解压的其他文件。自定义模型请放在独立的模型包中，角色预设可放在 `config/touhoulittlemaid-liequan/settings/`，同名时本地预设优先。

从 1.7.10 起，史莱姆、岩浆怪、经验球、不死图腾和附魔之瓶使用原版或玩家所选资源包的外观。四个替换选项及「原版设置」分类已删除。升级洌泉时，Forge Config API Port 会移除通用配置中过时的 `[vanilla]` 段，首次启动可能会提示校正配置。无需删除整个配置文件。模组自己的 P 点和史莱姆椅子仍可正常使用。

Fabric 模组 ID 为 `touhoulittlemaid-liequan`。旧 ID `touhou_little_maid` 的模组与本版互斥。声明了旧模组依赖的扩展需要单独适配。方块、物品、实体、附加数据、资源、数据包和网络仍使用 `touhou_little_maid` 命名空间，原有召唤指令和模型 ID 保持有效。旧 Forge 世界或其他来源的世界需要另行验证。

从原项目首次迁入时，无法安全转换的旧载体不消耗，受损女仆和墓碑保留原数据等待恢复依赖。已迁入洌泉的普通背包在后续读档时会按槽位清洗无法再解析的模组物品、损坏的组件和嵌套容器内容。主背包、饰品栏、任务栏、隐藏栏、熔炉背包、储罐背包、工作台模板和正在使用的物品都走同一套恢复逻辑。删除联动模组后，失效槽位置空，其他有效物品保留原槽号，世界可以继续保存和重启。正在烹饪的原料失效时会放弃对应工单，旧厨帽仍可打开并重新选菜。该保护会丢弃无法安全恢复的物品和流体，不能恢复已被删除模组定义的内容。

洌泉联动按运行时能力和公开接口探测。联动模组的次版本、补丁版本和可选模组缺失时，相关工作会停用或降级，不把整合包中的单个联动版本写成硬依赖。镰刀已分别用森罗物语 1.6.0.1 和 1.7.0.4 验证。下列配方和功能以实际安装的联动与数据包为准。

## 拼音搜索

客户端装有并启用 **Just Enough Characters（通用拼音搜索，JECh）** 时，厨帽、归影铃、OP 设置、女仆管理、模型和资源包列表可用全拼或首字母搜索。例如在厨帽搜索框输入 `mianbao` 或 `mb` 查找面包。未启用 JECh 或其搜索接口不可用时，仍可输入原文或 ID。专服无需安装 JECh。

女仆管理里的名字搜索由客户端匹配。首次打开按需要接收去重后的名字，输入时分帧查找，停顿后再提交筛选。专服复核权限与当前名录，按页返回结果。名字和主人相同的女仆仍可用 UUID 区分。

## 满 P 祭坛配方

OP 打开 `/tlm admin` →「玩法设置」→「全服 P 点上限」，可设置 0.01–1000 P，默认 5 P，支持小数。配置键为 `PlayerPowerLimit`。保存后对在线玩家生效，离线玩家下次加入时按当时的上限处理。**调高不补发，调低会扣除超额余额，再调高也不会退回。** 未安装 Cloth Config 时，在原版对话框内调整数值后点击「确认操作」才保存。OP 面板只提供全服设置。`/tlm power` 仍然用于查询和调整余额。

调低上限前请检查固定费用。若费用超过上限，相应的配方或御币射击将无法付款，自动补给也不会消耗背包里的 P 点物品。存档沿用原有的浮点数，御币按百万分之一 P 试算。设置极小的正费用时，实际扣减至少为当前余额可表示的最小变化量。

以下六种配方每次产出一件，六根柱子上各放一件材料，顺序不限。**最后放料的玩家要集满 P 点，制作成功后扣除其上限的 100%**。默认上限为 5 P。上限为 8 P 时必须集满 8 P，上限为 2.5 P 时集满 2.5 P 即可。余额不足时不会扣除 P 点或清空祭坛。使用归影铃召回时还要再集满一次。

| 产物 | 六柱材料 |
| --- | --- |
| 伊吹瓢 | 海洋之心、鹦鹉螺壳、海绵、南瓜、炼药锅、漏斗 |
| 迷你八卦炉 | 下界合金锭、烈焰棒、火焰弹、高炉、哭泣的黑曜石、红石比较器 |
| 爱丽丝的人偶 | 不死图腾、盔甲架、线、红色羊毛、侦测器、合成器 |
| 库存星盘 | 追溯指针、潜影壳、末影之眼、磁石、紫水晶块、漏斗 |
| 红魔馆的厨帽 | 白色羊毛、森罗锅铲、附魔金苹果、下界合金块、下界之星、沉重核心 |
| 归影铃 | 钟、追溯指针、回响碎片、末影之眼、恶魂之泪、下界之星 |

厨帽配方需要《森罗物语：厨房》（`kaleidoscope_cookery`），锅铲的 ID 为 `kaleidoscope_cookery:kitchen_shovel`。库存星盘只用潜影壳，不再把玩家的潜影盒或收纳袋当成祭品。

数据包可以在祭坛配方中写 `"power": "max"`。JEI 显示 100%，服务端在制作时读取操作者的实际上限。数字写法仍表示固定费用，包括 `"power": 5`。联动模组可在服务端调用 `PowerAttachment.setMaximum(player, limit)` 设置单个玩家的上限，调用 `PowerAttachment.maximum(player)` 读取。联动指定的上限优先，传入当前全服上限会移除覆盖，之后跟随全服值。

## 归影铃

**归影铃**（`touhou_little_maid:recall_bell`）可从任意维度召回一名自己的女仆。与原有的仆人铃不同，归影铃无需事先绑定，成功后会变成女仆照片。

1. 按上表在激活的祭坛制作一枚归影铃。铃不可堆叠。制作后需要重新集满 P 点才能召回。
2. 主手或副手持铃，朝空处右键。列表只显示自己的女仆，可以按名字或 UUID 搜索。选中女仆后核对模型、状态与物品，选择「召回为照片」，再点「确认召回」。
3. 确认页会跟随本人的 P 点和上限变化。未满时会显示当前余额和上限，确认按钮置灰。补满后可直接确认，服务端在提交时再次核对。召回成功会扣除上限的 100%，铃在原手变成照片。无需背包空格，另一只手的物品不变。查看、取消、换手、P 点不足、目标换主人或档案无法读取时都不会扣铃或扣费。OP 通过女仆管理召回仍然免费。

归影铃沿用仆人铃的铜金色，青玉铃舌藏在铃口内。短红绳和铃舌会轻摆，铃沿偶尔掠过一道亮光。

召回成功时，青金色星光从脚边绕起，肩侧的铃随铃声化成照片。特效跟随玩家约 1.35 秒，按 F1 隐藏界面后仍然可见。第一人称会避开准星，切到第三人称能看到完整效果。24 格内能看到并正在跟踪使用者的玩家也能看到特效。每人可独立减少粒子，设为「最少」或把「屏幕效果」调至 0 可关闭画面特效，仍保留铃声。

使用者通过召回成功回执触发特效。服务器只给符合条件的旁观者各发送一次玩家实体编号和粒子类型，不附带女仆档案或照片，也不逐刻同步位置。

归影铃与 OP 召回共用世界档案。区块未加载、女仆已被收容或载体放在容器中都可召回。服务器不会加载远处区块或扫描容器。原实体和旧载体失效，旧物品可能仍留在箱子里，无法再放出同一名女仆。已死亡女仆只取回胶片里的数据，墓碑物品及已掉落的经验不会复制。

只有旧索引、没有完整档案时，请先让原女仆正常加载，或让 OP 手持旧照片、胶片或魂符，在女仆管理里登记。已完全删除的女仆不会出现在归影铃列表中。

## 库存星盘与背包存取

把「库存星盘」装进女仆的启用饰品槽，再把潜影盒或收纳袋放进可用背包。工作时女仆可以直接从盒袋里取材料、把产物放回去。普通背包装满也可以工作，前提是扣掉原料后仍有位置放成品、空桶和餐具。数量不够或放不下时，成套交换会撤回，等待补货或腾出空间。

- 支持耕种、烹饪、装桶、采蜜、挤奶、畜牧、剪毛、钓鱼、照明、喂食、武器与箭矢补给、羽球和背包自动化。经常使用的工具可能留在手上。星盘不会自动取代已拿着的工具。
- 同名物品的耐久、自定义名称、饮品等组件不同，不能拼成一叠。只读取第一层，跳过未开封的战利品容器、嵌套盒袋、女仆载体和禁止存入的物品。普通库存整理只补已有同类的盒袋，工作产物可以使用新槽。
- 盒内取放只重建有改动的物品，保留其他格子的位置和自定义组件。收纳袋扣料后保持剩余物品的顺序。背包取空的槽位会释放对原物品及其容器内容的引用。
- 查看背包时暂停实际调货，菜谱仍可预览库存。关闭界面、切回工作日程后恢复。摘下或禁用星盘后，盒袋内的物品不参与调货。
- 安装 Quick Shulker 时，支持在女仆背包里拿起物品后右键潜影盒。装不下的部分留在鼠标上。未安装时沿用原版操作。此修复不能找回旧版本已经丢失的物品。

## 农场和日常工作

### 手持工具和动作间隔

女仆播种、加料、用厨具、装桶、采蜜、喂食和插火把时，会在交互期间拿取实际物品。开龙头和徒手采摘时会腾出手。借用的工具会尝试放回原位，物品消耗、容器返还和耐久照常结算。常驻的鱼竿、镰刀等仍可留在手中。用背包或库存星盘里的物品工作，不需要玩家提前清空两只手。

- **收集液体**时，女仆会从手上、背包或库存星盘的盒袋里取出一只空桶，装备到主手，对准液面或炼药锅 7–11 刻。挥手装满后，她会拿着成品桶 8–12 刻，收好再等 5–8 刻才开始下一轮。按每秒 20 刻计算，站在水边连续取液的两次挥手相隔约 1–1.55 秒。
- 持桶期间，原主手物品在女仆工作栏中随存档保存，伊吹瓢不会抢走手上的桶。出手前会重新检查水源、过滤、距离、视线和容量。打开背包、切换工作或读档时会收好手中实际剩下的桶，不会再次取水。若临时被其他物品占满，腾出位置后再归还暂存物。
- **播种、插火把、喂食、挤奶、剪羊毛、采蜜、灭火和摆点心**时，从库存拿出的物品会先放到主手，通常准备 4～7 刻再用。背包里的主手槽和模型显示的是同一件实物。玩家中途拿走物品、切换任务或目标离开时，女仆会取消这一次操作。已装备在主副手的工具可直接用原手挥动。
- 烹饪、取液和这些准备动作都使用原版装备同步。开龙头时女仆会腾出主手，等水时不会为捡掉落物跑开。其他只需临时演示的动作仍可能在 48 格内短暂显示物品类型，不会改变装备。
- 烹饪、收集液体、挤奶和喂食时，女仆会提起手中的桶。在原生和兼容的外部模型上，侧面也能看见手中的扁平食材和种子。已竖握的工具和立体物品沿用自己的持握姿势。
- **烹饪**时，女仆会提前从背包或星盘取出实物，转身对准厨具再动手。下料拿食材，切菜拿刀，翻炒拿锅铲。持物期间打开背包，主手槽里就是当前物品，可以取走或更换。关闭后女仆重新核对库存。原装备暂存在工作栏，收手时会尝试归位，背包被塞满时会先保留实物。
- 收割后需要补种时，女仆会等 6–10 刻再检查土壤和种子。玩家已经种上作物或移走种子时，她不会用旧的作物信息覆盖现场。可可豆每次种一面，女仆会走到能看到那一面的位置。镰刀一次挥动的范围采收仍遵守原工具规则。
- 播种后暂停 5–9 刻，插火把后暂停 6–10 刻。要等水流、寻找下一块地、走到工作点或等工具冷却时，实际间隔可能更长。畜牧、采蜜、钓鱼也各有自己的节奏。烹饪可在 OP 面板单独调整。
- 剪羊毛、剪蜜脾、灭火都可借用背包中的工具，装备库存星盘后还能从盒袋借用。主手空闲时星盘可把常用工具留在主手。采蜜时主手剪刀优先，否则优先用玻璃瓶。蜜脾或蜂蜜瓶放不下时会等待。钓鱼需要一直拿着竿，咬钩时只选一次收竿时机。
- 铲雪会找铲子，收瓜和可可会找斧头，割草可用剪刀。主副手都能用，也能借用背包或星盘里的工具。没有铲子仍可清雪，但没有雪球。精准采集、时运和掉落由实际工具和当前战利品表决定，工具刚好损坏的那一次也会结算。徒手收甘蔗时留下最下方的一节。
- 挤奶、喂动物、剪羊毛和采蜜时，走到目标旁会短暂停顿。还有活干时，女仆会接着做，找不到目标才恢复闲逛。靠墙的牲畜、蜂箱、火把位置和可食用方块都要能看见才会操作。
- 床、娱乐设施、棋盘和野餐垫也要走到能看见的位置才能使用。入座前会检查实际坐下的位置，野餐垫有一角被挡住时会试其他空位。
- 农务期间，普通工作餐会保留本职种子、西瓜片和森罗果园的哈密瓜片。额外要保留的农产品可写入下方的物品标签。紧急回血仍单独判断。
- 战斗、接羽球沿用各自的判定时机。背包内部的自动化装置也保留自己的周期。

### 农务与取材

- 选择「农场」，把森罗物语的镰刀放进女仆的主手、副手或随身背包。女仆会自动取刀。主手握锄头会保留原来的单株破坏模式，想同时带锄头和镰刀时把镰刀放到副手。
- 普通镰刀以目标为中心收割 5×5 内可收获的成熟作物。清扫附魔、耐久和掉落按森罗的工具逻辑处理，女仆每次使用后冷却 10 刻。保留幼苗、花和范围外的庄稼，水稻保水。番茄和含水茶树用手采摘。缺少镰刀或相应逐格交互接口时沿用常规采收。
- 「农场」能从星盘取种播种，收获后优先补种原作物。女仆会找看得见作物、够得着的干燥站位。支持火锅附属农作物、末地薄荷和梦莓、果园的果树与灌木、菠萝、哈密瓜、茶树、辣椒和葡萄架。不同作物仍要准备各自的土壤、支架或水源。酒馆成熟葡萄用原版剪刀剪取，剪刀可放在主手、副手、背包或星盘盒袋中。
- 种蘑菇时选择「农场」，在工作范围内铺农夫乐事的**沃土**，保留未锄过的方块。红色蘑菇、棕色蘑菇及两种菌落可以直接放进女仆背包，也能由库存星盘从潜影盒或收纳袋取出。上方留一格空气，侧面留出能走到、看得见的位置。种下蘑菇后，沃土会随随机刻将它转为菌落。配备剪刀或农夫乐事的刀，女仆会等菌落成熟再采收并保留菌落。
- 默认只在农夫乐事的菌落生长基底（`#farmersdelight:grows_mushroom_colonies`）上种蘑菇。普通泥土、菌丝、灰化土和翻锄后的沃土耕地默认不作菇田。给其他方块添加该标签时，植株仍须能存活，能否长成菌落取决于该方块自身的生长行为。
- 采收哈密瓜时会检查连接的瓜茎，防止误拆装饰。原有的甘蔗、可可、瓜类等独立工作仍可单独指定。
- 「收集液体」需要空铁桶。跟随时围绕主人找液源，Home 时在工作区内找。过滤项填**水桶**或**熔岩桶**。优先使用能接液的酒馆龙头，也能舀满水炼药锅、熔岩炼药锅，或从能走到的干岸取液。无法安全靠近时会等待。
- 采蜜时女仆会把蜂蜜瓶留作产物，普通工作餐另选食物。挤奶和装蜂蜜时，手里最后一只空桶或玻璃瓶能原位换成成品。手里还剩多个空容器时，需要有地方放成品。
- 「钓鱼」时给女仆一根鱼竿，或由星盘在空手时取竿。女仆优先找允许乘坐的空椅子，也会寻找可见的空船和竹筏。如果 Home 设在池塘中间且能抛到，会优先选这里。坐得较远时改在座位附近找可见的水面。
- 「喂食」和自用餐食支持整合包里的茶和酒，按饮品自身规则施加效果并返还杯、瓶等容器。女仆给主人喂牛奶或蜂蜜时每次只取一份，回收的空桶或玻璃瓶会优先存入女仆的可用库存。
- 「游戏」中让女仆主手拿新年乐事羽球拍。主人或同一主人的另一名女仆也拿拍，双方相距 20 格以内、高差不超过 3 格且互相可见时即可开局。推荐站距约 7 格，女仆有球时会主动发球。
- 对局中女仆按落点附近的地面高度移动，能在坡地、半砖和玻璃上接球。向上坡回球时会提前挥拍，减少球落在坡边的情况。她可以跨出 Home 工作区，原来的 Home 坐标和工作半径保持不变。球落在边沿时会寻找能站稳、够得到球的邻格。
- 在 OP 的「对局设置」里可切换「羽球公平对战」。新配置默认开启，旧配置保留已保存的开关。开启后只在羽球对战中限制女仆自主移动的水平速度，上限为普通玩家平地疾跑的速度，约 5.61 格/秒。跳跃高度和原有移速属性保持不变。独自持拍、捡主人扔来的球、做其他工作和日常跟随均不限速，离场或切换工作即解除限制。配置字段为 `[Games]` 下的 `HANETSUKI_FairMode`。
- 普通步行跟随采用原项目 Fabric 1.0.24 默认平滑跟随的寻路倍率 0.6。洌泉保留自己的跟随距离。默认跟随半径为 8 格，空闲时相距约 6 格开始走，达到 10 格尝试传送。没有安全落点时仍会步行追上。日常拾取、工作寻路和乘车各自使用原有倍率。
- 先接空中的来球，再捡输掉的球。主人发球后换手，女仆仍会尝试接完这一球。判负后输家优先捡球 8 秒。女仆也会捡起 8 格内主人丢给她的羽球和对局中的无主散球。背包已满或球被挡住时，她仍会接下一球。
- 主人收拍、双方拉开超过 24 格或视线持续受阻超过 1 秒，对局结束后恢复正常跟随或返家。离场后仍持拍的主人可以重新发球，也可以收拍后再拿出。女仆收拍或换工作会立即停止打球。
- 整批掉落物都没有可行路径时，女仆会错开重试时间。女仆和物品都留在原地时，铺桥或开门后最长约 10 刻（正常速度下 0.5 秒）重新寻路。掉落物移格会提前重查，羽球另有独立的接捡逻辑。
- 装上伊吹瓢、迷你八卦炉或爱丽丝的人偶后，从对应背包上方的小图标进入自动化设置。

### 新增作物、饮品与食材

安装或移除注册新物品、方块的模组时，先备份存档，按模组要求在客户端和服务端同步更新并重启。`/reload` 适用于数据包配方和标签。通常带有食物和食用组件的餐食、使用标准作物类的种子会自动被识别。女仆仍需满足实际土壤、成熟度、进食安全和工具要求。

可以直接复制[工作标签示例](fabric-port/examples/maid-work-tags)整个文件夹到世界的 `datapacks/` 下。把需要的 `example_mod:…` 改成真实 ID，保留 `"replace": false`，然后执行 `/reload`。用 `/datapack list enabled` 检查是否启用。

数据包可在 `data/touhou_little_maid/tags/` 下补充下列文件。把 `modid:item_name` 换成实际的注册名。可选模组的条目使用 `{"id":"modid:item_name","required":false}`，以免卸载时标签加载失败。

| 文件 | 作用 |
| --- | --- |
| `item/maid_plantable_seeds.json` | 让农场尝试种植额外的方块物品，仍需在该处能够生长。 |
| `item/maid_farm_products.json` | 农务期间保留指定物品，普通工作餐会跳过。可放入联动水果等新产物。 |
| `block/maid_hand_pick_crops.json` | 成熟后尝试右键采摘，适用于能识别成熟状态的作物。交互失败不会改用破坏方块。 |
| `block/maid_farm_excluded.json` | 从农场排除方块。与采摘规则冲突时优先排除。 |
| `item/maid_drinks.json` | 指定额外饮品，物品需要有效的饮用动作和消耗时间。 |
| `item/maid_cooking_ingredients.json` | 让受支持的配方识别非食品类中间产物，不会让女仆直接吃它。 |

例如把另一模组的茶叶放进 `item/maid_cooking_ingredients.json`，可保留其他数据包的内容。

```json
{
  "replace": false,
  "values": [
    { "id": "modid:tea_leaves", "required": false }
  ]
}
```

使用自定义机器、特殊土壤交互或非标准成熟判定的模组可能还需要代码适配。卸载后无法解析的物品会跳过损坏部分。重新安装模组无法恢复已被清掉的物品，请保留备份。

## 厨帽和烹饪

1. 切换到「烹饪」，把食材、所需工具、油或汤底和餐具放进女仆背包。没有厨帽时会根据库存和附近空闲厨具自动选菜。库存星盘可从潜影盒和收纳袋补料。
2. 手持「红魔馆的厨帽」潜行右键打开菜谱，对照玩家背包。女仆工作页的「菜谱与厨帽」对照女仆可用库存，可以切换已佩戴的帽子。没有帽子也能查阅。
3. 点上方厨具图标筛选，用菜名、原料、模组或配方 ID 搜索。左边选择成品，右边查看用量、工具和容器。滚动左栏翻页，滚动右栏查看余下材料。点带角标的原料或对应文字可追查来源，右键或点返回逐层回退。「只看齐料」按直接材料筛选，热源、天气、动力和可达性还需在现场满足。用刷新按钮更新库存和工作状态。
4. 点「绑定此配方」指定菜，手持厨帽直接右键同类厨具可绑定位置。可以分别清除选菜和位置。每顶帽子独立安排工作，默认最多 3 顶，超过上限会罢工。备料会检查后续食材和容器，最多向前查 4 层、模拟 10 步。翻炒时优先照顾快要到时间的锅，等待时能穿插做第二份。无帽可以做不同的菜，单帽指定菜只会加做同一道，多帽各按选择加工。绑定位置仍然有效。一把锅铲可以轮流照顾两口锅。摘帽或改菜后优先收尾已经投料的工单。背包满时会等腾出位置再盛饭、倒茶。
5. 例如准备 8 份干茶叶、红石、水桶和 12 个空杯，在工作范围内放置工作台和有热源的茶壶，给厨帽指定滇红茶。女仆会做茶包、加水、泡茶、逐杯分装并放回茶壶。具体用料以当前数据包为准。

在厨帽里也能搜到原料标签中未显示在轮播样品里的成员。搜索命中时显示相应物品，清空搜索后恢复轮播。数据包重载时，已打开的菜谱会重新获取目录。联动 Reliable Recipes 的单条配方移除或还原通知也会触发刷新。等待中的工单会复核配方，原配方失效或产物改变时请重新选择，已投进厨具的原料不会自动退回。

### 借厨具和取油

把刀或锅铲放在森罗厨具架上，保证女仆走得到、够得着。背包或星盘里已经有合用工具时，她会优先用自己的。缺油时也能借一把带油锅铲。

- 放置的油壶可以供油。女仆会取一叠油，留下一份做菜，再把多余的油放回。用搪瓷盆时会拿干净的锅铲蘸油。她只会把自己打开的盖子盖回去。
- 做完会把借来的工具放回原架的原侧。有人占了架位、拆掉架子，或有墙挡路时，工具留在女仆库存。玩家取走的工具不会凭空补回。
- **切换工作时**，已经举到架前、能立即还的工具可以当场归还。还不了的工具或油留在女仆背包，之后不会再跑回去还。若玩家刚把背包装满，实物会暂留手中，等有空位再收好。已下锅的工单仍能在切回烹饪后继续。

### 酒馆果盆和酿酒

**果盆**要放平，四周留出走道，上方留足跳跃空间。准备菜谱所列水果和一只空铁桶。女仆会把水果放进去，走进盆里跳起，落地时由酒馆结算压榨量，攒够一桶再收汁。例如发光浆果每次落地压出 125 mB，8 次接满一桶。中途切换任务，女仆会迈过盆沿离开。切回后按盆里的剩余水果和果汁继续。

**酒桶**使用森罗物语酒馆的三层大桶。按下面的顺序布置即可。

1. 桶顶留空。把酒馆龙头装在正面中层，龙头正下方留一个空格摆瓶，再下面放能支撑瓶子的完整方块。女仆要能靠近桶口和出酒口。
2. 在厨帽中选择酒桶配方，点击品质按钮切换 1～6 级，点「绑定此配方」保存。默认等到 **6 级典藏**。每顶帽子单独保存，老帽子和未指定品质的自动酿酒也默认 6 级。
3. 按配方准备 4 桶对应液体、每格 16 件相同的固体原料和足量空酒瓶。使用[储罐自动存取](#储罐自动存取)时，女仆每次倒完一桶都能再次使用同一只空桶。库存星盘能合并盒袋里可堆叠的同种配料。女仆开盖、投料、封桶，空桶退回库存。
4. 酒馆负责陈酿和品质变化。达到目标后，女仆在龙头下逐瓶放置、开阀、收取。中途提高品质时，已开阀的那一瓶照常收好，余下的等到新目标。瓶位被占、龙头被拆或背包放不下时先等待。
5. 想让女仆趁陈酿做别的菜，可以再戴一顶选好那道菜的厨帽。单顶指定配方时不会自行消耗无关的食材。

厨帽只列出当前整合包中能按上述方式生产的酒。同一组原料有多种完全相同的配方时，以酒桶实际匹配的配方为准。安装新附属并重启、或重载数据包后，菜单会重新读取可用配方。

### 储罐自动存取

给女仆穿上**储罐背包**、佩戴**伊吹瓢**，在背包上方的自动化设置中开启**储罐自动存取**。沿用原来的储罐开关。允许列表留空时接受所有兼容的桶，填写后，自动存入和工作取液都按满桶物品判断。保留数量控制自动存入时要留下多少现成的满桶。手动存取仍可直接用背包的输入格和输出格。

- **准备容器。** 每次取液要有一只普通空铁桶和至少 1,000 mB 对应液体。空桶可以放在背包里，佩戴库存星盘后也能从潜影盒或收纳袋取。自动存取跳过改名或带额外组件的桶。当前模组组合必须能通过 Fabric 流体接口实际装出配方需要的物品。
- **烹饪。** 已经有合适的满桶、锅中已有需要的汤底或龙头能直接给汤锅供水时，不额外取液。缺液时，女仆到厨具前先把空桶拿到主手，准备 5～9 刻，复核装备、液体、库存和厨具后接满，挥手并等待烹饪操作间隔才使用。装桶前取走空桶或拆掉伊吹瓢不会扣液。装满后取走水桶，女仆会等再次凑齐原料。厨帽的「只看齐料」会计算可从罐中接出的桶，查看菜单不会消耗液体。
- **数量。** 酒馆酒桶能边倒边退桶。例如罐里有 4,000 mB 葡萄汁时，给一只空铁桶即可分四次倒完。如果已有一桶合用的葡萄汁，罐中再备 3,000 mB 即可。需要一次在菜单中放齐多个满桶的配方仍要有相应数量的容器。
- **喂食主人。** 没有合适的现成食物或药食，且主人确有可用牛奶清除的有害状态时，女仆会尝试取奶，接满后还会检查主人是否仍在身边并需要治疗。森罗物语的牛奶可用。仅安装基础依赖时，牛奶桶没有可用的流体接口，直接保留为物品。

女仆不会为凑库存预先把罐装空，也不会自动抽取熔岩当燃料。罐内不够一桶或没有匹配的装桶方式时，已有容器、龙头和炼药锅仍可按各自的条件使用。

### 收集液体

1. 把酒馆龙头装在有水的炼药锅侧面，在出水口正下方再放一口炼药锅，旁边留出干燥、能看见龙头和接水锅的站位。
2. 给女仆空铁桶，选择「收集液体」。有库存星盘时，空桶也可放在潜影盒或收纳袋里。到达可以取液的位置才会从盒袋取出一只。要自动入罐，可装储罐背包和伊吹瓢，打开储罐自动化。
3. 女仆会检查背包能否装下满桶，再开阀，等约 30 刻后从下方锅里舀取。水源锅保留原水位。已开启的龙头不会被反复开关。多名收集者和厨师可共用一口接水锅。几处接水点都够不到时，她会改找其他可用来源，之后再检查被挡住的位置。
4. 侧面换成熔岩炼药锅时，下方放空炼药锅。只有酒馆允许龙头提供无限熔岩时才会开阀。没有酒馆时仍能直接舀独立的满水锅或熔岩锅，每次耗尽该锅里的液体。不会舀走侧面装着龙头的供液锅、未满的水锅或细雪。

### 用龙头给厨房供水

装有酒馆附属时，先在炼药锅中装水，把酒馆的龙头（`kaleidoscope_tavern:tap`）装在锅的水平侧面，出水口朝外。**接水容器放在龙头正下方**，与供水锅错开一格。水位 1 到 3 均可供水，开一次约需 30 刻，侧面的供水锅保留原水位。

| 龙头正下方 | 女仆怎么做 | 需要空桶吗 |
| --- | --- | --- |
| 森罗物语汤锅 | 水汤底配方可直接开龙头，放完水再投料。也能用已经装好清水、还没投料的锅 | 不需要 |
| 空炼药锅或水未满的炼药锅 | 开龙头补满，用桶舀水再带到茶壶、汤锅等需要水桶的厨具 | 需要，库存星盘也能从盒袋取桶 |

烹饪时，女仆会先腾手开龙头，舀水前拿出一只空桶，把接好的水带去下一个厨具。伊吹瓢会留出当前工单需要的桶，闲置时照常自动装罐。

玩家也可以空手右键龙头。汤锅要空锅、开盖，不能已有其他汤底或半成品。女仆做饭仍需配方要求的热源、工具、食材和餐具。她会在工作范围内靠近并操作厨具，放水时能转去照看其他工单。厨帽绑定汤锅时，菜谱会按现有清水和龙头更新汤底用料。远处接水和备料不计入「只看齐料」。

如果汤锅在工作范围内，但龙头够不到，女仆仍可用现成的水桶加水。取水时优先找龙头下的接水锅，避开侧面装有龙头的供水锅。没有可用龙头时也能从独立的满水炼药锅取水，**用桶舀水会按原版规则耗尽该锅的水**。只有酒馆与森罗物语都在时才启用龙头直灌汤锅的联动。

可以用一份稻米、一只碗和一个汤锅盖试做米饭。给有热源的空汤锅装好上方的龙头，用厨帽选「米饭」并绑定这口锅。供水正常时，菜谱的「只看齐料」不要求另备水桶。中途断水、换锅或盖上锅盖时会重新检查，接水期间保存重启也会按实际水位和背包内容继续。

### 调整烹饪节奏

OP 进入 `/tlm admin` 的「玩法设置」即可修改。也可以在服务端 `touhoulittlemaid-liequan-server.toml` 中设置以下两项。

| 设置 | 配置键 | 默认 | 范围 |
| --- | --- | ---: | ---: |
| 烹饪动作间隔（刻） | `CookingActionIntervalTicks` | 5 | 5–60 |
| 烹饪随机加时（刻） | `CookingActionRandomTicks` | 5 | 0–60 |

女仆每完成一次操作，就从 0 到上限之间随机抽取一个整数作为加时，多顶帽子共用这段等待时间。默认等待 5–10 刻，在 20 TPS 时为 0.25–0.5 秒。随机加时设为 0 可使用固定间隔。走路、等水和等火候还会增加实际等待时间，需要及时翻炒时会提前动手。

倒茶时一杯算一次操作。每次只用一只空杯，余茶保留在壶里，最后一杯倒完后放回空壶。缺杯或满包时先暂停，补货后可以继续。中途换工作，普通工作餐会避开未完成烹饪工单的原料和成品。女仆自己喝茶或酒也会占用一次正常餐次。手里已有成叠联动茶酒时，先把其余饮品收好再喝一杯。背包和星盘都放不下时会等待。

### 支持的厨具和联动

本地火锅烧烤附属 `orient_hotpot_grilling-1.0.1+26.2-fabric-FIXED` 两端都安装、JEI 只装在客户端时，连接可能报 `Ingredient can't contain air`。移除洌泉后也能复现。使用这一组合时，可在两端都安装匹配版本的 JEI。

| 来源 | 可用厨具 |
| --- | --- |
| 森罗物语 | 炒锅、汤锅、菜板、蒸笼、石磨、竹匾、茶壶 |
| 农夫乐事 | 厨锅、砧板、炉灶 |
| 香芋乐事、中餐附属 | 烘焙垫、泡菜坛 |
| 森罗物语酒馆 | 果盆、酒桶 |
| 火锅附属 | 捶打案板、石磨 |
| 来喝啤酒吧 | 酿酒桶 |
| 原版 | 营火（含灵魂营火）、烟熏炉、熔炉、工作台 |

共 21 类厨具。火锅附属的捶打案板需要擀面杖。石磨原料和酿酒桶的空杯各占一个槽，要能合成一叠。酿酒桶按配方放四格原料和对应数量的杯子，酿制时间由联动模组决定，成品和退回的空桶一起回收。玩家已使用的桶不会被清空。

**森罗石磨**需要先绑定能驱动它的生物，并留出绕圈的空间。手持厨帽右键磨盘的中心或外圈都能绑定，显示的坐标统一为中心。也可以只选配方，让女仆自己找磨。若提示「石磨缺少动力」，先检查动物是否仍绑定，恢复动力后女仆会重试。

女仆从能看见的一侧手持原料投磨。自动研磨和厨帽直接指定研磨时，每次最多放 8 件，17 个小麦通常分成 8、8、1 三批。装有库存星盘时，可以从背包、潜影盒和收纳袋凑齐同一叠。不同名称或组件的物品分开磨。做其他菜时只磨缺少的份数，也会保留后续步骤和其他厨帽需要的原料。石磨出料槽或库存空间不足时会减少这一批的数量，连一份都放不下时会等待。

**火锅附属石磨**按一份配方一次放齐原料。干磨直接投料，湿磨豆浆先看磨内余水，需要时用水桶加水，再一次放两颗黄豆，用空桶接浆。升级前女仆已经投了一颗的工单只补一颗。

烹饪女仆空闲时仍会四处张望。每次主动闲逛后有 160～320 刻的随机冷却。补料后她可以中途转去做饭，无需等这段冷却结束。

竹匾需要匹配干燥或浸湿条件，烟熏炉和熔炉可自动添加煤或木炭。工作台只处理支持的餐食和茶包配方。自动选菜时，工作台和各类菜板用于备料，单独加工请指定配方或绑定厨具。模组接口、配方或厨具被移除时，可以在菜单中重新选择。

## 女仆御币

OP 打开 `/tlm admin` →「女仆御币」即可调整所有执行弹幕攻击的女仆。博丽御币和风祝御币默认沿用原项目 Fabric 1.0.24 的分档。她从附近感知到的生物中，数出和当前目标**同一类型、可见且可攻击**的数量，包含目标自己。默认探测距离上限为 64 格。隔墙的怪、被保护的目标和不同种类的怪不一起计数。

| 同种目标 | 无附魔时每轮 | 附有多重射击时每轮 |
| --- | --- | --- |
| 1 只 | 1 发，瞄准目标 | 3 发，15° 扇形 |
| 2～5 只 | 8 发，60° 扇形 | 8 发，60° 扇形 |
| 6 只及以上 | 32 发，120° 扇形 | 32 发，120° 扇形 |

例如，一只苦力怕旁边有五只蜘蛛，女仆瞄准苦力怕时只发 1 弹。换成六只可见的苦力怕，无附魔也会发 32 弹。每轮只消耗 1 点基础耐久。

在目标持续可见、射击冷却属性为默认值 2 的情况下，无附魔每轮蓄力 20 刻，连续两轮相隔 22 刻，按 20 TPS 计算约 1.1 秒。快速装填 I 将间隔缩短至 17 刻。未命中、未撞到方块的弹幕可以飞行约 10 秒，前后几轮会同时出现。

「女仆御币」有 16 项基础设置，另有 11 项效果单独放在「女仆附魔」。装有 Cloth Config 时，页首会预览基础、多重、小群和大群的弹数及基础间隔。想减少群怪战的开销，可以只将「大群弹数」从 32 降到 8，或者关闭「按同种目标数量切换群攻」。关闭后跳过群攻计数，始终按基础档发射。没有安装 Cloth Config 时，用同一命令打开原版对话框，分别点「女仆御币」和「女仆附魔」翻页修改。

- 基础、小群、大群的每轮总弹数各为 1～32。小群门槛必须低于大群门槛。多重射击只给基础档额外加弹，总数不超过 32。额外弹数为 0 时也不套用多重伤害倍率。
- 每弹普通伤害默认 -1，保留原公式。无附魔正常蓄满时，基础、小群、大群分别为基础攻击力的 2、2.2、2.5 倍。即使改变发数，各档仍用自己的公式。好感度可能改变基础攻击力。填 0 或正数可固定普通伤害，法术伤害默认 0。基础档触发多重射击时，默认公式的普通伤害为 2.2 倍基础攻击力，整轮的两类伤害再乘多重倍率。
- 间隔为 3～400 刻，按默认射击冷却属性 2 计算。快速装填默认每级减 5 刻，最少保留 1 刻蓄力。调整间隔后，从下一次起手开始计时。索敌距离为 0 时沿用公共配置 `DanmakuRange`，也可单独设为 1～192 格。
- 还能调整存活时间、弹速、三档扇形角和随机散布。散布设为 0 仍保留扇形。新弹幕在出手时确定各自的伤害、减速与寿命。

### 女仆附魔

在 `/tlm admin` →「女仆附魔」调整效果。**只有女仆主手御币上已有的相应附魔才生效。** 这些选项不会给御币添加附魔。副手和背包中的御币、附魔书不计。玩家参数在「玩家附魔」单独设置。

装有 Cloth Config 时，点选数值输入框、调整数值或切换开关，页首就会预览当前草稿的效果。可以查看各级平均发射间隔、基础档弹数和每发伤害倍率、弹速加成、缓慢等级和时长、末影终结者状态，以及受单刻和累计上限约束的转角。预览在客户端计算，保存并通过服务端校验后才生效。

| 附魔 | 可调效果和默认值 |
| --- | --- |
| 快速装填 | 每级减 5 刻，支持小数。默认间隔从 22 刻缩短到 I 级 17 刻、II 级 12 刻、III 级 7 刻。Cloth 页首按默认冷却属性预览平均间隔 |
| 多重射击 | 基础档额外 2 发，每发的普通与法术伤害倍率均为 1。群攻档不叠加 |
| 极速 | 每级增加基础弹速的 100%，不放大距离带来的加速 |
| 阻碍 | 缓慢时长为 400 刻加每级 200 刻，缓慢等级为附魔等级加一，上限 V |
| 末影终结者 | 默认允许这条附魔对末影人和末影龙生效 |
| 弹道修正 | 默认关闭。开启后每级每刻最多转 0.625°，每弹累计上限 30° |

- 快速装填的小数减时按每位女仆的连续射击分摊。例如设为每级 0.5 刻，附魔 I 的平均间隔为 21.5 刻。切换任务或中断射击时清除余量。无附魔或整刻减时不记录余量。
- **「允许弹道修正附魔生效」默认关闭。** 开启后，只有主手御币带「弹道修正」才会引导新弹幕。换回未附魔御币后新弹幕直飞，已经发射的弹幕保留出手时的附魔。关闭总开关后，在飞弹幕也会停止修正，保持已有方向继续飞行。服务端配置键为 `MaidGoheiTrajectoryCorrection`。
- 开关下方的**每级每刻转角**（`MaidGoheiCorrectionDegreesPerLevel`）可设为 0～15°，默认 0.625°。例如设为 0.375° 时，弹道修正 IV 每刻最多转 1.5°。
- **累计转角上限**（`MaidGoheiCorrectionTotalDegrees`）可设为 0～180°，默认 30°。每颗弹单独计算，左转和右转的角度都要计入。两个数值从下一轮生效，任一设为 0 就不会对新弹幕启用修正。更改转角不会扩大 F3 显示的选敌范围。
- 修正以原攻击目标和女仆已感知到的生物为候选，优先追踪前方夹角小、可攻击且从弹心看没有遮挡的目标。不会主动追踪玩家、队友、隐形或受保护的生物。修正弹命中时会再次核对禁攻名单，受保护的目标不会受到伤害和减速。弹数和耐久仍按女仆御币的规则结算。
- 老配置里的 `MaidGoheiDamage` 和 `MaidGoheiMagicDamage` 继续生效。玩家御币与女仆御币的弹数、间隔及附魔参数互相独立。关闭「玩家御币射击」不影响女仆。「按同种目标数量切换群攻」只控制女仆的弹型。

## 玩家御币和管理设置

玩家右键立即发射。两种御币和双手共享射击冷却。默认 1 发、每发普通伤害 6 加法术伤害 4、间隔 10 刻、射程 32 格、每轮消耗 0.1 P，多重射击同一轮只扣一次。同轮对同一目标只命中一次。P 不足时默认自动从快捷栏和主背包取 P 点物品，无法发射时不扣费。创造模式免耗。

**激活祭坛。** 搭好祭坛后，手持博丽御币或风祝御币右键鸟居中间的两块红色羊毛或红色混凝土中的任意一块。即使 P 点为零、正在冷却或已关闭「玩家御币射击」，仍可激活。激活时不会发射弹幕、消耗 P 点物品、损耗耐久或重置冷却。首次建成会奖励 5 个 P 点物品，之后按配方合成时正常扣除所需 P 点。

**发射后看准星和物品图标。** 第一人称手持任一种御币时，准星下方会像剑一样从左到右显示本次发射的冷却进度。近战提示出现时，御币条会在它下方另起一行。把原版攻击指示器改到快捷栏或关闭它，御币条仍在准星下方。打开背包或切换第三人称会隐藏准星条。

快捷栏、副手和背包里的御币图标上沿同步显示青色细条，下沿保留耐久条。换手或换另一种御币会延续进度，收起御币后仍可看图标。两处都按本次实际冷却显示，就绪时消失，P 点不足且无法补充时不会出现。客户端直接使用原版冷却数据，无需额外同步。

OP 在女仆背包右侧的「全局设置」里选择「洌泉管理 · OP 设置」，也可输入 `/tlm admin`。安装 Cloth Config 后，八个页签分别管理玩法、玩家御币、玩家附魔、女仆御币、女仆附魔、对局设置、女仆工作和女仆饰品。可以跨页搜索设置，定位输入错误，按「改动」复核后再保存。工作和饰品支持「只看关闭」。未保存的修改需先保存或撤销，再进入「女仆管理」。缺少 Cloth Config 时保留原版对话框入口。服务端校验 OP 权限、会话时限和并发修改。

「玩家御币」页的「允许副手使用御币」默认开启。主手没有处理右键时，可以用副手的博丽御币或风祝御币发射弹幕或激活祭坛。关闭副手开关后，请改用主手。副手尝试不会扣 P 点、使用背包补给、损耗耐久或开始冷却。关闭「玩家御币射击」会同时停用双手的射击。保存后对在线玩家立即生效，配置字段为 `AllowPlayerGoheiOffhand`。副手单独持有可用御币时也会显示 P 点。按 F3 时，P 点显示移到左下方。

玩家御币的启用、伤害、发数、射程、间隔、P 点消耗和自动补充都可调整。「允许攻击敌对生物」和「仅伤害敌对生物」默认都开启，关闭前者并保留后者时没有可伤害的目标。

「玩家御币」的「随机散布（°）」控制出膛方向。默认每颗子弹偏离原方向最多 1°，可设置 0～15°。设为 0 恢复固定弹道。多重射击的每颗子弹围绕各自原来的方向独立偏转，飞行中仍按附魔规则修正。散布不改变弹速、数量、伤害、P 点消耗及冷却。配置字段为 `PlayerGoheiSpreadDegrees`。

| 玩家附魔 | 默认效果 |
| --- | --- |
| 快速装填 | 每级平均缩短 0.5 刻，最短 1 刻 |
| 多重射击 | 加 2 发侧弹，两种伤害各乘 0.65，默认每颗侧弹为普通伤害 3.9 加法术伤害 2.6 |
| 极速 | 每级增加 25% 弹速 |
| 阻碍 | 每级减速 15 刻，最高缓慢 II |
| 末影终结者 | 允许命中末影人 |
| 弹道修正 | 每级每刻最多转向 0.625°，累计最多 30°，追踪前方可见的敌对生物 |

在「玩家附魔」中调整玩家御币的附魔效果。基础间隔 10 刻时，快速装填 I、II、III 的平均间隔分别为 9.5、9、8.5 刻。服务器按整刻执行，连续射击会累计小数余量，例如 I 级依次等待 10、9、10、9 刻。发射失败不消耗余量。已有配置中的整数和小数值继续生效，使用「重置」可恢复新默认值。对应字段为 `PlayerGoheiQuickChargeTicksPerLevel`。

**按 F3 查看御币弹道修正。** 装有弹道修正附魔且修正生效时，每颗子弹都有两种标记。在「女仆附魔」开启「允许弹道修正附魔生效」后，带该附魔的女仆御币也能显示。普通弹幕和妖精弹幕不显示。

- **前方青色线框**表示选敌范围。I 到 IV 级分别向前搜索 6、8、10、12 格，半角分别为 8°、12°、16°、20°。玩家弹幕的范围会随剩余射程缩短，女仆弹幕按存活时间消失。修正停止时隐藏线框。服务器还会检查目标中心、敌对关系和视线，线框内的目标不保证被命中。
- **后方金橙色线条**连接客户端观察到的飞行位置，浅色点标出沿途采样位置。转向后可以沿线回看，子弹消失后轨迹在约 1 秒内淡出。为了看清准星，镜头前一格内的轨迹会被裁去。

关闭 F3、按 F1 隐藏界面或离开世界后清除轨迹。中途开启时从当前弹位开始记录。客户端最多保留 64 条轨迹，每条至多 48 个采样点，长距离飞行会降低前段采样密度。轨迹和余程估算使用现有实体同步，联机延迟或中途进入视野可能造成偏差，命中以服务端为准。

### YSM 外观管理

安装 OpenYSM Showcase 1.2.6 客户端和专服后，女仆管理选中女仆即可打开「YSM 外观」页。该页使用 YSM 原生 OP 预览能力查看实际模型、材质和版本。点击「撤下已保存模型」并确认后，女仆恢复 YSM 的默认模型与默认材质，原上传模型的引用计数按 YSM 规则减少，最后一个引用释放后才删除 `.look` 文件。主人可以再次发布外观。女仆完全删除时也会清理她的 YSM 外观记录和引用，自动备份文件仍然可以在游戏中主动恢复。

撤下操作会复核女仆 UUID、主人、档案代次、物品快照和 YSM 外观版本。已死亡等待复活、Carpet 假人、权限不足、外观被并发修改或未安装 YSM 时不会执行。未安装 YSM 时不增加硬依赖，也不触发模型下载。

女仆正常死亡后，从墓碑取出胶片，在神龛或六柱祭坛复活。原主人和外观记录仍有效时，Showcase 会恢复原先的公开模型。本地模式仍使用客户端原先的选择，主人可以在模型界面切回「公开」。胶片尚在墓碑里时，直接按正常流程复活即可。

**旧版已复活、模型却变回原版且点「公开」失败**时，请先保留原模型。

1. OP 用 `/tlm admin` 打开「女仆管理」，核对主人和女仆，进入「YSM 外观」。
2. 如果提示等待复活确认，点击「召回为照片」。确认后原女仆会收进 OP 手里的照片，取消则维持原状。
3. 在希望女仆出现的安全位置放出照片。即使主人离线、原区块未加载，OP 也能代办。女仆仍归原主人，主人上线后可以继续选择「本地」或「公开」。

请勿用「撤下已保存模型」修复。已过期的记录或已删除的模型无法通过召回找回。

### 女仆管理

- 在「女仆」页按名字、主人或 UUID 搜索。选中后查看模型、状态、工作和物品。右侧箭头可在结果中连续切换。进入「主人」页可预览在线状态和各类女仆数量，复制主人 UUID 或打开其名下列表。
- 按全部、背包、饰品、装备和其他分组查看物品。悬停可核对自定义名、耐久、附魔标记和槽位。删除、召回为照片和登记手持旧载体都要二次确认。确认前若库存或档案已变化，先刷新再操作。旧索引缺少快照时只显示记录。
- 管理页按需加载，每页 6 行，只读取选中的一只女仆。列表排序与搜索在后台完成，切换物品分组和物品页只在客户端进行。不会为了查看离线女仆加载区块。
- 每条管理档案在内存中只为背包、饰品、暂存和任务栏的空槽保留一份空标签。不同女仆各自保存，取出副本时每个槽位仍可独立修改。存档格式、槽位顺序和自动备份规则保持不变。

## 服务器上的计算频率

- 妖精自然生成沿用原版检查频率和随机选择。只有洌泉监听时，最多复用 8 张不超过 64 项的刷怪表。权重、维度黑名单和表内条目变化后重新判断。其他模组订阅刷怪事件后，每次照常触发回调。妖精权重不超过原表剩余的总权重额度。
- 带库存星盘烹饪时，只在需要安排工作或预览配方时整理食材。合并同类物品使用一次规划的副本，保留组件与首次出现的顺序。实际放料前再次检查背包和盒袋。
- 从面板、指令或联动切换工作或日程时，女仆会在新设置写入后刷新行为。只改 Home 中心或半径时保留现有行为，不逐刻检查任务是否变化。
- 在 Home 半径 8–16 格的简单地形中，地面上的女仆连续两次找不到通向同一件掉落物的路时，才有机会记住上一次的地形。最多保留 256 段方块状态，每 10 刻核对一次，60 刻后重新寻路。地形变化或目标移动会重新判断，不缓存区块、实体或整条路线。多件掉落物、未知导航、缺失区块、流体和动态通行规则仍走原有逻辑。
- 女仆复用出生时的地面导航，第一次需要水下寻路时才创建水下导航。搜索结束后释放节点表里的引用，保留正在行走的路线和调试路径。换气路线提前结束时，女仆上岸落地后也能切回地面导航。
- 一次工作或换气搜索中，同一片地形的相邻格可以复用静态寻路结果。短距离搜索按需建表，每轮最多保留 256 条结果。Fabric 注册的动态寻路规则逐次查询，下一轮重新读取地形。搜索边缘不会为每次越界读取重复创建空区块。
- 脚边连续两次没有可捡物品时，原地不动的女仆每 4 刻错开检查。移动后、刚捡到物品时恢复逐刻检查。远程警戒找不到可攻击目标时，每 4 刻重查已有候选，受击、移格或感知刷新可提前重查。20 TPS 下，4 刻约为 0.2 秒。
- 活动切换、伤害、呼吸、已锁定目标的战斗和羽球来球仍跟随游戏刻。未安装 Lithium 时，女仆缓存行为表的遍历顺序，增删任务或重建 AI 后更新。安装 Lithium 时使用它的行为调度。
- 找床、野餐垫、娱乐方块和棋盘时先查所在区块，跳过没有方块实体或不可能更近的区块。仓库等方块实体密集的区域会先检查区段调色板和已在内存中的兴趣点索引。索引尚未就绪时直接核对已加载的方块实体。安装 Lithium 时沿用这套查找方式。
- 挤奶、剪毛和喂动物时，够得着的目标可以直接操作。最近的动物无法靠近时，女仆会把其余候选位置去重，合并成一次寻路。
- 收集液体会错开首次检查，刚生成或下落时会等落地再选路线，优先复用已知接水点，找不到可用龙头时再查独立的满锅。收集和烹饪都先查脚下的区块，查龙头时用调色板排除没有龙头的密集仓库，查满锅时共用已加载区段的制革匠工作点索引。实际操作前核对方块、液位和侧面龙头。没有可用站位，或确认所有站位都被墙围住时，跳过远距离寻路。局部检查最多看 128 个空位，遇到不确定的地形仍走正常导航。受阻的接水点暂时跳过 100 刻，每只女仆最多记 16 处。其他液源先查身边能直接够到的位置，大面积水域分批寻找岸边站位，每批最多检查 4096 个位置、256 个源块。远处目标可能多等几轮，期间不会保留区块引用。
- 农场先用已加载区段的方块调色板排除不合适的区域。连续收割优先复查附近一行，再回到工作区中心搜索。普通农场会避开已有女仆赶往的地块，选点时复核目标，改道后允许其他女仆接手。平地先试能直接走到的邻格，遇到障碍再绕路。星盘用背包变动标记刷新盒袋库存，移入移出时复核实际物品。
- 储罐只在选菜、查看厨帽和确有工作需求时试装，按流体种类和组件复用试装结果，扣液前重查实际余量。自动入罐时，最多记住 16 种不相容的桶，100 刻后再试，罐量变化立即清除记录。未设允许列表且没有可用桶时，库存不变可跳过 60 刻内的重复搜索。补货、手持满桶或装备星盘后能在下一次检查时响应。
- 农场缺种时每 4 刻错开检查背包的变动标记，发现补货才重新查种子，两次补货检查至少相隔 12 刻。
- 隙间每 100 刻、吸铁石每 60 刻检查。储罐、自动熔炼按 OP 配置执行，星盘和自动合成每 10 刻检查。相同时间载入的女仆会错开首次检查，熔炉燃烧、投料核对和出炉仍遵循游戏刻。静止库存可以跳过重复整理，背包变化后在下一轮重新处理。
- Home 半径达到 16 格时，照明和普通农场会分批搜索，包括需要逐格试种的联动作物。每批以 2,048 格为目标，按完整的同心圈推进。发现候选后会用同一次寻路检查可达性。放火把或种植前会再次核对工作范围、地形和材料。
- 玩家御币子弹飞行中每刻都可能有目标进入扇区。弹道修正仍逐刻选敌，先筛掉射程和角度不符的目标，再检查视线，最佳目标被挡时复查其他候选。F3 轨迹由客户端记录。
- 女仆的弹道修正默认不分配引导状态。启用且附魔时，一轮齐射共用候选，优先保留原目标，最多检查已有感知列表的前 32 项、保留 16 个候选。每颗弹只在自己的扇区内核对目标和视线。密集怪群中不保证为每颗弹找到所有可能的目标。

## 构建与发布

活动工程在 [fabric-port](fabric-port/)，根目录包装脚本直接调用该工程。版本来自 [gradle.properties](fabric-port/gradle.properties)。修改 `mod_version` 的主、次、修订号分别对应不兼容变更、兼容功能和修复。构建自动追加 `+mc<minecraft_version>`。主分支为 `main`，发布标签使用 `v<完整版本>`。每次发布先归档旧成品，再构建、验收、更新版本记录并打标签。

在 `fabric-port/libs/client-mods/` 放入[校验清单](fabric-port/gradle/client-mods.sha256)指定的 9 个本地依赖。两个 NightConfig JAR 来自 Forge Config API Port 的嵌套库。农夫乐事使用 26.2-3.6.26+refabricated，森罗物语使用 1.6.0.1-fabric+mc26.2，按清单给副本命名。构建也可传入 `-PclientModsDir=/绝对路径`。测试默认读取上述本地目录。

```sh
sha256sum -c fabric-port/gradle/client-mods.sha256
./gradlew build --no-daemon --console=plain --max-workers=4
python3 -B fabric-port/tools/verify_jar.py
```

依赖已缓存时可加 `--offline`。只分发通用成品。源码包、测试工具、第三方模组、运行配置和世界均不随包安装。工作区的 `fabric-port/build/` 还存放测试工具和历史证据，禁止整体清空。

## 隔离验证

构建后运行 `python3 -B fabric-port/tools/check_garage_kit.py` 可在独立 JVM 内验证手办和雕像的底座、图标范围及资源重载。追加 `--before /旧版路径/旧包.jar` 可用修复前的包复现图集绘制错误，并对照正常加载时的顶点输出。该检查不启动游戏，也不需要图形设备。

Linux 实测需要 Python 3、JDK 25、已缓存的 Loom 运行库及开发者已同意的 `fabric-port/run/eula.txt`。按 [AGENTS.md](AGENTS.md) 逐批检查空间和回收临时实例。临时实例默认位于 `fabric-port/build/`。批量测试可将 `TLM_TEST_DIRECTORY` 指向当前用户专用且权限为 `0700` 的现有绝对目录，单独检查该分区的空间。专服仅监听回环地址。客户端另需 Xvfb、xauth、Mesa 和游戏资源，禁止回退到桌面。

```sh
python3 -Bu fabric-port/tools/regression.py server --jobs 2
python3 -Bu fabric-port/tools/identity_smoke.py
python3 -Bu fabric-port/tools/compat_smoke.py --client
python3 -Bu fabric-port/tools/admin_smoke.py
python3 -Bu fabric-port/tools/task_smoke.py
python3 -Bu fabric-port/tools/navigation_memory.py
python3 -Bu fabric-port/tools/archive_memory.py
python3 -Bu fabric-port/tools/archive_memory.py --disk
python3 -Bu fabric-port/tools/archive_memory.py --cadence
python3 -Bu fabric-port/tools/maid_table.py
python3 -Bu fabric-port/tools/llm_smoke.py
```

`vanilla_smoke.py` 在同一无头客户端检查旧设置清除、原版外观、物品组件、资源包启用和移除。验证 YSM 时，将 `TLM_YSM_MODS` 指向含 Showcase 客户端和 Linux x64 专服 JAR 的目录，使用隔离测试世界运行以下用例。

```sh
python3 -Bu fabric-port/tools/ysm_maid.py
python3 -Bu fabric-port/tools/ysm_revival.py
python3 -Bu fabric-port/tools/ysm_revival.py --upgrade-from "/path/to/TouhouLittleMaid-liequan-1.7.8+mc26.2.jar"
python3 -Bu fabric-port/tools/ysm_revival.py --recover-from "/path/to/TouhouLittleMaid-liequan-1.7.8+mc26.2.jar"
python3 -Bu fabric-port/tools/ysm_revival.py --recover-from "/path/to/TouhouLittleMaid-liequan-1.7.8+mc26.2.jar" --offline-op
```

`ysm_maid.py` 检查管理员预览、档案更新、撤下、引用与权限变化。`ysm_revival.py` 用实际伤害、墓碑、胶片、两种复活方式和模型界面的「本地」「公开」按钮核对外观。加 `--observer` 会在主人退出、专服重启后用无缓存的访客客户端核对公开模型、材质与编辑权限。两个升级用例分别在旧墓碑尚未领取、旧神龛复活后公开已失败的时点更换女仆包，检查旧世界和原外观能否继续使用。`--recover-from` 加 `--offline-op` 会让另一位 OP 召回未加载的女仆，再加载原区块并让主人上线，检查女仆数量、归属、物品和公开权限。

验证原服升级时，把第一项参数换成原项目 1.0.24+mc26.2 JAR 的实际路径。以下脚本均在隔离目录用原包生成测试世界。纯服务端用例加 `--farmers-delight` 可一起测真实联动物品，`--missing` 额外测试移走农夫乐事后再装回，二者都需已配置本机联动样本。

```sh
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar"
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --interrupted
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --guards
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --faults
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --writing
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --indices
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --handoff
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --overhead
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --large-map
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --client
python3 -Bu fabric-port/tools/legacy_encounter.py "/path/to/original-1.0.24.jar" --missing
python3 -Bu fabric-port/tools/legacy_buildings.py "/path/to/original-1.0.24.jar"
python3 -Bu fabric-port/tools/legacy_migration.py "/path/to/original-1.0.24.jar"
python3 -Bu fabric-port/tools/legacy_safety.py "/path/to/original-1.0.24.jar" --index-files
```

`maid_table.py` 仅在临时目录创建独立位置表和管理档案，故意触发 9 次文件系统写入失败。脚本要求错误仅来自预期的两张表，并核对恢复后正常保存、关服等待、重读结果及未改动表不重写。测试环境以外看到相同的错误时，请按[保存与恢复说明](docs/legacy-migration.md#遇到警告时保留原件)检查。

`legacy_encounter.py` 使用真实专服和服务端模拟玩家。默认检查首次出现、未开箱不迁移、远处文件不读取、放出、复活和重启。`legacy_buildings.py` 对照旧实包生成的祭坛、野餐垫、三种棋盘、模型切换器、女仆信标、床、键盘、雕像、手办，以及坐垫、扫帚、妖精和蛋糕盒的身份与设置，重启后拆除祭坛和野餐垫并核实掉落。`legacy_migration.py` 单独验证可选的全量预检。

| 按需迁移参数 | 复测内容 |
| --- | --- |
| `--interrupted` | 在临时副本停服后分别回退玩家、位置和档案文件，验证再次遇到时的修复 |
| `--guards` | 冲突、重复载体、收纳袋选中位置和重复放出 |
| `--handoff` | 熔炉和储罐专用格、副手、漏斗转运、新掉落的盒袋、原版物品展示框、放置的潜影盒、大箱子两侧，以及先于背包同步使用照片 |
| `--faults` | 异常位置与附件、日程、乘客、重复实体、墓碑、联动回调、雕像、玩家档案、装备与容器冲突、封存原件、511 层记录上船、网络同步和修复后重启 |
| `--writing` | 运行中注入保存异常，实测 `save-all flush`、停服与两次重启，核对故障女仆、墓碑、原有和新增乘客与正常邻居的库存。另测超长字段、旧快照、瞬时故障恢复和大额经验掉落 |
| `--indices` | 管理档案、位置、自动备份的损坏和冲突条目，以及卷轴分批和网络往返 |
| `--overhead` | 54 槽菜单初次迁移、排队期间换物、重复同步的主线程 CPU 时间，另测四个菜单共享的迁移限额 |
| `--large-map` | Linux 专用。用两份同源副本模拟 100000 × 100000 格的区域文件布局。记录原包启动时地形和实体目录的打开次数，对照洌泉连续三次启动，检查是否额外打开目录或读取远处文件。使用稀疏的空文件头，无法反映真实满图的启动耗时。为两组副本预留约 21 万个空闲 inode 和 4 GiB 可用临时空间。 |
| `--client` | 复用一个隔离 Xvfb 客户端，登录、开箱、查看末影箱、抵达远处区块、打开木桶、Shift 取出整盒嵌套载体、放回原槽、手办预览、超大物品创造栏保护和保存重启 |
| `--missing` | 移除农夫乐事，保存、重启、移动封存件，恢复依赖后核对活体、墓碑、原始容器及相邻槽位 |

按需用例会在测试副本中放入两个远处区域文件和一个无关离线玩家文件。Linux 直接用 inotify 检查这些文件有无被打开或读取，同时确认能捕获测试服读取 `server.properties` 的事件。其他系统只核对文件元数据。文件时间戳没有变化不能单独证明文件未被读取。

`pickup_retry.py` 在断桥处改变障碍、物品、女仆站位和 Home，检查补桥后可达、掉落物移格、两件物品同时出现、临时记录失效及运行中注册的通行规则。加 `--lithium` 检查联动，`maid_search.py` 检查实际取得行走目标及收集结果。用 `maid_ai_load.py --lithium --phases gap pickup` 分别测量断桥与悬空掉落物。

`navigation_memory.py` 用 JDK 的 `jcmd` 统计 48 只女仆在短程、大范围、水下和再次上岸寻路后的存活对象，只连接脚本刚创建的临时专服。它还核对跨区块读取、落脚高度和动态寻路规则。加 `--lithium` 验证 Lithium 联动，加 `--reference` 和本机旧包路径可运行对照。采集对象直方图会暂停临时 JVM。加 `--benchmark` 会在直方图采集以外的时段重复搜索，预热 5 批后统计 12 批的主线程 CPU 时间和临时分配量。

`full_power.py` 验证 OP 上限的边界值、过期页面、联动覆盖和六种祭坛配方在不同全服上限下的付款、多人放料、退料、配方同步、信标补充、满 P 拾取的经验与同步次数，以及独立召回费用。`altar_domain.py` 在专服重载同一条配方，检验满额、固定 5 P、改回满额以及移除配方四个阶段。

`power_roster.py` 在隔离专服中只向上限监听器提供 256 名模拟玩家，经过 1,400 刻检查全服上限调高、调低和其他设置保存时的名单读取次数、余额和附件替换次数。测试不接入真实玩家，不计网络传输和配置广播。加上 `--directory` 会在恢复初始配置后复用同一专服，测量一万条档案下归影铃与管理页首次提交的主线程 CPU 时间和内存分配。

`recall_bell.py` 复用一个隔离客户端，先验证 OP 对全服上限的修改、降额提示、重置、权限变化和离线重连，再以普通生存玩家验证归影铃和档案权限，覆盖确认页打开后上限变化、补满再扣减、死亡重生、双手满包、异维度、未加载区块、收容、旧副本失效、重复确认、两次重启和实际画面的动画、粒子与 F1。配置好 `TLM_YSM_MODS` 和厨具联动后，可加 `--kitchen-ysm` 复用同一玩家和客户端，在两次重生后继续核对六页 JEI 满额配方，再让 YSM 模型和洌泉原生模型分别从潜影盒及收纳袋取料、切菜和翻炒。每次操作都核对服务端实际使用的物品、客户端渲染的物品和原装备。单独加 `--observer` 可启动第二名玩家，检查跟随、距离、隐身和各自的画面设置。加 `--plain` 可验证不安装 JECh 时的搜索，加 `--record` 可在该次测试的 screenshots 目录保存一次成功召回的带时间戳截图。`altar_smoke.py` 验证六柱材料、P 点和错误配方退回。`jei_transfer_smoke.py --altar` 在有森罗物语的隔离服上核对 JEI 祭坛目录，逐一打开六种满额配方并截图。

`maid_archive.py` 在临时专服上验证档案读取、离线编辑、召回和删除。它还会核对不同女仆之间的空槽隔离、编解码副本、失效物品旁边的嵌套潜影盒和最后一格物品。使用 `--lithium` 可检查 Lithium 改变 NBT 容器实现时的兼容性。

`archive_memory.py` 在未写入世界的私有档案中模拟 512 只女仆，分别测量空背包和带两个满潜影盒的情况。比较建档、编解码读回和释放后的存活对象，只对本次启动的临时服使用 `jcmd`。`BLANKS` 行按对象身份核对空槽标签与底层映射，分别记录两类对象本身的大小，不计入引用的其他对象。整服堆增量另列在 `ARCHIVE` 行。加 `--reference` 和本机 1.7.3 或 1.7.7 通用包路径可复测旧版，加 `--lithium` 验证联动。

`--cadence` 在同一测试服内模拟 512 名重装女仆同时开始计时，逐刻调用档案更新逻辑，共推进 1,200 刻。逐条检查各自的 600 刻错峰周期、更新次数和读回后的内容。`COST cadence` 记录单刻更新数量峰值、空闲刻数和每刻主线程 CPU 时间（纳秒）。计时不含实体 AI、网络或磁盘写入，不能直接当作整服每刻耗时。可加 `--reference` 对照 1.7.7。

单独加 `--disk` 可在隔离服导出 512 份带潜影盒的档案。测试服关闭后把样本装入该临时世界，再启动两次，检查只保留一份档案、没有存活的临时加载对象或女仆实体。每轮推进 1200 刻，核对空闲保存及停服前后的档案内容、文件编号与修改时间。

使用 `--check-release` 可另查内存回收。下面的检查只在临时专服上运行，调用 `jcmd` 会触发垃圾回收，常规计时时请省略该选项。

- `maid_work_load.py --check-release` 连续运行三组取液、烹饪和熔炼工作，每组清退 24 只测试女仆并核对存活的女仆和导航对象。
- `maid_jobs_load.py --check-release --phases tap_tank tap_wait tap_partial wok_pantry` 每组 16 位厨师，检查工作中、移除后 600 刻的女仆、工单、手中物品记录、储罐、备料和路径对象。堆内存总量包含整个游戏与联动模组。
- `gohei_load.py --check-release` 在齐射和清场后核对剩余弹幕与弹道状态对象。

比较取液开销时，分别运行 `maid_jobs_load.py --phases sealed_water` 和 `maid_jobs_load.py --phases blocked_water`。前者在水源下方铺石头，后者允许水流向下传播。两组的水源都被地面挡住，测试会核对女仆和空桶的状态。独立启动能避免上一轮的水流更新影响下一轮计时。

联动测试使用本机的整合包与模组副本。可设置 `TLM_SAMPLE_MODS` 指定模组目录，配合 `TLM_MRPACK` 指定整合包，或用 `TLM_CFS_MANIFEST` 指向已安装整合包的 `cfs-modpack.json`。后者优先，按清单中的文件名和 SHA-256 核验。测试依赖只复制到临时目录。需要客户端联动时，`TLM_SAMPLE_CLIENT_MODS` 指向与清单匹配的客户端模组目录。

在 Loader 0.19.3、Fabric API 0.154.0+26.2、Forge Config API Port 26.2.1 的隔离专服上，1.7.12 验证了主手和储罐、养殖、厨房库存、森罗厨具架和油壶、牛奶治疗、果盆与酒桶，还用森罗物语 1.6.0.1 验证了石磨。可用 `TLM_TEST_LOADER=0.19.3 TLM_TEST_FABRIC_API=0.154.0+26.2` 配合对应的精简用例复测。

此前用 Loader 0.19.3 和 Fabric API 0.154.2+26.2 验证了御币、OP 面板、寻路、基础镰刀和精简羽球组合。`hanetsuki.py --minimal` 配合本地构建清单中的农夫乐事及整合包中的新年乐事使用。完整的 14 个工作联动模组中，有些版本要求 Loader 至少 0.19.5 或 Fabric API 至少 0.161.0+26.2。该组合的农场、盒袋取料和羽球测试已在这两项版本上通过。安装时按选用的联动模组各自的依赖要求搭配。

```sh
python3 -Bu fabric-port/tools/sickle.py --baseline
python3 -Bu fabric-port/tools/sickle.py
python3 -Bu fabric-port/tools/farm_work.py
python3 -Bu fabric-port/tools/liquid_supply.py --lithium
python3 -Bu fabric-port/tools/liquid_supply.py --standalone
python3 -Bu fabric-port/tools/liquid_supply.py --disable-lava
python3 -Bu fabric-port/tools/liquid_supply.py --lithium --switch
python3 -Bu fabric-port/tools/liquid_supply.py --lithium --row
python3 -Bu fabric-port/tools/liquid_supply.py --lithium --terrain
python3 -Bu fabric-port/tools/farm_routes.py --lithium
python3 -Bu fabric-port/tools/mushroom_farm.py --lithium
python3 -Bu fabric-port/tools/mushroom_farm.py --baseline
python3 -Bu fabric-port/tools/maid_jobs_load.py --lithium --phases spore_ground colony_ground
python3 -Bu fabric-port/tools/stock_jobs.py
python3 -Bu fabric-port/tools/work_actions.py --lithium
python3 -Bu fabric-port/tools/bucket_hands.py
python3 -Bu fabric-port/tools/bucket_hands.py --client
python3 -Bu fabric-port/tools/bucket_load.py
python3 -Bu fabric-port/tools/cooking_hands.py
python3 -Bu fabric-port/tools/kitchen_tank.py
python3 -Bu fabric-port/tools/kitchen_tank.py --edges --lithium
python3 -Bu fabric-port/tools/kitchen_tank.py --milk --lithium
python3 -Bu fabric-port/tools/kitchen_tank.py --restart --lithium
python3 -Bu fabric-port/tools/kitchen_tank.py --containers --standalone
python3 -Bu fabric-port/tools/kitchen_tank.py --containers --lithium
python3 -Bu fabric-port/tools/tank_transfer.py
python3 -Bu fabric-port/tools/maid_jobs_load.py --phases tap_tank tap_wait tap_partial tank_mixed tank_blocked_mixed
python3 -Bu fabric-port/tools/tavern.py --handoff --tank --lithium
python3 -Bu fabric-port/tools/addon_kitchen.py --tank --lithium
python3 -Bu fabric-port/tools/work_grip.py
python3 -Bu fabric-port/tools/utensils.py --lithium
python3 -Bu fabric-port/tools/kitchen_uninstall.py
python3 -Bu fabric-port/tools/tavern.py
python3 -Bu fabric-port/tools/tavern.py --intervene --lithium
python3 -Bu fabric-port/tools/tavern.py --handoff --lithium
python3 -Bu fabric-port/tools/work_storage.py --lithium
python3 -Bu fabric-port/tools/cauldron_lookup.py --lithium
python3 -Bu fabric-port/tools/chore_sequence.py --handoff --lithium
python3 -Bu fabric-port/tools/herd_routes.py --lithium
python3 -Bu fabric-port/tools/work_reach.py --lithium
python3 -Bu fabric-port/tools/livestock_reach.py --lithium
python3 -Bu fabric-port/tools/furniture_reach.py --lithium
python3 -Bu fabric-port/tools/work_target_smoke.py
python3 -Bu fabric-port/tools/field_tools.py --vines --lithium
python3 -Bu fabric-port/tools/edible_smoke.py
python3 -Bu fabric-port/tools/maid_boxes.py
python3 -Bu fabric-port/tools/maid_boxes.py --vanilla
python3 -Bu fabric-port/tools/cooking.py
python3 -Bu fabric-port/tools/pantry.py
python3 -Bu fabric-port/tools/parallel_kitchen.py
python3 -Bu fabric-port/tools/addon_kitchen.py
python3 -Bu fabric-port/tools/kitchen_routes.py
python3 -Bu fabric-port/tools/millstone.py --lithium
python3 -Bu fabric-port/tools/millstone.py --lithium --client
python3 -Bu fabric-port/tools/millstone.py --standalone
python3 -Bu fabric-port/tools/kitchen_water.py --lithium
python3 -Bu fabric-port/tools/kitchen_water.py --standalone
python3 -Bu fabric-port/tools/kitchen_water.py --shelf
python3 -Bu fabric-port/tools/chef_screen.py
python3 -Bu fabric-port/tools/chef_screen.py --jech --jei --reliable
python3 -Bu fabric-port/tools/pinyin_search.py --plain
python3 -Bu fabric-port/tools/pinyin_search.py --jei
python3 -Bu fabric-port/tools/player_respawn.py
python3 -Bu fabric-port/tools/market_reload.py --sample
python3 -Bu fabric-port/tools/cooking_reload.py
python3 -Bu fabric-port/tools/crafting_reload.py --sample
python3 -Bu fabric-port/tools/furnace_reload.py --sample
python3 -Bu fabric-port/tools/farm_scan.py
python3 -Bu fabric-port/tools/torch_scan.py
python3 -Bu fabric-port/tools/fishing_seats.py
python3 -Bu fabric-port/tools/joy_seats.py
python3 -Bu fabric-port/tools/furniture_lookup.py
python3 -Bu fabric-port/tools/furniture_lookup.py --lithium
python3 -Bu fabric-port/tools/maid_ai_load.py --phases leisure rest board wideleisure widerest wideboard hall widehall
python3 -Bu fabric-port/tools/fishing_ai.py
python3 -Bu fabric-port/tools/bauble_tick.py
python3 -Bu fabric-port/tools/pack_fixture.py
python3 -Bu fabric-port/tools/maid_pace.py
python3 -Bu fabric-port/tools/hanetsuki.py
python3 -Bu fabric-port/tools/hanetsuki.py --minimal --speed
python3 -Bu fabric-port/tools/hanetsuki.py --minimal
python3 -Bu fabric-port/tools/hanetsuki.py --slopes
python3 -Bu fabric-port/tools/maid_movement.py
python3 -Bu fabric-port/tools/maid_search.py
python3 -Bu fabric-port/tools/maid_frequency.py
python3 -Bu fabric-port/tools/maid_frequency.py --lithium
python3 -Bu fabric-port/tools/maid_ai_load.py
python3 -Bu fabric-port/tools/maid_ai_load.py --phases widepool widebank
python3 -Bu fabric-port/tools/maid_ai_load.py --lithium --latency
python3 -Bu fabric-port/tools/maid_work_load.py
python3 -Bu fabric-port/tools/maid_jobs_load.py
python3 -Bu fabric-port/tools/maid_jobs_load.py --phases densefield blocked_water furnace_idle
python3 -Bu fabric-port/tools/maid_jobs_load.py --phases ripening wide_ground wire_filter wire_move wire_full
python3 -Bu fabric-port/tools/maid_jobs_load.py --custom-furnace --phases furnace_mixed furnace_active
python3 -Bu fabric-port/tools/chef_catalog.py
python3 -Bu fabric-port/tools/inventory_cost.py
python3 -Bu fabric-port/tools/furnace_cycles.py
python3 -Bu fabric-port/tools/automation.py
python3 -Bu fabric-port/tools/maid_volley.py
python3 -Bu fabric-port/tools/maid_tuning.py
python3 -Bu fabric-port/tools/maid_correction.py --check-release
python3 -Bu fabric-port/tools/gohei_damage.py
python3 -Bu fabric-port/tools/bow_smoke.py
python3 -Bu fabric-port/tools/player_gohei.py
python3 -Bu fabric-port/tools/gohei_use.py
python3 -Bu fabric-port/tools/altar_template.py
python3 -Bu fabric-port/tools/full_power.py
python3 -Bu fabric-port/tools/power_roster.py
python3 -Bu fabric-port/tools/altar_domain.py
python3 -Bu fabric-port/tools/altar_smoke.py
python3 -Bu fabric-port/tools/gohei_hud.py
python3 -Bu fabric-port/tools/correction_debug.py
python3 -Bu fabric-port/tools/correction_load.py
python3 -Bu fabric-port/tools/gohei_load.py
python3 -Bu fabric-port/tools/settings_screen.py
python3 -Bu fabric-port/tools/maid_panel.py
python3 -Bu fabric-port/tools/maid_browser.py
python3 -Bu fabric-port/tools/maid_directory.py
python3 -Bu fabric-port/tools/maid_archive.py
python3 -Bu fabric-port/tools/recall_unload_smoke.py --client
python3 -Bu fabric-port/tools/jei_transfer_smoke.py --altar
python3 -Bu fabric-port/tools/recall_bell.py --plain
python3 -Bu fabric-port/tools/recall_bell.py --kitchen-ysm
python3 -Bu fabric-port/tools/recall_bell.py --observer --record
python3 -Bu fabric-port/tools/inventory_recovery.py
python3 -Bu fabric-port/tools/removed_items.py
python3 -Bu fabric-port/tools/cooking_upgrade.py --reference /绝对路径/TouhouLittleMaid-liequan-1.5.0+mc26.2.jar
python3 -Bu fabric-port/tools/kitchen_water_upgrade.py --reference /绝对路径/TouhouLittleMaid-liequan-1.7.3+mc26.2.jar
python3 -Bu fabric-port/tools/kitchen_tank_upgrade.py --reference /绝对路径/TouhouLittleMaid-liequan-1.7.11+mc26.2.jar
```

`gohei_hud.py` 使用 Pillow 检查无头客户端截图。测试专服临时将间隔拉长到 100 刻，逐段核对准星和物品图标的进度，并验证换手、近战、打开背包、切换视角、隐藏界面及缺 P 的表现。`correction_debug.py` 使用默认 10 刻间隔，验证 F3 判定范围、轨迹转向与命中、第一人称裁剪、隐藏与淡出、多重射击、跨维度清理、轨迹上限和冷却共存。两个脚本都需要 Pillow。额外运行 `correction_debug.py --default-spread` 可在默认 1° 散布下检查实际飞行方向与调试显示。

`maid_ai_load.py --latency` 只在隔离测试启用逐刻诊断。它会记录用时达到 50 毫秒的刻，比较实际用时、主线程 CPU 时间和同一窗口的 JVM 垃圾回收计数。若期间发生世界保存，还会单独记录保存用时。测量结束后才输出记录。诊断本身有开销，不和普通跑分混算。

`maid_volley.py` 核对两种女仆御币在单目标、群怪、混合怪群、遮挡与距离边界下的发数、耐久、伤害，另用实际射击 AI 连续计时。传入 `--original` 和原项目 1.0.24 的 JAR 路径可在同一套场景里复核原包。

`maid_tuning.py` 用旧配置启动隔离服，从 OP 面板共用的保存入口核对「女仆御币」16 项和「女仆附魔」11 项并提交，重启后检查实际弹数、扇形、速度、伤害和射击间隔。在副手保留多种附魔的同时，主手分别换上白板和带附魔的两种御币，检查每轮耐久、减速时长和多轮平均间隔。它还会在一颗弹幕飞行时改配置，核对下一轮的变化，并在同一张地图里对照十轮默认群攻、降低大群弹数、缩短寿命和关闭群攻时的弹幕数量。

`maid_correction.py` 检查默认关闭、同一位女仆在两种御币上切换未附魔、其他附魔、仅存储附魔和弹道修正，核对副手与背包隔离、四级边界、视线与敌我、移动目标、自定义转速、反向转弯、累计上限、零值与中途停用。它在同一专服内交替发射普通与修正弹幕，测量 96 只生物、每轮 32 发时的耗时、峰值和清场情况。加 `--miss` 可对照全部打空时相同的弹幕数量与寿命。加 `--check-release` 可复查剩余弹幕和引导对象。加 `--squad` 会复用同一专服，让 8 名女仆自行索敌、蓄力和射击，比较关闭修正、开启修正、减小转角及减少大群弹数时的表现。

`correction_load.py` 用 192 只生物比对弹道修正的选敌结果，并测量每批 32 次选敌的耗时。`gohei_load.py` 用 8 个模拟玩家和 96 只生物对照空闲、普通齐射和弹道修正 IV，记录服务端刻耗时、弹幕生成与移除数量。`maid_work_load.py` 让 24 只女仆同时取液装罐、烹饪和自动熔炼，核对产出和加载区块数。`maid_ai_load.py` 对比空闲、无作物、缺液源、不可达掉落物及隔墙警戒等场景。`maid_jobs_load.py` 覆盖收麦、无目标的日常工作、满盒、缺料烹饪和畜牧，可另测密集幼苗、地板下的水和找不到原料的自动熔炉。三个女仆压力脚本和行为频率测试可传入 `--lithium` 复测本地整合包里的 Lithium，需要本地清单含该依赖。压力脚本可传入 `--reference /绝对路径/TouhouLittleMaid-liequan-1.7.1+mc26.2.jar` 对照旧版。持续齐射默认使用固定方向，另用 `gohei_load.py --default-spread` 测量新版的默认散布。测试采用预加载的隔离场景，不包含真人联机的网络开销。`widecrops` 使用半径 64 格的密集幼苗，`widelights` 检查白天没有暗处的照明搜索。

`market_reload.py --sample` 会在临时世界里安装一个带新作物、饮品和菜谱的测试模组，修改示例数据包的五种标签，热重载后再卸载模组。测试记录原女仆身份、库存与厨帽选择。`furniture_lookup.py` 在同一台隔离服交替对照旧版与新版的家具查找，检查空场、仓库、增删家具和就近选座。

`mushroom_farm.py` 在沃土上测试红、棕蘑菇与两种菌落，调用农夫乐事自身的生长方法，核对剪刀和刀的收成、耐久与菌落留存。额外检查一格净空、满背包、星盘盒袋、数据包重载和重启。`maid_jobs_load.py --lithium --phases spore_ground colony_ground` 使用 16 名农场女仆，分别测试无沃土和持续收菇。持续收菇时测试每 100 刻触发一轮生长，记录先后成熟的菌落、采收次数和剩余库存。

`bucket_hands.py` 逐项打断取桶和装好后的动作，核对工作栏、原装备、原地改手、菜单、照片、魂符、墓碑、重启、两名女仆抢同一口锅，以及主人在取液时走开。加 `--client` 检查原生模型实际渲染并截图。配置好 Showcase 后加 `--ysm` 可在同一个客户端检查两种模型。

`bucket_load.py` 在预加载的平地测试 16 名收集者，主副手和普通背包占满，每只从三个潜影盒取空桶，每 64 刻补一个独立水源。每轮 512 刻预热，2048 刻记录主线程 CPU 和内存分配，结束后检查 640 个水桶、原装备、其他物品、掉落物与区块数。加 `--reference` 和原有洌泉 1.7.6 的本地 JAR 路径可做同场对照。

`liquid_supply.py` 检查收集者使用水和熔岩龙头、炼药锅、过滤、星盘、储罐、满包、中断与出水前重启。可用 `--lithium` 启用 Lithium。`--disable-lava` 禁用无限熔岩，`--standalone` 只保留必需依赖，`--row` 检查连续受阻、换源和打开狭窄入口后的恢复。`--switch` 检查任务与日程切换，覆盖主手、副手及背包取桶。`--terrain` 在 64 种地形上用真实导航核对站位筛选。

用 `maid_jobs_load.py --lithium --phases draw_idle draw_tap draw_blocked draw_sealed draw_room draw_yard draw_cauldron draw_door` 测 16 名带潜影盒的收集者。场景包括空地、通畅龙头、受阻龙头、封闭锅、密室、露天高墙、独立满锅和一格宽的入口。

用 `farm_routes.py --lithium` 检查同一块田分工、绕墙、台阶和低架，用 `maid_jobs_load.py --lithium --phases spore_ground colony_ground staggered_ground beds_ground` 测空地、集中成熟、错峰成熟和共享菇田。

`work_storage.py` 核对 512 组潜影盒取放、同种不同名物品、收纳袋的重量与顺序、试装回滚和取空槽位，测量从仅装空桶和已经装满的两种潜影盒取桶并试装水桶的开销。`cauldron_lookup.py` 在 2,048 个木桶的仓库里放置和拆除龙头，验证两个高度范围与两种搜索半径，覆盖断水、补水和跨区段取水。

`chore_sequence.py` 让四名女仆分别连续挤奶、喂牛、剪羊毛和采蜜，核对工具、动作间隔、耐久、原装备和产物。加 `--handoff` 在准备期间切走任务，过 40 刻再切回，检查中途没有消耗和重复产物。`herd_routes.py` 在 36 个不可达目标之外放一只可到达的动物，统计寻路次数。`work_reach.py`、`livestock_reach.py`、`furniture_reach.py` 检查隔墙操作和座位堵塞。`work_target_smoke.py` 检查工作目标切换。

`work_grip.py` 检查厨具磨损、抢占主手、满包、照片、魂符、墓碑与胶片的存取和重启。`utensils.py` 检查双面架位、临时占位、取油、盆盖、带油铲、借还途中换任务和重启。`kitchen_uninstall.py` 在实际借用的刀或锅铲还在手上时停服，从临时副本移除烹饪联动，连续两次读档检查 20 名厨师的身份、厨帽、原装备和盒内物资。原版会报告已移除的方块与方块实体。`tavern.py` 使用酒馆的实际落地和酿造计时，验证 1～6 级装瓶、重载、重启和多顶帽子穿插工作。`--intervene` 增加临时拆装龙头、瓶位受阻和开阀前后改品质。`--handoff` 还会在踩果、摆好瓶和开阀后切走任务，检查重新接手与重启时的原料、酒瓶和原装备。

`cooking_hands.py` 在同一隔离客户端核对盒袋取材、移走材料、下料、切菜、翻炒、主手实际装备和储罐接水。验证厨帽过滤开关、拿走满桶、归还后继续煮饭和原装备恢复。还会切换到农场，打开背包取走手中的种子，确认播种停止，补货后才继续。测试同时检查服务端交互时实际拿到的物品。将 `TLM_YSM_MODS` 指向含 Showcase 客户端和 Linux x64 服务端 JAR 的目录并加 `--ysm`，会在同一客户端先后核对公开默认模型和原生模型的手持物品。检查手部挂点真正提交的物品，另加 `--realtime 2` 可让每种模型以 20 TPS 连续完成两轮切菜和翻炒，中途不暂停、不打开背包。`work_actions.py` 用真实工作检查动作间隔、双手装备、临时取料回滚、锄头收麦补种、可可四面逐颗种植、连续装水，以及倒茶时换班、缺杯、满包时保留原装备、重载和重启。`stock_jobs.py` 还会核对副手剪刀、借用工具、最后一点耐久、一次灭火和满包受阻。

`field_tools.py` 检查清雪、切瓜、剪草、可可补种、甘蔗留根和收麦。`--vines` 增测酒馆三种葡萄和农产品标签的热重载。

`millstone.py` 用石磨物品放置完整九格磨盘，绑定驴，检查厨帽九格绑定、四向接近、库存星盘跨容器取料、整组 64 个小麦分批投料、按需磨粉、双产物、满包、两名女仆共用一台磨、隔墙、补充动力、闲逛途中补料和研磨中重载。支持撤料的森罗版本还会检查玩家同一刻取回并放回相同原料的情况。

默认使用联动整合包，可加 `--lithium`。`--standalone` 只加载本地编译用的森罗样本和必要依赖。加 `--client` 会在同一个测试世界里用一台隔离的 Xvfb 客户端逐格右键，核对中心坐标、配方、玩家和女仆的实际投料量，并截图检查手持切换。`kitchen_routes.py` 另测切菜、磨骨粉、下锅的连续备料。`addon_kitchen.py` 检查火锅附属石磨的实际投料量、干磨和湿磨产物。

`kitchen_tank.py` 检查 16 位厨师接取液体、原装备恢复和重启。`--edges` 检查双工单、厨具变化、途中补料和缺料，`--restart` 在同一刻保存手持空桶和满桶的两位厨师并检查恢复。`--milk` 覆盖喂食主人和中断，`--containers` 核对允许列表、自定义物品、流体不匹配和补货唤醒。`--containers --standalone` 只装基础依赖。`tavern.py --tank` 和 `addon_kitchen.py --tank` 各自检查酿酒、湿磨、返桶和液体守恒。`tank_transfer.py` 用七种临时注册的桶检查部分转移、未返回空桶、接口异常、提交后通知失败和正常操作。`kitchen_tank_upgrade.py` 让三位 1.7.11 厨师保留原有开关、过滤和余量升级，再保存重启。

验证较低依赖时，可给 `kitchen_tank.py --milk`、`kitchen_tank.py --containers` 和 `utensils.py` 加 `--minimal`，从工作样本中只选森罗物语。`tavern.py --minimal --tank` 再加酒馆，用威士忌和酒馆原有的葡萄酒检查六个品质。完整组合还会检查果园同原料配方的优先顺序和伏特加。`chef_screen.py` 复用同一位玩家和女仆，检查面板的默认品质和保存行为，再观察果盆投料、跳跃、每次压榨的液量和接汁结果。

`kitchen_water.py` 使用真实酒馆龙头和森罗厨具，检查水位、接水延时、库存星盘、伊吹瓢与烹饪用水的分配、换帽补货、不可达龙头、固定与随机动作间隔和出水前重启。可加 `--lithium`，用 `--standalone` 检查未装酒馆时的取水和翻炒，用 `--shelf` 检查四个方向的低架与窄过道。`maid_jobs_load.py --lithium --phases tap_dry tap_blocked tap_direct tap_bucket` 检查 16 名厨师在缺水、出水口受阻、汤锅直灌和装桶转运时的产量与服务器开销。加上 `wok_pantry` 可检查 16 名厨师从第四个潜影盒取油和锅铲，从收纳袋取鳕鱼，持续翻炒时的产量、工具、库存与开销。

`maid_jobs_load.py --lithium --audience` 用三名模拟观察者跟踪 16 名厨师，让其中两名从远处靠近再离开。每阶段从盒袋连续取料，核对出餐量、区块、实体跟踪和主手显示。测试分别统计原版装备广播中含主手的消息次数与实际序列化字节数，以及模组手持预览的发送次数与字段大小。统计不含进场快照、包头、压缩和重传。真实装备会同步给仍在跟踪实体的远处玩家。可用 `--reference` 指定 1.7.11 包作对照。计数用的 Mixin 只在这个用例启用，计时请用下面的命令。

`maid_jobs_load.py --lithium --observers` 使用相同的三名观察者与厨师站位，固定世界种子，不注入计数用的 Mixin。可配合 `--reference` 对照 1.7.11，比较有玩家跟踪时专服主线程的时间、临时分配及出餐数量。加 `--fixed-batch` 时每名厨师只领 12 份原料，每个阶段合计 192 份。主线程 CPU 时间和临时分配从第一刻开始统计，共 3,000 刻，结束时要求鱼和油都用完、工具仍在、全部出餐。墙钟分位数仍按后 2,400 刻统计。需要观察预热后的连续工作时，可再加 `--cycles 4`，在同一世界中复用三名观察者，按远离、靠近、再次远离的顺序重复四轮。普通工作对照也可以为 `--phases` 加上 `--fixed-seed`，使用同一平坦世界种子。

`kitchen_stock.py` 用 512 组打乱的名称、耐久、数量和盒内物品检查烹饪规划。按物品和组件的完全匹配核对总数与首次出现顺序，另测不同库存下制作和合并规划副本的开销。

`kitchen_index.py --lithium` 将自动选菜的候选与逐栈检查的结果逐条比对。另在同一服务端增加组合原料配方，替换标签，再移除数据包，检查带特定组件的材料与普通材料是否正确区分。

`spawn_rules.py --lithium` 在隔离专服中检查自然刷怪、妖精权重与维度黑名单。相同种子下比对随机选择与随机数消耗，在缓存预热后增加前置和后置监听器，检查增删、取消、刷怪表替换与极端权重。不带 `--lithium` 可检查原版集合。

`cooking_upgrade.py` 用 1.5.0 创建新世界，在米已入锅时保存，用新包完成烹饪并再次重启。`kitchen_water_upgrade.py` 使用 1.7.3 分别保存刚加水、已投米和已盖盖的汤锅，升级后核对原工单，再为其中两口锅增加龙头，检查直灌、装桶和无水三种情况下的库存、锅盖和原水位。`identity_smoke.py` 的升级用例也只在新建世界运行，默认读取本机 `.legacy/fabric-r194/a09758d8.jar.ref`，也可用 `--reference` 指定同摘要旧包。历史对照脚本可通过 `TLM_FORGE_REFERENCE` 指定本地 Forge 源码，默认使用 `.legacy/forge/`。常规构建和成品校验不需要旧仓库。

## 来源与许可

本项目在 Touhou Little Maid 的 Forge 1.20 分支 `8a3ac5e9` 和 TouhouLittleMaid-Tsumugi 的 26.2 分支 `2bfb864` 基础上独立维护。感谢 TartaricAcid、Sh1roCu 与各项目贡献者。保留[代码许可](fabric-port/LICENSE-MIT)、[资源许可](fabric-port/LICENSE-CC)和[第三方声明](fabric-port/src/main/resources/licenses/)。
