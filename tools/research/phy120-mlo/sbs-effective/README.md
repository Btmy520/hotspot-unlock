# PHY120 SBS 有效策略观测

本工具在现有 SBS 单字节实验上增加四个只读探针，检查 `enable_sbs=1` 是否进入
policy、是否将初始化输入的 bit26 复制到驱动 current 缓存，以及驱动的 SBS 综合
能力判断。它是独立研究工具，不进入正式 App、APK 或产品 Rust core。

## 使用前提

- 已授权 ADB 和实际 UID 0 的 `su`；UI 选择 Root 不能替代执行身份检查。
- Wi-Fi 已开启但未连接，没有 AP 或 hostapd；执行前没有现存 kprobe。
- 当前固定 PHY120 配置、模块及参数匹配 `manifest.json`。原 INI SHA-256 为
  `015879dc234594e7c2ea2cb8ec7fa58e2f1cdd909dc8c2b651414fd10e67e4d7`。
- 原 QCA 模块 SHA-256 为
  `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`。
  复用的 reader 要求加载模块 Build ID 为
  `1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`，并在配置读回时核验。
- 仓库中已有 `tools/research/phy120-mlo/sbs-switch/run_trial.py`、
  `policy-reader/collect_policy_config.py`，以及已构建的
  `policy-reader/target/aarch64-unknown-linux-musl/release/hu-root-policy-read`。

Root 部署复用现有 owner 标记、可信父目录链、逐文件哈希和精确清理合同，信任
Android system UID 1000 与 Root。候选经 stdin 放入 `/data/adb` 下的独立私有
目录，避免先在 shell 可替换的目录中准备 Root 执行文件。

## 三阶段与恢复

运行器只改变 `END` 之前唯一的 `enable_sbs=0` 中一个字节，得到 `1`；其他
内容不变。原 INI 不被原地修改，候选只临时 bind 到固定 persist 路径。

1. `baseline-reload`：使用原配置卸载并加载同一模块，记录原 policy 和 bit26。
2. `candidate-runtime`：临时绑定候选后重载，记录 policy、初始化输入及 current。
3. `restored`：核对 mount ID 和候选 inode，撤销挂载；在原视图下再次重载并
   记录恢复阶段，确认配置 store 返回 `0`、原模块参数及 Wi-Fi 状态。

每次卸载前先采集并移除本轮探针，再检查模块无引用、无 holders、无剩余相关
探针；不强制卸载。加载始终是 `insmod "$MODULE"`，不传额外模块参数。
脚本中的 `PARAMS` 只用于读取和比较原参数，不会作为参数传给 insmod 或写入 sysfs。

初始化可能发生在 insmod 返回之前。因此每个阶段在模块卸载后注册带模块名的
pending 探针，然后加载同一模块。四探针定义与指令依据见 `FIELD-AUDIT.md`
和 `manifest.json`。每次均重新注册，不复用上一轮运行地址；使用独立 128 KiB
trace 实例，不修改全局 tracing 开关。

EXIT/TERM 清理先停止观测、撤销本轮挂载，再按需恢复原模块与 store=0。
如果观测出错，恢复路径仍继续；必要时不带探针完成恢复。这样能恢复无线状态，
但没有恢复阶段 trace 时，本次三阶段测量仍不完整。恢复未知时保留 stage，
不自动重复实验，也不递归删除目录。

## 执行与时限

每次使用新输出目录，其父目录必须已存在；示例中的设备和路径由操作者替换。
这条命令会临时中断 Wi-Fi 并重载原厂驱动，不是只读主机分析。

```sh
python3 run_effective.py \
  --serial DEVICE_SERIAL \
  --repo /path/to/wifi7hotspot \
  --output /path/to/existing-parent/sbs-effective-new
```

| 限制 | 时间 |
| --- | ---: |
| 远端主执行，超时发送 TERM | 300 秒 |
| TERM 后恢复宽限，届满发送 KILL | 180 秒 |
| 主机等待远端执行上限 | 510 秒 |

上述时限不是 `300 + 180 + 510` 的顺序累加；510 秒包住远端执行及宽限并保留
通信余量。主机断开不主动撤销远端恢复流程。内核不可中断睡眠等情况无法由这些
用户态时限保证终止，超时不能被当作恢复成功。

## 输出与含义

- `private/` 保存原 INI、候选、原始 stdout/stderr、trace、状态和 owner 会话。
  它不属于公开交付，不应加入 Git、补丁或交付压缩包。
- `checks/effective.json` 只公开白名单状态、哈希、固定 journal token 和数值。
  trace 的进程、地址、时间前缀不会复制到报告。
- `trial_exit`、`cleanup_state`、`stage_removed` 和 `measurement_succeeded` 分开
  记录。只有退出成功、恢复及证据完整、三阶段采集质量合格且各阶段观测到初始化，
  `measurement_succeeded` 才为 true；这不等于 SBS 射频、HBS 或 MLO 已开启。

解析器要求设备采集 marker、主机各文件取回、每 CPU 丢失指标、trace 条数和
kprobe missed 指标均有效。质量失败时 counts 及 summary 的各字段为 `null`；质量合格但
某事件没命中时是次数 0，某字段没观察到时是空数组。cfg=0 时没有 `init_after`
是预期行为。公开 events 是逐行数值观察，不提供跨线程 entry/return 配对保证。

`initial_fw` 是初始化输入，`current_fw` 是驱动配置缓存；其 bit26 使用
`(word >> 26) & 1` 计算。current 不是独立硬件寄存器读回；`capable_ret=1`
只证明驱动综合能力判断通过。请求的 pending/desired word 在另一条 WMI 链中，
本工具没有采集或主动修改。报告始终将 `independent_hardware_readback` 和
`hbs_or_mlo_verified` 标为 false。

## 已有验证范围

2026-10-24 的 attempt-1 已实际在模块卸载后注册 pending 探针，并在后续加载中
捕获原配置及候选阶段的初始化和能力事件，两个阶段采集质量均通过。这使 pending
注册及早期命中具备当前设备的实测依据。

该次试验因 Wi-Fi enabled 等待失败，远端退出码为 1；最后 store=0、清理为
`restored`、stage 已删除，但没有恢复阶段 trace，`measurement_succeeded=false`。
因此它只能证明上述注册和局部观测能力，不能当作完整三阶段验收。后续运行结果应
以各自报告为准；本说明不预先声明其他 attempt 成功。

同日 attempt-2 已完成三阶段：cfg store、policy、能力查询时 current bit26 和
capability 返回均为 0→1→0；trial_exit=0、cleanup=restored、stage_removed=true。
基线阶段使用了一次有限 enable 重试，后两阶段无需重试。三个阶段均通过采集质量检查。
每阶段初始化的早期输入仍有 0，后续输入 bit26=1，不能把所有初始化样本称为 1。
完整结果见仓库 `docs/tasks/reports/REPORT-SBS-EFFECTIVE-20261024.md`。

模块重建使接口编号等原始状态改变；原始 preservation 对比因而失败，这与配置、
checkpoint、属性及执行资产保持一致分别报告。并未验收实际双 AP、HBS 或 MLO。

26 项主机测试（解析 12、启用重试 11、恢复控制流 3）与语法检查不接触设备：

```sh
python3 -m unittest discover -s . -p 'test_*.py' -v
python3 -O -m unittest discover -s . -p 'test_*.py' -v
sh -n effective.sh
```
