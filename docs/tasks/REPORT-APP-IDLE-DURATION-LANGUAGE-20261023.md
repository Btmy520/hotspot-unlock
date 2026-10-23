# App 1.4.0：闲置时长与语言切换

日期：2026-10-23。App `1.4.0` / code `6`，包名 `com.btmy.wifi7hotspot`、Rust 命令 `wifi7core` 和项目目录保持兼容。在 1.3.0 的明确开关基础上增加时长控制与语言按钮。

## 用户操作

- 闲置时长选择：保留当前、系统默认、1 / 10 / 30 / 60 分钟。初始为“保留当前”，读取配置不会自动产生时长写入意图；选择只改草稿，点击保存才提交。
- 保存后分别展示系统接受情况、保存的开关与时长、活动热点采用的策略。只有所有请求字段均回读一致才显示保存匹配。
- 语言按钮提供跟随系统、中文、English，偏好持久化。通过独立 Context 切换资源和核心命令语言，不调用 Locale.setDefault、不修改手机语言。射频草稿与进程内闲置草稿保留。
- 忙碌或权限确认期间禁止切换语言和重复保存。后台不能发起新保存；已经明确确认的保存会继续完成。语言重建恢复既有 status/clients 普通轮询，不额外发起闲置读取、保存或热点启动。

## 时长与协议

```sh
# 只读
wifi7core idle-timeout status --json
# 只改开关，保留实际已有时长
wifi7core idle-timeout set --enabled false --json
# 明确设为 10 分钟
wifi7core idle-timeout set --enabled true --timeout-ms 600000 --json
# 请求系统默认，不猜测默认分钟数
wifi7core idle-timeout set --enabled true --timeout-ms -1 --json
```

产品允许写入 `-1` 或 `60000..86400000 ms`（1 分钟到 24 小时）；这是本产品的写入范围，不是 Android API 的极限。保存值读取仍支持 `-1`、`0` 和其他非负 i64，以免把历史值误判为无效。

schema 2 新增必需但可空的 `requested_timeout_ms`。省略时长请求表示保留；`null` 响应表示未请求；`-1` 表示请求系统默认，三者不能混用。Binder 输入的显式 null、浮点、字符串、布尔和越界数值在获取后端/写入前被拒绝。

Rust 用 `IdleTimeoutDuration` 校验输入，用同一个 `IdleTimeoutRequest` 绑定开关与时长。指定时长前进行有时限的只读协议检查：旧 schema 1 桥返回 unsupported，不发送任何 set；保留旧桥读取和仅开关操作，并把结果规范为 schema 2。探测后桥版本变化导致响应不可信时，报告 unconfirmed，不重试或丢弃时长降级。

Java Binder 复制最新完整配置，始终设置明确开关，只在请求时长时解析和调用 `setShutdownTimeoutMillis`。不请求时长不依赖该 setter 存在。回读匹配条件为：开关相等，且未请求时长或时长相等；系统接受后读取失败仍保留 accepted 证据，不自动重试或回滚。

当前 PHY120 Builder 支持 `-1`。部分旧兼容模式会拒绝该值或归一化为 0：准备阶段 API 拒绝报告 unsupported；保存归一化报告 mismatch，不静默改为 0 重试。“系统默认”不代表 10 分钟，也不恢复旧 overlay/设置键。

## 真机验证

USB PHY120、Android 16、直接 Root。测试没有切换电脑 Wi-Fi，也没有打开 App 前台。完整配置只在手机进程内比较，不导出 SSID、密码、MAC 或原始 dumpsys。

最终打包 core + bridge 的验证：

| 操作 | 保存结果 | 活动热点报告 |
|---|---|---|
| 明确设置开启 + 600000 ms | accepted / matched，两个请求字段一致 | 开启，600000 ms |
| 仅设为关闭，省略时长 | accepted / matched，保存时长仍为 600000 ms | 关闭，报告参数 0 ms |
| 恢复开启 + -1 | accepted / matched，完整配置与测试前相等 | 开启，2147483647 ms |
| 指定 60000 ms 但连接旧 schema 1 桥 | unsupported / not_attempted / not_read | 原策略保持 |

独立实际到期实验使用临时 Java helper 设置开启 + 60000 ms，1.3.0 core 只读取活动策略；它验证 Android 运行行为，不能单独代替上述最终产品链路测试。零客户端期间活动 manager 报告 60000 ms；最后一次活动样本约 58.5 秒，约 65.7 秒样本确认无活动热点。采样间隔包括状态读取时间，因此不能声称精确在第 65.7 秒关断。随后恢复全部原配置并通过系统保存配置重新开启热点，活动策略恢复 2147483647 ms。

实际到期与保存/回读两组证据合起来证明本机无客户端时可采用明确时长并关闭热点。当前有客户端持续连接时的保留、断开后重新计时以及其他固件仍需各自验证；未连接电脑作该项实验。前台语言弹窗、布局与切换后的人工操作继续保留待测。

## 验证结果

| 类别 | 结果 |
|---|---|
| Rust 格式/Clippy | fmt 通过，clippy --all-targets -- -D warnings 通过 |
| Rust 测试 | 143 库测试 + 2 main + 3 CLI 集成 + 8 doctest = 156 通过 |
| 跨端协议 | 55 条旧桥 + 100 条新桥合成响应校验；其中 89 个合法 UID 0 请求经真实 CLI 进程确认合并输出是单 JSON |
| Java App 主机 | 873 条断言（54 权限、22 状态卡、318 射频、54 能力、76 链路、58 控制、255 闲置、36 语言） |
| Java Binder 主机 | 1025 条断言与 100 条 JSON 独立校验 |
| Android org.json | 手机后台执行 113 条断言通过，无额外热点写入 |
| 资源与构建 | 299 个中英文资源名一致；AAPT2/Java/D8/ARM64 构建通过；签名、zipalign、APK 嵌入资产哈希一致 |
| 大小 | core 732288 字节，较 1.3.0 增加 8168 字节，低于 800 KB；无新增依赖；bridge 17268 字节 |

既有 Unix socket 测试在子代理环境不允许绑定，由主代理单项运行通过。Java 8 bootstrap、注解依赖及 deprecated 提示仍存在，不描述为 Java 零警告。主机草稿/状态机测试不等价于前台 UI 实测。

APK 668860 字节；SHA-256：

```text
5362bd2a9ee99ac3176b4e7c23513ede889548c6235f835ff485183a3c216d2a
```

已通过 USB ADB + Root 包管理器覆盖安装并核对包版本和安装 APK 哈希；默认 core/bridge 与 APK 资产一致。未拉起前台界面，原开关和配置时长已恢复。

## 代码组织与提交

- Rust：domain 定义强类型时长和双字段协议，orchestrator 做有时限的只读预检与状态编排，CLI 只传递已校验请求；运行策略解析本轮保持原实现。
- Binder：IdleTimeoutBridge 校验协议和结果；IdleTimeoutReflectionBackend 负责 Android API 复制、写入、回读。Java 的职责是连接 Android 接口，业务编排仍在 Rust。
- App：AppLanguage/LanguageSettings 管语言；IdleTimeoutDuration 管选项和请求；State/Report/Json/Panel 各司其职；MainActivity 接生命周期与按钮。
- Git：在既有 1.3.0 提交之后追加语言功能、完整时长功能（Rust/桥/App/测试一起）、发布产物与文档，保持已有基线及历史提交。生成资源和 core/dex 归入发布提交。scratch、构建缓存、临时设备 helper 和 APK 不加入 Git。
