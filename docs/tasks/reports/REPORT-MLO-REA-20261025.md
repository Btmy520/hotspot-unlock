# B HT_SCAN 的底层核对与 REA 可用性 · 2026-10-25

> 后续已安装 Ghidra 12.1.4 并完成 REA 分析；实际 Evidence 见
> [REA/Ghidra 报告](REPORT-MLO-REA-GHIDRA-20261025.md)。本文件保留首次
> REA 不可用时的边界说明。

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`；产品 1.10.0/code13。
本轮目标：在共同 MLD 36/80 + 149/80 仍让 B 停在 `HT_SCAN` 后，用 REA
读取底层实现；若 REA 不可用，退回已有 ELF/Capstone 证据并说明边界。

## 1. REA 实际调用结果

```text
npx -y rea-agents@6.4.0 search /tmp/hu-qca.ko mlo_ap_vdev_attach --kind procedures
  -> error: Analysis failed / code: provider_timeout
     Hopper bridge readiness timed out; possible loader/license dialog

npx -y rea-agents@6.4.0 inspect-binary-layout /tmp/hu-qca.ko
  -> error: provider_unavailable
     pwntools-elf requires REA_PWNTOOLS_PYTHON with pwntools/pyelftools/unicorn

rea doctor
  -> ghidra: missing (GHIDRA_INSTALL_DIR not set)
  -> ida: not configured
  -> hopper: installed but bridge not ready
```

**本轮没有取得 REA Evidence。** 下面的结论是已有普通 ELF / Capstone 静态证据
加真机日志，不是 REA 结果。

## 2. 固定身份

- QCA 模块 SHA-256：`e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`
- Build ID：`1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`
- vendor hostapd SHA-256：`0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b`
- 实验：SCC=0，同一 hostapd，`mld_id=17`，A 36/80 link0，B 149/80 link1

## 3. B 为什么停在 HT_SCAN

### 3.1 hostapd 复用第一个接口的 driver private

真机 hostapd 日志显示：

- A 正常 `MLD: add link_id=0`、`START AP: 5180 bw 3`；
- B ADD 时 `MLD: Found matching MLD interface`、
  `MLD: Set link_id=1, mld_addr=fa:c4:fa:be:cf:5f, own_addr=...`；
- 但 B 的 scan 请求打印在 A 的接口名上，`SCAN_RESULTS` 也回到 A；
- B native 最终 `state=HT_SCAN`，`mld_id=17`、`mld_link_id=1`，
  内核 B 没有 `MLO_LINKS`，A 只有 link0。

这与 vendor hostapd 的 MLD 设计一致：同一 `mld_id` 的第二个接口复用第一个
MLD 接口的 `drv_priv`，因此扫描/START_AP 仍发到第一个 netdev。SCC=0 只解决
149 不被改写，不解决事件归属。

### 3.2 QCA 的 add_link 是空实现

`wlan_hdd_cfg80211_add_intf_link`（`.text+0x2008f8`，8 字节）：

```text
mov w0, wzr
ret
```

即 nl80211 `ADD_LINK` 返回 0，但不创建第二 vdev。hostapd 期望驱动在第一个
netdev 上完成多 link 创建；QCA 没有实现。

### 3.3 attach 只发生在 START_AP 路径

`mlo_ap_vdev_attach`（`.text+0x4ecfa4`）只把传入的 vdev 标记为 MLO、写
link ID，不创建 vdev。其调用点：

- `wlan_hdd_mlo_update`（`.text+0x21c2b8`）：从 beacon 的 Multi-Link IE
  读取 link ID，成功后调用 attach；
- `wlan_hdd_start_sap`（`.text+0x24a7e8`）：只有在
  `[adapter+0x85e]` 已被 `wlan_hdd_mlo_update` 置位时才 attach；
- `hdd_restart_sap`。

没有在模块重定位表中找到从 vendor subcmd/debugfs 直接调用
`wlan_mlo_mgr_mld_vdev_attach` 的入口；该符号也没有直接 CALL 引用
（可能通过函数指针）。

### 3.4 结论

B 的 `HT_SCAN` 是 **hostapd 把 B 的扫描事件归到 A + QCA add_link 空实现**
共同造成的；不是 SCC/信道问题。即使 hostapd 继续给 B 发 START_AP，QCA 仍会
落到 A 的 vdev，命中已有 beacon 的 `-114` 分支。

## 4. 还剩的用户态路径

1. **对 B 自己发 START_AP**：B 的 netdev 已存在时，用
   `NL80211_CMD_START_AP` 带 `MLO_LINK_ID=1`、`MLD_ADDR`、149/80 的
   beacon/probe response；QCA 的 `wlan_hdd_mlo_update` 才有机会在 B 的
   adapter 上置位并 attach。
   - 需要合法的 Beacon head/tail、SSID、crypto 等属性；
   - 最现实的取法：先让 B 以独立 AP 启动，抓取 hostapd 发出的 START_AP
     netlink 消息，再补 link_id/MLD 属性重放；
2. **QCA vendor/debugfs**：需要 REA 或 Ghidra/IDA 继续找函数指针表/命令表里
   是否有 MLD vdev attach 的可达入口；
3. **驱动补丁**：实现 `add_link` 或暴露 attach 入口；不在当前产品范围。

## 5. 下一步

- 优先做“抓 B 独立 AP 的 START_AP → 补 link1/MLD 重放”原型；
- 同时修复 REA provider（Ghidra/IDA/pwntools 或 Hopper bridge）后，重新做
  `mlo_ap_vdev_attach`/vendor 表的可达性审计；
- 在这些完成前，不重复同 hostapd 配置实验。

## 6. 设备状态

本轮为静态/工具核对，未改设备。最后一次真机实验后已恢复：无 AP、无 bind、
SCC=3、SBS=0、模块 live、Wi-Fi enabled、SELinux Enforcing。
