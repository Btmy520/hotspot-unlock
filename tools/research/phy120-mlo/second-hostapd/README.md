# 第二个 hostapd 进程对照

研究工具，不是产品功能。先由 `mlo-control.sh start` 启动 link0（A），再为
B 启动第二个原厂 hostapd，验证“B 单独一个进程能否成为共同 MLD 的 link1”。

## 用法

```sh
second_hostapd.sh <pre_add_link:0|1> <omit_mld_addr:0|1>
```

- `0 0`：B 配置带共同 `mld_addr`，不预加 link1。
- `0 1`：B 配置不带 `mld_addr`，hostapd 自行推导 MLD 地址。
- `1 0/1`：先用 `hu-mlo-nl add-link` 在 B 上加 link1，再启动 B hostapd。

脚本先启动 A，创建 B netdev；**B 必须保持 down**，否则 hostapd 无法设置
link MAC。B 用空 daemon + `ADD` 加载配置（与 A 相同路径），不用配置文件直接
启动；后者会在 init 阶段设置 MAC 并失败。

## PHY120 结果（2026-10-24）

| 变体 | 结果 |
|---|---|
| `0 0` 显式共同 `mld_addr` | `Could not set interface hwaddr: Invalid argument`；`ADD` 后 `enable` 失败，B 未启动 |
| `0 1` 不带 `mld_addr` | B 作为**独立** MLD link0 启动（`mld_addr` 与 A 不同），但 beacon `Failed to set beacon parameters`，native `DISABLED`，内核 link0 无频率 |
| `1 *` 预加 link1 | 未改变显式 `mld_addr` 的 MAC 设置失败；不作为共同 MLD 方案 |

结论：第二个 hostapd 进程不能产生共同 MLD 的 link1。显式共同 `mld_addr` 在
hostapd init 阶段被 QCA 拒绝设置 MAC；去掉后 B 变成另一个 MLD link0，且
149/80 beacon 失败（与 A 的 36/80 受 SCC=3 强制同信道的影响一致）。

## 清理

脚本先停 B、删 B netdev/session，再停 A；结束后无 hostapd、无 `hmlo*`、
`links --json` 为 `no_ap`。不改保存配置/checkpoint、模块、国家码或 SELinux。

## 下一步

优先做 SCC `3→0→3` 单变量重载，确认 5.8 GHz 不再被改回 36；否则 A 在 36/80
时 B 的 149/80 无法独立起 beacon。SCC 通过后再回到共同 MLD/link1 启动。
