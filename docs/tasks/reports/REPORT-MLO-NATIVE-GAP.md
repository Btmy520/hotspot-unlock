# AP MLO native材料检查与最小缺口

> 后续更新（2026-10-23）：本页保留10月11日的材料缺口记录。同构建 native 文件现已匹配，并完成 V1 参数解析、hostapd MLD/link-add 路径及当前只读能力标志核验，见 [AP MLO 后端定位报告](REPORT-AP-MLO-BACKEND-20261023.md)。旧“未取得 native 实现”不再代表当前研究状态；实际多链路/HBS仍未验证。

2026-10-11。本轮仅使用已有归档，未新增设备读取、反编译、驱动反汇编或网络下载。

## 覆盖范围与结果

检查第10轮持久归档的各轮 `inputs/` 文件清单及既有manifest、hostapd读取结果、HAL声明和第一阶段Java分析。文件位置/大小清单保存在 `/home/btmy520/wifi7hotspot-evidence/20261011-mlo-phase2-review/existing-input-inventory.json`。这是已登记材料覆盖范围，不宣称扫描了所有主机目录或穷尽设备文件。

| 已有材料 | 能确认 | 本轮处理 |
|---|---|---|
| 同构建service/framework/OEM JAR与反编译 | 本地发送端usesMlo赋值、Parcel写入、版本gate、MLD地址回调 | 复用；没有把Java发送端称为native消费者 |
| 第9轮hostapd-shell-stream | 退出1，Permission denied，stdout零字节 | 不是native二进制；未重试 |
| 基线wifi-hal-manifests.stdout | IWifi/default和IHostapd/default的AIDL声明 | 声明未给出可据以确定字段消费的版本；不能代替远端实现 |
| 旧dump Hostapd AIDL远端版本1 | 历史服务报告版本 | 不外推为当前值，也不当Wi-Fi HAL版本 |
| 同机qca_cld3_kiwi_v2.ko/cnss2.ko与已有符号索引 | 已有AP MLO相关驱动符号事实 | 复用第一阶段结论，不继续扫描/反汇编 |
| 公开源码树、项目构建产物及regdb材料 | 不是匹配的native HAL/hostapd消费者证据 | 不沿这些材料扩大本轮分析 |

在上述已登记输入中，**没有可分析的同构建native hostapd或Wi-Fi HAL服务/相关实现库副本**。不因材料缺失断言设备无路径。

## usesMlo与版本兼容的边界

第一阶段 `analysis/IfaceParams.java:35` 的写入顺序是name、hwModeParams、channelParams、vendorData、instanceIdentities、usesMlo，带Parcel长度。读取器逐字段检查长度，默认usesMlo=false，最后移动到声明的结构结尾。

这确认本地发送端确实序列化字段，以及本地读取器面对较短结构时可保留默认值；**没有获得远端版本1的读取器**。旧远端忽略扩展、拒绝请求或OEM向后移植消费逻辑，仍是候选原因。不能以`addAccessPoint`方法存在、调用返回或本地写入字段，单独判断远端创建了AP MLD。

第一阶段 `WifiChipAidlImpl.java:175` 另要求Wi-Fi HAL服务版本≥3才把usesMlo装入`createApOrBridgedApIfaceWithParams`。这是Wi-Fi HAL gate，与Hostapd远端版本1属于不同接口，不能混算。

## 最小缺口与区分价值

| 最小材料 | 能区分的候选原因 | 停止边界 |
|---|---|---|
| 同构建native hostapd及其实际承担AIDL处理/配置生成的依赖，附构建归属 | usesMlo仅由客户端发送 / 远端读出并用于MLD创建 | 只有通用AOSP代码或不同构建时不能闭合 |
| 同构建Wi-Fi HAL实现与接口版本依据 | 旧创建入口不携带MLO意图 / 新参数入口被实现并下传 | 不假定Hostapd版本代表Wi-Fi HAL；不猜Binder事务号 |
| 上述消费者到AP MLD创建的最短调用/配置路径 | 布尔值被忽略或降级 / 形成MLD身份、link配置和实际创建请求 | 先核native边界，未闭合前不扩到全面驱动逆向 |

这些是需要用户提供或另行批准获取的材料前提，不是提权、部署或探针方案。UID2000已有证据显示hostapd原入口读取拒绝；本轮没有依据提出换入口读取。若后续提供材料，仅检查字段解析、版本分支、AP MLD创建和MLD/link身份来源；不继续6GHz路线。

**本轮在材料缺口处停止。** 首阶段驱动符号和Java路径结论保留，远端消费及AP MLD创建仍unknown。重新查询能力报告可判断报告是否变化，但不能补齐这个native缺口。
