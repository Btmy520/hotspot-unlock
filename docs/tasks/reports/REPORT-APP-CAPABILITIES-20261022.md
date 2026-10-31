# hotspot unlock 1.1.0：App 第一阶段开发与验证

日期：2026-10-22。已增量写回原项目 `/home/btmy520/RustroverProjects/wifi7hotspot`，保留原有未提交开发内容，包名保持 `com.btmy.wifi7hotspot`。

## 已完成功能

- App 增加手动“功能检测”和“复制诊断”卡片，不进行周期性能力查询。
- 检测实际执行UID、标准AP MLO/桥接热点/DBS功能报告、驱动双AP双信道线索，以及Root下20MHz基线的6GHz SAP可用主信道。
- “已报告”“未报告”“未知”“需要Root”分别呈现；查询失败不会显示为硬件不支持。
- 明确HBS/AP MLO控制后端尚未实现；两个AP、DBS及能力报告不代表多链路已运行。
- 检测与热点操作串行，检测前部署当前APK的core/bridge；后台或权限切换使旧报告失效。
- 用户点击后复制白名单JSON和检测时间；不复制SSID、密码、MAC、序列号或原始命令日志。
- 原有6GHz Root门禁和设备信道校验保持；诊断的20MHz信道列表不能替代实际选定带宽的启动验证。

Rust 新增命令：`wifi7core capabilities --json [--bridge-path PATH]`。协议版本为1，身份失败即停止后续查询，非Root不查驱动与6GHz；每条命令有4秒超时和1秒终止宽限，解析前拒绝超过64KiB的输出。捕获层沿用现有执行器，64KiB不是捕获阶段的硬内存限制。6GHz查询不回退到完整dumpsys。

## 验证结果

| 检查 | 结果 |
|---|---|
| Rust fmt / Clippy -D warnings | 通过 |
| Rust 单测 | 112通过 |
| Rust doctest | 8通过 |
| Java 权限/会话断言 | 54通过 |
| Java 状态卡片断言 | 22通过 |
| Java 频段/信道显示断言 | 264通过 |
| Java 新增能力模型/生命周期断言 | 54通过 |
| ARM64 release 与APK构建 | 通过 |
| APK签名、对齐与内嵌core/bridge一致性 | 通过 |
| 中英文应用显示名 | hotspot unlock |
| 版本 | 1.1.0，versionCode 2 |
| core体积 | 684200字节，低于800KB预算；未新增生产依赖 |
| 写回前后哈希检查 | 27个变更路径全部通过 |
| 新增能力诊断的独立静态审查 | 未发现阻止合入的实质问题；非全量安全审计 |

APK SHA256：`9be9a3b89cb99c3d3d758354c76650db41efee5cad821c88d43bee7fc5704caf`。

## 实机验证与安装

设备为 OPPO PHY120 / Android 16 / Magisk 30.7，SELinux Enforcing。USB ADB 已恢复，并按用户要求建立经过认证的无线 ADB；没有关闭 ADB 认证。本轮未启动、停止或重配热点。

| 实机检查 | 结果 |
|---|---|
| Root 执行身份 | UID 0 |
| 标准 DBS 能力 | reported |
| 驱动双 AP / 双信道线索 | reported；不代表 HBS 或 MLO 已运行 |
| 标准 SoftAP MLO / bridged AP | not_reported；不等于证明硬件不支持 |
| 6 GHz SAP 只读诊断 | unknown；直接 Binder API 返回 `{"unsupported":true}`，本诊断不采用完整 dumpsys 回退 |
| 非 Root（UID 2000） | 驱动、6 GHz 均返回 root_required，符合门禁 |
| Android 实际运行时 JSON 测试 | 37 条断言通过 |
| APK 安装 | USB ADB 推送后经 `su -c pm install -r` 返回 Success；pm path 和 dumpsys 确认 1.1.0 / versionCode 2 |
| App 界面验收 | 用户安装后反馈“我已自己验证成功”；未逐项说明测试范围，代理未完成权限选择、复制及后台失效的独立 UI 复核 |

普通 USB `adb install -r` 返回 `Failure [-99]`（退出码 1）；ColorOS 安装器此前显示 “A high-risk virus has been detected. The system has prohibited this installation”。后续 Root 包管理器安装成功，没有更改安全验证设置。安装成功不代表风险提示已消除，提示根因仍未知。

APK 签名验证仅确认签名结构有效；当前构建使用公共 debug 签名，不是发布来源认证。新增诊断的静态审查不代替完整安全审计。审查还记录了既有无线 ADB watchdog 自动启用端口、共享临时目录执行文件等发布前整改项；本轮没有把这些问题归因为厂商判毒原因。

用户已确认安装后自行验证成功；功能级自动化测试、core 实机检测与用户验收范围分别记录，不扩大推断。本阶段尚未验证 HBS、MLO 或 6 GHz 实际发射。

## 后续顺序

详见 [App渐进开发计划](../designs/PLAN-APP-CAPABILITIES-20261022.md)。能力诊断已完成 core 实机验证并收到用户安装后验收成功反馈；下一阶段针对可用 AP 角色接口补链路状态，继续补充 UI 逐项回归。双5GHz HBS属于高难度底层阶段，需要先闭合hostapd/HAL/驱动/固件参数链，之后才增加可执行控件。Magisk模块与原生系统设置集成留到后续阶段。

日志、增量哈希和写入前备份保存在本聊天 `work/app-stage1/`。当前项目APK与本报告链接的1.1.0产物一致。
