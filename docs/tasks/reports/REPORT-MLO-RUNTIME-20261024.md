# hotspot unlock：MLO/HBS Root 运行时研究报告（2026-10-24）

状态：同一 netdev 的第二条 MLO 链路失败原因已经通过真机探针定位；独立双 AP 对照又确认两个 vendor vdev 可以启动，但第二个最终落在第一个的信道 36，未得到预期的双频运行。本报告不是 MLO/HBS 已开启的验收报告，也不表示相关能力已接入 App。

本轮目标是继续检查并实际尝试 MLO/HBS。工作使用了手机已有的 Root：检查记录为 UID 0、Magisk 域，SELinux 保持 Enforcing。实验通过现有厂商 hostapd 和可移除的内核观测探针开展；没有替换驱动文件，没有实施改变驱动行为的补丁，没有跳过防重复检查、清空 beacon 指针、篡改返回码或更改国家码/SELinux 策略。

## 1. 已经证实的运行事实

本次复现使用同一实验 netdev，第一条配置为 36 信道 / 80 MHz，第二条为 149 信道 / 20 MHz，期望 link ID 分别为 0、1。配置记录为 `evidence/trace20-metadata.json`；口令、SSID 和地址没有写入本报告。

`evidence/trace-first-events.json` 保存了以下九个已解析事件，无法解析的行数为 0：

| 次序 | 观测点 | 请求 link ID | QCA vdev | context 内 SAP link | 结果 |
| --- | --- | --- | --- | --- | --- |
| 1 | ADD_LINK | 0 | — | — | 回调到达 |
| 2 | START_AP 入口 | 0 | — | — | 回调到达 |
| 3 | START_AP 选择 context 后 | 0 | 2 | 0 | 选择第一条使用的对象 |
| 4 | START_AP 返回 | — | — | — | 0 |
| 5 | ADD_LINK | 1 | — | — | 回调到达 |
| 6 | START_AP 入口 | 1 | — | — | 请求携带 link 1 |
| 7 | START_AP 选择 context 后 | 1 | 2 | 0 | 再次选择同一个对象 |
| 8 | 已有 beacon 分支 | 1 | 2 | 0 | 该分支实际命中 |
| 9 | START_AP 返回 | — | — | — | -114，`EALREADY` |

由此可以直接确认：第二次请求没有丢失 link ID；它到达 QCA 后，仍然选中了第一条链路的 vendor vdev/context，随后被“该 context 已经有 beacon”的检查拒绝。此前 hostapd 显示的 `Beacon set failed: -114` 现在有了明确的驱动内命中证据。

这是这台手机、这一版驱动、这一条同 netdev 调用路径的运行结论。它不能外推为“芯片不支持 MLO”，也不能说明另一个正确实现的 vendor 多 vdev 路径一定不可行。

本次探针使用独立 trace instance。`evidence/trace-first.json` 记录五个探针已清理、instance 已完成收尾；全局 `tracing_on` 在前后均为 0。本轮最终独立复核也已完成，结果见第8节。

## 2. 静态分析如何解释这九个事件

输入是与真机摘要匹配的 QCA 模块和本轮取得的 cfg80211 模块。分析方法是普通 ELF、重定位、BTF 和 Capstone 检查；没有 REA 服务，因此不把这些产物称作“REA Evidence”。详细静态记录保存在本轮工作目录 `native-audit/` 与 `kernel-audit/`，交付包提供对应报告和输入清单；原厂二进制不随包分发。

- cfg80211 从属性 313 读取请求 link ID，写入 `cfg80211_ap_settings` 内的 `beacon.link_id`；本版本偏移是 settings `+0x20`，存储宽度是 u32。随后 settings 指针作为第三参数原样交给 driver 的 START_AP 回调。
- QCA 回调表确实绑定了被分析的实现。ADD_LINK 回调仅返回 0，没有在这个回调中创建第二个 vendor vdev。
- QCA START_AP 固定从 netdev `+0xd160` 取得默认 context，没有依据请求 link ID 改选对象。context `+8` 是 vdev ID，`+0x878` 是 beacon 指针。
- 第二次请求遇到该指针非空，进入返回 -114 的路径。beacon 分配发生在这个检查之后，尚未执行。

因此，删除 -114 防护不是修复。它既不会创建第二个 vdev，也不会补齐第二条链路的生命周期，反而可能使第二条配置覆盖仍在运行的第一条 AP 状态。本轮没有实施这种修改。

## 3. 明确撤回一次不完整的 ML flag 推论

早期只看到 NEW_INTERFACE 给 `hdd_open_adapter` 的初始 flags 为 `0x8`，曾据此推断“普通 SAP 没有设置 ML 标记”。这个推断不成立，已经撤回。

补读完整 SAP 分支后发现：当 opmode 为 SAP 且 flags 的 bit 9 未置位时，驱动内部会执行 `flags |= 4`；在 11be capability 允许时，再设置 adapter 的 ML 标记。只看调用入口的 `0x8` 会遗漏这一步。

正确结论是：当前驱动有真实的 SAP ML-adapter 初始化逻辑，普通 SAP 也可能具有 ML 标记；但标记存在不等于两条链路已经建立。单一 netdev 的已观察路径仍只创建/使用默认 vdev，对该 netdev 的第二次 START_AP 仍回到同一 context。hostapd 配置 `mld_ap=0` 也只能说明该份用户态配置不请求 MLO，不能推定 firmware 或 adapter 内部的 ML flags 等于 0。

驱动内部还存在按 MLD MAC 查找共同 MLD context、为同模式 vdev 分配成员位置的机制。`wlan_hdd_mlo_update` 从 beacon 的 Multi-Link IE 读取 link ID/count，并把已有 vdev 挂入 AP MLO 状态。但是，本轮尚未找到经过验证的 Root 用户入口，能够为不同 SAP vdev 提供共同 MLD 身份、不同 link 地址以及完整的创建/删除配对。

`wlan_mlo_mgr_mld_vdev_attach` 函数存在；对本模块的直接调用和非 unwind 重定位检索没有发现可连接到用户命令的调用点。这是有范围的检索结果，不等于证明外部或间接路径绝对不存在。标准 NEW_INTERFACE 的 `vif_params` 结构没有显式 MLD/link 创建参数；直接套用 STA 的 ML flags，或把两个接口设成相同 MAC，都还不是经过验证的 SAP MLO 实现。

## 4. ptrace 观察器已经验证到哪一步

`tools/research/phy120-mlo/netlink-trace/` 新增了只跟踪自身创建子进程的 Rust 观察器。手机端执行的是独立只读 self-test，不是对 hostapd 的 AP 激活跟踪；本报告不把 self-test 当作 MLO 开启证据。

`evidence/trace-selftest-result.json` 中退出码为 0，标准输出和错误输出为空。`trace-selftest-events.jsonl` 的六个事件确认：

- 自有测试子进程启动，受 10 秒期限约束。
- 降为有效 UID 1010 后，仍可观察到 Generic Netlink socket。
- `sendmsg` 请求 32 字节，实际返回 32 字节。
- 收到了 `nl80211` 家族解析结果，本次动态 family ID 为 59。
- 子进程退出码 0；观察器结束时 `detached_or_exited=true`，累计读取 2536 字节，`self_test=true`。

该测试仅发送 `CTRL_CMD_GETFAMILY("nl80211")`。参数中的 ifindex 1 是解析约束用的正整数，self-test 不查询或更改那个接口，也不创建 AP。

这验证了当前手机上受限 self-test 所需的 ptrace、子进程 UID 变化后 syscall 观察和家族发现。尚未验证 hostapd exec、多线程/clone、超时 detach 或真实 AP 激活跟踪。观察器不改寄存器和 Netlink 请求内容，但 syscall 停顿会影响时序，不能称为零影响观察。它也只覆盖已经观察到 socket 上的 `sendmsg/recvmsg`；其它发送方式、继承 socket 等覆盖范围仍有限。

## 5. 产物身份和版本限制

本报告编写时重新计算的本地产物 SHA-256 如下；前三项与设备采样中对应文件的摘要一致：

| 产物 | 字节数 | SHA-256 |
| --- | ---: | --- |
| `qca_cld3_kiwi_v2.ko` | 19226288 | `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185` |
| `cfg80211.ko` | 2069760 | `40a72e7f607b0394d6a74011a1ff40cb594a7f75dc3d8ebf00be7e3ee9650578` |
| 厂商 `hostapd` | 1436648 | `0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b` |
| ARM64 `hu-mlo-netlink-trace` | 404200 | `b522bf7b9195c21a10d9b4aae2dae8a6c06fccc610f7a5688e9e730a750283f3` |
| `trace-first-events.json` | 1335 | `3f8a1bfffb8c2b77baa69208c54d0bec6da8ee69be04fce792cab86f64ac4658` |
| `trace-selftest-events.jsonl` | 694 | `c92a85cb26713b02a1f3b7c2ad6ba8a24efd1744b90522fdd936a4a92740f1a5` |
| `trace-dual-ap-events.json` | 924 | `7673b9d67b18e3704472d7cac295eec23bae8797b7fbf3f083fabd83667d31d6` |
| 双 AP `failure-snapshots.json` | 6587 | `89bd02f0a1218d6ce0544e9f8cdc1ff5841ce6e126f4137e155ee79fb268c016` |
| 双 AP `guard.json` | 1804 | `91158823d4225fbbc8d4808b3bba4aa033716a756d7601eddbb671dc4d5ecb3b` |

原始批量摘要采样文件 `module-hash.json` 的整体 exit 字段是 1，不能单独把那个命令的状态称作整体成功。上表使用其中实际返回的目标文件摘要逐项比对本地文件；后续探针准备记录又分别绑定了模块 SHA 和已加载模块 Build ID：QCA 为 `1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`，cfg80211 为 `fb4de78ddde53a16537112990a943ad8add0ea9b`。

第一轮实际使用的关键探针位置为：

| 观测点 | 相对于 `wlan_hdd_cfg80211_start_ap` 的位置 | 本版本语义 |
| --- | --- | --- |
| 请求入口 | `+0` | 从第三参数 settings `+32` 读取请求 link ID |
| context 已选择 | `+0xe0` | 从 x20 的 `+8` / `+2143` 读取 vdev / 已存 SAP link |
| 已有 beacon 分支 | `+0x8cc` | 已经经过非空分支，即将设置返回码 -114 |
| 函数返回 | kretprobe | 读取 signed 32-bit 返回值 |

另在 `wlan_hdd_cfg80211_add_intf_link` 入口读取第三参数的 link ID。这里的 `sap_link` 是对象中已存的状态，不能与本次 `requested_link` 混称。

上述寄存器、字段偏移和指令偏移只适用于已核对的二进制。静态 `.text+...` 是 ELF section 相对位置，不是可复制到其它手机的运行地址。OTA、更换驱动、重新编译、结构布局变化后必须重新核对文件摘要、已加载 Build ID、函数指令和字段布局；不能仅凭函数名相同复用探针偏移。

## 6. 独立双 AP 对照：两个 vdev 启动，频率被归到同信道

会话为 `165cf2f4-df2a-4bf5-839c-0b07a262b889`。证据目录为 `evidence/dual-ap/165cf2f4-df2a-4bf5-839c-0b07a262b889/`，对应探针为 `evidence/trace-dual-ap-events.json`。

实验经过无系统 AP/无 hostapd 基线检查，创建两个独立 netdev，由同一个受控 hostapd（PID 29178）管理。A 请求 36/20 MHz，B 请求 149/20 MHz；两份私密配置设置 `mld_ap=0`、`ieee80211be=0`，不使用 `mld_id`。

| 项目 | AP A | AP B |
| --- | --- | --- |
| ifindex / wiphy | 43 / 0 | 44 / 0 |
| QCA START_AP 选择的 vdev | 2 | 3 |
| QCA START_AP 返回码 | 0 | 0 |
| 配置请求 | 5180 MHz，信道 36，20 MHz | 5745 MHz，信道 149，20 MHz |
| initial 快照 native 状态 | ENABLED，5180 MHz | ENABLED，5180 MHz |
| initial 快照 kernel 频道 | 5180 MHz，20 MHz | 5180 MHz，20 MHz |
| failure 快照 native 状态 | ENABLED，5180 MHz | ENABLED，5180 MHz |
| failure 快照 kernel 频道 | 5180 MHz，20 MHz | 5180 MHz，20 MHz |

两个接口都没有 MLO_LINKS 属性，且本次观察中没有共同 MLD 的证明。这次使用了不同 vendor vdev，也没有再次遇到同 netdev 的 -114 防重复分支；它建立了两个处于 ENABLED 的独立 AP。可是第二个的实际频率没有保留在请求的 5745 MHz，而是与第一个一样落在 5180 MHz。因此，预期的独立双高频对照没有通过。

脚本在 `settle_b` 发现频率不符，正常返回 1；guard 的 `script_completed=true`、`timed_out=false`，并非超时或进程崩溃。阶段标签 `native_or_kernel_not_active` 在这个具体案例表示“没有在要求的频率运行”，不能据此写成“第二个 AP 没有开启”。原计划的编号 1/2 配对验收采样没有进入；上述事实来自保留下来的 initial 与 failure 快照，不能声称那套双目标频率的两次验收已经通过。

收尾记录确认唯一自有 daemon 已退出、B/A 两接口逐一移除、最终无 hostapd/AP。guard 确认保存配置和用户检查点的字节均未改变。探针状态 `trace-dual-ap.json` 记录 `cleaned=true`、清理失败步骤为空，全局 tracing 前后保持 0。

这个结果把下一层问题缩小到信道选择/并发策略：设备能够建立两个独立 AP vdev，但这次实际运行表现为同信道。它尚未定位究竟是哪一个具体策略分支导致频率重选，更不能据此断言硬件不能 HBS。共同 MLD、客户端多链路协商、双链路吞吐和 HBS 的真实高频同时收发均未验证。

## 7. 下一轮方向

下一轮围绕“不同 vendor vdev 如何加入同一个 AP MLD”继续，而不是再次对同一 netdev 重发相同 START_AP 或删除已有 beacon 保护。

下一轮先追踪 SCC（同信道并发）/channel policy：在明确版本和对象身份的前提下对照第二个 AP 的请求频率、策略处理后的频率和实际启动频率，定位 149 信道为什么最终变成 36 信道。需要区分厂商并发策略、当前硬件模式和具体配置约束，而不是把同信道结果解释成硬件能力结论。

同时沿 SAP 创建、MLD MAC 写入、MLD context 查找/加入、每条 link 的 beacon/密钥/停止删除路径追踪“不同 vdev、共同 MLD”，找出有依据的厂商入口及其对用户态 hostapd 模型的要求。独立双 AP 可以作为对照工具，但不能替代真正的共同 MLD 生命周期。

新的尝试必须先证明两个独立 vdev、正确的共同 MLD 身份和不同 link 地址，再进行两条真实频率、客户端关联及并发流量验证。MLO 协议能力与 HBS 高频并发能力分开验收。在这些条件闭合前，App 应继续准确显示研究状态，不能把 flags、命令 OK 或两个记录条目显示成“MLO/HBS 已开启”。



## 8. 收尾、测试与交付边界

2026-10-24最终读回：无AP/hostapd，两组自有trace事件和instance均不存在，global tracing=0；精确移除5个实验目录及2个辅助二进制。保存配置与用户原有checkpoint在两次guard中逐字节保持，最终checkpoint check为checked/configuration_match=true/284字节。国家码CN、SELinux Enforcing保持。没有删除用户checkpoint。

研究代码落在`tools/research/phy120-mlo/`；产品代码与APK未改，App仍1.8.0/code10，产品core仍799984字节，预算仍800000字节。Rust观察器是独立研究二进制，404200字节，不打进产品core。

- Python：原27项+kernel trace15项=42项；dual-ap生成器6项+runner15项=21项，共63项通过。
- Rust观察器：7项通过，1项因主机ptrace限制明确忽略；fmt、Clippy -D warnings、ARM64 release构建通过。独立libc依赖只供研究工具使用。
- Java guard：javac17 --release8与D8 minAPI29通过。新DEX SHA256为83b722ae74dd6ad2f9d126e0369c730ba5dc5d6097582edc143099f8847b4e2d，双AP实验使用该版本。
- guard试验期限75→120秒、TERM后宽限5→75秒，主机等待90→225秒。原guard没有强制杀死进程，本轮也不以超时自动重试。双AP正常失败收尾通过，不代表超时分支已真机验证。
- trace清理首次遗漏内核规范化的r16:返回探针，已修正匹配为[pr][0-9]*:并重新清理成功。第二组使用最终prepare/capture/cleanup成功；加载Build ID与磁盘SHA均绑定。
- 第一遍仓库Python回归发现测试错误引用未提交的checks/文件，已移入脱敏fixtures并改正引用，随后42项通过。
- 双AP首次runner未收集模板已有initial/failure文件，已在删除设备目录前独立补采为failure-snapshots.json。最终runner新增这8项采集并通过主机测试；未为了采集器修改重跑真机射频实验，也未改写原始assessment。成功判定仍只认编号1/2样本。

证据文件名指向独立交付包evidence目录。交付不含配置口令、真实SSID/MAC、原始debug日志、手机完整Parcel/checkpoint内容、设备序列号或厂商二进制。

上轮两个提交2ef51e3、0c5787a现已快进导入正式仓库，本轮补丁基线为0c5787a。新的提交按Root观测工具、独立AP对照、研究报告分开，不改写历史，保留原有未跟踪scratch/。
