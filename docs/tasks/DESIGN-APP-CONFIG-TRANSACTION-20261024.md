# 1.8.0 保存配置事务与受控恢复

本阶段仅支持 Root 本机修改保存配置的闲置自动关闭布尔值。完整原配置和候选配置私密留在手机；不修改时长、SSID、密码、频段、信道，不启停热点，不启用 MLO/HBS。原独立检查点继续保留，不能用本入口恢复它。

## 操作与状态

```text
config-transaction prepare [--auto-shutdown keep|enabled|disabled] --json
config-transaction status --json
config-transaction apply   --transaction-id UUID --json
config-transaction restore --transaction-id UUID --json
config-transaction discard --transaction-id UUID --json
```

prepare 默认 keep；只有 prepare 接受策略，其余关联操作必须传规范小写 UUID。UUID 只关联记录，不能代替 Root 或配置所有权证明。--adb 与实际非 UID0 在 I/O 前拒绝。Bridge 同样独立验证 UID 与请求形状。

| 阶段 | 含义 | 可执行操作 |
|---|---|---|
| prepared | 原配置与精确候选已持久化 | 当前仍为原配置时单次提交；核对原配置后删除 |
| apply_intent | 已记录提交意图，结果不一定已知 | 观察；当前已为原配置可确认恢复，不能依据候选相同再次写入 |
| applied | setter 接受、完整读回候选、结果记录成功 | 当前仍为完整候选才允许单次恢复 |
| restore_intent | 已记录恢复意图，结果不一定已知 | 观察；当前已为原配置可确认恢复，不重复写入 |
| restored | 完整原配置已确认 | 观察；当前仍为原配置才可删除 |
| unchanged | 原配置与候选完全相同，没有调用 setter | 观察、无写入恢复、核对原配置后删除 |

status 不升级持久阶段；unchanged 之后仍可能发生外部修改，报告可显示 other。恢复只在 applied + 当前精确 candidate 时实际写入；intent 不等于所有权。如果已是 original，可无 setter 确认。第三种配置返回 conflict；结果不明保留材料，不自动重试。

## 写入与完整性

prepare 完整序列化原 SoftApConfiguration，执行严格 Parcel 往返，排除文件描述符、尾部数据与非完整消费。keep 或目标值已相同直接复制原字节。真实变更用 Builder(original) 仅改 autoShutdownEnabled；再反转此布尔值，必须逐字节恢复原 Parcel，避免丢掉 OEM 私有字段。解析 setter 可用性，并再次读原配置一致后才发布。

提交/恢复先持久化 intent，紧贴 setter 前再次比较完整配置；setter 只调用一次。只有返回 true、完整读回匹配、最终阶段持久化都成功才报告 applied/restored。false 且仍为写前值报告 write_rejected；异常或不匹配报告 unconfirmed。写入后日志更新发生故障时，保留 write_attempted=true，即使元数据因不可信而清空。

Framework 没有比较交换接口，比较与 Binder 调用之间仍有外部竞争窗口。私有锁仅协调本应用的检查点/事务进程；不合作的 Root 进程也不受锁约束。不能承诺系统范围的原子排他，也不自动回滚结果不明的调用。

## 私密存储

事务独立保存在 `/data/adb/hotspot-unlock/transaction-v1.bin`，与旧检查点共用锁但不读写其内容。目录 Root 0700，文件 Root 0600。记录含 build/boot、UUID、revision、phase、原/候选完整 Parcel 及完整性摘要，最大 135000 字节。来源不兼容、文件不完整或权限异常时保留，不覆盖/删除。

读写检查 NOFOLLOW、文件类型、链接数、inode、完整 expected 字节、ID 和递增 revision。首次发布不覆盖，后续更新同目录原子 rename 并同步目录；只收尾严格命名且同 inode 的合法初始发布残留，未知残留不自动删除。

## 三层协议与 App

Rust 负责类型化 CLI、本机/身份门禁、固定请求、超时及严格响应核对。Java Bridge 将 Parcelable 读取、持锁、持久化意图、一次 Binder 写入和读回放在同一进程，避免把敏感配置传回 Rust 或 App。它现在承担 Android 配置事务适配职责，不能再概括成“零业务 JSON 转发”。厂商私有射频逻辑仍由 Rust vendor 适配器隔离。

响应固定 12 字段：schema_version、operation、executor_uid、status、transaction_id、phase、configuration_relation、write_attempted、idle_before、idle_candidate、restore_supported、activation_supported。元数据四字段全有或全无；不导出 Parcel、SSID、密码、build/boot 或摘要。

可信 Bridge 的 write_attempted 必须为 bool。Rust 已派发 apply/restore 却没有可信回复时返回 null，App 显示“无法确定本次是否尝试过写入，请先读取当前事务状态”。其他门禁/未派发为 false。restore_supported=true 仅表示本事务实现了受保护的保存闲置设置恢复，不代表当前记录可恢复、旧检查点恢复或活动射频恢复；activation_supported 始终 false。

App 调试中心新增准备、查看、提交、恢复、删除、脱敏复制与 keep/enabled/disabled 草稿。共享请求所有权与其他操作互斥，身份/后台/重建后失效；操作绑定 UUID、请求策略和退出码。错误响应不能启用后续写入，先手动查看当前记录。

## 验收边界

主机故障注入覆盖真实修改和恢复、各持久化阶段中断、setter 拒绝/异常、读回变化、外部修改、OEM 字段损失和存储竞争。真机本轮只运行 keep 完整闭环，证明不需要配置写入接口，前后完整配置和用户原有检查点保持一致。真实修改/恢复与前台交互留待后续独立验收；不能将模拟成功当成设备成功。
