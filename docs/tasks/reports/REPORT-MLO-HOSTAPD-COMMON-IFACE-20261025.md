# PHY120 上游 hostapd 共同接口 MLD：首次实测 · 2026-10-25

用户在只读核验和试验说明后明确回复“开始测试”。本轮执行了一次单 A 射频试验：
**到达 AP-ENABLED，但未通过完整结构门禁；A+B 未启动，客户端 2.4+5 MLO 未实现。**
清理后完成无射频 CLI 对照测试，找到可用的控制客户端；没有再次启动 AP。

## 1. 本轮完成项

- 阅读指定的五份交接/报告/设计资料；另做真实设备核验，不以交接替代现状。
- 发现一台在线 USB PHY120；Android 16、真实 UID 0，内核
  `6.1.141-android14-11-o-gb6893081c037`。模块 SHA-256 匹配要求：
  `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`。
- 确认上游 2.12 以相同 `interface=` 归组 MLD；同进程按 A、B 顺序传入配置。
  两份配置均可省略 `mld_addr` / `bssid`，由原有路径生成 link 地址；只保留地址关系布尔。
- 构建静态 AArch64 用户态 hostapd，加入 `fixed_channel=1` 启动门禁。
  保留 HT 扫描和合法性检查，在启动路径要求主副交换/降宽时失败；默认行为不变。
- 单 A（ch36/80，配置 center5210）出现 AP-ENABLED；随后控制查询失败并按门禁停止。
  本轮自有 hostapd、netdev、stage 均清理完成，未进入 A+B。
- 新构建的上游 `hostapd_cli` 在无配置、无接口的 global socket 上返回 PONG。
  将本地 CLI 部署、哈希校验、显式私有 `-s` 与无射频预检接入 runner；修订后仅离线验证。
  最终21项测试、build脚本及生成的RF/无RF launcher/watchdog语法检查通过。
- 仓库起点为 `dev` / `f4ead12a40c2d3fa1d87dc80f72ea0371e7d1c59`。
  75 项既有暂存改动单独保留；仅本报告列出的八个新文件属于本轮提交。

## 2. 技术难点与真实失败

### 只读预检超时

第一次调用在 5 秒限时内报 `adb_command_timeout`，尚未创建 stage/AP。
诊断发现逐个读取 `/proc/*/comm` 的 shell 循环耗时 17.407 秒。
改为一次 `ps -A -o NAME` 后，第二次 baseline 用时约 0.4 秒。
另修复 launcher 写出 watchdog 握手记录早于 `exec hostapd` 的观察竞态：
短时轮询仍必须同时满足 PID/starttime/executable/真实 UID 0，不能仅信标记文件。

### 单 A 未通过验收

`test-20261025-02/events.jsonl` 中相对 runner 启动的时间：

| 秒 | 实测事件 |
| --- | --- |
| 2.236 | 创建自有 AP 接口，ifindex207 / wiphy36 |
| 2.777 | first link0；用户态 valid_links=1 / active_links=1 |
| 2.854 | 独立 watchdog 握手及 hostapd PID/starttime/exe/UID 验证完成 |
| 3.156 | AP-ENABLED |
| 12.528 | vendor hostapd_cli 退出255 |
| 12.529 | `Permission denied`；`device_command_failed` |
| 12.618 | 向本轮已核验进程发 SIGTERM，无 SIGKILL 升级 |
| 13.851 | 自有进程、接口、stage 清理及基线检查通过 |
| 14.007 | QCA 错误计数变化，最终 `kernel_error_count_changed_or_log_wrapped` |

内核日志保留的关键原文（地址已过滤）：

```text
START AP: mode SAP(1) 5180 bw 3 sub20 0
mlo_mgr_ml_peer_exist_on_diff_ml_ctx: MLD ID 0 exists ...
wlan_twt_init_context: Peer object not found ...
```

计数变化：`mlo_mgr_ml_peer_exist_on_diff_ml_ctx` +1、`Peer object not found` +1；
`MLO SAP concurrency check fails` 和 `WLAN_CLIENT_CONNECT_EX event failed` 均 +0。
另有 cnss-daemon 无法打开本轮接口 `rps_cpus` 的日志。

STATUS 失败后尚未执行 GET_INTERFACE helper，**没有 center5210/nested link0 的成功回读**。
START AP 日志只能佐证驱动启动路径记录了5180/bw3，不能替代完整 RF/link 验收。
本轮无站点接入；TWT 的 peer 提示不是客户端 4-way/DP peer 失败证据。
单 A 已出现 diff-context 消息，原因仍需定位，不能仅凭它推断最终物理射频状态。
没有实测到 `-114`，没有执行 B，不能把源码推测当成实测错误。

### 无射频控制通道对照

已有原始上游 hostapd 使用 `-g <private>/global` 且零配置启动，不创建无线接口。
同一服务端、root:root 0700 目录及0770 socket 下：

| 客户端 | 结果 |
| --- | --- |
| vendor CLI，默认 client 路径 | exit255 / Permission denied |
| vendor CLI，显式私有 `-s` | exit255 / Permission denied |
| 新静态上游 CLI，同一显式私有 `-s` | exit0 / PONG |

没有放宽目录权限或 SELinux。此对照证明上游 CLI 是可用替代；vendor CLI 的具体
根因（进程身份变化、策略或其他行为）尚未确认。PONG 不等于 live MLD STATUS 已验证。
服务端受8秒 device-side timeout约束，退出124为预期；随后删除自有控制/helper目录。

### 其他核验限制

准备阶段曾遇本机 ADB 网络沙箱拒绝、shell 引号错误及文件级权限挂载错误，均保留为
工具层故障，修正权限/引用后才采用新读数；本轮仓库写入已恢复。
最终独立核验第一次误用 `/sys/module/kiwi_v2/initstate`，该项未通过；没有据此声称模块
卸载。确认真实 sysfs 名称为 `qca_cld3_kiwi_v2` 后重新全量核验，结果为 live。
静态链接保留 glibc dlopen/name-lookup 警告，有限启动/PING 测试不证明所有运行功能可用。

## 3. 下一轮具体目标

1. 先只读复核设备；在已说明的短时试验范围内先验证修订 runner 的零配置 PING、
   私有 CLI 与清理流程。无 PONG 不允许创建 AP netdev。
2. 单 A 获取 `LINKID 0 STATUS` 和现有只读 GET_INTERFACE，严格检查5180/80/5210，
   同时定位为什么单 A 就新增 diff-context / TWT peer 消息。保留现有错误停止门禁。
3. 仅单 A 全部门禁通过并清理后，才按同 interface、一个 hostapd、A先B后尝试
   A ch36/80/center5210 link0 + B ch6/20/center2437 link1；不采用独立 B/add-link 回退。
4. 共同 QCA context 必须有只读 vdev→MLD 等证据。之后才考虑有 A/B station、4-way、
   DP peer、MLO_STATUS 的客户端试验；无 A station/link 证据不能宣称客户端 MLO。

源码依据（上游未补丁2.12）：`src/ap/hostapd.c:3206` 按 iface 匹配 MLD，`:3181`
顺序分配 link ID；`hostapd/main.c:184` 复用 drv_priv，`:196/:242/:319` 处理地址；
`driver_nl80211.c:15414` ADD_LINK ACK 后更新用户态位图；`ctrl_iface.c:4818`
处理 LINKID。`main.c:959/:989/:1089` 允许零配置 global 模式，驱动循环不运行。

`fixed_channel` 仅覆盖启动扫描/HT合法性调整，不覆盖运行期20/40共存、DFS/CSA或
firmware内部变更。固定RF目标仍需实测；没有绕过扫描、动态选信道或强制QCA policy。

## 4. 修改文件（完整路径）

1. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/0001-fixed-channel-fail-closed.patch`
2. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/build.config`
3. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/build.sh`
4. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/build-manifest.json`
5. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/probe.py`
6. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/README.md`
7. `/home/btmy520/RustroverProjects/wifi7hotspot/tools/research/phy120-mlo/upstream-common-iface/test_probe.py`
8. `/home/btmy520/RustroverProjects/wifi7hotspot/docs/tasks/reports/REPORT-MLO-HOSTAPD-COMMON-IFACE-20261025.md`

二进制、日志及本机输出副本不加入 Git。输出根目录：
`/home/btmy520/Documents/Codex/2026-10-25/hotspot-unlock-phy120-mlo-home-rustroverprojects/outputs`。

## 5. 关键代码/命令

```sh
# 本地用户态构建，输出目录须不存在；不安装或构建内核模块。
bash tools/research/phy120-mlo/upstream-common-iface/build.sh \
  /tmp/hostapd-2.12.tar.gz /absolute/new-build-directory
# 默认仅打印计划，不调用 ADB。
python3 tools/research/phy120-mlo/upstream-common-iface/probe.py --plan
python3 -m unittest discover \
  -s tools/research/phy120-mlo/upstream-common-iface -p test_probe.py -v
# 无射频对照的核心命令；均在本轮自有私有目录中执行。
hostapd -g <private-control-directory>/global
hostapd_cli -p <private-control-directory> -i global -s <private-client-directory> ping
# 射频试验失败的控制命令：vendor CLI退出255。
/vendor/bin/hostapd_cli -p <owned-control-directory> -i <owned-interface> raw LINKID 0 STATUS
# 修订后的控制查询使用stage内的上游CLI及显式-s；本轮未再次做live STATUS。
<owned-stage>/hostapd_cli -p <owned-control-directory> -i <owned-interface> \
  -s <private-client-directory> raw LINKID 0 STATUS
```

执行入口仍要求 `--execute --approval temporary-fixed-channel-beacon-probe-approved`，
并明确提供本地 `--binary`、`--cli-binary`、新的 `--evidence-dir`。命令标志不是用户
授权本身。本轮用户授权已执行；本轮停止射频后仅继续诊断、脚本修复和记录。

## 6. 证据

本轮输出目录相对路径：

- `readonly-baseline-20261025.json`：初始只读核验。
- `test-20261025-01/events.jsonl`：仅预检超时，无 AP。
- `test-20261025-02/events.jsonl`：单 A 实际运行、失败、清理及QCA增量。
- `test-20261025-02/qca-permission-diagnostics.txt`：过滤后的内核相关错误。
- `test-20261025-02/control-socket-check.json`：第一次无射频 vendor CLI 对照。
- `test-20261025-02/control-socket-check-upstream.json`：同socket vendor失败/upstream PONG。
- `test-20261025-02/readback-wrong-sysfs-path.json`：保留错误 sysfs 路径造成的失败项。
- `test-20261025-02/final-readback.json`：独立最终核验，非runner自报restored。
- `validation.json`：最终离线测试/语法/产物校验；不替代硬件验证。
- `git-delivery.json`：提交号、精确路径及非本轮index一致性校验。

hostapd SHA-256：`8110662bb06a7d0992669abfe3e66373a303b6eda30832d49d66aacf0d38df12`。
CLI SHA-256：`1ec6565c548451bd20e9be832e6447914016e207daf886da1e9f771a0b319264`。
补丁 SHA-256：`e0e4e1d184d4f82de8d3524d11d968ccb1bd78f3e263e2f0ac4af6746f368061`。
本地源码压缩包 SHA-256：`f43502561c28ba47ab77e18e1a973d07361c68cc8b14178e619bd5796b70eabd`；
关键源码与压缩包匹配，但未独立校验上游签名。

历史 REA Evidence ID：
`ev_8f2cc84ef25a4387ff44451dad1e2302050699f8a711654ee6e47c80302e7e89`。
本轮没有新 REA Evidence ID；该历史ID不是本轮live证据。

用户态 `valid_links` / `num_links` 不能证明QCA共同context；本轮无A/B station、
4-way、DP peer或客户端MLO_STATUS结果。原始标识符仅瞬时内存处理，输出不含完整MAC、
设备序列号或口令；hostapd stdout仅白名单投影，IE hexdump丢弃，syslog禁用。

## 7. Git 提交

仅第4节八个精确路径执行 `git add -- <paths>` 及 `git commit --only -- <paths>`。
提交前后比较非本轮index的mode/blob/stage/path，保留既有75项暂存改动。
最终提交号及检查结果记录在输出 `git-delivery.json` 与交付消息，不在提交内容中自引用。

## 8. 设备最终状态

最终独立读取的检查全部通过；准确时间见 `test-20261025-02/final-readback.json`（Asia/Shanghai）。
SCC=3、SBS=0（`loaded_cfg_store`，不是firmware有效policy证明）；真实UID0、模块live、
哈希匹配，SELinux Enforcing。hostapd=0、AP=0、本轮watchdog=0；Wi-Fi enabled，
wlan0未连接，wiphy36。

扫描范围 `/data/local/tmp/hu-upstream-*`、`/data/vendor/wifi/hostapd/hu-upstream-*`、
`/data/adb/hu-dualband-*`、`/data/adb/hu-scc-*`、`/data/local/tmp/hu-ctrlcheck-*`、
`/data/vendor/wifi/hostapd/hu-ctrlcheck-*` 内stage=0。
既有 `/data/adb/hu-mlo`、`/data/adb/hu-mlo-research` 均存在且保留。
原 `/data/local/tmp/hostapd-2.12-static` 未替换。

恢复仅对身份核验通过的本轮hostapd发TERM，移除本轮接口和私有目录；本次无KILL升级。
没有模块reload、强制policy、vendor覆盖或持久化修改。无法用正常清理解决的驱动状态
仍需用户另行决定恢复方式，脚本不自动处理。

## 9. 未实现/未验证项

- 修订CLI/PING集成仅通过离线覆盖，未再次在设备上执行；live MLD STATUS仍未验证。
- 单A完整RF/link回读未完成，新增QCA diff-context/TWT提示未解释。
- 同interface A+B结构、两个真实link vdev、共同QCA MLD context均未验证。
- 客户端2.4+5 MLO未实现；无聚合吞吐或双链路接入证明。
- fixed_channel各失败分支的硬件触发、运行期信道保持与异常驱动恢复未验证。
- 未编译/加载内核模块，未直接修改QCA policy/MLD内部数据，未覆盖vendor或持久化。
  5.2+5.8不再尝试，6GHz未启用，非MLO默认/回退能力保持。
