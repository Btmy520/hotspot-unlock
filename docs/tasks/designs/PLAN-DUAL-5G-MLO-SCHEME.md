# 5.2 GHz + 5.8 GHz AP MLO 目标与实现边界

> **2026-10-19 当前范围**：本文件是历史双 5 GHz 研究方案，本轮不执行。产品中的 2.4+5 GHz 入口已移除，不能用于替代双 5 GHz MLO；当前执行范围见 `TASK-6GHZ-UNLOCK.md`。

2026-10-12 校正。用户目标是同一 AP MLD 下低 5 GHz + 高 5 GHz 多链路；不是 2.4+5 GHz 桥接。**当前实现未达成该目标**，不以单 AP 或 2.4+5 替代。

## 原方案中不能成立的实现

本构建 `SoftApConfiguration.Builder.setBands` 将数组写入以 band 为键的 `SparseIntArray`。两个 5 GHz 子频段的 band 常量都为 2：

- `[1,2]` 请求 2.4+5 GHz，这是当前 payload 的实际行为。
- `[2,2]` 会合并为 `{2=0}`，只保留一个 5 GHz 配置，不能创建两条链路。
- `setChannels` 同样不能保存两个 band=2 的不同信道，且会替换原映射。
- `[2,3]` 等混合 band mask 只是候选频段，不是两条可独立指定信道/带宽的 5 GHz 链路。

依据：同构建 `SoftApConfiguration.java:828–842,856–875`（既有第一阶段分析）；本项目 `orchestrator/payload.rs` 的 `[1,2]`；[第一阶段报告](../reports/REPORT-MLO-PHASE1.md)。旧方案中 `[2,2]` 加 `setChannels` 的示例不能作为可执行双 5 GHz 方案。

## 当前固件的第二道阻断

本次 USB shell UID 2000 查询仍未报告 bridged AP 和 SoftAP MLO；既有 HAL 并发组合没有 AP_BRIDGED。overlay 不能创建缺失的能力。现有 OEM BC、CSA、NSS 等路径不能当作 AP MLD/link 创建接口；尚无验证通过的 shell 双 5 GHz AP MLD 操作。

需要找到并验证一个能分别配置 link identity、低/高 5 GHz 频率与带宽、AP MLD、客户端关联的真实后端，才能实现此目标。只有一个同 band map 的标准接口不足。现阶段没有可安装后就能开启双 5 GHz 的实现，不承诺 root 或更换 overlay 一定能解决。

## 可讨论的目标参数，非设备能力承诺

| 链路 | 候选信道块 | 带宽 | 理想 2SS EHT MCS13/GI0.8 单链路 PHY |
|---|---|---|---|
| 低 5 GHz | 36–64 | 160 MHz | 约 2882 Mbps |
| 高 5 GHz | 149/153/157/161 | 80 MHz | 约 1441 Mbps |

149–165 这组可用信道不足连续 160 MHz；165 不属于上述常规 80 MHz 块。不能把 160+80 写成 160+160 或承诺 5764 Mbps。

只有在两条链路均满足独立 2SS、相应调制/GI、硬件同时运行与资源分配条件时，理论速率之和才约为 4.32 Gbps。它仍不是应用层吞吐；MLO 模式、共享射频、调度与协议开销都会影响实测。

## 顶部卡片 2402 Mbps 的含义

当前 `status` 读取到 `Ieee80211beEnabled=true`、`wifiStandard=6`、160 MHz、一个 AP、0 个客户端。卡片按系统报告 AX 的 2x2 峰值查表为 2402 Mbps；不是读取到了终端协商速率，也不是控制了热点限速。

系统回调 Java 层明确映射 generation=4→AX(6)、5→EHT(8)，没有在 Java 层封顶到 AX。native 服务是否低报协议尚无证据，不能因回报6就独自判定空口一定不支持 EHT。当前准确结论是“请求了 Wi-Fi 7，系统报告 AX，实际空口/终端协议待验证”。不要把显示值强改为2882来代替验证。

UI 已补充估算依据与未获取实际协商速率的说明；现有 MLO 选择也明确标为2.4+5。

## 验收条件

实现双5后至少需要：两个明确归属同一 AP MLD 的低/高5链路、空口 ML element、客户端关联的link IDs，以及按链路区分的数据计数/测试。SSID相同、两个BSSID、理论速率相加或 API 提交成功均不能替代这些证据。
