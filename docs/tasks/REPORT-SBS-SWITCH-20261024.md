# SBS 单键加载与恢复实测

日期：2026-10-24。分支 `dev`，产品仍为 1.9.0/code12，core 799480/800000 字节。本轮只新增独立研究工具及证据，不增加 App 开关、不发布 APK。

## 结论与证据层级

**Root 实机已完成当前 PSOC 配置 `enable_sbs: 0 → 1 → 0`。** 普通系统 Wi-Fi 开关没有触发配置重读；临时挂载候选后完整卸载/加载同一原厂驱动，才能在本次试验中读到 1。撤销挂载后再次完整重载，已读回 0。

| 检查阶段 | 当前 enable_sbs | 当前 SCC | 结论 |
| --- | ---: | ---: | --- |
| 初始基线 | 0 | 3 | 与实际 persist INI 一致 |
| 仅挂载候选 | 0 | 3 | 文件视图改变不改变已加载缓存 |
| 普通 Wi-Fi disabled/enabled | 0 | 3 | 未观察到重读；三个生命周期入口计数均 0 |
| 原配置完整模块重载 | 0 | 3 | 原厂无参数加载可恢复，参数校验一致 |
| 候选挂载 + 完整模块重载 | **1** | 3 | 单键进入当前 PSOC cfg store |
| 撤销挂载 + 完整模块重载 | **0** | 3 | 原配置读回完成 |

有效 policy、固件 SBS bit26、双高频射频并发、共同 AP MLD、客户端 MLO 与吞吐均未验证。本轮成功只限于配置加载/恢复，不能写成 SBS/HBS/MLO 已开启。

## 已找到的配置来源

- `/odm/vendor/etc/wifi/WCNSS_qcom_cfg.ini` 是厂商默认来源；脚本复制到 `/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini`。
- 两者 14048 字节、SHA-256 `015879dc234594e7c2ea2cb8ec7fa58e2f1cdd909dc8c2b651414fd10e67e4d7`，第 386 行为 `enable_sbs=0`，第 23 行 SCC=3。
- `hdd_context_create → cfg_parse("wlan/WCNSS_qcom_cfg.ini") → qdf_ini_parse → qdf_file_read → firmware_request_nowarn`；ueventd 搜索根包含 `/mnt/vendor/persist/`。
- 当前 kiwi_v2 目录下的另一份 INI 缺少 SBS，不能代表完整加载来源。此前“0 的来源未知”由本轮实际路径与单变量读回证据推进；没有采集加载器打开绝对路径的追踪，不能据此宣称穷尽全部搜索顺序。

候选只改一个现有 ASCII 字节，保留 `OplusVersion`、`END` 和其余全部字节。候选 SHA-256 `979f7c7abd766510e50ff042b73905d8337865a573c745ecf58e5f7f7d63753f`。以临时文件 bind 覆盖目标视图，底层原文件未重写。

```diff
-enable_sbs=0
+enable_sbs=1
```

静态链复用已有同构建 ELF/Capstone 材料，属于普通本地静态分析，不是 REA Evidence。模块 SHA-256 为 `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`，Build ID `1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`。

## 从浅入深的实际执行与纠错

1. 首次前置检查失败：`cmd wifi status` 的输出直接重定向到 Root 私有目录文件时返回 2，内容为 Binder `Failed transaction`。同设备对照，先用管道捕获再写文件可返回 0。修复后保留真实退出码；没有把错误当成合法 Wi-Fi 状态。此次未挂载或切 Wi-Fi，残留私有目录已精确清理。
2. 普通开关试验：Root 私有候选 bind 后 disabled/enabled 一次，live 仍为 0。三个固定无参数探针 `hdd_context_create`、`cfg_parse`、`ucfg_policy_mgr_psoc_open` 均为 0，8 CPU 共 24 项 loss counters 为 0，采集状态完整。没有重读证据，不判定硬件不支持。
3. 更深一级：厂商 `wifiDriverReload` 的脚本就是 `rmmod qca_cld3_kiwi_v2`、`insmod vendor/lib/modules/qca_cld3_kiwi_v2.ko`。研究工具使用同一文件，补齐逐步校验和恢复；未调用该属性服务或更改其属性，未用 FORCE_DISABLE 或强制卸载。
4. 第一次模块基线试验带显式原参数加载，卸载成功但 insmod 返回 `Try again`，自动恢复也失败。候选尚未挂载。立即改用厂商原样的**无参数 insmod** 恢复成功，Wi-Fi enabled，cfg SBS0/SCC3，所有模块参数与原基线一致。具体哪个参数/回调造成 EAGAIN 未定位，不将假设写成定论。
5. 第二次无参数基线试验完成卸载/加载，但在后续启用/等待阶段退出；自动恢复成功，未挂载候选。当时日志被恢复步骤覆盖，不能确定具体失败调用，也不能断言只是 8 秒过短。
6. 加入独立失败阶段日志，将状态等待上限从 8 秒调为 20 秒后，完整原配置基线、候选、恢复三次重载全部成功，最终读数 0→1→0。没有继续重复试验或扩展到其他开关。

主机还修复了“空 reader JSON 导致提前放弃收集”的问题：保留 invalid 标记，继续收集恢复证据。最终整理的 runner 区分试验成功、恢复成功和私有目录删除；远端试验失败即使恢复成功，CLI 也返回失败。整理版本只做主机验证，未为代码排版重构再次触发无线重载。

## 恢复及实际影响

- 最终模块 `live`、refcount0，模块参数与原值一致；Wi-Fi enabled/not connected，wlan0 为 managed，无 AP/hostapd。
- 原 INI 哈希、size、owner/mode、SELinux label 与可比基线一致；原文件的写入操作从未执行。
- 保存热点配置、用户 checkpoint 内容及元数据、厂商属性、国家 CN、SELinux Enforcing、产品 core/dex 均保持。
- 用户旧 checkpoint 在试验前就 `configuration_match=false`，未覆盖、删除或恢复这个旧快照。
- 自有 bind、探针、trace 实例和本轮私有 stage 全部清理，原系统 trace 实例保留，无全局 debugfs 挂载。
- **接口原始状态不完全相同**：模块重建改变 wiphy/ifindex/MAC；p2p0 从采样前的 managed 变为 P2P-device，wlan0 保持 managed，wifi-aware0 保持 NAN。未人为改回 p2p0。原始 preservation 比较因此返回失败，保留 `interfaces_equal=false`；本轮不能声称接口逐字节恢复。
- 模块重载会短暂中断 Wi-Fi。本轮没有 STA 连接和活动热点，未重启手机。超时仅限制用户态等待，不能保证取消内核 D 状态或任何失败下必然恢复；首次自动恢复失败已如实记录。

## 代码、验证与限制

工具位于 `tools/research/phy120-mlo/sbs-switch/`：单变量候选、Root 私有部署、完整性门禁、普通开关探针、同模块重载、原配置读回与精确清理。依赖上轮 policy-reader；正式 Rust/Java 源码未改，产品体积不变。原始 INI、MAC、命令双流只留本地 private，入仓及交付仅白名单结果。

11 项原候选/trace 主机测试通过，另外 6 项卸载失败路径模拟通过。整理版 26 项主机测试在普通与 `python -O` 模式均通过，Python 与两份 shell 语法检查通过；实际设备验收来自上述执行版脚本。没有将静态审查或 mock 当作实机恢复证明，也没有重新运行无关产品回归。

## 未实现、技术难点与下一轮

| 未实现项 | 当前难点 | 下一步最小验收 |
| --- | --- | --- |
| 有效 SBS/固件能力 | `enable_sbs=1` 只允许复制固件初始 bit26，不会强行置位 | 在同一受控加载窗口读取有效 policy 和固件初始/当前 SBS 位；值未知就保留未知 |
| 不同高频链路并发 | SCC 仍为 3，上一轮已实测第二 AP 被改回同频 | 先确认 SBS 有效；再单独测试 SCC 策略，不能同时改多个变量 |
| 共同 AP MLD | 已知第二 START_AP link1 仍映射旧 vdev/SAP link0 | 策略问题闭合后再验证不同 vdev 加入同一 MLD 的创建/销毁路径 |
| App 控制入口 | 配置重载仍是会中断 Wi-Fi 的研究操作，失败恢复不能保证 | 研究验收完成后才接入 Root-only App；同时解决旧 Root runtime 位于 shell 可替换目录的问题 |

按用户本轮最新顺序，下一轮**先验证有效 SBS/固件位**，再决定是否继续 SCC；不先扩展 Magisk、系统 UI、6 GHz 或重复全面驱动审计。结束前复读本报告、执行日志、测试、项目状态和 Git，保留已有五个 Windows 暂存删除与 scratch。
