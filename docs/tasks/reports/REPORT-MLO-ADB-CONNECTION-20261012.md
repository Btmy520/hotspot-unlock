# MLO 连接问题：ADB 实机诊断与修正记录

日期：2026-10-12。设备：PHY120，USB serial 359a1c59。实际系统为 Android 16，构建 `U.46095f9-20df54a-21294a2`；shell UID 2000，bootloader locked=1。全程没有 root、解锁或刷写。

## 结论

**真正的手机热点 AP MLO → Linux 多链路连接仍未实现。** 本轮修复的是当前程序将双频请求、单 AP 回退、802.11be 配置意图与实际 MLO 成功混为一谈的问题。不能将该修正版称为“已解锁 MLO”。

当前标准 Framework 路径没有报告 bridged AP 或 SoftAP MLO 支持。已检索的同构建研究文档也没有提供经验证的、UID 2000 可调用的 OEM AP MLD 创建路径。仅修改 overlay 或客户端扫描配置不能补齐这些能力；这不等同于证明芯片硬件永远不支持，也不意味着 root 一定能解决。

## 当前证据与对交接文档的校正

- `cmd wifi get-softap-supported-features` 仅返回 `wifi_softap_acs_supported`、`wifi_softap_wpa3_sae_supported`。
- `get-wifi-supported-features` 未报告 SOFTAP_MLO、MULTIPLE_MLD_ON_SAP、BRIDGED_AP。DBS 不等于 AP MLO。
- 本次 `dumpsys wifi` 的 HAL 并发能力表没有 AP_BRIDGED；当前 AP 为唯一的 `wlan2`。
- 初始及最终工作状态：5220 MHz，信道 44，160 MHz，WPA3-SAE，0 个已连接客户端。
- `SoftApInfo.wifiStandard=6` 是 Android 的 802.11ax 常量；802.11be 常量是 **8**。这是 Framework 报告，不是本轮空口抓包或客户端协商证明。旧代码直接读配置的 `Ieee80211beEnabled=true`，从而显示 Wi-Fi 7 和 2882 Mbps，属于证据层次混淆。
- 新状态的 2402 Mbps 仍然只是按系统报告协议、160 MHz、假设 2x2 得到的理论估算，不是握手实测或吞吐。未测得当前 5 GHz 链路速率。
- 本轮没有采到该热点的有效 MLE/MLD 空口帧，因此不写成“抓包已经证明没有 MLE”；也没有建立客户端多链路关联、每链路计数或 iperf 基准。
- 实际固件是 Android 16。交接中“Android 14 / ColorOS 16”与当前 `getprop` 不一致。

## Linux 连接实验

电脑为 WCN785x / ath12k_wifi7_pci，接口 wlp4s0。原 Wi-Fi 未连接，USB 共享网络在用。

1. 普通及按 SSID 定向扫描只列出周边 2.4 GHz 网络，没有发现目标 5 GHz 热点。
2. 从已有 SAE 连接复制诊断配置，限制当前 BSSID、信道 44、PMF required；NetworkManager 日志证实下发 `freq_list=5220`。35 秒内失败，报网络不可见，没有进入认证。历史交接中的定向探测建议此次未奏效。
3. 手机完整 SoftApConfiguration 通过 Parcelable 私有备份并作往返校验，同时保留主机副本。短暂请求 5 GHz、80 MHz、低频 ACS；实际 AP 工作在 **5805 MHz / 信道 161 / 80 MHz**，没有遵循该低频候选，因此不能将它报告为“低频 80 MHz 测试”。电脑仍未发现目标热点，25 秒连接等待超时。
4. 下一项固定信道 36 试验进程被系统终止（exit 137），没有获得有效试验完成证据，不能计作该信道测试成功或失败。未继续执行 2.4 GHz 对照。
5. 独立恢复入口恢复原始 Parcelable；单独恢复配置最初只恢复到 80 MHz，随后重发项目已有 ColorOS routine 101，再恢复原配置，最终回到初始的信道 44 / 160 MHz。结束前再次逐字节核对当前存储配置与备份相同。
6. 临时 NetworkManager 连接已删除；手机诊断 DEX、查询脚本和远端临时配置备份已删除。USB 共享网络保持连接。

不能据此认定“CN 导致默认只扫 2.4 GHz”：当前 regulatory/phy 报告中 36–48 可用且不标 DFS，52–64 标 DFS；一次 160 MHz 连接的主信道并不都处于 DFS。需要进一步的驱动扫描事件、可工作的独立 5 GHz AP 对照或另一客户端，才能定位 5 GHz 发现失败到主机驱动/固件还是手机广播。当前普通 5 GHz 连接故障也仍未解决。

## 本轮代码修复

- 在任何厂商写配置、overlay 修改和停止旧热点之前，检查 MLO/bridged 能力。当前 ROM 的 MLO 请求明确失败并保留原热点，不再静默回退后报成功；空响应、权限失败和未识别响应同样阻止修改。
- 移除 dual/MLO 路径通过覆盖 max-MLD 等四项资源来伪装能力的操作。此前会话已留下的系统 overlay 没有擅自重置。
- 状态读取改为单次流式 dumpsys，并保留错误退出码，过滤历史 manager。分别暴露 `wifi7_requested` 与 `reported_standard`；多个 AP 实例不会被压成一个虚假的单频速率。
- UI 标明“系统报告协议”和“理论估算”，不再把未知协议默认为 Wi-Fi 5。实例数也不作为 MLO 成功证据。
- Java bridge 检查 `setSoftApConfiguration` 的 boolean 返回。启动日志改为“请求已提交”，不再将无异常返回视为 DHCP/NAT/外网/MLO 已验证。
- `--band mlo`、`--band dual`、`--dual` 保留入口，但遵循上述检查。

保留了项目原有未提交改动；没有提交或合并 Git 分支。此次不是完整异步启动/事务回滚重构，后续在真正支持 MLO 的 ROM 上仍需 AP MLD、客户端关联和每链路数据验收。

## 验证与部署

- 67 个 Rust 单元测试、8 个文档测试通过。
- Clippy `--all-targets -- -D warnings` 通过。
- ARM64 ELF、Binder DEX、APK 构建成功；Java 构建保留既有 annotation、Java 8 bootstrap 及 deprecated 警告。
- 真机 MLO 请求退出码为 1，明确提示当前系统未报告支持。前后 AP 接口、BSSID、频率和启动时间不变。
- 新版 `status --json` 真机返回 running=true、ap_instance_count=1、reported_standard=6、wifi7_requested=true、wifi7=false、bandwidth_mhz=160、phy_rate_is_estimate=true。
- 修正版 APK 已 `adb install -r` 成功，并同步安装 `/data/local/tmp/wifi7core`、`binderbridge.dex`；两份资产的手机/主机 SHA256 一致。

## 后续能改变结论的条件

真正 MLO 需要能创建 AP MLD 的系统/HAL/hostapd 路径，以及客户端多链路关联证据。可继续的材料是厂商提供的支持 AP MLO 的固件/功能，或同构建、可合法取得的 OEM Wi-Fi HAL/hostapd 实现，用于证明具体入口和权限。当前没有可靠的“ADB 一条命令强开 MLO”方案，不能以资源值或理论带宽相加代替实测。

原始证据及变更前备份保存在本任务 `work/`，包含完整设备日志与私有配置备份；对外报告不包含密码。`mlo-fix.patch` 仅包含本轮文本增量，基于用户现有脏工作树，不包含此前会话改动或编译二进制。
