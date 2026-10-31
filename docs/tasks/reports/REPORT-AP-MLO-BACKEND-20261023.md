# PHY120 AP MLO 后端定位与下一步开发依据

日期：2026-10-23。产品版本仍为 hotspot unlock 1.5.0；本轮完成 native 后端研究，不新增 MLO/HBS 开启开关，不发布新 APK。

## 结论

**当前固件的 hostapd 有真实的 AP MLD 配置、共同 MLD 匹配和 link-add 请求代码，当前 Root GET_WIPHY 回包也包含它使用的 MLD 能力门槛标志。研究方向仍有依据；尚未验证两条 AP 链路创建成功或 HBS 并发。**

这比此前的“native 消费者未闭合”更进一步：已定位实际参数解析、配置生成、MLD 归组、link ID 分配和 Netlink 请求；同时明确了标准双 channel 路径的阻点，并排除了一个看似可用但实际为空操作的 OEM 入口。

| 已核验项目 | 本轮事实 | 对开发的影响 |
|---|---|---|
| 标准 IWifi v1 创建入口 | createApIface/createBridgedApIface 的业务请求没有 usesMlo 或 link 参数 | 不能在现有请求末尾附字段就获得新接口语义 |
| hostapd V1 IfaceParams | 读取 name、HwModeParams、channel vector 后跳到声明结构末尾 | 新版尾部 usesMlo 不被本读取器消费 |
| hostapd 单 channel | 条件满足时生成 ieee80211be=1、bssid、mld_ap=1 | 有 MLD 配置生成，但单个 BSS 不等于多链路 |
| hostapd 双 channel | 每次调用配置生成器时明确传 enable80211BE=false | 原有桥接双 AP 分支不能直接作为 EHT/MLO 后端 |
| hostapd native MLD 路径 | 消费 mld_ap/mld_id/mld_addr，匹配同 MLD，分配 link ID，构造 link-add 请求 | 具备值得继续验证的底层代码路径 |
| 当前 wiphy 只读声明 | phy0 回包顶层属性 315 存在；当前 hostapd 据此设置 MLD 门槛位 | 当前能力声明与该检查相符；仍不等于驱动接受 AP link 创建 |
| OEM v9 虚拟设备方法 | createVirtualDevice 等三个方法仅返回成功 | 此路线不能作为产品创建后端 |
| 实际两条 AP link / HBS | 未执行创建实验，未取得协商或并发证据 | control 保持 not_implemented，runtime 保持 unknown |

## 范围与方法

目标为当前 USB 手机 PHY120，Android 16，构建 `OPPO/PHY120/OP5660L1:16/UKQ1.231108.001/U.46095f9-20df54a-21294a2:user/release-keys`。本轮 Root 身份为 UID 0、Magisk 域。

已应用 reverse-engineer-anything 技能的证据分层流程。当前没有可用的 REA MCP/CLI，未安装或修复分析环境；使用现有 readelf、Capstone 5.0.7、NDK LLVM、Python 标准库和已有离线材料。以下新结果属于普通 ELF/指令分析与只读设备观察，**不冒充 REA Evidence**。所有 native 地址均是 ELF VA，不是手机进程的运行地址。

设备操作限于身份/哈希读取、热点配置固定非敏感字段读取，以及 GETFAMILY/GET_WIPHY。没有启停热点、修改配置、发送 vendor 控制命令、修改系统服务、启用模块或切换电脑网络；临时只读 probe 已删除。ADB 本地 socket 访问在沙箱批准后恢复。没有拉起 App 前台。

### 输入身份

五个归档文件均与本轮 Root 设备 SHA-256 匹配：

| 设备路径 | SHA-256 |
|---|---|
| /vendor/bin/hw/hostapd | 0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b |
| /vendor/bin/hw/android.hardware.wifi-service | b37dad800ee8e74a3014bf17f75b8825906c9654df2d7dac02d1f2697f8214f8 |
| /odm/bin/hw/vendor.oplus.hardware.wifi-aidl-service | f2ee0e3eedccbe84e68f8aad0a7cffcb0aced5325b97d0712441368f2b09fc9b |
| /vendor/lib64/android.hardware.wifi.hostapd-V1-ndk.so | 86dec3b70f5c9bc85d696eec59690dab873abf7e402aba1cc30c0fdd724b6f40 |
| /vendor/lib64/android.hardware.wifi-V1-ndk.so | 368cc19032ebebf23ca5261022aec2d92010aac3f3fe3f5bd42a4328b5882fcb |

归档根目录为 `/home/btmy520/Documents/Codex/2026-10-12/new-chat/work/full-ota-analysis/extracted/`。ELF 自带 `.gnu_debugdata` 提供函数符号；使用原文件的指令字节核查，未改写原 ELF。

## 1. 标准 Wi-Fi 创建入口缺少多链路参数

Wi-Fi V1 库的 `BpWifiChip::createApIface`（0x42f20）与 `createBridgedApIface`（0x43120）准备请求后直接发送事务 2/3，没有写入业务参数。接收端跳转表将二者送到 0x41820/0x41840，也不读取业务参数，再调用 vtable +0x38/+0x40。

主程序 `createApIfaceInternal`（0x23c60）分配接口名称后调用 `createVirtualApInterface`（0x2c9e4）；后者只传名称和 AP interface type。`createBridgedApIfaceInternal`（0x23e54）在 0x23f50、0x23f80 调两次同一函数。没有在这条已检查的参数路径中传入 usesMlo、共同 MLD 身份或各 link 配置。

本轮符号索引没有 WithParams 入口，且以上参数流与版本限制一致。这不等于底层永远不可能根据其他上下文建立 MLD。`setMloModeInternal`（0x2b6a8）虽然存在，但只转发一个模式枚举，不能仅凭这个方法名认定已有 AP 多链路创建接口，也不能以本轮有界检查断言其所有用途均限于 STA。

## 2. hostapd V1 接收与双 channel 阻点

V1 dispatcher 在 0xa858 调 `IfaceParams::readFromParcel`，在 0xa894 调 NetworkParams，再经 vtable +0x30 调主程序。主程序重定位 `0x156fe8 → 0x148f90` 将它闭合到 `Hostapd::addAccessPoint`。

`IfaceParams::readFromParcel`（0xee7c）只读 name、HwModeParams、channel vector；0xefbc..0xefc4 把 Parcel 移到结构声明的结尾。合法的新尾部不会自动成为业务字段；vendorData、instanceIdentities、usesMlo 未被此读取器消费。HwModeParams 本身已有 EHT 布尔值，因此 V1 不能被概括成“完全没有 EHT”。

以下为由指令重建的解释性伪代码，不是项目源码或原厂源码：

```cpp
if (channelParams.size() == 1) {
    addSingleAccessPoint(..., hwModeParams.enable80211BE);
} else if (channelParams.size() == 2) {
    // Existing bridged AP path: one call per channel.
    addSingleAccessPoint(..., false);
}
```

准确位置：单 channel 在 0x149084 读取 enable80211BE 到 w7；双 channel 在 **0x149924 执行 mov w7,wzr**，0x149928 调 `addSingleAccessPoint`（0x14b08c）。该参数不是无效参数：0x14b0b0 保存它，0x14c754..0x14c774 将它与安全/band 条件共同用于配置选择；false 分支生成 ieee80211be=0。关键调用处已用 Capstone 与 LLVM 交叉核对。

单 channel 条件通过时，0x14c944..0x14c954 生成：

```text
ieee80211be=1
bssid=<interface MAC>
mld_ap=1
```

此段被拼入完整配置，经文件写入、hostapd_add_iface 和 hostapd_enable_iface 消费。安全模式和 band 等条件仍有效，不能仅以 enable80211BE=true 推导一定生成该段。当前已审阅的 AIDL 配置生成函数未从新 Parcel 字段填入共同 mld_id、显式 mld_addr 或 link ID。

## 3. native 共同 MLD 与 link-add 路径确实存在

配置解析器的 mld_ap/mld_id/mld_addr 分支分别在 0x7059c/0x705b4/0x705c4 写入 BSS 配置。`hostapd_driver_init`（0x663e8）随后：

1. 检查 mld_ap，扫描其他已登记 BSS，要求 mld_id 相同且驱动上下文已初始化（0x664d4..0x6650c）。
2. 复用匹配 BSS 的 driver private 和共同 MLD 地址（0x66768..0x66780），分配递增 link ID（0x66808..0x6681c）。
3. 检查 driver MLD 能力门槛（0x66b3c..0x66b40）。
4. 经 ops +0x4b0 调 link-add；重定位 `0x156888 → 0x150f10` 指向跳板，实际实现为 `nl80211_link_add.cfi`（0xd7944）。
5. 该函数检查 AP iftype、链路数量/ID、beacon 状态，然后构造 cmd 0x94、ifindex、link ID 与 MAC，在 0xd7b38 调 send_and_recv；成功才更新本地 link 记录。

同一 driver context 可被多个 link/BSS 复用，**不能把“必须两个 AP netdev”作为前提**。一个接口既不能证明也不能否定多链路。

还发现一处会影响验收的返回值处理：0x66bf8 调 link-add 后，0x66bfc 直接把 w0 清零；这里没有传播 link-add 返回值。因此后续即便拿到外层成功，也必须独立核对实际链路、错误日志及客户端协商，不能用 AIDL/hostapd 成功代替 link 添加成功。

## 4. 当前 Root 能力样本与静态门槛对应

本轮新编译的临时 Rust probe 仅发 CTRL_CMD_GETFAMILY 和 NL80211_CMD_GET_WIPHY，没有 vendor 请求、ADD_LINK 或接口写入。2026-10-23 16:11:47（UTC+8）样本执行 UID 0，退出 0，收到正常 NLMSG_DONE，解析结果仅有 phy0：

- 顶层属性 **315 存在**，长度为 0。
- 属性 50 的 192 字节严格解为 24 个命令项，不含 148/149（ADD_LINK/REMOVE_LINK）。这只是该列表没有列出，不能推导实际请求必失败。
- 没有把 316 的值误认为 MLD 能力；该编号为 MAX_NUM_AKM_SUITES。本轮不使用它判断多链路。

同构建 hostapd 的 `wiphy_info_handler` 在 **0xe1380** 读取 tb[315]，非空就在 0xe138c 设置 capability +0x40 的 0x4000 位。get_capa 和 hostapd_driver_init 的拷贝最终将其放到 iface +0x878；0x66b3c 检查 +0x879 的 bit6，正是同一位。门槛并不依据 supported-command 列表中的 ADD_LINK 条目。

主机与现有 NDK UAPI 头都将属性315命名为 NL80211_ATTR_MLO_SUPPORT，数值与消费行为已由当前 ELF 验证。某些 UAPI 文档也把该标志用于 CONNECT 用户态声明；本报告仅解释本 hostapd 对 GET_WIPHY 回包的实际用法，不泛化所有内核。

因此可以说“当前回包包含该 hostapd MLD 检查所用的标志”，不能说“已经实测通过整个初始化、AP MLO 可用或 HBS 可用”。此 probe 是研究工具：虽检查接收大小、DUMP_INTR 和 DONE 错误，旧 messages/attrs 解析器仍会在异常长度时静默结束，也未保存完整原始报文。本样本的正向属性与24个命令项已核验；若纳入产品，需先改成严格解析失败、序号/来源检查及消息统计，不能直接合入正式 core。

另在16:07读取已有 hostapd_wlan2.conf 的非敏感白名单字段，文件含 ieee80211be=1、mld_ap=1；同时 pidof hostapd 返回退出1、空输出。它仅是保存文件中的配置意图，不证明当前运行或曾成功应用。各次读取不是同步快照；本轮没有重新开启热点获取运行证据。

## 5. OEM AIDL v9：可排除的捷径

根据 native dispatcher（0x91b44）、跳转表、vtable 与实现，已列出 52 个业务事务。已有 Java 反编译接口的方法列表未覆盖这里的全部 native 事务，不能以 Java 方法列表代替 native 接收端覆盖。

事务46 createVirtualDevice、47 teardownVirtualDevice、48 setVirtualDeviceIpAddress 的 vtable 槽分别为 +0x198/+0x1a0/+0x1a8，全部指向 **0x44a30**。完整44字节函数只有返回 AStatus_newOk 的语义：不读取业务参数、不创建接口、不写输出整数。dispatcher 预置的输出零值可能造成“成功”的表象。已用 LLVM 独立核对，未在手机调用。

setSoftApNss/Chains 追到现有 SAP/P2P ifindex 的 QCA vendor subcommand74，控制空间流数/射频链数；setMccQuota 是 MCC 配额。它们不是 AP link 创建或 HBS 同时传输证明。executeDriverCommand 等确有通用工具转发，但具体 AP MLO ABI、驱动接受和生命周期仍未闭合；没有排除所有私有命令或未来固件。

## 下一步实施顺序与难度

| 工作 | 难度 | 完成标准 |
|---|---|---|
| App/Rust 的实验计划模型与离线校验 | 中等 | 按独立 link ID 表达同一频段的两条链路；配置预览、能力依据和失败恢复计划可复核；不把 band→channel 映射当 link 列表 |
| 当前 ROM 的 Root native 生命周期原型 | 高 | 明确系统热点所有权、AP MLD 驱动上下文、共同 mld_id、link/BSS 配置及同名接口限制；失败能恢复原热点 |
| 驱动/固件接受与客户端验证 | 很高 | 实际共同 MLD、独立 link IDs、Multi-Link element、客户端协商及逐 link 数据成立 |
| HBS 同时并发与吞吐 | 很高 | 有能区分 MCC 时间切换的证据；吞吐独立测量 |

优先保留两个候选：多个单 channel 请求，或受控原生多 BSS/link 配置。两者都只是研究候选；尚未证明能正确创建共同 AP MLD，不直接加入产品按钮，也不通过修改 w7 指令或伪造能力位跳过验证。

产品继续保留真实 UID0 门禁，control=not_implemented、runtime=unknown。现有1.5.0诊断没有把版本或接口数量当支持结论，本轮不需要更换APK。后续先完成可审阅的实验计划和生命周期原型，再安排会重启热点的受控验证。

## 证据与复核

本轮工作根目录：`/home/btmy520/Documents/Codex/2026-10-22/new-chat/work/ap-mlo-backend-20261023/`。

- `standard/standard-evidence.json`、`inspect_standard.py`：标准创建入口、mini-debug符号和函数范围。
- `hostapd/REPORT.md`、`analyze_hostapd.py` 与对应asm：接收、配置、MLD、link-add及能力位链。
- `oem/REPORT-OEM-AP-MLO-BACKEND.md`、`analyze_oem.py`、`aidl-v9-methods.tsv`：52事务及OEM调用边界。
- `device/artifact-hashes.json`、`identity.json`、`saved-config-fields.json`、`hostapd-process.json`、`root-wiphy.json`：本轮只读采样。
- `probe/src/main.rs`：仅GETFAMILY/GET_WIPHY临时研究工具，含中断/完成错误检查，不纳入生产CLI。
- `review.md`：独立交叉审阅；关键参数、重定位、成功空操作与能力门槛均已核验。

未执行 APK 前台回归或射频创建测试：本轮没有业务源码变化，不能将上次测试计数包装成本轮测试。本轮验证为哈希匹配、关键指令双工具核对、分析脚本运行/语法检查、Root只读查询及证据交叉审阅。
