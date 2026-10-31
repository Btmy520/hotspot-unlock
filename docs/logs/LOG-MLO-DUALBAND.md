# AP MLO 与双频 Bridged SoftAP 研究日志

## 第一轮：2026-10-11 / 第一阶段离线可行性调查

### 授权和边界

依据用户最新任务切换指令及 `TASK-MLO-DUALBAND.md` 第 11 节，先完整通读任务书和引用文档，复用已有身份、构建与离线材料，提交可行性报告及 schema/拓扑草案。最新指令要求先报告，优先于旧任务书中重复完整 dump/基线的示例。

本轮设备命令 **0**，设备写操作 **0**，产品代码修改 **0**。未安装、部署探针、重启、提权或修改资源。6GHz 路线保持暂停，未追加其日志；旧证据和诊断/UI补丁保留，未合并或部署。没有新增设备侧待回滚改动；既有设备状态没有在本轮重新验证。

### 直观成果

1. **找到明确 AP MLO 控制分支**：本机构建 `SoftApManager.useMultilinkMloSoftAp()` → Wi-Fi HAL `ApIfaceParams.usesMlo` 及 Hostapd HAL `IfaceParams.usesMlo`。这属于静态路径发现，不是开启成功。
2. **找到历史 gate 阻挡**：`WifiGlobals.isMLDApSupported()` 检查 max-MLD 资源非零；旧样本该值是 0。另需 feature BitSet 第 63 位，已用本机 WifiManager 常量确认是 SOFTAP_MLO，而非 STA MLO 或 SoftApCapability mask。
3. **否定“bridged 开关 true 就可用”的推断**：旧资源 true，但 HAL 组合缺 AP_BRIDGE(type 2)，旧 shell 能力输出无 bridged。双频阶段交付目前也未验证成功。
4. **定位身份观测入口与断点**：HAL `ApInfo.mldMacAddress` → Framework `SoftApInfo.getMldAddress()`；所查配置/回调类没有显式 link ID，native MLD生成、affiliated AP配置和空口链路身份未闭合。
5. 历史 Hostapd AIDL 远端版本为 1，本地代码版本 3；Wi-Fi HAL 参数入口另有≥3门槛，二者不能混用。当前 native 消费字段及固件能力未知。

### 实际操作及结果

- 通读 README、ARCHITECTURE、CONTRIBUTING、MLO任务书及引用的 REWRITE_ANALYSIS/6GHz协调要求；没有执行其中设备示例命令。
- 使用主机 `git status --short`、`git worktree list --porcelain`、`rg`、`sed`、Python读取并核查原证据位置与工作树；保留原有未提交文件及独立补丁分支。
- 创建持久目录 `/home/btmy520/wifi7hotspot-evidence/20261011-mlo-phase1/`。保存任务书快照、输入引用、工作树和授权边界，复用原哈希，仅校验输入存在/大小。
- 复用已有 Framework/OEM Java分析、资源表、历史完整dump与baseline功能查询。没有重采基线或运行 dumpsys。
- 用既有 jadx 新增 10 个缺失类的定向离线反编译：SoftApConfiguration、WifiGlobals、HostapdHal、HalDeviceManager、WifiManager、WifiHalAidlImpl、ActiveModeWarden、SoftApInfo、hostapd IfaceParams、ApInfo。每个调用主机超时60秒；本轮均正常退出0，未超时。完整 argv、时间及双流见 `analysis/*.command.json/.stdout/.stderr`。
- 检查新增结果未见 `JADX ERROR` 或 `Method not decompiled` 标记；仍以反编译为证据边界，不假定类型推断/控制流完全等同原源码。已有 WifiShellCommand 的复杂 switch 重建不用于声称写入口已验证。
- 对本机驱动仅查已保存符号索引，保存 5 个 AP MLO相关锚点；没有反汇编监管或任何已闭合内核路径。
- 执行 `analysis/extract_evidence.py`（退出0），生成4组共36条定向摘录与原始行号。没有复制旧完整dump到仓库。
- 主机 `command -v` 确认 jadx、tcpdump；PATH未找到tshark。未检查/启用监听网卡，未抓包。已向用户询问客户端和观测工具，报告提交时条件尚未确认。

### 失败、检索局限与检查

- 部分初始批量工具输出在会话显示中截断；关键gate、组合、回调、历史值已用定向读取补齐并存成摘录，未将显示截断当作设备采集截断。
- 一次尝试读取主机 `/home/btmy520/wifi7hotspot-evidence/20261011-round5/REPORT.md` 返回文件不存在（该批命令退出2）；未创建或替换它，后续沿已存在的归档 R5 `live-capture/report.json` 查阅。
- `rg`无匹配退出1与文件错误区分；PATH无tshark不代表系统绝无解析工具。检查的OEM类无明确MLO setter命中，不代表穷尽所有扩展。
- 新增交付为文档和主机证据脚本，不重复运行产品Rust/Java构建；没有实机配置/关联/流量测试。最终一致性检查结果见持久目录 `validation.json`。

### 交付和证据位置

- [第一阶段可行性报告](../tasks/reports/REPORT-MLO-PHASE1.md)：能力/来源表、控制链、版本/权限、未决路径、A/B最小验证及停止条件。
- [schema与拓扑草案](../tasks/designs/DESIGN-MLO-TOPOLOGY-DRAFT.md)：请求/观测分层、实例与link身份、单频兼容、错误和迁移策略；未成为生产接口。
- 持久目录 `INPUT-REFERENCES.json`、`EXCERPT-INDEX.json`、`SHA256SUMS` 以及 `analysis/`；旧总索引仍为 `../20261011-round10/ARCHIVE-INDEX.json`。

### 未完成项和下一步

当前还不能区分历史能力是否仍有效、native有无可执行扩展、目标链路对是否受支持以及客户端是否能完成多链路协商。优先审查现有只读能力接口的最小刷新方案，以区分“旧限制仍在”和“状态/版本已变化”；不自动执行。

若门槛仍不通过，等待同构建 native 材料和客户端/观测条件，不靠资源强开、不继续无边界扫描。若只完成 bridged，AP MLO主目标仍未达成。R4～R6真实实验须补齐身份、独占、USB/现场恢复、精确快照和已验证回滚方法；本轮没有满足或假定这些前提。

## 第二轮：2026-10-11 / 查询方案审查与native材料边界

### 授权、操作与交付

用户接受第一阶段报告和拓扑方向，要求先提交准确查询脚本并等待批准，同时允许限定范围的已有native材料离线检查。本轮仍为设备命令0、设备写操作0、生产功能修改0；未安装、部署、启动热点或恢复6GHz路线。

- 新增 [一次有界重新查询能力报告方案](../tasks/briefs/PROPOSAL-MLO-CAPABILITY-REQUERY.md) 和主机脚本 `query_capability_once.py`：固定UID/serial/model/fingerprint/build核对，再查询两项报告；身份或构建不符即停。尚未执行。
- 采集共享10秒预算、单步最多3秒；远端timeout 2秒及1秒强制终止宽限；输出合计最多61KiB。本地主动清理额外最多1秒，远端清理无独立确认，明确为unknown。
- 完整argv、退出码表、输出分类、停止条件和风险已写入方案。不重试、换入口或自动扩展读取，固定结果目录拒绝二次运行。
- 仅运行主机测试脚本：7个Python子进程用例（正常、空、拒绝、失败、上限、超时、异常stderr）及解析/argv检查通过，退出0。Popen守卫禁止ADB；采集器main未调用，`approved-query-once/`未创建。
- 修订首阶段报告和草案；修订前副本保存在本轮证据目录 `before/`，首轮持久化报告和哈希不覆盖。

### 语义纠正

此后统一使用“重新查询能力报告”。第一轮日志中的“刷新”用语不意味着失效缓存、向固件实时取值或刷新固件能力；本条作补充更正，保留历史记录。

capability只使用supported/unsupported/unknown并注明scope、时间和证据。查询权限、返回失败、空结果、格式错误、超时、截断与清理独立表示。缺少ML element仅表示未取得MLO证据，不能据此自动认定bridged；bridged需要独立拓扑/桥接证据。

### native检查的新结果、缺口和停止

新增 [native材料缺口报告](../tasks/reports/REPORT-MLO-NATIVE-GAP.md)。已登记inputs与manifest中没有可分析的同构建native hostapd/Wi-Fi HAL服务或实现库。第9轮hostapd读取退出1、Permission denied、零字节；本轮未重试。未新增反编译或驱动反汇编。

复核本地IfaceParams按长度编码，usesMlo位于尾部，较短结构可保留默认false；这仅约束本地序列化实现，不证明版本1远端消费扩展。版本拒绝/忽略/厂商移植仍无法区分。Wi-Fi HAL≥3参数路径与Hostapd历史版本1分别记录。

最小条件是同构建的远端字段消费者、版本依据及到AP MLD创建的最短实现路径。没有这些材料时停止，不将需求写成部署或提权方案。新的shell能力报告也不能代替这个native证据缺口。

### 证据与待批准项

持久目录：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-phase2-review/`。包含既有输入文件清单、审查脚本、主机测试及结果、修订前文档、修订后快照、准确argv清单、验证结果与新材料SHA256；不重复校验旧大文件。

本轮检索的部分会话展示输出被截断，原文件完整保留；核心hostapd拒绝记录、manifest和IfaceParams已定向完整读取。无设备侧采集失败，因为未执行设备查询。

等待用户批准本版固定脚本执行一次。批准前不运行准确命令，也不进入生产实现。当前设备状态未重新验证，本轮无新增待回滚设备改动。

## 第三轮：2026-10-11 / 自主只读ADB取证与native解析

### 授权与策略调整

用户最新授权允许现有shell下自主进行身份/能力/服务/版本查询、已审查定向诊断、文件枚举提取、合法入口交叉验证及有限离线逆向。先更新查询方案现行章节，撤销执行层面的“七命令共享10秒、逐条批准、单项空则全停”旧限制；保留旧方案及旧脚本，不执行旧脚本。

本轮依次设置20分钟整轮、240秒累计ADB、30次尝试、文本每条256KiB/总4MiB、文件单个64MiB/总128MiB的预算。只读事项自主执行；配置/资源修改、安装部署、服务重启、Hook/探针和监管变更仍须单独审查。6GHz路线继续暂停。

### 直观成果

1. **当前报告已核对**：身份、UID2000、fingerprint均匹配；两项Framework报告未列出bridged/AP MLO，资源缓存max-MLD仍为0。两项关键Framework JAR当前哈希与旧分析一致。
2. **取得native二进制**：4个相关库sync读取拒绝后，合法shell读取成功，共1756200字节。不改权限或SELinux，未拉取/安装设备执行工具。
3. **定位usesMlo兼容断点**：所取Hostapd V1 `IfaceParams::readFromParcel`在读取前三组字段后跳到声明末尾，不消费尾部usesMlo。若运行消费者使用此函数，新Java字段不会经此解析器进入MLD创建路径；实际装载/调用关系仍未确认。
4. **定位独立OEM服务**：OPLUS Wi-Fi现存服务的ODM manifest声明version9，不能用通用HAL V1边界排除它；其native主程序尚未取得。

### 实际操作与失败

设备读取窗口北京时间15:41:08～15:44:03，29次ADB调用：17项退出0、10项退出1、2项退出10。准确命令、目的、双流与时间见本轮`operation-index.json`及逐项JSON；独立查询未因其他失败而取消。

- 身份、两项能力报告、服务列表、进程列表、init/VINTF、资源缓存和相关组件哈希读取完成。resource查询已核查同字节case101为只读缓存dump，不是完整dumpsys。
- 4个库sync入口失败后，各改用一次shell cat，全部成功，无传输异常重试。
- 通用Wi-Fi/Hostapd版本getter事务号先由本机接口代码确认。两次调用均退出10，报告Service does not exist；服务列表/进程可见，故保留为该shell入口不可达，不能写成服务确实不存在。
- 两个指定HAL标签日志查询退出0、输出为空，未取得版本证据。不推导驱动/服务无相关日志。
- hostapd、通用HAL及OEM主程序提取失败；消费者maps读取被拒绝。没有提权、修改权限、读内存或绕过SELinux。

无超时或采集截断，文本110420字节，ADB累计约2.14秒；本地客户端均回收且进程组已消失。远端清理无独立证明，标记unknown。无设备配置写操作，无新增待回滚设备配置；观察到的hostapd `-dd`为原有状态，本轮没有启用debug。

### 离线分析及纠错

新增2个AIDL接口类反编译、5个native函数定向反汇编。未扫描/反汇编驱动。辅助脚本v1对PLT槽宽度假设错误，调用标签失真；保留v1并明确作废标签，v2按GOT重定位解析，报告只引用v2。为解决具体标签错误重读同5个函数，没有扩大目标集合。

### 交付与下一步

[第三轮报告](../tasks/reports/REPORT-MLO-ROUND3.md)列出当前报告、版本与native证据层级、二进制锚点和剩余缺口。持久目录 `/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round3/` 保存全部新材料、旧方案快照及新哈希索引。

尚未确认可调用且能创建AP MLD的本机入口，未进行AP广播/关联/数据实验。后续优先围绕OEM version9接口与native消费者做有限只读核查；主程序或装载关系受限时不以资源强开替代证据。普通读取继续适用新授权，任何设备变更先提交阶段方案。第一、二轮“没有native库材料”的缺口由本轮部分补齐，不改写旧记录。

收束前复核了已有OEM接口和AIDL适配器：有SoftAP chains/NSS设置及driver/supplicant通用字符串入口，未在所查定义找到显式MLD创建方法。没有执行这些控制入口；旧OEM定义与当前version9的完整字节/版本对应以及准确命令语义仍缺证据。摘录保存为本轮`oem-existing-interface-excerpt.json`。

## 第四轮：2026-10-11 / OEM 通用命令与消费者关联

### 新增成果和裁决

详见 [第四轮报告](../tasks/reports/REPORT-MLO-ROUND4.md)。本轮选择 **B：具体同构建 native 材料/运行关联缺失，等待补充**；尚未确认可调用的 AP MLD 创建路径。

1. 三个当前 OEM JAR 的哈希与旧持久材料完全匹配，补齐旧 Java 代码与当前磁盘组件的对应。准确 descriptor 为 `vendor.oplus.hardware.wifi.IOplusWifiService`，三种字符串入口事务分别为8、9、20。VINTF声明9、运行版本、interface hash和Java定义版本分开记录，没有用OEM版本满足标准HAL门槛。
2. 核实 `sendSupplicantCommand` 也由 SoftAP CSA 调用者传入 `hostapd_cli` 命令，不能按名字断言仅用于STA。另有MSCS客户端QoS调用，两者不混为AP MLO。
3. `WithResult` 已确认承载 `ifconfig wlan0 up` 和SAP加速控制；后者Qcom分支甚至以`cat`读取sysfs的外观表达启停意图。这些入口/节点不能因名称或读取外观视为安全查询。本轮全部未执行。
4. Java适配器true只代表没有捕获到Binder调用异常，status==0仅决定返回字符串；没有证据将其升级为驱动接受或异步完成。已核实AP调用者未提供AP MLD/link创建链，不把静态进展称为开启成功。

### 实际操作、失败与授权

沿用用户自主只读ADB授权，先在持久目录记录第四轮范围/预算。4次设备读取：OEM三组件哈希退出0；指定目录库名枚举退出1（ODM glob无匹配，其他目录有有效输出）；OEM版本getter退出10、未取得版本；OEM主程序从第三轮sync改用首次普通shell读取，退出1、Permission denied、零字节后停止。没有传输重试，未重复标准版本getter、hostapd主程序或maps的已拒绝入口。

无超时、无采集截断；本地客户端均回收、进程组均消失，远端清理缺独立证明，记unknown。准确argv、时间、双流和分类见本轮`operation-index.json`及各项JSON。没有调用未知OEM控制/查询命令、安装部署、改配置/权限、启停热点、Hook/探针或完整dumpsys；无新增待回滚设备配置。6GHz路线继续暂停，未调查GhostLock或提权工具，旧诊断/UI补丁保持原状。

### 分析范围、证据及下一步

只为三个准确入口名，在三个已匹配JAR的DEX建一次候选索引：52个方法引用、179个候选调用方法。这是halfword候选搜索，含潜在假阳性，不是179个已验证调用者。新增4个指定类反编译，结合已有接口/适配器及SoftAPManager验证选定调用；不扩展为全面OEM/驱动逆向。没有重做第三轮已闭合反汇编。

复用Hostapd V1的动态依赖记录仅能说明库自身出向依赖，不能反推主程序依赖或实际调用。标准链仍缺同构建hostapd主程序及运行解析器关联；OEM链缺同构建ODM服务及其dispatcher/实现库。建议等这些材料后只追最短创建链，不猜命令开启。权限/材料不足不写成设备不支持，也不把缺少ML element当bridged证明。

持久目录：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round4/`。保留旧输入索引、本轮原始采集、候选与已核实摘录、反编译命令/结果、收束报告快照、新材料哈希及validation；旧证据未覆写。报告将标准与OEM链各段标为已确认、条件成立、假说或缺失。无生产功能编码，未运行产品测试。

## 第五轮：2026-10-11 / 主动获取材料与独立标准API PoC

### 实际决策与新增成果

**交付B：最小可执行阶段方案已准备，待用户批准部署及实验。** 见[第五轮报告](../tasks/reports/REPORT-MLO-ROUND5.md)、[完整实验方案](../tasks/briefs/PROPOSAL-MLO-ROUND5-EXPERIMENT.md)。本轮没有ADB调用，没有修改设备状态。

1. 先检查本地下载/资料/已有证据与/tmp，再扩至home可见未忽略文件，共登记26个ZIP/固件名候选并检查ZIP中央目录，未找到OTA payload/metadata、vendor/odm镜像或缺失目标主程序。记录覆盖边界，没有宣称全磁盘绝无材料。
2. 复用旧properties补出发布版本`PHY120_16.0.10.500(CN01)`、OTA标识`PHY120_11.F.28_2280_202608111930`与已有fingerprint的同样本对应。未将发布版本等同于包内post-build，未上传设备材料。
3. 实际进行13次公开网页/目录查询：官方ColorOS页面及其公开API取得成功，但Find目录仅列旧机型，未列PHY120；现代升级入口指向官方Windows工具，未下载/运行。支持页跳转404、搜索无关结果/验证挑战均如实记录。没有当前包直链、大小和固件哈希，所以未下载大包；没有付费、安装或刷写。
4. 独立工作树`/home/btmy520/wifi7hotspot-mlo-round5`，分支`research/mlo-round5-poc`，提交`7e75ed84ab4e2a6a9b2669f12ba212d52971be59`。最小PoC完整备份原配置，只设置双band ACS，检查提交返回及读回、观察异步回调，finally恢复；包含明确停止和失败恢复入口，不调用生产apply或OEM命令。

### 测试、纠错及证据

9项Java事务/拒绝/异常恢复测试和5项主机审批闸门/命令注入拒绝/限时限量/进程回收/不覆写测试通过。DEX构建成功，21152字节，SHA256为`d5b94ed6efab7ede0f4801ca2eeb010fc342fab092deb66b731f362ec8c19a10`。

为落实准确回调ABI，仅定向读取一个同构建SoftApState类，发现状态字段包可见，修正为公开getter；补上延迟启动情况下仍提交stop的恢复顺序。未扩大Java调用者扫描，未重复能力基线或native反汇编。主机测试不能证明Android权限、Parcel往返、无线状态、双实例或实机恢复已成功。

持久目录：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round5/`。保存本地材料清单、版本映射、13项URL/响应/大小/哈希索引、API类锚点、源码归档、DEX、测试日志、最终文档快照及SHA256。官网公共vendors JS触及1MiB上限已标截断；关键目录逻辑所用common JS完整。旧证据和日志历史未覆盖。

### 执行边界与未完成项

本版实验是AP-only无线拓扑验证，不启动NAT/DHCP；强制要求原热点和Wi-Fi已关闭、USB可靠、原配置可完整备份及主机校验、权限与初始回调通过。任一失败不进行配置提交，不自动关闭用户网络或扩大权限。设备部署和实验等待用户对整份方案批准；没有自动合并、安装、配置变更或重启，也没有新增待回滚设备配置。

native获取线仍需当前完整OTA/镜像或合法同构建ELF。已列出官方完整包链接、已下载包、合法同构建文件及另行评估官方升级工具等具体补充选项，不将缺失材料写成设备不支持。两个实例和MLD地址回调分别记录，均不能独立证明完整AP MLO、多链路关联和数据。6GHz及提权路线继续暂停。
