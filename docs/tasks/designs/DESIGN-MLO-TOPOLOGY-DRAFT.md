# 拓扑、请求与状态模型草案

2026-10-11。**仅供审查，未实现，字段名与版本未成为生产接口。** 依据 [第一阶段报告](../reports/REPORT-MLO-PHASE1.md) 及任务书 R1～R3。现有独立诊断/UI补丁亦未自动合入。

## 1. 领域和规划

- `Band` 保留物理频段含义。新增独立拓扑意图：`single`、`bridged`、`ap_mlo`，不添加 DualBand/MLO 伪频段。
- `single` 恰好一个实例请求；`bridged` 多实例；`ap_mlo` 表示要求同一 AP MLD，后端必须证明控制路径可用，否则返回 unknown/unsupported，不静默改成 bridged。
- 每个实例请求有稳定请求 ID、一个物理 band、ACS/手动信道选择、ACS 限制。请求 ID 不充当实际接口名或 link ID。
- 本机 Builder 以 band 为 map key，最多两项，不能表达同 band 的两个独立实例；本阶段只调查 2.4＋5。不可把 5＋5 重复 key 当两个实例。
- 本机 `setMaxChannelBandwidth` 是配置级值。第一版草案只允许全局上限，各实例实际带宽分别观测；不伪造 per-instance 带宽 setter。未来其他后端支持后再扩展。
- `setAllowedAcsChannels` 按 band 设置；多实例 channels 只提交一次，禁止之后再调用 `setBand/setChannel` 覆盖。
- Planner 分离 request → capability decision → effective request → asynchronous outcome。能力 unknown 不写成 false；权限拒绝独立返回。
- 某些 ROM 会对 bridged＋EHT 自动选用 MLO；拓扑请求与实际拓扑分别记录。若要求“明确禁用 MLO”而后端没有该控制，返回无法保证，不能偷偷修改 EHT 或安全配置。

## 2. 请求草例

以下不是可执行 CLI，也不是已经发布的 JSON schema：

```json
{
  "protocol_version": "draft",
  "operation": "plan_apply",
  "topology": "bridged",
  "instances": [
    {"request_id": "r24", "band": "2.4g", "channel_selection": {"mode": "acs"}},
    {"request_id": "r5", "band": "5g", "channel_selection": {"mode": "acs"}}
  ],
  "eht_intent": "preserve",
  "security_intent": "preserve",
  "maximum_bandwidth_scope": "configuration",
  "allow_single_instance_fallback": false
}
```

配置提交必须检查 boolean 返回值、反射和 Binder 异常；不得吞掉不支持的方法。状态依次区分 planned、submitted、starting、running、degraded、failed、rollback_failed。同步提交不返回“热点/MLO已成功”。只有实际支持事务标识时才使用它，否则明确匹配依据与时间窗口，不能伪造关联。

## 3. 状态分层

每项证据携带 `source`、`observed_at`、`object_id`、`capture_id`、`completeness`；时间无法确定则为 null 并说明原因。旧样本标记 historical，不与当前样本合并成一个状态。

| 层 | 主要字段（草案） | 不允许的推导 |
|---|---|---|
| configuration | requested/effective topology、EHT intent、instances | EHT intent→空口 Wi-Fi7/MLO |
| capability | supported/unsupported/unknown、scope、reason、evidence | 资源 true→全链可用；查询失败→unsupported |
| query | permission: granted/denied/unknown；outcome: complete/empty/unrecognized/failed/not_run；独立 timeout/truncated 标志、退出码、清理状态 | 权限拒绝、空输出或截断→设备不支持 |
| ap_instances | iface/instance identifier、BSSID、frequency、bandwidth、standard | 两实例→同一 MLD |
| ap_mlds | MLD address、advertised links、Basic ML evidence | 单个非空 MLD 回调→多链路广播完整 |
| client_associations | client MLD、AP MLD、negotiated link IDs、安全、PMF | 关联→活动或传输 |
| link_activity | setup/active/dormant link IDs、操作模式、TID mapping | active→已发数据 |
| data_observations | 每链路 interval/bytes/packets、方向、来源、counter reset | 理论速率或重复转发包→有效吞吐 |

`link_id` 未取到用 null；不取数组下标代替。实例与链路关系必须由 MLD/BSSID/link ID 证据建立，并带来源。关联后允许链路减少、换链、计数器重置和空闲实例关闭。单链路 MLO 信令与双链路数据分别展示。

顶层不采用单一 `mlo=true`。使用独立证据阶段，例如 `ap_advertisement`、`client_association`、`link_activity`、`data_observed`，每层有 confirmed/not_observed/unknown 和原因；`not_observed` 不等于 unsupported。无有效采集、截断、权限拒绝均不得写成未运行。

查询权限与失败状态不进入 capability 枚举。`supported/unsupported` 必须注明对象、时间和证据层级；组合谓词 false 只对该接口所定义的能力报告成立，不等于硬件不支持。重新查询能力报告可能仍读缓存，不表示缓存已失效或已查询实时固件。

缺少 ML element 仅表示尚未取得 MLO 广播证据，不能自动认定 bridged。bridged 状态需独立的 Framework 拓扑、桥接实例与网络归属证据；两者的证据可分别未知。

## 4. 旧接口迁移与 UI

- 旧单频 CLI和单频请求保持原语义。新拓扑参数是新增入口，实际名称在实现/测试后才进入用户使用文档。
- 请求协议版本与状态 schema 版本分开管理；不与未合并诊断补丁中的 schema 2 擅自占用同一版本。
- 旧单值 frequency/bandwidth 只在唯一、无歧义实例时投影。多实例时通过版本协商返回数组；旧消费者不支持则明确拒绝，不能选择最后/最高频率蒙混兼容。
- UI 分别展示请求、实际实例、MLD广播、关联与数据证据。不显示“射频MLO开启成功”来概括一次配置提交。
- 理论 PHY估算保留为估算并标来源，不相加作为 MLO 吞吐；真实吞吐单位、测量窗口、应用层/链路层口径分开。
- 新文案须中英同步；诊断采样继续采用有界、按需原则，避免引入周期完整 dumpsys。

## 5. 实现前的测试与审查门槛

本轮没有生产变更，不新增镜像式单测、不重复历史构建。实现时需覆盖有具体风险的行为：

1. 旧单频请求兼容；2.4＋5 映射；重复 band、非法 map、同 band 两实例被拒绝。
2. Builder 覆盖顺序、ACS 范围作用域、全局带宽语义；不能 fallback 为候选 mask。
3. 配置 false、权限拒绝、缺方法、异步失败、双实例降级，以及恢复失败的端到端错误传播。
4. 多实例同一行/多行、历史 manager、重复事件、截断、缺失/零 MLD 地址与 link ID 未知。
5. 两个 BSSID 但无 ML element 只记录未取得 MLO 证据；没有独立桥接证据则 bridged 亦为 unknown。单链路 MLO、双链路关联但单链路数据分别呈现；时间不同的记录不伪造同时性。
6. Rust/Java/JSON消费者之间的版本协商，旧UI不能把新多实例状态显示成单频成功。

代码应在新独立工作树实现，基于审查选定的基线；不直接编辑旧 live-status 暂存改动，不合并研究日志。运行上述测试不等于真机验证，真机仍按报告中的快照/恢复/授权门槛推进。
