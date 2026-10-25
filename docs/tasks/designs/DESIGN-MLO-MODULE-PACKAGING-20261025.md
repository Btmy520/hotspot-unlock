# MLO 控制模块化（Magisk / KernelSU）评估 · 2026-10-25

## 1. 结论

**可以把当前 root-only MLO 控制打包成 Magisk/KernelSU 模块**，但建议只打包：

- 用户态脚本/二进制；
- patched hostapd 副本；
- 启动恢复/上下文设置；
- App 需要的 assets。

**不建议**在首版模块里：

- 覆盖 `/vendor/bin/hw/hostapd`；
- 覆盖 vendor 库；
- 加载 QCA 内核模块或 patch 内核策略；
- 持久化 SCC bind。

这些会把“用户态实验”升级为“系统/内核风险”，且 OTA 后容易 bootloop。

## 2. 建议布局

```text
/data/adb/modules/hu-mlo/
  module.prop
  post-fs-data.sh
  service.sh
  uninstall.sh
  sepolicy.rule          # 仅在确实需要时
  payload/
    mlo-control.sh
    hu-mlo-kernel-read
    hostapd              # patched copy, 版本/SHA 校验
    mlo-aggregation.conf # 固定 profile
```

`post-fs-data.sh`：

1. 校验 payload SHA 与设备/vendor 版本；
2. 复制到 `/data/adb/hu-mlo`（0700 root）；
3. 给 hostapd 设置 `u:object_r:hal_wifi_hostapd_default_exec:s0`；
4. 检查上次异常退出留下的 SCC bind/stage，恢复原 INI；
5. 不自动启动 AP，避免和系统 Wi-Fi 初始化竞争。

`service.sh`：可选，只做日志/健康检查，不自动开 AP。

`uninstall.sh`：停 AP、解除 bind、恢复原 INI、删除 stage。

## 3. 与 App 的关系

- 现有 App 的 `ensureMloAssets()` 可以保留，作为模块未安装时的 fallback；
- 模块 payload 优先，App 只校验 SHA/版本并调用；
- App 仍保持 direct Root gid 0 限制；
- 模块不向 App 暴露任意命令，固定 `start|stop|status`。

## 4. Magisk vs KernelSU

| 能力 | Magisk | KernelSU |
|---|---|---|
| `/data/adb/modules` | 是 | 是 |
| post-fs-data/service/uninstall | 是 | 是 |
| system/vendor overlay | 是 | 是（但本方案不用） |
| sepolicy.rule | 是 | 是 |
| su 语义 | root shell | root shell |
| 模块禁用/安全模式 | 有 | 有 |

差异主要在模块安装器和 overlay 实现；脚本用 `MODDIR=${0%/*}`，不要写死 Magisk 路径。  
KSU 上要额外验证：`su` 环境、`chcon`、`/data/adb` 文件可见性、`post-fs-data` 时序。

## 5. SELinux

- hostapd 只从 `/data/adb/hu-mlo` 运行，不覆盖 vendor；
- 需要 `hal_wifi_hostapd_default_exec` 标签和最小 `sepolicy.rule`；
- 不做 permissive；
- 如果模块域无法读取 `/data/adb`，优先把二进制/配置复制到
  `/data/vendor/wifi/hostapd/<session>`（wifi 所有），而不是放宽全局策略。

## 6. 风险矩阵

| 内容 | 风险 | 说明 |
|---|---|---|
| 脚本/assets 部署 | 低 | 不碰系统分区 |
| patched hostapd 副本 | 中 | 依赖 vendor ABI/SHA；失败回退 vendor hostapd |
| 运行时 SCC bind | 中 | 必须保证 reboot/异常退出恢复 |
| 覆盖 vendor hostapd | 高 | OTA/完整性/SELinux 风险，不做 |
| 加载 QCA 内核模块 | 高 | panic/bootloop；不放进首版模块 |
| 修改 policy/MLD context | 高 | 当前 2.4+5 的阻塞点；需单独高风险评审 |

## 7. 版本/OTA 策略

- `module.prop` 记录 `version`、`versionCode`；
- payload 记录 vendor hostapd SHA-256、QCA 模块 SHA-256、Android/kernel 版本；
- 不匹配时：
  - 不启用 patched hostapd；
  - 保持非 MLO AP；
  - App 显示“模块与当前系统不匹配”；
- OTA 后重新校验，不自动覆盖新 vendor。

## 8. 测试矩阵

1. Magisk + 原厂 hostapd：非 MLO AP 正常；
2. Magisk + patched hostapd：2.4/5 单链路、2.4+5 结构；
3. KSU 重复 1/2；
4. 异常重启：post-fs-data 恢复 SCC bind；
5. 模块卸载：AP 停止、SCC=3、无 stage；
6. OTA 模拟：vendor SHA 变化时回退非 MLO。

## 9. 当前建议

- 首版模块只做用户态能力，**不包含内核模块**；
- 2.4+5 真正 MLO 仍卡在 QCA 的 MLD context/policy；等 hostapd B 启动路径修好后再决定是否值得做高风险驱动补丁；
- 非 MLO AP 保留为默认/回退能力。
