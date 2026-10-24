# 第二 hostapd 进程对照 · 2026-10-24

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`；产品 1.10.0/code13。
本轮只运行研究脚本，不改保存配置、模块、国家码或 SELinux。

## 1. 目标

在 A（link0，36/80）保持运行的情况下，为 B 单独启动第二个原厂 hostapd，
验证 B 能否作为共同 AP MLD 的 link1。A 由 `mlo-control.sh start` 启动，
B 由 `second_hostapd.sh` 启动；两个 daemon 有独立 global/session。

## 2. 过程与修正

1. 第一版直接以配置文件启动第二个 hostapd，B 在 init 阶段失败：
   `Could not set interface <B> hwaddr: Invalid argument`
   → hostapd 以配置文件启动时会尝试设置接口 MAC。
2. 改成与 A 相同的“空 daemon + `ADD` 配置 + `enable`”路径；仍失败，说明
   不是启动方式，而是 B 的 MLD/MAC 参数。
3. 两个 hostapd 同时运行时 `pidof hostapd` 不再唯一；改为排除 A 的 PID，
   要求只剩一个 B PID，否则拒绝继续。
4. B 必须保持 down；若先 `ip link set up`，hostapd 无法设置 link MAC。

## 3. 结果

| 变体 | B 配置 | 结果 |
|---|---|---|
| `pre_add=0, omit_mld=0` | 共同 `mld_addr` + `mld_id=17` | `ADD`/`enable` 失败；日志 `Could not set interface hwaddr: Invalid argument`、`nl80211 driver initialization failed` |
| `pre_add=0, omit_mld=1` | 不带 `mld_addr`，hostapd 自推导 | B native `DISABLED`；`mld_addr` 与 A 不同；`mld_link_id=0`；beacon `Failed to set beacon parameters`；内核 link0 无频率 |
| `pre_add=1` | 先 `ADD_LINK` link1 再启动 | 未改变显式 `mld_addr` 的 MAC 设置失败；不作为共同 MLD 方案 |

`omit_mld=1` 的 B 内核状态：

```json
{"mlo_links_present":true,"links":[
  {"link_id":0,"frequency_mhz":null,"channel_width_enum":null,"center_frequency1_mhz":null}]}
```

A 仍保持 link0 5180/80。

## 4. 解释

- 显式共同 `mld_addr` 在 hostapd init 阶段被 QCA 拒绝设置 MAC，因此第二个
  进程无法带着共同 MLD 地址启动。
- 去掉 `mld_addr` 后，hostapd 把 B 当成自己的 MLD link0，`mld_addr` 与 A
  不同；这不是共同 MLD。
- B 的 149/80 beacon 失败与既有 SCC=3 证据一致：A 在 36/80 时，第二频率
  会被强制同信道策略改写/拒绝。先在 5.8 独立起 beacon 之前处理 SCC。
- 因此“第二个 hostapd 进程”不能产生共同 MLD link1，不能作为 5.2+5.8 的
  实现路径。

## 5. 清理

- 脚本先 TERM B（PID 由排除 A 得到），再删除 B netdev/session，最后
  `mlo-control.sh stop` 停 A；
- 最终无 hostapd、无 `hmlo*` netdev、`links --json` 为 `no_ap`；
- 保存配置/checkpoint、模块、国家码、SELinux 未改；
- 一次失败清理曾遗留 B daemon；已按 `/proc/PID/exe` + cmdline 确认所有权后
  精确 TERM，并停止 A；本轮脚本已修正为先 B 后 A、PID 不唯一即拒绝删除。

## 6. 下一轮唯一目标

按交接文档的原始顺序，先做 **SCC `3→0→3`** 单变量重载：

- 保持 SBS=0；
- 用已验证的 bind + 整模块重载方式，只把 `gWlanMccToSccSwitchMode` 从 3
  改为 0；
- 读回 cfg 与有效 SCC 策略，再恢复 3；
- 确认 A 在 36/80 时，B 的 149/80 不再被改写；
- 通过后再回到共同 MLD/link1 启动（`start-ap` 强制调用或等价入口）。

SCC 未通过前，不再重复第二 hostapd 进程实验。

## 7. 代码

- `tools/research/phy120-mlo/second-hostapd/second_hostapd.sh`
- `tools/research/phy120-mlo/second-hostapd/README.md`
- 依赖：`/data/adb/hu-mlo/mlo-control.sh`、`/data/adb/hu-mlo-research/hu-mlo-nl`
