# hotspot unlock：HBS 与 Magisk 系统热点集成可行性

日期：2026-10-22。对象：当前 USB 连接的 OPPO PHY120，Android 16，当前固件尾号 `U.46095f9-20df54a-21294a2`。

## 结论

**Magisk 模块部署可行；向原生热点页加入入口、进一步整合控件在技术上可行，但需要适配当前 ColorOS。真正的双 5 GHz HBS/AP MLO 热点尚未实现，当前证据支持继续研究，不能承诺安装模块即可开启。5+6 GHz 还受当前未暴露 6 GHz 信道的限制。**

本轮对手机只做身份、能力、版本和文件哈希读取。没有安装模块、修改热点配置、切换国家码、重启服务或进行射频实验。Root 已实际验证，分析没有沿用“可能未 Root”的假设。

| 目标 | 判断 | 主要条件 |
|---|---|---|
| 将现有 Rust core、Binder bridge 包装为 Magisk 模块 | 可实施 | 改造部署路径、版本握手及 Root 执行入口 |
| 在系统热点页增加高级设置入口 | 可实施，需版本适配与实测 | 定位 WirelessSettings 页面，准备兼容的 Java hook 方案 |
| 将频段、带宽、MLO 控件直接融入原生页面 | 有条件可实施 | 统一配置保存与状态反馈，处理系统控制器覆盖配置 |
| 手机作为双 5 GHz AP MLD，实际使用 HBS 多链路 | 有价值的研究方向，尚未打通 | 可调用的 AP MLD 后端、固件接受、客户端多链路及并发证据 |
| 5+6 GHz AP MLO | 当前多一层阻塞 | 先确认可用 6 GHz SAP 信道，再验证 AP MLO |
| 仅改资源布尔值或伪造能力位就完成 HBS | 没有依据 | 不能补齐 HAL、hostapd、驱动或固件的实际实现 |

## 1. HBS 与 MLO 的准确关系

MLO 是 IEEE 802.11be 的多链路机制。HBS（High Band Simultaneous）描述高通的高频并发能力；其 HBS Multi-Link 将高频并发与多链路结合。可以把它理解为一种高性能 MLO 实现方向，但不是 IEEE 中独立的“更高等级 MLO 协议”。

高通 FastConnect 7800 官方页面明确描述：使用多个 5 GHz 和/或 6 GHz 链路；没有 6 GHz 时，多条 5 GHz 链路可达到最高 4.3 Gbps PHY，5+6 GHz 最高 5.8 Gbps PHY。页面同时提到兼容 AP、240 MHz 聚合带宽与 4K QAM。这些是平台能力与理论 PHY 条件，不能推出本手机的 SKU、射频配置、固件和 **AP 角色** 都支持相同组合，也不能当作实际吞吐承诺。[1]

本项目的目标应定义为“手机创建共同 AP MLD 的高频多链路热点”，分别验证双 5 GHz 和 5+6 GHz。手机作为客户端支持 MLO、两个热点接口、两个 SSID、DBS 能力位以及两个信道，都不足以证明这个目标已经实现。

## 2. 当前实机证据

以下为本轮读取，优先级高于旧报告中的运行状态。

| 证据 | 当前结果 | 能说明什么 |
|---|---|---|
| `su -c id` | UID 0，`u:r:magisk:s0` | 确认真实 Root 执行身份 |
| Magisk / SELinux | 30.7（30700）/ Enforcing | 可以设计模块；Root 不自动消除 SELinux 与厂商服务限制 |
| SoftAP 功能列表 | 仅 ACS、WPA3 SAE | Root 查询仍未报告 SOFTAP_MLO、MULTIPLE_MLD_ON_SAP、BRIDGED_AP |
| 一般 Wi-Fi 功能 | 含 DUAL_BAND_SIMULTANEOUS | 不能单独证明 HBS、AP MLO 或双 5 GHz 并行 |
| Framework 资源 | bridged=false；max MLD=0 | 当前标准上层没有开放相应路径 |
| Root `iw phy` 接口组合 | `AP <= 2`、`total <= 2`、`#channels <= 2` | **积极线索：驱动报告两个 AP/两个信道的上界**；不编码具体频段对、共同 MLD、独立射频或是否时间复用 |
| Root `iw phy` 频率 | 仅列 2.4/5 GHz | 当前栈没有暴露 6 GHz；不能直接归因于永久硬件或 BDF/OTP 锁定 |
| EHT AP 区块 | 有标题，但 MCS/NSS 列表为零 | 标题本身不足以证明 EHT AP 或 MLO 可用 |
| 标准 IWifi / IHostapd 接口版本 | 1 / 1 | 当前标准路径不能使用要求 IWifi v3 的新式 `usesMlo` 创建入口 |
| Oplus Wi-Fi 接口版本 | 9 | 是另一套 OEM 接口，不能当作标准 Wi-Fi HAL v9 |
| 热点设置包 | `com.oplus.wirelesssettings`，16.13.11 | 应优先在该包定位 UI 集成点 |

标准接口版本来自已知只读的 `getInterfaceVersion` Binder 事务。hostapd 当前还映射了 `android.hardware.wifi.hostapd-V1-ndk.so`。版本与映射都不能排除 OEM 回移或私有扩展，也不证明某个 parser 分支已经执行。

当前 `service-wifi.jar`、`framework-wifi.jar` 与历史分析输入哈希匹配。匹配的 Framework 代码表明：`createApOrBridgedApIfaceWithParams(...usesMlo...)` 走 IWifi ≥3 分支；当前 v1 走旧入口。AP MLO 还受资源与功能位共同限制。旧记录曾出现 max MLD=2，本轮实际是 0，不能继承旧覆盖状态。

当前 hostapd、标准 Wi-Fi service 和 Oplus Wi-Fi service 均与已提取 OTA 文件哈希匹配。因此，旧文档“缺同构建 native 主程序”的结论已经过时。现在缺的是**接收参数、生成配置、创建 AP MLD、固件接受之间的完整证据链**。

已有离线材料包含 hostapd 的 `mld_ap`、`mld_addr`、link ID 等内容，以及驱动 `mlo_ap_vdev_attach`、SAP 并发检查和 `start 11be AP without mlo` 分支。它们支持进一步定位，但不是成功运行证明；驱动反汇编沿用历史材料，本轮没有重新匹配当前驱动模块哈希。

## 3. 为什么优先研究双 5 GHz

双 5 GHz 可以先避开当前 6 GHz 未暴露的问题，而且有高通官方技术方向和本机 AP×2 接口上界这两类线索。它仍需要独立链路身份、频率、带宽，以及共同 AP MLD。

当前标准 `SoftApConfiguration` 使用 band→channel 映射；两个 `band=2` 会合并，`setBands([2,2])` 无法表达两条不同的 5 GHz 链路。重复添加频段或恢复旧双频开关不能解决这个模型限制。需要找到能表达独立 link 的 OEM/native 后端。

低 5 GHz 160 MHz + 高 5 GHz 80 MHz 可以作为参数研究目标，须以设备当时允许的信道和并发约束为准。目前高 5 GHz 的 149～165 不构成完整的 160 MHz 块；低 5 GHz 160 MHz 还涉及当前 DFS/no-IR 条件，不能预设开得起来。不能预设每条链路都有独立 2SS，也不能把两条 PHY 数字相加当作吞吐或 HBS 证明。

## 4. Magisk 与原生界面的推荐实现

```text
独立 APK（保留现有包名）         原生热点页的可选插件
          │                          │
          └──── 统一配置与状态协议 ────┘
                          │
                 已授权的 Root 执行后端
                          │
               wifi7core → Binder / 厂商适配
                          │
               HAL → hostapd → 驱动 / 固件
```

### 第一阶段：模块托管已验证后端

保留 `com.btmy.wifi7hotspot`，显示名为 `hotspot unlock`；模块 ID 可用 `hotspot_unlock`。模块放置 core、bridge、版本清单和必要的初始化/清理逻辑。初版继续由 App 通过已授权 `su` 按需执行，不必立刻引入常驻 daemon。

现有 App 与 bridge 有 `/data/local/tmp` 路径假设，不能零修改直接打包。模块模式应使用 root 所有的版本目录，加入 App/core/bridge 协议版本握手，防止 APK assets 与模块二进制互相覆盖。任何将以 Root 运行的文件及父目录都不能允许 shell/普通 App 写入；持久状态与模块版本文件分开。

Magisk 的 systemless 部署和 `service.sh` 适合作为载体。启动阶段只做必要初始化，等待系统就绪，不默认打开热点。模块化不会自动获得平台签名或补齐无线能力。[2]

若后续需要持续状态或多个入口，再引入单一 Root 服务，提供有界的 `capabilities/status/apply/stop` 操作、调用者身份校验、变更串行化、配置快照和实际射频结果。不要提供任意 shell 字符串执行接口。

### 第二阶段：系统热点页先加入口

当前热点页面由 `com.oplus.wirelesssettings` 承载，已匹配离线 APK。建议先通过限定包名、版本和类签名的 hook 加入“hotspot unlock 高级设置”入口，打开现有 App；后端验证后再嵌入频段/带宽/链路选择器。

设备模块列表有 Zygisk Next 1.5.2，但没有看到 LSPosed 条目。这不构成对所有 hook 组件的完整排除，也不表示 Java hook 已可用。Zygisk Next 本身不等于 Java 方法 hook 框架；需要验证兼容 Android 16 的框架，或自行实现明确的注入方案。Zygisk 面向应用进程，也不会自动注入 init 启动的 native hostapd/HAL。[2]

已匹配的 Wi-Fi 6 控制器会在某些条件下关闭 11be，并可能重写 `SoftApConfiguration`。这是静态发现的冲突风险，没有声称本轮观察到它发生。嵌入控件时必须统一配置所有权、保存时机和运行状态；不能只改开关标题。

### 各类集成手段的边界

| 手段 | 适合用途 | 局限 |
|---|---|---|
| Magisk + companion App | 部署与 Root 控制 | 不自动变成系统设置页 |
| RRO | 已有字符串、布尔资源等覆盖 | 受 overlayable/策略约束；不能含 DEX 或新增代码处理器，不能创造 HAL 功能 [3] |
| 限定作用域的 UI hook | 增加入口、状态和控件 | 需适配 ColorOS 生命周期和类签名；OTA 后可能失效 |
| 将普通 APK 放入 priv-app | 预装分发与部分特权授权 | 不等于平台签名；纯 signature 权限与 shared UID 不会自动满足 |
| 重签名替换 WirelessSettings | 直接改包内容 | 目标使用 system shared UID，签名与系统依赖使其不适合作为首选 |
| Framework/native 修改 | 补齐已经定位的实际断点 | 必须精确匹配版本与 ABI；不应靠全局伪造能力、关闭 SELinux/签名校验或移植不匹配固件 |

插件失配时应退回独立 App；禁用/卸载只清理自身服务并恢复仍由本模块管理的变更，不覆盖用户后来修改的配置。系统关闭热点、飞行模式及温控等行为仍需正确同步。

## 5. Root 专用功能边界

当前生产代码已在 10 月 19 日删除旧 MLO/dual/bands 产品路径；6 GHz 保留直接 Root 门禁。应在此基础上新增明确的 AP MLO 模型，而不是把旧入口改名为 HBS。

6 GHz 与未来 MLO/HBS 均只对真实 Root 后端开放。UI 限制只是第一层；App 与系统设置插件均经认证的 Root 代理入口提交请求，core 与 bridge 客户端在写配置前核验自身实际 UID 0，并校验能力和请求参数。系统 UID 1000 不等于 Root；系统 Wi-Fi 服务、HAL 和 hostapd 保持原有运行身份。

Root 是权限条件，SAP 可用信道是能力条件；两者分别检查。保留 6 GHz 当前“写入前校验”的行为。状态要区分：未知/支持/配置中/运行中/已验证，并分别报告单链路 EHT、普通双 AP、AP MLD、实际高频并发，不能以一次 API 返回成功点亮“HBS 已启用”。

## 6. 后续工程顺序与验收

1. **闭合 native 参数链。** 用已匹配的 hostapd 和服务 ELF，定位 AIDL v1 接收结构、配置生成和 AP MLD/link 创建；并调查 OEM v9 是否提供 AP 扩展。优先回答“谁能接收两条独立 5 GHz link 并创建共同 MLD”。不要以 STA `setMloMode` 代替 AP 后端。
2. **完成模块部署与只读能力协议。** 复用当前 core/bridge，处理版本、路径和真实执行身份；正常单 AP 功能作为回归基线。此阶段可以与 native 研究并行。
3. **后端存在后再做受控双 5 GHz 实验。** 预先记录配置与接口状态，确定失败恢复路径，再验证 AP MLD 创建、客户端协商和链路数据面。
4. **依证据开放产品控件。** 先系统页入口，再完整控件；6 GHz 独立推进，不以双 5 GHz 进展代替 6 GHz 能力验证。

验收至少包括：共同 AP MLD 与无线帧 Multi-Link element、客户端协商的 link IDs、每链路实际流量。若声称 HBS/同时并发，还须进一步取得能区分 MCC 时间切换的并发证据，例如可关联的射频/固件遥测或同步观测。两个接口、两条速率、同一时间段内两个累计计数都不能单独排除时间复用。实际吞吐最后独立测量。

## 7. 证据范围与复核位置

- 本轮只读记录：本聊天 `work/hbs-feasibility/device/`。核心文件：`root.stdout`、`root-manager.stdout`、`root-features.stdout`、`resources.stdout`、`phy.stdout`、`hal-versions.stdout`、`native-hashes.stdout`、`framework-hashes.stdout`、`ui-hashes.stdout`。操作清单保存在同目录 JSON。
- 已有 native 材料：`/home/btmy520/Documents/Codex/2026-10-12/new-chat/work/full-ota-analysis/`。
- Framework/驱动历史分析：同一历史聊天的 `work/native-mlo-24g5g-20261012/analysis/`。
- 当前版本设置包分析：同一历史聊天的 `work/ota-native-research/`。其索引中部分 caller 是未验证候选，不当作完整调用图。
- 项目依据：`docs/CONTRIBUTING.md`、`docs/ARCHITECTURE.md`、`docs/tasks/reports/REPORT-ROOT-6G-GATE-MLO-REMOVAL-20261019.md`、`REPORT-6GHZ-CHANNELS-STARTUP-20261019.md`、`PLAN-DUAL-5G-MLO-SCHEME.md` 等，以及当前源码。
- 已读取项目内 28 份自有 Markdown。历史实验授权和旧报告结论均未当作本轮自动安装/试验的依据。
- 使用了 reverse-engineer-anything 技能的证据与边界原则；本轮没有可用 REA MCP/CLI，未安装或修复工具。方法为现有离线分析复核、文件哈希匹配及只读设备查询，不是新增 REA 反编译或动态命中证明。

### 官方来源

1. [Qualcomm FastConnect 7800](https://www.qualcomm.com/wi-fi/products/fastconnect/fastconnect-7800)：本轮通过浏览器读取已渲染正文；HBS、多 5 GHz 链路、PHY 峰值与兼容 AP 条件。
2. [Magisk Developer Guides](https://topjohnwu.github.io/Magisk/guides.html)：模块结构、启动脚本和 Zygisk。
3. [AOSP Runtime Resource Overlays](https://source.android.com/docs/core/runtime/rros)：RRO 能力与代码/策略限制。

本报告给出实施方向和当前证据边界，不将静态代码存在、模块可安装与真实射频功能成功混为一谈。
