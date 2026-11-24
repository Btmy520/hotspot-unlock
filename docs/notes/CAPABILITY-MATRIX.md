# 能力矩阵

> 一句话：**这张表只写"当前产品/当前证据"，不写"研究里曾经做到过什么"。**
> 研究能力单独列在最后一节，避免和 App 功能混在一起。
> 最后校对：2026-10-24，App 1.9.0 / code12。

---

## 一、用户可见能力

| # | 能力 | 状态 | 证据级别 | 入口 | 依据 |
|---|---|---|---|---|---|
| 1 | 2.4 GHz 热点启停 | ✅ | L2 | App / CLI | 标准 Framework 通路 + 状态核对 |
| 2 | 5 GHz 热点启停 | ✅ | L2 | App / CLI | 同上 |
| 3 | 5 GHz 自动 ACS + 160 MHz 请求 | ⚠️ | L2 | App / CLI | 请求可下发；实际宽度由两次采样核对，厂商可能降宽 |
| 4 | 5 GHz 显式主信道 + 160 MHz（Root） | ⚠️ | L2 | App / CLI | 36/40/48 实测保持 160；149/161 为 80 |
| 5 | 5 GHz 显式主信道（ADB/Shizuku） | ⚠️ | L1/L2 | App / CLI | 固件可能覆盖；核心会报失败，不静默当成功 |
| 6 | 20/40/80 MHz | ✅ | L2 | App / CLI | 常规 |
| 7 | 320 MHz | ❌ | — | 界面禁用 | 仅 6 GHz 可用，当前 6 GHz 不可用 |
| 8 | 6 GHz 入口 | ⚠️ 门禁可用 | L1 | App | 仅 Root + READY + UID 0；UI 灰显/提示 |
| 9 | 6 GHz 实际发射 | ❌ | L1（写入前拒绝） | — | PHY120 SAP 6 GHz 列表为空 |
| 10 | Wi-Fi 7（802.11be）请求 | ✅ 配置意图 | L0/L1 | App / CLI | 运行协议需客户端证据，未测 |
| 11 | WPA2-PSK | ✅ | L2 | App / CLI | Android security=1；1.8.1 修正 |
| 12 | WPA2/WPA3 混合 | ✅ | L2 | App / CLI | Android security=2；1.9.0 |
| 13 | WPA3-SAE | ✅ | L2 | App / CLI | Android security=3；默认 |
| 14 | 6 GHz 强制纯 SAE | ✅ 规则 | L1 | Core | WPA2/混合在 6 GHz 被规范化/禁用 |
| 15 | 全局网络共享（NAT/DHCP scope） | ⚠️ | L1 | Bridge | `connectivityScope=1`；近期未做 L4 互联网验证 |
| 16 | 空闲自动关闭：读取 | ✅ | L2 | App / CLI | 保存值与活动策略分别显示 |
| 17 | 空闲自动关闭：开关保存 | ✅ | L2 | App / CLI | 手动保存 + 独立回读 |
| 18 | 空闲自动关闭：时长选择 | ✅ | L2 | App | 保留/系统默认/1/10/30/60 分钟 |
| 19 | 无人连接到期关闭 | ✅ | L2 | 系统行为 | PHY120 1 分钟实验约第 66 秒关闭 |
| 20 | 客户端实时 PHY 卡片 | ⚠️ | L3 | App（Root） | netlink/QCA 采样；非吞吐 |
| 21 | 语言：跟随系统/中/英 | ✅ | 主机 + 真机 | App | 只改 App 语言，保留草稿 |
| 22 | 调试中心（折叠） | ✅ | — | App | 汇总诊断/日志入口 |
| 23 | 能力查询 | ✅ | L1/L2 | App / CLI（Root 部分） | 只读 |
| 24 | AP 接口快照（links） | ⚠️ | L2 | App / CLI（Root） | 只读；接口计数≠MLO |
| 25 | MLO 诊断 | ⚠️ | L1/L2 | App / CLI（Root） | 只读；PHY120 未报告热点 MLO |
| 26 | MLO 实验计划/预检 | ⚠️ | L1/L2 | App / CLI（Root） | 不创建链路 |
| 27 | Root 配置检查点 | ✅ | L2 | App / CLI（Root） | 保存/查看/校验/清除；不自动恢复 |
| 28 | Root 闲置事务 keep 流程 | ✅ | L2 | App / CLI（Root） | 14 步真机通过 |
| 29 | Root 闲置事务真实开关/恢复 | ⚠️ | 主机故障注入 | App / CLI（Root） | 真机未验收 |
| 30 | 原版 1.0.0 共存包 | ✅ | 安装/启动 | 独立 APK | legacy 构建器 |
| 31 | Shizuku 无线保活 | ⚠️ | 历史 | App | `shizuku_watchdog.sh` 仍会部署/拉起，未重验 |
| 32 | 电脑扫描/握手修复 | ❌ | — | — | 五组对照未发现 SSID |
| 33 | Root-only MLO AP 控制（单链路 36/80） | ⚠️ | L3 | App 直接 Root | 启停独立 AP MLD；内核 link0 5180/80；双链路仍不可用 |

---

## 二、未接入产品的研究能力

> 这些能力存在于 `tools/research/phy120-mlo/` 或独立补丁里。单链路 MLD 已由 App 的
> 直接 Root 控制接入（见上表第 33 项）；双链路/HBS 仍未接入，也不能从 App 触发。

| 能力 | 状态 | 证据级别 | 位置 |
|---|---|---|---|
| Root 原生 hostapd 单链路 MLD（36/80） | 🕓 已观察到 | L3 | [激活报告](../tasks/reports/REPORT-MLO-ACTIVATION-20261024.md) |
| 第二条 link（80+80 / 80+20） | ❌ 失败 | L3 | 第二链路 HT_SCAN / -114 |
| 两个独立 AP 不同 vdev | 🕓 部分成功 | L3 | vdev2/3 都 ENABLED，但同落 36 |
| 两 netdev 共同 AP MLD（V1/V3） | ❌ 失败 | L3 | hostapd 同 MLD，但第二 link 停 HT_SCAN 或 -114；[报告](../tasks/reports/REPORT-MLO-APP-CONTROL-20261024.md) |
| 同 netdev 第二 START_AP 的 vdev 复用 | 🕓 已定位 | L3 | kprobe：vdev2 / 已有 beacon 分支 |
| `enable_sbs` 配置 0→1→0 | 🕓 可读回 | L3 | 需整模块重载；[SBS 报告](../tasks/reports/REPORT-SBS-SWITCH-20261024.md) |
| SBS 有效固件位/双高频并发 | ❌ 未验证 | — | 缺独立读回与物理并发证据 |
| 共同 AP MLD 的 link 生命周期 | ❌ 未闭合 | — | 创建/成对销毁/恢复都缺 |
| 客户端 MLO 关联/逐 link 流量 | ❌ 未测 | — | 前置条件未满足 |
| 6 GHz 静态分支定位 | 🕓 有部分 | L0 | 缺活跃对象/选表/power type 证据 |

---

## 三、质量与构建

| 项目 | 当前值 | 预算/要求 |
|---|---|---|
| App 版本 | 1.9.0 / code12 | — |
| Rust core | 799480 字节 | ≤ 800000 |
| Rust 测试 | 240 项通过 | 全过 |
| App 主机脚本 | 18 个通过 | 全过 |
| 中英字符串 | 各 452 条 | 键一致 |
| Rust 门禁 | fmt / clippy -D warnings / test / musl build | 全过 |
| 构建方式 | `./build.sh` | AAPT2 + javac + D8 + uber-apk-signer |
| 安装验证 | 1.9.0/code12 已 ADB 安装并核哈希 | 逐版本核对 |

> 数字会随版本变化；以最近一份 `REPORT-` 或本文校对日期为准。

---

## 四、状态怎么读

- **✅**：有真机证据，且证据级别足以支撑结论；
- **⚠️**：能用，但受权限/固件/参数限制，或只完成部分验收；
- **❌**：没有产品能力；
- **🕓**：研究记录，保留证据链，不代表可用。

**不要把 🕓 当 ✅。** 单链路 MLD 的研究成功，不等于产品支持 MLO。
