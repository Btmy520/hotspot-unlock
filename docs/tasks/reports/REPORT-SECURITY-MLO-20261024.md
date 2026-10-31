# hotspot unlock 1.9.0：三模式安全认证与 MLO 策略定位

本轮完成并安装 1.9.0 / versionCode 12，保留现有包名、项目目录与原版 1.0.0 共存包。MLO/HBS 仍未实现，研究结果不包装成开启开关。

## 安全模式

| App 选择 | CLI/JSON key | Android security |
|---|---|---:|
| WPA2-PSK | wpa2 | 1 |
| WPA2/WPA3 混合 | wpa2_wpa3 | 2 |
| WPA3-SAE | wpa3 | 3 |

混合模式的 CLI/serde 兼容别名为 wpa3_transition。App 草稿、语言切换、界面恢复、运行状态各自保留三模式的区别；未知类型继续显示未知。6 GHz 在 App 禁用 WPA2/混合，Rust 在负载构建前规范化为纯 SAE。默认仍为 WPA3。

显式口令继续沿用原有传递规则，UTF-8 原样传递。审查中发现的全局 ASCII 新校验在发布前已撤销，未将旧 domain 工具方法误当平台完整密码规则。

## 真机验证范围

PHY120 / Android 16 / UID 0，经实际 Binder apply 启动三组 5 GHz、36 信道、20 MHz、Wi-Fi 7 请求关闭的测试。Android 保存值和活动配置分别为 1、2、3，新 core 分别读回 wpa2、wpa2_wpa3、wpa3，Framework 与内核观察均为 5180 MHz / 20 MHz。每组停止后恢复本轮新保存的完整 Parcel，逐字节一致。

这验证实际桥写入和新 core 状态解析，完整 App 点击/完整 Rust apply 前后厂商步骤没有重跑；没有测试电脑扫描、客户端 PSK/SAE 握手、PMF 协商、吞吐或 6 GHz 发射。因此混合选项的完成不能被解释为电脑连接故障已解决。

本轮开始前用户原 checkpoint 已与当前保存配置不匹配，configuration_match=false。这是基线事实；测试使用独立新快照，保持用户 checkpoint 的内容、权限、身份、mtime，不恢复旧 checkpoint。框架改变过 oplus.softap.band，本轮在 AP 关闭且完整原配置匹配后恢复原属性，并读回确认。

## 构建和交付

Rust 240 项测试、fmt、Clippy -D warnings 通过；18 个 App 主机测试脚本通过；Android SDK 常量检查通过；中英各 452 字符串键一致。初次 radio-config 测试发生在正式 R 生成前，因旧 R 缺新资源失败；构建后 459 断言重跑通过，失败记录保留。

build.sh 构建签名完成，USB Root 安装成功。安装包、部署 core、bridge 哈希核对一致；legacy APK 不变。Rust core 为 799480/800000 字节，余量 520，未放宽预算。缩短重复帮助文案，不改变命令、参数、默认或门禁。

- APK SHA-256：153d89a96b525ed01e14f8ad0ee690149d7155e8317f63f42903e6c47217af90
- core SHA-256：5cd374b356fb786599c006d25a3fe6c43f42a13ca2b91fcc6bb60b37637f0eca
- bridge SHA-256（保持）：7252ebef6fd224827ab6fdba967dc6533902d9815bc7d333c7d0448fa89035b2

前台视觉和点击未验收；本轮没有自动切到 App 前台。


## MLO/HBS：已定位真实的 149→36 改频写入

本轮新增两组固定只读探针：`scc`（9 点）和 `sap_freq`（11 点）。每次重新核对磁盘模块 SHA 与加载 Build ID，使用独立 trace instance 和唯一会话；清理时按登记身份移除。不修改驱动寄存器、返回值、内存字段或系统热点界面。静态依据来自普通 ELF/Capstone；REA 服务不可用，没有虚构 REA Evidence。

第一会话 `c5b3f1e3-4058-4408-8b00-8798a383a602`：25 条事件，21 条匹配自有 hostapd PID；另 4 条工作线程事件没有混入同步调用链。第二个 AP 的请求为 5745 MHz，早期 `mcc_allowed=1`，单 MAC 异信道信标服务返回 1，没有命中早期 `scc_override`。因此最初“START_AP 早期 MCC 拒绝导致改频”的假设不适用于本次运行。

同一自有调用链采到 7 组 SBS 配置字节 184（0xb8，bit2=0）随后返回 false。静态指令证明它在启用门禁处返回，尚未进入后续硬件/固件能力检查。该证据不能被描述为芯片不支持 HBS，也不能把单 MAC MCC 服务等同于 SBS/HBS。

第二会话 `5515e598-c81a-460f-97a1-51abef7ddea0`：32 条事件全部匹配自有 hostapd PID 27934，进程启动标识 2509000 ticks。进程标识不与可能使用另一时钟基准的 ftrace 时间数值比较。

| vdev 3 观测点 | 实测 |
|---|---|
| HDD 设置、DFS 返回、LL 处理 | 保持 5745 MHz |
| HDD→SAP 交接、SAP FSM 入口 | 保持 5745 MHz |
| SAP 信道校验入口 | 5745 MHz，cc_switch_mode=3 |
| 并发信道建议 | 5180 MHz；同调用过程 policy_scc_mode=3 |
| sap_validate_chan+0x358 | **old_freq=5745 → new_freq=5180** |
| 校验返回 | current_freq=5180，QDF status=0 |
| START_AP 返回 | 0 |

这次实际改写位置是固定 QCA 模块中的 `.text+0x32f3f4`，指令 `str w8,[x19]`。探针在写入前同时读取旧值和即将写入值，后续 FSM 观测确认写入结果。静态 `policy_mgr_is_force_scc` 对模式 3..6 返回 true；实测模式 3、候选 5180 与强制同信道路径一致。尚未观测所有 PCL 内部分支，不臆断其候选排序细节。

两次运行最终都是两个独立 AP、两个 vdev，native/kernel 均 5180/20。第二次 ifindex 76/77，没有共同 MLD 地址、MLO-links 属性或链路记录。runner 返回 1 是“未达到两个目标频率”的正确失败结果，不是进程崩溃。**双高频运行、AP MLD、客户端 MLO、HBS 同时收发仍未验证。**

已有硬件与调用路径的多个前提分别受限；取消同信道策略即使得到两个频率，也可能只是单 MAC 的 MCC 时分运行，仍不能直接称为 HBS，更不能代替共同 MLD 生命周期。

## 控制接口仍缺什么

已找到全局 SCC/MCC 模式 getter 及 PSOC 初始化写入，初始化可把配置 1/2 归一成 3；SAP 启动再复制到自身 cc_switch_mode。没有找到已验证的用户态成对读写、确认和恢复接口。`fw_mode_config` 的编译属性为仅写、无 show 回调；store 可能忽略底层失败，而且 setter 只改 bit31/30，保留 SBS 门禁 bit26。它不是本轮可直接使用的 SBS 开关。

本轮没有将内存字段写入或修改常量包装成可恢复产品功能。共同 AP MLD 的创建/加入/成对销毁入口仍未验证；同 netdev 第二链路复用 vdev 的 -114 问题也没有被这些独立 AP 实验修复。

## 收尾与下一轮

两次研究守护记录均确认保存配置与用户 checkpoint 字节不变；所有 trace 缓冲丢失计数、解析拒绝计数为 0，9/11 个自有探针和 instance 全部清理。最终无 AP/hostapd，完整本轮原配置恢复，用户 checkpoint 内容/身份/权限/mtime 保持、仍为基线的 configuration_match=false。厂商两个属性、相关 settings、overlay、国家码与 SELinux 状态复核通过；8 个本轮临时设备路径清除。没有修改电脑网络。

最终 Python 研究回归 56+21=77 项通过；临时配置 Guard 20 个断言与 Android DEX 构建通过。Rust 子代理补录日志时有 8 个 Unix socket 测试被其沙箱拒绝，主代理在已有授权环境重跑完整 240 项全部通过，初次失败日志保留。没有把主机 mock/静态检查写成真机故障注入；超时/断电全流程恢复和前台交互仍未验收。

下一轮优先核实 SCC/MCC、SBS 的真实运行时控制入口：定位配置来源与厂商命令，确认当前值读回、成功确认、回滚和初始化归一化的关系。有可恢复的具体控制方案后，再做一次不同频率的受控对照；随后分别验收物理并发与共同 MLD/link 生命周期，不重复已解释的原参数双 AP 实验。

开发分支保持 dev；源码、发布、研究工具、报告分目的提交，既有 Windows 暂存删除及 scratch 保留。交付包含完整 binary diff、分提交补丁、代码位置/关键摘录及脱敏数值证据；不包含真实 SSID/口令/MAC/设备序列号、原始 debug 日志、完整配置/checkpoint 或签名私钥。
