# 1.8.0 保存闲置设置事务交付

日期：2026-10-24。独立 App；名称、包名及项目目录保持不变。

## 本轮实现

新增 `config-transaction prepare/status/apply/restore/discard`。首个对象仅为保存配置中的“闲置自动关闭”布尔值，默认 keep；完整原始与候选配置存入 Root 私密事务日志，不修改用户已有的独立检查点。真实变更候选须通过完整 Parcel 往返及反向恢复原值的字节比对，避免丢失其他字段。

实际提交/恢复前持久化 intent，写前再次比对，setter 只调用一次。只有 setter 接受、完整读回匹配且结果日志落盘，才报告成功。intent 不代表所有权，结果不明不重试；外部修改停止覆盖。写入后三态明确区分未尝试、已尝试、无法确定。日志失败也不抹掉已发生的写入尝试。

App 调试中心新增准备、查看、提交、恢复、删除和复制入口；Root 门禁、跨 Activity 互斥、后台/身份失效与中英双语同步。完整限制与阶段表见 [设计](../designs/DESIGN-APP-CONFIG-TRANSACTION-20261024.md)。新 `restore_supported=true` 仅指本事务的保存设置恢复，旧 checkpoint 和活动热点状态仍不可通过此入口恢复。

## 验证

| 项目 | 实际结果 |
|---|---|
| Rust fmt / Clippy all-targets -D warnings | 通过 |
| Rust 单测、CLI、Unix socket、doctest | 235 项通过 |
| App 主机模型/状态回归 | 1864 条断言，其中新事务 577 |
| 新事务 engine / Parcel / storage | 438 / 47 / 123 条断言通过 |
| 真实 Bridge 输出独立 JSON 校验 | 141 条通过；81 种规范化响应额外由 Rust 校验 |
| 旧 checkpoint / 闲置 / HAL 回归 | 全部通过；checkpoint 385 条断言及 114 条响应 |
| Android 实际运行时解析与状态测试 | 1064 条断言，其中新事务 577 |
| 中英资源 | 449 键一致，原控件保留；10 个事务控件全部位于调试中心 |
| Android 构建 | AAPT2、Java、D8、打包签名通过 |
| ARM64 release core | 799984 字节，严格低于 800000 字节预算 |
| 安装与部署 | 1.8.0 / versionCode 10；安装包和 core/dex 哈希核对通过 |

PHY120 通过 14 步 keep 验证：初始 absent，五个 --adb 门禁，prepare keep，重复 prepare 拒绝覆盖，status，apply no_change，restore no_change，discard，最终 absent，重复 discard 返回 id_mismatch。另五个 CLI 和五个直接 Bridge 非 Root 请求均拒绝。

全部设备流程报告 `write_attempted=false`。每一步完整保存配置字节不变，原有用户 checkpoint 的内容、inode、权限与修改时间保持一致（读取可能更新访问时间，未将其纳入不变承诺）。事务文件 Root 0600、目录 Root 0700；build/boot、原候选与初始配置一致。测试新建事务已清除，用户 checkpoint 保留。前后闲置策略报告相同。

没有打开 App 前台、启停热点、执行实际开关变更或切换电脑网络。真实开关提交/恢复、故障后的恢复和 OEM 字段损失仅由主机故障注入验证，不能当作真机射频或恢复验收。第一次 Android 回归 DEX 缺少旧 JSON 解析类，测试打包修正后全部通过；该构建夹具问题未影响已完成的 keep 流程，未重复执行设备事务。

## 产物与体积

- APK：799932 字节；SHA-256 `f5b394244bf03f02fe44dead6e5d1f35e9f2e9de4a64e380e52c164d352d421d`。
- core：SHA-256 `e1eaa36d466f5e495b609e66e8a78c2d5e7eac1f3f1e188e560c807c1aecb7b1`。
- binderbridge.dex：80768 字节；SHA-256 `7252ebef6fd224827ab6fdba967dc6533902d9815bc7d333c7d0448fa89035b2`。

没有新增依赖。为满足原预算，关闭 clap 彩色输出与错误拼写建议；全部命令、参数、help、usage、错误上下文与安全校验保留，release 优化仍为 z。预算只余 16 字节，下一轮应先恢复可持续的体积余量，不能悄悄放宽门槛。

## 下一轮

先整理核心体积，保持行为与现有测试不变；再在用户方便验收时，验证一次真实闲置开关变更→完整读回→恢复原配置→再次完整读回，同时检查 App 中英交互和后台返回状态。完成该验收后才推进实验资源所有权与热点生命周期恢复；MLD/link 创建、客户端协商和 HBS 高频并发证据仍是后续工作。

Framework 的比较与 Binder 写入间没有 CAS，外部修改窗口仍存在；当前锁仅协调本应用进程。完整热点运行状态、厂商 overlay 和驱动资源未备份，不能据此声称 MLO/HBS 已启用。
