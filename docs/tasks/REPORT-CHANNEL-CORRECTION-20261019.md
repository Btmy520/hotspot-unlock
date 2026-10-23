# 指定信道修正与信道列表实测（第二轮，2026-10-19）

## 结果与未完成项

已部署新 APK，Root 下完成 5 GHz 指定宽信道修正；设备能力查询与信道列表同时支持
ADB/Shizuku UID 2000、KSU Root UID 0。**当前 PHY120 的 ADB 指定宽信道仍未修复，
双通道可靠指定主信道的目标尚未全部完成。** ADB 自动模式可用；固件忽略指定值时明确失败。

Root 真机完整 apply 实测：36、40、48 均能保持 160 MHz；149、161 均能保持 80 MHz；
165 可保持 20 MHz。另在新 App 内连接 Root / UID 0，选择 40 / 160 MHz 并点击应用，
最终控制台显示 `Verified radio: 5g / primary 40 / 160 MHz` 和退出码 0，验证通过了包含
约一分钟 DFS 等待的 App 调用链。没有恢复理论握手卡片；客户端实时 PHY 采集保持原实现。

## 问题原因与实现

1. Android 当前配置已经保存单候选 ACS，但 PHY120 实际 hostapd 配置仍为
   `channel=0`、`freqlist=5170-5250,5735-5815`。厂商 `oplus.softap.band` 路径覆盖了
   调用方范围；AOSP 单元素候选和资源覆盖都不能可靠锁定主信道。
2. 直接 `setChannel` 会失去请求的宽度，前轮已观察到 40 / 20 MHz。本轮 Root 先让 ACS
   启动指定宽度，再使用 hostapd `CHAN_SWITCH` 同时指定主频、中心频率、次信道方向和 HE/EHT。
   例如主信道 40 / 160 MHz 对应 5200 MHz、中心 5250 MHz、次信道偏移 -1。
3. 驱动日志证实：框架报告射频信息后，驱动仍在做约 60 秒 DFS CAC；此时切换返回
   `SAP is not in SAP_STARTED state`。修正在 90 秒预算内每 3 秒重试，只有实际状态变化后
   才结束，随后要求两次连续样本同时满足频段、主信道和带宽。三个 160 MHz CLI 用例
   包含启动、核对及 3 秒观察，总耗时约 76 秒。
4. Rust 执行器使用未绑定的 Unix 数据报向当前接口的 hostapd 控制套接字发送命令，
   不创建临时客户端套接字、不等待受限制的回复。保持 SELinux Enforcing，没有添加策略规则
   或系统模块。成功发送本身不算成功，必须通过实际射频核对。
5. App 的 apply 命令期限改为 210 秒，覆盖厂商修正与最终核对预算；其他命令保持 30 秒。
   厂商实现放在 `vendor/oplus_channel.rs`，编排层通过 `VendorAdapter::settle_radio` 调用。

此修正是应用时的设置，不是持续锁频守护。后续雷达、国家/驱动策略、系统重启仍可能改变信道。
射频核对不证明客户端握手速率或互联网吞吐，也不证明 DFS 后一直保持原信道。

## 信道列表

核心 `domain` 表补充 UNII-2C；标准 160 MHz 候选覆盖完整块 36～64、100～128，
40/80 MHz 排除孤立的 165。静态表与设备允许范围求交，不将 STA 扫描信道当作热点许可。

Binder `getUsableChannels(scannerBand, SAP, filter=0, ...)` 携带实际进程 UID 的 attribution，
修复原系统 shell 查询的调用身份问题。CLI `channels --device --json`、UI 下拉框与 apply
校验共用此查询。UI 异步更新带配置键、权限会话和请求代数校验；相同结果不重建下拉框。
apply 再次读取能力，未知/空结果或不支持的明确主信道在修改热点前拒绝。

当前 PHY120 / CN，两种 UID 返回相同结果：

| 带宽 | 可选主信道（另有自动） |
|---|---|
| 20 MHz | 36、40、44、48、149、153、157、161、165 |
| 40 / 80 MHz | 36、40、44、48、149、153、157、161 |
| 160 MHz | 36、40、44、48 |

当前 SAP 查询不允许 52～64，故 UI 没有强行加入这些 DFS 主信道；在设备允许时会出现。
主信道 36～48 的 160 MHz 块仍跨越 DFS 范围。5.8 GHz 的 149～161 可用于 80 MHz，
当前设备和本项目信道表不提供 5.8 GHz 的完整 160 MHz 块。

## 真机矩阵

设备 PHY120，Android 16，国家 CN，SELinux Enforcing。每个请求使用完整 core apply；
成功时通过两次连续样本，并在返回后再读取一次状态。拒绝用例的实测值是原/回退热点，
不是该请求成功。未测的主信道不能由表中用例推定已验证。

| 通道 | 请求主信道 / 带宽 | 后续实测 | 退出码 | 结果 |
|---|---|---|---|---|
| root | 36 / 160 MHz | 36 / 160 MHz | 0 | 匹配并通过 |
| root | 40 / 160 MHz | 40 / 160 MHz | 0 | 匹配并通过 |
| root | 48 / 160 MHz | 48 / 160 MHz | 0 | 匹配并通过 |
| root | 149 / 80 MHz | 149 / 80 MHz | 0 | 匹配并通过 |
| root | 161 / 80 MHz | 161 / 80 MHz | 0 | 匹配并通过 |
| root | 165 / 20 MHz | 165 / 20 MHz | 0 | 匹配并通过 |
| adb | 40 / 160 MHz | 44 / 160 MHz | 1 | 拒绝；需要 Root 修正 |
| adb | 自动 / 160 MHz | 44 / 160 MHz | 0 | 匹配并通过 |
| adb | 52 / 160 MHz | 44 / 160 MHz | 1 | 提交前拒绝，保留原热点 |
| adb | 165 / 80 MHz | 44 / 160 MHz | 1 | 提交前拒绝，保留原热点 |

ADB 访问 hostapd 控制套接字受权限限制；厂商转发接口的几种尝试未产生可验证的修正结果，
因此未将它们作为有效实现发布。这里是当前实现与测试的边界，不是对所有厂商接口不存在的证明。

## 验证与恢复

- Rust：89 个单测、8 个 doctest 通过；Clippy `-D warnings` 通过。
- Java：22 个实时卡片断言、27 个权限/会话断言通过；APK 编译、对齐、签名校验通过。
- `git diff --check` 通过。全仓 fmt 仍有本轮前已有的 16 处差异；新增代码已格式化，未全仓改写。
- ARM64 静态核心 662,464 bytes，未新增依赖，低于 800 KB 预算。
- 已通过 USB ADB 安装新 APK；安装后 base.apk SHA256 与本地产物一致。
- 通过 Parcel 备份和恢复完整 SoftApConfiguration；恢复后重新序列化逐字节比较一致。
  测试前的配置为单候选 [48]、160 MHz，实际为 44 / 160 MHz；已恢复这一系统配置和运行状态。
- 国家仍为 CN，SELinux 仍为 Enforcing。恢复厂商频段属性与带宽属性；无新增系统策略或模块。

完整源码位于原项目；本轮未提交 Git，保留此前已有改动。临时证据在
`/tmp/wifi7hotspot-channel-round2/`，包含敏感配置的备份仅留在受限文件中，不随报告发布。

## 构建产物 SHA256

- ARM64 core: `3bc9c7fa0f36bcd199177c27239b884e9bc6a74aaebc4fbd14d706401622a00b`
- Binder bridge: `ae0ffc5ba9fe503ad2e8525de29f4bae26dbcd3b62e0547a09213fe6c2504429`
- APK: `c1a69ebc9670365d2f3bff464b346d433dd7ba4dd9a474ac56f3401fd1a92046`

## 证据边界

- 本轮 REA inventory Evidence：`ev_925f0282a636c7f5cecc587ce2f1bd5eca2c28defb0e7992257f0c0a0676acf0`，
  绑定手机 `service-wifi.jar` SHA256 `36aad8c86bfd62049eb38d6490718603f5be5f68a1afccc74f8953aa830a6d7f`。
  该记录仅证明静态制品身份，不证明执行。
- JADX/局部原生反汇编用于解释框架与厂商配置路径；运行结论来自实际 hostapd 白名单配置、
  驱动 CAC 日志、core 状态样本、完整 apply 退出码与 App 控制台，原始记录按用例保存在临时证据目录。
- 第一轮记录保留在 `REPORT-CHANNEL-SELECTION-20261019.md`，本报告记录其后新增的 Root 修正。
