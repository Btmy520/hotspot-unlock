# PHY120 hostapd 原生控制与恢复边界

日期：2026-10-24。范围：离线静态分析；没有运行 hostapd、ADB 命令或任何射频写入。

## 输入与方法

沿用用户指定 PHY120 固件归档 `/home/btmy520/Documents/Codex/2026-10-12/new-chat/work/full-ota-analysis/extracted/vendor/bin/hw/hostapd`，SHA-256 `0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b`。主任务本轮已只读复核设备文件哈希一致。`vendor/etc/init/hostapd.android.rc` 同样取自归档，当前设备是否完全一致由主任务核对。

应用 reverse-engineer-anything 技能流程。当前 REA MCP 工具不存在，`command -v rea` 返回 1；没有安装/修复环境。使用已有 Capstone 5.0.7、readelf、ELF .gnu_debugdata 符号与原文件指令字节。本文不是 REA Evidence；所有地址为 ELF VA。本轮工作记录中的 `native-audit/analyze_native.py` 可重现有界反汇编，线性地址注释只辅助读码，结论依据分支和参数流，不把静态代码当运行结果。

## 结论

**原厂存在可复用的全局 UNIX datagram 控制通道，也存在同一 MLD 的两条配置记录、独立 BSS socket 和 link-add 代码。当前尚不能把全局 REMOVE 当成可靠的逐 link 回滚；不宜在系统拥有的活跃热点上直接插入第二条链路。**

最小且有实际用途的下一步是实现 Root 原生控制客户端的受限读取和严格运行证据解析，结合独立 session 的配置/动作编译器。可生成经过验证的 ADD/ENABLE/清理候选序列，但真实写入需要先闭合系统热点所有权与整组恢复。不要以“已写出配置”“ADD OK”“STATUS 有 mld_id”替代实际驱动多链路或 HBS。

## 1. 全局入口与准确命令

归档 init 配置：

```text
service hostapd /vendor/bin/hw/hostapd -dd -g /data/vendor/wifi/hostapd/global
    interface aidl android.hardware.wifi.hostapd.IHostapd/default
    class main
    capabilities NET_ADMIN NET_RAW
    user wifi
    group wifi net_raw net_admin
    disabled
    oneshot
```

`main` 的 getopt 字符串为 `b:Bde:f:hi:KP:sSTtu:vg:G:j:q`（0x63c50）；`-g` case 在 0x63ee0，usage 明确说明 global control interface path。初始化使用 AF_UNIX/SOCK_DGRAM，默认启动路径来自上面的 rc；路径存在不等于有活跃 daemon。

全局接收函数 `hostapd_global_ctrl_iface_receive`（0xb6be8）最多收 **255 bytes**，回复缓冲区 **4096 bytes**：

| 请求字节（无 shell） | 本构建路由/语义 |
|---|---|
| `PING` | 返回 PONG，证明 endpoint 回应，不证明热点已启用 |
| `INTERFACES` | 枚举 hostapd 管理记录；同名记录不应去重成一条再据此判断链路数 |
| `ADD <ifname> config=<absolute-config-path>` | 0xb70c8 → hostapd_add_iface；加载配置并建立控制记录；随后仍需 ENABLE |
| `ADD bss_config=<phy-name>:<config-path>` | 0x7bab8 分支，进入 hostapd_interface_init_bss；这是不同分支，不与普通 ADD 混用 |
| `REMOVE <ifname>` | 0xb70ec → hostapd_remove_iface；按名字遍历并删除首个匹配记录，没有 link ID 参数 |
| `IFNAME=<ifname> STATUS` | 全局转发到匹配 BSS；同名情况下不能唯一定位第二条 link |

普通 ADD 的解析证据：0x7ba20 找第一个空格；0x7ba3c 对其后比 `config=`；0x7bc30 调 config read；0x7bc44..0x7bcf4 用命令给出的 ifname 覆盖第一 BSS 配置名。客户端应自身限制接口名字符、长度和绝对路径，命令不得包含 NUL/newline，长度必须小于等于255字节，不依赖服务端截断。

ADD 普通 config 分支仅初始化 per-BSS ctrl 接口（0x7c128..0x7c164），返回成功（0x7c31c）。ENABLE 在 **per-BSS** 控制面：0xac9ac 识别 `ENABLE`，0xb0078 调 hostapd_enable_iface。全局直接 `ENABLE` 不是上述已核验语法。

## 2. 同名接口、共同 MLD 与控制 socket

**已观察到：**

- 普通 ADD 先比较已有 interface 名（0x7ba94）。同名且已有 BSS 的 `mld_ap == 0` 时拒绝；已有 `mld_ap != 0` 时允许继续（0x7ba9c..0x7baa0）。因此“重复 ifname 一定被拒绝”不成立。
- `hostapd_driver_init` 对当前 `mld_ap` 配置遍历其它 iface 的第一 BSS，检查对方也为 MLD、`mld_id` 相同及 driver private 非空（0x664d4..0x6650c）。此段**没有额外要求 ifname 相同或 mld_addr 相同**。
- 匹配后共享 driver private，复制共同 MLD address（0x6676c..0x66780），保存 parent BSS 指针（0x66808），从 parent 计数器分配 link ID（0x66810..0x6681c）。不能用请求 link 名称冒充这个运行 ID。
- 当前 BSS 若配置显式 BSSID则作为 link address；缺省时从共同地址派生随机地址。共同 mld_addr 与各 link BSSID 是不同概念。
- per-BSS socket 名严格是 `ctrl_interface/ifname`（0xabbfc），无自动 link 后缀。同名两条记录使用同一个 ctrl_interface 目录会冲突；第二 bind 遇到能连接的现有 socket 时不会正常接管。

**可据此设计的候选，但尚未执行：**两份独立配置、相同 interface、相同显式 mld_id、相同安全/SSID意图、各自频道/宽度/BSSID、不同 ctrl_interface 目录。先 ADD 两份，再分别使用两个 per-BSS socket ENABLE，避免全局 IFNAME 的同名歧义。第一条必须先建立 driver context供后续匹配。每个阶段仍需核对 native状态与 netlink结果。

不同逻辑 ifname 但相同 mld_id 也会命中该匹配段；然而后续路径是否还有真实 netdev名称约束未完全闭合，不建议以此当已验证绕过方案。现有系统 MLD 可能使用默认 mld_id=0；没有完整占用表时不能另建0号并认为隔离。

`nl80211_link_add` 并非笼统拒绝所有已有 beacon：0xd7a40..0xd7a60 的“BSS already beaconing”特指只有1个传统、link_id=255的记录且beacon已设置。有效已有MLD link的第二条请求会走其它条件；不能据字符串就断言“所有第二 link 都必须先停第一link”。

## 3. 运行读取有直接、可白名单化的字段

per-BSS `STATUS` 的精确字符串路由为 0xac708/0xac71c。当前源码实现会在mld_ap配置下输出（0xade7c）：

```text
mld_addr[<bss-index>]=xx:xx:xx:xx:xx:xx
mld_id[<bss-index>]=<number>
mld_link_id[<bss-index>]=<number>
```

还可读取 state、freq、channel、带宽相关字段并严格筛选。**这些是 hostapd 内存记录**，有助区分保存配置与正在响应的 daemon；前一轮已发现 link-add 返回未被上层传播，所以 STATUS 中出现多个记录仍不足以证明驱动创建成功。需要同时核对内核实际 link信息、独立频率、MLD address及客户端 MLE/协商。

Root 客户端可以仅开放 typed `PING`、`INTERFACES`、`STATUS`，固定可信 endpoint目录与接口命名校验，使用短时限、大小上限、sockaddr来源/UID检查、事件过滤和严格 UTF-8。不要开放任意原生命令字符串。不要取 `GET_CONFIG` 或完整dump充当报告，它们可能包含口令；STATUS也必须只输出字段白名单，丢弃SSID/MAC等不必要数据。

## 4. REMOVE 与恢复的限制

### 全局 REMOVE

`hostapd_remove_iface`（0x73910）按注册顺序比较第一 BSS 名；命中在0x73b48进入整iface删除，随后0x73b70调用 `hostapd_interface_deinit_free`，从数组移除，并立即返回。它没有解析额外 `link_id`。因此两个同名MLD iface的 `REMOVE wlan2` 首先删除**先加入的那条**，不能“后加先删”。

`hostapd_interface_deinit_free` 的0x7ade8检查 parent BSS指针：非首BSS跳过完整 hapd_deinit；首BSS则调用driver deinit（0x7ae0c）。随后扫描引用该parent的其它BSS并将其drv_priv清零（0x7ae68..0x7ae74）。这明确表示删除第一条可能破坏其它共享链路的上下文，不能当孤立操作。

### driver REMOVE_LINK 代码

`wpa_driver_nl80211_deinit_ap`（0xd228c）确实有REMOVE_LINK：0xd2384构造cmd149，属性3为ifindex、属性313为link_id，0xd23d8发送；以首slot为起点循环处理context里的links。它在发送请求**之前**调整本地数组或恢复legacy slot（0xd2308..0xd2354），错误记录后转后续模式处理，不提供事务式回滚保证。

此回调来自driver ops表槽+0x250（重定位0x156628 → 0x150fc8）。**本轮尚未闭合全局REMOVE的正常hapd_deinit会调用这一deinit_ap回调。** 已检查的 `wpa_driver_nl80211_deinit`（0xdaa7c）另有del_beacon、模式重置和内存清理，不能把这两种函数合并成一条已验证调用链。

因此：不能宣称“REMOVE OK 等于驱动链接已撤销”，也不能宣称逐link回滚已经可用。后续实验需要整组MLD收尾、独立观察link残留、原系统配置/状态恢复及失败记录；如发生ownership变化或无法确认状态，应停住，不递归发送删除直到“看起来成功”。

## 5. 独立启动 daemon 的边界

`main` 在0x65614进入AIDL初始化，0x6594c调用AServiceManager_addService，目标由IHostapd descriptor与`/default`构成；失败分支0x659f8报告Failed to initialize AIDL interface并停止启动eloop。当前已审阅CLI选项没有“仅ctrl、不注册AIDL”的开关。

所以单独更换 `-g` 路径只能隔离UNIX socket，不能保证隔离标准AIDL服务注册、驱动上下文、系统HAL或SELinux环境。直接运行第二份原厂hostapd并不等于受控独立session。复用活daemon的全局socket在接口层面更明确，但需要先掌握系统服务所有权和恢复逻辑。

## 建议当前实现及验收边界

1. 实现有界UNIX datagram通信、固定只读命令与STATUS的mld字段白名单解析；Root实际UID0校验、旧build不误套型。
2. 原型编译两份配置/两套ctrl目录/共享mld标识，清晰记录请求标识、实际link ID未知、ADD成功不等于ENABLE成功、ENABLE成功不等于驱动成功。
3. 为同名删除顺序、socket冲突、AIDL竞争、系统正在使用热点、局部失败和超时写可读状态机测试；不把未验证的恢复写成“已恢复”。
4. 写入入口在实际所有权/恢复链条未闭合之前仍拒绝执行；若下一步安排受控实机实验，先读取当前设备rc/hash/PID/socket及系统热点状态，再准备完整恢复材料，真实会中断热点的步骤单独确认时机。

上述建议的第1项是本轮静态证据支持的最小可运行native步骤；2/3是可立即开发、测试和审阅的控制原型。4尚未被静态分析解除。HBS并发是更后面的验证层次。

## 文件与复核点

- `input-sha256.json`：输入身份。
- `global_ctrl_receive.asm`、`main.asm`：全局协议、启动及AIDL。
- `ctrl_receive_process.asm`、`ctrl_iface_init.asm`：STATUS/ENABLE及socket命名。
- `hostapd_remove_iface.asm`、`interface_deinit_free.asm`、`deinit_driver.asm`：删除顺序与共享对象清理。
- `nl80211_deinit_ap.asm`、`driver_deinit.asm`、`remove-xrefs.json`：REMOVE_LINK存在及不能混淆的deinit路径。
- 上轮`work/ap-mlo-backend-20261023/hostapd/hostapd_add_iface.asm`与`hostapd_driver_init.asm`：ADD模型和MLD匹配。

所有问题状态：全局语法/启动配置已回答；同名socket/MLD归组已回答；live reuse在协议层有路但设备访问和ownership待确认；独立daemon无可证实隔离方案；逐link恢复路径部分回答、实际接受/恢复未验证。
