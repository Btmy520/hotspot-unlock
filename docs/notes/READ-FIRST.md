# 阅读须知

> 这份项目的历史比大多数人的预期长：从 2026-10-11 的 6 GHz / MLO 研究，到 10-24 的 1.9.0 发布。**旧文档没有删，但很多结论已经失效。**
> 读任何一篇之前，先花 3 分钟看完本文。

---

## 一、三条铁律

### 1. 先看时间、设备、版本

同一句"160 MHz 成功"，在不同时间可能是完全不同的结论：

- 2026-10-12 之前：把系统回退/单 AP 回退当成了 MLO；
- 2026-10-19 之后：Root 的 hostapd CSA 能保持 160 MHz，但 ADB 不一定；
- 2026-10-24：产品是 1.9.0，MLO/HBS 仍未实现。

报告顶部通常会写日期、设备、构建、权限。**没有这些信息的结论，不要引用。**

### 2. 区分"配置意图"和"运行结果"

这是本项目最常见的错误来源：

| 说法 | 实际含义 |
|---|---|
| "请求了 160 MHz" | JSON/参数里写了 160 |
| "Framework 接受" | Binder 调用没抛异常/返回成功 |
| "状态显示 160 MHz" | `dumpsys` 快照里的运行值 |
| "驱动确认" | netlink / hostapd / kprobe 看到链路 |
| "客户端可用" | 电脑/手机真的关联、协商、跑流量 |

产品代码通常只能保证前两层；报告必须写清自己到了哪一层。

### 3. Root 不是能力

Root 只改变"谁在执行"，不改变：

- 固件是否开放 6 GHz；
- 驱动是否允许第二个 vdev 加入同一 MLD；
- 硬件是否支持双高频并发；
- 厂商 HAL 是否覆盖你指定的信道。

反过来，**普通 UID 2000 也不等于没有能力**：自动 ACS、标准 Framework 提交、能力查询都能用，只是显式宽信道修正和 6 GHz 门控不行。

---

## 二、证据分级

| 级别 | 名称 | 你能说 | 你不能说 |
|---|---|---|---|
| L0 | 配置意图 | "App/CLI 接受并下发了参数" | "已经生效" |
| L1 | Framework 接受 | "Binder 调用成功/配置已写入" | "射频已经按请求运行" |
| L2 | 运行快照 | "`dumpsys`/status 显示运行值" | "客户端一定这样协商" |
| L3 | 驱动/内核 | "内核/hostapd/netlink 观察到链路/信道" | "端到端吞吐可用" |
| L4 | 对端证据 | "客户端关联、协商速率、吞吐、互联网" | "所有客户端/所有场景都可用" |

写报告时建议直接标注，例如："本轮到 L2；L3 只有日志片段，L4 未测。"

---

## 三、已知失效或需要打折的结论

| 旧说法 | 出现位置 | 当前结论 | 依据 |
|---|---|---|---|
| "实测稳定握手 2882 Mbps" | `REWRITE_ANALYSIS.md`、旧 README、旧交接摘要 | 理论峰值，不是吞吐实测；Wi-Fi 7 请求 ≠ 运行协议 | [ADB 诊断报告](../tasks/reports/REPORT-MLO-ADB-CONNECTION-20261012.md) |
| "Bridged AP / SoftAP MLO 已打通" | 2026-10-11 的双频实现报告 | 系统实际回退单 AP；没有 MLO | 同上 |
| "BDF/OTP 把 6 GHz 硬件锁死" | 早期 6 GHz 分析 | 未被运行证据证明；只能说不开放 | [6 GHz 报告](../tasks/reports/REPORT-6GHZ-CHANNELS-STARTUP-20261019.md) |
| "6 GHz 已解锁/可发射" | 部分历史任务书（2026-10-19 前） | **2026-11 重要区分**：Framework SAP 路径在国行固件上仍被 `forbidden_6GHz` 拦截；但 Root 独立 `hostapd` + 内存 `tmpfs` INI 覆盖 + 内置单播 DHCP 路径已在 `PHY120` 实测支持 6 GHz 320 MHz 发射与直连（Shizuku 无 Root 不可用） | [架构文档](../ARCHITECTURE.md) · [会话成果报告](../tasks/reports/REPORT-SESSION-SUMMARY-20261128.md) |
| "ADB 也能锁定 160 MHz 主信道" | 早期信道文档 | PHY120 上会被固件覆盖；需 Root CSA | [信道修正报告](../tasks/reports/REPORT-CHANNEL-CORRECTION-20261019.md) |
| "Android 14 / ColorOS 16" | 旧交接摘要 | 后期实测为 Android 16；以报告为准 | [ADB 诊断报告](../tasks/reports/REPORT-MLO-ADB-CONNECTION-20261012.md) |
| "双频/MLO 产品入口已实现" | 旧 README | 2026-10-19 已移除，避免单 AP 回退冒充 MLO | [Root 门禁/MLO 移除报告](../tasks/reports/REPORT-ROOT-6G-GATE-MLO-REMOVAL-20261019.md) |
| "MLO/HBS 只要加个开关" | 外部推测 | 驱动生命周期、vdev 映射、SBS 策略均未闭合 | [MLO 运行时报告](../tasks/reports/REPORT-MLO-RUNTIME-20261024.md) |
| "无人连接超时关闭未验证" | 1.3.0 报告 | 1.4.0 已在 PHY120 确认 1 分钟到期关闭 | [1.4.0 报告](../tasks/reports/REPORT-APP-IDLE-DURATION-LANGUAGE-20261023.md) |
| "WPA2 问题已修复" | 1.8.1 解读 | 只修复了 security 映射；电脑仍扫不到目标 SSID | [对照报告](../tasks/reports/REPORT-LEGACY-COMPARE-20261024.md) |

> 历史文档保留原文，是为了保留证据链。**引用前先找"后续更新/已被取代"横幅。**

---

## 四、判断一份报告是否仍然有效

按顺序检查：

1. **日期**：是否早于最近一次相关变更？
2. **设备/构建**：PHY120 的结论能否外推到别的机型？通常不能。
3. **版本**：报告对应的 App/core/Bridge 是否还是当前版本？
4. **权限**：是 UID 0、UID 2000，还是主机模拟？
5. **证据级别**：结论写到 L2，就不能当 L4 用。
6. **恢复状态**：实验后配置、checkpoint、国家码、SELinux 是否恢复？
7. **后续引用**：后面有没有报告明确说"更新了上一节结论"？

如果七项里有两项以上不清楚，**把结论降级为"历史观察"**。

---

## 五、安全与操作边界

### 5.1 设备实验

- 每次真机实验都需要**当次用户授权**；历史任务书的授权不会自动恢复。
- 先读当前配置与恢复方案，再写入；一次只改一个变量。
- 实验前记录完整配置/checkpoint，实验后逐字节比对。
- 失败也要写清：退出码、恢复是否成功、临时文件是否清理。
- 不自动修改国家码、SELinux、驱动文件；不伪造广播或注入未验证信道。

### 5.2 Root 执行资产与隔离现状

- **已修复部分（2026-11-27 `d74c782`）**：6 GHz 独立热点的 Root 运行时配置、PID、转发守护脚本与日志已全部迁移隔离至 **`0700 root:root` 的 `/dev/hu6g_rt`**（`umask 0077`，hostapd 配置 `0640 root:wifi`），并对 `.ko` / `.ini` 加载路径实施 `dm-verity` 目录白名单正则校验，不再向 `/data/local/tmp` 写入 Root 守护脚本；
- **待进一步演进部分**：与 Shizuku `UID 2000` 共享的 `wifi7core` 与 `binderbridge.dex` 仍由 `ShellUtils.ensureAssets` 同步至 `/data/local/tmp`（受 SHA-256 资产印记核验），后续可将 Direct Root 通道执行的静态二进制独立部署至 Root 私有目录（如 `/data/adb`）。

历史背景见 [Root 策略报告](../tasks/reports/REPORT-ROOT-POLICY-CONTROL-20261024.md)，加固细节见 [2026-11-28 会话成果报告](../tasks/reports/REPORT-SESSION-SUMMARY-20261128.md)。

### 5.3 MLO / HBS

- 控制入口只对真实 UID 0 开放；
- 普通 Shizuku UID 2000 不得触发控制；
- 界面选项、请求 JSON、主机身份都不能替代后端 UID 校验；
- 没有证据时显示"未知"，不要显示"已开启"。

### 5.4 数据与隐私

- 不提交真实 SSID、MAC、口令、完整 Parcel、checkpoint 内容；
- 证据目录默认不随仓库提交；分享前脱敏；
- 报告里的设备序列号、IP 也应视为敏感信息。

---

## 六、推荐阅读顺序

1. 本文
2. [项目读本](../GUIDE.md)
3. [项目接手说明](../PROJECT-STATUS.md) 的"当前可信开发基线"
4. [任务索引](../tasks/README.md) 的"先读这 6 份"
5. 具体主题的最近报告
6. [时间线](TIMELINE.md)（需要把事件串起来时）

---

## 七、一句话总结

**看到"成功"先问：哪一层成功？在哪台设备、哪个版本、什么权限下？实验后恢复了吗？**
答不上来，就把它当历史记录，而不是当前能力。
