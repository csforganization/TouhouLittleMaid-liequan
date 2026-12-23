# 车万女仆：洌泉

**TouhouLittleMaid-liequan** · [下载最新版本](https://github.com/csforganization/TouhouLittleMaid-liequan/releases/latest) · [版本记录](CHANGELOG.md)

洌泉独立维护的 Minecraft 26.2 Fabric 女仆模组。客户端和专服安装同一份 JAR。支持简体中文、繁体中文、日文和英文。联动范围限洌泉已有模组。

## 安装与升级

使用 Java 25、Fabric Loader 0.20.1、Fabric API 0.161.2+26.2 和 Forge Config API Port（Fabric）26.2.1。需要游戏内配置界面时可加装 Mod Menu 与 Cloth Config。

1. 停服并退出客户端，备份世界、配置与外部模型包。先在世界副本上验证。
2. 从每一端移走旧女仆 JAR，安装 `fabric-port/build/libs/` 中唯一的 `TouhouLittleMaid-liequan-<版本>.jar`。两端须使用相同 SHA-256。[版本记录](CHANGELOG.md)列出已验收的文件。
3. 首次启动生成独立配置。旧文件和密钥不会被自动导入。需要沿用旧设置时，在停服或退出游戏后按下表选择性迁移，保留原件。

| 原位置 | 新位置 |
| --- | --- |
| `config/touhou_little_maid-common.toml` | `config/touhoulittlemaid-liequan-common.toml` |
| `config/touhou_little_maid-server.toml` | `config/touhoulittlemaid-liequan-server.toml` |
| `config/touhou_little_maid/sites/` | `config/touhoulittlemaid-liequan/sites/` |
| `config/touhou_little_maid/settings/` | `config/touhoulittlemaid-liequan/settings/` |
| `config/touhou_little_maid/skills/` | `config/touhoulittlemaid-liequan/skills/` |
| 游戏目录下的 `tlm_custom_pack/` | `config/touhoulittlemaid-liequan/packs/` |

多人游戏的 LLM 使用游戏服务端的 `sites/llm.json`，密钥留在服务端。外部模型、声音和人设按使用端部署，内置默认包会自动解压。下载缓存改用 `config/touhoulittlemaid-liequan/downloads/`，可重新生成。

Fabric 模组 ID 为 `touhoulittlemaid-liequan`。旧 ID `touhou_little_maid` 的模组与本版互斥。声明了旧模组依赖的扩展需要单独适配。方块、物品、实体、附加数据、资源、数据包和网络仍使用 `touhou_little_maid` 命名空间，原有召唤指令和模型 ID 保持有效。旧 Forge 世界或其他来源的世界需要另行验证。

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

Linux 实测需要 Python 3、JDK 25、已缓存的 Loom 运行库及开发者已同意的 `fabric-port/run/eula.txt`。按 [AGENTS.md](AGENTS.md) 逐批检查空间和回收临时实例。专服仅监听回环地址。客户端另需 Xvfb、xauth、Mesa 和游戏资源，禁止回退到桌面。

```sh
python3 -Bu fabric-port/tools/regression.py server --jobs 2
python3 -Bu fabric-port/tools/identity_smoke.py
python3 -Bu fabric-port/tools/compat_smoke.py --client
python3 -Bu fabric-port/tools/admin_smoke.py
python3 -Bu fabric-port/tools/llm_smoke.py
```

升级用例只在新建世界运行，默认读取本机 `.legacy/fabric-r194/a09758d8.jar.ref`，也可用 `--reference` 指定同摘要旧包。历史对照脚本可通过 `TLM_FORGE_REFERENCE` 指定本地 Forge 源码，默认使用 `.legacy/forge/`。常规构建和成品校验不需要旧仓库。

## 来源与许可

本项目在 Touhou Little Maid 的 Forge 1.20 分支 `8a3ac5e9` 和 TouhouLittleMaid-Tsumugi 的 26.2 分支 `2bfb864` 基础上独立维护。感谢 TartaricAcid、Sh1roCu 与各项目贡献者。保留[代码许可](fabric-port/LICENSE-MIT)、[资源许可](fabric-port/LICENSE-CC)和[第三方声明](fabric-port/src/main/resources/licenses/)。
