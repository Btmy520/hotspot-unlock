# 5 GHz / 160 MHz 主信道选择修复（2026-10-19）

## 已修复的问题

- 旧 `ChannelStrategy::resolve` 把所有 5 GHz / 160 MHz 请求归入同一种自动策略，载荷固定下发完整候选块，丢弃明确选择。
- 新增 `Acs160MPrimary` 语义，经过规划和厂商过滤后只提交用户要求的主信道；不支持的主信道在修改设备前拒绝。
- Binder 复制配置后清除旧 ACS 限制，避免从指定模式返回自动时残留单信道限制。带宽与 ACS 设置异常不再吞掉。
- 删除编排层提前 stop；桥接层在配置构建成功后负责停止和启动。
- `orchestrator/verify.rs` 在启动后最多等待 20 秒，要求连续两次状态样本满足频段、带宽、明确主信道。改选、降宽、未知状态和启动未完成均不会报告成功。该核对不证明互联网可用、客户端协议或后续永不换信道。
- App 原本把所有退出码都标记为“执行成功”，实机发现退出码 1 仍带 `[OK]`。已按退出码选择成功/失败资源，非零明确显示失败。
- UI 默认选择自动；36/40/44/48 标记为主信道。说明 160 MHz 块覆盖 36～64、中心信道 50，整体跨越 DFS 范围；取消“UNII-1 DFS”错误标签。

## ADB 与 Root

配置/校验共用 `PrivilegeExecutor` 和 Binder 接口，不依赖 Root 专属命令。
普通 ADB 与 App 的 Shizuku 通道使用 UID 2000；KSU Root 使用 UID 0。
原有客户端实时 PHY 采集仍有独立的 Root 权限要求，与本轮信道功能无关。

## 实机与验证边界

设备 PHY120，国家码 CN，SELinux 保持 Enforcing。本批没有新增 SELinux 规则、修改国家码或安装系统模块。
电脑当前不连接该手机热点，测试时没有 Wi-Fi 客户端；本报告核对的是手机热点射频状态，不是电脑握手。
ADB 经 USB 连接。每次完整应用包含厂商适配器 routine 101；开始时仅调用旧桥的预实验未逐次运行此前置步骤，因此其 80 MHz 样本不能单独作为完整用例结论。

直接手动路径用于诊断：普通 ADB 下，`setChannel(40)` 请求 160 MHz 后为 40/20 MHz，65 秒后仍为 20 MHz；`setChannel(36)` 启动样本为 36/40 MHz。
因此正式实现保留 ACS，不使用直接手动路径静默牺牲带宽。

单候选 ACS 同样不保证固件执行指定主信道；当前软件可准确提交并核验，不宣称已经解决任意主信道与 160 MHz 同时锁定的问题。

## 完整用例实测（每次请求 160 MHz）

| 通道 | 请求主信道 | 启动后实际值 | 65 秒实际值 | 软件结果 |
|---|---|---|---|---|
| ADB UID 2000 | 自动 | 44 / 160 MHz | 44 / 160 MHz | 通过 |
| ADB UID 2000 | 36 | 44 / 160 MHz | 44 / 160 MHz | 明确失败，退出码 1 |
| ADB UID 2000 | 40 | 44 / 160 MHz | 44 / 160 MHz | 明确失败，退出码 1 |
| ADB UID 2000 | 44 | 44 / 160 MHz | 44 / 160 MHz | 通过 |
| ADB UID 2000 | 48 | 44 / 160 MHz | 44 / 160 MHz | 明确失败，退出码 1 |
| KSU Root UID 0 | 40 | 44 / 160 MHz | 44 / 160 MHz | 明确失败，退出码 1 |
| KSU Root UID 0 | 自动 | 44 / 160 MHz | 44 / 160 MHz | 通过 |

失败项首次采样发生在约 23 秒的有界核对结束后；成功项首次采样在约 5 秒。
请求 44 恰好与系统选择一致，不足以证明固件已支持可靠的强制锁定。
Root 自动模式同样完成 65 秒采样。

## 自动检查与构建

- Rust 单测 80 项、doctest 8 项通过；Clippy `--all-targets -- -D warnings` 通过。
- Java 实时卡片 22 项和权限/会话 27 项断言通过。
- ARM64 musl release 构建通过，核心 635,888 bytes，低于 800 KB 预算。
- Android 编译、APK 对齐及签名校验通过。已安装 APK 内的 core、bridge 与项目 assets 哈希一致。
- `cargo fmt --all -- --check` 仍被已有格式差异阻挡：对照上一批日志，忽略行号后 17 处降至 16 处，未新增格式差异。本批新模块及主要修改模块已格式化，未全仓重排旧修改。

## 主要实现文件

- `rust/wifi7core/src/domain/strategy.rs`：明确主信道策略。
- `rust/wifi7core/src/domain/profile.rs`：支持的 160 MHz 块校验。
- `rust/wifi7core/src/orchestrator/payload.rs`：收窄候选并拒绝被过滤的主信道。
- `rust/wifi7core/src/orchestrator/apply.rs`、`verify.rs`：提交顺序与实际结果核对。
- `binderbridge/.../Main.java`：清除旧限制，关键接口异常传播。
- `RadioConfig.java`、中英文资源：默认自动与主信道/DFS 术语修正。

## 构建标识


- wifi7core SHA-256：`9040aa08609d8a750391904b82853b775edf31bc9237a5f4787df3930d09d430`
- binderbridge.dex SHA-256：`eb09ce56856ec01fd2245eb0ee85adf7fd46fc2414fb33872ef5a10cfe668161`
- 已安装 APK SHA-256：`0bbfd042ade60373e8f360d54d515b321c31cc7f7491e122de5ec5821568fcf0`

## App 操作验证与恢复

最终 APK 内完成实际按钮链路：

- Shizuku 已连接，界面报告 UID 2000；选择主信道 40 后实际仍为 44/160 MHz。核心及控制台均明确显示失败，末行 `[!] Command failed (exit code: 1)`，按钮恢复可用，无命令超时。
- 切换 KSU Root，界面报告 UID 0；选择自动并点击应用后输出 `[OK] Verified radio: 5g / primary 44 / 160 MHz`，退出码 0。
- 恢复自动、5 GHz、160 MHz、WPA3、Wi-Fi 7 请求；持久化 `WifiConfigStoreSoftAp.xml` 的全部命名字段与测试前一致，差异列表为空。SSID 与密码没有改变，未将其写入本报告。
- 当前实测 44/160 MHz，与测试前相同；routine 值恢复为 -1，国家码仍为 CN，系统语言未变，SELinux 保持 Enforcing。
- App 保留 Root 已连接状态；本批临时设备探针已删除，正式 core/bridge 和修复版 APK 留在设备。

## 未解决的底层限制

本轮修复了“用户选择在软件中被丢弃”和“失败仍显示成功”，并完成双权限通道核验。
当前公开配置路径仍不能让该固件可靠地同时满足任意指定主信道与 160 MHz。
自动模式可用；明确选择必须以实测核对结果为准。任何后续底层强制选信道方案应单独制定计划，不能把此次结果宣传成已实现可靠的全信道锁定。
