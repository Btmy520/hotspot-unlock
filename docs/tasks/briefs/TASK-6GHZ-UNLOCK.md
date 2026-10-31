# Agent 任务书：6GHz 热点与国家码限制研究及骁龙 8 Gen 3 兼容性扩展

本文依据历史会话整理，供主智能体和子智能体直接读取。目标是用可复核证据定位限制、评估授权环境中的技术可行性，并将已验证能力落地到现有四层架构；不承诺所有机型都能解锁。

## 当前执行计划：信道补全与启动验证（2026-10-19，用户已确认）

**执行结果**：软件修改、部署与启动请求测试已完成；设备所有 6 GHz 频宽的 SAP 信道均为空，20 MHz 启动前拒绝，未证明发射成功。完整记录见 `REPORT-6GHZ-CHANNELS-STARTUP-20261019.md`。

- 补全 6 GHz 常规主信道及特殊 5935 MHz 信道 2；按完整 40/80/160/320 MHz 块校验，PSC 只是扫描偏好。
- 首选 Binder `getUsableChannels(SAP)`；仅在接口明确不支持时，回退读取 `dumpsys wifi` 的当前 `mCurrentSoftApCapability`。不使用历史事件或 Scanner 信道冒充热点能力；当前快照缺失、冲突或格式错误均拒绝。
- 标准信道表仍需与设备能力取交集。Root 权限要求不变，不自动修改国家码、驱动或注入信道。
- 备份完整热点配置，部署新版，以 Root 提交 6 GHz / 20 MHz / WPA3 启动请求；有可用能力时才允许进入写入，成功后核对运行频率和带宽，再测试更高频宽。能力为空则记录启动前拒绝，不绕过校验。
- 记录测试结果并恢复测试前配置，保持 USB 网络共享；无法证明空口广播时不宣称发射成功。

## 上轮执行计划：Root 入口与 MLO 移除（已完成）

- 移除产品中的 2.4+5 GHz 双频/MLO 请求路径：UI、CLI、领域字段、JSON 载荷及 Binder `setBands`；历史研究报告保留为历史记录。
- 6 GHz 测试入口仅在选择直接 Root 通道、权限状态 READY 且 UID 为 0 时开放。ADB/Shizuku 下为禁用样式，通过父级帮助点击弹窗提示需要 Root；不能选中或提交 6 GHz。
- 从 Root 切换到其他通道或 Root 失效时，仅将 UI 草稿退回 5 GHz，不自动改动正在运行的热点。
- 核心通过目标执行器 `id -u` 在任何设备配置写入前再次确认 UID 0；查询失败、空输出或非 Root 均拒绝。PC 宿主 UID 不作为手机 Root 证据。
- Root 仍须通过当前设备 SAP 信道能力校验；空列表不提交，不把资源开关、芯片型号或 Root 身份当作解锁成功。
- 移除产品自动改 US 国家码、伪造国家广播及未验证的 6 GHz 属性/信道注入；同名旧实验脚本改为 Root 专用只读能力检查。
- 本轮验证 MLO 移除、Root/ADB 门禁、切换与失效处理，编译并部署 APK；6 GHz 真机仅做 Root 下的只读能力确认。实际发射/驱动解锁另列具体实验计划后确认。

本节是当前范围；下文为历史研究路线，不能据此自动恢复旧实验。Root 不是解锁成功证明。

## 0. 启动指令与任务边界

向接收任务的 Agent 发送：

> 完整读取 docs/tasks/briefs/TASK-6GHZ-UNLOCK.md，以及其引用的架构和贡献文档。先检查仓库与设备环境，再报告证据缺口和第一阶段计划。默认只读调查；任何国家码、overlay、Wi-Fi 开关、热点状态或系统设置修改，必须先给出影响及回滚方案并取得用户批准。不要把历史假说写成实测结论。

本任务书不是修改设备的预授权。不同 Agent 不得同时向同一设备下发状态修改命令。仅主控可协调真机写操作。

研究须遵守设备所在地现行频谱规则；修改国家码不能改变实际所在地，也不能代替监管许可。受限发射实验仅在合法授权条件下开展，否则停留在只读分析、离线测试和能力检测阶段。不得自动伪造国家码、自动降低监管限制或向用户保证绕过成功。

## 1. 历史交接：事实、用户描述与待验证假说

### 1.1 历史已执行事项（接手后仍须重新检查）

- 本地仓库：`/home/btmy520/wifi7hotspot`；Rust workspace：`rust/`。
- 历史 ADB 设备序列号：`359a1c59`，当时在线；当前连接状态未知。
- Rust 引擎版本输出曾为 `wifi7core 2.0.0`。
- 历史门禁：61 个单测、8 个 doctest 通过；Rust clippy 未见告警。
- 历史 ARM64 release ELF 大小：606016 字节；APK：517214 字节。不是未来体积保证。
- `./build.sh` 曾完成打包签名；Java 编译仍有告警，不应描述为全项目零告警。
- 最新 APK 曾通过 `adb install -r` 安装；设备部署的 `wifi7core`、`binderbridge.dex` 与本地构建哈希一致，`wifi7.sh` 内容一致。
- 用户授权清理的 `/data/local/tmp/wifi7ap.dex` 和 `/data/local/tmp/enable_wifi7_hotspot.sh` 已删除。
- 历史提交：`3d29370`（Rust 重写与集成）、`380cc82`（首版任务书）。接手时以 `git log` 和工作区实际状态为准。

历史只读查询报告：

```json
{
  "is_running": true,
  "band": "5g",
  "bandwidth_mhz": 160,
  "bandwidth_id": 6,
  "frequency": 5220,
  "channel": 44,
  "security": "wpa3",
  "wifi7": true,
  "phy_rate_mbps": 2882
}
```

上述证明当时解析器报告了这些值，不证明本轮 Rust 代码已完成 apply/stop 实测。`phy_rate_mbps` 是工具估算的理论 PHY 值，不是协商速率或 iperf 吞吐量。历史 `time` 显示 `0.00s` 的精度不足以证明冷启动小于 5ms。

### 1.2 用户提供、尚须取证的信息

- OPPO Find X7 Ultra，型号 `PHY120`、SM8650、Android 14 / ColorOS。
- Wi-Fi 部件为 FastConnect 7800 / WCN7850，驱动为 `qca_cld3_wlan.ko`。
- 用户报告国家码字段为 CN，`SupportedChannelListIn6g` 为空，且相关 6GHz overlay 已配置。

保留上述信息作为调查线索，但应采集当前 build fingerprint、SoC 属性、HAL/驱动信息及完整 dumpsys 后再确认。字段名和命令语法可能随系统版本改变。

### 1.3 不可作为既定结论的假说

- CN 国家码导致 6GHz 信道表为空：可能成立，但空列表也可能来自 HAL 能力、AP 模式限制、固件、接口组合、资源配置或权限问题。
- 限制必定位于 `regdb.bin`：尚未证明。
- 同为 SM8650 就使用完全相同 Wi-Fi 芯片、驱动或地区策略：不成立为普遍保证。
- Oplus routine 101/102 在所有 ColorOS 衍生机型语义一致：须逐版本验证。
- `iw` 输出或任一 dumpsys 字段足以单独证明热点发射成功：不成立。

## 2. 执行前置条件

**通读顺序**：`README.md` → `docs/ARCHITECTURE.md` → `docs/CONTRIBUTING.md` → 本文件。

补充阅读 `docs/REWRITE_ANALYSIS.md` 及实际源码。文档与源码矛盾时记录问题，不盲从文档中的性能或兼容性承诺。

```bash
cd /home/btmy520/wifi7hotspot
git status --short
git log -5 --oneline
adb devices -l
adb -s 359a1c59 shell id
adb -s 359a1c59 shell getprop ro.build.fingerprint
```

其他机器应先获取仓库，并替换路径和序列号。不要自行开启无线 ADB，也不要假定 5555 端口开放。已授权的无线连接使用用户提供的实际地址。

创建独立实验分支前检查已有分支及未提交改动，禁止覆盖他人工作。Root、SELinux、user/userdebug 构建类型、工具可用性均需实际检测；本功能测试要求实际验证 UID 0；UID 2000 仅用于拒绝路径验证，不开放 6 GHz 控制。

Rust 工具链已安装时直接使用，不要重复安装。仅在缺失且获准时配置 rustup、clippy、rustfmt 和 `aarch64-unknown-linux-musl` target。

```bash
cd rust
cargo fmt --all -- --check
cargo clippy --all-targets -- -D warnings
cargo test
cargo build --release --target aarch64-unknown-linux-musl
```

`-D warnings` 可将现有 warn 级 lint 提升为验收错误，与 workspace 设计不冲突。运行命令保留真实退出码；如使用管道先启用 `set -o pipefail`。不要用 grep/tail 的成功状态代替构建或测试状态。

## 3. 主控与子智能体分工

### 3.1 主控：真机联调与证据哨兵

- 管理设备独占实验锁、用户授权、执行窗口与网络中断风险。
- 执行已审批命令，回传完整 stdout、stderr、退出码及时间范围。
- 仅在权限允许时采集 logcat、dmesg、debugfs；权限拒绝也属于证据。
- 无工具支持时不得宣称具备截屏或设备访问能力。

### 3.2 逆向分析子智能体

- 枚举可读的 system/system_ext/vendor/odm 文件，不假定固定路径存在。
- 分析 Oplus Wi-Fi 管理器、routine 消费端、HAL/驱动监管路径。
- 每项结论附文件哈希、类名、方法名、调用链和可定位代码片段。
- 返回候选实验及预期结果，不直接对共享真机执行未知 routine。

### 3.3 架构与质量子智能体

- 审查 domain / orchestrator / vendor / exec 边界、错误处理、i18n、测试与依赖体积。
- 校验新增行为未成为全局自动国家码修改或通用层厂商分支。
- 检查 Binder 同步请求受理与异步启动成功是否被混淆。

### 3.4 主控：回滚与合并锚点

- 每次实验前备份可恢复设置，验证 rollback，保护已验证主线。
- 文件快照、git reset 不能恢复设备状态；设备与代码分别回滚。
- 不得以“恢复出厂设置”或“重置全部网络”作为默认自动恢复方式，不保证网络绝对可用。
- 多 Agent 使用独立分支/worktree，主控审阅后合并；禁止无审查 `git add -A` 混入证据隐私或无关变更。

## 4. 证据采集协议

先只读采集，存于 `evidence/<device>/<build>/<experiment>/{before,after,rollback}/`。证据目录不得默认提交，脱敏后再分享。

```bash
adb -s 359a1c59 shell cmd wifi help
adb -s 359a1c59 shell dumpsys wifi
adb -s 359a1c59 shell getprop
adb -s 359a1c59 shell 'command -v iw; command -v iwpriv'
adb -s 359a1c59 shell '/data/local/tmp/wifi7core --help'
adb -s 359a1c59 shell '/data/local/tmp/wifi7core status --json'
```

依据 help 再调用该 ROM 支持的 overlay/国家码查询接口。`iw` 可用且获准时采集完整 `iw list`、`iw reg get`、`iw dev`；不存在或被拒绝应记录，不能因此把能力判成不支持。

每个实验记录：假说、变量、原值、命令、退出码、完整输出、日志时间窗口、后置状态和恢复结果。不要用截断 grep 输出替代原始证据；grep 只用于摘要。分享前去除 SSID、MAC、IP、序列号、位置、SIM/账号等敏感信息。

证据等级依次区分：资源值变化、Framework 能力变化、HAL/驱动支持、接口实际工作频率、合法环境中的客户端连接及吞吐验证。仅列表非空不等于 6GHz AP 可用。

## 5. 分阶段攻坚计划

### 阶段 A：国家码传播路径与监管来源

- 从本机 `cmd wifi help`、源码或反编译结果确认国家码 override/query/reset 命令，禁止假定 `set-country-code` 在所有 ROM 可用。
- 追踪 telephony/SIM、持久设置、framework override、HAL 请求及驱动反馈之间的关系；不要假定固定优先级。
- 区分 country request、HAL 接受、driver 实际域及重新被 SIM 覆盖的状态。
- 国家码修改和 Wi-Fi 重启会影响连接，需明确授权；不能通过选 US、DE 或 JP 代替实际所在地规则。
- 不支持、Permission denied、HAL 拒绝与固件限制应分别归因。阶段产出是路径图和证据，不要求强行成功。

### 阶段 B：Framework overlay 与 6GHz AP 能力

- 确认资源真实类型、命令可接受类型、原值及禁用 override 的语法。
- `config_wifiSoftap6gChannelList` 不应直接假定为 string-array；逗号文本也不等于数组参数。
- 分别分析 SoftAP 6GHz、STA 6GHz、EHT、ACS、并发接口和资源缓存。
- 通过基准快照判断是否是资源限制；不要认为资源改 true 能增加硬件能力。
- PSC `5,21,...,229` 仅是候选发现信道子集，不是合法信道全集，不可无条件注入所有地区。
- 不使用含 `||` 和 `&&` 优先级歧义的 Wi-Fi 重启一行命令；逐步执行并检查状态。

### 阶段 C：Oplus routine 逆向

- 先定位实际 framework jar、APEX、dex/odex/vdex 及对应构建版本。
- 用可用的 jadx、baksmali 或其他已验证工具分析解包后的字节码；对压缩 jar 直接 strings 不能代替反编译。
- `pm path` 查询 APK 包，不保证能定位 framework jar。
- 找到 `wifi_cap_center_debug_routine` 的消费者、取值分支、前置条件与下游调用后，才提出候选编号。
- 禁止对 103/104/201 等猜测编号盲扫；未知编号可能触发无关操作。
- 用户批准单项实验后记录原值、只改一个变量并恢复原值；原值不存在则删除该设置，而不是统一写 0。

### 阶段 D：HAL、驱动、regdb 与固件边界（默认只读）

- 检查可读的 vendor command 描述、驱动参数、监管数据库及版本关系。
- 区分 cfg80211、vendor HAL、驱动、固件返回信息；不预设 `iw reg set` 有效或无效。
- 对 regdb 签名、格式、加载位置与校验路径给出证据，不猜测“换海外文件即可”。
- Shell 通常不能修改系统分区或挂载；本任务不进行 bind mount、刷写、固件替换、未知 ioctl/sysfs 写入或功率修改。
- 若受限于更高权限，交付权限边界报告。没有硬件证据时不能把失败归因为 OTP/eFuse 锁。

### 阶段 E：架构集成与回归

只有可重复、合法且已授权的路径才能进入适配器；未验证路径仅做文档或离线 PoC。

- 通用能力建模放 domain；平台探测通过 exec；厂商差异收敛 vendor；编排处理顺序与类型化错误。
- 建模 `supported / unsupported / unknown / permission-denied`，不能把命令失败一律解释为硬件不支持。
- 缺少许可或能力时安全拒绝，不自动切换国家码；提供明确诊断。
- 覆盖超时、退出码、stderr、异步启动失败、清理与回滚失败。
- i18n 同步中英文；新增公共 API 有文档，禁止生产路径 unwrap，新增代码与输出不使用 Emoji。
- 幂等性不代表无副作用：记录重复执行对 Wi-Fi/SIM/热点及资源的影响。

## 6. 骁龙 8 Gen 3 兼容性矩阵

兼容性按实际硬件 SKU、销售地区、系统 fingerprint、Wi-Fi 固件、HAL/驱动和 AP 能力分组，不按 SoC 或品牌直接宣称支持。

| 候选机型 | 初始方向 | 主要难点 | 初始状态 |
|---|---|---|---|
| OPPO Find X7 Ultra | OplusAdapter 基准 | 国家码传播、AP 6GHz 能力、地区 SKU | 有历史 5GHz 状态证据；6GHz 待验证 |
| OnePlus 12、OnePlus Ace 5 | 评估 Oplus 复用 | 具体系统/地区和 routine 差异 | 未测试 |
| realme GT5 Pro | 评估 Oplus 衍生适配 | 私有服务与固件差异 | 未测试 |
| 小米 14/14 Pro/14 Ultra | 评估 XiaomiAdapter | HyperOS 私有接口、地区固件 | 未测试 |
| iQOO 12/12 Pro、vivo X100 Ultra | 评估 VivoAdapter | OriginOS 服务与 AP 能力 | 未测试 |
| 红魔 9 Pro、ROG Phone 8 | 先测 Generic，再决定专用适配 | 厂商 HAL、地区与并发限制 | 未测试 |

注意：vivo X100s 不是骁龙 8 Gen 3；OnePlus Ace 系列也不能全部归入 SM8650。旧任务书中的泛化已纠正。

每个设备档案记录：机型/SKU、SoC 型号、系统版本、地区、Wi-Fi 部件证据、权限、2.4/5/6GHz AP 能力、带宽、并发约束、回滚结果、已测/未测项。

现有 `DeviceInfo` 实际字段为 `brand/model/manufacturer/soc_manufacturer/board_platform`；SoC 型号、fingerprint、固件版本若需新增，先设计兼容扩展。适配器注册顺序为具体匹配在前、Generic 兜底最后；Generic 命中不等于硬件一定是高通或支持 6GHz。

可行性结论仅使用：已验证、条件成立、证据不足、当前权限不可达。ColorOS 同源降低代码分析成本，但不消除适配难点；同 SoC 不消除固件/地区/AP 认证差异。

## 7. 回滚与实验安全

- 执行前保存设置是否存在、值、override 状态、国家码来源、Wi-Fi/热点初始状态。
- 恢复精确原值或取消 override，不固定写 CN/0；恢复后再次采集状态确认。
- 每次只改变一个变量；混合实验必须在单变量结果后进行。
- Wi-Fi 重启可能断开无线 ADB；若无可靠 USB/现场恢复通道，不执行。
- 热点 apply/stop、全量 logcat 清空、设备重启、安装 APK均列为需批准操作。
- 授权后验证原有频段和用户连接状态，不把某个理论 PHY 值作为所有机型必达指标。
- 回滚失败立即停止，保留证据并报告，不继续叠加操作或自动恢复出厂设置。

## 8. 验收与交付

### P0：必须完成，不依赖解锁成功

- 完整基线和分层阻塞分析；明确证据不足与权限边界。
- 所有批准实验有回滚记录，主线未退化，工作区无无关覆盖。
- Rust fmt/clippy/tests/ARM64 build 通过；APK 构建结果、Java 告警单独报告。
- 设备安装与部署仅在授权时进行，使用哈希确认构建/打包/设备产物一致。

### P1：能力链路证据

- 能解释 Framework、HAL、驱动/固件的 6GHz AP 能力与国家码传播状态。
- 信道不仅存在，还应注明 disabled/no-IR 等约束及 AP 适用性；不要求显示 US 才算成功。

### P2：合法授权环境下的端到端验证

- 多源证据确认 AP 实际工作在目标 6GHz 信道，不能仅凭频率下限或列表非空判成功。
- 客户端连接、安全模式、IP/DHCP/NAT、断连恢复及必要的吞吐测试；理论 PHY 与实测吞吐分开报告。
- 320MHz 独立验证，160MHz 成功不推导 320MHz 成功。

### 交付清单

1. 脱敏 evidence 与实验索引，含完整输出、退出码和 rollback。
2. 每机型兼容档案、支持状态矩阵与已知限制。
3. 逆向定位报告：文件版本/哈希、类方法和调用链证据。
4. 独立 PR：Rust 补丁、MockExecutor/解析器/负向路径测试、i18n 和必要的 Binder 协议同步。
5. 质量门禁及构建产物摘要，说明哪些真机操作确实执行、哪些未执行。
6. 无法解锁时提交限制层级与进一步取证建议，不能伪造成功或归咎于未经验证的硬件熔丝。

## 9. 阶段汇报模板

```text
阶段 / 设备 / 系统构建：
目标与授权范围：
已确认事实：
待验证假说：
命令与完整证据位置：
结果和退出码：
变更及回滚状态：
兼容性影响与主线回归：
未完成项 / 阻塞 / 下一步审批请求：
代码、测试、提交与构建产物：
```

先交付基线和计划，由主控确认后逐阶段推进。不要一次性执行所有向量，不把本任务书中的候选方向当成已验证命令。
