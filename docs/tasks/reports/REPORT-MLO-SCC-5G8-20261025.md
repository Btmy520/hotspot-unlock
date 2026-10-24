# SCC=0 保持会话下的 5.8 GHz AP · 2026-10-25

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`；产品 1.10.0/code13。
本轮在 SCC=0 保持会话中启动 149/80 AP，验证 5.8 是否真正可用；不修改保存
热点配置、模块文件、国家码或 SELinux。

## 1. 方法

复用 `scc-switch` 的三阶段重载：

1. 原配置重载 → SCC=3；
2. bind 候选（只改 `gWlanMccToSccSwitchMode` 一个 ASCII 字节）→ 重载 → SCC=0；
3. **保持 bind 和 SCC=0**，执行 `ap_5g8.sh`：
   - 创建专属 netdev；
   - vendor hostapd 空 daemon + ADD + enable；
   - 配置 149/80、`mld_ap=1`、`mld_id=17`；
   - 读 native 与内核 `MLO_LINKS`；
4. 停 AP、解除 bind、重载原配置 → SCC=3。

## 1.1 5.8 信道选择

固定使用 **149 主信道 + 80 MHz（center 155）**：

- 5.8 主信道 149/153/157/161/165；
- 80 MHz 块 149–161，中心 155；165 仅 20 MHz；
- 149 非 DFS、CN 可用，且本轮实测内核 5745/80/center 5775；
- 本轮不做 153/157/161/165、160 MHz 或动态选择。

## 2. 结果

| 对象 | 观察 |
|---|---|
| SCC（候选） | 0，SBS=0 |
| AP native | `state=ENABLED`，`mld_id[0]=17`，`mld_link_id[0]=0` |
| 内核 link0 | **5745 MHz / width enum 3（80 MHz）/ center 5775** |
| MLD 地址 | 与 A 的 `fa:c4:fa:be:cf:5f` 一致 |
| trial | `exit=0`、`cleanup_state=restored`、`stage_removed=true`、`trial_succeeded=true` |
| 恢复 | SCC=3、SBS=0、无 bind、无 AP、模块 live |

与既有 SCC=3 证据对照：之前 149 请求会被 `sap_validate_chan` 改回 36；本轮
在 SCC=0 下 149/80 真正 ENABLED，内核频率保持 5745。**这是 5.8 的功能性证据。**

## 3. 仍未证明

- `effective_policy_observed=false`：没有直接读取 `policy_mgr_psoc+0x8c8`
  有效 SCC 字节；本轮只证明“SCC=0 会话下 5.8 AP 能起”。
- 没有双链路/共同 MLD：本轮只有一条 5.8 link0。
- 没有 2.4+5、HBS 或客户端 MLO。
- 没有证明 SCC=0 可以长期保持；实验结束已恢复 SCC=3。

## 4. 下一轮

1. 加最小只读 kprobe 读 `ucfg_policy_mgr_psoc_open+0x38` 的
   `[x20+0x8c8]`，把有效 SCC 0/3 也记录下来；
2. 在 SCC=0 保持会话中启动 **A 36/80 + B 149/80**，复用 `hu-mlo-nl`
   的 `add-link`/`start-ap` 路径，目标是两条 link 同属一个 MLD；
3. 再考虑 2.4+5 profile；不与当前双链路混做。

## 5. 清理

- AP 在候选阶段结束前停止，netdev/session 删除；
- bind 解除，原 INI 哈希恢复；
- SCC=3、SBS=0、模块 live、Wi-Fi enabled、无 AP；
- 保存配置/checkpoint、国家码 CN、SELinux Enforcing 未变。

## 6. 代码

- `tools/research/phy120-mlo/scc-switch/ap_5g8.sh`
- `tools/research/phy120-mlo/scc-switch/reload.sh`（候选阶段调用 AP）
- `tools/research/phy120-mlo/scc-switch/run_trial.py`（部署/收集 AP 证据）
