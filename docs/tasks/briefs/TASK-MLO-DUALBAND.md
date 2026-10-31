# Agent 项目书：Wi-Fi 7 MLO 与双频 Bridged SoftAP 能力调查及增量实现

> **2026-10-19 当前范围**：本轮已移除产品中的 2.4+5 GHz 双频/MLO 运行路径。本文件保留为历史任务，不作为本轮设备实验指令；当前任务为 `TASK-6GHZ-UNLOCK.md` 顶部的 Root 专用入口计划。

目标设备线索：OPPO Find X7 Ultra / PHY120 / SM8650；历史 ADB 序列号 `359a1c59`。系统版本、Wi-Fi 部件、驱动、权限及当前连接状态均应重新取证。

本任务先区分真实能力，再实施增量。双频热点可独立交付，但不能冒充 MLO 成功；硬件支持 STA MLO 不代表手机支持 AP MLO。

## 0. Agent 启动指令

> 完整读取本文件及引用文档。先只读检查源码、系统版本、能力和证据缺口，提交第一阶段报告；随后按第 11 节已批准方向及自主执行边界推进。分别评估双频 Bridged SoftAP、AP MLO 广播、客户端 MLO 关联和多链路实际传输。禁止用两个接口、相同 SSID 或理论速率相加宣称 MLO 成功。

**通读顺序**：`README.md` → `docs/ARCHITECTURE.md` → `docs/CONTRIBUTING.md` → 本文件。

补充阅读 `docs/tasks/briefs/TASK-6GHZ-UNLOCK.md`，了解真机协调、授权和回滚要求；MLO 任务不依赖 6GHz 解锁，先研究合法的 2.4GHz + 5GHz 场景。

## 1. 术语与成功等级：先消除概念混淆

| 术语 | 本任务中的含义 | 不能推导的结论 |
|---|---|---|
| Band mask | 一个 AP 配置中的候选频段位集合 | 不意味着同时创建多个 AP |
| Bridged SoftAP | Android 管理多个 AP 实例，并用于同一热点网络 | 不意味着实例属于同一 802.11be MLD |
| DBS/HBS | 芯片/固件的双频或高频段并发能力 | 不保证当前 SKU、AP 模式或 ROM 暴露 MLO |
| AP MLD / MLO | 通过 802.11be 多链路机制组织 affiliated AP/link，支持相应关联过程 | 不保证所有链路同时发数据或吞吐量等于速率之和 |
| Single-link MLO | 可能涉及 MLO 信令但只有一个实际链路的工作方式 | 不等于双链路聚合 |

双 AP 可以共享 SSID，但普通客户端仍可能只连接其中一个 BSSID。Wi-Fi 7/EHT 开启也不自动意味着 MLO 开启。2.4GHz + 5GHz、5GHz + 5GHz、5GHz + 6GHz 是不同并发组合，需要分别确认能力；不把任一组合成功外推为全部组合支持。

## 2. 工程基线与历史证据

当前源码已核对的单频路径：

- `domain::Band` 表示一个物理频段，`RadioProfile` 表示单频配置；频段和频宽矩阵已有单测。
- `orchestrator/payload.rs::ApplyPayload` 只有一个 `band`、`bandwidth`、`channel` 和 ACS 列表。
- `binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java` 使用 `setBand` / `setChannel`；最大带宽等部分调用异常被吞掉。
- 桥接没有验证 `setSoftApConfiguration` 的实际返回结果，启动请求返回就打印成功；这不证明异步热点启动完成。
- `status.rs` 使用过滤后的 dumpsys 文本，逐行只抓第一处 frequency/bandwidth；多个实例同一行会漏读，不同行可能覆盖原值，必须改成实例级解析。
- `HotspotState` 只有单链路字段，`wifi7` 来自配置标志，不是空口 MLO 证据。

历史只读查询曾报告 5GHz、160MHz、5220MHz、信道 44、WPA3、`wifi7=true`、`phy_rate_mbps=2882`。其中 2882 是工具估算的理论 PHY 值，不是客户端握手或实测吞吐；本轮尚未验证新版代码的 apply/stop。

历史 Rust 门禁是 61 个单测及 8 个 doctest，ARM64 ELF 为 606016 字节；接手时重新统计。不能宣称所有生产场景已跑通，也不能保证固定二进制大小。

原稿关于三项 overlay 默认 false、芯片型号、MLO 特性输出名称和 ROM 版本的描述属于待核实线索，不是本项目书确认的事实。

## 3. 权限、授权与环境前置条件

预期执行环境为 Shizuku / ADB shell UID 2000，默认无 root。不得写系统分区、刷写固件、未知 ioctl/sysfs 参数或执行国家码绕过。发射实验遵守实际所在地规则，不随意选固定信道。

```bash
cd /home/btmy520/wifi7hotspot
git status --short
git log -5 --oneline
adb devices -l
adb -s 359a1c59 shell id
adb -s 359a1c59 shell getprop ro.build.fingerprint
adb -s 359a1c59 shell cmd wifi help
```

不同机器替换路径和序列号；多设备时所有命令明确使用 `-s`。实验前确认 USB 或现场恢复通道，不假定无线 ADB 在 Wi-Fi 重启后仍可用。

先检查已存在实验分支/未提交改动，再创建独立分支或 worktree；不得丢弃他人改动。多 Agent 共享设备时仅主控执行已获批的写操作。

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
cargo build --release --target aarch64-unknown-linux-musl
```

保留完整输出和实际退出码。管道运行时启用 `set -o pipefail`。新增代码、注释、文案与提交信息不使用 Emoji；不借本任务批量重写无关历史文件。公共 API 必须文档化，生产路径禁止 unwrap，i18n 同步中英。

## 4. 阶段 A：只读调查及可行性决策

### A1. 系统及 API 核查

- 采集完整 dumpsys、实际 Wi-Fi 模块/APEX 版本、权限、HAL 能力、可用工具及资源输出。
- 按本机 `cmd wifi help` 确认查询命令。不能假设 `get-softap-supported-features` 或 `wifi_softap_mlo_supported` 在本 ROM 存在。
- 对照与本机模块版本匹配的 AOSP/OEM 代码，核实 `SoftApConfiguration.Builder` 的 `setBands`、`setChannels`、闲置关闭方法及权限/参数限制。
- 核实 `config_wifiBridgedSoftApSupported`、`config_wifiSoftApSingleLinkMloInBridgedModeSupported`、STA+bridged 并发及闲置实例关闭资源的存在、类型、原值、消费端和实际语义。资源名中有 Mlo 不等于控制双链路聚合。
- 不假定存在名为 `BridgedApModeConfiguration` 的公共 API；以实际源码和反射结果定位控制路径。

### A2. 并发与 AP MLO 能力

- 有权限且工具存在时检查 `iw list`、`iw dev`、HAL interface combinations、hostapd 能力及厂商接口。
- 分别评估 AP+AP、STA+AP、STA+bridged AP，以及是否允许每个 AP 实例独立带宽/信道。
- 明确 EHT AP、AP MLD、STA MLO 的支持差异；芯片宣传资料只能作为线索。
- 对 STA upstream、蜂窝 upstream、无 upstream 场景分别记录约束，默认不额外启用 STA+bridged 并发。

### A3. AP MLO 控制路径与停止条件

交付本机版本对应的控制路径图：配置请求 → Wi-Fi Framework → Wi-Fi/Hostapd HAL → hostapd 或厂商实现 → 驱动 → 固件 → 空口。每个节点注明源码/接口证据与未确认部分。

- 区分多 AP 实例请求与 AP MLD 请求，定位谁配置 MLD 地址、link ID、affiliated AP 和 Multi-Link element。
- 对照本机实现及可定位的 IEEE 802.11be 条款记录术语来源；芯片宣传资料不能替代实现证据。不同版本的字段名不强求一致。
- 如果确认当前实现只暴露 Bridged SoftAP、没有可调用的 AP MLO 路径，停止自动尝试 MLO 注入；交付边界报告及下一步取证建议。
- 如果仍然未知，应报告缺少的证据和权限，而不是宣布硬件不支持。后续逆向或更高权限研究须另行审批。

### A4. 阶段出口

报告各能力状态：`supported / unsupported / unknown / permission-denied`，附来源与证据。如果只支持 bridged，任务仍可推进双频热点，但更名为“双频并发”，MLO 保持未知或不支持。若 API/HAL 不支持，不通过 overlay true 伪造支持。

## 5. 阶段 B：获批后的最小双频 PoC

一次只改一个变量，先使用现有系统能力；确实被资源限制且语义已确认时才申请 overlay 实验。不要第一步同时修改 MLO、并发和闲置定时器。

### B1. 多频段配置的语义

- `setBands(int[]{BAND_2GHZ, BAND_5GHZ})` 可用于请求多个实例，但是否受支持由 framework/HAL/OEM 决定。
- `setBand(BAND_2GHZ | BAND_5GHZ)` 表示候选频段集合，**不得作为等价双实例回退**；缺少所需多实例 API 时返回不支持。
- `setChannels(SparseIntArray)` 的键、值、ACS=0 语义、条目数与有效组合以本机 API 为准，通常不是“每链路全参数配置”接口。
- 不盲目同时调用相互覆盖的 setBands/setChannels；确认 builder 最终配置并读取系统回显。
- 初始采用 ACS，避免固定信道导致监管/DFS/并发冲突。手动锚点仅在能力和监管证据支持且获批时使用。
- 最大带宽 setter 若是全局上限，不得假定可以使 2.4GHz 为 40MHz、5GHz 为 160MHz；区分请求上限与实际每链路带宽。

### B2. Bridge 协议与错误处理

- Rust 负责编排和校验，Java 只负责参数转换、API 能力检查及 Binder 传输。
- 在修改 `ApplyPayload` 之前定义版本/字段兼容策略；不采用单一 `is_mlo=true` 代替真实拓扑。
- 保持旧单频 payload 可用，定义缺字段、重复频段、互斥字段和 API 缺失的错误。
- 必需方法缺失、configuration 返回失败、反射调用失败不得被静默忽略。
- 同步“请求已提交”和异步“热点已启动”分开报告。Rust 通过有界轮询/可用回调确认后置状态；超时附脱敏诊断并恢复原配置。
- 不设置 7KB dex 的硬性限制；记录体积变化与依赖影响，不为体积牺牲错误处理。

### B3. Bridged 验证

一个 `SoftApManager` 可以管理多个 AP 实例；`num SoftApManagers: 2` 既非必要条件也非充分条件。

证据应关联逻辑热点、实例标识/BSSID、实际频率/带宽和底层接口。接口名不固定为 wlan1/wlan2；某些实现可能不暴露一接口一链路。

## 6. 阶段 C：MLO 信令、关联与真实传输验证

双频 bridged 成功后再判断是否存在 MLO，按以下等级独立报告：

1. **AP MLO 广播证据**：授权监听设备抓取管理帧，解析 Basic Multi-Link element、MLD MAC、link ID 和 affiliated AP 信息。解析工具需支持相应标准；保留脱敏 pcap 与工具版本。
2. **客户端关联证据**：兼容客户端的 association 过程和客户端/驱动遥测确认 MLD 及已关联/激活链路。只看到 Beacon MLE 不证明客户端使用两链路。
3. **多链路数据证据**：确认每链路计数/抓包/可用遥测，区分 advertised、associated、active 与实际 transmitting 链路；识别 STR/NSTR/EMLSR 等实际模式，不能从芯片型号推断。
4. **性能证据**：在可控 LAN 测试 iperf3 或等价工具，记录服务器位置、有线速率、客户端能力、RSSI、NSS/MCS、带宽、重试和上下行。互联网测速受 WAN/NAT 限制，不作为 MLO 聚合证明。

相同 SSID、两个频率、两个 AP 实例、`wifi7=true` 都不是 MLO 充分证据。没有监听设备或客户端遥测时如实标记“无法确认”，不得默认输出 `mlo=true`。

不把 344+2882=3226 Mbps 设为验收指标。PHY 理论值取决于 NSS/MCS/GI/带宽等，MLO 调度及空口开销使用户吞吐不等于理论速率相加。

### C1. 链路对与操作模式核查

以 AP、客户端和具体链路对为单位，分别记录能力通告、协商结果及实际观测。DBS/HBS 是硬件并发能力线索，不能直接映射为 STR/NSTR/EMLSR。

- STR/NSTR 相关限制应按实际链路对调查；EMLSR 涉及增强多链路单无线电操作，不能理解为两条无线电必然并行。
- 区分可关联链路数量、活动链路数量及能够同时发送/接收的组合；未知内容保留 unknown。
- 没有同时发包不必然意味着 MLO 失败；若无并行传输证据，不能宣称并行带宽聚合。

### C2. TID-to-Link Mapping 与流量分配

调查是否使用默认映射或存在 TID-to-Link Mapping 协商，分别记录上行和下行；缺少显式协商帧不等于不支持多链路。

结合单流/多流 TCP、UDP 及双向负载，观察各链路数据计数、调度和切换行为。不能假定应用层每条流都横跨两条链路，也不能把监控不到的调度算法臆造为结论。

### C3. 管理帧、安全及身份关联

- 将 MLD MAC、各链路 MAC/BSSID、link ID 和客户端身份进行关联，不要求它们相同。
- 区分 AP 通告的链路、客户端请求的链路、关联成功的链路与实际活动链路。
- 核对关联请求/响应中的 Multi-Link 信息，必要时处理元素分片/重组及 per-STA profile；报告解析器能力与限制。
- 交叉核对 EHT 能力/操作信息及适用场景下的 Reduced Neighbor Report，不要求每种信息必然出现在每个管理帧。
- 分别调查本机安全模式、PMF、认证和密钥管理要求，及链路加入/移除行为。相同 SSID/密码不是组成 MLD 的充分条件；也不能未经标准及实现依据规定所有 MLO 场景一律 WPA3。

### C4. 多信道监听的证据局限

单个固定信道监听器不能完整观察另一个工作信道。可提出多监听器、端点遥测或分次采集方案，并明确同步精度与证据局限。

分次抓包可证明各链路存在，不能独立证明同时传输；跨监听器判断同时性需说明时间同步和误差。监听资源、采集范围及客户端实验由 Agent 按第 11 节判断；需要采购、额外许可或超出已有设备/网络授权范围时询问用户，不能默认用户已具备设备。

### C5. 性能对照实验（由 Agent 按授权边界制定）

建议比较：仅 2.4GHz、仅 5GHz、bridged 下普通单链路客户端、已确认 MLO 的客户端关联。尽量保持同一客户端及共享频段参数一致；无法控制的差异须记录，不能把客户端换代收益归因于 MLO。

- 同时记录吞吐、延迟分布、丢包、重试和每链路数据；上行、下行、单流、多流和双向测试分别报告。
- 记录信号、信道干扰、温度、供电、CPU、回程及服务器瓶颈。优先使用受控 LAN，但不默认桥接或额外网络配置已获授权。
- 吞吐增益、延迟改善和可靠性改善分别报告；没有吞吐增益不自动否定 MLO 已运行。
- 测试时长、重复次数、顺序、预热/冷却及统计方法由 Agent 按第 11 节制定并说明依据，不硬编码缺乏依据的数值门槛。

## 7. 阶段 D：Rust 增量架构设计

先提交设计评审，再编码；建议采用组合拓扑，不污染 `Band` 的物理频段语义。

### D1. 领域及规划

- 保留 `Band::{B2G4,B5G,B6G}`。引入 `HotspotTopology` / `MultiRadioProfile` 等类型，区分单 AP、bridged 和显式 MLO 意图；具体命名在设计评审确认。
- 每实例保留频段、信道策略、带宽请求；SSID/security/passphrase 等共享或关联约束明确建模。
- 每频段单独规划 ACS，禁止把不同频段的信道号混成无上下文数组。
- 验证单链路矩阵及多链路组合、条目数量、重复频段、STA 并发与平台能力；配置合法不等于硬件可执行。
- 避免在通用编排中增加厂商分支；已证实的 OEM 差异通过 VendorAdapter 处理。

### D2. 状态与 JSON

- 改善查询流程，尽量一次获取必要原始状态，不通过 head 截断多实例；避免采集密码等敏感数据。
- 逐实例解析，覆盖同一行多 SoftApInfo、跨行、多管理器、未知格式、实例消失和降为单实例。
- `links[]` 含可获得的 instance/interface/BSSID、频段、频率、实际带宽、状态和证据来源；缺失值用 Option，不编造 link ID/MLD MAC。
- 分别建模配置意图、AP MLD 广播、客户端多链路关联、每链路活动与数据传输观测，附证据来源和观测时间；字段名由 schema 设计确定，不能用单一 `mlo_status` 混合不同事实。
- 观察到双实例不自动赋 MLO true。未连接客户端、无法采集遥测、未观测数据与确实不支持须分别表达。
- 新 JSON 采用向后兼容的可选字段或显式版本策略；定义旧单频字段在多实例下的语义，不能随机取最后实例。
- MainActivity 消费逻辑同步更新；双频以“双频热点”显示，未确认 MLO 时不显示“已聚合”。

### D3. CLI 与协议

- 将拓扑与物理频段分开，例如候选设计 `--mode bridged --bands 2.4g,5g`；是否增加 `--mode mlo` 取决于确实存在可请求的 AP MLO 接口。
- 不将 `--band mlo` 作为默认设计；保留现有单频命令兼容。
- 定义每频段带宽、ACS/信道输入规则；不能把一个 `--width 160` 无条件施加到 2.4GHz。
- 实际 CLI 语法须在实现后写入帮助与示例；本节不是已实现接口。

## 8. 证据、回滚与协作协议

证据存于 `evidence/<device>/<build>/<case>/{before,after,rollback}/`，禁止默认提交原始隐私数据。采集完整 stdout/stderr、退出码、时间窗口和实验变量，grep 仅用于摘要。

执行前保存设置存在性、原值、override 原状态、热点配置、Wi-Fi 状态及当前客户端影响。根据本机 help 验证每项恢复语法。原先启用 override 时恢复原值，不一律 disabled；原值不存在时删除新增 setting，不统一写 0。

旧稿“disabled false”加启动 5GHz 不是完整回滚：还需恢复所有修改的 timer/charging/concurrency 资源、原配置及原开关状态。桥接扩展应设计可恢复配置快照，避免只恢复 band 而遗留多实例字段。

重启热点、切换 Wi-Fi、安装 APK、应用单频回归属于有影响操作，按第 11 节授权边界判断并先记录影响与回滚，不默认每一步都重启热点。符合自主执行条件的阶段可由 Agent 推进；超出边界或恢复无保障时询问用户。回滚失败立即停止，报告状态，不默认重置全部网络或恢复出厂设置。

主控管理设备锁与审批；子 Agent 可分工 API/逆向、Rust 模型与解析器、客户端/抓包验证、质量审查。无设备权限时只提出假说和命令，不能虚构实测。

## 9. 验收、测试与交付

### 验收分层

- **P0 工程与安全**：可复核调查、类型化诊断、精确回滚、旧单频兼容；fmt/clippy/tests/ARM64 build 通过，APK 构建及 Java 告警另报。
- **P1 双频 Bridged SoftAP**：两频段 AP 实例确实同时运行，配置回显、实例和频率证据一致；客户端可在两频段分别接入，DHCP/NAT 正常，闲置/充电及 STA 并发行为有记录。
- **P2 AP MLO 与客户端关联**：管理帧和关联/遥测证据确认 MLD 与多链路；若仅支持 single-link MLO 如实区分。
- **P3 多链路数据与性能**：有效每链路数据证据和可复现测试；不设无硬件依据的吞吐数字门槛，不要求所有时刻两个链路同时发送。

P1 成功而 P2/P3 未确认时交付“双频并发”，不宣称“MLO 聚合”。不支持时交付边界报告也算完成研究阶段。

### 测试清单

- domain：有效组合、非法带宽、重复/空频段、ACS 隔离、平台未知/拒绝。
- payload/bridge：单频兼容、版本/字段冲突、API 不存在、配置失败、异步启动超时、回滚失败。
- status：多实例同一行/跨行、单 manager 多实例、多 manager 区分、未知格式、idle instance shutdown、单实例降级、MLO 证据缺失。
- CLI/i18n/UI：无歧义拓扑输入、可读错误、双语资源与旧 JSON 兼容。
- 实机回归：授权后测试 2.4GHz/5GHz 单频、双频、失败恢复及影响范围；理论 PHY 字段不作为握手速率断言。

### 交付物

1. 能力矩阵和分层结论，每项含证据或明确 unknown。
2. API/资源核查表：版本、方法、权限、参数语义与源码位置。
3. 脱敏 before/after/rollback、pcap/客户端记录及复现步骤。
4. 分阶段 Rust/Java/UI 补丁及测试，解释架构与向后兼容选择。
5. 构建产物哈希、ELF/dex/APK 体积对照；20KB 增量可作为讨论目标，不作为未经测量的硬门槛。
6. 未完成项、阻塞层级、下一步最小实验与授权请求。

## 10. 与原稿的关键修正对照

| 原稿主张 | 修改后的要求 |
|---|---|
| 双频 SoftAP 自动成为 MLD AP | Bridged、AP MLO、客户端关联、数据传输分层验证 |
| setBands 缺失时退回 OR mask | OR mask 非等价多实例请求，不支持则报错 |
| 必须两个 SoftApManagers | 一个 manager 可管理多个实例，按实际实例关联取证 |
| 两个 SoftApInfo 就是 MLO 信元 | 空口 MLE + 客户端关联/遥测验证，dumpsys 仅作运行状态证据 |
| 344+2882=3226 Mbps 聚合指标 | 删除无参数依据的速率求和，PHY 与实测吞吐分开 |
| Band 增加 Mlo24G5G | 保持物理频段语义，新增拓扑/多实例组合模型 |
| --band mlo --width 160 | 模式、频段集合、每实例参数分开设计，CLI 尚未实现 |
| overlay false 是已知阻塞根因 | 先核实原值与消费端，不能把资源修改当硬件能力 |
| 单频完全跑通且握手 2882 | 历史为只读状态及理论 PHY，apply/客户端回归需授权验证 |
| disabled false + apply 就回滚 | 恢复所有原 override/设置/配置/开关，记录恢复结果 |
| dex 小于 7KB、增量不超过 20KB | 实测并解释体积变化，不牺牲诊断和正确性 |

## 11. 已批准设计方向与 Agent 决策边界

用户已批准 R1～R3 的设计方向，并委托执行 Agent 判断 R4～R6 的具体方案。该授权用于推进本项目书规定的增量工作，不意味着无限制修改设备或放宽监管、安全和隐私约束。

| 项目 | 已确定方向 / Agent 职责 | 执行边界 |
|---|---|---|
| R1 范围与阶段出口 | 双频 bridged 与真实 MLO 分开交付；AP MLO 不可达时交付双频能力和边界报告 | 不自动扩大到 root、固件修改或国家码绕过 |
| R2 状态/JSON 模型 | 配置意图、AP 广播、客户端关联、链路活动、数据观测分别建模，保留来源和观测时间 | schema 与旧字段迁移语义须在实现前写清并测试，不破坏单频消费者 |
| R3 CLI 与 UI | 拓扑模式与物理频段分离，每实例参数有明确作用域；区分 unknown/unsupported | 保留旧单频命令兼容；实际命令只在实现及验证后加入使用文档 |
| R4 取证资源 | Agent 自检现有客户端、监听器、遥测及解析工具，选择证据充分且成本最低的方案 | 不假定资源存在；缺设备可降级取证并声明局限；采购、付费、对外上传或未经许可的抓包须另询用户 |
| R5 实验与性能指标 | Agent 根据资源和瓶颈制定对照组、拓扑、时长、重复次数、顺序及统计方法，并说明依据 | 不虚设速率求和门槛；限制负载和采集范围；新增外部网络影响或明显超出任务的资源消耗须另询用户 |
| R6 真机写操作 | Agent 判断逐项变更的必要性、风险、可逆性和依赖，先形成命令、快照、影响窗口及回滚记录 | 仅在满足下述安全条件时自主执行任务内可逆操作；高风险、不可逆或无法恢复的操作须停止并询问用户 |

### R4～R6 的自主执行条件

- 确认设备归属与序列号、权限和实验独占锁，具备可靠的 USB 或现场恢复通道。
- 在首次写操作前向用户报告预计影响和恢复方案；此为执行告知，不要求重复审批已批准范围内的每个低风险步骤。
- 保存全部将修改的配置和 override 原状态，并有已核实的恢复方法；每阶段仅改变必要变量。
- 自主范围限任务内的可逆热点/overlay 配置、受控测试、实验构建的必要部署及其恢复。Wi-Fi 切换可能切断管理通道时不得自主执行。
- 禁止自行清除用户数据、重置全部网络、恢复出厂、刷写、挂载修改分区、修改未知驱动参数、改变国家码或监管功率限制。
- 采集只针对获准设备和网络；不捕获无关用户流量，不默认公开原始证据。
- 发生驱动异常、管理通道不稳、意外断网、温度/资源风险或回滚失败时立即停止，先恢复再报告；不能确认风险边界时询问用户。

执行 Agent 将每个决策、依据、操作及回滚结果写入阶段报告。自主判断不等于可以降低证据标准；资源不足时明确 unknown，不伪造成功。
