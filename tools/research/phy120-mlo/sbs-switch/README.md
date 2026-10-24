# PHY120 SBS 单字节研究工具

这组工具回答两个逐级问题：普通 Wi-Fi 开关会不会重新读取 SBS 配置；如果不会，重新加载同一驱动模块能否读入 `enable_sbs=1` 并恢复为 `0`。

研究工具独立于正式 App，不进入产品 Rust core 或 APK。它只适用于已核实的 PHY120、当前固定 INI 和 QCA 模块，不能作为其他机型的通用开启器。

## 本轮证据与边界

2026-10-24，原始执行脚本完成了同一模块的基线重载、候选重载和恢复。cfg store 的读数依次是：基线 `0`、基线重载 `0`、临时挂载后 `0`、候选重载 `1`、恢复后 `0`。`gWlanMccToSccSwitchMode` 始终为 `3`。最终远端退出码为 `0`，恢复状态为 `restored`，试验目录已删除。

这只证明驱动重新读入了 SBS 配置开关。固件 SBS bit、射频并发、AP MLD 建立和 MLO/HBS 实际启用均未由此证明。候选没有持久写入原 INI，试验以恢复 `0` 结束。

本目录的 `run_trial.py` 是上述两份主机脚本的合并整理版，**仅执行主机单元测试和 shell 语法检查，没有再次运行真机试验**。`toggle.sh` 与 `reload.sh` 保留原始设备脚本逻辑，不因包装重构再次触发无线操作。

## 使用前提

- 可用的 ADB 设备和实际 UID 0 的 `su`。必须处于 Wi-Fi 已开启但未连接、没有热点 AP/hostapd 的状态。
- 项目已有 `tools/research/phy120-mlo/policy-reader/collect_policy_config.py`，以及该目录内构建完成的 `target/aarch64-unknown-linux-musl/release/hu-root-policy-read`。主机先验证 reader 是有界普通 ARM64 ELF。
- 原 INI SHA-256 必须为 `015879dc234594e7c2ea2cb8ec7fa58e2f1cdd909dc8c2b651414fd10e67e4d7`。
- QCA 模块 SHA-256 必须为 `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`。reader 另有加载模块 BuildID 门禁。
- Root 父目录链、试验目录及 owner 标记须与已审核的 collector 合同一致。该链信任 Android system UID 1000，不宣称防御已被攻陷的 system 或 Root。

## 显式选择触发层级

每次必须使用新的输出目录；父目录须已存在。`--trigger` 不提供默认值，工具不会自动从普通开关升级到模块重载。

```sh
python3 run_trial.py \
  --serial DEVICE_SERIAL \
  --trigger toggle \
  --repo /path/to/wifi7hotspot \
  --output /path/to/existing-parent/sbs-toggle-new
```

已确认普通开关不会重读配置，且要单独执行下一层时，才显式选择：

```sh
python3 run_trial.py \
  --serial DEVICE_SERIAL \
  --trigger reload \
  --repo /path/to/wifi7hotspot \
  --output /path/to/existing-parent/sbs-reload-new
```

省略 `--repo` 时使用 `/home/btmy520/RustroverProjects/wifi7hotspot`。请把示例设备序列号和路径替换为实际值。

`toggle` 创建独立 trace 实例，记录 `hdd_context_create`、`cfg_parse`、`ucfg_policy_mgr_psoc_open` 的调用次数，然后尝试普通 Wi-Fi 关闭/开启。只有设备采集成功、主机取回完整、每个 CPU 的三类丢失计数齐全且均为零时，才公布次数；缺证据返回 `null`，不会被当成零。

`reload` 先在原配置下证明一次同模块重载，再临时绑定候选文件并重载。卸载前检查无 AP、无 hostapd、引用计数为零、没有 holders 和相关 kprobe；不使用强制卸载。加载命令是 `insmod "$MODULE"`，**不向模块传入额外参数**。脚本中的 `PARAMS` 仅用于读回并比较原参数，不会作为 insmod 参数或写入 sysfs。

## 候选和恢复

候选只把现有、唯一且位于 `END` 前的 `enable_sbs=0` 改为 `enable_sbs=1`，主机显式验证只改变一个字节。原版本字段、换行、其他键和 `END` 均保留。

候选经 Root stdin 部署到 `/data/adb/hu-sbs-随机标记`，逐文件验证 SHA-256，临时 bind 到 persist INI；不原地编辑 INI。恢复时核对候选 inode 和 mount ID 后撤销该挂载。若 cfg store 已变为 `1`，脚本还必须在原配置视图下重新加载并读回 `0`；仅卸载挂载不算恢复。

远端执行分别使用以下上限：

| 触发 | 主执行 TERM 时间 | 恢复宽限 | 主机等待上限 |
| --- | ---: | ---: | ---: |
| toggle | 90 秒 | 90 秒 | 210 秒 |
| reload | 300 秒 | 180 秒 | 510 秒 |

远端 EXIT/TERM trap 负责恢复，主机断开不会主动取消该恢复流程。超时机制不能保证终止陷入内核不可中断睡眠（D 状态）的操作；这些时间不是硬性完成保证。

## 输出与失败处理

- `private/`：全部原始 stdout/stderr、设备 INI、候选、trace、状态文本及 `session.json`，均为私有证据。不要把它作为公开交付打包。
- `checks/trial.json`：白名单哈希、固定状态、严格校验后的数字 reader JSON、固定 journal token 和 trace 数值。终端只打印该报告，不打印原始设备输出。

空或非法 reader JSON 被标为 `invalid`；采集会继续，后续最终恢复证据不会被跳过。恢复标记、原文件 SHA 和有效的 `restored.json` 中 SBS=0 均核实后，才删除该次已知文件。未知文件保留，目录及 owner 保留用于人工核查；从不递归删除。

`trial_exit` 记录远端退出码，`cleanup_state` 记录恢复状态，`stage_removed` 记录目录清理状态，三者独立。即使恢复成功，远端非零退出仍使 CLI 返回失败。只有远端成功、所需证据完整且清理成功时，`trial_succeeded` 才为 `true`。

遇到恢复未知或失败，工具保留 stage，不自动重复试验或升级手段。确切 stage、owner 标记对应值和原始结果可从当前输出的 `private/session.json` 与私有日志核查。不要重新使用同一输出目录或手工递归删除尚未核实的 stage。

## 主机验证

```sh
python3 -m unittest discover -s . -p test_trial.py -v
python3 -O -m unittest discover -s . -p test_trial.py -v
sh -n toggle.sh
sh -n reload.sh
```

测试不运行 ADB。保留了原有的 11 项候选和 trace 质量测试，并补充输出目录隔离、无 `assert` 安全门禁、非法 JSON 后继续收集、恢复/试验结果分离、白名单报告及精确清理测试。
