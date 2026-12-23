# AGENTS.md

## Language policy

- 默认使用简体中文回答。
- 除非我明确要求英文，否则不要切换英文叙述。
- 代码、命令、报错、API 名称保持原文，不要强行翻译。
- 提问澄清时也使用中文。

## Operating rules

- Work from the repo root.
- Treat committed files and the verified Gradle command baseline as source of truth.
- Keep changes repo-specific. Don't paste generic Java, Forge, or Gradle advice.
- Don't invent tooling. This repo has no dedicated lint or formatter Gradle task.
- Don't treat local ignored files as policy. `fabric-port/src/test` is gitignored.

## 磁盘空间与清理

- 大型构建、下载或批量测试前检查目标分区的可用空间和输出目录大小，长任务分批复查。空间不足以容纳下一批产物并留出安全余量时，先停止写入、清理并复查，不要等磁盘写满。
- **本机 `/tmp` 余量不足时，用户已明确长期授权直接运行以下现成脚本清理 Chromium 临时文件，无需再询问或等待用户处理。** 这是下述清理范围的特例，按脚本内置的归属、时间、文件身份和独占租约检查执行；保留该脚本，不扩大删除范围，不关闭用户程序。
  ```bash
  python3 -IBS "$HOME/项目/dsh工作区/TouhouLittleMaid-liequan/fabric-port/build/relieve-chromium-tmp-r73.py" --release
  ```
  执行后复查 `df -m /tmp /dev/shm fabric-port/build` 并重新通过原有空间预检，满足条件即继续当前任务。脚本缺失、执行失败或空间仍不足时，暂停构建和测试并报告，不提权、不改用通配符删除。
- 空间不足时，用户授权主动清理本任务已停用、可再生成且不再需要的临时文件，无需逐项询问。先定位空间不足的分区，优先回收该分区中的已核实副本；清理后复查可用空间，余量仍不足或无法核实时暂停构建和测试，不绕过预检。
- 每批测试结束或中断后，确认相关进程已退出，及时清理本任务产生且不再需要的临时实例、重复 JAR、解压缓存和冗余日志；交接前再检查一次。保留当前成品、必要的对照样本、测试工具和可复核的精简证据。
- 删除前核实绝对路径、归属和用途。不整目录清空 `fabric-port/build/`，不误删源码、未提交改动、用户实例或存档，不擅自清理全局缓存或其他项目；无法确认归属时保留并说明。
- 若 Bash、Gradle 或 JVM 在启动前报告 `ENOSPC`，先记录为宿主临时盘/共享内存写入失败，停止重试和提权；只有在确认绝对路径、归属、用途且不属于成品或必要证据后，才删除本任务副本，并在清理后复查进程、空间和保留清单。

## 智能体团队与成本控制

- 默认由主智能体直接处理。确需并行时，先规划分工，明确每位成员的职责、可写范围、依赖关系和验收标准，由主智能体统一集成验证。
- 分派前先查看已有成员，优先把相关任务、复查和后续修正交回原成员，复用上下文与缓存。不要按文件、步骤或轮次反复新建子代理。
- 新子代理冷启动成本高。只有现有成员无法承担且并行收益明确时，才按最小必要人数补充；禁止批量创建子代理或重复派发同一任务。

## Fabric 端口的自动化测试

- 不在用户桌面弹出游戏窗口。优先跑静态检查和纯专服测试；需要真实客户端时使用隔离的无头虚拟显示。显示不可用就停止客户端测试并说明，不回退到桌面。
- 同一次测试内，同身份、同模组组合优先复用客户端，按需断线重连。仅在冷启动、身份隔离、依赖组合变化或存档重启验证确有必要时重启对应一端。不要操作用户现有客户端、正式服或世界。

## 独立工程

- 当前仓库只开发《车万女仆：洌泉》（TouhouLittleMaid-liequan），主分支为 main。旧 Forge 工程及其 Git 历史保存在本机 `.legacy/forge/`。归档只用于对照，不从原远程同步或发布。
- 活动 Gradle 工程为 `fabric-port/`，根目录的 `./gradlew` 直接转发到该工程。使用 JDK 25、Minecraft 26.2、Fabric Loader 0.20.1。具体依赖以 `fabric-port/gradle.properties` 和 `fabric-port/build.gradle` 为准。
- `TouhouLittleMaid.FABRIC_ID` 用于加载器、配置和版本查询。`TouhouLittleMaid.MOD_ID` 保持为 `touhou_little_maid`，供存档、注册表、网络和资源使用。不得批量重命名旧标识。
- 只支持洌泉已有联动和中日英。客户端与服务端安装同一 JAR。版本号、标签和配置迁移见根目录 README.md。
- 禁止用 Gradle clean、Git clean、reset 或重新克隆覆盖工作区。不要把运行目录、密钥、存档、第三方模组和本地归档加入 Git。
- 构建前后执行磁盘预检。常规本机验证如下。

```sh
df -m /tmp /dev/shm fabric-port/build
du -sh fabric-port/build
sha256sum -c fabric-port/gradle/client-mods.sha256
./gradlew build --offline --no-daemon --console=plain --max-workers=4
python3 -B fabric-port/tools/verify_jar.py
```

- `fabric-port/src/test` 被忽略。Gradle 的 NO-SOURCE 不表示通过玩法测试。隔离专服、旧包升级和无头客户端用例见 README.md。
- Java 使用四空格缩进和 K&R 大括号。尽量保留现有导入顺序、非空约定和 Mixin 结构。日志携带上下文并避免输出密钥、用户请求内容和令牌。仅改动与任务相关的代码。
