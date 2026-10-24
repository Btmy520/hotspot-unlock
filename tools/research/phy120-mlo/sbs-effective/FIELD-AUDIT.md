# 四个 SBS 固定探针的静态依据

本文件复用已取得模块的普通 ELF/Capstone 证据，不是 REA 服务证据。静态依据
与运行结果分开；地址均为 `.text` 节偏移，不能直接用作设备运行地址。
模块 SHA-256 和加载 Build ID 见 `manifest.json`。

| 事件 | 函数及偏移 | 指令地址与字节 | 采集语义 |
| --- | --- | --- | --- |
| `init_before` | `policy_mgr_init_sbs_fw_config+0x20` | `0x15d450`，`08c06339` | x0 已通过非空检查，是 policy；w20 保存初始化参数 w1。读取 policy `+0x8f0`、initial w20 和 current `+0x62c` |
| `init_after` | 同函数 `+0x58` | `0x15d488`，`682e46b9` | x19 保存 policy，w20 保留 initial；此前 `0x15d480` 已将 bit26 复制到 current，仅 policy bool 非零分支命中 |
| `capable_snapshot` | `policy_mgr_is_hw_sbs_capable+0x1c` | `0x15a50c`，`08bc5839` | x0 已通过非空检查，读取判断时 policy bool 与完整 current |
| `capable_ret` | 同函数返回 | kretprobe | 函数的 0/1 综合能力返回值 |

探针在目标指令执行之前触发。`+0x8f0` 等于十进制 2288，`+0x62c` 等于
十进制 1580。前两个指令间的日志调用按 AArch64 ABI 保留 x19/x20。

```text
if policy_sbs != 0:
    current_fw.bit26 = initial_fw.bit26
    previous_fw = current_fw
```

这里允许从初始化输入复制一位，不会无条件强制 bit26=1。policy bool 为零时
`init_after` 不命中属于预期；初始化输入也可能先是 0，随后能力就绪时变为
非零，所以不能只取整个阶段的第一条初始化记录。

`policy_mgr_is_hw_sbs_capable` 依次检查 current bit26、WMI 服务 0x55，以及
硬件模式列表首字节 bit5。返回 1 是这些驱动门禁通过的证据，未证明 AP 的 MAC
分配或射频并发。本轮不读取模式列表指针或内容。

| 字段 | 位置或来源 | 边界 |
| --- | --- | --- |
| store `enable_sbs` | debugfs 当前 PSOC cfg store | 配置，不是有效固件状态 |
| policy bool | policy `+0x8f0` | PSOC open 时从 store 复制 |
| initial FW word | 初始化函数 w1，保存在 w20 | 初始化输入，不是用户请求或持续硬件查询 |
| current FW word | policy `+0x62c` | 驱动缓存；后续成功响应也可从 pending 提交 |
| desired/pending FW word | 请求更新函数 w2，保存到 policy `+0x634` | 本轮不采集；请求成功传输不等于固件确认 |
| previous FW word | policy `+0x624` | 前一次 current 备份，不等同启动时 initial |

debugfs 没有提供后三种有效字段的独立读回。`policy_mgr_get_sbs_cfg` 的返回值
是状态码，bool 经第二个指针参数输出，故不能用其 kretprobe 返回 0 表示 SBS 关闭。

原先的静态方案将卸载后 pending 注册标为待验证。attempt-1 已在当前内核上
完成该注册，并在原配置和候选加载阶段捕获四种事件中相应可达事件；原配置因
policy=0 没有 `init_after`，候选则命中。该结果不自动推广到其他内核，也不把
attempt-1 缺失的恢复 trace 补成成功；完整测量仍需三阶段证据。

每阶段重新按模块名注册，卸载前删除本轮探针。哈希/Build ID 不匹配时拒绝套用
偏移。数值集合和事件顺序不等于跨线程的调用配对；未命中、缺捕获或丢失指标
不应解释成关闭或不支持。只导出数值，原始 trace 保留在私有目录。
