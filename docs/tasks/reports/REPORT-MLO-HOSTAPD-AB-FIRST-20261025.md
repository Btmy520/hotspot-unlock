# PHY120 上游 hostapd：先验 A+B 的实测与定位 · 2026-10-25

用户明确调整顺序为“可以先验证A+B再定位问题”，中断后又回复“继续开始”。
本轮按该授权执行一次共同接口 A+B 短时试验。
**A 启动后，B 的 beacon 设置返回 -114；A+B 未成立，客户端 MLO 未实现。**

## 1. 本轮完成项

- 中断前仅改调度脚本并做离线测试，没有发射；恢复后在18:31重新只读核验，
  确认一台在线PHY120、Android16、真实UID0、内核及QCA模块哈希匹配。
- 新增显式 `--sequence ab-only`；默认仍为 `a-then-ab`。
  只改变试验顺序，保留PING、身份、固定信道、watchdog、清理和QCA错误门禁。
- 25项离线测试通过，包括AB-only只执行一次、失败不重试/回退、默认单A失败仍阻止AB。
- 手机端首次实际通过新版零配置global PING预检及自有服务端清理。
- 一个hostapd进程、一个netdev、相同interface的两份配置按A→B加载：
  A ch36/80/center5210 link0；B ch6/20/center2437 link1。
  省略mld_addr/bssid，用上游自动地址路径；拒绝全部客户端，不使用口令。
- 记录A+B实际失败、独立完成清理复核；之后仅做日志读取、源码与本地模块静态分析。

## 2. 技术难点/真实失败

时间均相对于本次runner启动，不是AP持续发射时间：

| 秒 | 实测 |
| --- | --- |
| 2.776 | 无配置global socket返回PONG |
| 3.567 | 预检服务端清理验证完成 |
| 4.253 | 创建本轮唯一AP接口，ifindex212 / wiphy36 |
| 4.656 | first link0，用户态位图1 |
| 4.657 | non-first link1，用户态位图3 |
| 5.026 | 一次AP-ENABLED |
| 5.030 | `Beacon set failed: -114 (Operation already in progress)` |
| 5.030 | `Failed to set beacon parameters`；随后AP-DISABLED |
| 5.265 | `hostapd_exited_during_observation` |
| 6.579 | 自有进程/接口/stage清理及基线通过 |
| 6.748 | 最终失败，保留hostapd退出原因及QCA错误计数变化 |

内核日志显示**同一vdev 2**依次收到：

```text
START AP: mode SAP(1) 5180 bw 3 sub20 0
send_vdev_start_cmd_tlv: vdev_id 2 freq 5180 ... center_chan 5210 center_freq2 0 ...
AP started vid 2 freq 5180 BW 2
START AP: mode SAP(1) 2437 bw 1 sub20 0
...
Ap stopped vid 2 reason=0
vdev 2 destroyed successfully
```

以上是驱动请求/WMI发送及完成日志；不同层的BW枚举不可直接混用，不能代替独立的
GET_INTERFACE实测。hostapd过早退出，本轮未到10秒后的STATUS/kernel-link采样。
没有成功B ENABLED、独立B vdev、A/B station或客户端链路证据。

本次QCA错误增量：

- `mlo_mgr_ml_peer_exist_on_diff_ml_ctx` +1。
- `Peer object not found` +1；具体日志来自 `wlan_twt_init_context`。
- `MLO SAP concurrency check fails` +0。
- `WLAN_CLIENT_CONNECT_EX event failed` +0。

跨MLD context提示发生在A的5180启动期间，早于B的2437请求，不能仅归因于B。
另有 `wlan_vdev_get_bss_peer_mld_mac: not able to find bss peer for vdev 2`、
`dp_peer_setup_be: Unable to dp peer setup` 等初始化错误。无客户端接入，不能写成
客户端4-way/DP建立失败。hostapd自行退出；本轮RF进程无需TERM/KILL，预检进程正常TERM。

取日志时第一次把 `/proc/uptime` 当作dmesg时间窗，得到空筛选结果；两者在该设备
当前读数并不相同。随后按本轮唯一接口名锚定内核时间窗，取得55行过滤日志。
空筛选不作为“无内核错误”证据。原始标识符/IE hexdump不落盘。

## 3. 定位结果与下一轮具体目标

上游源码排除了“配置漏传MLO link ID”这一解释：

- `src/ap/beacon.c:2693–2695` 设置mld_ap和mld_link_id。
- `src/drivers/driver_nl80211.c:5757` 的NEW_BEACON是START_AP别名
  （`nl80211_copy.h:1453`）；`:5820–5826` 写入NL80211_ATTR_MLO_LINK_ID，
  `:6031` 放频率参数，`:6120` 发送。
- `hostapd/main.c:184–185` 复用首link的drv_priv；共同interface模型预期为
  相同IFINDEX、不同link ID。
- ADD_LINK在 `driver_nl80211.c:15413–15421` 等待ACK；成功后 `:15434–15435`
  直接置用户态位图。ACK并不回读QCA vdev映射，位图3不能证明两个vendor vdev。

同哈希历史REA记录了ADD_LINK空实现；旧同netdev运行报告也观察过“请求link1仍选
vdev2/context link0，命中已有beacon分支并返回-114”。历史报告来自另一轮实验，
不能改写成本次2.4+5的动态探针证据。本次新增证据是相同vdev的双频START_AP日志、
上游hostapd真实-114及新版预检/清理结果。两类证据相互支持。

本轮重新对与设备哈希一致的本地模块做REA/Ghidra反编译，得到：

```c
// wlan_hdd_cfg80211_add_intf_link
return 0;

// wlan_hdd_cfg80211_start_ap，反编译变量名，不是原始源码
plVar1 = (long *)(param_2 + 0xd160);
plVar26 = (long *)*plVar1;              // 本函数中该指针仅赋值一次
...
if (plVar26[0x10f] != 0) {             // 64位指针索引，对应 +0x878
    iVar10 = -0x72;                    // -114 / EALREADY
    goto LAB_00403ab0;
}
// 新beacon分配发生在上述检查之后
```

这说明同netdev的默认context若已有beacon，第二次请求会在分配新beacon之前被拒绝。
本次“两个频率都在vdev2 + -114”与该分支吻合。这里的函数内分支来自**静态证据**，
本轮没有重跑旧kprobe，也未动态观察beacon指针；不能把反编译写成新的函数内运行探针。
偏移仅用于这个已核验模块的静态定位，不用于写内存、编译模块或绕过保护。

下一轮具体方向：只读追踪 `hdd_open_adapter`、`mlo_dev_ctx_init` 与
`wlan_mlo_mgr_mld_vdev_attach` 的SAP创建/调用关系，寻找可使**两个不同vdev在创建时
获得共同MLD身份**的受支持入口，并核对对应删除生命周期。若需要补充用户态取证，
仅输出netlink命令、IFINDEX、link ID、频率及返回码，保持标识符过滤。

当前不能靠重复同netdev START_AP、删除-114保护、修改policy返回值或重复mld_addr
补齐第二个vdev。未找到有依据的入口前，保留已有2.4+5结构性AP结论及非MLO回退。
不恢复双5实验，不启用6GHz；内核模块仍受精确源码/headers/Module.symvers及独立授权门禁。

## 4. 修改文件（完整路径）

1. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/probe.py`
2. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/test_probe.py`
3. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/README.md`
4. `/home/btmy520/RustroverProjects/wifi7hotspot/docs/tasks/reports/REPORT-MLO-HOSTAPD-AB-FIRST-20261025.md`

前轮二进制及固定信道补丁未改。日志/分析输出不加入Git。交付输出根目录：
`/home/btmy520/Documents/Codex/2026-10-25/hotspot-unlock-phy120-mlo-home-rustroverprojects/outputs/ab-first-20261025`。

## 5. 关键代码/命令

```sh
python3 tools/research/phy120-mlo/upstream-common-iface/probe.py \
  --plan --sequence ab-only

# 实际执行参数形态；路径须指向已核验二进制与新建证据目录。
python3 tools/research/phy120-mlo/upstream-common-iface/probe.py \
  --execute --approval temporary-fixed-channel-beacon-probe-approved \
  --sequence ab-only --binary <local-hostapd> --cli-binary <local-upstream-cli> \
  --evidence-dir <new-evidence-directory>
```

核心调度仅把single_A调用置于 `sequence == "a-then-ab"` 条件内，AB仍执行完整
run_phase。配置仍含fixed_channel=1、mld_ap=1、logger_syslog=0、macaddr_acl=1、
max_num_sta=0。CLI一律使用本轮上传副本及显式私有-s目录。

## 6. 证据

输出目录内：

- `baseline.json`：18:31重新只读核验。
- `run-context.json`：用户授权顺序、runner哈希及试验开始时刻。
- `attempt-01/events.jsonl`：完整白名单事件、PING、link对象、-114及清理。
- `kernel-window-filtered.txt`：本轮唯一接口锚定的55行内核日志，标识符已过滤。
- `final-readback.json`：最后一次独立设备状态，具体时间见文件。
- `validation.json`：25项离线检查及验证边界。
- `git-delivery.json`：精确提交路径、提交号与既有暂存改动一致性。

模块SHA-256：`e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`。
hostapd SHA-256：`8110662bb06a7d0992669abfe3e66373a303b6eda30832d49d66aacf0d38df12`。
CLI SHA-256：`1ec6565c548451bd20e9be832e6447914016e207daf886da1e9f771a0b319264`。

历史REA ADD_LINK证据：
`ev_9b272e9554b37fb6517a0c1134cd63c5d9be05a24ddd3a56c4f443955be77ade`。
历史policy证据：
`ev_8f2cc84ef25a4387ff44451dad1e2302050699f8a711654ee6e47c80302e7e89`。
本轮新的REA Evidence（Ghidra 12.1.4；本地模块SHA与设备相同）：

- ADD_LINK：`ev_c67055167d85a2e35f1dbd3d1291de2da2816b94f45aeca3665c9478d5b69daf`，
  完整记录 `wlan_hdd_cfg80211_add_intf_link.json`。
- START_AP：`ev_fd360bc9fd4ef1361b30488426a03a250825f60ef93eac30d790136c21266972`，
  完整记录 `wlan_hdd_cfg80211_start_ap.json`；摘录 `start-ap-selected-pseudocode.txt`。

当前会话没有已连接的REA MCP工具，shell PATH也没有rea。使用本机已有6.4.0公开CLI
launcher及已有Ghidra/JDK；仅为子进程指定GHIDRA_INSTALL_DIR/JAVA_HOME，没有安装、
更新或改写工具注册/系统环境。CLI native会话在操作后关闭，未执行目标模块。
REA/Ghidra输出是反编译推断，不是原始源码或本次函数内执行观测。

## 7. Git 提交

基线 `8f38a49160475d6431393462ec4335d61f2a6286`，分支dev。
只提交第4节四个精确路径；不reset、不add-all、不混入既有75项暂存文件。
提交号及提交前后非本轮index的mode/blob/stage/path比较结果见 `git-delivery.json`。

## 8. 设备最终状态与恢复

runner清理后：SCC=3、SBS=0，hostapd/AP=0，本轮stage删除；Wi-Fi enabled，
wlan0未连接。最终再独立只读核验，准确时间及各检查见 `final-readback.json`。
SCC/SBS来源loaded_cfg_store，不代表firmware有效policy证明。

模块及原始临时hostapd未替换。既有 `/data/adb/hu-mlo`、`/data/adb/hu-mlo-research`
保留；扫描覆盖本轮hu-upstream和既有hu-dualband/hu-scc/hu-ctrlcheck临时目录范围。
未加载/编译内核模块，未改QCA policy/内部MLD数据，未覆盖vendor、未持久化系统设置。
仅本轮用户态临时服务、配置、netdev、socket及watchdog经历创建和清理。

## 9. 未实现/未验证项

- B未ENABLED；两个独立vdev、共同QCA MLD context、双频完整回读未成立。
- hostapd在STATUS采样前退出；本轮没有live MLD STATUS或GET_INTERFACE样本。
- 无客户端station/link、4-way、MLO_STATUS或聚合吞吐证明。
- diff-context与A初始化peer错误的完整原因未解决，不能将本次失败归结为单一日志。
- 没有尝试删除已有beacon防护、强制policy、NOP vendor hostapd或猜测内核ABI。
