# App 1.3.0：闲置自动关闭开发与验证

日期：2026-10-23。版本 `1.3.0` / code `5`，包名 `com.btmy.wifi7hotspot` 不变。范围为独立 App 的策略控制；未开展电脑热点扫描排障，也未实现 HBS/AP MLO 或新增 6 GHz 射频能力。

## 已实现

- 新增手动读取、三态待保存开关和保存按钮；未知时不把开关画成已关闭。点击开关只修改草稿。
- Binder 先读当前配置，复制到 Builder，仅调用 `setAutoShutdownEnabled(boolean)`。检查 setter 的布尔返回值后独立读取配置；不调用射频 apply、不停止或启动热点、不修改时长。
- 系统接受、保存回读、活动热点策略是独立证据。拒绝、可能已写但响应丢失、接受后回读失败、不匹配分别报告；失败仍返回单个 JSON 并以非零退出，App 不会因附加日志丢失这些事实。
- 运行证据仅选取当前 active warden 中活动的 tethered manager，排除 graveyard 历史、歧义/不完整输出。执行有超时限制，完整 dumpsys 经筛选后才进入 Rust，返回 App 的字段不含原始配置或凭据。
- 采用已验证的 Root/Shizuku 会话，共享控制忙碌状态；页面重建不重复提交，后台/身份变化使快照失效，但不重试或撤销可能已经发出的写入。
- 移除 `OplusAdapter.post_configure` 的四条隐式防休眠写入及旧命令常量。旧 `antisleep` / `watchdog` 只返回明确弃用错误；App 移除对应旧入口与死分支。Shizuku 自身保活脚本不属于热点闲置策略。

CLI：

```sh
wifi7core idle-timeout status --json
wifi7core idle-timeout set --enabled false --json
wifi7core idle-timeout set --enabled true --json
```

Binder 新操作为 `idle_timeout_status` 和 `idle_timeout_set`；后者 `enabled` 必须是 JSON 布尔值。Rust、桥接和 App 协议一起校验，不将缺字段、字符串或未知状态转换为成功/关闭。

## 真机结果

USB 连接 PHY120，Android 16，Root UID 0。使用临时部署的同源 ARM64 core 与 Binder 检查，不打开 App 前台。

| 步骤 | 保存回读 | 活动热点报告 | 验证结论 |
|---|---|---|---|
| 初始只读 | 开启；配置超时 -1（系统默认） | 开启；2147483647 ms | 保存配置与有效超时必须分别显示 |
| 显式设为关闭 | accepted / matched；关闭；-1 | 关闭；0 ms | 当前 manager 已采用关闭开关，0 是报告参数，不能解释为立即关断 |
| 恢复原开启值 | accepted / matched；开启；-1 | 开启；2147483647 ms | 原开关已恢复，超长遗留时长仍存在 |

在设备内用完整 `SoftApConfiguration.equals` 比较：切换时还原副本的开关后与原配置相等；恢复后完整配置与测试前相等。比较只输出布尔结果，未导出 SSID、密码、MAC 或原始配置。没有通过猜测默认值去修改 overlay 或三个旧设置键；只读时它们仍为 0，且未见旧 core watchdog 进程。

缺失 bridge 路径的 status/set 失败检查均返回非零和单个可解析 JSON。set 以 `unconfirmed` 明确表示不能由传输失败证明“没有发生写入”；不自动重试。App 的真实 Android JSON 解析回归覆盖了接受后读回失败等组合。

当前证据证明本机运行中的 manager 能采用该开关，不证明其他固件同样支持，也不证明实际无人连接时会在指定时刻关闭。当前启用后的有效超时约 24.8 天，等待超过 10 分钟仍在线不能单独证明策略有效。前台 UI 操作与实际闲置到期行为按用户先前要求/当前验证范围保留待测。

## 验证

| 类别 | 结果 |
|---|---|
| Rust fmt / Clippy | 通过，Clippy `--all-targets -- -D warnings` |
| Rust 测试 | 136 库单测 + 1 main 单测 + 2 CLI 进程测试 + 8 doctest，共 147 项通过 |
| 跨端协议 | 55 条实际 Java handler 输出作为 Rust fixture 校验 |
| Java App 主机测试 | 721 条断言通过（包含新增策略 193 条、控制反馈 58 条） |
| Java Binder 主机测试 | 446 条断言与 55 条 JSON 独立校验通过 |
| Android 真机 JSON | 84 条断言通过，无 Wi-Fi 写入 |
| 资源与 APK | 中英文 279 个资源名一致；AAPT/Java/D8/打包成功；签名与 1.2.1 一致；zipalign 通过；嵌入资产与构建文件一致 |
| ARM64 core | 724120 字节，较 1.2.1 增加 29360 字节，低于 800 KB 预算；未新增依赖 |

一个既有 Unix socket 测试在子代理沙箱中被禁止绑定，主代理执行环境单独复核通过。Java 构建仍有原有 Java 8 bootstrap/注解库和 RadioConfig deprecated 提示，无编译错误；不将其描述为 Java 零警告。

APK 大小 660668 字节；SHA-256：

```text
7a8a5fb7b42fa891739ea0c16e6d27f88cbfac6d3c9acda1f1c0b41f180ccbfb
```

已通过 USB ADB + Root 包管理器覆盖安装，核对已安装包版本及 APK 哈希均一致；未拉起前台界面。默认部署目录的 core/bridge 同步到本版并核对哈希，原开关和活动策略仍为开启；临时验证文件已清理。

## 代码组织与交付

- Rust：`domain/idle_timeout.rs` 保存强类型协议；`orchestrator/idle_timeout.rs` 编排；`idle_timeout_runtime.rs` 解析活动实例；main/payload/bridge 接口同步。厂商文件只移除旧覆盖，不引入新私有设置。
- Binder：`IdleTimeoutBridge` 负责可测试的单次请求与错误状态；`IdleTimeoutReflectionBackend` 负责实际反射读写；Main 只分派协议。
- App：`IdleTimeoutReport/Json` 校验；`IdleTimeoutState` 管理请求和草稿；`IdleTimeoutPanel` 管理界面。MainActivity 保留少量生命周期和互斥接入。
- 构建脚本编译所有桥接 Java/class，防止新增 helper 漏入 dex；版本、生成资源和嵌入资产在发布提交中同步。

基线提交 `2f66685` 明确记录已有 1.2.1 开发状态，随后按底层完整协议、App 接入、发布验证与文档拆分提交。历史实验不纳入本轮，也不改写既有 Git 历史。用户交付报告另列具体提交编号、代码行与完整补丁。
