# 强制 link 调用 A/B/C 矩阵 · 2026-10-24

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`；产品仍 1.10.0/code13。
本轮只运行新增的 `hu-mlo-nl` 研究助手和 `run_matrix.py`，不改保存配置、模块、
国家码或 SELinux。

## 1. 矩阵结果

两轮执行；第一轮 B 因第二 netdev 仍为 down 返回 `ENETDOWN`，第二轮补上
`ip link set <B> up` 后重跑。以下为第二轮结果。

| 步骤 | 操作 | 结果 |
|---|---|---|
| A | `new-ap --mld-addr <common> --link-id 1` | `EINVAL`（errno 22）；`NEW_INTERFACE` 不接受 MLD/Link 属性 |
| — | 回退 `iw phy phy11 interface add <B> type __ap` | 成功，B ifindex 124 |
| B | `<B> add-link link1 --mld-addr --mac --freq 5745 --width 3 --center 5775` | 内核 ACK `OK`；`get B` 出现 `link1`，但 `frequency_mhz=null`、width/center 均为 null |
| C | `<A> add-link link1 ...` | 内核 ACK `OK`；`get A` 出现 link1 + link0，link1 仍无频率/频宽 |

`get A`（C 之后）：

```json
{"mlo_links_present":true,"links":[
  {"link_id":0,"frequency_mhz":5180,"channel_width_enum":3,"center_frequency1_mhz":5210},
  {"link_id":1,"frequency_mhz":null,"channel_width_enum":null,"center_frequency1_mhz":null}]}
```

`get B`（B 之后）：

```json
{"mlo_links_present":true,"links":[
  {"link_id":1,"frequency_mhz":null,"channel_width_enum":null,"center_frequency1_mhz":null}]}
```

## 2. 证明了什么

- **A 失败是内核策略层**：`NL80211_CMD_NEW_INTERFACE` 不接受 `MLD_ADDR`/`MLO_LINK_ID`；
  不是 QCA 驱动拒绝。
- **B/C 的 `ADD_LINK` 能返回 OK**：第二个 netdev 必须先 up；之后内核会给对应 netdev
  添加 link 记录。
- **但 link1 没有频率/频宽**：`ADD_LINK` 只建立内核 bookkeeping，没有让 QCA 创建
  第二 vdev 或启动 beacon。`dmesg` 里只有 link0 的 `START AP: ... 5180 bw 3`，
  没有 link1 的 `START AP`/`vdev_start`。
- 因此当前缺口从“ADD_LINK 空实现”进一步收窄为：
  **ADD_LINK 可被调用并留下 link 记录，但缺少 link1 的 START_AP/beacon 启动路径。**

## 3. 没有证明什么

- 没有证明第二 vdev 已存在或已启动；
- 没有证明 link1 频率/频宽正确；
- 没有客户端 MLO 关联或吞吐；
- 没有 HBS 或 2.4+5 聚合。

## 4. 清理与基线

- `mlo-control.sh stop` 返回 `stopped`、`baseline_restored=true`；
- 无 hostapd、无 `hmlo*` netdev、`links --json` 为 `no_ap`；
- `/data/adb/hu-mlo/state` 为空；
- `hu-mlo-nl` 只保留在 `/data/adb/hu-mlo-research/`（0700，root），研究资产；
- 保存配置/checkpoint、模块、国家码、SELinux 未改。

## 5. 下一轮唯一目标

不再重复 A/B/C，直接做 **link1 的 START_AP 强制调用**：

1. 先确认能否用**第二个 hostapd 进程**只服务 B，但把共同 `mld_addr`/`link_id=1`
   注入其 AP 参数；若 hostapd 仍把它当 link0，则记录为不支持；
2. 若不行，扩展 `hu-mlo-nl` 的 `start-ap`：在 B 上发送 `NL80211_CMD_START_AP`，
   带 `MLO_LINK_ID=1`、`MLD_ADDR`、5745/80 的 beacon/probe response 和必要 crypto；
   beacon 可先用 hostapd 生成的 B 配置做只读抓取，再逐字段核对；
3. 成功判据：B native `ENABLED`、`get B` link1 有 5745/80、A link0 不受影响；
4. 失败则保留 errno/dmesg，清理，不重试。

任何 START_AP 写入前仍需用户当次审核。

## 6. 代码与证据

- `tools/research/phy120-mlo/nl-forced/`
  - `src/main.rs`、`src/netlink.rs`：固定命令、ACK、严格校验、`--dry-run`
  - `run_matrix.py`：部署、A/B/C、读回、清理
  - `README.md`：命令与安全边界
  - `checks/runs/<UUID>/`：本地脱敏证据（已 gitignore）
- 本轮运行 UUID（本地，不提交原始日志）：
  - `5a99f0df-450b-4daa-a778-4ed511c26893`（B 未 up）
  - `6bdd94b8-5e23-44c4-a428-1ca2812bfd56`（B up，结论以本轮为准）
