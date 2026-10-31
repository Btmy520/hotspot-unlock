# PHY120 MLO 原生研究工具

这些工具用于人工监督的Root实验，未接入hotspot unlock App；不是已验收的产品激活后端。

- `kernel-probe/`只读内核逐link状态，`fixtures/`是本轮实际脱敏回包。
- `verify_results.py`只读取本机证据，分开判断命令接受、native状态、内核运行及收尾；HBS保持未验证。
- prepare脚本仅生成私密随机配置和已审阅模板；实际执行另由runner完成。使用说明与异常处置见[RESEARCH-RUNNER.md](RESEARCH-RUNNER.md)。
- 单条36/80已取得MLD运行证据；80+80第二条在15次观察内仍HT_SCAN；80+20第二条信标设置被拒绝(-114)。任何命令OK都不等于双链路或HBS成功。

本机Python回归共27项：结果评估器15项、实际kernel fixture 2项、runner主机模拟测试10项。在本目录执行 `python3 -m unittest discover -p 'test_*.py'`；另见kernel-probe构建门禁。Java guard已通过javac/D8构建；重构后本轮完成一次第二MLD链路失败采集，120/75秒版本完成一次独立双AP频率不符的正常失败收尾。超时/所有故障分支仍未真机覆盖。

禁止提交sessions、配置口令、原始debug日志、构建缓存或手机保存配置。提交的fixture不含SSID、MAC或口令；生成的检查点内容只在guard内存比较。完整脱敏证据随本轮交付包提供，目录与每次UUID绑定。

`verify_results.py`本轮评估的是交付包中的旧archive/verified-runs格式；新runner的`runs/UUID`采用独立typed JSON和manifest，尚未接入该评估器。不要把两种格式混用或宣称已有自动激活验收流水线。

## Root 运行时定位（2026-10-24）

- `kernel_trace.py` 使用独立trace instance；先核对模块SHA和加载Build ID，再登记临时probe，采样后清理并读回。仅适用于已审阅的PHY120二进制偏移。
- `netlink-trace/` 是只跟踪自有子进程的Rust Netlink观察器；真机仅只读GETFAMILY self-test通过，尚未完成hostapd模式验证。
- `dual-ap/` 是两个独立5GHz AP的受控对照。实机得到不同vdev2/3，但第二个149请求落在36/20；不代表双高频并发，更不代表MLO/HBS。
- 静态解释及完整运行事实见`docs/tasks/reports/REPORT-MLO-RUNTIME-20261024.md`（仓库根目录下）。

额外Python回归：本目录`test_kernel_trace.py`15项；在`dual-ap/`运行发现测试共21项。研究Rust观察器7项通过、1项host ptrace集成明确忽略；不计入产品core大小。
