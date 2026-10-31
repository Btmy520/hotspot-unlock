# App 1.5.0：Root MLO 与热点链路诊断

日期：2026-10-23。版本 `1.5.0` / code `7`，包名 `com.btmy.wifi7hotspot`、Rust CLI `wifi7core` 与项目目录保持不变。本轮继续独立 App 开发，新增实际来源的只读诊断，不包含 HBS/AP MLO 控制、Magisk 模块或系统热点页面修改。

## 本轮解决的问题

旧版“功能检测”的 `softap_mlo` 来自通用 `get-wifi-supported-features` 中的功能位；它不等于专用 `get-softap-supported-features` 的热点入口声明。旧链路卡只提供 `iw dev` AP 接口观察，缺少标准接口版本和具体查询失败原因。

1.5.0 将原手动链路卡升级为“MLO / 热点链路诊断”，分开显示：

1. 系统热点声明：专用热点 MLO token、当前资源缓存中的最大 MLD 数及桥接开关。
2. 标准接口信息：IWifi、IHostapd 的实际稳定 AIDL 接口版本，各自读取结果；标准 Wi-Fi MLO 创建入口的已知版本条件。
3. 当前 AP 接口快照：仅 AP 角色接口数和实际可读到的频率、信道、宽度、中心频率；缺值保持未知。

通用能力卡明确将原 MLO 字段标为通用 Wi-Fi 特性位。现有 `capabilities` / `links` CLI 和 JSON 协议保持兼容；新命令有独立 schema，不将历史卡片的旧值拼成新的即时报告。

## 实现与界面边界

```sh
wifi7core mlo-diagnostics --json
wifi7core --lang en mlo-diagnostics --json --bridge-path /data/local/tmp/binderbridge.dex
```

Rust 先在实际执行通道确认 UID 0，再依次读取五个来源：热点功能、资源缓存、标准 Wi-Fi HAL、标准 hostapd HAL、`iw dev`。六条命令分别限制 4 秒与 1 秒结束宽限，App 读取期限 45 秒。一次命令失败不丢弃其他成功结果；超时、命令失败、服务不存在、权限拒绝、格式不符分别记录。合法的部分报告仍返回单个 JSON，命令退出 0 表示报告已生成，不代表 MLO 可用。

用户手动读取/复制，不新增周期性诊断。App 接受任何已确认 READY 且实际 UID 0 的执行通道，包括直接 Root 和 Root 模式 Shizuku；6 GHz 配置写入的既有直接 Root 门禁未改变。

新 `MloDiagnosticsPanel` 和纯状态类承担操作所有权，避免继续把诊断逻辑堆入 MainActivity。共享忙碌状态与热点控制、闲置保存、语言切换互斥；后台或身份变化使样本失效。Activity 销毁后回调先结束共享请求，再决定是否渲染，防止永久忙碌或重复查询。显示报告时间，复制只重建许可字段。

本报告各来源是一次请求中的顺序观察，不是同时拍摄的射频快照。AP 接口数不能代替 MLO link IDs；原 `iw dev` 解析器仍不解释嵌套 MLO link 行。本轮未新增共同 MLD、空口 Multi-Link element、客户端协商或 HBS 同时传输证据。

## HAL 只读实现

新 Binder 操作仅接收 `{ "op": "mlo_hal_status", "target": "wifi" | "hostapd" }`。多余/缺失/错误类型字段在访问后端前被拒绝；桥独立核验 `Process.myUid()==0`。

目标映射固定为 `android.hardware.wifi.IWifi/default` 和 `android.hardware.wifi.hostapd.IHostapd/default`。使用 `checkService`，不等待或启动懒加载服务；精确验证 descriptor 后，仅发送稳定 AIDL 的 `getInterfaceVersion` 元事务 `16777215`。检查事务成功、异常标头、恰好 4 字节正整数版本及无尾随数据，两个 Parcel 均在 finally 中释放。

桥不能接收任意服务、事务编号、启动或配置请求。异常仅返回固定状态，版本为 null；不导出异常消息或堆栈。Rust 再校验 schema、目标、UID、状态和值的对应关系，不把旧桥报错解释为版本 0 或硬件不支持。

标准 IWifi 版本至少 3 只满足已知标准 `usesMlo` 创建入口的版本前提，不能证明所有参数链、hostapd、固件或射频组合可用；较低版本也不能排除 OEM 扩展或回移。hostapd 版本仅作为观察，没有套用虚构的支持阈值。

资源缓存要求完整 Begin/End 边界，只提取精确的两个资源名。缺键返回 incomplete 并保留独立有效值；重复、类型错误、负数、溢出或截断返回无效，不使用 APK 默认值或修改 overlay。

## PHY120 真机结果

使用 USB ADB 上的实际 Root 运行最终打包 core/bridge；未打开 App 前台，未切换电脑 Wi-Fi，未启停热点或写入热点配置。

| 来源 | 本次结果 | 可以得出的结论 |
|---|---|---|
| 执行身份 | UID 0 | 有权限执行本轮只读诊断 |
| 专用热点 MLO token | not_reported，读取成功 | 系统当前未报告热点 MLO 入口 |
| 资源缓存 | max_mlds=0；bridged_supported=false | 当前读取值，不是永久硬件上限 |
| 标准 IWifi | observed，v1 | 未满足已知标准入口的 v3 版本条件 |
| 标准 IHostapd | observed，v1 | 接口元数据，不直接代表 MLO 支持情况 |
| AP 快照 | 一个 AP 接口；本次未提供信道/频宽字段 | 接口存在，参数保持未知 |
| AP MLO / HBS 运行 | unknown | 本诊断尚无直接运行/并发证据 |

临时验证程序仅在手机内存保存完整 SoftApConfiguration，执行新 CLI 后与重新读取的配置比较，结果相等；未输出配置内容。新诊断及 Android JSON 回归前后的闲置策略报告也完全一致。采样前后仍为开启、配置时长 -1、活动策略有效时长 2147483647 ms。

普通 ADB UID 2000 执行新 CLI 返回 root_required，所有受限字段为空；直接调用 bridge 也被 Root 门禁拒绝。Root 下多余字段或 null 目标分别返回 invalid_request，版本始终 null。最终标准 HAL 版本调用实际返回 1 / 1。

Root CLI 结果、非 Root 结果和五个共享模拟报告均在手机真实 org.json 中完成解析、许可字段导出和再解析。App 自身前台的 Root 授权、点击、布局和页面重建仍未操作，因此本结果不冒充完整 App 前台端到端验收。

## 验证

| 类别 | 结果 |
|---|---|
| Rust fmt / Clippy | 通过，Clippy --all-targets -- -D warnings |
| Rust 测试 | 161 lib + 2 main + 7 integration + 8 doctest = 178 通过 |
| 跨端协议 | 119 条实际 Java 测试 handler 响应；其中 87 条合法 UID 0 回包经 CLI 验证；5 个完整共享报告 |
| App 主机测试 | 1023 条断言，其中新增诊断 150 条 |
| Binder 主机测试 | 新 HAL 639 条 + 原闲置 1025 条；119 + 100 个独立 JSON 样本 |
| Android JSON | 新诊断 89、旧能力 37、旧链路 52、闲置 113，共 291 条断言 |
| 资源/构建 | 333 个中英文资源名与占位符一致；AAPT2、Java、D8、ARM64 构建通过 |
| 发布校验 | 既有签名身份不变，zipalign 通过，APK 内 core/dex 与最终构建哈希一致 |
| 体积 | ARM64 core 745296 字节，低于 800 KB；bridge 23528 字节；无新增依赖 |

既有 socket 单测在子代理沙箱不能绑定，主代理单独执行通过；它没有被删除或修改。Java 构建仍有既有 bootstrap、注解库提示，不宣称零警告。源码与独立跨端审阅均无阻断发现。

APK 693436 字节，SHA-256：

```text
aa685cbfe4a5701bf9191ca0a2b5a96771c86f011e2e88dedaa31c45a7b8850d
```

已通过 USB ADB + Root 包管理器覆盖安装并核对 `1.5.0` / code `7` 与安装 APK 哈希；默认 core/bridge 和 APK 内资产一致，部署后的诊断报告与测试结果一致。未拉起前台界面，热点配置和闲置策略保持不变。

## 后续工作

- 前台语言/布局、读取复制、后台失效及页面重建验收；上一版有客户端时的闲置计时场景仍待验证。
- 继续定位当前固件能接收两条独立 AP link 并创建共同 MLD 的标准或 OEM/native 后端；不把 STA MLO 控制当作 AP 控制。
- 有明确可调用后端及失败恢复方案之后，再开展受控 AP MLO 实验；HBS 同时传输与吞吐继续各自验收。

本轮源码按底层完整协议、App 接入、发布文档分提交，保留既有 1.4.0 与开发基线历史。设备临时测试类、缓存、scratch 和 APK 不进入 Git；跟踪的 core/dex 与源码对应。具体代码位置与完整补丁另附用户交付报告。
