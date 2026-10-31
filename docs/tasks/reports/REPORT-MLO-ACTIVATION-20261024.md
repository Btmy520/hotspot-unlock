# PHY120 原生 AP MLO 真机开启实验

2026-10-24；App 仍为 1.8.0/code10。本轮是 Root 原生后端研究，未增加 App 激活按钮、更新 APK 或制作 Magisk 模块。

## 实际结论

**单条 MLD 链路已运行，双链路发射及 HBS 尚未成功。** 成功、拒绝和未知均以各次独立证据判断，不能用 ADD/ENABLE 的 OK 或一个 AP 接口代替 MLO/HBS 验证。

| 实验 | 实际观察 | 结论 |
|---|---|---|
| 专属 AP netdev 生命周期 | 创建 AP 类型接口，记录 ifindex/phy，删除后不存在 | 创建/删除可行，不涉及发射 |
| init 启动原厂唯一 hostapd | global socket 出现，但 hostapd 向 Magisk 客户端回包被 SELinux 拒绝 | 未发送 ADD/ENABLE；精确核验后终止该实例并删除专属接口 |
| Root 直接启动同一原厂 hostapd，36/80 | 运行 UID1010、Magisk 域；独立 global；PING、空 INTERFACES、ADD、ENABLE 通过；STATUS=ENABLED、mld_id17、link0；GET_INTERFACE 的 MLO_LINKS 含 link0=5180 MHz/80 MHz、center5210 | 有真实单链路 MLD 运行证据；无客户端协商和吞吐证据 |
| 36/80 + 149/80 | 同 MLD、不同 BSSID；内核同一次回包含 link0/1；link1 无频率/带宽，native B 为 HT_SCAN | 首次短时窗口及后续15次有界观察内均未完成第二链路启用；部分原生扫描路径超时可达30秒，不能称永久卡死 |
| 36/80 + 149/20 对照 | B 的 ADD OK，ENABLE FAIL；Beacon set failed: -114 (Operation already in progress) | 去掉 HT40 次信道后越过扫描阶段，但第二条信标设置被拒绝；不是80+20成功 |

最后一个对照的内核日志在同一 PID 的时间窗口内显示：5180/bw3 和5745/bw1 两次 START AP 都落到 `vdevid-2`。这提供了厂商 SAP/vdev 映射的调查方向，不能单凭这一行确定根因或宣布硬件不支持。

## 输入及范围

- PHY120，Android16，实际 Root UID0；国家码 CN，SELinux Enforcing。没有修改国家码、SELinux策略或enforcing状态，没有改系统热点保存配置、用户检查点、电脑网络、系统UI或模块。
- 原厂 hostapd SHA256：`0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b`。
- init rc SHA256：`54d71f9a889d501882cbff77e40d44dcda4c1aae70aa9c1e3a55f024a3b50323`。
- 实际 `/system/bin/iw` SHA256：`634b37c294bdd5b562c5487926fc74d343888c07abeff61c526ace815215282c`。它不同于归档 `/odm/bin/iw`，不得把后者的静态解析上限套用到当前系统工具。
- 36/80和149/80的组成信道均在本次既有SAP预检列表中；未触碰6GHz。
- 实验使用全新随机凭据、独立目录及专属netdev；用户SSID/口令、地址及原始debug日志不进入交付。原始临时配置已从手机删除。

## 生命周期与证据边界

正式 App 的保存闲置开关事务不承担活动热点恢复。本轮从无系统AP、无hostapd、无AP netdev基线开始，使用本轮精确PID/starttime/exe、socket inode、ifindex/phy身份。每次写入前核验系统无AP、无其他AP/控制记录；Framework无CAS，仍存在竞争窗口。

首次init控制通道失败后自动脚本拒绝认领，留下无频率的专属空接口及无配置daemon。人工监督下核对精确进程、无ADD记录、系统无AP、唯一实验接口及内核无频率后，以SIGTERM终止该PID，再删除该ifindex。没有使用killall、全局REMOVE循环或第二个并存daemon。

可行路径由Root前台启动同一原厂binary，实际核实Magisk域、UID1010以及独立session socket；它仍注册唯一IHostapd/default，不具备系统范围隔离。正常收尾对仍符合所有权条件的daemon发SIGTERM，确认退出后删除专属netdev并独立读回。

最终核验：无hostapd、无AP接口、无默认global socket、init服务stopped；13个本轮临时目录及3个临时probe二进制已删除。保存配置与用户检查点的逐字节比较在有效guard轮次通过；最终独立checkpoint check再次报告configuration_match=true、284字节。手机热点回到实验前关闭状态，未自动打开App前台。

## 本轮新增研究代码

位置为 `tools/research/phy120-mlo/`，与App/core构建隔离：

- `kernel-probe/`：UID0限定的GETFAMILY/GET_INTERFACE读取器，解析MLO_LINKS=312、MLO_LINK_ID=313及逐link信道；核验来源、序号、命令、ifindex/phy与属性边界。只输出地址存在性，不输出地址值。
- `first_link.sh.in`、`dual_link.sh.in`及两个prepare脚本：供人工监督的固定几何原生试验原型。第二link在首条native及kernel证据出现后才请求。双链路配置分离控制目录，共享MLD意图。没有逐link恢复承诺。
- `NativeSessionGuard.java`：完整配置与既有checkpoint仅驻留内存，前后比较；超时、有损输出或脚本失败均保留失败，不能丢掉最终配置比较。
- `run_first_link.py`：上传前固定路径/UUID校验、哈希及私密权限；新版每次使用独立且不可复用的`checks/runs/UUID`，每项采集标记present/absent/error，防止历史文件混入。
- `verify_results.py`及测试：命令接受、native状态、内核逐link信道、收尾和配置保持分别评估；HBS及客户端MLO保持not_verified。

这些是研究原型，不能直接宣传为产品激活后端。异常退出后不自动重试、终止未知daemon或覆盖系统配置。Root权限并不补齐厂商实现。

## 验证与采集缺陷记录

- 独立kernel reader：13项Rust测试、fmt、Clippy `-D warnings`、ARM64 release通过；实机GET_INTERFACE成功。354056字节，不进入799984字节的产品core。
- 结果评估器：15项测试及2项实际kernel fixture回归通过，覆盖HT_SCAN、第二链路消失、错误ifindex、缺失回包、错误频宽及历史证据混入。
- 新runner：10项主机模拟测试通过，覆盖路径/参数、serial argv、私密文件、独立run、guard失败、旧ifindex拒收、缺失证据不回退、最终基线及JSON脱敏。与结果评估器和fixture合计27项Python测试；不包含13项Rust测试或Java编译，也不构成新版真机回归。
- Java guard：javac/D8构建；有效双链路轮次报告output_valid=true及配置/checkpoint不变。首次单链路试验出现非JSON shell诊断，output_valid=false、guard退出非0；独立native/kernel运行证据仍成立。后续脚本将stderr私密隔离，未据此把失败guard写成通过。
- 最初baseline门禁不兼容pretty JSON空格，在任何无线写入前停止；修正格式兼容和命令退出码后继续。
- 旧采集器使用平目录且缺失项未清理，使20MHz失败轮次目录残留了上一轮ifindex40的B状态及回包。实际20MHz轮次为ifindex41，B启用失败后没有有效后续快照。已从各自手机stage重新白名单采集到`verified-runs/UUID`，评估器不从旧目录补数据。历史污染保留为限制，新runner改为独立不可复用目录。
- 新runner和本轮旧archive/verified-runs评估器的数据格式尚未接通；新版只提供独立typed采集结果，不宣称自动MLO验收。
- 最后可读性重构的runner/guard通过本机检查，未再次做真机激活回归；不能把前版实验结果冒充重构版端到端验收。
- 本轮未变更产品源码或APK，不重复引用旧App回归作为新增功能验证；core预算仍为800000字节、仅余16字节。

结果摘要见 `evidence/mlo-activation-20261024/assessment.json`。完整脱敏逐轮证据、静态审计及源代码快照随本轮交付包提供。

## 静态定位及下一轮

按 reverse-engineer-anything 工作流读取原厂匹配ELF，当前无REA连接，使用既有Capstone/readelf，不标为REA Evidence。

1. 原厂set_ap明确携带属性313，并按当前link ID选择链接自己的beacon_set，分别发送START_AP或SET_BEACON。静态不支持“遗漏link ID”假设；实际序列化请求仍需运行核对。
2. 共享driver把首hapd作为扫描事件上下文，而第二链路把scan callback放在自己的iface，构成具体分派疑点。需关联实际SCAN_RESULTS和超时时序，不能凭15秒观察定为最终根因。
3. `-114`来自发送请求后的错误返回，目前未区分cfg80211、厂商驱动和固件。下一轮优先关联第二条START_AP的实际link ID、ACK扩展错误及对应内核SAP/vdev映射，定位同vdev重复启动如何发生；先做读路径/有界采样，按证据决定修复位置。
4. 只有两条链路均有正确native和内核运行证据，才进入客户端MLO关联与逐link流量/HBS硬件模式验证。App控制入口应在生命周期、错误恢复和体积预算解决后接入，不能提前显示“开启成功”。
