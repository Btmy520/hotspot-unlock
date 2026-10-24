# 原版 1.0.0 共存衍生包构建器

`build_legacy.py` 从保留的历史 APK 生成单独安装的共存衍生包。它不安装 APK，不调用 ADB，也不修改正式仓库。原 APK 完整归档到新构建目录，固定 SHA-256：

```
bae22bffe7ab20fa7b350c9472a7a48f128edd54e9f9ada97e19bc39cf817090
```

这对应 `wifi7hotspot-oppo.apk`（1.0.0/code 1，原显示名 `Wi-Fi 7 Turbo Hotspot`），不接受后来同版本号的 `hotspot-unlock.apk` 或任意源码重建包。修改后的包是明确标识的兼容衍生版，不能称为字节未改的原始 APK。

## 改动边界

- 安装包名：`com.btmy.wifi7hotspot.legacy`；provider authority：`com.btmy.wifi7hotspot.legacy.shizuku`。
- 中文名称 `Wi-Fi7原版1.0`，默认名称 `Wi-Fi7 Legacy1.0`。
- Activity 写为原类全限定名 `com.btmy.wifi7hotspot.MainActivity`；Java class namespace 保持原值。
- 仅在已核验的五个 smali 文件的 `const-string` 中替换资产名称：

| 原资产/共享名称 | 共存名称 |
| --- | --- |
| wifi7core | wifi1core |
| binderbridge.dex | legacybridge.dex |
| wifi7.sh | wifi1.sh |
| shizuku_watchdog.sh | legacy_watchdog.sh |
| test_6g_unlock.sh | legacy_6g_test.sh |

资产仍部署到 `/data/local/tmp/`，但文件名和 watchdog 检测名称独立。两个脚本中的 core 名称同步替换。原 core 只在偏移 `0x4270` 将唯一的 `/data/local/tmp/binderbridge.dex` 等长替换为 `/data/local/tmp/legacybridge.dex`；验证完整原 core 哈希、唯一出现次数、偏移、长度和前后字节。bridge DEX 保持字节一致，其 SHA-256 为 `e1a6080935cafeea00f8be210a56b67f86aa39e8caae36e7ec4ff7be06ef285b`。

热点系统配置、无线电和 Shizuku 服务仍属于整台手机。共存意味着安装身份与辅助执行文件隔离；两个 App 不应同时控制热点。历史 watchdog 的 ADB TCP 设置及旧实验脚本的系统副作用保持原逻辑，构建器不会运行它们。新包须独立获得相应授权。

## 构建

需要 Python 3、apktool **3.0.3**、Java 17，以及现有 `uber-apk-signer.jar`。每次使用全新的构建目录和输出路径；禁止覆盖。输入哈希或已知解码文件哈希/匹配次数不符即失败。默认使用签名工具 JAR 内的明确 debug key，不隐式查找用户 keystore。

```bash
python3 build_legacy.py \
  --source-apk /home/btmy520/RustroverProjects/wifi7hotspot/wifi7hotspot-oppo.apk \
  --work-dir /tmp/hotspot-legacy-build-new \
  --output /tmp/hotspot-legacy-1.0.apk \
  --signer /home/btmy520/RustroverProjects/wifi7hotspot/tools/uber-apk-signer.jar \
  --java /opt/openjdk/jdk-17.0.2/bin/java
```

可用 `--apktool` 指定工具绝对路径。构建依次执行 decode、受限补丁、build、签名、签名/对齐验证、对**实际已签名 APK**重新 decode。最终检查 ZIP 成员无重复且 CRC 正确、安装包名、authority、Activity、两种名称、版本、所有资产字节、完整资源及资源 ID，以及全部 smali 是否等于已审计补丁。只有全部验证通过才写出 `--output`。

构建目录保留 `changes.json`（每个替换次数及变更前后 hash）、`verification.json`（命令、返回码、工具及输出 hash）、每一步 stdout/stderr、原 APK 副本、解码前后树、未签名/已签名中间包。失败也保留报告，`status=failed` 不代表可交付。只对 `status=verified` 且完整验证的输出进行后续真机安装。

这是可重复执行并核验同一变更集的构建流程，不承诺不同环境或打包时间产生逐字节相同 APK；每次记录最终哈希用于精确绑定测试与安装对象。

```bash
python3 -m unittest discover -s . -p 'test_build_legacy.py' -v
```

host 测试覆盖未知输入拒绝、替换计数、重复路径、错误偏移、ELF 等长局部补丁、未知 XML 不写入、签名验证输出、ZIP 重复成员与旧资产拒绝。完整构建还必须通过最终 APK 验证；这些静态验证不代表已在手机上运行成功。
