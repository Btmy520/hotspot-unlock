# MLO 射频启动方案（Agent 执行版）

> **状态：研究型方案，不是产品功能，也不是已验收的激活后端。**
> 截至 2026-10-24，PHY120 上单条 AP MLD 链路已有运行证据；**双链路、HBS、客户端 MLO 均未成功**。
> 本方案给后续 agent 使用：目标是把"两条 link 真正启动"这件事按证据闭合，而不是再写一个看起来能点的开关。

- 适用设备：OPPO Find X7 Ultra（PHY120），Android 16 / API 36，QCA `kiwi_v2`
- 适用版本：App 1.9.0 / code12；产品 `wifi7core` 799480 / 800000 字节
- 当前 Root：UID 0，Magisk 域，SELinux Enforcing，国家码 CN
- 关键二进制：vendor hostapd `0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b`（v2.11-devel-14）
- 当前交接状态：Phase 0/1 可执行；Phase 3（双 netdev 共同 MLD）未开始；**Gate B1 / B2 / D 均未通过**
- 本文编写时的设备操作：仅只读（`id`/`getenforce`/hostapd hash/strings）；未启停热点、未重载模块、未改配置
- 先读：[阅读须知](notes/READ-FIRST.md)、[项目接手说明](PROJECT-STATUS.md)、[MLO 真机激活报告](tasks/reports/REPORT-MLO-ACTIVATION-20261024.md)、[MLO 运行时报告](tasks/reports/REPORT-MLO-RUNTIME-20261024.md)

---

## 0. 一页结论

| 结论 | 含义 |
|---|---|
| **单链路已通** | 36/80、`mld_id=17`、link0、内核 5180/80；可作为回归基线 |
| **同 netdev 第二条链路已解释** | 请求 link1 到达 QCA 后仍选 vdev2/context link0，命中已有 beacon 分支，返回 `-114`；**不要重试同一条路径，也不要删掉 beacon 检查** |
| **两个独立 AP 能起两个 vdev** | vdev2/3 都 ENABLED，但第二个 149/20 被 `sap_validate_chan+0x358` 改回 36/20；这不是 MLO/HBS |
| **SBS 配置可重载读回** | `enable_sbs 0→1→0` 需要整模块重载；有效固件 bit26、双高频并发未验证 |
| **当前最可能的缺口** | 不是 hostapd 命令没发对，而是**每条 link 还没有既独立又同属一个 MLD 的 vdev**；共同 MLD 的 attach/生命周期未闭合 |
| **本方案的主线** | 先用两个 netdev + 同一 hostapd + 同一 MLD 身份，证明两个 vdev 能进入同一个 MLD；再处理 SCC/SBS；最后才做客户端验收 |
| **成功标准** | L3：两条 link 都有 native + 内核频率/频宽/相同 MLD/不同 link ID；L4：客户端 MLO 关联与逐 link 流量。**ADD/ENABLE 返回 OK 不算成功** |

### 0.1 第一个动作（不要跳过）

Phase 0/1 通过后，不要直接跑双链路。第一个新实验动作是 **Phase 3.1 的配置解析预检**：用专属 netdev + 一个空 hostapd，`ADD` 候选配置但**不 enable**，确认 `mld_addr` / `mld_link_id` 是否被当前 vendor hostapd 接受。

- 被接受：进入 Phase 3.2 的 V1→V3 矩阵；
- 返回 `unknown configuration item`：立即停止该变体，改用不带这些字段的 V1；
- 任何未分类错误：保留私有日志，不重试。

这一步能把"配置不支持"和"驱动/射频失败"分开，避免浪费一次真机写入。

---

## 1. 目标与非目标

### 1.1 目标

按顺序完成：

1. **A：单链路 MLD 回归**（36/80，link0，内核 5180/80）。
2. **B：同频段双链路 AP MLD**（36/80 + 149/80，或 36/80 + 36/80 对照）。
3. **C：共同 MLD 生命周期**（共同 MLD 地址/ID、link 0/1、成对创建/销毁、失败恢复）。
4. **D：客户端 MLO 验收**（客户端显示 MLD/MLO、两条 link、逐 link 流量/吞吐）。
5. **E：HBS / 不同频段并发**（仅在前述通过且有效 SBS/固件位可读后）。

### 1.2 非目标

- 不做产品 App 的 MLO 开关；不发布 APK。
- 不改国家码、SELinux、驱动文件、固件。
- 不修改系统热点保存配置；不覆盖用户 checkpoint。
- 不把 6 GHz、双频 2.4+5、独立双 AP 当作 MLO 替代。
- 不为了"跑通"而跳过 beacon 防重复、伪造返回码或写死成功状态。

---

## 2. 基线与身份（每次实验前必须做）

### 2.1 只读检查

```sh
SERIAL=<USB_SERIAL>

adb -s "$SERIAL" shell su -c 'id; getenforce; getprop ro.build.version.release; getprop ro.build.version.sdk'
adb -s "$SERIAL" shell su -c 'pidof hostapd; ls /sys/class/net; /data/local/tmp/wifi7core links --json'
adb -s "$SERIAL" shell su -c 'sha256sum /vendor/bin/hw/hostapd'
```

期望：

- `uid=0`，`u:r:magisk:s0`，`Enforcing`；
- `pidof hostapd` 为空；
- `links --json` 为 `"state":"no_ap"`；
- hostapd 哈希与文首一致。

> 只读检查不是"授权"。每次射频写入仍需用户当次明确同意。

### 2.2 身份与版本绑定

| 对象 | 值 |
|---|---|
| QCA 模块 | `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185` |
| QCA Build ID | `1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe` |
| cfg80211 模块 | `40a72e7f607b0394d6a74011a1ff40cb594a7f75dc3d8ebf00be7e3ee9650578` |
| cfg80211 Build ID | `fb4de78ddde53a16537112990a943ad8add0ea9b` |
| vendor hostapd | `0c939dc58894fab50a009637ab36bd495657fe46f76293b9e8ac36328eb6cc0b` |
| 产品 core | 799480 字节 / 800000 预算 |

**任何 OTA、驱动重载、模块重编译后，所有 kprobe/偏移/字段必须重新核对。** 不能只凭函数名复用旧偏移。

### 2.3 保存状态

实验前记录：

- 用户热点保存配置的哈希/大小；
- 用户 checkpoint 的 `configuration_match`、内容哈希、元数据；
- 当前 policy（`gWlanMccToSccSwitchMode`、`enable_sbs`）；
- 当前接口/Wi-Fi 状态、国家码、SELinux。

实验后必须逐字节比较；接口可能因模块重载改变 ifindex/MAC，不能声称"接口原样恢复"。

---

## 3. 已经证实的事实（不要重复试错）

| # | 事实 | 证据 | 对方案的约束 |
|---|---|---|---|
| F1 | 单条 36/80 MLD 可运行：STATUS=ENABLED、`mld_id17`、link0、内核 `MLO_LINKS` 5180/80 | [激活报告](tasks/reports/REPORT-MLO-ACTIVATION-20261024.md) | 先复现它，作为基线 |
| F2 | 同一 netdev 的第二次 `START_AP` 请求携带 link1，但 QCA 仍选 vdev2/context SAP link0，命中已有 beacon 分支，返回 `-114` | [运行时报告](tasks/reports/REPORT-MLO-RUNTIME-20261024.md) | 不要重试同 netdev；不要删 beacon 检查 |
| F3 | `ADD_LINK` 回调只返回 0，没有在这个回调里创建第二个 vendor vdev | 同上 | "link add OK"不等于 vdev 已创建 |
| F4 | 两个独立 netdev 能拿到 vdev2/3 且都 ENABLED；但 B 的 149/20 被改成 36/20 | 同上 | 双 vdev 可行；信道策略是另一层问题 |
| F5 | `sap_validate_chan+0x358` 的写入会把 5745 改成 5180；`gWlanMccToSccSwitchMode=3` 属于 force-SCC 范围 | [1.9.0 报告](tasks/reports/REPORT-SECURITY-MLO-20261024.md) | 异频对照前必须处理 SCC |
| F6 | `enable_sbs 0→1` 只有整模块重载才读入；普通 Wi-Fi 开关不重读；SCC 始终 3 | [SBS 报告](tasks/reports/REPORT-SBS-SWITCH-20261024.md) | SBS 是独立变量，不能和 SCC 一起改 |
| F7 | 当前 policy cache：`gWlanMccToSccSwitchMode=3`、`enable_sbs=0`；合法 SCC 0..6，初始化 1/2 归一为 3 | [Root 策略报告](tasks/reports/REPORT-ROOT-POLICY-CONTROL-20261024.md) | 改策略必须可读回、可恢复 |
| F8 | 当前 hostapd 二进制包含 `mld_ap`、`mld_id`、`mld_link_id`、`mld_addr` 字符串（2026-10-24 只读检查，hash 匹配） | 本轮只读核对 | 这是**候选配置入口**，不是"已支持"的证明 |

### 3.1 明确撤回的推论

- "普通 SAP 没有 ML 标记"——不成立；驱动内部会按 opmode/11be 能力补 ML 标记。
- "`-114` 是 cfg80211 丢了 link ID"——不成立；link ID 已到达 QCA，问题在 context/vdev 选择。
- "两个独立 AP 同信道 = 硬件不支持 HBS"——不成立；这是策略/信道选择问题，不能外推硬件能力。
- "`enable_sbs=1` = SBS/HBS 已开启"——不成立；只证明配置重载读入。

---

## 4. 假设排序（每轮只验证一个）

| 假设 | 内容 | 验证阶段 | 如果成立 | 如果失败 |
|---|---|---|---|---|
| H1 | 同 netdev 是第二链路失败的主因；每 link 需要独立 netdev/vdev | Phase 3 | 两 netdev 应能分别拿到 vdev，且可进入同一 MLD | 查 H2/H3 |
| H2 | hostapd 的 `ADD_LINK` 路径没有创建第二个 vdev；需要显式 `mld_addr`/`mld_link_id` 或厂商 MLD attach 入口 | Phase 3.1–3.3 | 内核出现 link1，native B ENABLED | 查配置解析/驱动入口 |
| H3 | 第二条链路卡在 scan 分派/HT_SCAN，而不是信道策略 | Phase 3.4 + netlink trace | 同信道对照可启用，或 trace 显示 scan callback 错配 | 查驱动 scan 生命周期 |
| H4 | 异频被 `sap_validate_chan` 强制 SCC 改写 | Phase 4 | SCC 策略读回/恢复后可保留 149 | 查 HBS/SBS |
| H5 | SBS 配置未形成有效固件位，导致不同频段并发不可用 | Phase 5 | 有效 bit 可读、双 AP 可异频 | 保留 unknown，不宣称硬件不支持 |
| H6 | 共同 MLD 的创建/销毁入口不存在于当前用户态 | Phase 3/6 | 找到可验证入口 | 记录为阻断，转向驱动研究 |

---

## 5. 决策树

```text
Phase 0 基线不干净?
  └─ 是 → 停止，先恢复；不要开始射频实验
  └─ 否 → Phase 1 单链路
        ├─ 失败 → 查模块/build/hash/基线，停止
        └─ 成功 → Phase 3 两 netdev 共同 MLD
              ├─ 配置项被拒（unknown config item）
              │     → 去掉 mld_addr/mld_link_id，走自动分配变体
              ├─ 第二链路 -114
              │     → 查 QCA vdev 是否仍复用；若是，H1/H2 成立，改 netdev/attach 路径
              ├─ 第二链路 HT_SCAN / 无频率
              │     → 同信道对照 + netlink trace；查 scan 分派
              ├─ 第二链路 ENABLED 但频率=36
              │     → Phase 4 SCC 策略
              └─ 两条 link 都正确
                    → Phase 6 生命周期 + 客户端 L4
                          └─ 需要异频/不同 band → Phase 5 SBS
```

---

## 6. 分阶段执行

### Phase 0 — 基线、授权与恢复

**目的**：确保从"无 AP、无 hostapd、无实验接口"开始，并能恢复。

步骤：

1. 完成第 2 节全部只读检查。
2. 记录保存配置/checkpoint/policy/接口。
3. 确认没有 `hostapd`、没有 AP 接口、没有实验残留目录。
4. 确认用户当次授权范围；写清"本轮只做哪一步、不改什么"。

**Gate 0**：

- 基线干净；
- 哈希/Build ID 匹配；
- 保存配置/checkpoint 可比较；
- 有明确恢复步骤。

不满足：停止，不进行任何射频写入。

---

### Phase 1 — 单链路 MLD 回归（A）

**目的**：证明当前二进制/工具/身份仍能跑通已知的单链路，而不是在坏基线上研究双链路。

准备：

```sh
cd tools/research/phy120-mlo
python3 prepare_first_link.py
python3 run_first_link.py --serial "$SERIAL"
```

预期：

- hostapd `STATUS=ENABLED`、`mld_id[0]=17`、`mld_link_id[0]=0`；
- 内核读取器返回 link0，5180 MHz / 80 MHz；
- 收尾后无 hostapd/AP，配置/checkpoint 不变。

**Gate A**：以上全部通过。
失败：不要进入 Phase 3；先比对模块 hash/Build ID、hostapd hash、基线状态。

> 该阶段是回归，不是新证据。重复跑一次即可，不要为了"刷成功"反复跑。

---

### Phase 2 — 独立双 AP 对照（可选，但建议保留）

**目的**：确认"两个 netdev → 两个 vdev"在当前构建仍成立；它**不是 MLO**。

```sh
cd tools/research/phy120-mlo/dual-ap
python3 prepare_two_ap.py
python3 run_two_ap.py --serial "$SERIAL" --guard-dex /absolute/path/to/classes.dex
```

预期/已知：

- vdev2/3、两个 ENABLED；
- B 请求 149/20，实际可能仍是 36/20；
- `mlo_verified=false`、`hbs_verified=false`。

**Gate B0**：两个独立 vdev 存在。
若结果与已知不同（例如 B 保持 149），这是新证据，先记录，不要直接升级为 MLO 结论。

---

### Phase 3 — 两个 netdev + 同一 hostapd + 共同 MLD（主实验）

> 这是本方案的核心。当前仓库只有"同 netdev 双 link"和"两 netdev 独立 AP"两套脚本，**没有**"两 netdev 共同 MLD"的脚本。需要新建一个受控模板，不能手工在生产热点上试。

#### 3.1 先做配置解析预检（不发射）

**目的**：确认 vendor hostapd 是否接受 `mld_addr` / `mld_link_id` 配置项，避免把"unknown configuration item"误判为驱动失败。

做法：

1. 创建一个专属 AP netdev（只创建接口，不 enable）。
2. 启动一个空的 vendor hostapd（独立 global socket）。
3. 用 `ADD` 加载候选配置，观察返回和 hostapd 日志分类：
   - `OK`：配置被接受；
   - `unknown configuration item` / `errors found in configuration file`：该配置项不被支持，立即停止，不要进入射频阶段；
   - 其他错误：记录，不重试。
4. 不调用 `enable`；清理接口/daemon。

**Gate 3.1**：至少一种候选配置被接受，且没有未分类错误。

#### 3.2 候选配置矩阵（按顺序，一次只改一个变量）

所有配置共享：

- `mld_ap=1`
- `mld_id=17`（或实验统一 ID）
- 同一 hostapd global
- 两条链路独立 `ctrl_interface` 目录
- 独立 SSID/随机口令；不写入仓库/报告

| 变体 | 接口 | 信道/频宽 | 显式 MLD 配置 | 目的 |
|---|---|---|---|---|
| V1 | 两个 netdev | 36/80 + 149/80 | 只 `mld_id`，自动 link ID | 最小改动，验证两 netdev 是否进入同一 MLD |
| V2 | 两个 netdev | 36/80 + 149/80 | `mld_link_id=0/1` | 验证显式 link ID 是否解决 vdev 选择 |
| V3 | 两个 netdev | 36/80 + 149/80 | `mld_addr=<共同地址>` + `mld_link_id=0/1` | 验证共同 MLD 身份 |
| V4 | 两个 netdev | 36/80 + 36/80 | 同 V3 | 同信道对照，隔离 SCC/信道策略 |
| V5 | 两个 netdev | 36/80 + 149/80 | 用 `ADD ... link_id=1`（若 hostapd 接受） | 验证控制接口显式 link ID |

> `mld_addr` 必须是共同 MLD 地址，不能把两个 link 配成同一个 MAC；link 地址应保持不同。不要手工给两个接口设同一个 MAC。
>
> 当前 `hostapd_cli -h` 没有列出 `LINKID`/`link_id` 命令；不要假设 CLI 一定支持。V5 必须先用 `hostapd_cli` 的原始命令或配置解析确认，失败就退回 V1–V3，不要卡在 CLI 语法上。

候选配置骨架（**不是已验证模板**；只用于 Phase 3.1 解析预检）：

```ini
# link-a.conf（示意；SSID/口令/地址必须随机生成，不写入仓库）
interface=hu_mlo_a
driver=nl80211
ctrl_interface=/data/vendor/wifi/hostapd/hu-mlo-<uuid>/link-a
ssid=HU-MLO-A-<id>
hw_mode=a
channel=36
ieee80211n=1
ht_capab=[HT40+]
ieee80211ac=1
vht_oper_chwidth=1
vht_oper_centr_freq_seg0_idx=42
ieee80211ax=1
he_oper_chwidth=1
he_oper_centr_freq_seg0_idx=42
ieee80211be=1
eht_oper_chwidth=1
eht_oper_centr_freq_seg0_idx=42
mld_ap=1
mld_id=17
mld_link_id=0
# mld_addr=02:xx:xx:xx:xx:xx   # 仅在 hostapd 接受时启用
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase=<random>
```

`link-b.conf` 的差异仅允许：

- `interface` / `ctrl_interface` 独立；
- `channel=149`、中心信道 `155`；
- `mld_link_id=1`；
- SSID 不同、口令相同（同一 MLD 的安全上下文应一致）；
- `mld_id` / `mld_addr` 与 A 相同。

不要在首轮同时改 `channel`、`mld_addr`、`mld_link_id` 和 SCC/SBS；一次只验证一个变量。

#### 3.3 执行顺序

1. 创建 netdev A/B（记录 ifindex、phy、MAC）。
2. 启动一个空的 vendor hostapd（独立 global）。
3. `ADD A` → `enable A` → 等 native ENABLED + 内核 link0 5180/80。
4. `ADD B` → `enable B` → 有界等待（建议 30 秒、每 1 秒采样）：
   - `ENABLED`；
   - 内核出现 link1；
   - 频率/频宽符合请求；
   - 同一 MLD 地址/ID；
   - BSSID 不同。
5. 连续两次采样间隔 1 秒，两次都满足才算通过。
6. 清理：按 PID/starttime/ifindex 精确终止，逐个删除接口。

**Gate B1（双链路 L3）**：

- native A/B 都 ENABLED；
- 内核 A/B 都有对应 link，频率/频宽正确；
- 两条 link 的 MLD 身份相同，link ID 不同（0/1）；
- BSSID/链路地址不同；
- 保存配置/checkpoint 不变；
- 无残留 hostapd/接口。

只满足"两个接口 ENABLED"不算 B1。

#### 3.4 如果失败

| 观察 | 下一步 |
|---|---|
| `ADD B` 返回 `unknown configuration item` | 去掉不支持的字段，按 V1 重试；不要改驱动 |
| `ADD B` 接受，但 `enable B` 返回 -114 | 记录 QCA vdev/context；若仍复用 vdev2，H1/H2 成立，转向"不同 netdev 的 MLD attach"或厂商入口 |
| `enable B` 后 HT_SCAN / 无频率 | 用 `netlink-trace` 观察 scan 请求/回调；同时做 V4 同信道对照 |
| B 变成 36/20 | Phase 4 SCC 策略，不要先改 SBS |
| 内核只有 link0 | 检查 hostapd `mld_addr`/`mld_link_id`、B 的 MLD 身份、`ADD` 顺序；不要用"命令 OK"解释 |
| 两个接口都在，但 MLD 地址不同 | 说明是独立 AP，不是共同 MLD；回到 V3 |

---

### Phase 4 — SCC / 信道策略（仅在 B 被改回 36 时）

**目的**：区分"共同 MLD 已经建立但被改频"与"根本没建立 MLD"。

只读观察：

```sh
cd tools/research/phy120-mlo
python3 kernel_trace.py prepare --profile scc --serial "$SERIAL" --state /private/path/scc-state.json
# 运行同一个 dual-AP / dual-netdev 对照，不改变射频参数
python3 kernel_trace.py capture --serial "$SERIAL" --state /private/path/scc-state.json
python3 kernel_trace.py cleanup --serial "$SERIAL" --state /private/path/scc-state.json
```

关注：

- `policy_scc_mode=3..6`；
- `mcc_allowed`；
- `sap_cc_override old_freq=5745 new_freq=5180`；
- `sap_validate_done current_freq=5180 status=0`。

如果确认是 `sap_validate_chan+0x358` 写入：

- 需要**可读回、可恢复**的 SCC 策略入口；当前工具只读，没有已验证 setter。
- 候选：`gWlanMccToSccSwitchMode` 改为非 force-SCC 值（先考虑 0；1/2 会归一为 3；3..6 是 force-SCC）。
- 必须通过"单字节候选 + 完整模块重载 + 读回 + 恢复"的方式，参照 [SBS 工具](tasks/reports/REPORT-SBS-SWITCH-20261024.md) 的纪律；**不要直接编辑 INI 后假设生效**。
- 一次只改 SCC，不要同时改 `enable_sbs`。

**Gate B2（异频 L3）**：

- 两条 link 都 ENABLED；
- A 保持 5180/80，B 保持 5745/80；
- 同一 MLD、不同 link ID；
- 策略读回恢复原值；失败也能恢复。

达不到：保留"同信道 MLO"结论，不要写"HBS 已开启"。

---

### Phase 5 — SBS / 固件位（仅 HBS / 不同频段并发）

> 同频段 MLO 不依赖 SBS。不要为了双 5 GHz MLO 先改 SBS，避免把变量混在一起。

步骤：

1. 用 [SBS 工具](../tools/research/phy120-mlo/sbs-switch/README.md) 做 `--trigger reload` 单变量试验，确认 `enable_sbs 0→1→0`。
2. 确认 effective firmware SBS bit26 的**独立读回**。当前没有已验证读路径；如果读不到，写 `effective_sbs=unknown`，不要继续宣称 HBS。
3. 若 bit 可读且为 1，再做独立双 AP 异频；不要直接上 MLO。
4. 双 AP 异频通过后，才回到 Phase 3 的双链路 + 不同频段。

**Gate D（HBS）**：

- 不同频段/不同信道的两个 AP 同时 ENABLED；
- 独立采样确认两个频率/频宽；
- 客户端关联 + 并发流量；
- 有效 SBS/固件位有独立证据。

达不到：写"未验证"，不要写"硬件不支持"。

---

### Phase 6 — 共同 MLD 生命周期与客户端（L4）

只有 Gate B1/B2 通过后才做。

1. **成对销毁**：先 disable link1，再 disable link0；确认内核两条 link 都消失，无残留 vdev。
2. **重启**：重复创建/销毁两次，确认不是一次性状态。
3. **失败恢复**：在 link1 启动失败后，确认 link0 仍可用，并能干净清理。
4. **客户端**：用支持 Wi-Fi 7 MLO 的客户端连接：
   - 客户端显示 MLD/MLO；
   - 两条 link 的频段/信道/速率；
   - `iperf3` 双向吞吐；
   - 断开/重连。
5. 记录 L4 证据；没有 L4 就不能说"用户可用"。

---

### Phase 7 — 产品接入（后续，不在本方案内）

满足以下全部条件才考虑 App：

- Gate B1/B2 + L4 稳定；
- 失败恢复有真机证据；
- Root runtime 迁出 `/data/local/tmp`（当前 shell 可替换，属于安全缺陷）；
- 产品 core 体积预算解决（799480/800000，仅余 520 字节）；
- UI 不显示"已开启"，只显示研究状态。

---

## 7. 工具地图

| 工具/脚本 | 用途 | 入口 | 注意 |
|---|---|---|---|
| `prepare_first_link.py` / `run_first_link.py` | 单链路 36/80 | `tools/research/phy120-mlo/` | 单链路回归；不是双链路 |
| `prepare_dual_link.py` | 同 netdev 双 link 配置 | 同上 | 已知 -114；只作为对照 |
| `dual-ap/prepare_two_ap.py` + `run_two_ap.py` | 两个独立 AP | `tools/research/phy120-mlo/dual-ap/` | 不是 MLO/HBS |
| `kernel_trace.py --profile scc` | 观察 SCC 决策/改写 | 同上 | 只读探针；绑定模块 hash/Build ID |
| `kernel_trace.py --profile sap_freq` | 观察 HDD→SAP 频率交接 | 同上 | 观察 `sap_validate_chan+0x358` |
| `kernel-probe/` | 内核逐 link 读取 | 同上 | 只读；ifindex 绑定 |
| `netlink-trace/` | 自有子进程 Netlink 观察 | 同上 | 不能改请求；有 syscall 停顿 |
| `sbs-switch/run_trial.py` | SBS 单变量重载 | `tools/research/phy120-mlo/sbs-switch/` | 会短暂中断 Wi-Fi；必须显式 `--trigger` |
| `policy-reader/collect_policy_config.py` | 读 PSOC policy | `tools/research/phy120-mlo/policy-reader/` | 只读；不导出原文 |
| `verify_results.py` | 旧 archive 证据评估 | 同上 | 新 runner 的 `runs/UUID` 尚未接入；不要混用格式 |

通用纪律：

- 每次新建 `checks/runs/<UUID>`；不复用旧目录。
- 每个采集项标 `present` / `absent` / `error`；**缺失不得用上一轮补齐**。
- `*.private.txt` 只留本地；公开报告只放白名单字段。
- 不把设备序列号、SSID、MAC、口令、完整 Parcel 写入文档/提交。

---

## 8. 证据标准

| 级别 | 本方案中的含义 | 可以写 | 不能写 |
|---|---|---|---|
| L0 | 配置/命令接受 | "hostapd 接受了配置" | "链路已建立" |
| L1 | Framework/driver 返回成功 | "START_AP 返回 0" | "射频已按请求运行" |
| L2 | native/status 快照 | "hostapd 报 ENABLED" | "内核 link 已存在" |
| L3 | 内核逐 link 证据 | "MLO_LINKS 有 link0/1，频率正确" | "客户端已 MLO" |
| L4 | 客户端关联/吞吐 | "客户端显示 MLO，跑出吞吐" | "所有客户端都可用" |

### 8.1 每轮报告模板

```markdown
# <阶段>：<一句话>

日期/设备/构建/权限：
- PHY120 / Android 16 / UID 0 / SELinux Enforcing
- 模块 hash + Build ID、hostapd hash、工具 hash

## 基线
- 无 AP / 无 hostapd / 接口列表
- 保存配置 hash、checkpoint match、policy（SCC/SBS）

## 变量
- 本轮只改了什么（配置/策略/接口数）
- 没有改什么

## 观察
| 对象 | native | 内核 link | freq/width | MLD addr | link ID | BSSID |
|---|---|---|---|---|---|---|

## 结果
- Gate：通过/失败
- 证明了什么（L0-L4）
- 没证明什么

## 恢复
- hostapd/接口清理
- 配置/checkpoint 比较
- policy 读回
- 残留/失败

## 下一轮
- 唯一下一步；如果失败，先查哪一层
```

---

## 9. 禁止事项（一票否决）

1. **不要**删除/绕过 `-114` 的已有 beacon 检查；它不会创建第二个 vdev，可能覆盖第一个 AP 状态。
2. **不要**把两个接口设成相同 MAC 来"凑"共同 MLD。
3. **不要**改国家码、SELinux、驱动文件、固件、系统热点保存配置。
4. **不要**用 `killall hostapd`、通配删除接口、递归删除未知目录。
5. **不要**在 host 超时后自动重试或删除不确定状态；先只读核对 PID/starttime/ifindex。
6. **不要**把 `enable_sbs=1`、`ADD/ENABLE OK`、两个 ENABLED 接口写成 MLO/HBS 成功。
7. **不要**把 `fw_mode_config` 当 SBS 开关；它改 bit31/30，保留 bit26。
8. **不要**把 MLO 名称的 vendor 参数当 AP MLO 开关。
9. **不要**在没有有效固件位读回时宣称 HBS；未知就写未知。
10. **不要**提交口令、SSID、MAC、序列号、原始 debug 日志、完整 Parcel/checkpoint。
11. **不要**把 Root 研究工具放进 shell 可替换的 `/data/local/tmp`；新工具用 `/data/adb/hu-...` 私有目录。

---

## 10. 恢复与失败处理

### 10.1 正常收尾

1. 精确匹配 PID + starttime + `/proc/PID/exe`；
2. 只有所有权确认后才 `SIGTERM`；
3. 等待退出；不强制 kill；
4. 逐个删除自己的 ifindex；
5. 确认无 hostapd、无 AP、无实验 socket/目录；
6. 比较保存配置/checkpoint；
7. 读回 policy（SCC/SBS）；
8. 确认国家码/Enforcing 未变。

### 10.2 异常

- host 超时 ≠ 远端结束；用只读 `ps`、`/proc`、`iw dev`、`links --json` 核对。
- 恢复未知：保留 stage 和日志，不递归删除，不重试。
- 模块重载失败：按厂商无参数 `insmod` 恢复；不要带自定义参数。
- 接口被重建：ifindex/MAC 可能变化；报告 `interfaces_equal=false`，不要声称原样恢复。
- 用户 checkpoint 原本不匹配：不要覆盖/恢复旧快照；记录为基线事实。

---

## 11. 交接清单

给下一个 agent 至少包含：

- 本文件；
- 最近一次通过的 Gate 和证据目录 UUID；
- 设备/构建/模块/hostapd/工具 hash；
- 当前 policy（SCC/SBS）与保存配置/checkpoint 状态；
- 本轮**没有**改什么；
- 下一步唯一实验，以及失败时先查哪一层；
- 已知失败路径（同 netdev -114、双 AP 同信道、SBS 未验证）；
- 私有证据位置与公开证据边界。

---

## 12. 当前开放问题

1. 当前 vendor hostapd 是否真的解析 `mld_addr` / `mld_link_id`？需要 Phase 3.1 配置预检。
2. 两个 netdev 在同一 hostapd 下能否进入同一 MLD？需要 V1–V3。
3. 共同 MLD 的用户态入口是否存在于 hostapd，还是必须依赖厂商驱动内部路径？
4. 第二链路 HT_SCAN 是 scan 分派问题，还是 hostapd/驱动生命周期问题？
5. SCC 是否有可读回、可恢复的运行时入口？当前只有只读观察。
6. 有效 SBS/固件 bit26 的独立读回路径在哪里？
7. 产品 core 仅余 520 字节，后端接入前如何腾出体积？

---

## 13. 参考

- [MLO 真机激活报告](tasks/reports/REPORT-MLO-ACTIVATION-20261024.md)
- [MLO 运行时报告](tasks/reports/REPORT-MLO-RUNTIME-20261024.md)
- [Root 策略报告](tasks/reports/REPORT-ROOT-POLICY-CONTROL-20261024.md)
- [SBS 单键报告](tasks/reports/REPORT-SBS-SWITCH-20261024.md)
- [1.9.0 安全模式与 MLO 策略](tasks/reports/REPORT-SECURITY-MLO-20261024.md)
- [AP MLO native 后端定位](tasks/reports/REPORT-AP-MLO-BACKEND-20261023.md)
- [研究工具说明](../tools/research/phy120-mlo/README.md)
- [Supervised runner](../tools/research/phy120-mlo/RESEARCH-RUNNER.md)
- [SCC 探针计划](../tools/research/phy120-mlo/SCC-PROBE-PLAN.md)
- [SAP 频率探针计划](../tools/research/phy120-mlo/SAP-FREQ-PROBE-PLAN.md)
- [阅读须知](notes/READ-FIRST.md)
