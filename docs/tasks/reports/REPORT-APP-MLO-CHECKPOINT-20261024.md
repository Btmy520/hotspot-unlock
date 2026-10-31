# 1.7.0 Root 检查点与原生控制基础交付

日期：2026-10-24；设备 PHY120 / Android 16；保持独立 App，包名与目录不变。

## 本轮行为

新增 `mlo-checkpoint create/status/check/discard` 与 App 调试中心中的对应入口。完整保存配置在 Root 私有目录持久保留，包含系统已有的配置字段；不导出私密副本。保存前完整 Parcel 往返及两次读取比对，已有检查点不覆盖；查看、逐字节比较和清除分别有明确结果。Root、本机、文件权限和来源门禁，跨版本/重启拒绝比较，损坏或未知文件拒删。

只读 native 通道固定发送 PING，使用有界 AF_UNIX DGRAM；仅 status 采集存活结果。准确的底层入口与恢复局限见 [静态审计](REPORT-NATIVE-CONTROL-20261024.md)。完整语义和存储边界见 [设计](../designs/DESIGN-APP-MLO-CHECKPOINT-20261024.md)。

App 入口位于原默认折叠的调试中心，具备双语、全局互斥、跨 Activity 请求所有权、后台结果失效和脱敏复制。严格扁平 JSON 解析拒绝未知、重复、缺失、矛盾、嵌套和非标准语法。共用 Binder 命令现在集中 shell_quote 路径，移除旧调用方的重复转义，并覆盖实际 shell 注入回归。

## 验证

| 检查 | 实际结果 |
|---|---|
| Rust fmt / Clippy all-targets -D warnings | 通过 |
| Rust 单测、CLI、socket、doctest | 222 项通过 |
| App 主机模型/状态回归 | 1287 条断言通过，其中检查点 102 |
| 检查点 Java bridge/存储/Parcel 故障注入 | 385 条断言通过 |
| Handler 输出的独立 Python 严格 JSON 校验 | 114 条通过 |
| 旧闲置/标准 HAL bridge 回归 | 全部通过 |
| Android 实际运行时 parser 回归 | 487 条断言通过，其中检查点 102 |
| 双语资源 | 397 个键中英文一致；原控件 ID 全部保留；新控件均在调试中心 |
| ARM64 release ELF | 788480 字节，预算 800000，无新增依赖 |
| 最终构建 | AAPT2、Java、D8、打包、签名通过 |
| 前台视觉与人工点击 | 未执行，保持用户当前手机使用状态 |

PHY120 实际执行 14 条检查点及远程门禁操作：初始 absent，Root create 保存 284 字节完整配置，第二次 create 返回 already_exists，status present，check match=true。随后模拟发布完成但临时名未清理的合法同 inode 双硬链残留；status 收尾为单链接，pending 名消失，check 仍为 true。最后 discard→absent→重复 discard absent。

额外验证四个 CLI 非 Root 请求及四个直接 bridge 非 Root 请求，全部在门禁拒绝；四个 --adb 请求也拒绝。实际保存文件 Root 0600、父目录 Root 0700。整轮前后完整 Parcel 字节与闲置策略报告相同。私密配置、密码、SSID、boot ID及其摘要没有输出到结果或交付文件；测试结束未留下检查点，仅保留 Root 私有目录与空锁文件。

当前固定 hostapd 控制端点 unavailable，未启动服务。模拟服务器已验证正常 PONG、超时、超大回复、非协议回复和异常路径；真实原厂 daemon 对 abstract 客户端的响应仍待活跃服务时观察。

## 产物

- App versionName `1.7.0` / versionCode `9`，build.sh 与 Gradle 同步。已通过 ADB + Root 包管理器安装，并核对安装包及部署 core/dex 的哈希；未打开前台。
- APK：763068 字节，SHA-256 `c05c3056a203e7d006b5549aa507e6b2d7f2d59da6502dbf8de82f6cd0750f2a`。
- core：SHA-256 `7c730e50160d6c7d72377c44583f15d387cb1165dddbccf10c00b1fbee1587ca`。
- binderbridge.dex：49840 字节，SHA-256 `2ffdef522cbfe952f634a667902ebe48e5cd50a65ef1b501da1990a6ba9fc65b`。

## 未完成及后续

`restore_supported=false`、`activation_supported=false`。保存配置检查点不备份厂商 overlay、驱动或正在运行的热点状态。磁盘满、SELinux 拒绝、同步失败等仅有故障注入证据，没有真机断电测试。中断在发布前可能留下私密孤立临时文件，不自动删除未知文件。

下一步需要定义实验资源所有权，闭合系统热点与独立实验的生命周期、整组撤销与配置恢复验证，再实现真实 MLD/link 创建。不能以 ADD/REMOVE 的 OK、接口数量或静态能力位代替共同 MLD/link IDs、驱动及客户端协商证据。实际 HBS/6 GHz 射频未因本轮而开启。
