# Root 策略读取与控制入口核查（2026-10-24）

本轮推进 MLO/HBS 所需的驱动控制基础。新增独立 Rust Root 研究工具，真机读取当前 PSOC 配置缓存；没有交付 MLO/HBS 启用开关。App 保持 1.9.0/code12，产品 core 799480/800000 字节，余量 520；legacy 原版保留。

用户新增约定：每轮报告必须明确已完成、尚未实现、技术难点/阻断、下一轮具体目标；结束前复读开发/测试/交接日志。继续使用已授权 Root，MLO/HBS 控制只向真实 Root 权限开放。已有 UID 0 Shizuku 诊断不等于普通 UID 2000 获得控制权限。

## 完成与新证据

- 新增 `tools/research/phy120-mlo/policy-reader`。设备程序先核实际 euid==0 与加载模块 Build-ID，再建立私有 mount namespace，递归断开挂载传播，私有只读挂载 debugfs，只读固定 `qca_cld3_kiwi_v2/ini_config` 的两个白名单字段。
- 配套主机采集器使用新 UUID 的 `/data/adb/hu-policy-…` 私有目录，直接经 Root stdin 部署、核对 SHA，再运行与清理。没有把本轮 Root 可执行文件放入 shell 可替换目录。可信父链显式包括 Android system UID 1000，不能被描述为防御已被攻陷的系统。
- 输出分开表达当前配置缓存、未测的有效 policy、未测的固件位与不可用的激活功能。缺键不猜默认值，重复/非法/目标行截断不当有效数据；完整配置文本不导出。
- 真机当前配置缓存为 `gWlanMccToSccSwitchMode=3`、`enable_sbs=0`。当前 vendor kiwi_v2 INI 的 SCC 值也是 3，但没有 `enable_sbs` 项。磁盘缺键和编译默认值不能推翻已读到的缓存 0。当前缓存究竟从何处加载、经历何种覆盖，尚未闭合。
- 反汇编确认 debugfs 输出来自当前 PSOC 的 store，不是简单读磁盘 INI。打开该文件会调用驱动自身的配置日志函数；只保证本工具不导出或持久化原文，不承诺驱动完全无日志副作用。

## SCC/MCC 控制边界

已解码 113 个 vendor 命令、94 个 Android 私有命令、58 个配置 setter、20 个 getter。合法 SCC 配置范围 0..6，编译默认 0，PSOC 初始化时 1/2 会归一成 3；3..6 命中已审计的 force-SCC 判断。

现有 MCC quota 接口调整调度配额及另一个字段，不解除 SAP 强制同信道。已找到的 INI 解析边界属于 HDD context 创建。普通热点重启/PSOC 重新打开会复制缓存，不能证明重新读 INI。没有确认可由 App 调用、能验证有效值且对称恢复的实时 setter/重载操作。

本轮没有重跑原参数双 AP。上一轮有效 policy=3、第二 AP 从 5745 改到 5180 的追踪仍是**上一轮**证据；本轮读的是新鲜配置缓存，不能将两者混成同一时间的有效状态测量。

## SBS/HBS 与 AP MLO 控制边界

`enable_sbs` 编译默认 true，PSOC 将其复制到 policy 配置；初始化代码只有在配置允许时才从固件初始 word 复制 bit26，绝不是无条件写 1。当前配置 0 与上轮有效 bit26=0 相容，不能据此断言芯片不支持 HBS。

正规 WMI 双 MAC 请求链已确认。成功响应后，驱动把 pending word 提交为 current 缓存；该值是成功确认后的请求缓存，不是独立硬件状态回显。`fw_mode_config` 代码仅改 bit31/30，保留 SBS bit26，本轮设备也未找到已注册节点。

相邻 EHT/MLO vendor 参数主要写 STA/MLME 缓存；某些调用还有 EMLSR 等副作用，返回 0 也未可靠传播下游错误。不能把带 MLO 名称的参数包装成 AP MLO/HBS 开关。已完成的静态核查是有限入口/直接引用审计，不等于证明所有 OEM 间接路径不存在。

## Root-only 核查及仍需修复的部署问题

Rust 现有 MLO 预检/检查点/事务以实际 geteuid 门禁，Java Bridge 再核 myUid；普通 App 与 Shizuku UID 2000 无直接越过这些可信源码门禁的路径。正式 App 目前没有 MLO/HBS 激活入口。

另发现尚未修复的高优先级部署缺陷：现有 App 的 Root core/DEX 位于 `/data/local/tmp`，其父目录为 shell 所有、0771、无 sticky。root 所有的文件也可被父目录所有者替换；因此可信源码的 UID 门禁通过不代表执行资产不可替换。本轮没有执行替换利用，也没有扩大修改 App 运行路径；新采集器已采用独立 Root 私有部署。后续迁移需要同步 App 命令生成、core/bridge 路径及 Shizuku 隔离，不能只改一个路径字符串。

## 验证范围

最终设备/主机结果见随本轮交付的 `validation.json` 与脱敏 `checks/`。研究 Rust parser、mountinfo 和读取上限测试、严格 Clippy、fmt、ARM64 构建均执行；独立审查未发现 reader 阻断问题。原 App Root 门禁相关八组主机脚本通过 2554 个断言及 374 条独立 fixture；这些不等于前台 UI 或真实多链路验收。

最终研究 Rust 7 项、Python 采集器 13 项测试通过；正式 Rust 240 项回归及 fmt、Clippy -D warnings、ARM64 构建通过，产物哈希与 1.9.0 一致。新 reader 342976 字节，SHA-256 为 `78120c767ad5943c9e2c0e2ace185d0237e603ad02e31337473d3a3e52d5603c`。同一最终 reader 在真机 UID 2000 下返回 `root_required`、stdout 为空；Root 采集器实际部署/读取/校验/清理成功。

最终采集前后保存热点配置文件哈希、用户检查点哈希与元数据、模块身份、相关厂商属性/国家码/SELinux、部署 core/dex、接口和 trace 状态保持。全局 debugfs 前后均未挂载；无 AP/hostapd。用户旧检查点仍是原有 `configuration_match=false`，未恢复、覆盖或删除。该保持验证围绕最终 reader 运行，不能冒充驱动重载或崩溃恢复实测。

没有新增产品 API/协议/资源，未重建或重装 App。产品 core 体积、APK、bridge 与原版共存包保持原版本；没有操作电脑无线网卡、重载 WLAN 驱动、重启手机或改变射频策略。运行时的只读挂载隔离不等于已完成驱动重载/失败恢复验证。

## 尚未实现、技术难点与下一轮

| 未实现项 | 当前阻断与难度 | 下一步证据 |
|---|---|---|
| 可控解除强制同信道 | 高：缓存初始化、归一化、每个 SAP 的副本及重载边界均影响恢复 | 定位实际加载来源，建立重载/恢复契约，读回有效 policy；不只改 INI |
| SBS/HBS 高频物理并发 | 高：配置门禁、固件默认位、硬件模式及 vdev→MAC 分配相互独立 | 追查 live `enable_sbs=0` 来源，再确认初始固件位与硬件模式；双频/MCC 不算 HBS |
| AP MLO/客户端 MLO | 很高：同 netdev 第二链路复用 vdev 并返回 -114；两个独立 vdev 尚不能组成共同 MLD | 验证分别建链、共同 MLD、link ID、成对销毁及客户端协商 |
| App Root 可信执行目录 | 中：目前 Root 与 shell 运行资产共用可替换父目录 | 独立提交迁移 Root runtime，隔离 Shizuku，增加目录/身份/部署竞态回归 |
| 失败后的完整射频恢复 | 高：保存热点配置不覆盖驱动缓存、异步 pending/current 或硬件模式 | 为真实控制入口设计状态快照、超时处理、成功/失败恢复并实测 |
| 产品内增加后端代码 | 中：799480 字节，仅余 520，预算不能放宽 | 新产品功能前先减少体积；本轮研究 crate 不计作产品已集成 |

6 GHz 实际发射仍未实现；当前最近相关报告的 SAP 可用信道阻断未在本轮重新测试。不存在由 Root 权限自动获得射频能力的承诺。

下一轮优先完成 Root runtime 可信目录迁移，同时追查 `enable_sbs=0` 的加载/覆盖路径，并整理可验证的驱动重新初始化与恢复方案。在入口与恢复链没有闭合前，继续保留“未实现”，不新增看似成功的启用按钮。之后才进行新的异频对照，并分别验收物理并发与共同 MLD。
