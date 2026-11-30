# 文档导航

这里是 `Hotspot-unlock` 的文档总入口。根目录 [README](../README.md) 是项目门面；本文负责回答“**我想了解 X，该读哪一篇**”。

> 代码与当前实机测试结果优先于早期文字说明。第一次看项目建议先读 [项目读本](GUIDE.md)，需要真机调试先看 [阅读须知](notes/READ-FIRST.md)。

---

## 30 秒路径

| 你的目的 | 从这里开始 |
| --- | --- |
| 搞懂项目是什么、能做什么 | [项目读本](GUIDE.md) |
| 看五层架构、数据流与安全模型 | [系统架构文档](ARCHITECTURE.md) |
| 看各功能实测状态与边界 | [能力矩阵](notes/CAPABILITY-MATRIX.md) |
| 作为维护者系统阅读 | [维护开发者阅读路线](MAINTAINER-GUIDE.md) |
| 刚开始学 Rust / 读核心代码 | [Rust 阅读路线](RUST-READING-GUIDE.md) |
| 查代码规范、双语注释与安全红线（S1–S10） | [代码规范与安全红线](CODING-STANDARDS-AND-SECURITY.md) |
| 改代码 / 提 PR | [贡献指南](CONTRIBUTING.md) → [系统架构文档](ARCHITECTURE.md) |
| 跑 CLI / 看子命令 | [CLI 参考](notes/CLI.md) |
| 做前端 / 设计系统 | [M3 Expressive 设计规范](design/M3-EXPRESSIVE-SPEC.md) |
| 改桌面图标 / 适配 ColorOS 四格双格 | [桌面图标适配](design/LAUNCHER-ICON.md) |
| 分辨早期旧结论与证据分级 | [阅读须知](notes/READ-FIRST.md) |
| 查版本演进与分支布局 | [时间线](notes/TIMELINE.md) |
| 查专业术语 | [术语表](notes/GLOSSARY.md) |

---

## 目录地图

```text
docs/
├── README.md                          # 本文：文档总导航与维护约定
├── ARCHITECTURE.md                    # 五层架构映射、数据流、安全模型、ADR 与基线
├── GUIDE.md                           # 人类读本：概念、状态、架构、上手与 FAQ
├── CODING-STANDARDS-AND-SECURITY.md   # 跨语言代码规范、双语注释规范与 S1–S10 安全红线
├── CONTRIBUTING.md                    # 质量门禁、扩展点与提交规范
├── MAINTAINER-GUIDE.md                # 维护开发者快速上手与阅读路线
├── RUST-READING-GUIDE.md              # Rust 新手阅读 wifi7core 路线
├── design/
│   ├── M3-EXPRESSIVE-SPEC.md          # Material 3 Expressive 设计规范（Compose）
│   └── LAUNCHER-ICON.md               # 桌面图标几何与 ColorOS ART+ 适配说明
├── notes/
│   ├── READ-FIRST.md                  # 阅读须知：证据分级、旧结论澄清与安全边界
│   ├── CAPABILITY-MATRIX.md           # 能力 × 权限 × 证据分级总表
│   ├── CLI.md                         # wifi7core CLI 命令参考
│   ├── TIMELINE.md                    # 版本演进与分支时间线
│   └── GLOSSARY.md                    # 术语表
└── assets/
    └── screenshots/                   # README 展示用的实机截图
```

---

## 按角色推荐阅读顺序

### 新上手的开发者
1. [项目读本](GUIDE.md)
2. [能力矩阵](notes/CAPABILITY-MATRIX.md) & [阅读须知](notes/READ-FIRST.md)
3. [系统架构文档](ARCHITECTURE.md)
4. [时间线](notes/TIMELINE.md)

### 做前端 / Compose UI
1. [M3 Expressive 设计规范](design/M3-EXPRESSIVE-SPEC.md)
2. [系统架构文档](ARCHITECTURE.md)（前端状态管理与动态权限收缩）
3. [贡献指南](CONTRIBUTING.md)

### 改 Rust 核心或 Binder 桥
1. [贡献指南](CONTRIBUTING.md) & [代码规范与安全红线](CODING-STANDARDS-AND-SECURITY.md)
2. [系统架构文档](ARCHITECTURE.md)
3. [Rust 阅读路线](RUST-READING-GUIDE.md)
4. 源码：`rust/wifi7core/src/` 与 `binderbridge/src/`

### 只想编译与使用 App / CLI
1. [根目录 README](../README.md#quick-start)
2. [CLI 参考](notes/CLI.md)

---

## 维护约定

1. **移动或删除文档必须修链**：修改文档后跑一次全仓相对链接校验，保证 0 断链。
2. **区分事实与推断**：区分配置意图（L0）、Framework 接受（L1）、状态快照（L2）、内核/驱动确认（L3）与客户端实测（L4），不夸大能力边界。
3. **同步中英文**：改 App 文案时，中英资源键（各 683 条）必须保持完全一致；改 CLI 文案同步 `i18n.rs`；公开 API 遵循中英双语注释规范。
4. **隐私卫生**：仓库文档与截图中不得出现真实 Wi-Fi 密码、个人路由器 SSID、MAC 地址、真实设备序列号或本机绝对路径。

---

## 相关入口

- [项目主页 README](../README.md)
- [项目读本 GUIDE](GUIDE.md)
- [系统架构文档 ARCHITECTURE](ARCHITECTURE.md)
- [能力矩阵 CAPABILITY-MATRIX](notes/CAPABILITY-MATRIX.md)
