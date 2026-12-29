# 安装、升级与配置

[返回项目首页](../README.md) · [旧服迁移](legacy-migration.md) · [版本记录](../CHANGELOG.md) · [服主设置](admin.md)

## 安装与升级

> **原项目 Fabric 1.0.24+mc26.2 专服默认按需迁移。** 先停服做完整冷备，在副本中替换原女仆包，按正常方式启动。旧女仆、墓碑和掉落物随实体加载处理，物品在背包同步、开箱等时机转换。默认不会遍历地图或离线玩家。需要提前盘点全部已保存区块和载体时，可选用同一 JAR 的全量预检。详见[旧服迁移指南](legacy-migration.md)。

选择 Minecraft 26.2 的 Fabric 版本。以下是本模组的最低要求。其他模组可能要求更高版本，请一并核对。

| 环境或依赖 | 最低版本 | 本版构建使用 |
| --- | --- | --- |
| Java | 25 | 25 |
| [Fabric Loader](https://fabricmc.net/use/installer/) | 0.19.3 | 0.20.1 |
| [Fabric API](https://modrinth.com/mod/fabric-api) | 0.154.0 | 0.161.2+26.2 |
| [Forge Config API Port](https://modrinth.com/mod/forge-config-api-port)（Fabric 版） | 26.2.1 | 26.2.1 |

客户端可加装 Mod Menu 与 Cloth Config 使用游戏内配置界面。如果另一个模组已经内置满足版本要求的依赖，Fabric 也可以使用内置副本。

### 配置迁移表

1. 停服并退出客户端，备份世界、配置与外部模型包。先在世界副本上验证。
2. 从每一端移走旧女仆 JAR，把[发布页](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/latest)的通用 JAR 放进各自的 `mods/`。自行构建时，成品在 `fabric-port/build/libs/`。带 `[车万女仆：洌泉]` 前缀的文件和原名文件只留一份。两端的 SHA-256 必须一致，校验值见[版本记录](../CHANGELOG.md)。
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

## 旧版本和缺失的模组

从 1.7.10 起，史莱姆、岩浆怪、经验球、不死图腾和附魔之瓶使用原版或玩家所选资源包的外观。四个替换选项及「原版设置」分类已删除。升级洌泉时，Forge Config API Port 会移除通用配置中过时的 `[vanilla]` 段，首次启动可能会提示校正配置。无需删除整个配置文件。模组自己的 P 点和史莱姆椅子仍可正常使用。

Fabric 模组 ID 为 `touhoulittlemaid-liequan`。旧 ID `touhou_little_maid` 的模组与本版互斥。声明了旧模组依赖的扩展需要单独适配。方块、物品、实体、附加数据、资源、数据包和网络仍使用 `touhou_little_maid` 命名空间，原有召唤指令和模型 ID 保持有效。旧 Forge 世界或其他来源的世界需要另行验证。

从原项目首次迁入时，无法安全转换的旧载体不消耗，受损女仆和墓碑保留原数据等待恢复依赖。已迁入洌泉的普通背包在后续读档时会按槽位清洗无法再解析的模组物品、损坏的组件和嵌套容器内容。主背包、饰品栏、任务栏、隐藏栏、熔炉背包、储罐背包、工作台模板和正在使用的物品都走同一套恢复逻辑。删除联动模组后，失效槽位置空，其他有效物品保留原槽号，世界可以继续保存和重启。正在烹饪的原料失效时会放弃对应工单，旧厨帽仍可打开并重新选菜。该保护会丢弃无法安全恢复的物品和流体，不能恢复已被删除模组定义的内容。

洌泉启动时会检查联动模组提供的接口。缺少可选模组或接口不匹配时，对应工作可能不可用，或只保留基础功能。镰刀已分别用森罗物语 1.6.0.1 和 1.7.0.4 验证。游戏中的配方和功能以实际安装的联动与数据包为准。

## 拼音搜索

客户端装有并启用 **Just Enough Characters（通用拼音搜索，JECh）** 时，厨帽、归影铃、OP 设置、女仆管理、模型和资源包列表可用全拼或首字母搜索。例如在厨帽搜索框输入 `mianbao` 或 `mb` 查找面包。未启用 JECh 或其搜索接口不可用时，仍可输入原文或 ID。专服无需安装 JECh。

女仆管理里的名字搜索由客户端匹配。首次打开按需要接收去重后的名字，输入时分帧查找，停顿后再提交筛选。专服复核权限与当前名录，按页返回结果。名字和主人相同的女仆仍可用 UUID 区分。
