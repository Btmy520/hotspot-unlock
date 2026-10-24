# 两 netdev 共同 AP MLD 对照

这是受控研究工具，不是产品激活后端。它在同一台原厂 hostapd 中加载两个
`mld_ap=1`、相同 `mld_id` 的接口，验证两条 link 是否能进入同一 AP MLD。
它不会修改保存的热点配置、checkpoint、厂商策略、国家码或 SELinux 状态。

## 结果摘要（PHY120 / 2026-10-24）

| 变体 | 第二接口 | native 结果 | 内核结果 |
| --- | --- | --- | --- |
| V1 自动 MLD 地址 | 149/80 | `HT_SCAN`，`mld_addr` 与 A 相同、`mld_link_id=1` | 无 link1 |
| V3 显式 `mld_addr` | 149/20 | `enable` 返回 `FAIL`，beacon `-114` | 无 link1 |
| V3 显式 `mld_addr` | 149/80 | `HT_SCAN`，MLD 身份相同 | 无 link1 |

日志显示 hostapd 在第二接口的 `START_AP` 中仍使用第一个 netdev 的 ifindex；
QCA 的 `wlan_hdd_cfg80211_add_intf_link` 是 8 字节 `mov w0, wzr; ret` 空实现，
`mlo_ap_vdev_attach` 只把已有 vdev 标记为 MLO，不创建第二个 vdev。因此当前
构建下用户态无法完成双链路 AP MLD；单链路（link0）仍可运行。

## 使用

```sh
python3 prepare_mld_pair.py --b-width 80 --explicit-mld-addr
python3 run_mld_pair.py --serial <USB_SERIAL> --timeout 200
```

`prepare_mld_pair.py` 只在本地生成随机凭据和 `current-session.json`；不会
执行 ADB 或设备命令。`run_mld_pair.py` 上传已审阅的会话文件、执行一次有界
试验、拉取脱敏证据，并在失败时保留清理结果。它不会自动重试。

输出目录为 `checks/runs/<UUID>/`（已 gitignore）。原始日志、SSID、MAC、
口令和 checkpoint 不进入 Git。
