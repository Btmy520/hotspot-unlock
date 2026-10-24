# SBS 有效策略、初始化输入与能力判断 · 2026-10-24

分支 `dev`；PHY120，Android 16 / API 36，已核实当前固定 QCA 构建，实际执行 UID 0。产品仍为 hotspot unlock 1.9.0/code12，core 799480/800000 字节。本轮仅新增独立研究工具，不改产品，不安装 APK。

## 本轮结果

**SBS 的有效驱动策略、能力查询时的 current bit26，以及综合能力返回值已在同一轮完成 0→1→0。** 本轮证据到驱动层 L3 的策略/能力观测，尚未达到实际双链路射频 L3，更没有客户端 L4。不能写成 MLO/HBS 已启用。

| attempt-2 阶段 | cfg SBS | policy SBS | 能力查询处 current word | bit26 | capability 返回 |
| --- | ---: | ---: | ---: | ---: | --- |
| 原配置重载 | 0 | 0 | 2684354560 | 0 | 0，3 次 |
| 候选重载 | 1 | 1 | 2751463424 | 1 | 1，3 次 |
| 恢复重载 | 0 | 0 | 2684354560 | 0 | 0，3 次 |

SCC 三阶段始终为 3；候选仅修改已有的 `enable_sbs=0` 中一个 ASCII 字节。仅挂载、尚未重载时 cfg store 仍是 0。

每阶段 `init_before` 都有 3 次：一次早期初始化输入为 0，后两次为 3154116608（bit26=1）。SBS=0 时这些输入未使 current bit26 置位，`init_after` 不命中属于预期；SBS=1 时 `init_after` 命中 3 次，后两次 current=2751463424。候选阶段全事件的 current bit26 集合是 `[0,1]`，不能忽略早期 0。上表单独列能力查询处的稳定样本。

current 是驱动缓存，initial 是固件初始化路径输入，均不是独立硬件读回。固定构建静态路径显示 capability=1 需要 current bit26、WMI service 85 与硬件模式表 SBS 条件通过；本轮没有分别采集后两者，也不将跨线程 snapshot/return 强行配成同一次调用。三阶段一致的数值只能支持所述能力判断结论。

## 方法与固定身份

- 模块 SHA-256：`e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`。
- 加载 Build ID：`1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`，由已有 Root reader 核验。
- 原 INI SHA-256：`015879dc234594e7c2ea2cb8ec7fa58e2f1cdd909dc8c2b651414fd10e67e4d7`。
- 候选 SHA-256：`979f7c7abd766510e50ff042b73905d8337865a573c745ecf58e5f7f7d63753f`。
- 四个固定只读探针：初始化前、bit26 复制后、能力查询的缓存快照、能力返回。字段与指令依据见 `tools/research/phy120-mlo/sbs-effective/FIELD-AUDIT.md`。
- 模块不存在时注册带模块名的 pending 探针，然后无参数 `insmod` 原模块；本机已验证能捕获早期初始化。每次卸载前移除本轮探针，无强制卸载、内核改值或返回值篡改。
- 独立 128 KiB trace 实例，三个阶段的 CPU stats、完整条数和 probe missed 检查均通过，不改全局 tracing。
- 静态依据是已有普通 ELF/Capstone 分析与指令字节核对，不是 REA Evidence。

## 两次执行与失败保留

**attempt-1：失败，远端退出 1。** 原配置与候选 trace 质量通过，已看到能力 0→1，但 candidate 阶段等待 Wi-Fi enabled 失败，没有该阶段 reader JSON；紧急恢复未带探针，因此 restored trace 缺失；恢复重载自身也曾等待 enabled 失败（`restored wait_enabled_failed`），随后 cleanup 的最终 enable、等待及 cfg 校验通过。最终 cfg SBS=0、cleanup=restored、stage_removed=true。缺失结果为未知，不能因恢复成功就把试验标成功。

修复重载后的等待行为：每次 enable 后等待，再隔 1 秒取样确认；只有明确 disabled 且模块 live 时允许额外一次 enable。Binder 失败、未知状态、旧状态文件、零次轮询均不得触发重试。查询失败与完整轮询超时使用不同返回码，并保留每阶段失败状态文件。此改动应对观察到的状态，不宣称异步竞争的根因已查明。

**attempt-2：成功，远端退出 0。** baseline 使用一次有限 enable 重试；candidate/restored 均无需重试。三阶段采集质量通过，cfg、policy、capability 的恢复证据齐全，measurement_succeeded=true、cleanup=restored、stage_removed=true。没有为整理文档再次重载手机。

## 恢复与实际影响

- 最终原 INI 哈希正确，SBS=0/SCC=3，原模块 live、原参数核对通过。最终 INI owner/group/mode/size 为 1000:1010:666:14048，SELinux label 为 mnt_vendor_file。没有原地改写 INI。
- Wi-Fi enabled/not connected；无 AP、无 hostapd；自有 bind、探针、trace 实例和 stage 已清理；全局 tracing 仍为 0，原 trace 实例列表保持。
- 保存热点配置、用户 checkpoint 内容/元数据、厂商属性、CN、SELinux Enforcing、core/dex 与本轮前基线一致。原 checkpoint 在试验前已 configuration_match=false，本轮未覆盖或恢复旧快照。
- **完整 preservation 脚本退出 1**：interfaces_equal=false。wiphy 5→11；wlan0/p2p0/wifi-aware0 的 ifindex 分别 90/91/92→108/109/110，驱动重建后的 MAC 字段也与基线不同（原值不公开）。本轮前后接口类型均为 managed/P2P-device/NAN，不人为改回编号。原始比对失败保留，不能写“所有状态完全一致”。
- 未重启手机、未修改国家码/SELinux、未处理电脑扫描问题、未新增系统 UI 或 Magisk 模块。

## 代码与验证

1. `sbs-switch/reload.sh`、`toggle.sh`：修复 POSIX `set -e` 不会停止顶层否定和 AND 左项失败的门禁；AP、hostapd、symlink、模块、namespace 和 trace 所有权条件明确失败退出。4 项新增门禁测试连同原测试共 30 项通过。
2. `sbs-effective/effective.sh`：三阶段固定重载、只读探针、有限启用重试，以及不依赖观测成功的恢复。
3. `sbs-effective/run_effective.py`：复用私有部署、单字节候选和精确清理；公开结果区分远端退出、恢复、stage 删除和证据完整性。
4. `sbs-effective/observe.py`：只导出白名单数值，验证采集质量，缺失为 null、未命中为空集合，不将两者当作 false。
5. 新目录测试共 26 项：解析 12、启用重试 11、恢复控制流 3。两套共 56 项在普通及 Python `-O` 模式均通过；三个 shell 文件语法检查通过。产品 Rust/Java 未变，本轮没有重跑产品构建或安装。

最终整理仅移除一行 shell 尾随空格并补充文档，实机执行逻辑与提交一致。原始 trace、INI、MAC、设备序列号和 checkpoint 不进入 Git 或交付包。

## 尚未实现、难点与下一轮

| 未实现项 | 当前难点与证据缺口 | 后续顺序 |
| --- | --- | --- |
| 异频双 AP 保留请求信道 | 当前 SCC=3，既有 SAP 证据显示第二频率会被改写；尚未实测 SCC 单变量 setter/重载及恢复 | 下一轮先验证 SCC 3→0→3，SBS 保持 0；确认有效策略读入与恢复，再安排异频对照 |
| 两条 AP link 同属一个 MLD | 现有同 netdev 的第二 link 路径失败；两个 vdev 的共同 MLD 归属和生命周期尚无完整证据 | SCC 变量明确后按独立双 AP、共同 MLD 逐级验证 |
| HBS 射频并发与客户端 MLO | capability=1 不证明两条射频正在同时工作；缺链路频率、MLD、客户端协商和流量证据 | 仅在前述门槛通过后验证，不直接发布开关 |
| App 集成 | 稳定重载/故障恢复、Root 资产私有部署迁移仍未完成；core 体积剩余 520 字节 | 研究通过后再设计产品接入，本轮不增加 core 体积 |

下一轮验收：先以同一临时 bind+重载方式，仅将 `gWlanMccToSccSwitchMode=3` 改为 0，读取 cfg 和有效 SCC 策略，然后恢复为 3，SBS 始终为 0。先确认 0 的准确语义与固定字段，避免 1/2 初始化归一成 3；若加载或恢复失败，保留现场证据并先恢复，不同时修改 SBS 或频率。是否安排实际双 AP 对照由这个最小结果决定。

## 证据与交接

脱敏证据位于同目录 `evidence-sbs-effective-20261024/`：attempt-1/2、preservation、接口摘要、最终状态、指令检查和主机验证。原始材料留在本轮工作区 private，不公开。已有文档重排、两份新增方案和其他暂存修改保留；本轮仅提交明确列出的研究代码与新报告。

收尾需复读本轮 ROUND-LOG、测试、上述恢复结果、交接约束与 Git 状态。用户交付另含代码摘录、按目的分拆的 dev 提交和完整 patch。
