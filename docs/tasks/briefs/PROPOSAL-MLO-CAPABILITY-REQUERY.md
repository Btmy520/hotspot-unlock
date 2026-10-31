# 重新查询能力报告与定向取证：现行自主调查边界

## 2026-10-11 第三轮修订（本节优先于下方旧方案）

依据用户最新授权，普通只读ADB查询、相关文件枚举/提取、合法入口交叉验证与有问题和预算的离线分析可自主执行。下方原七命令方案及其“待批准、共享10秒、空结果取消后续、禁止换入口”规则保留为历史，**不再用于本轮执行**；旧脚本不运行、不覆盖。新材料保存至 `/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round3/`。

执行顺序：先核对UID、序列号/型号和fingerprint（已有预期值见下）；身份不符暂停依赖同构建推论。接着独立查询两项Framework报告，列出现存服务/进程与相关HAL声明，枚举并尝试提取hostapd/Wi-Fi HAL相关文件。仅在已核实本机接口定义、服务已存在时调用无写入的接口版本事务；不猜测OEM控制事务，不启动懒加载服务。

| 调查 | 排除或区分的候选原因 | 约束/副作用 |
|---|---|---|
| 当前Framework两项报告 | 历史报告未变化 / 当前报告变化 | 可能缓存或组合谓词；轻微Binder和日志开销 |
| 现存服务、进程、VINTF声明与版本 | 本地新API但远端旧接口 / 远端实现对应新接口 | service列表、ps和准确版本getter；不以Hostapd版本代替Wi-Fi HAL版本 |
| hostapd/HAL枚举和提取 | 只有Java发送端 / 可获得native消费者 | shell读与ADB sync pull可交叉核对；不改权限或绕过SELinux |
| usesMlo→AP MLD定向离线链 | 字段忽略或拒绝 / 创建MLD及link配置 | 只分析实际获得的相关消费者；不全面逆向驱动 |

预算：整轮调查20分钟，ADB命令采集累计最多240秒、至多30个尝试（含重试）；普通查询主机15秒/远端10秒，文件提取主机45秒/远端35秒；远端timeout的TERM后1秒KILL。文本每条256KiB、合计4MiB；单文件最多64MiB、提取合计128MiB。达到限额保存已有证据并停止该项，不擅自扩额。离线单命令最多60秒，优先已有索引、最多10个新增目标函数/类；预算不足或材料缺口无法继续区分时停止。

传输异常（offline、断连、transport closed等）每条最多重试1次、整轮最多2次；权限拒绝不原样重试，可以选择另一个合法读取入口1次，明确原因。独立查询不会因其他查询空/拒绝而取消。失败、权限、超时、截断与capability状态分开，记录准确argv、退出码、双流、时间、字节数及哈希。

主机采集器只回收自身客户端进程组；超时/截断时TERM→0.25秒→KILL→最多0.75秒wait。共享ADB server不终止。远端包装命令正常结束与“所有远端工作已取消”分开；无独立证据时远端清理为unknown。文件pull由主机按实际文件增长限额监测，超限部分不作为有效二进制。设备只读动作可能触发系统日志、atime或ADB传输，不宣称绝对零内部状态变化。

安装/部署、配置/资源写入、服务重启、系统Hook、内核探针仍须单独提交实验方案审查。不提权、不修改权限、不绕过SELinux，不修改监管限制；不做完整dumpsys，6GHz路线继续暂停。旧诊断/UI补丁不合并、不安装。

---

# 历史：一次有界重新查询能力报告草案（已被上述边界替代）

2026-10-11。本方案尚未执行。用户接受第一阶段报告，但明确要求先审查准确脚本。本文件不构成执行授权。

## 1. 目的与结果边界

区分“当前 Framework 报告仍与历史限制一致”和“设备身份/构建或能力报告发生变化”。重新查询**可能读取缓存或组合谓词**，不使缓存自动失效，不证明实时固件能力。系统 fingerprint 相同亦不能证明所有可更新 Wi-Fi 组件字节未变；本轮不重新拉取或全量哈希组件。

身份检查全部通过后，分别查询 SoftAP 报告和 Wi-Fi 功能集。它们不能单独区分资源门槛、底层feature、并发组合或缓存时效的根因，也不证明 AP/MLD创建、广播、关联或数据传输。

使用现有 shell UID2000，不提权。只进行身份属性读取及两项 Framework 报告查询，不执行完整 dumpsys，不启动热点、扫描、debug，不改资源或配置，不执行安装、部署或重启。

## 2. 审查对象与唯一主机入口

脚本：[query_capability_once.py](/home/btmy520/wifi7hotspot-evidence/20261011-mlo-phase2-review/query_capability_once.py)。主机 Python 标准库，无新增依赖。

**批准后才可执行一次：**

```sh
python3 /home/btmy520/wifi7hotspot-evidence/20261011-mlo-phase2-review/query_capability_once.py --approved-once
```

`--approved-once` 只防误运行，不代替用户批准。结果目录固定为同级 `approved-query-once/`，以独占创建防止再次执行，包括失败后重试；目录已存在时退出65，不删除或覆盖。原始输出及summary保留本地，目录0700、文件0600。

## 3. 准确命令（脚本按下列顺序执行）

每条为一个独立 shell v2 调用，`-T`禁用PTY、不使用`-x`，无远端管道、后台作业或shell循环。所有 argv 已硬编码，不接收其他命令参数。

```sh
/home/btmy520/.local/bin/adb -s 359a1c59 shell -T 'exec /system/bin/toybox timeout -s TERM -k 1 2 /system/bin/id -u'
/home/btmy520/.local/bin/adb -s 359a1c59 shell -T 'exec /system/bin/toybox timeout -s TERM -k 1 2 /system/bin/getprop ro.serialno'
/home/btmy520/.local/bin/adb -s 359a1c59 shell -T 'exec /system/bin/toybox timeout -s TERM -k 1 2 /system/bin/getprop ro.product.model'
/home/btmy520/.local/bin/adb -s 359a1c59 shell -T 'exec /system/bin/toybox timeout -s TERM -k 1 2 /system/bin/getprop ro.build.fingerprint'
/home/btmy520/.local/bin/adb -s 359a1c59 shell -T 'exec /system/bin/toybox timeout -s TERM -k 1 2 /system/bin/getprop ro.build.version.incremental'
/home/btmy520/.local/bin/adb -s 359a1c59 shell -T 'exec /system/bin/toybox timeout -s TERM -k 1 2 /system/bin/cmd wifi get-softap-supported-features'
/home/btmy520/.local/bin/adb -s 359a1c59 shell -T 'exec /system/bin/toybox timeout -s TERM -k 1 2 /system/bin/cmd wifi get-wifi-supported-features'
```

前五条期待依次为：

```text
2000
359a1c59
PHY120
OPPO/PHY120/OP5660L1:16/UKQ1.231108.001/U.46095f9-20df54a-21294a2:user/release-keys
U.46095f9-20df54a-21294a2
```

任何一项空值、不一致或失败都停止，后续标记未执行。`ro.serialno` 若被限制，不改用另一属性或入口。fingerprint依据已有第9轮原始输出；`-s`指定传输目标，serial属性作为额外核对，不声称密码学设备鉴定。

## 4. 时间、输出、退出码和清理

| 项目 | 精确边界 |
|---|---|
| 次数 | 7条至多各一次、严格顺序；任何停止条件终止余下步骤；无重试 |
| 主机采集预算 | 全部步骤共享10秒单调时钟预算，单步≤3秒且不超过剩余时间；已到截止不再启动新命令 |
| 远端期限 | toybox timeout 2秒发TERM，再1秒可发KILL；不增加独立设备清理/验证命令 |
| 输出保存 | 每个身份命令stdout＋stderr共享1024字节；每项能力报告共享28672字节（28KiB）；全部至多62464字节（61KiB），低于64KiB |
| 到达上限 | 保守标记截断/完整性未知并终止，即使恰好到上限也不当完整；不用管道head掩盖退出码 |
| 本地主动清理 | 超时、达到上限、异常或中断时，只向本次新建ADB客户端进程组发TERM，等待0.25秒，再发KILL；最多再0.75秒wait回收 |
| 总耗时口径 | 10秒是采集预算；另预留最多1秒主动清理及本地少量文件记录时间，不将主机调度/磁盘故障描述为硬实时保证 |
| 清理核对 | 分别记录子进程是否回收、进程组是否已消失、所发信号。未确认则停止并报告，不发全局kill |

保留两条原始流、不按关键词过滤。`summary.json`逐条记录准确argv、开始时间、耗时、ADB退出码、超时/上限/权限标志、字节数、输出SHA256、完整性、清理及解析结果；任何未执行步骤明确列出。

记录实际ADB返回码。shell v2正常结束时它承载远端包装命令退出码；网络/ADB故障时不能假定它是服务退出码。负值表示本地客户端被信号结束。124/137视为远端超时指示（不是唯一根因证明）。不将它们伪造为Wi-Fi服务返回码。

脚本汇总退出码：

| 码 | 含义 |
|---|---|
| 0 | 身份匹配、两项报告均返回完整且格式有效；不表示MLO或bridged受支持 |
| 10 | 空stdout或有效空列表；停止，未取得有效报告内容 |
| 11 | 格式不识别或非空异常stderr；保留输出，停止解释能力 |
| 12 | UID/serial/model/fingerprint/build不匹配 |
| 20 | 输出识别到权限拒绝；能力保持unknown |
| 30 | 达到输出上限，不能完整解释 |
| 40 | 主机截止/单步超时，或远端124/137超时指示 |
| 50 | 其他退出失败、主机错误或本地清理未确认 |
| 64 / 65 | 未提供固定审查标记 / 结果目录已存在；不启动设备命令 |
| 130 | 用户中断 |

原始标志独立保留：例如权限字样与截断同时存在，汇总可为30，但权限标志仍单独报告。格式有效、未包含某项能力token不等于空结果；记录“该报告未列出该项”，不自动推导硬件unsupported。若第一项报告空或失败，不执行第二项。

**远端清理始终标记unknown（无独立进程检查）。** 正常返回证明包装命令返回；远端watchdog提供终止边界，但不能证明Binder服务工作已取消或无远端残留。主机断连时更不能据本地kill推定远端清理完成。不追加ps、kill、debug或其他入口。共享ADB server不属于本次客户端清理范围，不运行kill-server；ADB若自动启动本机server亦记录stderr并按异常输出停下。

## 5. 必要性、副作用和解释

- UID/serial/model/构建属性：用于拒绝错误设备、错误构建或非预期权限；只证明各读取时刻的返回值。10秒内不同读数不构成原子快照，没有启动额外监视。
- SoftAP报告：本机构建消费ACS/SAE资源、bridged位42、STA＋bridged位41和`isMLDApSupportMLO()`组合门槛；不提供各门槛原值。
- Wi-Fi报告：ActiveModeWarden功能集，可能包含缓存、合并与Framework补位；不等同当前芯片/固件原始能力。
- 两项查询可产生Binder调用和系统功能日志；轻微CPU/IO及ADB连接活动。既有材料支持这两个shell入口存在；本轮尚未验证当前执行权限。

权限、采集失败与capability判断分开。空、拒绝、异常或截断只说明未取得可解释报告。缺少ML element仅说明未取得MLO证据，不自动认定bridged。

## 6. 主机检查与待审查项

仅在主机以Python子进程检查了正常返回、空结果、权限拒绝、非零退出、输出限额、超时和异常stderr；7例通过，另检查固定argv与解析。测试有argv守卫，禁止运行ADB；未调用脚本main，结果目录未创建。见同目录 `check_host_only.py`、`host-check-results.json`。

待用户批准的对象：本版固定脚本和上述七条命令执行一次。批准前不执行。native离线最小缺口见 [补充报告](../reports/REPORT-MLO-NATIVE-GAP.md)。
