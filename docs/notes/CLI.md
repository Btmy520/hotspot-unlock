# `wifi7core` CLI 参考

> 核心是单个静态 ELF（约 780 KB），不依赖 Android ART。
> 本文按"能做什么"组织，参数以 `wifi7core <cmd> --help` 为准。

---

## 一、部署与执行方式

App 会把资产同步到：

```text
/data/local/tmp/wifi7core
/data/local/tmp/binderbridge.dex
/data/local/tmp/wifi7.sh        # 兼容薄壳
```

手动执行：

```bash
# 手机本地（Shizuku/ADB shell，UID 2000）
adb shell /data/local/tmp/wifi7core status --json

# 手机本地 Root（需要显式 su）
adb shell su -c '/data/local/tmp/wifi7core mlo-diagnostics --json'

# PC 远程驱动（核心在 PC 上，通过 adb 执行）
wifi7core --adb apply --band 5g --width 160 --sec wpa3
```

> `--adb` 模式只能做普通通道能做的事；Root-only 命令会拒绝，不会隐式提权。

---

## 二、全局参数

| 参数 | 说明 |
|---|---|
| `--lang zh|en` | 强制 CLI 文案语言；缺省跟随 `persist.sys.locale` |
| `--adb` | 走 PC 侧 `adb shell` 执行 |
| `--adb-serial <serial>` | 多设备时指定序列号（与 `--adb` 配合） |
| `--json` | 大多数查询/诊断命令支持；输出单行 JSON |

---

## 三、命令总览

| 命令 | 作用 | 权限 | 会改配置吗 |
|---|---|---|---|
| `apply`（别名 `start`/`tune`） | 应用射频配置并启动热点 | UID 2000 / Root | 会（热点配置） |
| `stop`（别名 `off`） | 停止热点 | UID 2000 / Root | 会（停止） |
| `status` | 查询运行状态 | UID 2000 / Root | 否 |
| `channels` | 查询规划/设备可用信道 | UID 2000 / Root | 否 |
| `clients` | 读取客户端实时 PHY | **仅本机 Root** | 否 |
| `capabilities` | 能力查询 | UID 2000 / Root | 否 |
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
  --be true
```

| 参数 | 取值 | 默认 | 说明 |
|---|---|---|---|
| `--band` / `-b` | `2.4g` `5g` `6g` | `5g` | 6 GHz 仅 Root 且设备允许 |
| `--width` / `-w` | `20` `40` `80` `160` `320` | `160` | `320` 仅 6 GHz |
| `--channel` / `-c` | `0` 或信道号 | `0` | `0` = 自动 ACS |
| `--sec` / `-s` | `open` `wpa2` `wpa2_wpa3` `wpa3` | `wpa3` | 6 GHz 强制 `wpa3` |
| `--be` | `true` / `false` | `true` | 请求 802.11be；不是运行保证 |
| `--pass` / `-p` | 字符串 | 省略=保留当前 | UTF-8 原样传递 |
| `--bridge-path` | 路径 | `/data/local/tmp/binderbridge.dex` | 测试用 |

行为：

1. 校验参数；
2. 厂商预处理（ColorOS 160 MHz 调试开关）；
3. 规划信道并与设备 SAP 能力求交；
4. 构造完整配置，桥接层复制旧配置→写入→停旧→启新；
5. Root 下等 ACS 后用 hostapd CSA 修正；
6. 连续两次采样核对；不符返回非零。

输出里的 `Requested theoretical 2x2 PHY rate` 是**理论峰值**，不是实测。

### 4.2 `stop` / `status`

```bash
wifi7core stop
wifi7core status
wifi7core status --json
```

`status --json` 关键字段：

| 字段 | 含义 |
|---|---|
| `is_running` | 系统是否报告热点运行 |
| `band` / `channel` / `frequency` | 运行频段/主信道/频率 |
| `bandwidth_mhz` | 运行频宽 |
| `security` | 读回的安全类型（可能未知） |
| `wifi7` | 是否请求了 Wi-Fi 7 |
| `phy_rate_mbps` | 2×2 理论估算，不是实测 |
| `ap_instance_count` | AP 实例数 |
| `reported_standard` | Framework 报告的标准 |

### 4.3 `channels` — 规划/设备信道

```bash
wifi7core channels --band 5g --width 160
wifi7core channels --band 5g --width 160 --device --json
```

- 不带 `--device`：领域层规划 + 厂商过滤；
- 带 `--device`：再与 `getUsableChannels(SAP)` 求交；
- 能力未知/为空/明确主信道被排除时，apply 会在写入前失败。

### 4.4 `clients` — 客户端 PHY（Root）

```bash
adb shell su -c '/data/local/tmp/wifi7core clients --json'
```

- 只在本机执行；`--adb` 会被拒绝；
- 数据来自 netlink/QCA，代表最近帧速率，**不是吞吐量**；
- 有统一截止时间，只读，不改射频。

### 4.5 `capabilities` / `links` / `mlo-diagnostics`

```bash
wifi7core capabilities --json
wifi7core links --json                    # 本机 Root
wifi7core mlo-diagnostics --json          # 本机 Root
```

- `capabilities`：Framework/驱动/系统声明，只读；
- `links`：AP 角色接口快照；接口计数不等于 MLO/并发；
- `mlo-diagnostics`：专用热点 MLO 声明、标准 IWifi/IHostapd 版本、一次 AP 快照；部分失败保留其他证据。

### 4.6 `mlo-experiment` — 双链路规划/预检

```bash
wifi7core mlo-experiment plan \
  --link-a-channel 36 --link-a-width 160 \
  --link-b-channel 149 --link-b-width 80 \
  --json

wifi7core mlo-experiment preflight \
  --link-a-channel 36 --link-a-width 80 \
  --link-b-channel 149 --link-b-width 80 \
  --json
```

- 只规划/预检，**不创建 MLD/link**；
- 两条链路必须是独立 5 GHz 主信道，拒绝频谱重叠；
- 预检会读驱动 MLO 标志与当前 SAP 信道成员关系，但不启动热点。

### 4.7 `mlo-checkpoint` — 完整配置检查点（Root）

```bash
wifi7core mlo-checkpoint create --json
wifi7core mlo-checkpoint status --json
wifi7core mlo-checkpoint check --json
wifi7core mlo-checkpoint discard --json
```

- `create`：保存完整配置到 Root 私有目录，**不覆盖已有检查点**；
- `status`：查看检查点 + 固定端点 PING（不启动 daemon）；
- `check`：逐字节比较当前配置与检查点；
- `discard`：只删除本 App 的合法检查点；
- 全部拒绝 `--adb`，需在手机本地 Root 执行；
- 不自动恢复，不启动 MLO/HBS。

### 4.8 `config-transaction` — 闲置开关事务（Root）

```bash
# 准备（keep = 保留当前值，用于验证流程但不写设置）
wifi7core config-transaction prepare --auto-shutdown keep --json

# 用返回的 transaction id 提交/恢复/丢弃
wifi7core config-transaction apply   --transaction-id <uuid> --json
wifi7core config-transaction restore --transaction-id <uuid> --json
wifi7core config-transaction discard --transaction-id <uuid> --json
wifi7core config-transaction status  --transaction-id <uuid> --json
```

- 只允许改"闲置自动关闭"布尔值；
- 完整原配置 + 候选私密保存；
- 单次 setter、完整读回、受保护恢复；
- 没有 Framework CAS；结果不明时**不自动重试**；
- `write_attempted=false` 表示只验证了流程，没有写设置。

### 4.9 `idle-timeout` — 空闲策略

```bash
wifi7core idle-timeout status --json
wifi7core idle-timeout set --enabled true --timeout-ms 600000 --json
wifi7core idle-timeout set --enabled true --timeout-ms -1 --json   # 系统默认
wifi7core idle-timeout set --enabled false --json                  # 保留时长
```

- `--timeout-ms` 省略 = 保留当前时长；`-1` = 系统默认；否则 60000～86400000；
- 只改保存配置，不重启热点；
- 回读会同时显示保存值和活动热点策略。

---

## 五、退出码与输出

| 情况 | 退出码 | 输出 |
|---|---|---|
| 成功 | 0 | 人类可读文本，或 JSON |
| 参数/执行失败 | 1 | `Operation failed: ...`（结构化命令可能只输出 JSON） |
| 显式信道与实测不符 | 1 | 报告请求值与实测值，提示刷新 |
| 权限不足 | 1 | `root_required` / 权限错误 |

`apply` 的"成功"意味着**启动后两次连续采样符合请求**；不意味着客户端握手/互联网可用。

---

## 六、兼容壳 `wifi7.sh`

```bash
wifi7.sh 160m    # apply --band 5g --width 160 --sec wpa3 --be true
wifi7.sh 5g      # apply --band 5g --width 80 --channel 149 --sec wpa3 --be true
wifi7.sh 6g      # apply --band 6g --width 320 --sec wpa3 --be true（仍需 Root/设备支持）
wifi7.sh stop
wifi7.sh status
wifi7.sh apply ...   # 透传
```

注意：`6g` 只是别名，不会绕过 Root 门禁或 SAP 能力检查。

---

## 七、已弃用

| 命令 | 现状 |
|---|---|
| `antisleep` | 直接返回弃用错误，不修改策略 |
| `watchdog` | 直接返回弃用错误，不启动循环 |

请改用 `idle-timeout status/set`。
