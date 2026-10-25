# 上游 hostapd 2.12 交叉构建与 5 GHz AP 验证 · 2026-10-25

设备 PHY120 / Android 16 / kernel 6.1.141；正常 SCC=3。
本轮只做用户态 hostapd，不加载内核模块、不覆盖 vendor。

## 1. 交叉构建

- 交叉 GCC：`gcc-aarch64-linux-gnu` 16.2.1；
- sysroot：`sysroot-aarch64-fc44-glibc`；
- 绕过 Fedora 的 `libatomic_asneeded` 缺失：空静态库占位；
- libnl 3.12.0：只构建 `libnl-3` / `libnl-genl-3` 静态库；
- OpenSSL 3.5.9：`linux-aarch64 no-shared no-tests no-apps` 静态库；
- hostapd 2.12：
  - `CONFIG_DRIVER_NL80211=y`
  - `CONFIG_LIBNL32=y`
  - `CONFIG_IEEE80211AC/AX/BE=y`
  - `CONFIG_TLS=openssl`
  - `LIBNL_INC=/tmp/mlo-cross/root/include`
- 产物：`/data/local/tmp/hostapd-2.12-static`，静态 aarch64，
  标签 `u:object_r:hal_wifi_hostapd_default_exec:s0`。

## 2. 单 5 GHz AP 结果

- 36/20 MHz：`AP-ENABLED`；
- 36/80 MHz：需要显式 `ht_capab=[HT40+]`；EHT width `1`（80）+
  `eht_oper_centr_freq_seg0_idx=42`；
- 结果：`AP-ENABLED`，内核接口 5180/80 center 5210；
- 证明上游 hostapd 2.12 能走 QCA 通用 nl80211 AP 路径，不依赖 vendor
  hostapd 的 driver wrapper。

## 3. A/B 共同 MLD 尝试

上游 hostapd 不认 vendor 的 `mld_id`；使用：

- A 5 GHz：`mld_ap=1`、`mld_addr=fa:c4:fa:be:cf:5f`；
- B 2.4 GHz：`mld_ap=1`、同一 `mld_addr`；
- 两个 config 同时传给一个 hostapd 进程。

结果：

```text
hu5mld: interface state UNINITIALIZED->HT_SCAN
Failed to add BSS (BSSID=00:00:00:00:00:00)
hu5mld: AP-DISABLED
```

QCA 同时报：

```text
__hdd_hostapd_set_mac_address: hu5mld adapter exist with same address fa:c4:fa:**:**:5f
```

`mld_addr` 在上游 hostapd 里会作为接口硬件地址；两个 link 配置同一个
`mld_addr` 会争同一 MAC，BSSID 变成全 0。上游多 link 的正确配置方式还没
解决，下一步需要查 hostapd 2.12 的 MLD 多接口配置语义（可能要用 `bssid`
显式分配，并只让一个 link 持 MLD 地址）。

## 4. 内核模块（4）可行性

- 设备 kernel：`6.1.141-android14-11`；
- 无内核源码/headers/`Module.symvers`；
- `/proc/kallsyms` 目标符号地址全 0；
- `CONFIG_MODULE_SIG_FORCE` 未开，但 `MODULE_SIG_PROTECT` 在；
- 直接编译临时模块需要精确 ABI/vermagic/符号 CRC，当前不具备条件；
- **本轮未加载任何内核模块**；后续如继续，必须先拿到对应内核构建产物并
  单独确认高风险。

## 5. 当前状态

- 无 hostapd、无 AP、SCC=3、无 stage；
- 静态 hostapd 2.12 位于 `/data/local/tmp/hostapd-2.12-static`；
- 主机 5 GHz 补丁模块仍持久化，与手机无关；
- 非 MLO AP 保留为默认/回退。
