# 第五轮阶段实验方案：标准 API 双实例 ACS PoC（待批准）

2026-10-11。**仅主机准备完成；没有部署、运行 PoC 或修改热点。** 本版供用户一次性审查，获批准后按同一阶段顺序执行，不再逐条普通命令审批。任一前置条件失败即停止，不自动扩大授权。

## 1. 要回答的问题与范围

| 观测 | 区分的候选原因 | 不能据此证明 |
|---|---|---|
| Builder 两个 band→0 条目及非拓扑字段一致性 | Java API 能表达双实例 ACS / 本机 API、原配置组合不兼容 | HAL 接受、双实例运行 |
| `setSoftApConfiguration` boolean 与随后完整配置读回 | 配置校验接受 / 拒绝；原样保留 / 规范化 | 热点已启动 |
| `startTetheredHotspot` boolean、ENABLING/ENABLED/FAILED 和 reason | 启动请求被拒 / 已进入异步路径 / 异步失败 | boolean=true 不证明 HAL、固件或空口成功 |
| 同一次 info list 中两项不同 instance ID、2.4/5GHz频率，ENABLED下保持至少5秒 | 实际观测到两个实例 / 单实例降级或未取得足够信息 | AP MLD、多链路关联、聚合数据 |
| `SoftApInfo.getMldAddress` 回调 | 有 MLD 地址上报 / 没有取得该回调证据 | 正确 ML element、link ID、客户端 MLO 关联和链路数据 |

采用**标准 Wi-Fi Framework 的 AP-only 路径**：`IWifiManager.startTetheredHotspot`，不调用 TetheringManager 开启 NAT/DHCP。本轮只验证无线 AP 请求、启动、实例及回调；客户端可能关联但不会由本 PoC 获得 DHCP/互联网服务。后续上网/多链路数据实验独立设计。

不改变 be/ax、安全模式、密码、SSID、BSSID策略、ACS允许信道列表、带宽、超时等配置。仅把配置的 channel map 改为 **`{BAND_2GHZ:0, BAND_5GHZ:0}`**。不调用 `setBand(1|2)` 回退，不修改 max-MLD/overlay，不调用 OEM 命令。max-MLD=0 的当前证据边界保留，不预期 MLO 自动开启。

## 2. 精确源码、分支和构建产物

- 独立工作树：`/home/btmy520/wifi7hotspot-mlo-round5`
- 分支：`research/mlo-round5-poc`
- 审查提交：`7e75ed8`，基于 `844ca00854b98ddece45013a1bb821746e3ee802`；未合并主分支。
- `experiments/mlo-round5/src/poc/Main.java`：UID/build/权限/备份检查、标准API调用、异步回调、恢复。
- `src/poc/Trial.java`：事务顺序及 finally 恢复；`test/poc/TrialTest.java`：9项主机故障路径测试。
- `run-reviewed.py`：显式审批标记、USB限定、主机备份校验、有界采集、阶段记录；`test_runner.py`：5项主机边界测试。
- 不使用现有生产 `binderbridge apply`，不调用项目 `build.sh --install`。

主机重建命令（仅构建，不含设备操作）：

```sh
cd /home/btmy520/wifi7hotspot-mlo-round5
MLO_TOOLS_DIR=/home/btmy520/wifi7hotspot/tools bash experiments/mlo-round5/build.sh
python3 -m unittest discover -s experiments/mlo-round5 -p test_runner.py -v
```

已生成：`experiments/mlo-round5/build/dex/classes.dex`，**21152字节**，SHA256：

```text
d5b94ed6efab7ede0f4801ca2eeb010fc342fab092deb66b731f362ec8c19a10
```

执行前必须核对上述提交、源码和产物，不能重建后无审查替换成其他版本。产物及源码归档在第五轮持久证据目录；主机测试通过不替代 Android/真机验证。

## 3. 权限和强制前置条件

使用现有 USB ADB，设备 serial `359a1c59`，**只接受 UID2000**。不通过 root/Shizuku安装/隐藏API豁免/Hook 获取权限。DEX 用 `app_process` 执行属于待批准的设备文件部署，当前未执行。

PoC检查：`ACCESS_WIFI_STATE`、`ACCESS_NETWORK_STATE`、`NETWORK_SETTINGS`，以及 `NETWORK_STACK` 或 `MAINLINE_NETWORK_STACK`。所需方法必须存在，初始 SoftApCallback 必须在5秒内送达且可解析。权限失败即退出，不用创建请求试探权限、不改权限。

精确构建限定：

```text
OPPO/PHY120/OP5660L1:16/UKQ1.231108.001/U.46095f9-20df54a-21294a2:user/release-keys
```

**本最小方案只接受原热点 DISABLED(11)、Wi-Fi DISABLED(1)。** 不自动关闭已有热点/STA、不主动更换上游。这样原状态的恢复目标明确为“原配置＋AP关闭＋Wi-Fi关闭＋同一默认网络”。如果批准后发现设备当前正在开热点或开Wi-Fi，本版直接停止；需要另行扩展保留原活动会话的方案，不能擅自把“先关掉再试”加进本版。

执行窗口禁止其他应用、UI、自动化或其他研究进程同时改热点配置/状态；初始及执行前做配置字节、状态、默认网络的一致性复核。USB线保持连接，主机不得依赖待测热点联网。仅有无线ADB、不稳定USB、存在其他热点控制者时不执行。

## 4. 原配置、状态、备份与恢复依据

### 4.1 完整读取与副作用边界

通过本机构建 `IWifiManager.getSoftApConfiguration()` 读取完整对象，复用已核实代码中配置权限检查及无脱敏的返回路径（WifiServiceImpl 2766行）。不从 dumpsys/截图重建配置，不在日志打印SSID/密码。

`snapshot` 会注册只读状态回调并写入本次私有备份文件，但不调用配置setter或启停API。读取可能带来普通日志/缓存影响，配置不变。它同样属于本次待批准部署阶段的一部分。

### 4.2 备份格式及严格校验

1. 保存完整 `SoftApConfiguration.writeToParcel` 结果到 `original.parcel`，最大64KiB，拒绝FD和异常长度。
2. 用本机构建 CREATOR 读回，再序列化必须逐字节相同且无尾部数据；核查SSID存在及需要密码的安全模式能读到有效凭据。
3. 从原对象复制 Builder，仅 `setBands(new int[]{1,2})`。另复制新对象，把原 `getChannels()` 放回，序列化必须等于原备份；否则说明有非拓扑变化，**尚未提交就停止**。
4. `original.json` 保存 fingerprint、原parcel哈希/大小、AP/Wi-Fi状态、默认网络ID/transport/validated及时间。默认网络不等同已有热点上游；本版原热点已关闭，不存在需要恢复的活动热点上游请求。
5. 原文件设备模式0600、目录0700；主机pull后目录0700、文件0600，再核对哈希和长度。备份含凭据，只存本地主机/设备，不上传或提交Git。主机副本未校验成功不得进入experiment。
6. 执行前再次读原配置并逐字节对比，要求快照不超过10分钟、状态和默认网络一致。禁止覆盖既有备份或重复本次experiment。

Parcelable是**同构建恢复快照**，不宣称跨升级可移植。配置读出不全、字段复制改变、签名不符或无法验证恢复能力时无setter调用。

## 5. 批准后的准确阶段命令

以下是**待批准命令，不是本轮已执行记录**。`--approved-round5` 是脚本防误运行标记，不能代替用户批准。

```sh
cd /home/btmy520/wifi7hotspot-mlo-round5
python3 experiments/mlo-round5/run-reviewed.py deploy --session mlo-r5-20261011a --output /home/btmy520/wifi7hotspot-evidence/mlo-r5-approved-20261011a --approved-round5
python3 experiments/mlo-round5/run-reviewed.py snapshot --session mlo-r5-20261011a --output /home/btmy520/wifi7hotspot-evidence/mlo-r5-approved-20261011a --approved-round5
python3 experiments/mlo-round5/run-reviewed.py experiment --session mlo-r5-20261011a --output /home/btmy520/wifi7hotspot-evidence/mlo-r5-approved-20261011a --approved-round5
```

阶段必须依次执行并检查结果，不能将上述三行无条件批量运行。任一步异常、截断、超时或前置条件不符，后续experiment取消。脚本记录实际完整argv；每个阶段目录必须新建，防止覆盖和重试。

脚本内部设备动作：

- `/home/btmy520/.local/bin/adb devices -l` 确认精确serial处于device状态且有`usb:`。
- `adb -s 359a1c59 shell -T 'mkdir -m 700 /data/local/tmp/mlo-r5-20261011a'`
- `adb -s 359a1c59 push .../build/dex/classes.dex /data/local/tmp/mlo-r5-20261011a/poc.dex`
- `chmod 400` 该DEX，`sha256sum`与已审查产物比较。无APK安装，不碰已有项目设备文件。
- snapshot实际入口：

```sh
CLASSPATH=/data/local/tmp/mlo-r5-20261011a/poc.dex exec /system/bin/toybox timeout -s TERM -k 2 20 /system/bin/app_process /system/bin poc.Main snapshot /data/local/tmp/mlo-r5-20261011a
```

- pull `original.parcel` 与 `original.json` 到指定本地主机目录，核验后，experiment实际入口：

```text
CLASSPATH=/data/local/tmp/mlo-r5-20261011a/poc.dex exec /system/bin/toybox timeout -s TERM -k 2 115 /system/bin/app_process /system/bin poc.Main experiment /data/local/tmp/mlo-r5-20261011a <主机已校验original.parcel的64位SHA256>
```

最后一个值由脚本从实际主机备份计算，不能现在伪造固定摘要，不是热点密码。命令由shlex安全组装，无从配置读取的命令字符串。

## 6. 操作顺序、超时和异步验收

1. 全部preflight成功后创建`attempted`标记，调用一次`setSoftApConfiguration`。返回false：记录校验拒绝，不start，恢复原配置并验收。
2. 返回true：完整读回并保存`submitted.parcel`。与请求不符时记录“读回不同”（规范化、尚未可见或竞态仍需区分），不继续start，恢复；不是静默以降级配置继续实验。
3. 原样接受时，调用一次`startTetheredHotspot(candidate,"com.android.shell")`。保存boolean；拒绝仍走恢复流程，防止请求存在延迟动作。
4. 观察最多45秒，记录回调state/failureReason以及每个实例的ID、频率、BSSID、MLD address和standard。看到失败、观测错误、Wi-Fi/default-network意外变化即结束观察并回滚。两个目标实例稳定5秒可提前收束。
5. 无两实例时报告实际单实例/状态/时间窗。超时或无info只能表示未取得证据，不自动判硬件不支持；没有MLD地址/ML element不自动认定bridged。
6. finally：如尝试过启动，**即使当前仍是DISABLED，也提交一次stop**以处理尚在队列中的启动，然后在20秒内等待DISABLED稳定2秒；恢复完整原配置并逐字节读回；确认AP/Wi-Fi状态和默认网络。只有全部满足才打印`rollback=VERIFIED_config_AP_WiFi_default_network`。

预算：最多一次拓扑提交、一次启动和一次常规finally恢复；无自动重启或拓扑回退。回调最多200条、单值4096字符，超限转为观测失败。主机每条命令双流总256KiB，超过保留前缀并标截断；普通ADB调用主机20秒，snapshot远端20秒/主机25秒，experiment/restore远端115秒/主机125秒。DEX内另有110秒看门狗。

进程退出码：PoC 0只表示流程正常返回，可能是配置拒绝/启动拒绝后成功回滚；1为前置条件/操作/恢复异常，2为用法错误，124为内部看门狗。外部超时工具的实际退出码单独记录，不统一冒充PoC返回码。采集器分开记录`exit_code`、`host_timeout`/`output_limit`、完整性及本地清理。

主机超限先TERM，再限时KILL本地进程组并回收。远端timeout有TERM/KILL边界，但**客户端退出不证明服务端Binder异步工作取消**；没有独立证据时远端清理一律unknown。

## 7. 影响窗口、回滚与失败恢复

预期影响：新AP广播约0～45秒，加启动/停止等待；一次experiment最长主机125秒。虽然原热点与Wi-Fi须已关闭，启动AP仍可能影响其他并发无线活动或系统网络路由；发现默认网络变化立即回滚，不能保证外部蜂窝网络本身不发生切换。严格上游不允许任何短暂变化的使用场景不应批准本实验。

正常回滚只恢复本次原配置、关闭本次AP；不修改Wi-Fi开关、移动数据、国家码、资源或OEM配置。若读回配置既非原配置、请求配置，也非本次保存的提交读回值，判为其他写入/未知状态，拒绝覆盖，保留证据。

若finally失败或进程丢失：

1. 停止后续实验，保留主机/设备两份备份及日志。USB保持连接。不杀系统服务、不重启手机。
2. 先确认PoC进程和远端timeout已退出，并检查是否仍有待完成的无线状态变化。进程不存在仍不能单独证明Binder工作已经取消；状态不稳定时不并发启动恢复。
3. 确认可恢复条件后，可在同一阶段授权范围内执行一次独立恢复（仅原配置/AP停止，不start）：

```sh
python3 experiments/mlo-round5/run-reviewed.py restore --session mlo-r5-20261011a --output /home/btmy520/wifi7hotspot-evidence/mlo-r5-approved-20261011a --approved-round5 --remote-exit-confirmed
```

该命令依旧要求同构建、UID2000、备份摘要与权限；恢复入口为`poc.Main restore DIR SHA256`，使用115/125秒界限。没有可确认的完成状态时不设置`--remote-exit-confirmed`。不自动循环恢复。

4. 如ADB断开，先恢复USB连接；权限失效、系统服务不响应、配置出现第三方变化或无线状态无法稳定时，报告明确失败，不声称保证恢复，也不自动增加操作。可由用户在系统UI停止本次AP；精确配置恢复仍需保留的同构建备份和可用API。UI操作/重启若超出本方案，由用户另行决定。
5. 两份备份都缺失/损坏时禁止再次写配置，不从日志猜SSID密码。恢复成功后仍保留本地主机证据；设备暂留私有恢复材料，后续清理单独列出具体文件，不自动删掉唯一恢复凭据。

## 8. 审查结论与未实机验证项

**交付B：具备源码、产物、准确命令、前置闸门及恢复入口的阶段方案，等待批准。** 这是可执行方案，不是“当前设备已满足全部闸门”。第五轮没有重新读取当前无线状态、获取新配置快照或在设备试权限，不能现在宣称可恢复性已经由真机验证。

已完成9项事务顺序/错误传播/恢复主机测试、5项主机审批/注入拒绝/超时/输出上限/证据保留测试，DEX构建成功。定向核查同构建`SoftApState`发现状态字段是包可见，已改用公开`getState()`；仅FAILED时读`getFailureReason()`，未使用隐藏API豁免。

未验证：app_process环境初始化、当前shell权限、反射兼容、Parcelable真机往返、实际回调和API校验、双实例启动/降级、实际回滚、客户端兼容与空口ML element。任一前置闸门失败就形成具体C类阻塞，不改权限或擅自切换实现。主目标真实AP MLO仍未达成。
