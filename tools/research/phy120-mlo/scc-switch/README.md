# SCC 3→0→3 单变量重载

研究工具，不是产品功能。复用 SBS `reload.sh` 的所有权、bind、无参数 insmod
和恢复流程，只把候选键改为 `gWlanMccToSccSwitchMode`，并在三阶段读回：

- baseline / restored：SCC=3、SBS=0；
- candidate：SCC=0、SBS=0；
- 候选只改 ASCII `3`→`0` 一个字节；不原地编辑 INI。

```sh
python3 run_trial.py --serial <USB_SERIAL> --trigger reload \
  --repo /home/btmy520/RustroverProjects/wifi7hotspot --output /tmp/scc-trial-<new>
```

先决条件：原 INI 哈希 `015879dc...e4d7`、模块哈希 `e600a28e...5185`、
UID 0、无 AP/hostapd、Wi-Fi enabled 且 not connected。会短暂中断 Wi-Fi。

结果（PHY120，2026-10-25）：三阶段 cfg SCC 3→0→3 成功，SBS 全程 0；恢复阶段
一次 `enable_retry`。只读 cfg store，不证明有效策略字节或 5.8 射频。

只读一次后仍有恢复义务；失败时保留 stage，先恢复 SCC=3，不叠加 SBS/信道变量。
