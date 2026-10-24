# Root 保存配置检查点与原生控制通道（1.7.0）

## 交付范围

在独立 App 的“调试与诊断”内添加保存、查看、校验、清除与脱敏报告复制。对应 `wifi7core mlo-checkpoint create|status|check|discard --json`。仅真实本机 UID 0；拒绝 `--adb`，用户可通过 `adb shell su -c` 在手机本地执行。保留原包名、目录和核心命令。

这是后续实验的保存配置基础。`restore_supported=false`、`activation_supported=false`。没有恢复、创建 MLD/link、热点启停、服务启动、系统界面修改或 Magisk 模块。保存的 Framework 配置不能代表厂商设置、驱动、接口、客户端协商或实际射频状态。

## 私密内容与生命周期

- 原配置完整 Parcelable 在 Java 桥接层读取并序列化，拒绝文件描述符，要求反序列化完整消费并重新序列化字节一致；不依赖可能忽略 OEM 字段的 equals。
- 私密副本仅在手机 `/data/adb/hotspot-unlock/checkpoint-v1.bin`，目录 Root 0700、文件 Root 0600，可信祖先、NOFOLLOW、常规文件、链接数、inode 和读写上限分别校验。不得从 CLI 参数指定路径。
- 检查点包含格式版本、build fingerprint、boot ID、完整 Parcel 与校验摘要。所有内容及摘要均不经报告、命令行参数或日志导出。报告只有枚举、UID、字节数与一致性布尔值。
- create 独占锁、二次配置读回、完整临时文件 fsync、原子不覆盖发布。已有检查点保持不变；其他系统写入仍可能在二次读取之后发生，保存成功不能保证此后配置不变。
- status 校验存储和同版本/同启动兼容性，不读取实时 Framework 配置。check 才读取并逐字节比较；不一致也不覆盖用户修改。
- discard 只清理结构有效的本格式文件，允许清除旧 build/boot 的完整副本，拒绝未知或损坏文件。没有自动恢复，也不会为了验证而修改真实热点配置。
- 发布与临时名清理之间若中断，后续加锁读取仅对同目录、严格 UUID 命名、同 inode 且完整格式校验通过的双链接完成收尾；未知链接拒绝。仅剩尚未发布的孤立临时文件不会被自动删除。
- 进程退出不清除检查点。App 后台、身份变化或重建使展示结果失效，但不会自动重试写操作；用户应先查看状态。

## 跨语言协议

Bridge 请求只有 `op=mlo_checkpoint` 与 `operation`。返回六字段：`schema_version=1`、`operation`、`executor_uid`、`status`、`configuration_match`、`parcel_bytes`。Rust 添加 `control_status` 与两个固定 false 能力位，共九字段。

created 必须 match=true 且 bytes=1..65536；present 的 match=null；checked 的 match 为明确布尔值。其余状态必须 match/bytes 均为空。Rust 和 App 都拒绝未知、缺失、重复、不一致字段；App 采用扁平严格 JSON 语法，不接受 Android JSON 的宽松扩展或嵌套。

成功退出仅对应 created/present/absent/checked/discarded。错误均脱敏并以单 JSON 返回，不重试不确定的保存或清除。进程内共享请求所有权与其他 App 操作互斥；后台回调不会使失效数据重新有效。

## 原生只读控制

`status` 在 Root 本机门禁后，额外向厂商固定 `/data/vendor/wifi/hostapd/global` 发送字面量 `PING`，仅接受完整 `PONG\n`。厂商路径在 vendor，DGRAM 实现在 exec；无任意命令透传、ADD/REMOVE/GET_CONFIG。

使用 connected AF_UNIX、每次唯一 abstract 客户端地址、单一不超过 500ms 的绝对截止时间和有界接收。不创建客户端文件或启动 daemon。响应只说明该固定路径的通道存活，不识别固件身份，也不证明 MLO/HBS 能力。当前设备未运行 hostapd 时，unavailable 是有效观测。

原厂 REMOVE 按接口名首匹配，没有逐 link ID 的接口；共享 driver context 的清理影响尚未完整验证，不能把 OK 当恢复成功。后续需闭合实验资源所有权、整组恢复和运行证据，再实现真正的 MLO 创建。
