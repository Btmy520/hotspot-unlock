# hotspot unlock 项目接手说明

更新：2026-11-29。本文依据当前工作树和项目内全部 Markdown 文档整理。下方首表保留 2026-10 接手期基线；**最新产品形态（Compose MD3E `1.5.0` + JDK 25 / Kotlin 2.4.21 / Rust 2024 + 独立 6 GHz 320 MHz + Root 安全隔离 + 开源合规）以文末 `2026-11-22 ~ 11-29` 章节及 [`ARCHITECTURE.md`](ARCHITECTURE.md)、[`notes/CAPABILITY-MATRIX.md`](notes/CAPABILITY-MATRIX.md) 为准。**

文档结构、阅读顺序与维护约定见 [文档导航](README.md)；面向人的完整读本见 [项目读本](GUIDE.md)。

## 名称与兼容边界

- 项目及中英文应用显示名称：`hotspot unlock`。
- 仓库目录名：`wifi7hotspot`；Android 包名：`com.btmy.wifi7hotspot`。
- 保留 Rust crate/CLI `wifi7core`、Binder 类名、设备部署路径与脚本接口。
- `./build.sh` 输出项目内 `hotspot-unlock.apk`，不再复制至作者固定的 home 路径；历史 APK 和实验文件名保留。
- 接手改名时保留了大量早于本轮的未提交修改。2026-10-23 经用户确认，以 `2f66685` 记录现有 1.2.1 正式源码基线，再分功能提交 1.3.0；不改写历史，不纳入 scratch 实验文件。

## 当前可信开发基线

| 项目 | 当前状态 | 依据 |
|---|---|---|
| 架构 | 原生 Java UI → Rust domain/orchestrator/vendor/exec → Java Binder JSON 桥 | ARCHITECTURE.md、实际代码 |
| 5 GHz 指定宽信道 | PHY120 Root 经 ACS + hostapd CSA 已有实测；UID 2000 指定值仍可能被固件覆盖，自动模式可用 | REPORT-CHANNEL-CORRECTION-20261019.md |
| 应用结果 | 连续两次运行样本核对频段、主信道、频宽；App apply 期限 210 秒 | orchestrator/apply.rs、verify.rs、ShellUtils.java |
| 客户端 PHY | Root 下 netlink/QCA 实际最近帧速率，独立双向采样；不是吞吐量或理论峰值 | REPORT-LIVE-CLIENT-PHY-20261019.md、fixtures/README.md |
| 6 GHz | UI 只向直接 Root + READY + UID 0 开放；core/Binder 再核执行 UID 和 SAP 能力 | PrivilegeState.java、TASK-6GHZ-UNLOCK.md |
| 最近 6 GHz 实测 | 2026-10-19 所有频宽 SAP 列表为空，20 MHz apply 在写入前拒绝，尚无实际发射证据 | REPORT-6GHZ-CHANNELS-STARTUP-20261019.md |
| 双频/MLO | 2.4+5 GHz 产品入口已移除；双 5 GHz AP MLO 未实现 | REPORT-ROOT-6G-GATE-MLO-REMOVAL-20261019.md |
| 系统版本 | 后期实测报告为 Android 16；旧交接的 Android 14 不作为当前依据 | REPORT-MLO-ADB-CONNECTION-20261012.md |

报告位于 `docs/tasks/`。历史记录只代表当时设备和固件，不是本轮即时状态。

## 开发约定

以 `CONTRIBUTING.md` 为质量约定：领域枚举和表驱动校验；厂商私有实现仅进 `vendor/`；公共 API 有文档；生产路径禁止 unwrap；类型化错误；新增依赖说明体积影响，ARM64 ELF 预算 800 KB。Binder 协议改动同步 Rust/Java/bridge 测试；解析器附真实脱敏 fixture；中英文文案同步。

Rust 门禁：`cargo fmt --all -- --check`、`cargo clippy --all-targets -- -D warnings`、`cargo test`、`cargo build --release --target aarch64-unknown-linux-musl`。Java 回归入口在 `scripts/test-privilege.sh`、`test-status-cards.sh`、`test-radio-config.sh`。

区分配置意图、Framework 报告、实际射频、客户端协商与吞吐证据。查不到或权限失败不能归类为硬件不支持。设备实验依当前用户授权和具体任务执行；历史任务书及其已使用授权不自动恢复暂停的研究。

## 已发现的文档/代码差异与后续候选

1. `docs/history/2026-10-12-context-summary.md`、旧实施报告及 `REWRITE_ANALYSIS.md` 存在已被后续报告纠正的“2882 实测”、MLO 成功、BDF 硬件锁死等说法。BDF/OTP 根因未由现有运行证据证明；读取时优先采用最新报告与实际代码，历史原文保留。
2. 6 GHz 深层研究已有静态分支定位，缺活跃驱动对象、选表、power type、请求 mask 等关联运行证据。标准信道补全不等于设备解锁；Root 也不自动补齐能力。
3. 历史独立补丁取消了完整 dumpsys 周期采集，但当前 MainActivity 仍有 15 秒 status 轮询。不能把未合入补丁当当前功能；完整 dumpsys 可能更新诊断队列，后续可单独评估。
4. 接手时 `windows/一键开启6GHz热点.bat` 使用兼容别名 `wifi7.sh 6g`，但经普通 adb shell 执行，缺少直接 Root 通道，且未核退出码即打印成功。这是历史审计；2026-10-24 该脚本与另四个 Windows 脚本已被用户/外部暂存删除，后续提交保留该状态，不恢复或混入本轮提交。
5. 接手时主分支 HEAD 为 `844ca00`，大量实际功能位于未提交工作树；后续已用 `2f66685` 记录正式源码基线。未来改动仍需先核对当前工作树，不能丢弃未提交内容。
6. README 仍含历史性能/兼容性宣传；冷启动、普遍兼容和真实吞吐需要独立测量，不由构建成功推导。

## 已通读的项目文档

以下为接手时项目内全部自有 Markdown 文档（不含构建缓存/第三方工具元数据）。仓库外证据目录由这些报告索引，本轮未全量重读或校验外部原始证据。

- `README.md`
- `docs/history/2026-10-12-context-summary.md`
- `docs/ARCHITECTURE.md`
- `docs/CONTRIBUTING.md`
- `docs/REWRITE_ANALYSIS.md`
- `docs/tasks/briefs/ANALYSIS-SCHEME-3-COLOROS-6G-BYPASS.md`
- `docs/tasks/briefs/CLOSEOUT-6GHZ-UNLOCK.md`
- `docs/tasks/designs/DESIGN-MLO-TOPOLOGY-DRAFT.md`
- `docs/logs/LOG-6GHZ-UNLOCK.md`
- `docs/logs/LOG-MLO-DUALBAND.md`
- `docs/tasks/designs/PLAN-DUAL-5G-MLO-SCHEME.md`
- `docs/tasks/briefs/PROPOSAL-MLO-CAPABILITY-REQUERY.md`
- `docs/tasks/briefs/PROPOSAL-MLO-ROUND5-EXPERIMENT.md`
- `docs/tasks/reports/REPORT-6GHZ-CHANNELS-STARTUP-20261019.md`
- `docs/tasks/reports/REPORT-CHANNEL-CORRECTION-20261019.md`
- `docs/tasks/reports/REPORT-CHANNEL-SELECTION-20261019.md`
- `docs/tasks/reports/REPORT-DUAL-5G-MLO-IMPLEMENTATION.md`
- `docs/tasks/reports/REPORT-LIVE-CLIENT-PHY-20261019.md`
- `docs/tasks/reports/REPORT-MLO-ADB-CONNECTION-20261012.md`
- `docs/tasks/reports/REPORT-MLO-NATIVE-GAP.md`
- `docs/tasks/reports/REPORT-MLO-PHASE1.md`
- `docs/tasks/reports/REPORT-MLO-ROUND3.md`
- `docs/tasks/reports/REPORT-MLO-ROUND4.md`
- `docs/tasks/reports/REPORT-MLO-ROUND5.md`
- `docs/tasks/reports/REPORT-ROOT-6G-GATE-MLO-REMOVAL-20261019.md`
- `docs/tasks/briefs/TASK-6GHZ-UNLOCK.md`
- `docs/tasks/briefs/TASK-MLO-DUALBAND.md`
- `rust/wifi7core/tests/fixtures/README.md`

## App 渐进开发

2026-10-22 新增独立 App 能力诊断阶段，开发顺序、难度和验收见 [App 渐进开发计划](tasks/designs/PLAN-APP-CAPABILITIES-20261022.md)。能力诊断与实际射频控制分别验收，HBS/AP MLO 后端仍待实现。

第一阶段版本 1.1.0 已完成并通过 ADB + Root 包管理器安装；core 实机诊断和 Android JSON 37 条断言通过，用户反馈安装后自行验证成功。原 ColorOS 风险提示根因仍待调查，HBS/AP MLO 控制仍未实现。构建、安装及验收范围见 [App第一阶段报告](tasks/reports/REPORT-APP-CAPABILITIES-20261022.md)。

## App 第二阶段

2026-10-23 版本 1.2.0 新增 Root 手动 AP 接口快照、待应用表单与运行值分离、白名单链路诊断复制。HBS/AP MLO 运行仍按未知显示；接口计数不作为多链路或并发证明。第二阶段已构建并安装，详细验证范围及闲置超时调查见 [第二阶段报告](tasks/reports/REPORT-APP-LINKS-20261023.md)，设计见 [第二阶段计划](tasks/designs/PLAN-APP-LINKS-20261023.md)。

## 控制操作反馈增量

2026-10-23 用户明确暂停电脑搜索热点问题的修复，优先推进独立 App。1.2.1 增加最近控制操作状态、不定进度和耗时，进程内保留忙碌记录，避免页面重建后重复提交；控制结果与系统运行快照分开。具体实现、验证结果与限制见 [控制状态报告](tasks/reports/REPORT-APP-CONTROL-STATUS-20261023.md)，范围见 [本轮计划](tasks/designs/PLAN-APP-CONTROL-STATUS-20261023.md)。

## 闲置自动关闭增量

1.3.0 增加手动读取、待保存开关、明确保存与独立回读，分开显示保存配置和活动热点策略。移除旧版应用射频配置时的隐式防休眠覆盖，旧 CLI antisleep/watchdog 明确弃用；已有超时和厂商值保留，不声称恢复 10 分钟。

PHY120 Root 实机已验证开关关闭/恢复开启、运行中策略跟随、其他热点字段保持及最终完整配置恢复。实际无人连接超时关闭行为和前台 UI 操作仍未验收。详见 [1.3.0 开发与验证报告](tasks/reports/REPORT-APP-IDLE-TIMEOUT-20261023.md) 与 [计划](tasks/designs/PLAN-APP-IDLE-TIMEOUT-20261023.md)。


## 时长设置与语言切换增量

1.4.0 增加闲置时长明确选择、schema 2 双字段回读校验、旧桥只读探测与语言按钮。语言选择跟随系统/中文/English，仅改变应用语言并保留草稿；已有普通状态轮询继续，闲置设置仍需手动读取/保存。

PHY120 Root 下最终 core/bridge 的 10 分钟保存、只改开关保留时长与系统默认恢复均验证通过。单独的零客户端 1 分钟到期实验在约第 66 秒采样中确认热点关闭，完整配置恢复并重新开启。该结论更新了上一节“实际无人连接超时关闭仍未验收”的历史状态；客户端持续连接场景与前台界面操作仍待验收。完整契约、验证和边界见 [1.4.0 报告](tasks/reports/REPORT-APP-IDLE-DURATION-LANGUAGE-20261023.md)。


## Root MLO 与热点链路诊断增量

1.5.0 将手动链路卡升级为三层诊断：专用系统热点 MLO 声明与资源、标准 IWifi/IHostapd 版本、一次 AP 接口快照。旧 capabilities/links 命令与协议保留；新 mlo-diagnostics 仅向真实 UID 0 通道开放，部分失败不会抹去其他证据。

PHY120 当前专用热点声明未报告 MLO，maxMLD=0、桥接资源=false，标准 IWifi/IHostapd 均为 v1；当前一次 AP 接口快照未提供频率/频宽，保持未知。新 CLI 前后完整热点配置与闲置策略一致，非 Root 门禁和 Android JSON 回归通过。没有启停热点或修改电脑网络；控制后端、共同 MLD/link IDs 和实际 HBS 并发仍待后续实现。详见 [1.5.0 报告](tasks/reports/REPORT-APP-MLO-DIAGNOSTICS-20261023.md)。


## AP MLO native 后端定位

2026-10-23 在保持 App 1.5.0 的基础上完成下一阶段只读研究：五个 native 文件与手机哈希匹配；hostapd 已确认存在 MLD 配置、共同 mld_id 匹配、link ID 分配及 Netlink link-add 路径。当前 Root GET_WIPHY 回包包含该 hostapd 使用的 MLD 能力标志，但未执行 AP link 创建或 HBS 并发验证。

同时确认 V1 IfaceParams 不消费尾部 usesMlo、现有双 channel 分支强制关闭 EHT 参数，OEM v9 的三个虚拟设备方法仅返回成功而不创建接口。已排除这些直接接入方式，保留受控单 channel/native 配置候选；下一步是实验计划及 Root 生命周期原型。详见 [AP MLO 后端定位与开发依据](tasks/reports/REPORT-AP-MLO-BACKEND-20261023.md)。本轮为研究文档提交，没有产品功能、APK或系统模块变更。


## 双链路实验计划与统一调试中心

2026-10-24 发布 1.6.0：新增 Root 本机双 5 GHz AP MLO 几何计划与只读预检；旧诊断、实验入口及日志收入默认折叠的“调试与诊断”面板。两条链路独立建模，拒绝频谱重叠，不执行 MLD/link 创建或恢复。原能力查询改为跨 Activity 持有请求，防止页面重建后与其他操作并发。

PHY120 新核心实测属性 315 已报告、命令 148/149 未列出；当前 SAP 列表含 36/40/44/48/149/153/157/161/165，36/160+149/80 仅部分子信道列出，36/80+149/80 全部列出。以上均不代表运行成功或并发获准。预检前后完整热点配置与闲置报告不变，APK已安装，未启动前台；人工交互待验收。详见 [1.6.0 设计](tasks/designs/DESIGN-APP-MLO-EXPERIMENT-20261024.md) 和 [开发与验证报告](tasks/reports/REPORT-APP-MLO-EXPERIMENT-20261024.md)。


## Root 检查点与原生控制基础（1.7.0）

新增完整保存配置检查点 create/status/check/discard，Root 本机双层门禁、Root 私有文件、同 build/boot 限定、严格 Parcel 往返、锁与原子不覆盖发布。仅 status 增加固定端点 PING，响应存活和 MLO 能力分开。App 四项操作及脱敏报告复制全部置于原调试中心，加入全局互斥和后台失效；保留中英文切换。

PHY120 实测完整配置 284 字节，保存、重复保存拒绝、查看、逐字节校验、清除，以及发布中断双链接残留收尾均通过。整轮配置字节与闲置策略保持一致；没有启动 App 前台、启停热点或创建链路。原厂控制通道当前 unavailable，不为测试启动 daemon。自动恢复与 MLO/HBS 启动仍未实现。详见 [设计](tasks/designs/DESIGN-APP-MLO-CHECKPOINT-20261024.md) 和 [验证报告](tasks/reports/REPORT-APP-MLO-CHECKPOINT-20261024.md)。


## 保存闲置设置事务与恢复基础（1.8.0）

新增完整原配置/候选私密事务、durable intent、单次 setter、完整读回及受保护恢复。仅修改闲置开关；原独立 checkpoint 保留。App 调试中心接入六个操作、三态写入事实、Root/身份/生命周期门禁及双语。Framework 没有 CAS，结果不明不自动重试。

PHY120 的 keep 全流程 14 步通过，所有 write_attempted=false，完整配置和用户现有 checkpoint 均保持，测试事务已清理。真实开关提交/恢复目前仅有主机故障注入证据，前台交互未验收。1.8.0/code10 已安装并核验哈希，未打开前台。Rust 235 项、App 1864 条主机断言、1064 条 Android 断言通过；core799984字节，仅余16字节预算。下一轮先处理体积余量，再做真实修改/恢复和界面验收。MLO/HBS启动未实现。详见 [设计](tasks/designs/DESIGN-APP-CONFIG-TRANSACTION-20261024.md) 和 [交付报告](tasks/reports/REPORT-APP-CONFIG-TRANSACTION-20261024.md)。

每轮结束前读取开发、测试、交接日志与 Git 状态，再报告本轮完成、实际验证范围、未完成项和下一轮任务；代码交付必须附准确位置、关键摘录、可读分功能提交及完整补丁。


## 原生 MLO 真机开启研究（2026-10-24）

用户授权尝试MLO/HBS后，从无热点基线完成专属接口与原厂daemon生命周期实验。Root直接启动的同哈希原厂hostapd已实际运行单条36/80 MLD链路，native为ENABLED，内核MLO_LINKS的link0为5180/80。80+80第二条虽登记link1且同MLD，但15次有界观察内仍HT_SCAN、无内核频率；80+20对照越过扫描后信标设置返回-114。双链路发射、客户端MLO及HBS仍未成功，不得显示为产品已支持。

全部设备实验已清理，最终无AP/daemon/socket，国家码CN和SELinux Enforcing保持，用户检查点与保存配置完整比对通过。App仍1.8.0/code10，产品core799984字节未变。新增隔离研究工具及独立证据评估，修正旧采集平目录残留风险；最后runner/guard可读性重构未做新真机激活回归。

下一轮围绕第二条START_AP实际link ID/ACK及Qualcomm SAP/vdev映射定位-114；扫描事件分派另有静态疑点，15秒未完成不等于永久卡死。完整结果、限制、代码位置及验证见[真机开启研究报告](tasks/reports/REPORT-MLO-ACTIVATION-20261024.md)。


## Root运行时定位与独立双AP对照（2026-10-24）

本轮Root kprobe实测明确：同netdev的第二条START_AP请求link1已抵达QCA，但仍选择vdev2/SAP link0，命中已有beacon分支并返回-114。不是cfg80211丢失link ID，不能通过跳过已有beacon检查补齐MLD生命周期。

两个独立AP的对照成功取得不同vdev2/3和两接口ENABLED；但第二份149/20配置实际落在36/20，两接口native/kernel均5180/20，未得到双高频。SCC/信道策略具体分支仍待定位，不能据此判定硬件不支持HBS。

新增可移除内核探针、只跟踪自有子进程的Rust Netlink观察器、双AP对照及主机回归。观察器真机仅只读self-test通过，hostapd模式未验收。63项Python与7项Rust通过，1项主机ptrace集成忽略，fmt/Clippy/ARM64及guard构建通过。两次真机实验正常失败收尾，保存配置/checkpoint保持，临时资源已清理，CN/Enforcing保持。

正式仓库已导入上轮2ef51e3/0c5787a；产品仍1.8.0/code10，core799984字节，MLO/HBS仍未实现。下一轮定位149→36的信道重选，继续查不同vdev加入共同AP MLD的有效入口及成对销毁，再考虑App接入。详见[Root运行时研究报告](tasks/reports/REPORT-MLO-RUNTIME-20261024.md)。


## 原版1.0.0共存对照与dev分支（2026-10-24）

用户要求为当前5GHz识别/握手问题保留旧版对照。已从接手前原APK（bae22b…）生成独立包com.btmy.wifi7hotspot.legacy，显示Wi-Fi7原版1.0，保留1.0.0/code1；安装和冷启动通过。手机当前1.8.0/code10、其辅助文件和checkpoint哈希保持。旧包五个资产名及core内桥接路径独立，原射频逻辑/bridge/资源ID保持；授权后的热点操作及电脑握手尚待对照。

正式仓库从a1e96be创建并切换dev，后续开发提交默认在dev；master保留原基线。新增tools/legacy-coexist构建器和12项回归，固定来源哈希、签名/重解码/全资源校验通过。完整记录见[原版共存安装报告](tasks/reports/REPORT-LEGACY-COEXIST-20261024.md)。下一轮先做两版本同参数热点握手对照。


## 1.8.1：安全类型修复与原版配置后端对照

2026-10-24 修正历史WPA2→Android security=2错误为纯PSK=1，未建模安全类型读回与UI显示未知。新增平台/JSON/真实脱敏字段测试，精简重复CLI帮助并在打包前强制800000字节预算。core799560字节；238项Rust测试和18个主机脚本通过；1.8.1/code11已ADB安装，原版1.0.0共存包保持。

五组UID0直接Binder后端实验均有Framework/内核运行证据，但电脑均未发现目标SSID，没有进入可验证的认证/关联或DHCP阶段。固定36/20MHz条件下旧版和当前版未出现差异；80MHz组实际信道不同不可归因。PSK=1真机写入与新core读回wpa2验证通过，不能称PC连接已修复。完整App/Shizuku/core流程和前台UI未验收。

最终完整配置/热点关闭状态和用户checkpoint保持，框架修改的厂商band属性已恢复，相关settings/overlay有效值一致，自有临时资源清理。详细方法、边界、代码位置和下一轮见 [对照与修复报告](tasks/reports/REPORT-LEGACY-COMPARE-20261024.md)。


## 1.9.0：三种安全模式与 MLO 同信道策略定位

2026-10-24 补齐 WPA2-PSK / WPA2-WPA3 混合 / WPA3-SAE，Android 值分别1/2/3；App草稿、CLI、写入和状态读回均明确区分，未知类型仍未知，6GHz保持纯SAE。保留现有UTF-8口令传递。1.9.0/code12已通过USB Root安装，原版1.0.0共存包保持；core799480/800000字节。240项Rust、18个App主机脚本、双语452键和打包验证通过；三组实际Binder启动与新core读回正确，每组完整配置恢复。

MLO推进新增scc与sap_freq两组固定版本探针及77项Python回归。第一组证实早期MCC检查允许5745、并未触发早期覆盖；第二组32事件定位sap_validate_chan+0x358将vdev3从5745改为5180，模式值3与强制同信道路径一致。SBS启用位采样为关闭，这不证明芯片缺能力。两AP均5180/20，没有共同MLD/links，MLO/HBS仍未开启。

真机自有探针/daemon/接口及8个临时路径已清理，完整当前配置、相关厂商状态恢复；用户旧checkpoint在本轮开始前就不匹配，内容/metadata原样保留，未恢复旧快照。下一轮验证SCC/MCC与SBS的实际运行时控制入口、读回与回滚，再进入不同频率与共同MLD生命周期实验。详见[1.9.0与MLO策略报告](tasks/reports/REPORT-SECURITY-MLO-20261024.md)。


## Root 策略配置读取与下一步控制边界

2026-10-24 新增独立 Rust `policy-reader` 和 Root 私有部署采集器，实际读到当前 PSOC 配置 `gWlanMccToSccSwitchMode=3`、`enable_sbs=0`。挂载仅存在于 helper 私有 namespace，输出仅白名单字段；未开启射频、修改 INI 或重载驱动。磁盘 kiwi_v2 INI 缺 SBS 项，当前缓存 0 的加载/覆盖来源仍待确认。App 保持 1.9.0/code12，产品 core 799480 字节。

SCC 0..6 已确认，初始化 1/2 归一为3；普通热点重启不能证明重新解析 INI。SBS 配置 true 只允许复制固件初始 bit26，不保证位为1；WMI成功响应缓存也不等于独立硬件读回。仍缺可恢复的用户态控制入口、高频物理并发、共同 AP MLD 与客户端 MLO。已有普通 UID 门禁有效，但 App 的 Root runtime 仍位于 shell 可替换的 `/data/local/tmp`，迁入可信私有目录尚待独立修复。

从本轮起每轮明确列出已完成、未实现、技术难点/证据缺口和下一轮目标，收尾复读日志与 Git 状态。下一轮优先迁移 Root runtime 并追查 SBS 配置来源，建立真正的策略重载/恢复契约；MLO/HBS 激活继续保持 Root-only。详情见 [Root 策略控制报告](tasks/reports/REPORT-ROOT-POLICY-CONTROL-20261024.md)。


## SBS 单键加载与恢复（2026-10-24）

按用户“从浅入深、先试具体开关”的要求，找到 ODM 默认及 persist 的 enable_sbs=0 来源。普通 Wi-Fi 开关一次实测未重读配置；临时 bind 只改该字节后，完整重载同一原厂模块实测 PSOC cfg 0→1，撤销后重载读回0，SCC始终3。有效固件位、双高频并发及AP MLO仍未验证，不能显示已支持。

模块重载预演曾因显式传入原参数导致insmod EAGAIN、自动恢复失败；按厂商无参数insmod已恢复。后续无参数方案完成基线/候选/恢复全部步骤。保存配置、旧checkpoint、属性、CN/Enforcing、产品资产保持；探针/bind/stage清理。接口被重建，p2p0类型managed→P2P-device，不能声称接口原样恢复。

新增独立sbs-switch研究工具，正式App仍1.9.0/code12、core799480字节。下一轮先读取有效SBS/固件bit26，再单独推进SCC策略和共同MLD；Root runtime迁移仍待修复。详情与失败记录见[SBS试验报告](tasks/reports/REPORT-SBS-SWITCH-20261024.md)。

MLO 双链路/HBS 的分阶段执行方案与交接材料见 [MLO 射频启动方案](MLO-RF-STARTUP-SOLUTION.md)。


## 1.10.0：Root-only MLO AP 控制与双链路驱动阻断

2026-10-24 发布 1.10.0/code13。新增 App 直接 Root 才可用的单链路 MLO AP 控制：私有部署
`/data/adb/hu-mlo`，启动 36/80、`mld_ap=1`、`mld_id=17` 的独立 AP，报告 native 与内核
link0 证据；停止后按 PID/starttime/socket/ifindex 清理并恢复基线。未选直接 Root 时按钮禁用。
应用图标替换为新的 Android 机器人图片。

两 netdev 共同 MLD 对照（V1/V3）确认 hostapd 能把第二接口纳入同一 MLD（相同 `mld_addr`、
`mld_link_id=1`），但第二链路停 `HT_SCAN` 或 `-114`；QCA
`wlan_hdd_cfg80211_add_intf_link` 是空实现，`mlo_ap_vdev_attach` 不创建 vdev，hostapd 仍把
第二 `START_AP` 发到第一个 netdev。双链路 MLO/HBS/客户端 MLO 仍未实现。

主机 19 个 App 脚本、6 项 mld-pair 测试和构建通过；真机后端 `start→status→stop` 通过并恢复
基线；APK 已安装，App 内按钮由用户验收。完整过程、证据与限制见
[报告](tasks/reports/REPORT-MLO-APP-CONTROL-20261024.md)。


## 1.10.0 演进：Compose MD3E、独立 6 GHz 320 MHz、安全加固与多射频暂缓（2026-10-31 ~ 2026-11-28）

在 `dev` 分支上完成四大里程碑并已通过原签名 R8 Release 包覆盖安装至 `PHY120`：

1. **独立 6 GHz 热点与单播 DHCP 闭环（`949383f` → `5f4726a`）**：
   - 针对国行 Framework `forbidden_6GHz` 限制，`rust/wifi7core/src/orchestrator/standalone_6g.rs` 实现内存 `tmpfs` bind-mount 覆盖 `WCNSS_qcom_cfg.ini` + 原厂 `/vendor/bin/hw/hostapd` 直接发射 + 内置原生单播 DHCP 服务端（`192.168.60.1/24`）+ 动态上游 NAT 转发；
   - 实现高通无线模块（`qca_cld3_*` / `wlan`）与 `WCNSS_qcom_cfg.ini` 的通用动态发现，覆盖 `kiwi_v2` / `peach_v2` 等同家族芯片；在 `PHY120` 实测 6 GHz `320 MHz` 发射与客户端零配置直连。
2. **Jetpack Compose Material 3 Expressive 正式接入（`8d35f06` → `f880300`）**：
   - `ComposeMainActivity` 成为 Gradle 正式入口（保留 `MainActivity.java` 与 `AndroidManifest.xml` 兼容 `build.sh`）；
   - 完成 Dashboard（`SignalHero` 频谱尺与客户端实测 PHY）、Profiles（`RadioDraftPolicy` / `RadioDraftStore` 持久化与运行漂移检测）、Settings（权限通道持久化、6 GHz 连接端监管区解锁、布局切换）、Classic 统一胶囊 & Arc 轨道双导航、折叠屏/平板自适应 Rail、R8 Release 混淆压缩与 ColorOS ART+ 图标。
3. **稳定性、安全隔离与无 Root 动态权限收缩（`6d1d0ce` → `56acd09`）**：
   - 修复 6 GHz 转发守护脚本嵌套 `EOF` 语法崩溃；
   - 新增 Root「STA+AP 并发限制绕过（实验）」开关并在 `PHY120` 实测 `wlan0` + `swlan0` (6G 320MHz) 并发；修复 ColorOS `ActiveModeWarden` 异步关闭 Wi-Fi 竞态（`wait_wifi_off` + 二次复检 `ensure_wifi_on`）；
   - 将 6 GHz Root 运行时与守护脚本迁出 `/data/local/tmp`，隔离至 `0700 root:root /dev/hu6g_rt`（`umask 0077`，`.ko`/`.ini` 路径实施 `dm-verity` 白名单校验）；
   - 无已验证 Root 时动态隐藏所有 Root-only 控件（频段收缩为 `2.4 / 5 GHz` 两段胶囊，隐藏 6G 解锁、并发绕过与 `Wi-Fi 6E`）。
4. **多射频双 AP 试验与干净关闭（`56acd09` → `6f0203e`）**：
   - 完成 L2 网桥问题定位并重构为无网桥 L3 双子网（`192.168.60/61`），随后按决策经 `RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED = false` 与 `MultiBandHotspotHelper.ENABLED = false` 全局关闭，保持单射频链路零开销。

当前质量基线：`wifi7core` **879,912 / 880,000 B**，Rust **235 单测 + 8 doctest** 通过，Kotlin **57 / 57** 单测通过，EN/ZH **683 / 683** 文案键一致。详尽记录见 [2026-11-28 会话成果报告](tasks/reports/REPORT-SESSION-SUMMARY-20261128.md) 与 [多射频禁用说明](tasks/reports/REPORT-MULTIBAND-DISABLED-20261128.md)。

## 1.10.0 演进：全栈工具链升级、MD3E 27 图形质心旋动、全仓双语 API 文档与开源合规（2026-11-29）

在 `dev` 分支上分 6 步推进并逐阶段在 `PHY120` 实机验收通过：

1. **全栈升级**：Gradle `9.9.3`、AGP `9.5.3`、`compileSdk 37.1`、OpenJDK `25.0.5`（`JVM_25` + `NewApi` Lint 硬门禁）、Kotlin `2.4.21`、Compose UI `1.13.0`、Material 3 Expressive `1.5.0`、Rust Edition `2024`（`wifi7core` 降至 `879,704 / 880,000 B`）；`build.sh` 与 19 个主机回归脚本统一迁移至 JDK 25 `--release 17`。
2. **MD3E 胶囊导航与 27 精选图形质心旋动**：Classic / Arc / Rail 严格对齐官方 `FloatingToolbarDefaults`；精选 27 个旋转均衡 `MaterialShapes`，引入 Shoelace 2D 面积质心旋动枢轴与 64 项 LRU 缓存。
3. **全仓 100% 双语 API 文档**：在不改动任何可执行逻辑、严守 `AndroidManifest.xml` 与 `MainActivity.java` 受保护的前提下，完成 142 个 Rust / Kotlin / App Java / BinderBridge 源文件的中英双语公开 API 文档补齐，并定稿 [代码规范与安全红线](CODING-STANDARDS-AND-SECURITY.md)。
4. **GitHub 开源合规与历史脱壳**：新增 MIT [LICENSE](../LICENSE)，补齐无线电监管合规声明与独立开源商标免责声明，新增 `scripts/_resolve-android-sdk.sh` 实现纯净克隆态本机 SDK 自动解析，并从 `dev` 全部历史彻底抹除第三方 SDK/JAR 二进制（洁净推送体积 ~9.8 MB，本地保留备份分支 `backup/pre-oss-purge-4242e27`）。

最新质量基线（2026-11-29）：`wifi7core` **879,704 / 880,000 B**，`binderbridge.dex` **81,148 B**，Rust **235 单测 + 8 CLI + 11 集成 + 8 doctest**，Android Gradle **64 / 64** 单测 + **0** Lint Error，主机 **19 / 19** 回归脚本 + **68** Python 单测，EN/ZH **683 / 683** 键一致。详见 [2026-11-29 里程碑报告](tasks/reports/REPORT-SESSION-SUMMARY-20261129.md)。
