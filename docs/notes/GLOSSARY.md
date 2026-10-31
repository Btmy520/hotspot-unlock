# 术语表

> 只解释"在这个项目里"的意思。通用定义请查 IEEE / Android 文档。
> 容易混淆的词，会在最后单独对比。

---

## 一、Wi-Fi 与射频

| 术语 | 本项目中的含义 |
|---|---|
| **AP** | Access Point，接入点。手机开热点时自己就是 AP。 |
| **SAP / SoftAP** | Software AP，手机热点接口。文中常与 AP 混用。 |
| **STA** | Station，客户端（电脑、手机等连热点的设备）。 |
| **SSID** | 热点名称。 |
| **BSS** | 一个 AP 的基本服务集；BSSID 通常是 AP 的 MAC。 |
| **ACS** | Automatic Channel Selection，自动选信道。 |
| **CSA** | Channel Switch Announcement，hostapd 发信标通知客户端换信道；Root 修正 160 MHz 时用到。 |
| **DFS** | Dynamic Frequency Selection，雷达频段。160 MHz 块常跨 DFS，启动要等 CAC。 |
| **CAC** | Channel Availability Check，DFS 信道启用前的静默检测，可能约 60 秒。 |
| **UNII-1/2A/2C/3** | 5 GHz 的频率子段。36～48 属 UNII-1，52～64 属 UNII-2A，100～144 属 UNII-2C，149～165 属 UNII-3。 |
| **主信道 / primary** | 20 MHz 基准信道号，如 36。宽信道围绕它扩展。 |
| **中心信道** | 160 MHz 块的中心频率对应信道，如 36～64 块的中心是 50。 |
| **PSC** | Preferred Scanning Channel，6 GHz 的首选扫描信道，只是扫描标记，不是"解锁"。 |
| **EHT** | Extremely High Throughput，802.11be（Wi-Fi 7）的关键能力名。 |
| **MCS** | Modulation and Coding Scheme，调制编码阶数；协商速率由它和频宽/流数决定。 |
| **QAM** | 正交幅度调制。Wi-Fi 6 用 1024-QAM，Wi-Fi 7 用 4096-QAM。 |
| **MIMO** | 多天线收发；本项目理论峰值按 2×2 计算。 |
| **MLO** | Multi-Link Operation，多链路操作：同一设备同时用多条链路。 |
| **MLD** | Multi-Link Device，支持 MLO 的设备（AP MLD / non-AP MLD）。 |
| **link** | MLO 里的一条链路；每条 link 有自己的信道、频宽、link ID。 |
| **HBS** | Hybrid Band Simultaneous，不同频段同时收发。 |
| **SBS** | 本项目语境下指同频段/子带并发策略（`enable_sbs`）；不是"某个开关一开就能 MLO"。 |
| **SCC / MCC** | Same Channel Concurrency / Multi Channel Concurrency，同信道/多信道并发。 |
| **vdev** | 驱动里的虚拟设备实例。两个 AP 可能拿到不同 vdev，也可能复用同一个。 |
| **beacon** | AP 周期性广播的信标帧；"已有 beacon"是第二次 `START_AP` 被拒的直接原因之一。 |
| **hostapd** | 用户态 AP 守护进程；Root 研究会直接启动原厂 hostapd。 |
| **wpa_supplicant** | 客户端侧认证进程；本项目主要关注 AP 侧。 |
| **nl80211 / cfg80211** | Linux 无线配置接口；netlink 观察器读的就是这一层。 |
| **netlink** | 内核与用户态的网络配置/事件通道；项目用它读客户端 PHY 和链路事件。 |
| **kprobe** | 内核动态探针；研究用它定位 `sap_validate_chan` 等函数行为。 |
| **WMI** | 高通 Wi-Fi 驱动与固件之间的消息接口。 |
| **PSOC** | 高通平台策略配置对象；`enable_sbs`、SCC 模式等都在这里。 |
| **INI** | 厂商配置文件（如 `kiwi_v2`），磁盘值 ≠ 当前加载值。 |
| **BDF / OTP** | 板级数据/一次性可编程区；历史文档曾把 6 GHz 限制归因于此，未证实。 |
| **国家码** | 监管区域码（本机 CN）；项目不自动修改。 |

---

## 二、Android 与权限

| 术语 | 本项目中的含义 |
|---|---|
| **Framework** | Android 系统服务层；热点配置最终落到 `WifiManager` / `TetheringManager`。 |
| **Binder** | Android 进程间通信机制。 |
| **Parcel** | Binder 的序列化容器；完整配置以 Parcelable 形式复制/写回。 |
| **AIDL** | Android 接口定义语言；`IWifi`、`IHostapd` 的版本查询走稳定 AIDL。 |
| **ServiceManager** | 获取系统服务 Binder 的入口；dex 通过反射访问。 |
| **IWifiManager** | Wi-Fi 系统服务的隐藏接口；能力查询、配置提交用到。 |
| **ITetheringConnector** | 网络共享服务接口；启动/停止热点用到。 |
| **SoftApConfiguration** | 热点配置对象（SSID、密码、频段、信道、安全类型等）。 |
| **TetheringRequestParcel** | 网络共享请求；`connectivityScope=1` 表示全局。 |
| **dumpsys** | 读取系统服务状态；`dumpsys wifi` 是 status 的主要来源。 |
| **Shizuku** | 通过 ADB 权限运行特权代码的桥；本项目用 UID 2000。 |
| **UID 2000** | Android 的 shell 用户；Shizuku/ADB 通道的身份。 |
| **Root / UID 0** | 最高权限；能访问 hostapd 控制套接字、私有目录等。 |
| **SELinux** | 强制访问控制；项目不修改其策略。 |
| **ART** | Android 运行时；Rust 核心刻意避开它，减少启动开销。 |
| **dex** | Dalvik Executable；`binderbridge.dex` 由 `app_process` 拉起。 |
| **app_process** | Android 上直接运行 Java/dex 的入口。 |

---

## 三、项目内部

| 术语 | 含义 |
|---|---|
| **wifi7core** | Rust 核心 CLI/库；所有领域规则与编排都在这里。 |
| **binderbridge** | Java dex 胶水层，负责反射、Parcel 往返、配置事务/检查点。 |
| **apply** | 应用射频配置并启动热点的用例；不是单条命令，含校验、提交、核对。 |
| **settle_radio** | 启动后的厂商修正钩子；OPPO 实现用 hostapd CSA 修主信道。 |
| **verify** | 连续两次采样核对频段/主信道/频宽；不符返回非零。 |
| **capabilities** | 只读能力查询（Framework/驱动/系统声明）。 |
| **links** | 只读 AP 接口快照；不是 MLO 证据。 |
| **mlo-diagnostics** | Root 只读 MLO 前提诊断；不激活。 |
| **mlo-experiment** | 双链路几何规划 + 只读预检；不创建 link。 |
| **mlo-checkpoint** | Root 私有完整配置检查点：create/status/check/discard。 |
| **config-transaction** | 保存闲置开关的事务：prepare/apply/restore/discard。 |
| **idle-timeout** | 读取/设置"无人连接自动关闭"策略；不启停热点。 |
| **keep** | 事务里的"保留当前值"路径；用于验证全流程但不改设置。 |
| **checkpoint** | 完整配置快照（1.7.0）；与 1.8.0 的事务是两套东西。 |
| **transaction** | 带意图、候选、读回、恢复的写入流程（1.8.0）。 |
| **L0～L4** | 证据级别：配置意图 → Framework → 运行快照 → 驱动/内核 → 对端。 |

---

## 四、容易混淆的对比

### checkpoint vs transaction

| | checkpoint（1.7.0） | transaction（1.8.0） |
|---|---|---|
| 目的 | 保存/查看/校验/清除完整配置 | 在保护下修改一个闲置开关 |
| 是否写配置 | 否 | 是（仅闲置开关布尔值） |
| 是否可恢复 | 不自动恢复 | 有受保护恢复路径 |
| 文件 | Root 私有 checkpoint | Root 私有事务记录 + 候选 |

### 160 MHz vs 主信道

- **160 MHz** 是频宽；
- **36** 是主信道；
- 请求 160 MHz 可以配自动 ACS，也可以配明确主信道；
- 明确主信道需要设备能力允许，且厂商不覆盖；PHY120 上后者要 Root CSA。

### 请求 Wi-Fi 7 vs 运行 Wi-Fi 7

- 请求 = 配置位（EHT/802.11be）；
- 运行 = 客户端关联后实际协商的协议/MCS/频宽；
- 2882 Mbps = 2×2 / 160 MHz / 4096-QAM 的理论峰值，不是实测吞吐。

### MLO vs 双频/双 AP

- **双频/双 AP**：两个独立接口，可能各自工作；
- **MLO**：两个 link 属于同一个 MLD，需要共同 MLD ID、link ID、生命周期；
- 两个 AP 拿到不同 vdev ≠ MLO；单条 MLD 链路 ≠ 双链路/HBS。

### HBS vs SBS

- **HBS**：不同频段同时收发；
- **SBS**：同频段/子带并发的策略位；
- `enable_sbs=1` 只是"允许采用固件初始 SBS 位"，不强制该位为 1，也不证明物理并发。
