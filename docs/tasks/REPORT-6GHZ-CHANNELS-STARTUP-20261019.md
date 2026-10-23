# 6 GHz 信道补全与 Root 启动测试报告

日期：2026-10-19。范围：用户已确认的标准信道补全、查询兼容修复、新版部署及 Root 启动测试。

## 实测结论

**本次 Root 启动请求失败，未进入 6 GHz 发射阶段。** 软件修改与安装完成，但连接的 PHY120 当前仍未提供可用 6 GHz 热点信道。

旧版直接调用 `getUsableChannels(SAP)` 抛出 `UnsupportedOperationException`。新版识别这个明确的不支持响应，并读取当前 `mCurrentSoftApCapability`；四份当前能力快照一致，6 GHz 列表为空，驱动国家码为 CN。这个空列表是兼容查询后的设备结果，不再把接口异常当成空列表。

这不能证明硬件永久不支持 6 GHz，也未定位到具体 HAL、固件、地区策略或驱动限制；补全软件信道表并未改变这些设备能力。

## 已完成修改

- 常规 20 MHz 主信道补全为 `1、5、9……233`，59 个；另外支持特殊信道 2 的 5935 MHz 映射。
- 40 MHz 排除无法组成完整块的尾部信道 233；80/160/320 MHz 仅使用完整块内的主信道。320 MHz 支持相差 160 MHz 的两套信道化布局。
- 实际候选还须与设备当前 SAP 能力取交集，同一完整宽信道块内的所有 20 MHz 子信道均须可用。不会把静态表全部显示成手机已支持的信道。
- PSC 仅标记真正的首选扫描信道，普通主信道不再统一标为 PSC；特殊信道 2 显示 5935 MHz。
- Binder 成功响应仍兼容频率数组；仅目标方法缺失或实际抛出 `UnsupportedOperationException` 时返回 `{"unsupported":true}`。
- 核心仅对上述明确响应启用当前热点能力回退；不使用 Scanner 结果或历史事件。缺字段、格式错误、当前快照冲突及未知驱动国家码均失败；权限错误不触发回退。
- 6 GHz 自动 ACS 载荷保留经过设备过滤的候选范围；明确主信道继续明确传递。
- 界面分别提示“设备没有可用热点信道”和“查询失败”；两种情况下均禁用信道选择，查询失败还会清除过期缓存。
- 直接 Root 通道、READY、实际 UID 0 的界面门禁保持不变；核心和 Binder 的非 Root 写入拦截也保留。

## 已安装版本的信道模型核对

下面是标准模型数量，不是该手机可发射数量。

| 频宽 | 标准模型候选主信道数 | 边界 |
|---|---:|---|
| 20 MHz | 60 | 59 个常规主信道 1～233，加特殊信道 2 |
| 40 MHz | 58 | 常规主信道 1～229 |
| 80 MHz | 56 | 常规主信道 1～221 |
| 160 MHz | 56 | 常规主信道 1～221 |
| 320 MHz | 56 | 常规主信道 1～221，两套布局的并集 |

这些数量已通过手机上安装的 `wifi7core channels --json --band 6g --width ...` 核对。

## Root 真机测试

通过 USB ADB 调用手机 KSU Root，实际 UID 为 0。完整热点配置已事先备份；测试前运行状态为 5805 MHz／主信道 161／80 MHz。

| 操作 | 实际结果 |
|---|---|
| Root Binder 查询 6 GHz | 返回明确的 `{"unsupported":true}` |
| Root 设备信道查询，20/40/80/160/320 MHz | 均成功执行，退出码 0，兼容回退结果均为 `[]` |
| Root 6 GHz／20 MHz／自动信道／WPA3／Wi-Fi 7 启动请求 | 退出码 1，配置写入前拒绝，无可用 SAP 信道 |
| Shell UID 2000 调用核心 6 GHz 启动 | 拒绝，需要 Root |
| Shell UID 2000 直接调用 Binder 6 GHz apply | 拒绝，需要 Root |
| 5 GHz／80 MHz 原有设备能力查询 | 正常，返回 36、40、44、48、149、153、157、161 |
| App Root 界面，选择 6 GHz／20 MHz | 显示设备无可用信道，信道下拉框禁用 |

实际启动命令：

```sh
su -c '/data/local/tmp/wifi7core apply --band 6g --width 20 --channel 0 --sec wpa3 --be true --lang zh'
```

关键错误：

```text
No usable SAP channels for this band/width / 当前频段和带宽没有可用热点信道，未修改热点
```

由于所有频宽均无设备可用信道，未继续提交更高频宽的启动请求，未绕过校验向系统强塞理论信道。启动请求通过命令行执行完整 App 共用核心流水线；本轮没有点击界面的 Apply，也没有证明 6 GHz 空口广播、客户端扫描或连接成功。

## 配置和网络核对

测试前后完整 SoftApConfiguration Parcel 逐字节一致；运行状态仍为 5805 MHz／161／80 MHz。厂商属性、国家码 CN、SELinux Enforcing、USB `rndis,adb` 均与测试前一致，无须执行配置恢复。未修改国家码、驱动或注入信道。

App 最终留在 Root UID 0，界面草稿为 5 GHz／80 MHz。只清理本轮专用设备 helper、Parcel 和 XML；原有热点和正式 core／Binder 部署保留。

## 代码规范与质量检查

- Rust：101 个单元测试、8 个 doctest 通过；Clippy 全 targets 且 `-D warnings` 通过；rustfmt 和 `git diff --check` 通过。
- Java：54 项权限/会话、22 项实时卡片、264 项频率显示/PSC 分类断言通过，共 340 项。
- ARM64 release 与 APK 构建、对齐、签名校验通过；安装 APK、部署 core 和 Binder 的哈希均已核对。
- 公共 API 文档、类型化错误和现有分层保持；厂商逻辑未进入通用层。协议两端与 bridge 测试同步更新，解析测试使用真机脱敏 fixture。未新增依赖；ARM64 core 为 672024 字节，小于 800 KB 预算。
- Java 构建仍有既有 deprecated API 等工具告警，未声称全工具链无告警。
- 真实设备只覆盖接口不支持和当前 6 GHz 能力为空的路径；非空 6 GHz、完整宽信道及成功启动的逻辑由本地模拟测试覆盖，不能代替真机发射验证。

## 主要修改位置

- [rust/wifi7core/src/domain/channel.rs](/home/btmy520/RustroverProjects/wifi7hotspot/rust/wifi7core/src/domain/channel.rs:49)：完整信道表与频宽块规则。
- [rust/wifi7core/src/domain/planner.rs](/home/btmy520/RustroverProjects/wifi7hotspot/rust/wifi7core/src/domain/planner.rs:32)：按频宽选择标准表。
- [rust/wifi7core/src/domain/band.rs](/home/btmy520/RustroverProjects/wifi7hotspot/rust/wifi7core/src/domain/band.rs:93)：特殊信道映射及合法主信道校验。
- [rust/wifi7core/src/orchestrator/channels.rs](/home/btmy520/RustroverProjects/wifi7hotspot/rust/wifi7core/src/orchestrator/channels.rs:22)：查询、严格能力回退、完整设备信道块过滤。
- [binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java](/home/btmy520/RustroverProjects/wifi7hotspot/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/Main.java:80)：明确区分接口不支持与权限/其他异常。
- [rust/wifi7core/src/orchestrator/payload.rs](/home/btmy520/RustroverProjects/wifi7hotspot/rust/wifi7core/src/orchestrator/payload.rs:75)：6 GHz ACS 候选限制。
- [rust/wifi7core/src/orchestrator/bridge.rs](/home/btmy520/RustroverProjects/wifi7hotspot/rust/wifi7core/src/orchestrator/bridge.rs:114)：协议回归测试。
- [app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java](/home/btmy520/RustroverProjects/wifi7hotspot/app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java:28)：频率和 PSC 展示。
- [app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java](/home/btmy520/RustroverProjects/wifi7hotspot/app/src/main/java/com/btmy/wifi7hotspot/MainActivity.java:449)：空能力提示与禁用状态。
- [rust/wifi7core/tests/fixtures/phy120-current-sap-cn.txt](/home/btmy520/RustroverProjects/wifi7hotspot/rust/wifi7core/tests/fixtures/phy120-current-sap-cn.txt:1)：当前设备能力脱敏样本。
- [app/src/test/java/com/btmy/wifi7hotspot/RadioConfigTest.java](/home/btmy520/RustroverProjects/wifi7hotspot/app/src/test/java/com/btmy/wifi7hotspot/RadioConfigTest.java:7)：PSC 和频率显示回归。

当前任务计划、架构文档、README 与交接摘要已同步。保留原有未提交工作，未创建 Git 提交；本轮前快照及增量补丁位于会话工作目录 `work/6g-start-channels-20261019/`。原始配置备份含敏感信息，不随报告分发。

## 交付构件

| 构件 | 字节数 | SHA-256 |
|---|---:|---|
| wifi7core | 672024 | `186b080ac20a273ec9361738c3a7ca58f2a5b6e881885c901b8f0982f1f93bb5` |
| binderbridge.dex | 8096 | `ae41f69001dbbe9bc6126c2614c7ecf5cc0fdece353656c3e096bd7ef4b17f1d` |
| wifi7hotspot-6g-channels-test-20261019.apk | 578748 | `9d5410c62a6c18b3756011f26e589e4559077c61ece35e75a7973ef04dec115d` |
