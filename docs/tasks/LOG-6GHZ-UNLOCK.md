# 6GHz 热点研究日志

## 第五轮：把真实运行状态接入诊断与界面

日期：2026-10-11，Asia/Shanghai。设备：PHY120，Android 16，构建 `U.46095f9-20df54a-21294a2`。

**本轮成果：新诊断从设备完整输出得到“5220 MHz / 160 MHz / 802.11ax”，并通过 Java 展示模型验证。新 APK 已构建，未安装。6GHz 信道仍为空，尚无解锁成功证据。**

### 直观成果

| 此前的问题 | 本轮完成的改进 | 验证范围 |
|---|---|---|
| 配置 be=true 容易被展示为正在运行 Wi-Fi 7 | 配置、Framework 能力、实际运行报告分开；本次运行报告为 802.11ax | 一次新设备采集 + Rust→Java 契约验证 |
| 理论 2882 Mbps 容易被理解为实测速率 | 新状态卡不再生成该数值；速率、QAM、安全信息无证据时标为未测/未采集 | 主机测试与界面源码；未做手机视觉验收 |
| 两次过滤 dump，可能混合不同时刻与历史 manager | 新版只执行一次完整 dump，定位当前 tethered manager，保留全部实例 | 命令记录、解析回归 |
| 查询失败容易显示为已停止，或无标记保留旧数据 | 权限拒绝、超时、未知明确分类；保留旧值时显示旧值标记和接收时间 | Java 主机回归 |
| 连接检查/刷新会自动部署并启动 watchdog | 状态刷新改为只读；老核心不兼容时提示更新，取消自动部署 | 调用路径复核与主机边界检查 |
| 6GHz 空列表的原因仍混在多个层级 | 明确保留 Framework 6GHz 位支持、be 位未支持、信道空列表、端到端未知四个独立结论 | 本次完整采集；底层原因仍待验证 |

### 本轮新设备观察

采样窗口：**01:52:43–01:52:59（UTC+8）**。主控只进行了三项只读操作：读取 fingerprint、读取 shell 身份、通过新 Rust API 执行一次 `dumpsys wifi`。没有重新执行已完成的国家码、RUS、routine 或资源实验。

| 观察项 | 本次结果 | 解释 |
|---|---|---|
| 身份 | 同一系统构建；shell UID 2000 | 不具备设备 root 的证据 |
| dump | 退出 0；stdout 810741 字节；stderr 0 字节 | 无超时/截断/不完整标记，本地子进程回收确认 |
| 采集耗时 | 386 ms | 单次采样，不是性能保证 |
| 当前 tethered manager | 1 个；running；源文件第 343 行 | Framework 当前状态报告 |
| 配置 ax / be | true / true | 不是运行标准 |
| 运行频率 / 带宽 | 5220 MHz / 160 MHz | 没有证明 6GHz 或 320MHz |
| 运行标准 | raw=6 → 802.11ax | 不能从 be 配置推成 802.11be |
| Framework 能力 mask | 3327 | 包含 AP 6GHz 位，不含 be 位；不等于永久硬件能力 |
| 6GHz 信道 | `[]` | 空列表事实；具体 HAL/驱动/策略原因仍未知 |
| 6GHz 端到端能力 | unknown | 没有客户端、空口或吞吐验证 |

[脱敏状态报告](/tmp/wifi7hotspot-round5-20261011-_j6ctmqf/evidence/PHY120/U.46095f9-20df54a-21294a2/round5/before/live-capture/report.json)。原始双流单独保存在同目录，可能包含隐私，不默认提交或分享。

### 代码与验证成果

- 独立 worktree：`/home/btmy520/wifi7hotspot-live-status`，分支 `fix/live-softap-diagnostics`。
- 第四轮补丁先保存为本地提交 `2b63fa6`；第五轮在其上新增修改，未合并到原 master、未推送、未部署。
- 新命令：`wifi7core status --json --schema 2`。Rust 8 秒采集期限、双流排空、每流 4 MiB 上限；Android 外层 15 秒期限、每流 1 MiB 上限。
- 默认旧 `status --json` 保留 schema 1 兼容。旧协议仍不能当作运行 Wi-Fi 7 的可靠证明；新版 UI 固定消费 schema 2。
- Rust **104 项测试通过**：70 单元 + 26 集成/CLI + 8 文档测试；fmt、clippy `-D warnings`、ARM64 release 均退出 0。
- Java **77 项主机断言通过**；原评审五项异常复现均正确拒绝；实际 Rust 报告跨语言 **6 项断言通过**。
- 评审发现并修复：重复能力字段、内层超时负退出码、宽松 JSON/重复键、多个 manager 的汇总状态冲突。失败记录保留，最终复核无本次范围内阻断项。

| 产物 | 大小 | SHA-256 |
|---|---:|---|
| ARM64 核心 | 685496 字节 | `600f5e8eb66322104c6c60084427c9f73ba9df19cfd51af3991fcc5334c4ea17` |
| APK | 566366 字节 | `8d7a0c9726400667b6e36cfb71a6c9a3a3f6ef190d10a34224f81251765a7c94` |

[候选 APK](/tmp/wifi7hotspot-round5-20261011-_j6ctmqf/apk-build-ljq_7lud/wifi7hotspot-oppo.apk) 在隔离目录打包，脚本副本移除了固定路径覆盖和安装入口。包内核心、Binder dex 与本轮构建文件哈希一致；不代表与手机部署文件一致。

Java 编译仍有告警：应用编译 8 条 warning、Binder 编译 1 条 warning，包含 Java 8 bootstrap class path 与可选 androidx annotation 缺失，另有现存 deprecated API 提示。完整日志已保存，不能称全项目零告警。

19 项旧产物/脚本存在性及哈希检查未变；前四轮 **569/569** 个索引文件哈希匹配。原工作区已有任务书和 MLO 文件未被覆盖；`TASK-MLO-DUALBAND.md` 未读取。本日志以新文件补入原工作区，并在独立 worktree 保留同文副本。

### 历史事实、用户描述、假说分列

| 类别 | 当前可用内容 |
|---|---|
| 早期交接历史 | 任务书记载的旧 APK 安装、旧文件删除等；本轮未重复执行，不混入本轮操作统计 |
| 前三轮实测/静态证据 | 国家码来源链、资源类型和缓存差异、101/102 的 5GHz 策略链及非对称恢复、系统 RUS 拒绝列表含 CN、feature 服务集合无 forbidden_6GHz |
| 第四轮事实 | 保存的完整 dump 离线解析及诊断补丁；零次设备访问，不更新设备观察时间 |
| 第五轮事实 | 上述三项只读操作、新完整 dump、主机补丁/测试/构建；UI 尚未在手机运行 |
| 用户描述 | Find X7 Ultra、FastConnect7800/WCN7850；商品 Wi-Fi 芯片型号仍未独立鉴定。当前 Android 16 有读取证据，早期 Android 14 描述不代替它 |
| 待验证假说 | 动态 RUS 生效值、厂商国家码与缓存、native 属性消费者、HAL 空信道来源、驱动/固件/regdb 限制、6GHz/320MHz 能力 |

此前路径定位的实质收获：6GHz 资源空字符串本身不会把非空底层信道表清空；Oplus 有独立国家码/RUS 策略；101/102 是已定位的 5GHz 路径，不能当 6GHz 解锁键。动态 RUS 和 native 文件读取存在权限边界，不能直接断言当前拒绝分支或硬件熔丝原因。

### 设备状态与回滚

本轮 **设备写入为零**，没有新增待回滚设备改动。没有安装/部署、apply/stop、国家码/overlay/routine/属性修改、Wi-Fi 开关、重启或清日志。

第三轮最后读取的 Framework 国家码 CN、routine -1、厂商 band/带宽属性及 hostapd 状态属于历史采样；本轮未重新核验这些项目。第二轮的 STA disabled、资源缓存/RRO 差异也保留原时间边界。不能把本次热点状态推及所有系统状态或客户端连接。

旧资源缓存、厂商属性和默认国家码 US 等缺少更早原态与作者记录，继续保留；不能声称所有历史改动都已恢复，也不能自动清理。routine=-1 不证明从未执行或已完整回滚。

### 对照新版调整后的下一步

1. 本轮已补齐第四轮待办的有期限采集、版本化状态与 UI 接入，不再重复离线诊断实验或旧基线。
2. 继续研究时优先使用可合法取得的同构建离线镜像/符号，追踪 native 属性消费与 HAL 信道来源；对已拒绝路径不重复探测，不调用有写副作用的 getter 或 RUS reload。
3. 不将填 PSC 字符串、猜 routine 编号或任意切换国家码当作验证方案。动态 RUS/缓存证据仍缺失时保持未知。
4. 候选 APK 可供审阅；真机安装、核心部署、控制或射频实验必须先准备具体影响、精确备份/恢复和后置核验，再取得具体批准。“继续下一轮”未被当作写入授权。
5. Android/Shizuku 实机进程清理、手机排版、其他 ROM 格式及客户端/空口/吞吐未测；本地回收不保证远端进程全部终止。完整 P0/P1/P2 与远端 PR 尚未完成。

### 可追溯记录

- [本轮详细报告](/tmp/wifi7hotspot-round5-20261011-_j6ctmqf/REPORT.md)
- [本轮计划](/tmp/wifi7hotspot-round5-20261011-_j6ctmqf/PLAN.md)
- [最终评审（含修复后的结论）](/tmp/wifi7hotspot-round5-20261011-_j6ctmqf/analysis/review/FINAL-REVIEW.md)
- [历史操作及最后观察时间](/tmp/wifi7hotspot-round5-20261011-_j6ctmqf/analysis/integrity/HISTORY.md)
- [第三轮限制层级报告](/tmp/wifi7hotspot-round3-20261011-6kwg0qev/REPORT.md)
- [第二轮国家码、资源和 Oplus 调用链](/tmp/wifi7hotspot-round2-20261011-hqrs7krd/REPORT.md)

原始证据和构建产物保存在权限 0700 的 `/tmp/wifi7hotspot-round5-20261011-_j6ctmqf`；`/tmp` 可能被系统清理。本日志及源码在工作区保留，原始敏感材料不默认入库。

## 第六轮：取得监管表样本，排除两类 HAL 误判

日期：2026-10-11。**本轮首次取得完整 `regdb.bin` 并定位 CN 候选记录；同构建 HAL 字节码另确认了初始化返回值和错误日志的两个陷阱。6GHz 仍未解锁。**

### 直观成果

| 原来的证据缺口 | 本轮得到的结果 | 仍不能推出什么 |
|---|---|---|
| regdb 只有路径/哈希 | 已取得 24278 字节，哈希与基线一致 | 不能证明当前固件加载的就是它 |
| 国家记录尚未定位 | 从 offset 0x2 按 16 字节步长观察到 210 个连续候选记录；CN 在 0x262 | 没有完整格式规范，不能把某个 raw 字节当作 6GHz 开关 |
| 校验机制未知 | 全文件 16 位异或为 0xffff，关系可复核 | 不证明加载器执行该校验，也不证明没有额外签名 |
| HAL 初始化 true 容易被当作可用 | 一处注册异常路径仍返回 true，已用 fallback 指令核对 | 不证明服务已连接或热点启动成功 |
| “No HIDL or AIDL service”容易被当作无 HAL | 一处初始化在选择 AIDL/HIDL 分支后仍无条件打印这句话 | 不能凭单条日志判定 HAL 不存在 |
| driver command 成功语义不清 | 定位到同步 Binder proxy；无异常返回后包装层即 true | 不等于固件/射频/客户端验证通过 |

CN 候选记录原始字节：`9c 00 74 00 00 43 4e 00 43 4e 00 28 03 00 00 00`。其中小端 156、0x74 与公开 Qualcomm 代码中的 CHINA / APL14_CHNA 编号相符；但公开结构和本机二进制布局不同，6GHz 相关字段含义仍列为假说，未据此制作修改文件。

`file` 的“OpenPGP Secret Key Version 4”识别不能作为格式/签名结论。已保存只读字节审计脚本，所有未知字段保持 raw。公开 Sony/Qualcomm 源码只作格式参考，下载 URL、固定 blob ID 和哈希留档，不冒充 PHY120 同构建驱动实现。

### 操作、状态与保护

- 设备读取窗口为 **02:06:32（UTC+8）**，四项操作：fingerprint、id、驱动 pull、regdb pull。前三个成功读取项目是身份两项及 regdb；驱动 pull 在 stat 阶段被 Permission denied 拒绝，未重试。
- 身份仍为同一 PHY120 / Android 16 构建，UID 2000。基线 shell 哈希曾成功与本轮 adb pull 拒绝分别保留，不把不同入口结果等同，也不推断系统文件变化。
- 本轮没有重新采样热点。最后完整采样仍是第五轮的 **5220MHz / 160MHz / 802.11ax、6GHz 信道=[]**；国家码/routine/属性沿用各自历史观察时间。
- 同构建四个类的正常反编译，加两个 fallback 输出，共六次 jadx 均退出 0。没有在设备上调用这些初始化或 driver command，也没有修改系统类。
- **设备写入零次，无新增待回滚改动。** 历史缓存/属性继续保留，不能声称历史改动全部恢复。
- **1872/1872 份旧索引文件哈希匹配**；第五轮 24 个文件及完整暂存补丁未变。本轮无产品代码改动，不重复 Rust/Java/APK 门禁；不安装或部署。
- `TASK-MLO-DUALBAND.md` 未读取。日志只在原工作区末尾追加；独立 worktree 内的第五轮日志/补丁快照保持原样。

### 下一步证据缺口

需要同构建的驱动/固件加载实现及 regdb 正式布局，才能确认“磁盘文件 → 实际加载 → 国家规则选择 → AP 6GHz 信道”的因果链。优先使用可合法提供、能核对哈希的离线模块或镜像；不重复已拒绝路径，不猜 routine，不更改国家码、监管表或固件。

动态 RUS 当前内存值和 native 属性消费者仍未知。`showKey` 是调试日志开关，不能当成读取 RUS 键的接口，未调用。FastConnect7800/WCN7850 仍属用户描述，未通过本轮鉴定。

[第六轮详细报告](/tmp/wifi7hotspot-round6-20261011-sau6hrev/REPORT.md) · [字节观察结果](/tmp/wifi7hotspot-round6-20261011-sau6hrev/host/regdb-byte-audit.stdout) · [本轮计划](/tmp/wifi7hotspot-round6-20261011-sau6hrev/PLAN.md)

本轮原始资料保存在权限 0700 的 `/tmp/wifi7hotspot-round6-20261011-sau6hrev`，不默认提交；设备写操作仍须事先具体批准。


## 第七轮：确认查询会更新诊断缓存，移除候选 UI 周期采集

日期：2026-10-11。**实质成果：同构建字节码证实，完整 `dumpsys wifi` 会主动采集并追加诊断记录；候选 UI 已取消每 15 秒轮询，隔离 APK 构建成功。6GHz 尚未解锁。**

### 新证据与计划调整

| 本轮确认 | 对后续工作的影响 |
|---|---|
| `WifiServiceImpl` 完整 dump 先调用 `captureBugReportData(7)` 再打印诊断 | “不改无线设置”不能等同于“系统诊断状态不变” |
| 该路径请求 ring-buffer、采集日志并追加诊断队列 | 优先复用保存转储，减少无目的查询 |
| 队列最多 4 条，满时删除最旧一条 | 周期状态采样可能挤掉原有诊断记录，候选 UI 移除定时轮询 |
| reason=7 提前跳过 `flushRingBufferData` | 不能误报为调用了该 flush；也不保证 HAL 内部完全无副作用 |
| 保存转储的 4 份 Bug dump 均为 reason=7，20 个 ring-buffer payload 全空 | 这些空段没有可进一步解码的驱动内容，不代表驱动无数据或不支持 6GHz |

调用链由第二轮同构建 `service-wifi.jar` 的正常/fallback 反编译交叉确认，三次 jadx 均退出 0。真实 public 方法名是 `captureBugReportData`；正常输出将它合并显示为 lambda 名，fallback 已消除命名歧义。方法、行号和来源哈希见[详细报告](/tmp/wifi7hotspot-round7-20261011-v8jpnlca/REPORT.md)。没有在手机上调用这些方法。

第五轮保存转储还提供了版本匹配线索：FW `2.0.0.0.1788.2`、HW 标签 `KIWI_V2`、Driver `5.2.1.92C`。这是历史 Framework 缓存打印值，不是本轮新采样或芯片鉴定。`Supported Feature set=-1` 不解释为全能力支持。

### 本地落地与验收

- 第五轮 24 文件及暂存补丁校验后，通过 `commit-tree` 建立 checkpoint `715fcea`；原 worktree 的 HEAD、索引和补丁未变。
- 新工作区 `/home/btmy520/wifi7hotspot-status-sampling`，分支 `fix/on-demand-softap-status`，提交 **`57f37fb`**。仅 4 文件变化：取消 15 秒轮询、中英文快照刷新提示、采样副作用说明。
- 进入界面、权限/服务回调、手动刷新和已有控制完成回调仍可查询；保留并发抑制。持续停留时不再定时采集，外部变化需刷新才能看到。
- `git diff --check`、隔离 APK/ARM64 构建、编译字节码检查均退出 0。包内核心和 Binder dex 与构建文件一致；未安装、未推送、未合并原 master。
- [候选 APK](/tmp/wifi7hotspot-round7-20261011-v8jpnlca/apk-build-x1dusomg/wifi7hotspot-oppo.apk)：566366 字节，SHA256 `1b4efd6b29d911e094e9165bc7f2c5b89ce7c1509ceaa954a21bf06961ee412a`。
- 核心仍为 685496 字节，哈希与第五轮一致。Rust/解析器未变，本轮未重复第五轮测试；Java 仍有应用 8 条、Binder 1 条 warning，不能称零告警。UI 生命周期、排版、远端进程清理没有真机验证。
- 主机转储审计初版误将 logcat 标头当分隔符而退出 1；已保留失败版本与输出，修正后退出 0。没有因此重采设备日志。
- **1960/1960 份旧索引文件哈希匹配**，第五轮 24 文件和暂存补丁未变。原日志仅追加，MLO 任务书未读。

### 操作、设备状态与回滚边界

**本轮设备访问 0、配置写入 0，无新增待回滚设备变更。** 所有成果来自历史样本、本地主机分析与构建。

需要补充历史“只读”用语的边界：此前完整查询产生了系统诊断采集/队列追加副作用，不能描述为设备内存完全不变。原诊断队列缺少精确快照及恢复接口，未恢复，也不会通过清日志或重启尝试回滚。旧资源缓存、厂商属性、默认国家码等仍保留，缺少更早原态，不宣称历史改动全部恢复。

| 证据类别 | 当前结论 |
|---|---|
| 历史设备事实 | 最新完整热点采样仍为第五轮 01:52:59（UTC+8）：5220MHz / 160MHz / 802.11ax，6GHz 信道=[]；第六轮 02:06:32 身份查询为同一 PHY120 Android16、UID2000 |
| 本轮静态事实 | 完整 dump 的诊断采集链、四条队列及 reason=7 flush 分支；不更新设备观察时间 |
| 用户描述 | FastConnect7800/WCN7850 仍未独立鉴定，KIWI_V2 标签不足以直接等同商品芯片型号 |
| 待验证假说 | 动态 RUS、native 属性消费者、regdb 实际加载路径、CN 与空信道因果关系、HAL/驱动/固件限制以及 6GHz/320MHz 可用性 |

### 下一轮方向

利用已有固件/驱动版本线索，优先匹配能合法取得并校验来源的同构建离线模块/镜像，继续补 native 属性和 regdb 加载链；不重试已拒绝模块读取、不猜 routine、不改国家码。没有底层证据时保持未知。安装候选包及任何真机写操作仍需具体影响、备份/恢复方案和事先批准。

[第七轮报告](/tmp/wifi7hotspot-round7-20261011-v8jpnlca/REPORT.md) · [转储审计摘要](/tmp/wifi7hotspot-round7-20261011-v8jpnlca/host/saved-dump-audit-v2.stdout) · [本轮补丁](/tmp/wifi7hotspot-round7-20261011-v8jpnlca/round7-ui.patch)

原始证据保存在权限 0700 的 `/tmp/wifi7hotspot-round7-20261011-v8jpnlca`，不默认提交，可能随系统临时目录清理而丢失；关键结论和提交已在工作区保留。


## 第八轮：官方源码提供 CNSS 加载链，成功标志语义得到澄清

日期：2026-10-11。**有关键调查进展：找到 Find X7 Ultra Android16 官方源码，驱动版本与设备历史转储一致，并定位 regdb 的主机加载与固件传输路径。尚未解锁 6GHz。**

### 直观成果

| 原来的缺口 | 本轮推进到哪里 | 仍缺什么 |
|---|---|---|
| 仅有 regdb 文件和通用 Qualcomm 参考 | 找到 OPPO 官方 PHY120 Android16 分支，`QWLAN_VERSIONSTR=5.2.1.92C` 与设备 dump 相同 | 发布版不同，不能认定运行模块与源码完全对应 |
| 不清楚谁加载 regdb | 定位 CNSS 平台驱动 → firmware loader → 分段 QMI → 固件响应链 | 本机实际选中文件和固件解析结果 |
| 不清楚路径如何选择 | 逻辑请求名可为 regdb.bin 或 kiwi/regdb.bin，取决于设备树/设备 ID | loader 搜索路径、映射及当前编译条件 |
| “加载成功”字段易误判 | `regdb_loadsuccess` 在文件取得后、QMI 发送前置位 | 它不能证明固件已验收/采用监管表 |
| 正常开 Wi-Fi 是否证明监管表成功 | 公开启动流程没有检查该次 regdb 下载返回值 | 不能推导具体固件 fallback 或 6GHz 能力 |
| 缺少可读状态入口 | 定位 firmware_ready 只读 sysfs 属性并单次尝试 | Permission denied，状态未取得，未重试 |

关键路径（**公共源码参考，不是本轮设备执行轨迹**）：

```text
CNSS fw_mem_ready
  → regdb.bin / kiwi/regdb.bin
  → firmware loader 取得字节
  → 置 regdb_loadsuccess 标志
  → 分段 QMI 发送并检查固件响应
  → 固件解析/国家规则选择（仍缺证据）
```

官方来源：[固定提交 8768ca6](https://github.com/oppo-source/android_kernel_modules_and_devicetree_oppo_sm8650/commit/8768ca6e18975487308e8a2809b8062c1d610079)，对应 **PHY120_16.0.0.202(CN01)**。第三轮已保存设备属性为 **PHY120_16.0.10.500(CN01)**；驱动版本字符串相同不能消除这个差异。本轮取得 12 份源码，逐份核对固定提交中的 Git blob 和 SHA256，未运行下载仓库的脚本。

公开国家表的四个条件分支都给 CN 的 6GHz 参数为 0；但其 C 结构仍不能直接套到本机 regdb 二进制，也未证明设备使用这些编译分支。源码 database version 42 与历史 regdb_version=16 分别保留，不假定版本命名空间相同。

### 本轮实际操作与设备状态

- **02:29:35（UTC+8）**，主控持研究锁顺序执行四项 ADB 调用：连接枚举、id、fingerprint 均退出 0；读取 `/sys/bus/platform/drivers/cnss2/firmware_ready` 退出 1，Permission denied。
- 新入口的公开实现为 S_IRUGO、无 store，show 仅读状态位；事先审查并补入计划后才读取。没有访问未经审查的 cnss_debug，没有尝试提权或换入口绕过。
- 拒绝结果不能证明节点不存在，也不能取得或推断其成功标志。完整输出、时间和退出码已保存。
- 身份仍为同一 PHY120 Android16 构建、UID2000。本轮没有重新查询热点；最新完整 AP 样本仍是第五轮 **5220MHz / 160MHz / 802.11ax、6GHz=[]**。
- **设备配置写入零次，无新增待回滚配置。** 历史诊断缓存/属性的未知恢复边界继续保留，不能声称历史改动全部回滚。

### 成果保护及下一步

**4489/4489 份旧索引文件哈希匹配**；第五轮 24 文件和暂存补丁未变，第七轮 `57f37fb` 工作区保持干净。本轮不改产品代码、不重复 Rust/Java/APK 门禁、不安装部署。日志只追加，MLO 任务书未读。

本轮关键进展属于“限制定位和证据链”，不是“解锁突破”。用户描述的 WCN7850/FastConnect7800 仍未独立鉴定；当前模块实现、真实加载文件、QMI/固件验收及空信道因果关系仍待验证。

下一轮优先补 **CNSS 平台模块/对应版本离线镜像**，不再只盯 qca_cld3 模块；或在公开源码中继续追踪固件监管事件到 AP 信道过滤的链条。对本轮 sysfs 和旧模块拒绝路径不重复试探。真机写操作仍须具体批准。

[第八轮详细报告](/tmp/wifi7hotspot-round8-20261011-txvhj974/REPORT.md) · [来源及代码锚点](/tmp/wifi7hotspot-round8-20261011-txvhj974/host/source-chain-audit.stdout) · [更新后的计划](/tmp/wifi7hotspot-round8-20261011-txvhj974/PLAN.md)

原始材料保存在权限 0700 的 `/tmp/wifi7hotspot-round8-20261011-txvhj974`，不默认提交；临时目录可能被系统清理。


## 第九轮：取得本机模块，监管路径首次得到真实二进制确认

日期：2026-10-11。**关键取证突破：成功从手机读取当前 Wi-Fi 驱动与 CNSS 模块，确认了加载器调用、regdb 标志语义及 6GHz 信道处理代码。尚未解锁 6GHz。**

### 授权变化与本轮选择

用户已允许开展真机测试；设备文件修改、重启及其他高风险操作仍须先交用户审查。本轮采用不改设备文件/配置的内容读取测试，未使用高风险操作。当前项目的 OplusAdapter 和 Binder bridge 已重新核对：已知 routine101/102 是 5GHz 路径，apply 会写配置并重启热点，不能因项目功能来自逆向就把这些入口当作已验证的 6GHz 实验。

### 直观成果

| 前轮停留的位置 | 本轮实际成果 | 证据边界 |
|---|---|---|
| adb pull 模块失败，只有公开旧发布版源码 | `adb shell -T cat` 成功取得两份手机模块 | 使用既有 shell 权限，未改权限/SELinux、未在手机落盘 |
| 公开源码与当前构建不完全对应 | Wi-Fi 模块哈希与第一轮相同；两份模块均经手机端/主机端 SHA256 核验 | 当前磁盘文件，不是运行中内核对象快照 |
| direct/nowarn 编译分支未知 | 本机 `cnss_request_firmware_direct` 实际调用 `firmware_request_nowarn` | loader 当前搜索目录仍未取得 |
| 成功标志先于 QMI 仅有参考源码依据 | 本机指令确认同字段偏移/掩码，先置 regdb 标志、后 QMI 发送 | 不证明固件验收或规则生效 |
| 是否完全缺少 6GHz 处理代码未知 | 本机驱动包含 6GHz 分支，过滤 disabled 状态/标志的信道 | 不等于当前 6GHz 信道非空或 AP 可用 |

**权限结论已纠正：`adb pull` 被拒绝不代表 shell 内容读取不可达。** 这次是根据旧 shell 哈希成功记录验证不同读取通道，没有重复 adb pull，也没有提权。

| 本机样本 | 大小 | SHA256 |
|---|---:|---|
| qca_cld3_kiwi_v2.ko | 19226288 字节 | `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185` |
| cnss2.ko | 868872 字节 | `cfce73bc50da6461cf82828b0c53524a08a4962b230cb72a8108ad3a9f2ba241` |

### 可复核关键点

以下为 ELF `.text` 节内偏移，不是内核运行地址：

- CNSS `0x8610` 的 CALL26 重定位目标为 `firmware_request_nowarn`。
- regdb 请求成功后对对象 `+0x1ea0` 置 `0x10`；状态 getter 读取同字段/掩码；QMI 发送调用在 `0x27578`。因此 regdb_loadsuccess 不代表 QMI 或固件最终成功。
- 启动调用者 `0xd2ac` 传入类型 4 请求 regdb，随后未测试该次返回值；正常启动不能独立证明外部监管表下载成功。
- Wi-Fi `0x1f4d84` 调用 `wlan_reg_get_usable_channel`；内部信道选择函数 `0xec494` 跳入 6GHz 分支，并检查 disabled 状态与 flags bit0。

分析使用主机 readelf、隔离环境中的 Capstone/pyelftools；没有在手机安装工具。指令、原始字节、函数偏移、重定位和哈希均归档。公共源码只辅助识别结构/枚举，不因局部对应就认定整份公开代码为当前构建。

### 真机操作、状态与保护

- 时间窗口 **02:37:20–02:40:17（UTC+8）**，主控持锁执行 **8 项 shell 调用，6 成功、2 拒绝**：身份、fingerprint、Wi-Fi 模块读取、CNSS 路径核对/读取、hostapd 内容读取、firmware 搜索参数读取及模块哈希核验。
- 两次拒绝分别是 `/vendor/bin/hw/hostapd` 和 `/sys/module/firmware_class/parameters/path`，均 Permission denied、0 字节；未重试或改权限。
- **设备文件修改/设置修改/重启/安装/热点切换均为 0，无本轮新增待回滚设备变更。** 历史缓存与属性的未知恢复状态继续保留。
- 没有重新运行完整 dumpsys wifi。最新完整 AP 观察仍是第五轮 5220MHz / 160MHz / 802.11ax、6GHz=[]，不伪称本轮更新热点状态。
- **4560/4560 份旧索引文件哈希匹配**。第五轮 24 文件及暂存补丁、第七轮候选工作区保持原样；本轮无产品代码修改，不重复已有构建门禁。MLO 任务书未读。

### 事实与下一步

这轮将若干判断从“公开源码参考”提升为“本机文件静态证据”，可以排除当前驱动完全没有 6GHz 信道处理代码的解释。用户描述的 WCN7850/FastConnect7800 仍未独立鉴定；固件当前接收结果、有效监管规则、信道表内存状态和空 AP 信道直接原因仍未知。

下一轮可直接沿本机模块的固件监管事件、offload 标志和信道表更新链逆向，无须继续等待公开源码完全同版本。若需要部署探针或其他写文件/重启实验，先提供具体产物、命令、影响和恢复方案供用户审查。

[第九轮报告](/tmp/wifi7hotspot-round9-20261011-553dw5t6/REPORT.md) · [二进制证据锚点](/tmp/wifi7hotspot-round9-20261011-553dw5t6/analysis/BINARY-ANCHORS.json) · [执行计划](/tmp/wifi7hotspot-round9-20261011-553dw5t6/PLAN.md)

本轮原始模块、设备输出和主机工具日志位于权限 0700 的 `/tmp/wifi7hotspot-round9-20261011-553dw5t6`，不默认提交或上传；临时目录可能被系统清理。


## 第十轮（2026-10-11）：离线定位 disabled 写入与 usable/AP 排除条件

### 本轮新增成果

已从第九轮本机模块中定位到三类不同的丢失点：**master 默认不启用、current 表再次禁用、usable/AP 响应排除**。取得的是静态定位进展，尚未证明当前设备实际命中了哪一项，未解锁 6GHz。

| 新结论 | 本机二进制锚点（.text 偏移） | 仍需验证 |
|---|---|---|
| offload 决定是否处理固件扩展监管事件 | rx_ops 注册 `0xc2da8/0xc2dbc`；setter `0xeb328` 写 psoc_reg+0x11643；扩展入口 `0xf9a30–0xf9a3c` 读取同一字段，为 0 时直接成功返回。 | ignore-fw 配置、WMI regulatory_db service 及最终 offload 值。 |
| 主机国家规则与固件设置是分路 | `reg_set_country` 的 `0xf5cb4–0xf5d04`；主机路径 `reg_program_chan_list` 的 `0xeb1d8/0xeb210` 调用本地主机 reginfo/普通 master 处理。 | 当前实际使用哪一路；不能因模块里有国家表就断定它正在生效。 |
| 6GHz master 默认就是 disabled | `0xe1f94/0xe1fe8/0xe203c` 写相邻 state=0、flags=1；零规则跳过 population，匹配规则后才在 `0xe4b78–0xe4b9c` 清 disabled 并设置状态。 | 各 AP/client 规则数量、范围及填充后的有效信道数。无规则可导致“从未启用”，不必出现后续禁用日志。 |
| 当前表存在明确的批量禁用指令 | 频率范围外 `0xe0350`；band_capability 位于 pdev_reg+0xb654，**非零且缺 bit 2** 经 `0xe04e0` 进入 6GHz 禁用函数；`0xe4388–0xe4390` 对 60 项写 state=0、flags\|=1。secondary 在 `0xe0f60` 也调用它。 | 范围、band_capability、keep_6ghz_sta_cli_connection 及保留连接区间。零掩码会跳过本门槛，不等于禁用所有频段。 |
| usable 丢弃与 AP 资格排除不同 | 复用第九轮 `0xec5b8/0xec5c0`，跳过 state==0 或 flags bit 0；新增 AP 过滤证据 `0xf55a8–0xf55f8` 清 AP 模式位、必要时清零响应。 | 底层表是否已为空，或仅 AP 位被清；不能把两者混称为信道 disabled。 |

重要补充：第九轮 usable 反汇编的 `0xed750` 与本轮 AP helper 已衔接。**filter_mask=0 仍有 AP/GO 的 indoor、SRD、DFS 资格过滤**；concurrency 请求另经 PCL（`0xf5208`），不能假定所有请求走相同的 primary 表流水线。

### 证据归档与入口

- 前九轮 `/tmp` 原件全部保留，并复制到仓库外持久目录 `/home/btmy520/wifi7hotspot-evidence/20261011-round10/archives/`，顶层权限 0700，未上传。
- 5732 个原索引路径均存在、原 SHA256SUMS 与原件一致；只重新校验 qca_cld3_kiwi_v2.ko 与 cnss2.ko，哈希吻合。**未做全部旧文件内容重校验。** 旧绝对路径用映射解释，外部工具符号链接未展开备份。
- [归档说明](/home/btmy520/wifi7hotspot-evidence/20261011-round10/README.md)；[目录及原哈希清单索引](/home/btmy520/wifi7hotspot-evidence/20261011-round10/ARCHIVE-INDEX.json)。
- [本轮完整报告](/home/btmy520/wifi7hotspot-evidence/20261011-round10/round10/REPORT.md)；[指令定位索引](/home/btmy520/wifi7hotspot-evidence/20261011-round10/round10/ANCHORS.md)；机器索引为同目录 ANCHORS.json。
- 新增反汇编位于本轮 `host/`：`event-offload-disassembly.stdout`、`chan-update-disassembly.stdout`、`callback-country-ap-disassembly.stdout`、`route-filter-bridge-disassembly.stdout`。每组配有命令、时间、退出码和输出哈希 JSON。

### 实际操作、事实边界与失败

本轮实际执行：本地主机证据复制、索引存在性检查、两份关键模块校验、固定公开提交的四份参考源码下载及 Git blob 验证、四组定向反汇编、复用第九轮 usable/filter 输出、生成锚点/报告并追加本节。未重复设备基线或已完成实验，未重读任务文档或 TASK-MLO-DUALBAND.md，未修改产品代码或其他工作树暂存内容。

**设备命令 0；安装/部署探针/设备文件或设置修改/重启均为 0；本轮待回滚设备改动为 0。** 最近完整 AP 状态仍沿用第五轮快照，不能作为本轮即时观测。历史诊断缓存可能变化的限制不因本轮而消失，不声称所有历史状态都已精确恢复。

本机二进制确认的是上述条件分支。公开 OPPO 固定提交用于解释符号/字段，发布版本与设备不完全相同，未认定全源树与设备构建一致。用户关于设备能力和现象的描述未被当作上述运行字段的取值。固件规则缺失、范围不足、band 掩码限制、AP 资格限制均仍是候选假说。

四组反汇编及源码获取记录均成功，无本轮已记录命令失败；旧权限拒绝路径未重试。没有运行时字段是当前证据边界，不是一次新的解锁实验失败。

### 下一步及停止条件

本轮已停在“静态条件明确、运行值未知”的边界。下一轮可先离线追踪 **band_capability +0xb654 与频率范围的赋值来源**，再查已有定向日志是否含所需值。若必须取得运行时证据，应比较同次事件的规则数量 → master enabled 计数 → current/secondary 计数 → usable/AP 模式计数，并记录查询 mask 和所选 power type。

新增设备读取前说明必要性与副作用；若需安装或部署探针、改文件/设置或重启，先提交版本、触发点、字段、时间/大小上限及撤除方案审查。上述后续操作尚未执行，本轮指令不作为新增设备修改授权。

## 第十一轮（2026-10-11）：band / 频率范围字段生命周期，离线完成

### 本轮最直观的成果

**找到创建 pdev 前的一条主机覆盖路径，及明确的 5895 MHz 条件赋值。** 四范围不只是固件 capability 原样下传：`hdd_objmgr_create_and_store_pdev` 先调用 `wlan_mlme_get_phy_max_freq_range`，通过 capability 表别名写第一条记录四范围/phy_id，然后才创建 pdev。本机 `.text` 锚点：`0x25365c → 0x253660/0x253688/0x25368c → 0x2536a8`。

helper 对 8 个 target MAC/PHY 槽取非零低值最小值、高值最大值。四项全零时回退 **2397 / 2494 / 4990 / 7125 MHz**；之后若六 GHz 支持判断为假，第四项直接赋 **5895 MHz**（`0x1aa98c–0x1aa9b0`）。因此字段名 `range_5g_high` **不意味着排除 6GHz**；7125 与 5895 属于不同分支。

支持判断已追至监管 psoc `+0x11644`，一条本机来源为 service-ready → `wmi_service_enabled(..., 0xbe)` → 已注册 rx_ops → `reg_set_6ghz_supported`。它属于固件能力声明，不是国家/规则监管事件的四范围直接输入。**当前返回值、实际执行分支及活跃 pdev 值仍未知；这不是解锁成功或真机根因确认。**

### 五字段新增结论

| 字段 | 来源与后续覆盖 | 消费/限制 |
|---|---|---|
| pdev `+0xb654` | 监管 psoc 默认7；INI/MLME raw0→7；创建复制 psoc；后续 dot11mode/target 合并经 setband 写 pdev；配置遍历回调还可覆盖 pdev | 本机 bit0/1/2 分别2G/5G/6G；不能套 Android 枚举；带bit2不代表最终可用 |
| `+0xb640/+0xb644` | service能力表 → 可按 supported_bands/wireless_modes 清零 → HDD 创建前汇总覆盖 → 按映射 phy_id 复制 → range refresh 再复制 | primary 以 MHz 和半个 min_bw 计算两区间边界；helper 全零回退2397/2494 |
| `+0xb648/+0xb64c` | 同上；high5另受六 GHz 支持布尔量控制 | 全零回退4990/7125；支持假时 high5=5895；superchannel另用中心频率检查 |

监管 psoc 的 reg_cap 表、target MAC/PHY slots、MLME 配置与 pdev 是不同对象。HDD 仅覆盖 reg_cap 第一条；pdev 可经 target 映射选择 phy0..2，不能假定总消费第一条。band 的 psoc默认/MLME/pdev值也不保证同步。

监管规则事件传播路径会从**当时的 capability 表**重新取范围，再重算 current；不能把事件触发刷新写成“四范围直接取自该国家规则事件”。secondary 在 ext 路径只继承 primary 的2G/5G部分，6G部分从选定 AP 功率表重建，再施加 band 限制；不能推断它继承 primary 的全部范围过滤。

### 搜索覆盖、证据与不足

- 检查五个 capability 可写别名 getter 的直接调用者，发现三条范围写入路径；另外两条在该调用中为范围只读。核对显式 setter、创建/配置回调、范围刷新及主要 bulk copy；master/AP/client/rule cache 的已核对复制不覆盖这五字段。
- 模块候选扫描覆盖17,403个有长度函数、1,392,404个指令出现位置，得到56条偏移候选/48函数；结合93,040条函数符号引用、4,126条局部branch及section-symbol回调引用复核。**这是有边界的候选/别名调查，未证明写入已穷尽。** 外部/间接调用、计算偏移及未解析复制仍有缺口。
- 复用归档230份设备文本（2,610,085字节），字段名及新增精确日志标签均0命中。不能由日志缺失推断没有执行。没有重新采集 dump。
- 事实层次：上述指令为本机ELF静态事实；源码结构名称来自固定OPPO commit参照；用户指定的偏移与离线边界不作为取值证据；“5895分支或band限制导致当前故障”仍为待验证假说。

交付保存在持久目录 `/home/btmy520/wifi7hotspot-evidence/20261011-round11/`：

- [完整字段来源表、生命周期、调用链与未闭合路径](/home/btmy520/wifi7hotspot-evidence/20261011-round11/REPORT.md)
- [二进制锚点及文件行号](/home/btmy520/wifi7hotspot-evidence/20261011-round11/ANCHORS.md)，机器索引 `analysis/anchors.json` / `analysis/lifecycle-xrefs-v2.json`
- `host/*disassembly.stdout` 与命令元数据；公开源码及相邻 provenance；旧模块哈希沿用第十轮，没有全量重复校验。
- [独立运行时核验方案，未执行](/home/btmy520/wifi7hotspot-evidence/20261011-round11/RUNTIME-PROPOSAL.md)

### 实际操作、失败和下一步

本轮仅主机离线反汇编、引用/偏移扫描、固定commit公开源码下载和旧日志检索；**设备命令0、探针0、修改设置/文件0、重启0**。未改产品代码或旧证据；日志仅追加本节。设备当前状态没有重新读取；本轮没有新增待回滚设备改动。

初版候选扫描120秒超时，保留失败记录，改进主机索引后成功另存v2；另有一次旧源码路径不存在，未据缺失作结论，改用本机指令核查。这些均不是设备实验失败。

下一步最小证据：同一启动/对象的 support布尔量、helper/HDD范围、pdev→phy映射与 capability/pdev四范围，三层band，以及必要时一个6GHz信道在不同表的状态。优先提出有界读取已有日志；若不足再单独审查具体探针实现与撤除方案，禁止擅自重启以捕获初始化。静态已经不能区分当前值和实际事件顺序，本轮在此停止，运行时读取/探针均待批准。

## 第十一轮后续（2026-10-11）：方案 A 单次执行结果与离线判断

> kernel buffer 查询退出 0，输出为空，未取得运行时字段证据。

### 已实际执行的操作

经用户单次明确批准，上一回合于北京时间2026-10-11 03:23:44开始，仅运行已提交的 `read_plan_a.py --approved-plan-a` 一次。固定设备 `359a1c59`，确认 UID2000(shell)，没有提权。

| 实际ADB调用 | 退出码 | stdout / stderr | 结果 |
|---|---|---|---|
| 经2秒toybox timeout读取id、boot_id、uptime | 0 | 332 / 0字节 | 身份与采集前启动元数据取得 |
| 经5秒toybox timeout查询 `logcat -b kernel -d -v threadtime -v monotonic -t 2000` | 0 | 0 / 0字节 | 未取得字段证据 |

完整主机启动命令、两条ADB准确命令与argv保存在[实际记录及离线判断](/home/btmy520/wifi7hotspot-evidence/plan-a-read-20261010T192344.407658Z/offline-followup-20261011/ASSESSMENT.md)及[原始result.json](/home/btmy520/wifi7hotspot-evidence/plan-a-read-20261010T192344.407658Z/result.json)。采集器退出10；匹配0条；主动读入合计332字节；子调用耗时合计约0.186429秒；无超时、截断或明确权限拒绝记录，未触及10秒/256KiB/200条限制。

无结果即停止，后置启动检查未执行。主机两个ADB子进程正常退出并回收，cleanup=not-needed，未发送TERM/KILL；**远端进程清理未独立核验，状态未知**，未追加设备进程检查。正常退出只表示此次查询完成，不能等同于已观测完整内核日志。原始stdout为空，不是主机正则漏掉非空正文。

本次没有证明“驱动没有相关日志”或“相关分支未执行”，没有得到活跃pdev五字段、support值、当前热点状态或信道表。此次未改设备配置、安装、部署探针、启用debug或重启；没有新增需回滚的配置修改，亦不声称历史未知状态已恢复。

### 更新候选原因及证据缺口

方案A没有区分以下候选；它们可能并存：

- helper曾因support为假收窄到5895 vs 未因此收窄、限制来自其他阶段：缺同次helper判断与输出；5895数值本身不足以证明分支。
- 活跃pdev范围不足 vs 范围足够而其他过滤排除：缺当前有对象身份的四范围及具体信道边界输入。
- 活跃非零band缺bit2 vs band层允许继续：缺消费时band；mask=0在已确认消费者中跳过此限制，不能误判。
- master/规则输入已disabled vs current或后续AP/usable筛选才排除：缺同一次计算的单信道前后状态。
- pdev消费第一条capability vs 映射到别条/后来刷新覆盖：缺映射、同点值和覆盖时序；不把primary、secondary、AP/client表混同。

**优先的最小观测需求**：活跃pdev在current消费时刻的band与四范围，附boot/时间、psoc/pdev实例、pdev_id/phy映射及表归属。它优先区分范围/band限制条件确实存在 vs 需要转向规则输入/其他筛选。判断一个具体信道时再配该表项频率、min_bw、输入state/flags；不是完整dump或部署方案。即使得到当前五字段，也不能据此还原历史helper分支。

**UID2000接口结论**：已有证据支持身份/启动元数据、历史模块文件内容及Framework状态的读取；没有已证实能返回上述驱动内部字段的可用接口。logcat查询可执行但本次空输出；内核getter符号不等于shell接口。历史firmware_ready等权限拒绝不外推为所有接口不存在，也不重试。

**建议等待补充条件**：需要维护方提供已有且构建匹配的定向导出接口/权限证据，或带对象时间身份的最小记录。若必须内核观测，尚缺受支持工具、明确权限/SELinux与内核条件、运行地址和对象存活保障；root本身不保证充分。方案B保持暂停，不把这些需求写成可部署探针。条件无法补齐时停止本路线，保留根因未决。

### 本次记录工作的边界

本回合仅主机读取既有执行记录/必要历史结论、生成离线判断并追加本节；**新增设备命令0、反汇编0**。未重试、换入口、启用debug或执行方案B；第十一轮静态报告和原始证据保留。旧日志前缀以追加前后快照验证不变。

## 阶段收束（2026-10-11）：研究暂停，诊断/UI独立待审查

**用户已明确暂停本路线。条件补齐并明确恢复前，不继续设备采集、探针部署或重复静态扫描。** 本次只做主机收束与交付整理，没有新增设备操作，也没有自动合并、推送、安装或部署。

### 结论与恢复条件

- 保留第十/十一轮本机静态事实及边界；活跃驱动字段仍未知。第五轮5220MHz/160MHz/802.11ax及6GHz空列表是历史Framework快照，不是当前值。
- 方案A仍准确记录为：“kernel buffer 查询退出 0，输出为空，未取得运行时字段证据。”不推断驱动没有日志或分支未执行；远端进程清理未独立确认、未知。
- 未决：support/target输入、范围/band、PHY映射与后续覆盖、规则/master输入、AP/secondary/usable筛选及上层查询各阶段仍可能构成限制，可能并存。
- **pdev band＋四范围仅是第一步，不能单独证明AP空信道原因。** 后续必须关联同一次查询的选表、power type、请求mask、对象/时间与相关单信道输入输出状态；不把primary与secondary/AP/client表混同，不套用不同接口的位定义。
- 恢复需已有定向接口的可用性/权限/构建证据或维护方有身份记录；若涉及内核观测，还缺工具、权限、运行符号与对象存活/同步保障。方案B保留为需求，不是可部署方案。技术条件补齐也不自动获得设备操作授权。
- 缺少观测接口不等于“设备不支持”或“所有解锁路径不存在”。条件未齐时保持暂停，不以重复扫描补运行值空白。

详见[阶段收束说明](/home/btmy520/wifi7hotspot/docs/tasks/CLOSEOUT-6GHZ-UNLOCK.md)。

### 独立诊断/UI交付

- 建议审查分支 `fix/on-demand-softap-status`，HEAD `57f37fb9b017a2e6dc40b225b5a28e510190ecf9`，工作树干净。链条为基线`844ca00`→离线诊断`2b63fa6`→第五轮状态/UI检查点`715fcea`→取消定时采样`57f37fb`。
- 原`fix/live-softap-diagnostics`仍HEAD=`2b63fa6`，24文件暂存内容与检查点一致；未提交、改索引或清理原工作区。master HEAD未移动，用户任务书/MLO内容未修改。
- 导出[29文件产品补丁](/home/btmy520/wifi7hotspot-evidence/20261011-stage-closeout/diagnostics-ui/product-only.patch)、原三提交patch、带基线前提的Git bundle及既有APK/核心/Binder副本；产品补丁排除旧研究日志，避免覆盖当前日志。原提交历史仍保留该旧日志，不可盲目应用。
- 既有验证：Rust104通过、Java77断言、Rust→Java6断言、最终fmt/clippy/ARM64/APK成功；第七轮构建/取消周期采样的字节码检查成功。**本轮未重跑测试或构建**，不能写成新门禁结果。
- 本次只核对bundle、基线独立索引中的patch可应用性、产物哈希和源码对应：26个文件与旧构建目录一致，3个说明文件从Git导出。没有向任何分支/工作树应用补丁。
- 兼容风险：schema1旧语义仍保留；新UI要求schema2而不自动部署；完整dump可改变诊断队列；退出/清理只覆盖本地子进程；其他ROM格式、真机UI与Shizuku行为未验收。显式控制按钮保留历史写路径，APK不是只能读取状态的工具。
- 候选APK为既有debug签名构建，未安装、未验证升级签名相容。手机排版/生命周期、多实例显示、旧核心实际报错、客户端/空口/吞吐仍未实机验证。

[独立交付审查说明](/home/btmy520/wifi7hotspot-evidence/20261011-stage-closeout/diagnostics-ui/README.md)包含分支、提交、测试位置、哈希、风险与未验证清单。接受UI补丁不自动恢复设备研究。

### 证据保存与本次检查

持久收束目录 `/home/btmy520/wifi7hotspot-evidence/20261011-stage-closeout/` 权限0700；[统一索引](/home/btmy520/wifi7hotspot-evidence/20261011-stage-closeout/EVIDENCE-INDEX.md)及JSON连接前九轮归档、第十/十一轮、方案A及后续记录。旧模块/证据清单与分析索引保留，未做不必要的全量重哈希；未上传。

初次打包核对将3份未放入旧构建目录的说明文档误列为必须存在，检查退出1；保留失败记录，随后改为明确区分26份构建目录留存文件和3份Git说明文档，检查通过。另有一次历史测试索引读取遇list型JSON，未当成失败门禁，限定读取已知命令记录后核对。均为主机整理问题，没有产品/设备实验失败或代码改动。

本轮仅新增阶段说明、追加本日志、导出审查包与保存索引/校验记录。旧日志前缀保留；研究状态为**暂停**，不继续自动运行下一轮。
