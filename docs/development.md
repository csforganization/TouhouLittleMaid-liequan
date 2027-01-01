# 构建、发布与隔离验证

[返回项目首页](../README.md) · [构建与发布](#构建与发布) · [隔离验证](#隔离验证) · [迁移回归](#旧世界与载体) · [联动与压力测试](#联动与压力测试) · [用例说明](#用例说明)

以下命令均从仓库根目录运行。安装成品请直接看[玩家安装说明](installation.md)。

## 构建与发布

活动工程在 [fabric-port](../fabric-port/)，根目录包装脚本直接调用该工程。版本来自 [gradle.properties](../fabric-port/gradle.properties)。修改 `mod_version` 的主、次、修订号分别对应不兼容变更、兼容功能和修复。构建自动追加 `+mc<minecraft_version>`。主分支为 `main`，发布标签使用 `v<完整版本>`。每次发布先归档旧成品，再构建、验收、更新版本记录并打标签。

在 `fabric-port/libs/client-mods/` 放入[校验清单](../fabric-port/gradle/client-mods.sha256)指定的 9 个本地依赖。两个 NightConfig JAR 来自 Forge Config API Port 的嵌套库。农夫乐事使用 26.2-3.6.26+refabricated，森罗物语使用 1.6.0.1-fabric+mc26.2，按清单给副本命名。构建也可传入 `-PclientModsDir=/绝对路径`。测试默认读取上述本地目录。

```sh
sha256sum -c fabric-port/gradle/client-mods.sha256
./gradlew build --no-daemon --console=plain --max-workers=4
python3 -B fabric-port/tools/verify_jar.py
```

依赖已缓存时可加 `--offline`。只分发通用成品。源码包、测试工具、第三方模组、运行配置和世界均不随包安装。工作区的 `fabric-port/build/` 还存放测试工具和历史证据，禁止整体清空。

## 隔离验证

构建后运行 `python3 -B fabric-port/tools/check_garage_kit.py` 可在独立 JVM 内验证手办和雕像的底座、图标范围及资源重载。追加 `--before /旧版路径/旧包.jar` 可用修复前的包复现图集绘制错误，并对照正常加载时的顶点输出。该检查不启动游戏，也不需要图形设备。

Linux 实测需要 Python 3、JDK 25、已缓存的 Loom 运行库及开发者已同意的 `fabric-port/run/eula.txt`。按 [AGENTS.md](../AGENTS.md) 逐批检查空间和回收临时实例。临时实例默认位于 `fabric-port/build/`。批量测试可将 `TLM_TEST_DIRECTORY` 指向当前用户专用且权限为 `0700` 的现有绝对目录，单独检查该分区的空间。专服仅监听回环地址。客户端另需 Xvfb、xauth、Mesa 和游戏资源，禁止回退到桌面。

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

### 女仆工作、游戏与修补

下面的用例运行当前构建。升级测试需要本地 1.7.12 正式包，Clumps 和球韵测试各自接收一份本地依赖。可选模组只复制到对应的临时实例。

```sh
python3 -Bu fabric-port/tools/ranged_impact_smoke.py --players
python3 -Bu fabric-port/tools/snow_follow.py
python3 -Bu fabric-port/tools/activity_rewards.py
python3 -Bu fabric-port/tools/chore_sequence.py --handoff
python3 -Bu fabric-port/tools/sickle.py --baseline
python3 -Bu fabric-port/tools/fishing_ai.py
python3 -Bu fabric-port/tools/inventory_recovery.py
python3 -Bu fabric-port/tools/picnic_meal.py
python3 -Bu fabric-port/tools/picnic_smoke.py
python3 -Bu fabric-port/tools/picnic_wither.py
python3 -Bu fabric-port/tools/mending_upgrade.py --reference /绝对路径/TouhouLittleMaid-liequan-1.7.12+mc26.2.jar
python3 -Bu fabric-port/tools/clumps.py /绝对路径/Clumps-fabric-26.2-26.2.1.jar
python3 -Bu fabric-port/tools/sports_rewards.py /绝对路径/Rhythm-of-the-Racket-liequan-1.1.0-beta.3-mc26.2-fabric.jar
python3 -Bu fabric-port/tools/sports_rewards.py /绝对路径/Rhythm-of-the-Racket-liequan-1.1.0-beta.3-mc26.2-fabric.jar --xiangqi
python3 -Bu fabric-port/tools/board_ai_live.py
python3 -Bu fabric-port/tools/board_smoke.py
python3 -Bu fabric-port/tools/compat_smoke.py --menu-only
```

- 雪球测试检查出手高度、移动时自撞、近距离、积雪、意外击中生物和主人。省略 `--players` 可仅运行专服场景。
- `snow_follow.py` 在隔离专服以正常速度跑 8 条路线。普通平地、寒冷裸地和暖区积雪作对照，另测雪原薄雪步行及疾跑、四层雪、八层雪和厚薄交替。每条路线先站 40 刻、赶路 320 刻、再停 180 刻，检查停步、瞬移、赶路中投球和停稳后恢复游戏。另测女仆瞄准后收到行走目标的那一刻，确认取消投球会保留路径且不结算奖励。
- `activity_rewards.py` 在每次抽取后推进 1200 刻好感计时，抽样 4800 次，检查默认概率、三种面值、拾取换算和未中奖时的冷却。另将好感概率设为 100%，模拟一小时，8 名每秒工作并游戏的女仆各判定 60 次，每 5 分钟玩一次的判定 12 次，空等的为 0 次。用实际女仆刻检查第 1199 刻不能重复抽取、第 1200 刻无动作不发奖，以及 1 秒间隔下第 0、5、10、20 刻连续取水只判定两次。另查不同女仆、换任务、拾取与溢出、好感升级、重启保留冷却、到期后空等 1200 刻不积攒机会。
- `task_smoke.py` 复用同一位主人和女仆。各用例开始前仅在测试存档中清零奖励冷却，设 3600 秒间隔、100% 好感概率，检查连续工作和打雪仗。没有治疗需求、无效饮品、棋局等待、空弩和未击杀的弹幕不会触发额外奖励。`board_ai_live.py` 检查三种棋等待 440 刻后好感不变、落子增加一次，`board_smoke.py` 关闭额外奖励后检查原有胜负结算。
- `chore_sequence.py --handoff` 检查中断和恢复后的四种工作，按实际动作时刻和 3 秒间隔逐刻比对好感。`sickle.py --baseline` 检查家园和跟随两种模式下挥镰收割 25 株。`fishing_ai.py` 区分抛竿与收获。`cooking.py` 核对 13 位厨师的过程奖励，其中米饭和茶在投料后、满包等待时、重启及出餐后分别检查。`hanetsuki.py --minimal` 根据实际发球、回球和击球者核对每位女仆的间隔。
- `inventory_recovery.py` 用默认配置推进 72000 个女仆刻，核对 180 次修补间隔、2～4 点耐久与实际扣费。另用自定义配置逐轮检查修补的槽位、修复量、经验消耗、工作借用和正在使用的装备。`mending_upgrade.py` 让旧包创建世界，换包后复查同一位女仆、普通背包、饰品和旧配置，再关闭定时修补重启。
- `picnic_smoke.py` 复用两个无头客户端。用 6 个命名紫水晶碎片模拟旧篮中已失去食物属性的物品，和 7 个烤马铃薯一起右键取半，核对原格、背包、重新开篮、部分 Shift 转移、满包重试和拒绝新放入非食物。再用带名称、描述、自定义数据和模型设置的篮子，检查拆中心保留第 6 槽的 3 根胡萝卜，取空后拆角落得到空篮，以及多人取放、重启、稀疏格位和满篮。
- `picnic_meal.py` 在专服让女仆吃掉 4 个苹果，重启后用 TNT 拆垫，检查只掉落一个带原标识的篮子，内含剩下的 7 个苹果，并确认没有带回无关的修理费用组件。
- `picnic_wither.py` 让真实凋灵受伤，精确推进至第 19、20 刻。分别测试先破坏角落和先破坏中心，核对一个具名篮、第 1 格的 4 个面包、第 7 格的 2 片西瓜及重启后的掉落实体 UUID。另测生物破坏、方块掉落、相邻结构、孤立边块、命令移除、战利品查询、自定义掉落表和空表。
- `clumps.py` 检查混合与同面值合并、取消拾取、修补扣费、部分拾取、死亡大额掉落首次分组、合并和重启。Clumps 26.2.1 由条件 Mixin 对接。无 Clumps 时由 `inventory_recovery.py` 检查原版合并经验球。
- `settings_screen.py` 与 `maid_panel.py` 分别检查 Cloth 和原版对话框的服务端权限、数值边界、保存和撤权。`compat_smoke.py --client` 和 `--menu-only` 覆盖有无 Cloth 时的联机个人设置。

联动模组在服务端主线程确认一次有效动作后，调用 [MaidActivityRewards](../fabric-port/src/main/java/com/github/tartaricacid/touhoulittlemaid/api/MaidActivityRewards.java) 的 `onWork(EntityMaid)` 或 `onPlay(EntityMaid)` 一次。选中任务、播放动画、等待或尝试失败时不调用。调用方无需计时或补发回调。女仆本体在两个入口共用的判定逻辑中检查冷却、抽取 P 点和好感奖励。每位女仆的剩余间隔随 `FavorabilityManagerCounter.ActivityReward` 存档，计时归零时不执行抽取。

方庭球韵联测覆盖连续发球、台球击球、无效动作、紧接工作及 UUID 回调。加 `--xiangqi` 后在球韵象棋桌上检查入座、等待、超时未落子和重开后的四手棋。女仆执红，两次落子都在 1200 刻内，预期只有第一手能触发奖励。球韵 beta.2 会上报超时未落子的回合，联测使用修正后的 beta.3（`f0930f83`）和 beta.4（`6d02756a`）。

### 原版外观与 Showcase

`vanilla_smoke.py` 在同一无头客户端检查旧设置清除、原版外观、物品组件、资源包启用和移除。验证 YSM 时，将 `TLM_YSM_MODS` 指向含 Showcase 客户端和 Linux x64 专服 JAR 的目录，使用隔离测试世界运行以下用例。

```sh
python3 -Bu fabric-port/tools/ysm_maid.py
python3 -Bu fabric-port/tools/ysm_revival.py
python3 -Bu fabric-port/tools/ysm_revival.py --upgrade-from "/path/to/TouhouLittleMaid-liequan-1.7.8+mc26.2.jar"
python3 -Bu fabric-port/tools/ysm_revival.py --recover-from "/path/to/TouhouLittleMaid-liequan-1.7.8+mc26.2.jar"
python3 -Bu fabric-port/tools/ysm_revival.py --recover-from "/path/to/TouhouLittleMaid-liequan-1.7.8+mc26.2.jar" --offline-op
```

`ysm_maid.py` 检查管理员预览、档案更新、撤下、引用与权限变化。`ysm_revival.py` 用实际伤害、墓碑、胶片、两种复活方式和模型界面的「本地」「公开」按钮核对外观。加 `--observer` 会在主人退出、专服重启后用无缓存的访客客户端核对公开模型、材质与编辑权限。两个升级用例分别在旧墓碑尚未领取、旧神龛复活后公开已失败的时点更换女仆包，检查旧世界和原外观能否继续使用。`--recover-from` 加 `--offline-op` 会让另一位 OP 召回未加载的女仆，再加载原区块并让主人上线，检查女仆数量、归属、物品和公开权限。

### 旧世界与载体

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

`maid_table.py` 仅在临时目录创建独立位置表和管理档案，故意触发 9 次文件系统写入失败。脚本要求错误仅来自预期的两张表，并核对恢复后正常保存、关服等待、重读结果及未改动表不重写。测试环境以外看到相同的错误时，请按[保存与恢复说明](legacy-migration.md#遇到警告时保留原件)检查。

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

### 寻路、档案与内存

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

## 联动与压力测试

联动测试使用本机的整合包与模组副本。可设置 `TLM_SAMPLE_MODS` 指定模组目录，配合 `TLM_MRPACK` 指定整合包，或用 `TLM_CFS_MANIFEST` 指向已安装整合包的 `cfs-modpack.json`。后者优先，按清单中的文件名和 SHA-256 核验。测试依赖只复制到临时目录。需要客户端联动时，`TLM_SAMPLE_CLIENT_MODS` 指向与清单匹配的客户端模组目录。

在 Loader 0.19.3、Fabric API 0.154.0+26.2、Forge Config API Port 26.2.1 的隔离专服上，1.7.12 验证了主手和储罐、养殖、厨房库存、森罗厨具架和油壶、牛奶治疗、果盆与酒桶，还用森罗物语 1.6.0.1 验证了石磨。可用 `TLM_TEST_LOADER=0.19.3 TLM_TEST_FABRIC_API=0.154.0+26.2` 配合对应的精简用例复测。

此前用 Loader 0.19.3 和 Fabric API 0.154.2+26.2 验证了御币、OP 面板、寻路、基础镰刀和精简羽球组合。`hanetsuki.py --minimal` 配合本地构建清单中的农夫乐事及整合包中的新年乐事使用。完整的 14 个工作联动模组中，有些版本要求 Loader 至少 0.19.5 或 Fabric API 至少 0.161.0+26.2。该组合的农场、盒袋取料和羽球测试已在这两项版本上通过。安装时按选用的联动模组各自的依赖要求搭配。

按需要选取下面的命令。每个用例的环境要求和检查范围见[用例说明](#用例说明)。

### 农场与取液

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
```

### 厨房、酒馆与储罐

```sh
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
```

### 库存与日常工作

```sh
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
```

### 厨具、菜单与搜索

```sh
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
```

### 重载、寻路与工作频率

```sh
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
```

### 羽球、移动与负载

```sh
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
```

### 战斗、御币与祭坛

```sh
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
```

### 管理、召回与升级

```sh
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

## 用例说明

### 御币与弹幕

`gohei_hud.py` 使用 Pillow 检查无头客户端截图。测试专服临时将间隔拉长到 100 刻，逐段核对准星和物品图标的进度，并验证换手、近战、打开背包、切换视角、隐藏界面及缺 P 的表现。`correction_debug.py` 使用默认 10 刻间隔，验证 F3 判定范围、轨迹转向与命中、第一人称裁剪、隐藏与淡出、多重射击、跨维度清理、轨迹上限和冷却共存。两个脚本都需要 Pillow。额外运行 `correction_debug.py --default-spread` 可在默认 1° 散布下检查实际飞行方向与调试显示。

`maid_ai_load.py --latency` 只在隔离测试启用逐刻诊断。它会记录用时达到 50 毫秒的刻，比较实际用时、主线程 CPU 时间和同一窗口的 JVM 垃圾回收计数。若期间发生世界保存，还会单独记录保存用时。测量结束后才输出记录。诊断本身有开销，不和普通跑分混算。

`maid_volley.py` 核对两种女仆御币在单目标、群怪、混合怪群、遮挡与距离边界下的发数、耐久、伤害，另用实际射击 AI 连续计时。传入 `--original` 和原项目 1.0.24 的 JAR 路径可在同一套场景里复核原包。

`maid_tuning.py` 用旧配置启动隔离服，从 OP 面板共用的保存入口核对「女仆御币」16 项和「女仆附魔」11 项并提交，重启后检查实际弹数、扇形、速度、伤害和射击间隔。在副手保留多种附魔的同时，主手分别换上白板和带附魔的两种御币，检查每轮耐久、减速时长和多轮平均间隔。它还会在一颗弹幕飞行时改配置，核对下一轮的变化，并在同一张地图里对照十轮默认群攻、降低大群弹数、缩短寿命和关闭群攻时的弹幕数量。

`maid_correction.py` 检查默认关闭、同一位女仆在两种御币上切换未附魔、其他附魔、仅存储附魔和弹道修正，核对副手与背包隔离、四级边界、视线与敌我、移动目标、自定义转速、反向转弯、累计上限、零值与中途停用。它在同一专服内交替发射普通与修正弹幕，测量 96 只生物、每轮 32 发时的耗时、峰值和清场情况。加 `--miss` 可对照全部打空时相同的弹幕数量与寿命。加 `--check-release` 可复查剩余弹幕和引导对象。加 `--squad` 会复用同一专服，让 8 名女仆自行索敌、蓄力和射击，比较关闭修正、开启修正、减小转角及减少大群弹数时的表现。

`correction_load.py` 用 192 只生物比对弹道修正的选敌结果，并测量每批 32 次选敌的耗时。`gohei_load.py` 用 8 个模拟玩家和 96 只生物对照空闲、普通齐射和弹道修正 IV，记录服务端刻耗时、弹幕生成与移除数量。`maid_work_load.py` 让 24 只女仆同时取液装罐、烹饪和自动熔炼，核对产出和加载区块数。`maid_ai_load.py` 对比空闲、无作物、缺液源、不可达掉落物及隔墙警戒等场景。`maid_jobs_load.py` 覆盖收麦、无目标的日常工作、满盒、缺料烹饪和畜牧，可另测密集幼苗、地板下的水和找不到原料的自动熔炉。三个女仆压力脚本和行为频率测试可传入 `--lithium` 复测本地整合包里的 Lithium，需要本地清单含该依赖。压力脚本可传入 `--reference /绝对路径/TouhouLittleMaid-liequan-1.7.1+mc26.2.jar` 对照旧版。持续齐射默认使用固定方向，另用 `gohei_load.py --default-spread` 测量新版的默认散布。测试采用预加载的隔离场景，不包含真人联机的网络开销。`widecrops` 使用半径 64 格的密集幼苗，`widelights` 检查白天没有暗处的照明搜索。

### 配方与工作流程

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

### 厨房与供水

`millstone.py` 用石磨物品放置完整九格磨盘，绑定驴，检查厨帽九格绑定、四向接近、库存星盘跨容器取料、整组 64 个小麦分批投料、按需磨粉、双产物、满包、两名女仆共用一台磨、隔墙、补充动力、闲逛途中补料和研磨中重载。支持撤料的森罗版本还会检查玩家同一刻取回并放回相同原料的情况。

默认使用联动整合包，可加 `--lithium`。`--standalone` 只加载本地编译用的森罗样本和必要依赖。加 `--client` 会在同一个测试世界里用一台隔离的 Xvfb 客户端逐格右键，核对中心坐标、配方、玩家和女仆的实际投料量，并截图检查手持切换。`kitchen_routes.py` 另测切菜、磨骨粉、下锅的连续备料。`addon_kitchen.py` 检查火锅附属石磨的实际投料量、干磨和湿磨产物。

`kitchen_tank.py` 检查 16 位厨师接取液体、原装备恢复和重启。`--edges` 检查双工单、厨具变化、途中补料和缺料，`--restart` 在同一刻保存手持空桶和满桶的两位厨师并检查恢复。`--milk` 覆盖喂食主人和中断，`--containers` 核对允许列表、自定义物品、流体不匹配和补货唤醒。`--containers --standalone` 只装基础依赖。`tavern.py --tank` 和 `addon_kitchen.py --tank` 各自检查酿酒、湿磨、返桶和液体守恒。`tank_transfer.py` 用七种临时注册的桶检查部分转移、未返回空桶、接口异常、提交后通知失败和正常操作。`kitchen_tank_upgrade.py` 让三位 1.7.11 厨师保留原有开关、过滤和余量升级，再保存重启。

验证较低依赖时，可给 `kitchen_tank.py --milk`、`kitchen_tank.py --containers` 和 `utensils.py` 加 `--minimal`，从工作样本中只选森罗物语。`tavern.py --minimal --tank` 再加酒馆，用威士忌和酒馆原有的葡萄酒检查六个品质。完整组合还会检查果园同原料配方的优先顺序和伏特加。`chef_screen.py` 复用同一位玩家和女仆，检查面板的默认品质和保存行为，再观察果盆投料、跳跃、每次压榨的液量和接汁结果。

`kitchen_water.py` 使用真实酒馆龙头和森罗厨具，检查水位、接水延时、库存星盘、伊吹瓢与烹饪用水的分配、换帽补货、不可达龙头、固定与随机动作间隔和出水前重启。可加 `--lithium`，用 `--standalone` 检查未装酒馆时的取水和翻炒，用 `--shelf` 检查四个方向的低架与窄过道。`maid_jobs_load.py --lithium --phases tap_dry tap_blocked tap_direct tap_bucket` 检查 16 名厨师在缺水、出水口受阻、汤锅直灌和装桶转运时的产量与服务器开销。加上 `wok_pantry` 可检查 16 名厨师从第四个潜影盒取油和锅铲，从收纳袋取鳕鱼，持续翻炒时的产量、工具、库存与开销。

### 负载与历史对照

`maid_jobs_load.py --lithium --audience` 用三名模拟观察者跟踪 16 名厨师，让其中两名从远处靠近再离开。每阶段从盒袋连续取料，核对出餐量、区块、实体跟踪和主手显示。测试分别统计原版装备广播中含主手的消息次数与实际序列化字节数，以及模组手持预览的发送次数与字段大小。统计不含进场快照、包头、压缩和重传。真实装备会同步给仍在跟踪实体的远处玩家。可用 `--reference` 指定 1.7.11 包作对照。计数用的 Mixin 只在这个用例启用，计时请用下面的命令。

`maid_jobs_load.py --lithium --observers` 使用相同的三名观察者与厨师站位，固定世界种子，不注入计数用的 Mixin。可配合 `--reference` 对照 1.7.11，比较有玩家跟踪时专服主线程的时间、临时分配及出餐数量。加 `--fixed-batch` 时每名厨师只领 12 份原料，每个阶段合计 192 份。主线程 CPU 时间和临时分配从第一刻开始统计，共 3,000 刻，结束时要求鱼和油都用完、工具仍在、全部出餐。墙钟分位数仍按后 2,400 刻统计。需要观察预热后的连续工作时，可再加 `--cycles 4`，在同一世界中复用三名观察者，按远离、靠近、再次远离的顺序重复四轮。普通工作对照也可以为 `--phases` 加上 `--fixed-seed`，使用同一平坦世界种子。

`kitchen_stock.py` 用 512 组打乱的名称、耐久、数量和盒内物品检查烹饪规划。按物品和组件的完全匹配核对总数与首次出现顺序，另测不同库存下制作和合并规划副本的开销。

`kitchen_index.py --lithium` 将自动选菜的候选与逐栈检查的结果逐条比对。另在同一服务端增加组合原料配方，替换标签，再移除数据包，检查带特定组件的材料与普通材料是否正确区分。

`spawn_rules.py --lithium` 在隔离专服中检查自然刷怪、妖精权重与维度黑名单。相同种子下比对随机选择与随机数消耗，在缓存预热后增加前置和后置监听器，检查增删、取消、刷怪表替换与极端权重。不带 `--lithium` 可检查原版集合。

`cooking_upgrade.py` 用 1.5.0 创建新世界，在米已入锅时保存，用新包完成烹饪并再次重启。`kitchen_water_upgrade.py` 使用 1.7.3 分别保存刚加水、已投米和已盖盖的汤锅，升级后核对原工单，再为其中两口锅增加龙头，检查直灌、装桶和无水三种情况下的库存、锅盖和原水位。`identity_smoke.py` 的升级用例也只在新建世界运行，默认读取本机 `.legacy/fabric-r194/a09758d8.jar.ref`，也可用 `--reference` 指定同摘要旧包。历史对照脚本可通过 `TLM_FORGE_REFERENCE` 指定本地 Forge 源码，默认使用 `.legacy/forge/`。常规构建和成品校验不需要旧仓库。
