# Wi-Fi 7 极速热点引擎 (OPPO / OnePlus 专属定制版)

专为 **OPPO (ColorOS)** 与 **OnePlus (一加)** 骁龙旗舰机型（如 OPPO Find X7 Ultra、一加 12 等高通骁龙 8 Gen 3 / 8 Gen 2 设备）量身定制的高性能无线热点调节工具。

---

## 🌟 核心特性

1. **5GHz 160MHz 满血极速（推荐）**
   - 突破 ColorOS 默认 80MHz 频宽限制，解锁 160MHz DFS 满血频宽。
   - 自动切换国家码（US 区域规则）并锁定信道 36 / 44 / 149。
   - 物理握手协商速率直达 **2882 Mbps**（双流 2x2 MIMO 160MHz）。
   - 完美兼容所有支持 160MHz 的 PC（Intel Wi-Fi 6/6E/7 网卡、Killer 网卡等）。

2. **6GHz 满血模式（320MHz）**
   - 强制启用 6GHz 频段与 320MHz 极致频宽（Wi-Fi 7 / 802.11be）。
   - 强制启用 WPA3-Personal (SAE) 强化安全认证协议（6GHz 强制标准）。
   - 握手速率突破 **4323 Mbps ~ 5764 Mbps**（需在支持 6GHz 频段的境外区域或解除管制的环境下使用）。

3. **双重特权权限架构**
   - **Shizuku 模式**：通过 Shizuku 授权，免 Root 直接获得 ADB 级系统权限。
   - **ADB 模式**：直连电脑 ADB 执行或通过本地 UID 2000 特权服务运行。

4. **Google Material Design 3 (MD3) 设计规范**
   - 采用官方 Material Design 3 暗色调设计语言（Dark Elevation Tokens）。
   - 响应式英雄状态卡（Hero Card）、2×2 核心射频指标微件、状态胶囊徽标。
   - 包含实时内核/服务控制台输出，清晰展示热点启动与射频参数生效状态。

5. **原生自适应图标 (Adaptive Icon)**
   - 遵循 Android 8.0 ~ Android 14+ 自适应图标规范（`res/mipmap-anydpi-v26/`）。
   - 纯白底色 (`#FFFFFF`) + Google 经典 Android 绿人机器人 (Bugdroid)，兼容各类启动器形状与图标包。

---

## 📁 源码目录结构

```text
wifi7hotspot/
├── app/
│   └── src/main/
│       ├── AndroidManifest.xml        # 清单文件 (Target SDK 34, Shizuku Provider)
│       ├── java/com/btmy/wifi7hotspot/
│       │   ├── MainActivity.java      # 主界面逻辑 (MD3 交互、状态监控、Shizuku 权限)
│       │   ├── ShellUtils.java        # 特权 Shell 执行引擎
│       │   └── R.java
│       ├── res/
│       │   ├── layout/activity_main.xml # MD3 界面布局
│       │   ├── values/colors.xml        # MD3 配色体系
│       │   ├── values/strings.xml
│       │   ├── values/styles.xml
│       │   ├── drawable/                # MD3 卡片、按钮、徽标 Drawable
│       │   ├── mipmap-anydpi-v26/       # Android 自适应小绿人图标 (白底)
│       │   └── mipmap-*/                # 各分辨率兜底图标
│       └── assets/
│           ├── wifi7.sh               # 射频参数配置脚本
│           ├── wifi7ap.dex            # 热点注入 Dex
│           ├── stoptether.dex         # 热点关闭 Dex
│           └── startsimple.dex        # 热点唤醒 Dex
├── tools/                             # 独立构建工具链 (无需庞大 Android SDK)
│   ├── aapt2                          # 资源编译器
│   ├── android.jar                    # Android 34 Framework Stubs
│   ├── r8.jar                         # D8 / R8 字节码编译器
│   ├── uber-apk-signer.jar            # APK v1/v2/v3 签名工具
│   └── shizuku-*                      # Shizuku API 依赖库
├── build.sh                           # 一键编译/打包/签名/安装脚本
├── wifi7hotspot-oppo.apk              # 编译输出的签名安装包
└── README.md                          # 本说明文档
```

---

## 🛠️ 一键编译与安装

本工程自带轻量级独立构建工具链，无需安装数十 GB 的 Android Studio 即可秒级编译：

### 1. 仅编译打包 APK
```bash
cd /home/btmy520/wifi7hotspot
./build.sh
```
编译完成后将在当前目录生成 `wifi7hotspot-oppo.apk`，同时自动同步至 `/home/btmy520/wifi7hotspot-oppo.apk`。

### 2. 编译并自动安装到手机
确保手机开启 USB 调试并连入电脑：
```bash
./build.sh --install
```

---

## 📱 使用指南

1. **打开应用**：在手机桌面找到小绿人图标的 **Wi-Fi 7 极速热点**。
2. **授予权限**：
   - 若已运行 Shizuku：应用将弹出请求授权窗口，点击「允许」即可。
   - 若未运行 Shizuku：通过 USB 连接电脑，应用可直接使用 ADB 权限服务。
3. **极速模式切换**：
   - 点击 **「5GHz 160MHz 极速 (推荐)」**：自动关闭并重启热点，使 160MHz DFS 参数生效。电脑或接收端连接后，握手速率即显示为 2882 Mbps。
   - 点击 **「6GHz 满血模式」**：激活 320MHz 超宽频与 SAE 认证。
4. **状态复位**：
   - 随时点击 **「重置为系统默认」**，即可将所有热点与区域设置恢复出厂默认。
