# MLO第三轮：当前能力报告与native参数边界

2026-10-11。用户扩大只读ADB授权后，先更新[现行取证边界](../briefs/PROPOSAL-MLO-CAPABILITY-REQUERY.md)，再执行调查。设备查询窗口为北京时间15:41:08～15:44:03（原记录UTC 07:41:08～07:44:03）。

## 1. 关键进展与当前答案

**已从本机取得4个native库，并确认其中Hostapd V1的IfaceParams解析器不读取尾部usesMlo。** 这是新增的native参数兼容证据，超出了第一阶段仅发现Java发送端的范围。

同时，当前Framework报告仍未列出bridged/AP MLO，资源缓存中的最大MLD数量仍为0。两个相关Framework JAR的当前SHA256与旧分析输入一致，旧代码的门槛解释仍有对应字节依据。

**目前尚未确认任何本机可调用并能完成AP MLD创建的入口。** 这不等于“所有OEM路径不存在”：独立OPLUS服务已定位，主程序仍不可读；也未证明运行中的hostapd加载了所取V1库。没有启动热点、建立MLD、验证关联或链路数据。

| 问题 | 本轮结论 | 尚不能证明 |
|---|---|---|
| 当前Framework报告是否变化 | 与历史一致，未报告bridged/MLO | 实时固件原始能力、所有OEM能力 |
| 标准Framework AP MLO gate | 当前缓存max-MLD=0，对应本机代码资源谓词为false | 缓存之外的OEM配置/控制路径 |
| Hostapd native能否读取新字段 | 所取V1库该解析函数跳过尾部，不消费usesMlo | 运行服务使用此函数，或其他扩展没有替代路径 |
| Wi-Fi/Hostapd远端运行版本 | getter从shell不可达，当前运行版本仍unknown | 不能把库名/库中默认返回值当运行服务返回值 |
| AP MLD可调用创建入口 | 未确认 | 不把缺口推导成硬件不支持 |

## 2. 授权、范围与预算结果

本轮使用现有shell UID2000。用户允许普通查询、定向只读诊断、文件枚举/提取、合法入口交叉验证和有限离线逆向，无需再次逐项审批。安装/部署、配置修改、服务重启、Hook/探针及监管修改仍未授权执行。

实际29个ADB调用，未进行传输重试；4个库因ADB sync失败，分别改用一次合法shell读取。各调用正常结束，**无主机/远端超时、无采集截断**；返回0共17项，返回1共10项，返回10共2项。返回0中包含一个空日志结果，不能统称取证成功。

ADB采集累计约2.14秒；文本双流共110420字节，文件共1756200字节，均在现行预算内。没有用足剩余次数继续无明确问题的试探。

所有本地ADB客户端已回收，进程组检查均已消失。远端清理均为unknown（没有独立远端进程清理验证）；正常返回不能证明Binder后台工作已取消。未修改设备权限、SELinux或配置，未部署任何文件到设备。读取可能产生系统日志、缓存/atime等附带影响，不宣称完全没有内部状态变化。

6GHz路线保持暂停。资源缓存打印中附带的其他频段字段未分析、未据此扩展监管研究；没有完整dumpsys。旧诊断/UI补丁未合并、安装或部署。

## 3. 当前Framework证据

身份读取返回：UID2000、serial `359a1c59`、model `PHY120`、fingerprint：

```text
OPPO/PHY120/OP5660L1:16/UKQ1.231108.001/U.46095f9-20df54a-21294a2:user/release-keys
```

`cmd wifi get-softap-supported-features`：退出0，57字节，仅：

```text
wifi_softap_acs_supported
wifi_softap_wpa3_sae_supported
```

`cmd wifi get-wifi-supported-features`：退出0，1101字节。列表包括AP_STA、DUAL_BAND_SIMULTANEOUS等，但没有BRIDGED_AP、SOFTAP_MLO或MULTIPLE_MLD_ON_SAP。DBS不能替代AP+AP/目标链路对能力。

经旧同字节WifiShellCommand的case101及WifiResourceCache代码核查，`get-overlay-config-values`只打印资源缓存，不设置override。调用退出0，3136字节：

| 资源 | 当前缓存报告 |
|---|---|
| config_wifiSoftApMaxNumberMLDSupported | 0 |
| config_wifiBridgedSoftApSupported | true |
| config_wifiSoftApSingleLinkMloInBridgedModeSupported | false |
| config_wifiStaWithBridgedSoftApConcurrencySupported | false |
| config_wifiSoftapIeee80211beSupported | true |

排除了“旧样本的这些报告/资源值已经发生可见变化”这一候选。没有重新获取当前完整HAL并发组合，不能将旧组合直接标成新快照。

为排除fingerprint相同但Wi-Fi APEX独立更新导致旧分析失配，仅重新校验两项关键组件，未全量重拉旧材料：

- service-wifi.jar：`36aad8c86bfd62049eb38d6490718603f5be5f68a1afccc74f8953aa830a6d7f`
- framework-wifi.jar：`865de3506870dead2090d361bfdb2eec93fbc97d87e77ee3ac1613a82c0de39a`

均与旧输入一致，因此`WifiGlobals.isMLDApSupported(): maxMLD!=0`和`WifiNative.isMLDApSupportMLO(): resourceGate && bit63`的本机代码解释仍适用。静态谓词＋当前缓存值表明这条标准入口受阻，不是实时固件功能查询。

## 4. 服务定位、版本查询及权限边界

| 对象 | 当前服务/进程与init路径 | 版本证据 |
|---|---|---|
| 通用Wi-Fi HAL | IWifi/default；wifi用户PID1765；`/vendor/bin/hw/android.hardware.wifi-service` | 当前getter未取得结果；所取V1库默认版本函数写1 |
| Hostapd | IHostapd/default；wifi用户PID18304；`/vendor/bin/hw/hostapd -dd -g /data/vendor/wifi/hostapd/global` | 当前getter未取得结果；历史报告为1；所取V1库默认版本函数写1 |
| OPLUS Wi-Fi | vendor.oplus.hardware.wifi.IOplusWifiService/default；PID1948；`/odm/bin/hw/vendor.oplus.hardware.wifi-aidl-service` | ODM VINTF声明version9；不是本轮运行getter返回值 |

`-dd`来自现存进程参数及原init配置，本轮没有启用debug或启动该进程。服务的运行用户不代表调查者获得了它的权限。

使用同构建JAR定向反编译IWifi/IHostapd，确认`getInterfaceVersion()`事务为16777215后，才对已经列出的服务调用该无配置写入getter：

```text
service call android.hardware.wifi.IWifi/default 16777215
service call android.hardware.wifi.hostapd.IHostapd/default 16777215
```

两者均退出10，stderr为“Service ... does not exist”。但此前服务列表可见名称（descriptor为空）、进程快照可见对应进程。故准确分类为**此shell调用入口未取得服务对象/版本**，不宣称真实服务不存在，也不在无审计证据时确定唯一原因为SELinux。

独立读取指定WifiHalAidlImpl/HostapdHalAidlImp标签的main/system既有日志，退出0、输出为空，未取得运行版本证据。不写成无相关日志或版本分支未执行。

读取两个消费者`/proc/PID/maps`退出1、Permission denied，未取得库装载关系。没有读取内存、注入或规避权限。init/manifest说明预期文件位置，不单独证明ELF依赖实际装载。

## 5. 新取得的native材料和消费路径

持久目录E：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round3/`。完整来源/哈希见`native-manifest.json`及各采集JSON。

| 设备文件 | E内文件 | 大小 |
|---|---|---|
| /vendor/lib64/android.hardware.wifi.hostapd-V1-ndk.so | hostapd-v1-shell.bin | 76056 |
| /vendor/lib64/android.hardware.wifi-V1-ndk.so | wifi-v1-shell.bin | 558296 |
| /vendor/lib64/libwifi-hal-qcom.so | qcom-hal-shell.bin | 557712 |
| /vendor/lib64/libwifi-hal.so | wifi-hal-shell.bin | 564136 |

这四个文件sync读取均失败，但shell `cat`均退出0并完整取得ELF，大小与枚举一致。这是不同合法入口权限行为差异，不是修改权限或SELinux。主程序hostapd、通用Wi-Fi服务及OEM服务的读取仍失败。

### 5.1 Hostapd V1解析函数

ELF为AArch64 ET_DYN；以下地址是ELF虚拟地址/本文件偏移（本例相同），不是进程地址。引用**`analysis/hostapd-v1-shell-target-disassembly-v2.txt`**：

- `IfaceParams::readFromParcel`：`0xee7c`，356字节。
- `IfaceParams::writeToParcel`：`0xefe0`，248字节。
- `BnHostapd::getInterfaceVersion`：`0xc000`，52字节。

读取流程：读结构长度 → 名称字符串 → HwModeParams parcelable → channel参数数组 → `AParcel_setDataPosition(start+size)` → 返回0。最后一次数组读取在`0xefb0`，成功后`0xefb8`取声明长度、`0xefbc`计算末尾、`0xefc4`直接跳到末尾。

没有继续解析Java新版尾部的vendorData、instanceIdentities、usesMlo；写函数也只写前三组字段后回填长度。**如果运行消费者使用此解析器，那么即使新版Java写入usesMlo，尾部也被跳过，不能依靠该字段驱动AP MLD创建。** 这是所取函数内的闭合结论，仍需装载/调用关系才能归因于运行hostapd。

库中`BnHostapd::getInterfaceVersion`在`0xc010`加载1并写至输出指针。Wi-Fi库`BnWifi::getInterfaceVersion`于`0x3dbc4`（52字节），`0x3dbd4`同样写1。均为静态库实现证据，当前服务是否调用/覆盖它们未证实。

### 5.2 Wi-Fi HAL创建入口与OEM边界

Wi-Fi V1库导出`BpWifiChip::createBridgedApIface`（`0x43120`，512字节），观察到构建Binder请求后执行事务3，未写AP MLD参数。这个函数是代理端的普通bridged创建入口，不是AP MLD实现证据。其具体运行权限和执行结果未测试，没有调用任何创建事务。

动态符号表未找到新`createApOrBridgedApIfaceWithParams/ApIfaceParams`入口；这与旧接口面一致，但动态符号缺失不排除内部/OEM替代实现。库里出现`setMloMode`，legacy HAL有MLO统计符号和能力日志字符串，均不能当AP MLD创建入口。本轮只做相关符号/字符串定位，没有扩展统计或驱动逆向。

OEM VINTF明确声明独立version9接口。该数字属于另一个接口；不能拿来满足通用Wi-Fi HAL≥3的gate，也不能据通用V1解析器推断OEM同样忽略字段。OEM实际MLD创建是否存在仍unknown。

另定向复核已有第6轮`IOplusWifiService.java`和`OplusWifiHalServiceAidlImpl.java`：可见`setSoftApChains/setSoftApNss`及`executeDriverCommand/executeDriverCommandWithResult/sendSupplicantCommand`等通用入口，所查接口没有显式AP MLD/link创建方法。天线链/NSS不是MLD；通用字符串入口的命令语义及native消费者没有闭合，不能猜一个MLO命令执行，也不能因无专名方法就排除OEM路径。这些是既有OEM材料线索，本轮未重新校验OEM JAR字节，当前version9服务与旧定义的完整对应关系仍待证实。该复核未调用任何OEM控制方法。

### 5.3 分析校正

第一版辅助脚本假定PLT槽16字节，产生错误调用标签；本机库存在填充槽。发现后保留v1证据并标为不可引用，v2改为解析ADRP/LDR所指GOT地址并匹配重定位。函数字节及地址未变。报告仅引用v2；见`analysis/DISASSEMBLY-CORRECTION.md`。没有以错误标签形成设备结论。

本轮新增反编译2个接口类、定向反汇编5个函数（校正时重读同5个函数），未反汇编驱动；未穷尽HAL/OEM全体代码。

## 6. 未闭合路径与下一步选择

| 仍需区分的原因 | 最小有价值证据 | 条件/停止点 |
|---|---|---|
| 所取V1解析器实际在用 / hostapd用其他实现 | 当前主程序的依赖与addAccessPoint→解析/配置路径，或可信装载关系 | 主程序与maps受限；不靠换路径名反复试探，不绕过SELinux |
| 通用Wi-Fi实际远端版本1 / 其他版本实现 | 可访问、已存在的只读getter返回值或对应服务实现 | shell getter不可达；库默认版本和VINTF不能冒充实时值 |
| OEM仅常规控制 / OEM有AP MLD创建扩展 | 对应version9接口定义与native消费者最短调用链 | 优先现有OEM接口材料的定向核查；新native材料需合法可读来源或用户提供 |
| Framework gate关闭 / 请求送到native后丢字段 | 当前已知前者存在；后者需发送及消费者关联证据 | 本轮不强开资源或发创建请求来测试 |

建议后续只围绕OEM version9与已有定义的对应关系、通用字符串入口的准确AP MLD命令来源及native消费者继续定向只读调查；若仍只有接口名/字符串，不扩大为驱动全量扫描。若需要安装读取工具、Hook/探针、修改资源或发起AP/MLD创建，先提出独立阶段实验方案。普通合法只读调查沿当前授权，无需恢复逐条审批。

## 7. 操作与证据入口

- `operation-index.json`：29次操作、时间、退出码、字节数、完整性与本地清理摘要。
- `<name>.json/.stdout/.stderr`：每次准确argv、问题/目的、原始结果。binary模式stdout原文在对应`.bin`，哈希在采集JSON。
- `framework-component-hashes.stdout`：关键Framework新旧匹配依据。
- `native-manifest.json`、`analysis/*symbols.txt/*dynamic.txt/*strings.txt`、`*-target-disassembly-v2.txt`：新增库、符号及函数锚点。
- `budget.json`、`capture.py`、`validation.json`、`SHA256SUMS`：预算、主机采集器、一致性检查和新材料索引。旧大文件哈希索引未覆写。

capability与权限/采集状态分离。缺少ML element仍仅表示未取得MLO证据，本轮也没有用两个接口、相同SSID、EHT标志或理论速率推定bridged/MLO运行。
