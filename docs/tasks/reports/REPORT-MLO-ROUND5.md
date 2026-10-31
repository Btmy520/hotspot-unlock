# MLO 第五轮：主动材料检索与最小实机实验准备

2026-10-11。**本轮交付决策 B：独立 PoC、构建产物、主机测试及有恢复入口的完整阶段方案已准备，供批准。** native获取线尚未取得当前构建主程序，但已完成实际本地检查和官方来源查询，不以“等待材料”代替获取尝试。

没有执行设备命令，没有部署、配置修改或热点启停；6GHz研究、提权工具及生产CLI/UI均未开展。真实AP MLO主目标尚未达成。

## 1. 材料获取：实际检查结果

持久目录 **E**：`/home/btmy520/wifi7hotspot-evidence/20261011-mlo-round5/`。

### 1.1 先检查本机材料

先查 Downloads/Documents/Desktop/现有持久证据和/tmp，再扩至`/home/btmy520`和`/tmp`的rg可见、未忽略文件。共登记26个匹配ZIP/固件扩展名或目标主程序名的候选文件，检查ZIP中央目录，**未找到payload.bin或Android OTA metadata，也未找到缺失的三个native主程序或vendor/odm镜像**。已有第三轮4个库继续复用，没有重新提取或全量重算旧哈希。

证据：`local-material-inventory.json`、`local-material-inventory-expanded.json`。这是明确目录/模式覆盖，未遍历全部隐藏缓存、所有挂载盘或所有压缩格式；不能写成整台主机绝对没有任何包。

磁盘：本轮检查`/home`约327GiB可用；`/tmp`是tmpfs，不作为大型OTA持久下载目录。没有下载OTA或镜像。

### 1.2 显示版本、OTA标识和fingerprint的映射

复用已归档的原基线properties，提取到`E/build-mapping.txt`；无新增设备读取：

| 层次 | 历史设备报告 |
|---|---|
| 用户可见发布版本 | `PHY120_16.0.10.500(CN01)` |
| 完整显示ID | `PHY120domestic_11_16.0.10.500(CN01)_2026081119300000` |
| OTA显示短标识 | `PHY120_11_F.28` |
| OTA构建标识 | `PHY120_11.F.28_2280_202608111930` |
| incremental | `U.46095f9-20df54a-21294a2` |
| fingerprint | `OPPO/PHY120/OP5660L1:16/UKQ1.231108.001/U.46095f9-20df54a-21294a2:user/release-keys` |

这些字段在同份设备样本共存，是检索映射依据；**不是任何网上同名包已经匹配的证明**。包到手后须比对OTA `post-build`/incremental、产品/地区、payload分区元数据及提取的vendor/odm构建信息/ELF build ID；不能只凭“16.0.10.500”或同Android版本认定同构建。分区可能有独立fingerprint，需分别记录，不强行要求每个分区都等于系统fingerprint。

### 1.3 官方渠道和搜索尝试

13次有界公网GET，仅检索公开型号/发布版本及读取官方网页目录；没有提交设备日志、序列号、凭据或二进制。单请求20秒、响应正文上限1MiB，共保存1,716,427字节网页/目录材料。没有付费、登录、运行升级工具或刷写。

| 来源/动作 | 结果及来源可信度 | 大小/版本限制 |
|---|---|---|
| `https://support.oppo.com/cn/software-update/` | 官方域名，但重定向到`https://www.oppo.com/cn/404/`；HTTP200不等于取得下载页 | 保存24874字节；没有包信息 |
| [ColorOS官方固件页](https://www.coloros.com/rom) | 成功，官方公开来源；页面提供现代ColorOS升级工具和旧机型下载入口 | 页面3531字节；工具不是OTA包 |
| 该页面自己的`rom.6e4e7393.js`、`chunk-common.9473c058.js` | 完整取得官方页面逻辑，确认公开brandList/productList接口和参数；按网页相同公开请求头读取，不使用账户或设备身份 | 84756/68759字节；SHA在web-index |
| `/api/colorOS/business/rom/brandList` | 官方目录成功，Find系列brandId=1 | 1030字节 |
| `productList?brandId=0`、`productList?brandId=1` | 热门目录21项、Find目录14项，Find目录返回Find X2及更早系列，**未列PHY120** | 7940/4967字节；仅代表该目录覆盖 |
| 官方页升级工具链接 | `https://coloros-website-cn.allawnfs.com/upgradetool/OplusUpgradeToolSetup.exe` 由官方页直接给出，来源关系可信；未下载、未运行 | exe不是同构建固件；包版本、大小和hash仍unknown |
| Bing三次查询：型号+显示版本、型号+F.28、型号+官方全量包 | 返回HTTP200但结果主题无关，不能作为匹配包或“包不存在”证据 | 原始结果完整保存 |
| Google精确型号/显示版本、DuckDuckGo型号/full OTA | 分别为访问重定向/JS提示、202验证挑战，未取得有效包链接；未绕验证或继续无限重试 | 非有效搜索命中 |

官网vendors公共JS声明1,336,074字节，本轮只保留1MiB前缀，明确标截断；真正用于定位公开目录的common JS完整，未依赖截断片段得出包结论。所有请求URL、重定向、状态、大小、正文SHA256及限额记录在`E/web-index.json`与`E/web/`；这些是**网页/目录哈希，不是固件哈希**。

### 1.4 材料线结论与具体解决选项

仍缺：

- 同构建 `/odm/bin/hw/vendor.oplus.hardware.wifi-aidl-service`。
- 同构建 `/vendor/bin/hw/hostapd`。
- 同构建 `/vendor/bin/hw/android.hardware.wifi-service` 及所需实现库；既有4库不能替代主程序。

本轮没有可验证的当前完整OTA直链，所以**包大小、firmware SHA256、具体下载/解包磁盘需求均unknown**，不能编造数值或从相邻机型取代。没有取得邻近版本包，不对官方旧Find X2包做无关逆向。

下一步可选条件：

1. 获得当前发布版本的官方完整包链接或本机已经下载好的包，先读元数据/大小，再报告来源及所需空间后下载；不点系统“安装”，不刷写。
2. 如仅官方Windows升级工具能提供包，需要独立评估其下载与设备交互方式；本轮未安装/运行工具，也不把工具使用当作本次PoC批准的附带授权。
3. 用户提供合法取得的同构建OTA/镜像或三个ELF及依赖，可以直接做离线比对与最短消费链分析。不能凭第三方商品页、“免解密”工具或近似机型宣称匹配。

新链接确认前不继续猜CDN地址。若找到大包，下载前报告`Content-Length`/官方声明大小、完整或增量属性、来源链、校验值；磁盘预算至少为包体＋目标vendor/odm提取空间＋工具临时空间，缺分区大小时先明确估算的不确定性。大型文件放持久证据盘，不使用tmpfs。随后只提取目标文件及依赖，不刷写。

## 2. PoC交付：标准API受控实验准备

完整方案：[PROPOSAL-MLO-ROUND5-EXPERIMENT.md](../briefs/PROPOSAL-MLO-ROUND5-EXPERIMENT.md)。

- 独立工作树：`/home/btmy520/wifi7hotspot-mlo-round5`。
- 分支`research/mlo-round5-poc`，提交`7e75ed84ab4e2a6a9b2669f12ba212d52971be59`；未合并、安装或部署。
- 8个PoC/测试/说明文件，独立于生产bridge/CLI/UI。
- 产物`experiments/mlo-round5/build/dex/classes.dex`，21152字节，SHA256 `d5b94ed6efab7ede0f4801ca2eeb010fc342fab092deb66b731f362ec8c19a10`。

**实际可审查行为**：完整读取并私有备份原Parcelable→往返校验和主机副本校验→只替换双band ACS map→检查非拓扑字段完全一致→提交并检查boolean和读回→标准AP启动→有界观察回调→finally恢复并校验。没有静默OR-mask回退。

最小实验选用AP-only标准Wi-Fi API，不启动TetheringManager/NAT/DHCP；要求AP和Wi-Fi原本关闭，禁止自动改变原活动会话。它能回答配置校验、启动路径、双实例/降级及MLD回调问题；不能直接验证互联网连接、多链路数据或完整AP MLO信令。此取舍降低原会话恢复范围；不符前提时方案停止，不额外关闭用户网络。

## 3. 主机测试、发现和修正

已完成：

- 9项Java事务测试：正常顺序，preflight失败无写入，配置拒绝不启动，配置调用异常、读回差异、启动拒绝/异常、观察异常时进入恢复，恢复失败向外传播。
- 5项主机采集/入口测试：无批准标记不进入ADB；独立恢复要求远端退出审查；拒绝session命令注入；输出上限和本地进程回收；超时和证据不得覆盖。
- 编译DEX成功。测试/编译日志在`E/build-reviewed.*`、`E/host-tests.*`；Java8编译参数有工具链过时/弃用警告，无构建失败。

定向核查一个同构建API类`SoftApState`，用于PoC回调ABI，不是扩展OEM调用者扫描。发现其`mState/mFailureReason`是包可见字段，改为公开`getState()`及仅FAILED时的`getFailureReason()`，避免反射到不可用字段。另在主机审查时补上“启动已尝试但AP仍显示关闭也要提交stop”的恢复顺序，防止把延迟启动误当完成恢复。

**未测试**：Android运行初始化、权限、Parcel往返、实际API调用/回调、无线运行和真机恢复。源码中的preflight专门将这些未知条件变成执行前闸门；不将主机测试通过描述为实机可用。

## 4. 第五轮实际决策和停止点

选择 **B，提交阶段方案待批准**。获批准后仅部署本PoC并按方案先snapshot；完整原配置、主机备份、原状态或权限等任一闸门无法满足，转为具体C类阻塞，**不执行拓扑提交/热点启动**。不会为了通过实验修改max-MLD、猜OEM命令或绕权限。

native材料线目前具体阻塞是“已检查的本地材料和官方公开目录没有匹配当前构建的包/目标文件”；解决选项已列出，不推导OEM入口不存在。PoC线无需等待整个native链闭合。成功观察两个实例也仅交付双实例证据，真实AP MLO仍需独立的MLD/ML element/客户端多链路关联及数据证据。

本轮零ADB调用，无新增设备状态或待回滚设备配置。主机保留分支、源码、DEX、测试和网络获取索引；主工作树仅新增第五轮报告/方案并追加MLO日志，旧路线历史和已有补丁未覆盖。
