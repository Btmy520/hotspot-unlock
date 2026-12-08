# `wifi7core` CLI 参考

> 核心是单个静态 ARM64 ELF（当前 **871,776 / 880,000 字节**，零 Android ART 依赖）。
> 本文按“能做什么”组织，完整参数以 `wifi7core <cmd> --help` 为准。

---

## 一、部署与执行方式

App 自动将资产同步至（SHA-256 资产印记校验）：

```text
/data/local/tmp/wifi7core
/data/local/tmp/binderbridge.dex
/data/local/tmp/wifi7.sh        # 兼容薄壳
```

> **安全隔离说明**：6 GHz 独立热点在 Root 下运行时，配置文件、PID、转发守护脚本与日志全部隔离在 **`0700 root:root` 的 `/dev/hu6g_rt`** 目录（`umask 0077`，仅向原厂 `hostapd` 开放 `0640 root:wifi` 读权限），不再向全局可写的 `/data/local/tmp` 写入 Root 守护脚本。

手动执行：

```bash
# 手机本地（Shizuku/ADB shell，UID 2000）
adb shell /data/local/tmp/wifi7core status --json

# 手机本地 Root（需要显式 su）
adb shell su -c '/data/local/tmp/wifi7core apply --band 6g --width 320 --channel 37 --sec wpa3 --be true'

# PC 远程驱动（核心在 PC 上，通过 adb 执行）
wifi7core --adb apply --band 5g --width 160 --sec wpa3
```

> `--adb` 模式只能执行普通通道支持的操作；Root-only 命令会被显式拒绝，不会隐式提权。

---

## 二、全局参数

| 参数 | 说明 |
|---|---|
| `--lang zh\|en` | 强制 CLI 文案语言；缺省跟随 `persist.sys.locale` |
| `--adb` | 走 PC 侧 `adb shell` 执行 |
| `--adb-serial <serial>` | 多设备时指定序列号（与 `--adb` 配合） |
| `--json` | 大多数查询/诊断命令支持；输出单行 JSON |

---

## 三、命令总览

| 命令 | 作用 | 权限 | 会改配置吗 |
|---|---|---|---|
| `apply`（别名 `start`/`tune`） | 应用射频配置并启动热点（2.4/5 GHz 走 Binder；6 GHz 走 Root 独立 `hostapd`） | UID 2000 / Root（6G 仅 Root） | 会（热点配置/射频） |
| `stop`（别名 `off`） | 停止热点并清理独立 6 GHz 守护/NAT/DHCP 进程 | UID 2000 / Root | 会（停止） |
| `status` | 查询运行状态（覆盖标准 SoftAP 与 6 GHz `swlan0` 状态） | UID 2000 / Root | 否 |
| `channels` | 查询规划/设备可用信道 | UID 2000 / Root | 否 |
| `dhcp-server` | 独立 6 GHz 原生单播 DHCP 响应服务端（由 `standalone_6g` 内部拉起） | **仅本机 Root** | 否（网络服务） |
| `clients` | 读取客户端实时 PHY（netlink/QCA） | **仅本机 Root** | 否 |
| `capabilities` | 能力查询 | UID 2000 / Root | 否 |
| `probe-api` | 检查当前系统 ROM 的隐藏 Binder / Builder API 可用性 | UID 2000 / Root | 否 |
| `probe-6g` | 高通 6 GHz 只读探测（模块、`WCNSS_qcom_cfg.ini`、`iw phy`、`hostapd` 与注入计划） | **仅本机 Root** | 否 |
| `driver-inject` / `driver-revert` | 高通内存只读 `tmpfs` 最小差量 INI 注入与安全重载 / 恢复原厂驱动 | **仅本机 Root** | 内存生效（不改持久分区） |
| `links` | AP 接口快照 | **本机 Root** | 否 |
| `mlo-diagnostics` | MLO 前提/接口诊断 | **本机 Root** | 否 |
| `mlo-experiment plan` | 双链路几何规划 | 本机 Root | 否 |
| `mlo-experiment preflight` | 几何 + 只读预检 | 本机 Root | 否 |
| `mlo-checkpoint create/status/check/discard` | 完整配置检查点 | **本机 Root** | 否（不恢复） |
| `config-transaction prepare/status/apply/restore/discard` | 闲置开关事务 | **本机 Root** | 仅闲置开关布尔值 |
| `idle-timeout status/set` | 读取/保存闲置策略 | UID 2000 / Root | 会（保存配置） |
| `antisleep` / `watchdog` | 已弃用 | — | 否（直接报错） |

---

## 四、常用命令

### 4.1 `apply` — 应用并启动

```bash
wifi7core apply \
  --band 5g \
  --width 160 \
  --channel 0 \
  --sec wpa3 \
  --ax true \
  --be true \
  --hidden-ssid false
```

| 参数 | 取值 | 默认 | 说明 |
|---|---|---|---|
| `--band` / `-b` | `2.4g` `5g` `6g` | `5g` | `6g` 仅本机 Root `UID 0` 且需设备存在 `/vendor/bin/hw/hostapd` 与 6 GHz 射频硬件 |
| `--width` / `-w` | `20` `40` `80` `160` `320` | `160` | `320` 仅 `6g` 有效 |
| `--channel` / `-c` | `0` 或信道号 | `0` | `0` = 自动 ACS（`6g` 默认选取 PSC 主信道） |
| `--sec` / `-s` | `open` `wpa2` `wpa2_wpa3` `wpa3` | `wpa3` | `6g` 强制纯 `wpa3` + PMF |
| `--ax` | `true` / `false` | `true` | 是否开启 Wi-Fi 6（802.11ax） |
| `--be` | `true` / `false` | `true` | 请求 802.11be（Wi-Fi 7）；实际协商仍需客户端 PHY 证据 |
| `--pass` / `-p` | 字符串 | 省略=保留当前 | UTF-8 原样传递 |
| `--hidden-ssid` | `true` / `false` | `6g` 默认 `true`，其余 `false` | 是否隐藏 SSID 广播 |
| `--bridge-path` | 路径 | `/data/local/tmp/binderbridge.dex` | Binder 桥路径 |

执行流水线：

- **2.4 / 5 GHz 路径**：参数规范化与校验 → 厂商预处理（ColorOS 160 MHz 调试开关）→ 规划信道并与设备 SAP 能力求交 → 经 `binderbridge.dex` 写入完整配置并启停热点 → Root 下按需处理 2.4 GHz 40 MHz OBSS 绕过（无绑定数据报发送 `SET` + `STOP_AP` + `UPDATE_BEACON`）或 5 GHz 显式主信道 `hostapd` CSA 修正 → 连续两次采样核对真实频段/频宽/信道。
- **6 GHz 独立路径（Root）**：校验 `UID 0` → `probe-6g` 动态发现当前加载的高通 `.ko` 与 `WCNSS_qcom_cfg.ini`，按需通过 `driver-inject` 内存只读 `tmpfs` 覆盖最小差量补丁并重载 → 在 `0700 /dev/hu6g_rt` 生成 `op_class 131–137` 配置并拉起原厂 `hostapd`（`swlan0`）→ 启动内置单播 `dhcp-server`（`192.168.60.1/24`）与 NAT 转发守护 → 核对真实内核 6 GHz 频率。

### 4.2 `stop` / `status`

```bash
wifi7core stop
wifi7core status
wifi7core status --json
```

`status --json` 关键字段：

| 字段 | 含义 |
|---|---|
| `is_running` | 系统或独立 6 GHz `swlan0` 是否处于运行态 |
| `band` / `channel` / `frequency` | 实测运行频段 / 主信道 / 中心或主频率（MHz） |
| `bandwidth_mhz` | 实测运行频宽 |
| `security` | 读回的安全类型（未知时显式为 unknown） |
| `wifi7` | 是否处于 / 请求 Wi-Fi 7（含 AIDL V1 5 GHz 11be 实测校正） |
| `phy_rate_mbps` | 2×2 理论协商上限估算，不是实测吞吐 |
| `ap_instance_count` | AP 实例数 |
| `reported_standard` | Framework 或独立 `hostapd` 报告的无线标准 |

### 4.3 `dhcp-server` — 独立 6 GHz 单播 DHCP 服务端（内部）

```bash
# 由 standalone_6g 在 /dev/hu6g_rt 守护链中自动调用：
wifi7core dhcp-server swlan0
```

- 按接口尾号自动选择子网：`swlan0` → `192.168.60.1/24`（预留 `*1` 接口如 `swlan1` → `192.168.61.1/24`）；
- 以单播方式响应 `DHCPOFFER` / `DHCPACK` 绕过 6 GHz 广播丢包，并在客户端携带跨子网 `ciaddr` / `requested_ip` 时回复 `DHCPNAK` 加速重新租约。

### 4.4 `channels` — 规划/设备信道

```bash
wifi7core channels --band 5g --width 160
wifi7core channels --band 5g --width 160 --device --json
```

- 不带 `--device`：领域层规划 + 厂商过滤；
- 带 `--device`：再与 `getUsableChannels(SAP)` 求交；能力未知/为空/明确主信道被排除时，2.4/5 GHz `apply` 在写入前失败。

### 4.5 `clients` — 客户端实测 PHY（Root）

```bash
adb shell su -c '/data/local/tmp/wifi7core clients --json'
```

- 只在本机执行；`--adb` 会被拒绝；
- 数据来自 netlink/QCA，代表最近帧速率，**不是吞吐量**；只读且带统一截止时间。

### 4.6 `capabilities` / `links` / `mlo-diagnostics`

```bash
wifi7core capabilities --json
wifi7core links --json                    # 本机 Root
wifi7core mlo-diagnostics --json          # 本机 Root
```

- `capabilities`：Framework/驱动/系统声明，只读；
- `links`：AP 角色接口快照；接口计数不等于 MLO/并发；
- `mlo-diagnostics`：专用热点 MLO 声明、标准 IWifi/IHostapd 版本、一次 AP 快照；部分失败保留其他证据。

### 4.7 `mlo-experiment` / `mlo-checkpoint` / `config-transaction` / `idle-timeout`

```bash
# 双链路几何规划与只读预检（不创建链路）
wifi7core mlo-experiment plan --link-a-channel 36 --link-a-width 160 --link-b-channel 149 --link-b-width 80 --json
wifi7core mlo-experiment preflight --link-a-channel 36 --link-a-width 80 --link-b-channel 149 --link-b-width 80 --json

# Root 私有完整配置检查点（不自动恢复）
wifi7core mlo-checkpoint create|status|check|discard --json

# 闲置开关受保护事务（仅改自动关闭布尔值，无 CAS 不自动重试）
wifi7core config-transaction prepare --auto-shutdown keep --json
wifi7core config-transaction apply|restore|discard|status --transaction-id <uuid> --json

# 闲置自动关闭策略读写
wifi7core idle-timeout status --json
wifi7core idle-timeout set --enabled true --timeout-ms 600000 --json
```

---

## 五、退出码与兼容壳

| 情况 | 退出码 | 输出 |
|---|---|---|
| 成功 | `0` | 人类可读文本或单行 JSON |
| 参数 / 权限 / 射频核对失败 | `1` | 明确报错与实测回读值（`root_required` 等） |

兼容薄壳 `wifi7.sh`：

```bash
wifi7.sh 160m    # apply --band 5g --width 160 --sec wpa3 --be true
wifi7.sh 5g      # apply --band 5g --width 80 --channel 149 --sec wpa3 --be true
wifi7.sh 6g      # apply --band 6g --width 320 --sec wpa3 --be true（仅本机 Root）
wifi7.sh stop | status | apply ...
```

> `antisleep` 与 `watchdog` 已弃用并直接返回错误，请使用 `idle-timeout status/set`。
