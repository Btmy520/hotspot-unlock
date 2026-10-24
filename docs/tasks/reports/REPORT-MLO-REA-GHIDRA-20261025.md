# REA/Ghidra 底层核对：B HT_SCAN 与 MLD attach · 2026-10-25

设备 PHY120 / Android 16 / API 36；UID 0；分支 `dev`。
REA provider 已修复：Ghidra 12.1.4 + 本机 JDK 21。以下结论均有 REA
Evidence（Ghidra provider），不是普通 Capstone 推断。

## 1. 工具状态

- `GHIDRA_INSTALL_DIR=/home/btmy520/tools/ghidra_12.1.4_PUBLIC`
- `JAVA_HOME=/opt/openjdk/jdk-21.0.2`
- `rea doctor`：ghidra 12.1.4 healthy
- QCA 模块 SHA-256：`e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`
- vendor hostapd SHA-256：`0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b`

## 2. 关键函数与 REA Evidence

| 函数 | Ghidra 地址 | Evidence |
|---|---:|---|
| `hostapd_driver_init.cfi` | `0x1663e8` | `ev_e49fa590756b10d75c1f26120eb1a0110dac792aab00c6851be294489d9bf6d9` |
| `wlan_hdd_get_mlo_link_id` | `0x6c2060` | `ev_784b7ecf545c344b21bdd4be6f5f58456031492a28fac6f8728cf2025c416f9d` |
| `wlan_hdd_mlo_update` | `0x402de8` | `ev_803ea9be6ba9459f7bd1076c9459f12d85311a2ddccbb50712778decdb89c841` |
| `mlo_ap_vdev_attach` | `0x6d3ad4` | `ev_f5dd5e04ab0501bf95536b66ea0d771e2dbfe4e343f95986dda71b9391704933` |
| `wlan_mlo_mgr_mld_vdev_attach` | `0x6d7820` | `ev_71b3b1e51bbdc2f345c43fd8f98ea3a14568e9ed4526c0df322716e2f2ddcbc4` |
| `wlan_hdd_cfg80211_add_intf_link` | `0x3e7428` | `ev_9b272e9554b37fb6517a0c1134cd63c5d9be05a24ddd3a56c4f443955be77ade` |
| `policy_mgr_is_mlo_sap_concurrency_allowed` | `0x34b4e4` | `ev_4ca50c8513fff64baf750a2c23730012234f0f35c49b88a674b81fd6b98e5a86` |
| `wlan_hdd_cfg80211_start_ap` | `0x4038c8` | `ev_3fdddab548b5d57ef3d3f37fa6bb4d7050b61e7e43eec3ea87ea9cf27edabebb` |
| `wlan_hdd_cfg80211_start_bss` | `0x4012f8` | `ev_94cd3637dc72550ec5704faca40184568ebf687624fa4aab1d9f39411d57922b` |

## 3. hostapd 为什么把 B 的 scan 送到 A

`hostapd_driver_init.cfi` 在匹配到同 `mld_id` 的已有 MLD 接口后：

```c
wpa_printf(2, "MLD: Found matching MLD interface");
plVar20[0x12a] = *(long *)(lVar26 + 0x950);   // 复用已有 MLD iface 的 driver wrapper
...
plVar20[6] = lVar26;
cVar9 = *(char *)(lVar26 + 0x2a);
*(char *)(lVar26 + 0x2a) = cVar9 + 1;
*(char *)((long)plVar20 + 0x29) = cVar9;       // link id
```

即 B 的 `drv_priv`/driver wrapper 指向 A 的 MLD 接口。后续 B 的 scan 请求和
`SCAN_RESULTS` 仍走 A 的 ifindex，B 停在 `HT_SCAN`；这是 hostapd 侧的具体实现，
不是 QCA 的信道策略。

## 4. QCA 的 link1 实际实现

### 4.1 只从 beacon 的 0x6b Multi-Link IE 取 link 信息

`wlan_hdd_get_mlo_link_id`：

```c
lVar3 = wlan_get_ext_ie_ptr_from_ext_id(&DAT_00aa93ef, 1,
                                        beacon_data, beacon_len);
if (lVar3 == 0) {
    *param_3 = 0;
    qdf_trace_msg(..., "ML IE not found in beacon data");
} else {
    *param_3 = 1;                    // total_links
    *param_2 = *(byte *)(lVar3 + 0xc); // link_id
    ...                              // 继续遍历 per-link profile
}
```

`DAT_00aa93ef` 的原始字节经 REA `address-to-file-offset` 解析为 file offset
`0x7d3c7b`，值为 **`0x6b`**（Multi-Link IE ext ID）。

### 4.2 `wlan_hdd_mlo_update` 的门槛

```c
if (vdev_type == 0x4000 || vdev_type == 0x2000) {
    wlan_hdd_get_mlo_link_id(beacon, &link_id, &total_links);
    if (total_links != 0) {
        mlo_ap_vdev_attach(vdev, link_id);
        if (ok) {
            hdd_ctx[0x85e] = 1;
            hdd_ctx[0x85f] = link_id;
        } else {
            "MLO SAP attach fails";
        }
    } else {
        "start 11be AP without mlo";
    }
}
```

如果 beacon 没有 0x6b ML IE，`total_links=0`，QCA 直接按非 MLO AP 启动；
`mlo_ap_vdev_attach` 根本不会被调用。

### 4.3 `mlo_ap_vdev_attach` 只标记、不创建

```c
if (vdev == 0 || vdev->mlo_ctx == 0 || vdev->mlo_ctx->mlo_dev_ctx == 0)
    return 0;
vdev[0x5d] = link_id;
wlan_vdev_mlme_set_mlo_vdev();
qdf_mutex_acquire(mlo_ctx + 0x678);
*(byte *)(mlo_ctx + 0x8b0) = link_id;
qdf_mutex_release(...);
return 1;
```

`mlo_ctx` 必须已经存在；它不会创建 vdev。

### 4.4 attach 的下层

`wlan_mlo_mgr_mld_vdev_attach` 把 6 字节 MLD 地址复制到 MLO dev ctx
（`param_1+0x50`），调用 `mlo_dev_ctx_init`，再通过 DP 函数指针
`cdp_mlo_dev_ctxt_attach`。REA 的 callers 为空，说明它是被函数指针/上层间接调用，
不是直接暴露给 vendor 的入口。

### 4.5 add_link 是空实现

```c
undefined8 wlan_hdd_cfg80211_add_intf_link(void) { return 0; }
```

REA callers 为空。hostapd 以为驱动会通过 `ADD_LINK` 创建第二 vdev，实际没有。

## 5. 结论

B 的 `HT_SCAN` 由两层共同造成：

1. hostapd 复用 A 的 driver wrapper，B 的 scan 事件归到 A；
2. QCA `add_link` 空实现，且 attach 只从 **B 自己的 START_AP + beacon 0x6b ML IE**
   路径触发；hostapd 不会给 B 发 START_AP。

所以只剩两条真实路径：

- **自定义 B 的 START_AP**：beacon 必须含 0x6b ML IE、`link_id=1`、MLD 地址、
  149/80；让 QCA 的 `wlan_hdd_mlo_update` 在 B 的 adapter 上置位并 attach；
- **厂商/驱动 attach 入口**：需要继续用 REA 查函数指针表；目前没有直接
  vendor/debugfs 调用者。

## 6. 下一步

1. 取 B 独立 AP 的 hostapd START_AP netlink 消息（beacon head/tail 完整）；
2. 在消息中补 `NL80211_ATTR_MLO_LINK_ID=1`、`NL80211_ATTR_MLD_ADDR`，确保
   beacon 含 0x6b ML IE；
3. 对 B 重放 START_AP，观察 `wlan_hdd_mlo_update` 日志与内核 link1；
4. 若 attach 成功但 DP/ beacon 失败，再查 `wlan_mlo_mgr_mld_vdev_attach` 的
   `cdp_mlo_dev_ctxt_attach` 路径。

设备未改；最后一次真机实验后已恢复 SCC=3、SBS=0、无 AP、无 bind、模块 live。
