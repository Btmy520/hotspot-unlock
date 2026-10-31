# 本机 AP MLO 第一阶段可行性报告

日期：2026-10-11。状态：**离线调查完成，供审查；未编码、未执行设备命令或设备变更。**

## 1. 阶段答案

**本机构建有明确的 AP MLO Framework 控制分支，不止 `be=true` 或普通双 AP 请求；但尚未证明它在本机可调用并贯通 native HAL、hostapd、驱动和固件。历史样本显示该 Framework 入口的资源门槛关闭。**

**双频 bridged 也不能宣布已经支持。** 虽然历史资源开关为 true，但同一样本的 HAL 并发组合没有 AP_BRIDGE，已有能力查询没有报告 bridged。资源开关与完整可用能力必须分开。

因此，本轮既没有建立 AP MLD，也没有证明 2.4GHz＋5GHz bridged 热点可运行，更没有 MLO 关联或多链路数据证据。不能回答成“设备只提供 bridged”，也不能回答成“硬件不支持 MLO”。主目标尚未达成。

| 能力/对象 | 状态与时间边界 | 依据 |
|---|---|---|
| 多实例请求 API | 本机构建支持表达；实际启动 unknown | `setBands` / `setChannels` 与 SoftApManager 消费端 |
| 2.4GHz＋5GHz bridged | 历史能力报告未支持；当前运行 unknown | 资源 true，但历史组合缺 type 2，旧查询未报告 bridged |
| Framework AP MLO 分支 | 本机构建存在；历史资源值下入口门槛为 false | `usesMlo`；MaxNumberMLDSupported=0 |
| native AP MLD 控制链 | unknown | 缺匹配的 native 实现和远端字段消费证据 |
| AP MLO 广播/关联/链路数据 | unknown / 未验证 | 没有本机 AP MLD、link ID、关联帧或逐链路数据证据 |

查询状态独立记录：历史 hostapd 二进制读取为 permission-denied，不作为 capability 状态。读取权限不足不证明 AP MLO 不受支持。

## 2. 来源、对象与证据索引

持久目录：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-phase1/`（下称 E）。

- `INPUT-REFERENCES.json`：复用第 2 轮输入来源、SHA256、归档路径；仅检查存在性和大小，未重复全量哈希。
- `EXCERPT-INDEX.json`：4 组定向摘录，保留原文件与原始行号。
- `analysis/*.command.json`：10 个新增、定向 JADX 调用的完整 argv、时间、退出码、输入原哈希。相邻 `.java/.stdout/.stderr` 为结果。
- `TASK-MLO-DUALBAND.snapshot.md`、`SCOPE.md`、`worktree-before.txt`：任务、边界及工作树记录。
- 旧证据入口仍是 `../20261011-round10/ARCHIVE-INDEX.json`；未迁移、删除或覆写旧资料。

以下锚点的缩写：

- R2 = `../20261011-round10/archives/wifi7hotspot-round2-20261011-hqrs7krd`；C = R2 的 `analysis/country/decompiled/`。
- R5 = `../20261011-round10/archives/wifi7hotspot-round5-20261011-_j6ctmqf/evidence/PHY120/U.46095f9-20df54a-21294a2/round5/before/live-capture/`。
- B0 = `../20261011-round10/archives/wifi7hotspot-baseline-20261011/evidence/PHY120/U.46095f9-20df54a-21294a2/baseline/before/`。
- 本轮分析均为本机已提取 JAR 的反编译或已保存模块符号。Java 行号是分析锚点，不是原源码行号或运行时地址。

历史身份：PHY120 / `359a1c59` / Android 16 / 构建 `U.46095f9-20df54a-21294a2`。本轮未重新验证在线设备身份或当前配置。FastConnect/WCN 商品型号仍属用户描述，不能替代本机能力取证。

R5 `report.json` 记录采集时间 `1791654779937` ms、退出 0、810741 字节、未截断。报告中以下运行值只对应这份旧样本。SSID 含 MLO 的已保存 STA 网络不构成本机 AP MLO 证据。

## 3. 可表达的配置和权限边界

| 入口 | 本机实现语义 | 版本/权限与局限 |
|---|---|---|
| `SoftApConfiguration.Builder.setBands(new int[]{1,2})` | 构造两个 band→channel=0 条目，多实例意图 | 本机 S+ 检查；数组长度 1～2，重复 band 会被 SparseIntArray 合并；不是创建成功 |
| `setBand(1|2)` | 只有一个条目，候选频段 mask | 不作为双实例失败后的等价回退 |
| `setChannels(SparseIntArray)` | 1～2 个条目；0 表示 ACS；非零验证信道与单 band 配对 | S+；克隆并替换整个 channel map |
| `setBand` / `setChannel` | 重建单条目 map | 后调用会覆盖前面的多实例请求 |
| `setIeee80211beEnabled(true)` | 保存 EHT 意图 | T+；独立于内部 `usesMlo`。Builder 没有显式 AP MLD 地址/link ID setter |
| `IWifiManager.setSoftApConfiguration(config,"com.android.shell")` | 验证并保存、通知 ActiveModeWarden | package/UID 校验，需配置覆盖权限或 NETWORK_SETTINGS；必须检查 boolean 返回值 |
| `startTetheredHotspot` | 请求启动，随后异步状态机执行 | NETWORK_STACK 或 MAINLINE_NETWORK_STACK；不得因 UID2000 就假定所有入口获权 |
| 现有工程 Tethering Binder bridge | 现有 shell/Shizuku 调用路径线索 | 隐藏 API、签名和权限依 ROM；本轮未验证新的双频 apply/stop |
| `cmd wifi get-softap-supported-features` | 检查 bridged bit 42、STA+bridged bit 41，以及 `isMLDApSupportMLO()` | 本机 shell 非特权命令表内；旧输出仅 ACS、WPA3 SAE |
| `cmd wifi get-wifi-supported-features` | 格式化 ActiveModeWarden 功能集 | 本机 shell 非特权命令表内；是 Framework/缓存能力，非当前空口 |

锚点：E `analysis/SoftApConfiguration.java:818,828,847,856,1010`；C `WifiServiceImpl.java:1107,1763,2825,2971`；C `WifiShellCommand.java:119,1517`；B0 的 `softap-features.stdout`、`wifi-features.stdout`。

`cmd wifi start-softap` 虽有 `bridged_2_5` 语法，但未列入该类非特权命令清单，不能给 UID2000 当作可直接执行方案。旧 shell 类复杂 switch 有反编译重建局限，本轮未运行写命令验证其行为。

当前产品仅有单 `band/channel/bandwidth`：`binderbridge/.../Main.java:69`、`rust/wifi7core/src/orchestrator/payload.rs`。存在反射异常吞掉、未检查配置提交返回值、同步请求当成功的问题。新增功能前应独立修复错误传播和异步验收；本轮未改这些代码。

## 4. 两条控制路径与 AP MLO 门槛

```mermaid
flowchart TD
    A[SoftApConfiguration 多条 channels + EHT 意图] --> B[SoftApManager 配置和并发检查]
    B --> C[内部 useMultilinkMloSoftAp 判定]
    C --> D[WifiNative / WifiVendorHal / HalDeviceManager]
    D --> E[WifiChipAidlImpl: ApIfaceParams.usesMlo]
    B --> F[WifiNative.startSoftAp / HostapdHal]
    C --> F
    F --> G[HostapdHalAidlImp: IfaceParams.usesMlo + instances + channels]
    E -.远端消费未闭合.-> H[native HAL / hostapd OEM]
    G -.远端消费未闭合.-> H
    H -.调用关系未知.-> I[本机驱动存在 AP MLO 符号]
    I -.当前能力和配置未知.-> J[固件 / 空口]
```

### 4.1 Framework gate 的具体条件

C `SoftApManager.java:300,335`：构造时读取能力、最大数量和已存在 MLD 计数，保存 `mIsUsingMlo`。条件包括 T+、配置非空、be=true、`getBands().length>1`、`mIsMLDApSupportMLO` 和 `is11beAllowedForThisConfiguration(...)`。

C `WifiNative.java:1528`：

```text
isMLDApSupportMLO = WifiGlobals.isMLDApSupported()
                   && cachedCompleteFeatureSet.get(63)
isMultipleMLDSupportedOnSap = cachedCompleteFeatureSet.get(64)
```

E `WifiGlobals.java:407` 使用资源整数 `2131034238 != 0`。R2 资源表将它映射为 `0x7f05007e / config_wifiSoftApMaxNumberMLDSupported`。E `WifiManager.java:596,610` 明确定义 64=`WIFI_FEATURE_MULTIPLE_MLD_ON_SAP`、63=`WIFI_FEATURE_SOFTAP_MLO`。这些是本地 BitSet 位索引，**不是 SoftApCapability 的 long mask，也不是 band mask**。

R5 `dumpsys.stdout:13135` 的 MaxNumberMLDSupported=0，足以让上述资源谓词在该值下为 false。不把此旧值当今天实时值，也不把聚合 `SupportedFeatures` 列表直接当原始驱动 feature set。

其他门槛：

- C `ApConfigUtil.java:523`：EHT 资源支持、MLD 数量预算、安全类型；open(0)、WPA2(1)、OWE transition(4) 禁用 11be，见 `:78,86`。优先保持已有兼容的 WPA3 SAE，不同时改安全配置和拓扑。
- `getMaximumSupportedMLD():537` 对资源≤0还有 1/2 的容量回退；**容量回退不等于 AP MLO gate 打开**。`SingleLinkMloInBridgedModeSupported=false` 在这里影响容量，不能简单写成“双链路 MLO 开关”。
- E `ActiveModeWarden.java:2258` 的 current MLD 计数按已启动 manager、be 意图、bridged 与 isUsingMlo 计算：非 MLO bridged 计 2，MLO bridged 计 1。它是资源预算，不是从空口发现 MLD。
- C `WifiNative.java:3338` 从 extended feature 数组或旧 long 读取缓存；更新来源包含 supplicant/vendor 功能合并，不能视作本轮固件实时值。
- C `SoftApManager.java:839,887` 后续可能缩减配置或禁用 EHT；`mIsUsingMlo` 构造赋值不能替代最终提交配置/远端运行状态。

### 4.2 Wi-Fi HAL / Hostapd HAL 的传输锚点

- E `HalDeviceManager.java:225,1891` 将 `SoftApManager.isUsingMlo()` 传向创建 bridged iface。
- C `WifiChipAidlImpl.java:160,175`：仅 Wi-Fi AIDL 服务版本≥3 时，调用 `createApOrBridgedApIfaceWithParams` 携带 `usesMlo`；旧分支不携带此字段。**Wi-Fi HAL 当前远端版本未确认，不与 Hostapd 版本混用。**
- C `WifiNative.java:2059` → E `HostapdHal.java` → C `HostapdHalAidlImp.java:253,916`：`addAccessPoint` 携带 usesMlo、实例名字和 channel params。
- E `IfaceParams.java:23` 与序列化方法确认上述字段被写入本地 Parcel，不只是未使用的声明。
- R5 `dumpsys.stdout:13098`：Hostapd 使用 AIDL，历史远端版本 1；本地实现声明版本 3。`prepareIfaceParams` 写 usesMlo 没有相应版本 gate，但不能据此推定远端版本 1 实现会读取/执行该字段。缺同构建 native 实现，亦不能仅凭版本号宣布所有 OEM MLO 扩展不存在。

### 4.3 MLD 身份、link ID 与 affiliated AP

C `HostapdHalAidlImp.java:415` 的 `onApInstanceInfoChanged` 读取 HAL `ApInfo.mldMacAddress`，经 C `SoftApManager.java:221` 写入 `SoftApInfo.mMldAddress`，E `SoftApInfo.java:146` 可取回。

已定位的是 **HAL 上报入口**；谁在 native 生成 MLD 地址仍未定位。`IfaceParams.instanceIdentities` 是接口实例名称，不是 link ID。检查的 SoftApConfiguration、IfaceParams、ApInfo、SoftApInfo 未提供显式 link ID 字段；不得把数组索引、wlan 接口编号或 BSSID 当 link ID。

affiliated AP 集合、Basic Multi-Link element、MLD/link 地址映射的生成仍在 native/固件缺口中。此处使用任务书的 802.11be 术语，未以未核对的 IEEE 条款编号作为证据。

## 5. Bridged 独立能力核查

| 资源 | 类型 / 包内默认 | 历史缓存值 | 消费语义 |
|---|---|---|---|
| config_wifiBridgedSoftApSupported | bool / false | true | 还需 HAL create type 2 组合 |
| config_wifiStaWithBridgedSoftApConcurrencySupported | bool / false | false | 再叠加 STA+AP_BRIDGE 组合；不能默认 Wi-Fi upstream 可保留 |
| config_wifiSoftApSingleLinkMloInBridgedModeSupported | bool / false | false | 最大 MLD 容量回退之一，不证明多链路聚合 |
| config_wifiSoftApMaxNumberMLDSupported | integer / 0 | 0 | `isMLDApSupported` gate 与容量计算有不同消费语义 |
| config_wifiSoftapIeee80211beSupported | bool / false | true | EHT gate，不足以证明 AP MLO |
| config_wifiFrameworkSoftApShutDownIdleInstanceInBridgedModeTimeoutMillisecond | integer | 300000 ms | 空闲实例可被关闭 |
| config_wifiFrameworkSoftApDisableBridgedModeShutdownIdleInstanceWhenCharging | bool | false | 不默认接电即可保留空闲实例 |

锚点：R2 `analysis/resources/aapt2-resources.stdout`；R5 `dumpsys.stdout:13115` 起；C `ApConfigUtil.java:537,703,715`；C `SoftApManager.java:362,1085`。包内默认与运行缓存不同属正常覆盖结果，本轮未鉴定具体 overlay 来源，也不写 overlay。

R5 `:541` 和 `:1468` 的组合类型为 `[0]×2`、`[0]+[1]`、`[0]+[3]`、`[0]+[4]`，没有 `[2]`。本机 E `HalDeviceManager.java:74,673,1477` 对应 0=STA、1=AP、2=AP_BRIDGE、3=P2P、4=NAN。**不能把 type 4 当 bridged，也不能把两个 STA 当 AP+AP。**

E `ActiveModeWarden.java:2146` 只有完整 bridged 谓词通过才补入 bit 42。旧功能列表未列出 WIFI_FEATURE_BRIDGED_AP，与组合缺口一致。`radioCombinations=null / bandCombinations=null` 不能确定 2.4＋5 AP 链路对。DBS 功能名不填补该缺口。

一个 SoftApManager 可管理多个实例；本轮没有以 manager 数量推断 bridged。上游 STA、接口优先级或空闲回收也可能使双实例请求退成单实例，见 C `SoftApManager.java:935`。

## 6. OEM、驱动与观测工具的覆盖范围

复用了 R2 的 OplusSoftApManager、OplusWifiServiceImpl、PlatformUtils，以及第 6 轮 OplusWifiIfaceService/OplusWifiHalService/AidlImpl/IOplusWifiService 已有分析，定向检索 MLO/MLD 及 AP 配置。已定位的 OEM SoftAP 改动主要是 EHT/AX 配置和能力查询，未在这些已检查入口找到明确 AP MLD setter。未穷尽混淆实现、vendorData 协议或所有 native 服务，不作不存在证明。

驱动只查已保存符号索引，没有重新反汇编：

| 本机模块符号 | `.text` 节偏移 | 证据边界 |
|---|---|---|
| policy_mgr_is_mlo_sap_concurrency_allowed | 0x1649b4 | AP/SAP MLO 相关编译路径存在 |
| lim_mlo_ap_sta_assoc_suc | 0x4e0b54 | 同上，不证明关联发生 |
| lim_mlo_ap_sta_assoc_fail | 0x4e107c | 同上 |
| mlo_ap_link_start_rsp_notify | 0x4ed960 | 同上 |
| mlo_mgr_get_ap_link_by_link_id | 0x4fe688 | 同上，不证明已分配 link ID |

模块原哈希 `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`，复用旧记录。未沿监管/国家码/6GHz/内核字段路径继续攻坚。

主机已有 jadx、tcpdump；PATH 未找到 tshark。没有枚举或启用监听硬件，也没有抓包。兼容客户端型号、驱动、2.4＋5 MLO 能力和逐链路遥测尚待用户补充；目前不能说具备关联和数据验收条件。

## 7. 候选原因与下一步的区分价值

| 未决问题 | 要区分的候选原因 | 最小新增证据 / 前提 |
|---|---|---|
| 当前是否仍受旧门槛限制 | 历史限制仍在 / 构建或状态已变化 | 审查后一次有界现有 shell 功能查询；不要先启动热点 |
| bridged 不可用的层级 | 仅资源关闭 / HAL 组合未暴露或缓存不同 | 旧资料已显示资源 true 且组合缺失；若新报告变化，再对照准确组合，勿重复全量 dump |
| AP MLO gate 当前为何不通 | max-MLD 资源谓词 false / feature bit63 false / 其他门槛 | 聚合 shell 结果只证明组合谓词；分因还需定向资源与原始能力来源，不自动部署读取工具 |
| 代码能否落到 native | 本地新字段但远端未消费 / OEM 有对应实现 | 同构建 native hostapd/Wi-Fi HAL 可分析副本，或获准的接口版本/执行结果；不重试已拒绝读取 |
| 请求双实例后只有一个 | 并发降级 / 空闲关闭 / 启动失败 | 同一轮请求、有效配置、逐实例回调、失败码和时间线 |
| 有 MLO 广播但仅单链路业务 | 客户端不支持目标链路对 / 协商或活动链路策略限制 | 客户端能力、关联请求/响应、link ID、TID-to-Link mapping 与逐链路计数 |

可供后续审查的现有 UID2000 只读入口（**本轮未执行**）：

```sh
adb -s 359a1c59 shell cmd wifi get-softap-supported-features
adb -s 359a1c59 shell cmd wifi get-wifi-supported-features
```

它们存在于本机构建非特权清单且有旧输出。用于重新查询能力报告，结果可能来自缓存或组合谓词，不证明实时固件能力，也不使缓存自动失效。副作用主要是 Binder 查询及可能的功能日志，不启动扫描/热点或改配置；不证明 AP 已运行。执行前确认构建身份沿用是否成立；有界方案见 [准确查询方案](../briefs/PROPOSAL-MLO-CAPABILITY-REQUERY.md)。权限拒绝或无有效结果即停，不提权/换入口。此处不是新的执行授权。

## 8. 两条最小验证方案（均未执行）

### A. 2.4GHz＋5GHz bridged

1. 先证实现有接口报告完整 bridged 能力及合法链路组合。旧样本不满足，不能直接安排启动来替代门槛调查。
2. 满足条件且报告获审查后，在独立工作树准备 PoC：复制现有 SoftApConfiguration，保持 SSID、安全、密码和上游条件，仅以 `setBands({1,2})` 或 `{1:0,2:0}` 请求双实例；不得用候选 mask 静默回退。
3. 校验提交结果、异步启动/失败、实际配置与两个实例的标识/BSSID/频率/带宽，测试客户端分别接入与本地数据。双实例→单实例是降级结果，不是成功。
4. A 的验收只证明同一热点下两个实例。若内部 gate 自动选择 MLO，另存信令证据；不能由 A 自动升级为 B。

### B. AP MLO

1. 先补齐 gate、Wi-Fi HAL 参数通道和 native 消费依据。不得把资源改成 true 或改 max MLD 来伪造能力；当前条件不足，停止在此。
2. 条件满足后，单独审查 EHT＋多实例请求及允许的 2.4＋5 链路对。明确实际 MLO 模式，不能假定 STR、EMLSR、NSTR 或任意链路对均支持。
3. 空口核验 Basic Multi-Link element、共同 AP MLD 地址、各 affiliated AP/BSSID/link ID；HAL MLD 回调作为交叉证据，非唯一证据。安全/PMF/RSN 应与请求和客户端协商一致。
4. 兼容客户端关联请求/响应确认 MLD 身份及协商链路，再观察已建立、活动、承载数据的链路集合及 TID-to-Link mapping。关联不等于每条链路都有数据。
5. 仅在关联验证后用本地流量端点产生有界负载，采集同时间窗逐链路字节/包计数与对端接收证据。单信道或分次抓包可证明分别存在，不能证明同时传输；多监听器需时间同步误差。性能对照须固定客户端、位置、上游和负载，另定时长/重复数，不求理论 PHY 相加。

### 影响、回滚和停止条件

实际 PoC 会断开热点客户端，可能挤占 STA/P2P、改变上游、增加功耗/发热并触发驱动诊断。首次写前需明确 USB/现场恢复通道、设备身份、独占锁、当前 AP/Wi-Fi/上游状态，以及原 SoftApConfiguration 和所有 override 的精确快照。凭据留本地，不写普通日志。

恢复应只还原本次变更的配置与原开关状态，使用经验证的恢复入口，确认单频基线和原上游恢复。当前产品 apply 会自动 stop/start 且缺乏完整错误确认，不能作为已验证回滚。**未建立可验证快照/恢复方法前，不执行设备写操作。**

管理通道可能被切断、权限拒绝、能力不符、接口退化、启动失败、异常重启、回滚失败或无法归属链路身份时停止；不自动改安全、开 debug、改空闲定时器、换频段、重启或部署探针。

## 9. 阶段建议

先审查报告及 [schema/拓扑草案](../designs/DESIGN-MLO-TOPOLOGY-DRAFT.md)。建议下一阶段优先用已有有界能力接口确认历史限制是否仍在；若仍未报告 bridged/AP MLO，则等待同构建 native 材料及客户端/观测条件，不自动执行发射实验。

新信息不足时停止扩大静态扫描。即使后续 A 成功，B 的主目标仍需独立完成。6GHz 路线、旧诊断/UI 补丁继续保持暂停，不合并、安装或部署。
