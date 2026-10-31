# 原版1.0.0共存安装与dev分支（2026-10-24）

用户为排查当前5GHz热点的电脑识别/握手问题，要求安装接手前的原版1.0.0并与当前开发版共存，同时从此在dev分支开发。用户确认选择接手前原版，而非Git最早初始提交。

## 来源与结果

输入为仓库保留的`wifi7hotspot-oppo.apk`，原显示名Wi-Fi 7 Turbo Hotspot，1.0.0/code1，521404字节，SHA256：
`bae22bffe7ab20fa7b350c9472a7a48f128edd54e9f9ada97e19bc39cf817090`。

改名阶段另有同版本号1.0.0 APK，SHA2051800f…，不是本轮输入。仓库根`hotspot-unlock.apk`实际是较早1.5.0；本轮依据手机包管理器和SHA确认当前开发版为1.8.0/code10，不使用该过期文件安装。

最终共存包：`com.btmy.wifi7hotspot.legacy`，名称中文`Wi-Fi7原版1.0`、默认`Wi-Fi7 Legacy1.0`，仍为1.0.0/code1，521206字节。最终SHA256：
`c1095096b614631b8ee265ee768221926f402c95898a9cb910c6c0a214fbb956`。

手机原有`com.btmy.wifi7hotspot`保留1.8.0/code10，APK SHA256：
`f5b394244bf03f02fe44dead6e5d1f35e9f2e9de4a64e380e52c164d352d421d`。

## 最小共存修改

Manifest使用独立安装包名和`com.btmy.wifi7hotspot.legacy.shizuku` authority；Activity使用完整原类名`com.btmy.wifi7hotspot.MainActivity`。Java类namespace、资源ID、原射频逻辑保持。

| 原辅助文件 | 共存旧版文件 |
|---|---|
| wifi7core | wifi1core |
| binderbridge.dex | legacybridge.dex |
| wifi7.sh | wifi1.sh |
| shizuku_watchdog.sh | legacy_watchdog.sh |
| test_6g_unlock.sh | legacy_6g_test.sh |

五文件仍位于`/data/local/tmp/`，资产加载名、命令、脚本和watchdog检测同步修改。原版core在偏移0x4270的32字节路径范围内，将`/data/local/tmp/binderbridge.dex`等长替换为`/data/local/tmp/legacybridge.dex`。脚本断言原core SHA、唯一匹配、精确偏移、长度和前后所有字节不变；bridge DEX逐字节保留。

这是以原APK为输入的共存衍生包，带有明确的安装身份/路径修改，不是原APK原封不动的副本。手机只有一套热点配置和射频，两个App应轮流操作；隔离辅助文件不会产生两套独立系统热点。旧版仍使用原来的Shizuku授权流程，未添加当前开发版的Root UI。

## 可复现工具与代码位置

- `tools/legacy-coexist/build_legacy.py:23`：独立包名常量。
- `tools/legacy-coexist/build_legacy.py:26`：五个运行资产映射。
- `tools/legacy-coexist/build_legacy.py:85`：固定哈希及等长ELF路径补丁。
- `tools/legacy-coexist/build_legacy.py:171`：已签名APK重新解码，对比Manifest、版本、全部smali、资源及资产。
- `tools/legacy-coexist/build_legacy.py:197`：ZIP唯一成员和CRC验证。
- `tools/legacy-coexist/test_build_legacy.py`：12项主机回归。
- `tools/legacy-coexist/README.md`：完整构建命令与共存边界。

构建器固定来源APK和apktool3.0.3，对每处修改核对哈希和计数，拒绝未知输入与覆盖已有输出。使用独立构建目录、显式选择签名工具内置debug key；不调用ADB。所有输出须先通过签名/zipalign、重解码验证才标记verified。

## 验证和安装

12项主机测试通过。完整构建与签名验证通过；实际签名APK重解码后97个smali类、62个资源文件与预期树一致，222个资源ID/名称对应关系保持。所有R类不变；五个旧共享执行文件引用已替换。原core仅路径范围内发生变化，bridge原样。静态包审计使用现有apktool和字节检查，没有可用REA服务，不标称REA Evidence。

第一轮签名验证实际成功，但构建器最初匹配错误的成功文案而拒绝产物；已改成同时验证唯一签名成功、对齐成功、1个APK/0错误，并补回归。先前已验证产物ec558d…曾安装，随后使用最终构建器输出c10950…更新同一个legacy包，最终安装/交付/哈希统一绑定c10950…。当前开发版没有被替换。

ADB initially因沙箱缺USB访问而不能枚举设备；经用户在电脑终端启动ADB服务后恢复，未修改电脑网卡设置。最终通过ADB传输、Root包管理器安装成功，临时安装APK已删除。包管理器同时列出legacy UID10384和当前版UID10357。`am start -W`报告Status: ok、COLD；旧版进程保持存活。

安装前后比对：当前1.8.0 APK、五个原路径辅助文件状态/哈希及用户checkpoint均保持。已验证安装共存和旧版启动。尚未进行旧版授权后的自动部署、热点启动、电脑握手或吞吐验收；本轮没有为对照自动更改射频参数或开启旧版6GHz实验脚本。

## 分支与下一轮

从原HEAD `a1e96be`创建并切换`dev`；后续新提交默认进入dev，规则写入CONTRIBUTING。master仍指向原基线；原有未跟踪scratch/保留。

下一轮优先进行原版和1.8.0的同参数对照：固定相同5GHz信道、频宽、安全模式和Wi-Fi7开关，逐次确认实际运行值，再比较电脑的扫描、认证与关联结果。由结果判断是配置/后端行为差异还是客户端兼容问题。MLO/HBS研究记录保留，本轮没有声称双链路已实现。

结束前复读本报告、PROJECT-STATUS、构建/安装/共存比对记录、轮次日志和Git状态。
