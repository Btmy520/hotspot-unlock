# 1.8.1：原版后端对照与 WPA2 映射修复（2026-10-24）

## 本轮结论

已完成五组 Root 真机热点配置后端对照，并修复一个真实的历史软件缺陷：`--sec wpa2` 原先发送 Android 安全类型 2（WPA2/WPA3 过渡模式），现在发送 1（纯 WPA2-PSK）。错误在接手前实现与当前版本中均存在，不是 1.8.0 新增回归。

1.8.1 / code 11 已通过 ADB + Root 安装，部署 core 与 APK 内资产哈希一致，原版共存包 1.0.0 / code 1 的 APK 保持不变。电脑未发现目标网络，所有五组均未建立关联或获得 Wi-Fi DHCP 地址；**不能宣称本轮修复了电脑连接问题**。

## 范围与方法

两版本真实 Binder DEX 均由 UID 0 运行，同一手机、原配置、SSID/口令；每组结束停止热点，恢复完整 SoftApConfiguration Parcel 并逐字节读回。基线热点关闭。原版 bridge 来自用户选定的原始 APK 资产，当前 bridge 来自已安装 1.8.0，二者均未经本轮修改。

这是 **直接配置后端对照**，没有通过原版 Shizuku UI 或完整 core apply 流程。旧 core 会隐式修改多个防休眠 settings/overlay 和厂商 routine；本轮先隔离这些副作用。当前完整 core 另有信道修正与运行值验证，本次直接 bridge 不包含该步骤。不能把这些结果推广为两个 App 完整流程的等价验收。

电脑使用独立内存 NetworkManager profile（随机 UUID、禁止自动连接、不设置默认路由、不采用热点 DNS、IPv6 关闭）。密码经 0600 passwd-file 提供，未放入命令参数；每次只清理自建 profile。USB 共享网络的默认路由前后保持。

## 实测结果

所有请求均使用 5 GHz、AX 开启、BE 关闭。20 MHz 直接请求主信道 36；80 MHz 使用 channel=0、ACS 候选 [36]。

| 后端/安全类型 | 实际主信道/频宽 | 手机 Framework 与内核 | 电脑扫描 | 关联/DHCP |
|---|---|---|---|---|
| 原版 / SAE(3) / 80 MHz | 44 / 80 MHz | 一致，运行 | 未发现目标 | 未建立 |
| 当前 / SAE(3) / 80 MHz | 161 / 80 MHz | 一致，运行 | 未发现目标 | 未建立 |
| 原版 / SAE(3) / 20 MHz | 36 / 20 MHz | 一致，运行 | 未发现目标 | 未建立 |
| 当前 / SAE(3) / 20 MHz | 36 / 20 MHz | 一致，运行 | 未发现目标 | 未建立 |
| 当前 / PSK(1) / 20 MHz | 36 / 20 MHz | 一致，运行 | 未发现目标 | 未建立 |

80 MHz 两组未落到相同实际信道，且系统修改了厂商 band 属性，因此不能由它们判定版本回归。固定 36/20 MHz 两组未出现旧后端可发现、新后端不可发现的差异；这只排除了该测试条件下的差异，不能证明所有参数下没有回归。

扫描返回正常并能列出其他网络，目标 SSID 未出现；NetworkManager 激活返回 4，错误为 “The Wi-Fi network could not be found”。SSID 与私密配置值在内存中核对一致。当前证据停在**发现网络阶段**，没有足够证据认定密码、SAE 握手或 DHCP 故障；没有测量吞吐，也没有修改电脑驱动。

纯 WPA2 组的真实 saved security=1。旧 1.8.0 core 将其读成 null；本轮编译的 core 在同一活动热点上读成 `wpa2`，频率 5180 MHz、宽度 20 MHz。结合独立 SDK 常量、真机反射常量与 Rust payload 测试，证实修复的发送和读回契约。未通过完整 App 按钮再次应用。

## 产品改动

- `rust/wifi7core/src/domain/security.rs`：纯 WPA2=1；2、未知类型返回 None，避免误报 PSK。不新增可写混合模式，混合模式的明确显示仍可后续扩展。
- `rust/wifi7core/src/orchestrator/payload.rs`：增加 WPA2 JSON security=1 回归。
- `rust/wifi7core/src/status.rs` 和两个脱敏 fixture：区分真实 PSK 字段与过渡模式字段；后者来自同机基线 dumpsys 中历史配置，只用于数字解码，不作为当前运行证据。
- `MainActivity.java` 和双语资源：未知/null/未建模安全类型显示“未知 / 尚未确认安全类型”，不再默认显示混合模式。aapt 生成的 R.java 同步。
- `SecurityPlatformContractTest.java`、`scripts/test-security-contract.sh`：独立对照 bundled Android SDK 常量，需与 Rust/真机检查组合解释。
- `main.rs`：合并等价 help 字符串并缩短冗余说明，命令、参数、别名、默认值、校验和 Root/只读边界不变。
- `build.sh`：编译后、复制资产前强制检查原有 800000 字节预算。core=799560，余量440，未提高预算。尝试过的 enum repr/数字解析器体积实验没有进入最终代码。
- `build.sh`、`app/build.gradle`、core 资产：发布 1.8.1/code11。

## 检查与恢复

最终 Rust 238 项测试（含 doctest）全部通过，fmt 与 Clippy -D warnings 通过；18 个主机脚本通过；中英资源与 R.string 各451项一致。APK构建/签名通过，javac保留原有deprecated/bootstrap警告。临时恢复记录20项主机断言、NetworkManager控制器7项mock通过。没有新增前台视觉/点击验收，也没有新跑 Android JSON Runtime 测试；Java Binder 产品代码未变。

新 APK SHA256 `f405b5b72b264c06ed80191c86d9ff474e688aca5197e2dd9a061a2f1fc29694`。
新 core SHA256 `d32dd172d615874df6e556194ebda9c59cfe4b86f1f17754a5f01cdf8b5fc438`。
当前 bridge SHA256 `7252ebef6fd224827ab6fdba967dc6533902d9815bc7d333c7d0448fa89035b2`。

每组均验证原始完整配置恢复；最终热点关闭、无 AP 接口，用户既有 checkpoint 的内容/身份/权限/mtime 保持。相关 settings 与 overlay 有效缓存值前后相同；没有声称验证 overlay 内部 override 来源。国家码 CN、SELinux Enforcing 保持。

框架启停额外把 `oplus.softap.band` 从 `5Gband1orband4` 改成 `5Gband4`。本轮结束前，在原配置匹配且热点关闭时恢复该属性，并复读原值；`oplus.softap5g.channel.bandwidth=default` 保持。此项恢复已完成，不等于证明所有未观测固件内部状态相同。

临时 Root 私有备份、候选、凭据、DEX、安装 staging 全部删除；电脑自建 profile 和密码文件全部清理。当前产品 core 更新为发布版本是预期保留变化。

临时 helper 使用同 boot/build、Root 私密记录、严格 Parcel 往返和候选完整字节比较。它只序列化自己的操作，不提供 Framework CAS；candidate 是受控调用后的记录，不是独占所有权证明。工具不是产品事务系统或断电自动恢复方案。导出控制脚本最后把本机序列号改为环境变量，未重新执行整轮真机实验；最终导出源码做语法检查。

## Git 与交付

分支 dev。提交按修复、体积/构建门禁、发布、实验记录分开。开发过程中出现本轮之外已暂存的五个 Windows 脚本删除，采用精确路径提交保留它们的暂存状态；原 scratch/ 保留。

最终交付目录：`/home/btmy520/Documents/Codex/2026-10-22/new-chat/outputs/`，含 APK、报告、准确代码摘录/位置、二进制完整补丁、按提交补丁、验证JSON及脱敏实验工具/结果。排除原始 Wi-Fi 日志、真实SSID/口令/MAC/设备序列号、完整配置/用户checkpoint和签名私钥。

## 下一轮

优先定位“发现网络”阶段：在同一有界实验窗口对照手机 AP 广播参数与电脑底层扫描、NetworkManager 可见结果，区分射频/驱动扫描过滤与上层展示。软件侧补齐请求参数、实际参数、安全类型和失败阶段的可读诊断，再开展包含真实 core 信道修正步骤的完整流程对照；先准备可恢复的厂商属性/settings/overlay处理。暂不更改电脑驱动，不把未进入认证阶段的错误称为握手根因。MLO/HBS仍未实现。
