# hotspot unlock — 架构落地映射（Rust 重写版）

本文档是 [`REWRITE_ANALYSIS.md`](./REWRITE_ANALYSIS.md) 第五节 Clean Architecture 蓝图的**落地实现对照**。阅读顺序建议：先蓝图后本文。

---

## 一、蓝图四层 ↔ 代码模块映射

```text
┌────────────────────────────────────────────────────────────────────┐
│ 1. 表现层 (Presentation)                                            │
│    app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java        │
│    - 仅做视图渲染与交互转发                                         │
│    - 状态消费：wifi7core status --json → JSONObject → 资源映射      │
└──────────────────────────────▲─────────────────────────────────────┘
                               │ JSON (status) / CLI 字符串 (apply)
┌──────────────────────────────▼─────────────────────────────────────┐
│ 2. 领域层 (Domain)        rust/wifi7core/src/domain/               │
│    band.rs       Band 频段枚举（AOSP ID / 别名解析 / 频率互逆换算） │
│    bandwidth.rs  Bandwidth 频宽枚举（AOSP ID / PHY 速率表）         │
│    security.rs   Security 加密枚举（AOSP ID / 口令合规）            │
│    channel.rs    const 信道数据表（UNII-1/2A/3、PSC）               │
│    strategy.rs   ChannelStrategy ACS 策略纯函数推导                 │
│    planner.rs    ChannelPlanner 基础信道集规划                      │
│    profile.rs    RadioProfile 聚合 + WIDTH_MATRIX 校验矩阵          │
│    ※ 零平台依赖，cargo test 全覆盖                                  │
└──────────────────────────────▲─────────────────────────────────────┘
                               │ 调用抽象接口
┌──────────────────────────────▼─────────────────────────────────────┐
│ 3. 编排层 (Orchestration) rust/wifi7core/src/orchestrator/         │
│    apply.rs    ApplyRfProfileUseCase 8 步流水线                     │
│    stop.rs     StopHotspotUseCase                                   │
│    bridge.rs   Binder 桥命令构造与输出校验（apply/stop 共用）       │
│    payload.rs  BridgeRequest/ApplyPayload 强类型 JSON 协议          │
│    error.rs    OrchestratorError 类型化错误域                       │
└──────────────────────────────▲─────────────────────────────────────┘
                               │ 通过抽象执行器调用
┌──────────────────────────────▼─────────────────────────────────────┐
│ 4. 特权执行层 (Privilege Infrastructure)                           │
│    rust/.../exec/      PrivilegeExecutor trait                      │
│      ├─ shell.rs       ShellExecutor   手机端本进程执行             │
│      ├─ adb.rs         AdbExecutor     PC 端 adb shell 远程驱动     │
│      └─ mock.rs        MockExecutor    测试录放（cfg(test)）        │
│    rust/.../vendor/    VendorAdapter trait + 有序 REGISTRY          │
│      ├─ oplus.rs       OplusAdapter（ColorOS 160M routine 101/102） │
│      └─ generic_qcom.rs 高通兜底（恒真，必居末尾）                  │
│    binderbridge/       Java Android 配置适配（Binder / Parcel / 事务） │
└────────────────────────────────────────────────────────────────────┘
```

## 二、核心数据流（apply 全链路）

```text
CLI/UI 参数
   │  Band::from_key / Bandwidth::from_mhz_ceiling / Security::from_key
   ▼
RadioProfile ── normalized()（6G 强制 WPA3 等强制规则表）
   │           ── validate()（WIDTH_MATRIX + 信道合法性，错误一次报全）
   ▼
VendorAdapter::detect（REGISTRY 有序，首个命中生效）
   │  pre_configure（ColorOS: settings put secure wifi_cap_center_debug_routine 101）
   ▼
ChannelPlanner::plan（纯函数基础集）──▶ adapter.refine_channels（厂商过滤）
   ▼
bridge_command() 序列化 BridgeRequest::Apply(JSON)
   │  shell_quote 转义后单条命令拉起 binderbridge.dex
   ▼
binderbridge.dex（Java）：setSoftApConfiguration → stop+600ms → startTethering(GLOBAL)
   ▼
adapter.post_configure（可选厂商后处理；当前 Oplus 不写入闲置策略）
```

## 三、关键设计决策记录（ADR）

| # | 决策 | 理由 |
|---|---|---|
| ADR-001 | 目标三元组用 `aarch64-unknown-linux-musl` + rust-lld 自包含链接 | 免 1GB NDK；零 bionic 依赖通吃各 Android 版本（见 `rust/.cargo/config.toml`） |
| ADR-002 | 全层阻塞式 `std::process::Command`，不引入 tokio | 流水线严格顺序执行；异步运行时会增加 ~700KB 体积 |
| ADR-003 | Binder 胶水压缩为 JSON 传输层 dex | Rust 无法直接调 Java Framework 隐藏 API；手工构造 Parcel 跨版本极脆弱 |
| ADR-004 | 状态查询走 `dumpsys wifi` 原生解析 | status 全程零 ART 启动（< 5ms），UI 消费强类型 JSON |
| ADR-005 | 厂商匹配注册表有序、首命中生效、Generic 兜底 | 多适配器命中时行为确定；PR 冲突面最小 |

## 四、质量门禁（CI 等价本地命令）

```bash
cd rust
cargo fmt --all -- --check        # 风格门禁
cargo clippy --all-targets        # pedantic + missing_docs + deny(unwrap_used)
cargo test                        # 单测 + doctest（文档示例实跑）
cargo build --release --target aarch64-unknown-linux-musl
```

## 五、性能基线

| 指标 | 当前值 | 预算 |
|---|---|---|
| ARM64 静态 ELF 体积（1.9.0） | 799480 字节 | ≤ 800000 字节 |
| CLI 冷启动 | 历史估算 < 5ms，未在当前版本复测 | 远低于旧 ART 方案 ~300ms |
| status 查询 | 零 ART（纯原生 dumpsys 解析） | — |
| 信道/速率表 | 零堆分配（`&'static` 切片 + const fn） | — |

## 六、客户端实时 PHY 采集（2026-10-19）

客户端卡片独立消费 `wifi7core clients --json`，不再使用 `status` 的热点标准或理论速率。
`domain/client.rs` 定义样本、方向与协议证据；`orchestrator/clients.rs` 检查本地 Root 身份并经
`VendorAdapter::query_clients` 分发。通用 netlink 传输位于 `exec/netlink.rs`，QCA 私有 ABI
与设备异常处理隔离在 `vendor/qca_station.rs`。采集只读，有统一截止时间，不调整无线配置。

Android `HotspotCardState` 负责样本过期、方向计数和客户端选择，`MainActivity` 负责轮询及渲染。
详情、真实 fixture、协议证据的适用边界和实测结果见
[客户端实时 PHY 实现报告](tasks/reports/REPORT-LIVE-CLIENT-PHY-20261019.md)。

## 七、主信道约束与应用结果核对（2026-10-19）

本节记录第一轮实现；当前设备能力查询与 Root 修正行为以第八节为准。

5 GHz / 160 MHz 的 `Acs160M` 表示自动，`Acs160MPrimary(channel)` 表示明确主信道。
基础规划仍使用 36～64 连续块；厂商过滤后，明确主信道必须仍在候选集中，
`ApplyPayload` 才将 `allowed_acs_channels` 收窄为单元素。无论 ADB UID 2000 还是
KSU Root UID 0，均走同一条编排与 Binder 调用链。

Binder 在复制当前配置后清空旧 ACS 限制，再填写本次请求。频宽、信道设置异常直接
返回失败；编排层不再提前调用一次 stop，桥接层负责构建配置后的停止与启动。
单实例启动后，`orchestrator/verify.rs` 最多等待 20 秒，要求两次连续状态样本满足
请求频段、带宽及明确主信道；不符或仍未启动均返回非零退出码并报告实测值。
该核对是启动时的射频快照，不证明后续永不换信道，也不证明客户端握手或互联网连通。
2.4+5 GHz 多实例请求入口已于 2026-10-19 移除；当前 apply 统一核对单频运行状态。

当前 PHY120 固件并不保证服从单候选 ACS；软件保留用户请求并明确报告不符，
不将系统回退当作成功。测试矩阵和限制见 `tasks/reports/REPORT-CHANNEL-SELECTION-20261019.md`。

## 八、设备信道能力与 ColorOS 指定宽信道修正（2026-10-19）

`orchestrator/channels.rs` 将 `domain` 的频段/频宽数据表与
`IWifiManager.getUsableChannels(..., SAP, ...)` 返回的频率求交。
Binder 的 attribution 使用实际调用进程 UID，避免系统 shell 命令携带 system-server
身份而导致 UID 2000 查询失败。`channels --device --json` 与 apply 的校验共用此入口；
能力未知、候选为空、明确主信道被排除时，在修改配置前返回失败。
5 GHz 基础表补充 UNII-2C；160 MHz 使用完整块 36～64、100～128，
40/80 MHz 排除孤立的 165。实际可用集合始终受设备 SAP 能力限制。

Android 只格式化核心返回的信道，不保留第二份信道表。异步查询有配置键、
权限会话与请求代数校验，切换频段或权限后不会接受旧结果。启动配置在执行时再次
读取能力，避免 UI 缓存被当作最终许可。

PHY120 的 ColorOS HAL 会将单候选 ACS 替换为厂商频段范围；指定 80 MHz
主信道也不能退化为低/高频组偏好。`VendorAdapter::settle_radio` 提供启动后的修正钩子，
Oplus 实现在 `vendor/oplus_channel.rs`：先由 ACS 启动所需宽度，再向当前接口的
hostapd 控制套接字发送 `CHAN_SWITCH`，明确主频、中心频率、次信道偏移和 HE/EHT。
Unix 数据报通过执行器发送，不创建客户端套接字文件、不等待受 SELinux 限制的回复。

框架可在驱动完成 DFS CAC 前报告频率；此时 CSA 会被拒绝。修正会在 90 秒预算内
重试，并从实际状态检测生效，最终仍需两次连续信道/频宽样本通过。随后的一般核对
预算为 90 秒；App 对 apply 给出 210 秒命令预算，其他命令保持 30 秒。

当前 PHY120 的这条修正通道需要 Root；ADB UID 2000 无法访问 hostapd 控制套接字。
ADB 的能力查询、自动选择及正常框架提交仍可使用；固件忽略明确主信道时返回明确
失败，不隐式切换到 Root。**因此“当前固件下 ADB/Root 都能可靠锁定指定主信道”尚未完成。**
Root 修正属于启动时设置，不是持续锁频守护；雷达与系统策略仍可能触发后续合法换频。


## 九、移除双频入口与 6 GHz Root 门禁（2026-10-19）

产品不再提供 `mlo` / `dual` / `--dual` 请求、`RadioProfile.dual_band`、
`ApplyPayload.bands` 或 Binder `setBands`。所有 apply 均须通过实际射频核对；
Binder 明确拒绝旧 `bands` 载荷，避免旧客户端静默降级为单频。

`PrivilegeState.canUse6Ghz` 统一 UI 策略：仅已验证的直接 Root 通道开放。
ADB/Shizuku 中 6 GHz 子视图 disabled，父级仅提供权限提示，不选择该频段。
权限切换/失效会清除 6 GHz 草稿并退回 5 GHz，不改变正在运行的热点。
核心在任何配置写入前经目标执行器核对 `id -u`，UID 2000 或未知身份不能应用 6 GHz。

Root 下仍按当前 SAP 能力校验；不自动改国家码、伪造广播或注入未验证的 6 GHz 信道。
旧测试脚本改为 Root 专用只读能力检查。研究范围以 `TASK-6GHZ-UNLOCK.md` 当前计划为准。


## 十、6 GHz 完整主信道与能力查询兼容（2026-10-19）

`domain/channel.rs` 将常规 59 个 20 MHz 主信道与特殊 5935 MHz 信道 2 纳入标准模型。
40 MHz 排除尾部无法配对的 233，80/160/320 MHz 仅使用完整块内的 1～221；
320 MHz 同时考虑相差 160 MHz 的两种信道化。`orchestrator/channels.rs` 还核对设备
是否允许同一完整块内的每个 20 MHz 子信道。标准表不是设备发射许可。

Binder 频率数组响应保持兼容；仅 `NoSuchMethodException` 或实际调用返回
`UnsupportedOperationException` 时返回 `{"unsupported":true}`。核心收到该明确响应
后才读取当前 SoftAP 能力，要求同一频段的所有当前快照及驱动国家码一致；
忽略历史事件，缺失/错误/权限失败均不会转成静态列表，合法空列表仍为空。
厂商分支未进入编排层，未增加依赖。6 GHz 自动 ACS 载荷保留过滤后的候选限制。

界面仅对真正的 PSC 主信道标注 PSC，特殊信道 2 显示 5935 MHz；成功查询为空与查询
失败分别显示提示，并禁用信道选择。Root 专用入口及实际 UID 0 的执行门禁保持有效。


## 十一、保存闲置设置事务（1.8.0）

Rust `domain/config_transaction.rs` 与 `orchestrator/config_transaction.rs` 负责请求、门禁、超时和严格结果校验；Java `TransactionBackend` 在同一锁和进程内处理完整 Parcelable、持久阶段、单次写入及读回。该 Android 适配承担本地事务职责，不能再描述为零业务转发。事务仅允许修改闲置开关，不启停热点。App 通过独立请求/报告/状态/面板类接入统一调试中心。

不确定意图不授予恢复写入权限；没有可信桥回复时保留写入未知，而非误报未写。完整设计与竞争窗口见 [1.8.0 事务设计](tasks/designs/DESIGN-APP-CONFIG-TRANSACTION-20261024.md)。
