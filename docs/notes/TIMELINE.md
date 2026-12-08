# 时间线

> 把版本、研究轮次和分支放在一条线上，方便回答“这件事是什么时候发生的、当时是什么版本”。
> 所有日期按 Asia/Shanghai；没有精确日期的历史项只标月份阶段。

---

## 一、产品版本线

| 版本 | 日期 | 主要交付 | 当时结论/边界 |
|---|---|---|---|
| 1.0.0（原版） | 接手前 | 原始 APK，独立包 `...legacy` 可共存 | 作为对照基线保留 |
| 1.1.0 | 2026-10-22 | 独立 App、能力诊断、core 实机诊断 | 安装验证成功；HBS/AP MLO 未实现 |
| 1.2.0 | 2026-10-23 | AP 接口快照、草稿/运行值分离、脱敏复制 | 只读；接口计数≠MLO |
| 1.2.1 | 2026-10-23 | 控制操作状态、忙碌互斥、耗时 | 控制结果与系统快照分开 |
| 1.3.0 | 2026-10-23 | 闲置自动关闭：读取/保存/回读 | 开关真机通过；到期关闭待验 |
| 1.4.0 | 2026-10-23 | 闲置时长、schema 2 双字段回读、语言按钮 | 1 分钟到期关闭实测通过 |
| 1.5.0 | 2026-10-23 | MLO/链路诊断（只读三层） | PHY120 未报告热点 MLO；IWifi/IHostapd v1 |
| 1.6.0 | 2026-10-24 | 双 5 GHz 实验计划/预检、统一调试中心 | 只规划/预检，不创建链路 |
| 1.7.0 | 2026-10-24 | Root 配置检查点、原生控制 PING | 保存/查看/校验/清除；不自动恢复 |
| 1.8.0 | 2026-10-24 | 保存闲置设置事务、受保护恢复 | keep 全流程真机通过；真实写入仅主机故障注入 |
| 1.8.1 | 2026-10-24 | WPA2→security=1 修复、原版后端对照 | 映射修复；电脑握手问题未闭环 |
| 1.9.0 | 2026-10-24 | 三安全模式、149→36 改频定位 | 三模式真机验证；MLO/HBS 仍未实现 |
| 1.10.0（阶段一） | 2026-10-24 | Root-only 单链路 MLO AP 控制、新应用图标 | 单链路 36/80 MLD 启停通过；双链路被 `add_intf_link` 空实现阻断 |
| 1.10.0（阶段二） | 2026-10-31 | 独立 6 GHz 热点 + 内置单播 DHCP（`949383f`） | 解决 6 GHz 广播丢包，实现客户端零配置直连 |
| 1.10.0（阶段三） | 2026-11-15 ~ 11-24 | Jetpack Compose MD3E 正式接入（`ComposeMainActivity`）、动态 QCA 模块/INI 发现、6 GHz 320 MHz 发射、连接端监管区解锁、Arc 轨道 & 折叠屏自适应导航、R8 Release 优化、ColorOS ART+ 图标 | 5 GHz/6 GHz 全链路打通，原签名覆盖安装至 `PHY120` |
| 1.10.0（阶段四） | 2026-11-25 ~ 11-28 | 修复 6 GHz 守护脚本 heredoc 语法崩溃、Classic 统一胶囊 Dock、Root STA+AP 并发绕过、`ensure_wifi_on` 竞态修复、`0700 /dev/hu6g_rt` 安全隔离、无 Root 动态隐藏特权 UI、多射频双 AP 试验与干净关闭（`6f0203e`） | 6 GHz + STA 并发实机通过；多射频置为休眠门禁；架构与文档全面同步 |
| 1.10.0（阶段五） | 2026-11-29 | 全栈现代工具链升级（Gradle 9.9.3 / AGP 9.5.3 / compileSdk 37.1 / JDK 25 / Kotlin 2.4.21 / Compose 1.13.0 / Material 3 1.5.0 / Rust 2024）、MD3E `FloatingToolbarDefaults` 严格对齐与 27 精选图形 2D 质心旋动、全仓 142 源码文件 100% 双语 API 文档、GitHub 开源合规（MIT `LICENSE` + 无线电/商标声明 + `dev` 历史彻底抹除第三方 SDK/JAR 二进制） | 逐阶段实机复核通过；`wifi7core` 879,704 B；`dev` 洁净推送包 ~9.8 MB |
| `v1.10.0-beta.1` ~ `beta.3` | 2026-12-01 ~ 12-03 | 实时内核终端控制台与交互命令栏、MD3E OLED 纯黑主题、APK 64 KB 页对齐（`zipalign -P 64`）、内置 `diag-5g` / `diag-6g` / `diag-ini` 只读探测胶囊与非 Root 权限收口 | 公开预发布；`versionCode 13 -> 15` |
| `v1.10.0-beta.4` | 2026-12-08 | 统一 Binder JSON 协议与 `probe-api`、`scripts/ci-verify.sh` 6 项 CI 门禁、控制台 `.log`/`.txt` 导出与另存为、高通通用 6 GHz 探测（`probe-6g`）及事务化内存 INI 注入器（`driver-inject` / `driver-revert`）、2.4 GHz 40 MHz 绕过 OBSS 回落修复 | `versionCode 16`；`wifi7core` 871,776 B；`PHY120` 实测 2.4G 40M（Ch 1/6/11 Wi-Fi 7）、5G 80M 与 6G 320M 均通过 |

> 各功能当前证据分级见 [能力矩阵](CAPABILITY-MATRIX.md)，架构细节见 [系统架构文档](../ARCHITECTURE.md)。

---

## 二、研究与演进线

### 2026-10-11 ~ 10-19：底层调研与 5 GHz CSA 闭环

- 完成 6 GHz 监管限制与 MLO/双频 bridged SoftAP 离线分析、ADB 实机诊断校正（澄清 2882 Mbps 为理论峰值）；
- 修复 5 GHz 主信道选择（`Acs160MPrimary`）并实现 Root `hostapd` CSA 修正、客户端 netlink/QCA 实时 PHY 与 6 GHz 完整信道表。

### 2026-10-22 ~ 10-24：渐进式 App 迭代与 MLO 内核阻断定位

- 连续发布 1.1.0 → 1.10.0：能力诊断、链路快照、闲置自动关闭、检查点、受保护配置事务、三安全模式、原版 1.0.0 共存包；
- 真机 kprobe 定位 MLO 第二链路阻断：高通 `wlan_hdd_cfg80211_add_intf_link` 为空实现，同 netdev 第二 `START_AP` 复用 vdev2 返回 `-114`；验证整模块无参数重载可将 `enable_sbs` 由 `0→1→0` 读回。

### 2026-10-31 ~ 11-24：Compose MD3E 重构与独立 6 GHz 320 MHz 闭环

- 绕过国行 Framework `forbidden_6GHz` 限制：通过内存 `tmpfs` bind-mount 覆盖 `WCNSS_qcom_cfg.ini` + 直接拉起原厂 `hostapd` + 内置 Rust 原生单播 DHCP，在 `PHY120` 上打通独立 6 GHz 320 MHz 热点；
- 通用化高通模块（`qca_cld3_*` / `wlan`）与 INI 发现逻辑；完成 Jetpack Compose + Material 3 Expressive 全量接入、R8 压缩与自适应折叠屏/Arc 导航。

### 2026-11-25 ~ 11-28：稳定性、安全加固、动态权限收缩与文档归档

- 修复 6 GHz 转发守护脚本嵌套 `EOF` 碰撞崩溃（`6d1d0ce`）；
- 上线 Root「STA+AP 并发限制绕过」开关并在 `PHY120` 实测 `wlan0` + `swlan0`（6 GHz 320 MHz）并发（`975b6e0`）；
- 修复 ColorOS `ActiveModeWarden` 异步关闭 Wi-Fi 竞态，并将 6 GHz Root 运行时迁移隔离至 `0700 root:root /dev/hu6g_rt` + `dm-verity` 路径白名单（`d74c782`）；
- 实现无 Root 权限动态隐藏所有特权控件（频段收缩为 `2.4 / 5 GHz` 两段胶囊，隐藏 6G 解锁 / 并发绕过 / Wi-Fi 6E）（`56acd09`）；
- 完成两轮多射频双 AP 试验（从 L2 网桥排查切换至 L3 双子网 `192.168.60/61`），并按需求将多射频功能整体置为休眠门禁（`MULTI_RADIO_FEATURE_ENABLED = false`）。

### 2026-11-29：全栈工具链升级、MD3E 胶囊与 27 图形质心旋动、全仓双语 API 文档及开源合规

- 升级至 **Gradle `9.9.3` / AGP `9.5.3` / `compileSdk 37.1` / OpenJDK `25.0.5`（`JVM_25` + `NewApi` Lint 硬门禁）/ Kotlin `2.4.21` / Compose `1.13.0` / Material 3 Expressive `1.5.0` / Rust Edition `2024`**，`wifi7core` 静态体积缩减至 `879,704 / 880,000 B`；
- 升级 `build.sh` 与 19 个主机回归脚本至 JDK 25 `--release 17`，并新增 `scripts/_resolve-android-sdk.sh` 实现无第三方二进制的纯净克隆态构建；
- 严格对齐 `FloatingToolbarDefaults` 规范并精选 27 个旋转均衡 MD3E 图形，引入 Shoelace 2D 面积质心旋动枢轴与 64 项 LRU 变形缓存；
- 补齐全仓 142 个源文件 100% 中英双语公开 API 文档（零逻辑改动）；
- 完成 GitHub 开源合规：新增 MIT [LICENSE](../../LICENSE)、在 `README.md` 落地无线电监管与商标免责声明，并重写 `dev` 历史彻底抹除全部第三方 SDK/JAR 二进制（保留本地备份分支 `backup/pre-oss-purge-4242e27`）。

### 2026-12-03 ~ 12-08：通用高通 6 GHz 注入器、终端日志导出与 2.4 GHz 40 MHz 修复

- 统一 `binderbridge` 结构化 JSON 控制响应，补齐 Android 16 兼容加固、`probe-api` 子命令及 `scripts/ci-verify.sh` 6 项本地验证脚本；
- 控制台支持 `.log` / `.txt` 导出与系统文件选择器另存为；
- 实现高通通用 6 GHz 只读探测（`probe-6g`）与内存只读 `tmpfs` 最小差量 INI 注入器（`driver-inject` / `driver-revert`），清掉 `standalone_6g`、`RegulatoryUnlockHelper` 和 `diag-6g` 里的机型与芯片代号硬编码；
- 排查 2.4 GHz 40 MHz 自动回落 20 MHz 问题：反汇编 `qca_cld3_kiwi_v2.ko` 与 `/vendor/bin/hw/hostapd` 后确认 `qca_cld3` 锁死了 2.4 GHz 用户态 CSA 升宽，而系统 `hostapd` 启动会强制做 OBSS 扫描；改为在 Root 下通过无绑定 Unix 数据报向 `hostapd` 控制套接字依次发送 `SET` + `STOP_AP` + `UPDATE_BEACON` 触发原生 40 MHz `START AP`，实测在不掉 `wlan0` 和 Tethering 的前提下恢复 40 MHz（`BW 1`）。

---

## 三、分支布局

| 分支 | 状态 | 说明 |
|---|---|---|
| `dev` | **当前主开发分支** | 日常功能、修复与文档提交均在此分支（已完成第三方 SDK 二进制历史脱壳，洁净推送 ~9.8 MB） |
| `feature/6ghz-standalone-hotspot` | 与 `dev` 同步 | 独立 6 GHz 特性演进分支 |
| `backup/pre-oss-purge-4242e27` | 本地只读备份 | 开源脱壳重写前的原始 `dev` 快照（**仅保留本地，切勿推送至公开远端**） |
| `master` | 历史基线 | 保留早期 `a1e96be` 基线 |
| `backup/pre-unify-949383f` | 备份快照 | 保留单播 DHCP 合并前快照 |
| `research/mlo-round5-poc` | 历史研究分支 | 第五轮 MLO PoC 准备 |
| `fix/*` | 历史修复分支 | 离线/按需 SoftAP 诊断历史分支 |

工作树与忽略规则：

- `build/`、`app/build/`、`*.apk`、`*.idsig`、`rust/target/`、`.gradle/`、`.kotlin/`、`local.properties`、`app/.idea/`、`scratch/`、`*.rpm` 均纳入 `.gitignore`，不会误提交至远程仓库；
- `tools/research/phy120-mlo/` 下的 `sessions/`、`checks/` 与私有日志均已被子目录 `.gitignore` 排除。

---

## 四、把时间线用起来

- 看到一份报告，先对一下它的日期和当时版本；
- 同一主题的多份报告，**默认信最新**，除非旧报告提供了独立的底层驱动/内核证据；
- 研究分支或休眠门禁中的代码不等于已发布产品能力，须以 `CAPABILITY-MATRIX.md` 为准。
