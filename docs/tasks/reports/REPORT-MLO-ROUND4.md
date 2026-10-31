# MLO 第四轮：OEM 通用命令与运行消费者缺口

2026-10-11。复用第三轮身份、能力报告、native 库及已经闭合的反汇编；本轮未重新查询能力基线。

## 1. 裁决：B，等待具体同构建材料

**本轮尚未确认可调用的 AP MLD 创建路径，不能提交有证据支持的最小开启命令。** 新增进展是：确认旧 OEM Java 材料与当前设备文件字节相同，闭合三个通用命令入口的 Java 转发、事务和返回语义，并核实其中确有 SoftAP 控制调用者。但已核实的 AP 操作是既有热点控制，没有形成 AP MLD/link 创建链。

选择 **B：具体 native 材料/运行关联缺失，等待补充**。在本轮已审计调用者内未找到明确 AP MLD 操作，是有覆盖边界的否定结果；不能扩大为硬件不支持或所有 OEM 路径不存在。标准路径和 OEM 路径分别保留缺口。没有建立 AP MLD、验证客户端关联或多链路数据；也没有新验证 bridged 运行。

## 2. 当前组件对应关系

持久证据根目录 **E**：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round4/`。第三轮目录记为 **R3**：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round3/`。旧输入绝对路径和既有哈希见 `E/INPUT-REFERENCES.json`。

本轮一次定向 `sha256sum`，三项全部与旧持久输入一致，没有重拉 JAR 或全量重算旧证据哈希：

| 当前设备组件 | SHA256 | 可确认范围 |
|---|---|---|
| `/system_ext/framework/oplus-wifi-service.jar` | `69ae13330cb7f8d43e14d2f99ca725da6d698a1134fc3e5ddd0470c284be3c24` | OEM Wi-Fi Java 服务、适配器、接口及本轮调用者的磁盘字节对应 |
| `/system/framework/oplus-framework.jar` | `3b47a02bec547b3218f8a9ff94e11bb443e985b9b980314a9e0bedd82df8af78` | OEM Framework 输入对应 |
| `/system/framework/oplus-services.jar` | `bca5f72c4daf7a5aaacd78e5b8f82431cc371169dee6cc7ab42f87170bce2180` | OEM system 服务输入对应 |

这排除了“本轮使用的三份旧 JAR 已与当前磁盘组件不同”这一候选；**不证明进程内所有已加载代码、native 服务实现或当前分支取值**。身份/fingerprint 复用第三轮，不将旧 PID 称为本轮新快照。

| 版本/身份层次 | 证据及边界 |
|---|---|
| OEM VINTF 声明 | 第三轮 ODM manifest 声明 `vendor.oplus.hardware.wifi` version **9**，实例 `IOplusWifiService/default` |
| 当前 Java 请求身份 | 精确匹配的 `IOplusWifiService.DESCRIPTOR` 为 `vendor.oplus.hardware.wifi.IOplusWifiService`；适配器拼接 `/default` |
| Java 接口定义版本 | 已有具体方法与事务映射；所查优化后的 Java 定义未取得可用 VERSION/HASH 常量或 `getInterfaceHash` 方法，不能据此给 Java 接口命名“v9”或推断远端无 hash |
| OEM 运行版本 | 已确认 Java getter 事务 `16777215` 后读取一次，退出 **10**，`Service ... does not exist`，未取得运行版本 |
| OEM 运行 interface hash | **unknown**；未猜事务号调用 |
| 标准 HAL 版本门槛 | OEM version 9 与标准 `android.hardware.wifi` 版本不同，不能拿来满足标准 HAL ≥3 条件 |

当前磁盘 Java 的绑定路径：

```text
OplusWifiHalService.createOplusWifiHal
  → serviceDeclared(): Android ≥T && ServiceManager.isDeclared(descriptor/default)
  → 优先选择 OplusWifiHalServiceAidlImpl，否则尝试 HIDL
  → initialize: registerForNotifications(descriptor/default, callback)
  → onRegistration: IOplusWifiService.Stub.asInterface(Binder.allowBlocking(binder))
  → mIOplusWifiService
```

上述为**已确认代码逻辑**；本轮未独立取得运行时选中适配器/绑定对象快照。服务列表和 manifest 沿用第三轮，getter 的 shell 入口失败不证明服务真实不存在，也未确定失败唯一原因是 SELinux。

## 3. 三个入口的最短 Java 链和返回含义

业务调用者 → `OplusWifiHalService` → 选中的 AIDL 适配器 → `IOplusWifiService.Proxy` → OEM Binder 服务。native dispatcher 函数尚缺。

| 方法 | 确认的参数编码/事务 | Java 返回实际含义 |
|---|---|---|
| `executeDriverCommand(String)` | descriptor token + 单个字符串；事务 **8**，flags=0；读取异常状态；远端方法 Java 签名为 void | 适配器无异常返回 true；不是驱动接受、AP 创建或异步完成证明 |
| `executeDriverCommandWithResult(String)` | token + 字符串；事务 **9**，flags=0；可选读取 `OplusWifiServiceResult` 输出对象 | 适配器仅在 `oplusWifiServiceStatus==0` 时返回 `.result`，否则/异常返回 null；native status=0 的定义、输出完整性及完成语义尚缺 |
| `sendSupplicantCommand(String)` | token + 字符串；事务 **20**，flags=0；读取异常状态；远端 Java 签名为 void | 适配器无异常返回 true；名称不能限定实际命令只面向 STA |

Binder flags=0 表示同步应答，不等于无线操作同步完成。公开 OEM Java 服务中的前两项先执行 `enforceAccessPermission()`，要求 `oplus.permission.OPLUS_COMPONENT_SAFE`。这不是直接 native 服务的完整权限模型；未证明 UID2000 或普通应用拥有可执行控制入口，未用控制事务测试权限。

静态锚点（旧文件路径在 `E/analysis/verified-excerpts.json` 中保存）：

- `IOplusWifiService.java`：249/269/438 行，三个 proxy；1000 行，版本 getter。
- `OplusWifiHalServiceAidlImpl.java`：34 行实例名、132 行绑定、368 行声明检查、389 行通知注册；539/570/634 行适配器返回处理。
- `OplusWifiServiceImpl.java`：252 行权限、1094/1099 行对外入口。

## 4. 已核实的命令构造者：有 AP 控制，但未形成 AP MLD 操作

以下为**静态代码记录，不是待执行命令清单**；本轮没有调用其中任何命令。

| 调用者与准确构造 | 参数来源/对象 | 可以区分的候选、返回边界 |
|---|---|---|
| 已有 `OplusSoftApManager.setSoftapBCEnable`：`WIFI_SOFTAP_BC enable <iface>` / `WIFI_SOFTAP_BC disable <iface>` → `executeDriverCommand` | 已有 `mSoftapIfaceName` 须通过集合检查；enable 还要求布尔参数真且 `mApState==13` | 确认 SAP 控制语义与显式 AP MLD 创建不同；BC 的 native 实际动作未闭合，不扩写缩写。调用者不验收多链路结果 |
| 新核实 `OplusSoftApCSAForPhoneClone`：`/vendor/bin/hostapd_cli -i <softApIfaceName> chan_switch 6 <primaryFreq> bandwidth=80 center_freq1=<centerFreq> sec_channel_offset=<offset> vht` → **`sendSupplicantCommand`** | `WifiStateMonitor.wifiState.softApIfaceName`；传入目标经 5G80M helper 计算频率、中心频率和偏移 | 排除“sendSupplicantCommand 一定仅面向 STA”；确认既有 SoftAP 信道切换调用意图，不是 AP MLD/link 创建。该方法还忽略适配器布尔结果并在未抛异常时返回 true；另有 CSA 消息/超时处理，不能把 true 当异步完成 |
| 新核实 `OplusSapAccelerate.executeSapAccelerateFuncControl(z)`：Qcom 分支把 `/vendor/bin/cat /sys/class/net/wlan0/oplus_sap_acc_enable` 或 `_disable` 送入 `executeDriverCommandWithResult` | `PlatformUtils.getProductPlatform()==1`，布尔控制参数；本类日志明确标为 Qcom 功能启停 | **读取外观不能证明无副作用**：调用者用于控制 SAP 加速。native/sysfs 实现缺失，未读取这些节点，不认作安全查询或 AP MLD 命令 |
| 同类 MTK 分支：`/odm/bin/iwpriv_vendor wlan0 driver 'enable_oplus_sap_accelerate'` / `'disable_oplus_sap_accelerate'`；统计方法用 `'get_oplus_sap_acc_statistic_data'` | platform==2；统计返回按冒号/逗号解析为两个 long | 区分平台分支、控制与统计；统计名称不能证明不清计数/无副作用。与本机 Qcom AP MLD 的关系未建立，因此不执行或继续扩展 |
| 新核实 `OplusRouterBoostMscsState`：`-i <primaryIfname> MSCS add/change up_bitmap=f0 up_limit=<priority> stream_timeout=60000 frame_classifier=<fields>`，或 `MSCS remove` → `sendSupplicantCommand` | 连接 `WifiInfo` 的 IE127 检查对端 AP 支持；primaryIfname 空串退回 wlan0；priority 默认7、classifier 默认`0401040000000000000000000000000000`，均可被 setter 更新 | 这是手机客户端向所连 AP 请求 MSCS QoS，不是 SoftAP AP MLO 创建。调用后本地 enabled 状态更新不能证明对端接受 |
| 新核实 `OplusWifiSelfRecovery.lambda$setInterfaceUpOrDown$0`：`/vendor/bin/ifconfig wlan0 up` → `executeDriverCommandWithResult` | Handler 投递；bool 为真且本地 mInterfaceUp 为假；固定 wlan0 | 明确反例：WithResult 承载接口状态变更，不是纯查询。返回字符串未用于多链路验收 |

新文件锚点：`E/analysis/OplusSoftApCSAForPhoneClone.java:261`、`OplusSapAccelerate.java:86`、`OplusRouterBoostMscsState.java:398`、`OplusWifiSelfRecovery.java:732`。旧 `OplusSoftApManager.java:1194` 直接复用。

### 搜索覆盖及限制

只对这三个同字节 OEM JAR 的 DEX 建立一次三个准确入口名的候选索引；52 个目标方法引用、179 个候选调用方法包含接口/适配器、多平台分支及潜在假阳性，**不是179个已验证调用者**。辅助脚本按 halfword 寻找 invoke 候选，未证明所有指令边界，字符串也仅是同方法候选字面量。完整结果在 `command-ref-candidates.json`；摘要展示有长度限制，原 JSON 保留全部候选。

本轮新增4个指定类的 JADX 输出，结合已有 SoftAPManager、接口/适配器和服务代码验证上表；接受的目标方法没有 JADX 重建失败标记。未对179项全量反编译，未追反射、动态生成命令、未列出应用/native 发起者；索引未确认出 MLD 创建命令不能等同穷尽。没有重新反汇编第三轮函数，也没有驱动扫描。与任务无关的频率/监管命令候选不执行、不继续追踪。

## 5. native 与运行服务关联：补充了什么、仍缺什么

1. 一次命名范围枚举 `/vendor/lib64/*oplus*wifi*`、`/system_ext/lib64/*wifi*`、`/system/lib64/*wifi*`、`/odm/lib64/*oplus*wifi*`。找到 `vendor.oplus.hardware.wifi.supplicant-V5-ndk.so` 和 keystore/display 相关库，未在该范围定位 OEM Wi-Fi dispatcher 实现库；ODM glob 无匹配使整体退出1，但其他目录输出有效。没有扩成全库扫描或把 supplicant V5 当 AP MLO 实现。
2. 第三轮 OEM 主程序 sync 读取拒绝后，本轮首次用普通 shell `cat /odm/bin/hw/vendor.oplus.hardware.wifi-aidl-service`，退出1、Permission denied、零字节；没有重试，不改权限。故 dispatcher 到 native 命令消费函数仍缺失。
3. 标准 hostapd 主程序过去的 shell/sync 拒绝和 maps 拒绝直接复用，不重复试探。复核已有 `R3/analysis/hostapd-v1-shell-dynamic.txt`：V1 库 SONAME 和它自身的 `DT_NEEDED` 指向 binder_ndk/cutils/libc++/libc/libm/libdl；**出向依赖不能倒推出 hostapd 主程序依赖此库**。没有新 ELF 能补齐这条反向关系。

层次必须分开：init/VINTF 说明预期组件位置；主程序 `DT_NEEDED` 才能证明该 ELF 声明依赖；命名空间/文件存在只支持可能加载；可信运行映射支持实际装载；具体调用关系还需解析/分发实现或合法运行证据。当前后三层没有因此自动补齐。

第三轮解析器结论原样保留：所取 Hostapd V1 `IfaceParams::readFromParcel`（ELF VA `0xee7c`，末尾跳转 `0xefc4`）跳过尾部 usesMlo；**条件是运行服务确实使用该函数**。仅引用第三轮 `*-target-disassembly-v2.txt`，没有重做反汇编。

## 6. 标准与 OEM 候选路径分别裁决

“已确认”限已见代码/材料；“条件成立”指依赖尚未证实的前提，不代表已在设备执行。

| 候选 | 控制入口 | 参数转换 | native 消费 | AP MLD 操作 | 观测结果 |
|---|---|---|---|---|---|
| 标准 Framework → HAL/Hostapd | **已确认** Java 入口/gate；第三轮缓存 gate 为false | **已确认** Java usesMlo 序列化及版本分支 | **条件成立**：若使用所取V1解析器则跳过尾部；**缺失**主程序依赖/运行调用关联 | **缺失**运行实现中的创建链 | **缺失**，未发创建请求 |
| OEM 三个通用命令 → OEM 服务 | **已确认**同字节客户端 descriptor/8、9、20事务；**缺失**shell控制权限证明 | **已确认**字符串原样入Parcel及上表构造；**缺失**AP MLD命令参数 | **缺失**服务dispatcher、命令解析及底层调用 | **缺失**MLD身份/link ID/affiliated AP的创建或配置 | **缺失**，未调用控制命令 |
| OEM SoftAP BC/CSA/加速调用者 | **已确认** Java AP相关控制意图 | **已确认**目标是已有AP接口/固定wlan0，未见MLD字段 | **假说**命令按意图到达驱动/hostapd，尚无native验证 | 已审计调用者**未取得**AP MLD操作证据 | **缺失**，不能报开启成功 |
| MSCS/此前setMloMode等STA线索 | MSCS调用者**已确认**客户端对象；setMloMode沿用旧符号线索 | MSCS QoS参数**已确认**；STA MLO模式不得替代AP配置 | MLO模式消费者及作用范围未在本轮扩大分析 | **缺失**到SoftAP创建的关联 | **缺失**AP MLO证据 |

## 7. 最小补充条件与下一步停止点

| 仍需区分的两个候选 | 最小材料 | 到手后限定工作 |
|---|---|---|
| OEM只转发常规命令 / OEM存在AP MLD扩展 | **同构建** `/odm/bin/hw/vendor.oplus.hardware.wifi-aidl-service` ELF；其所需实现库；最好附冻结的对应AIDL定义/版本hash依据 | 仅追8、9、20事务的dispatcher与确切命令消费者；先定位AP MLD/link字段和动作，最多形成可审查实验，不猜命令 |
| hostapd确用所取V1解析器 / 使用替代实现 | **同构建** `/vendor/bin/hw/hostapd` ELF及实际解析实现库 | 先DT_NEEDED/重定位，再addAccessPoint→配置/创建的最短链；若只有依赖，不升级为实际调用事实 |
| 磁盘预期实现 / 实际运行消费者 | 已有合法只读运行版本/hash或可信装载/调用记录；如无接口则需要另行审查的观测权限/工具条件 | 不自动Hook、提权或部署；maps被拒绝的同入口不重复 |

材料须对应第三轮 fingerprint：`OPPO/PHY120/OP5660L1:16/UKQ1.231108.001/U.46095f9-20df54a-21294a2:user/release-keys`，提供来源、构建标识、ELF build ID/哈希；邻近机型或仅同Android版本不能替代。用户提供的合法同构建 OTA/镜像中的对应文件是可行离线补充方式，取得镜像不等于授权刷写。

建议等待这些具体材料。当前不存在已证实可安全调用且能回答AP MLD问题的OEM查询命令，不为“再试一下”扩大扫描或执行疑似getter。若后来找到写入口，先提交准确命令语义、影响对象、原值读取与备份、恢复顺序及异步AP/客户端/每link数据验收；现在缺少这些前提，不能给出可执行或可回滚的开启方案。

## 8. 实际操作、失败、完整性

设备侧仅4次ADB读取：3份组件哈希（退出0）、指定库名枚举（退出1，部分目录有效）、OEM版本getter（退出10）、OEM主程序shell读取（退出1，拒绝）。准确含超时包装的argv、时间、双流及退出状态见 `E/operation-index.json` 与逐项JSON。没有控制命令、热点创建/重启、配置修改、部署或完整dumpsys；6GHz与GhostLock/提权工具研究未开展，旧补丁未合并安装。

设备读取窗口为北京时间15:55:38～15:58:12；累计采集约0.461秒，双流文本1464字节，未取得新的ELF文件（零字节拒绝输出保留，非可分析材料）。

采集采用现有UID2000与第三轮已用采集器：文本远端10秒/主机15秒、单项256KiB；文件远端35秒/主机45秒、单项64MiB。远端toybox timeout以TERM及1秒后KILL设限；主机限时/输出上限触发时清理本地进程组。整轮20分钟、累计ADB240秒、最多30次、文本4MiB/文件128MiB预算未用满，不因额度剩余继续无目标尝试。

4项原始输出全部完整，未超时或触发采集截断；**完整采集错误输出不等于查询成功**。本地主进程均回收、进程组均消失；远端清理没有独立验证，记unknown。未新增待回滚设备配置；读取可能引起日志、缓存/atime等附带变化，不声称零内部状态影响。部分会话展示被截断，磁盘原始输出/候选索引完整，关键段已定向复核。

新增4类反编译均退出0，无新增native函数反汇编。最终新材料哈希、原始证据一致性和文档快照见 `E/SHA256SUMS`、`E/validation.json`；旧证据及历史日志未覆盖。只交付调查文档与证据，未编码生产CLI/UI，因此未运行产品测试。
