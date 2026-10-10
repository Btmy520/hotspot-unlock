# Wi-Fi 7 Turbo Hotspot — 架构落地映射（Rust 重写版）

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
│    binderbridge/       Java JSON 传输层（唯一 Binder 胶水，零业务） │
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
adapter.post_configure（ANTI_SLEEP_LOCK_COMMANDS 防休眠锁定）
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
| ARM64 静态 ELF 体积 | ~600KB | ≤ 800KB |
| CLI 冷启动 | < 5ms | 远低于旧 ART 方案 ~300ms |
| status 查询 | 零 ART（纯原生 dumpsys 解析） | — |
| 信道/速率表 | 零堆分配（`&'static` 切片 + const fn） | — |
