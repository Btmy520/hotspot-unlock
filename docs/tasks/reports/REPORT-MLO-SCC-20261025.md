# SCC 3→0→3 单变量重载 · 2026-10-25

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`；产品 1.10.0/code13。
本轮只改 `gWlanMccToSccSwitchMode` 一个字节，SBS 始终为 0；不写保存热点配置、
不改国家码/SELinux/驱动文件。

## 1. 目标

在保持 SBS=0 的前提下，用已验证的“临时 bind + 原厂无参数 insmod”方式完成：

- 原配置重载 → cfg SCC=3；
- 单字节候选（3→0）重载 → cfg SCC=0；
- 解除 bind、恢复重载 → cfg SCC=3。

这是异频 5.2+5.8 的前置门槛；本实验不启动 AP、不做双链路或客户端验收。

## 2. 方法

新增 `tools/research/phy120-mlo/scc-switch/`，复用 SBS `reload.sh` 的
PID/starttime/模块/bind 所有权与恢复流程，只改：

- 候选匹配 `^gWlanMccToSccSwitchMode\s*=\s*3$`，只把行末 `3` 改成 `0`；
- 三阶段策略谓词：baseline/restored = SCC 3 + SBS 0；candidate = SCC 0 + SBS 0；
- candidate-runtime 增加显式值校验；
- 移植 `sbs-effective` 的有限 enable 重试：enable 后等待 + 1 秒复采样，
  仅当明确 `Wifi is disabled` 且模块 live 时最多再 enable 一次；
- 增加 `enable_retry` 日志动作。

原 INI SHA-256：`015879dc234594e7c2ea2cb8ec7fa58e2f1cdd909dc8c2b651414fd10e67e4d7`。
候选 SHA-256：`c89442973802948a96ffa89c01320dc9bf528489f3805bbb4af2ebb80c1b05a7`。
模块 SHA-256：`e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`。

## 3. 结果

| 阶段 | cfg SCC | cfg SBS | 说明 |
|---|---:|---:|---|
| baseline（重载前） | 3 | 0 | 原配置 |
| baseline-reload | 3 | 0 | 原配置完整重载 + 读回 |
| mounted | 3 | 0 | bind 候选已挂载，尚未重载 |
| candidate-runtime | **0** | 0 | 候选重载 + 读回 |
| restored | **3** | 0 | 解除 bind + 恢复重载 + 读回 |

日志：

```text
baseline-reload unload_intent / unloaded / loaded / readback
candidate-runtime unload_intent / unloaded / loaded / readback
restored unload_intent / unloaded / loaded / enable_retry / readback
```

- `trial_exit=0`；`cleanup_state=restored`；
- 恢复阶段触发一次 `enable_retry`，之后 readback 成功；
- 最终 `restored.json` 为 SCC=3、SBS=0；
- **`trial_succeeded=false` 仅因为 stage 清理**：`restored.failed-wifi-status.txt`
  不在 runner 的已知文件列表，`remove_restored_stage` 保留 stage；已人工核对
  `cleanup_state=restored`、无 bind、SCC=3/SBS=0 后，删除该文件与 stage。
  该文件已加入 `scc-switch` 的清理白名单，后续运行可正常移除。

## 4. 关键失败与修复

**attempt-1 失败**：候选重载后 Wi-Fi 保持 `disabled`，`wait_enabled_failed`，
没有 `candidate-runtime.json`；恢复也等待失败，`cleanup_state=incomplete`。
当时的 `reload.sh` 直接 enable + 等待，没有 `sbs-effective` 的有限重试。

**修复**：移植 `ensure_wifi_enabled`（最多两次 enable；只有明确 disabled 且
模块 live 才重试；enable 后复采样），并在候选阶段要求 SCC=0 才能继续。

**attempt-2 成功**：三阶段策略读回齐全；恢复阶段 `enable_retry` 一次后成功。

## 5. 未证明 / 限制

- 只读的是 **cfg store**；`effective_policy_observed=false`。尚未观察
  `policy_mgr_psoc+0x8c8` 的有效 SCC 字节。
- 没有启动 AP，因此没有证明 SCC=0 时 149/80 能实际起 beacon；
- 没有双链路/共同 MLD/客户端 MLO；
- 本实验结束已恢复 SCC=3，不是“保持 0”的状态。

## 6. 下一轮

1. 在候选阶段增加只读 kprobe，读取 `ucfg_policy_mgr_psoc_open` 后的
   `[psoc+0x8c8]` 有效 SCC 字节，确认有效策略也 3→0→3；
2. 有效策略可读后，做 **SCC=0 保持会话 + 5.8 AP** 对照：bind 候选 → 重载 →
   启动 149/80 AP（或 A 36/80 + B 149/80）→ 读回 → 解除 bind/恢复；
3. 只有 5.8 beacon 实际启动后，才回到共同 MLD/link1；
4. 任何阶段失败仍先恢复 SCC=3，不继续叠加 SBS/信道变量。

## 7. 清理与最终状态

- 无 bind、模块 live、Wi-Fi enabled、无 AP；
- 原 INI 哈希恢复；
- SCC=3、SBS=0；
- stage 已人工删除；最终 `links --json` 为 `no_ap`；
- 保存配置/checkpoint、国家码 CN、SELinux Enforcing 未变。

## 8. 代码

- `tools/research/phy120-mlo/scc-switch/reload.sh`
- `tools/research/phy120-mlo/scc-switch/run_trial.py`
- 依赖：`policy-reader/target/.../hu-root-policy-read`、原厂模块、原 INI
