//! # `wifi7core` CLI — hotspot unlock 特权控制终端
//!
//! 采用 `clap` 声明式解析器替代旧 Java 版手工 `getArg` 循环；
//! 零 ART 开销原生 ELF 执行，支持本机 Shizuku/UID 2000 执行与 PC 端 ADB 远程驱动。

use std::error::Error;
use std::process::ExitCode;
use std::str::FromStr;
use std::thread::sleep;
use std::time::Duration;

use clap::{Args, Parser, Subcommand};
use wifi7core::domain::{Band, Bandwidth, ChannelPlanner, RadioProfile, Security};
use wifi7core::exec::{AdbExecutor, PrivilegeExecutor, ShellExecutor};
use wifi7core::i18n::{Lang, MsgKey};
use wifi7core::orchestrator::{ApplyRfProfileUseCase, StopHotspotUseCase, DEFAULT_BRIDGE_PATH};
use wifi7core::status::HotspotState;
use wifi7core::vendor::{ANTI_SLEEP_LOCK_COMMANDS, ANTI_SLEEP_UNLOCK_COMMANDS};

#[derive(Parser, Debug)]
#[command(
    name = "wifi7core",
    version,
    about = "hotspot unlock Native Core Engine (OPPO / OnePlus / Qualcomm)"
)]
struct Cli {
    /// 强制界面与日志语言 (zh | en)
    #[arg(long, global = true)]
    lang: Option<String>,

    /// 使用 PC 端 ADB 远程执行器（替代本机 Shell 执行器）
    #[arg(long, global = true)]
    adb: bool,

    /// 指定 ADB 设备序列号（多设备环境用，如 359a1c59）
    #[arg(long, global = true)]
    adb_serial: Option<String>,

    #[command(subcommand)]
    command: Commands,
}

#[derive(Subcommand, Debug)]
enum Commands {
    /// 应用射频配置并拉起热点 (别名: start, tune)
    #[command(alias = "start", alias = "tune")]
    Apply(ApplyArgs),

    /// 停止热点服务并释放射频资源 (别名: off)
    #[command(alias = "off")]
    Stop(StopArgs),

    /// 查询当前热点射频状态
    Status(StatusArgs),

    /// Read actual client PHY samples locally (Root required).
    Clients(StatusArgs),

    /// Read-only framework/driver capability diagnostics (never activates MLO/HBS).
    Capabilities(CapabilitiesArgs),

    /// Observe current AP-role interfaces locally (Root required; not MLO evidence).
    Links(StatusArgs),

    /// 查询指定频段与频宽的规划信道集
    Channels(ChannelsArgs),

    /// 锁定防休眠常开与最大超时 (2147483647ms)
    Antisleep(AntiSleepArgs),

    /// 运行前台看门狗守护循环
    Watchdog(WatchdogArgs),
}

#[derive(Args, Debug)]
struct ApplyArgs {
    /// 射频工作频段: 2.4g | 5g | 6g
    #[arg(short, long, default_value = "5g")]
    band: String,

    /// 射频信道频宽: 20 | 40 | 80 | 160 | 320
    #[arg(
        short,
        long,
        visible_alias = "bandwidth",
        visible_alias = "bw",
        default_value_t = 160
    )]
    width: u16,

    /// 指定信道 (0 表示自适应 ACS)
    #[arg(short, long, default_value_t = 0)]
    channel: u8,

    /// 安全加密认证协议: open | wpa2 | wpa3
    #[arg(short, long, visible_alias = "security", default_value = "wpa3")]
    sec: String,

    /// 是否开启 Wi-Fi 7 (802.11be)
    #[arg(
        long,
        num_args = 0..=1,
        default_missing_value = "true",
        default_value = "true",
        action = clap::ArgAction::Set
    )]
    be: bool,

    /// 热点密码 (至少 8 位，未指定时沿用当前配置)
    #[arg(short = 'p', long, visible_alias = "password")]
    pass: Option<String>,

    /// 终端上 `binderbridge.dex` 的部署路径
    #[arg(long, default_value = DEFAULT_BRIDGE_PATH)]
    bridge_path: String,
}

#[derive(Args, Debug)]
struct StopArgs {
    /// 终端上 `binderbridge.dex` 的部署路径
    #[arg(long, default_value = DEFAULT_BRIDGE_PATH)]
    bridge_path: String,
}

#[derive(Args, Debug)]
struct StatusArgs {
    /// 输出紧凑 JSON 格式（供 Android UI / 脚本解析）
    #[arg(long)]
    json: bool,
}

#[derive(Args, Debug)]
struct CapabilitiesArgs {
    /// Output compact versioned JSON for the Android UI.
    #[arg(long)]
    json: bool,

    /// Path to the existing Binder bridge on the device.
    #[arg(long, default_value = DEFAULT_BRIDGE_PATH)]
    bridge_path: String,
}

#[derive(Args, Debug)]
struct ChannelsArgs {
    /// 目标频段: 2.4g | 5g | 6g
    #[arg(short, long, default_value = "5g")]
    band: String,

    /// 目标频宽: 20 | 40 | 80 | 160 | 320
    #[arg(
        short,
        long,
        visible_alias = "bandwidth",
        visible_alias = "bw",
        default_value_t = 160
    )]
    width: u16,

    /// Query current SAP availability instead of only the standard channel plan.
    #[arg(long)]
    device: bool,

    /// 以 JSON 数组格式输出
    #[arg(long)]
    json: bool,
}

#[derive(Args, Debug)]
struct AntiSleepArgs {
    /// 恢复系统默认休眠策略
    #[arg(long)]
    restore: bool,
}

#[derive(Args, Debug)]
struct WatchdogArgs {
    /// 看门狗检测轮询间隔（秒）
    #[arg(long, default_value_t = 10)]
    interval: u64,
}

fn resolve_executor(adb: bool, serial: Option<String>) -> Box<dyn PrivilegeExecutor> {
    if adb {
        Box::new(AdbExecutor::new(serial))
    } else {
        Box::new(ShellExecutor)
    }
}

fn resolve_lang(override_lang: Option<&str>) -> Lang {
    if let Some(s) = override_lang {
        Lang::from_str(s).unwrap_or_else(|()| Lang::detect())
    } else {
        Lang::detect()
    }
}

fn main() -> ExitCode {
    let cli = Cli::parse();
    let lang = resolve_lang(cli.lang.as_deref());
    if cli.adb && matches!(cli.command, Commands::Clients(_)) {
        eprintln!("clients must run on the device: adb shell su -c 'wifi7core clients --json'");
        return ExitCode::FAILURE;
    }
    let executor = resolve_executor(cli.adb, cli.adb_serial);

    let result = match cli.command {
        Commands::Apply(args) => run_apply(&args, lang, &*executor),
        Commands::Stop(args) => run_stop(&args, lang, &*executor),
        Commands::Status(args) => run_status(&args, lang, &*executor),
        Commands::Clients(_) => serde_json::to_string(&wifi7core::orchestrator::query_clients(&*executor))
            .map(|json| println!("{json}"))
            .map_err(Into::into),
        Commands::Capabilities(args) => run_capabilities(&args, &*executor),
        Commands::Links(args) => run_links(&args, &*executor),
        Commands::Channels(args) => run_channels(&args, &*executor),
        Commands::Antisleep(args) => {
            run_antisleep(&args, lang, &*executor);
            Ok(())
        }
        Commands::Watchdog(args) => run_watchdog(&args, lang, &*executor),
    };

    match result {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("{}{}", lang.msg(MsgKey::OperationFailed), e);
            ExitCode::FAILURE
        }
    }
}

fn run_apply(args: &ApplyArgs, lang: Lang, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let band = Band::from_key(&args.band)
        .ok_or_else(|| format!("unsupported band: '{}' (expected: 2.4g, 5g, 6g)", args.band))?;

    let bandwidth = Bandwidth::from_mhz_ceiling(args.width);

    let security = Security::from_key(&args.sec).ok_or_else(|| {
        format!(
            "unsupported security: '{}' (expected: open, wpa2, wpa3)",
            args.sec
        )
    })?;

    let channel = if args.channel == 0 {
        None
    } else {
        Some(args.channel)
    };

    let profile = RadioProfile {
        band,
        bandwidth,
        channel,
        security,
        wifi7: args.be,
    };

    println!(
        "{}",
        lang.rf_config_line(
            profile.band.key(),
            profile.bandwidth.mhz(),
            &profile.channel.map_or("ACS".to_string(), |c| c.to_string()),
            profile.security.key(),
            profile.wifi7,
        )
    );

    println!("{}", lang.msg(MsgKey::StartingTethering));

    let use_case = ApplyRfProfileUseCase::new(&args.bridge_path);
    let summary = use_case.execute(&profile, args.pass.clone(), executor)?;

    println!("{}", lang.msg(MsgKey::StartedSuccess));
    println!(
        "{}",
        lang.verified_radio_line(
            profile.band.key(),
            summary.verified_radio.channel,
            summary.bandwidth_mhz
        )
    );
    println!("    -> Device: {}", summary.device_model);
    println!("    -> Vendor Adapter: {}", summary.adapter_name);
    println!("    -> Channels: {:?}", summary.planned_channels);
    println!(
        "    -> Requested theoretical 2x2 PHY rate: {} Mbps",
        summary.phy_rate_mbps
    );

    Ok(())
}

fn run_stop(args: &StopArgs, lang: Lang, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    println!("{}", lang.msg(MsgKey::StoppingHotspot));
    let use_case = StopHotspotUseCase::new(&args.bridge_path);
    use_case.execute(executor)?;
    println!("{}", lang.msg(MsgKey::StoppedSuccess));
    Ok(())
}

fn run_status(args: &StatusArgs, lang: Lang, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let state = HotspotState::query(executor)?;

    if args.json {
        let json_str = state.to_json()?;
        println!("{json_str}");
        return Ok(());
    }

    let status_str = if state.is_running {
        lang.msg(MsgKey::StatusRunning)
    } else {
        lang.msg(MsgKey::StatusStopped)
    };

    println!("=== Hotspot Status ===");
    println!("State:         {status_str}");
    println!("SSID:          {}", state.ssid);
    println!("Band:          {}", state.band.map_or("--", Band::key));
    println!(
        "Bandwidth:     {}",
        state
            .bandwidth_mhz
            .map_or_else(|| "--".to_string(), |w| format!("{w} MHz"))
    );
    println!("Channel:       {}", state.channel);
    println!("Frequency:     {} MHz", state.frequency);
    println!("Security:      {}", state.security.map_or("--", Security::key));
    println!("Wi-Fi 7:       {}", state.wifi7);
    println!("PHY estimate:  {} Mbps (2x2, not measured)", state.phy_rate_mbps);
    println!("AP instances:  {}", state.ap_instance_count);
    println!("AP standard:   {:?} (Framework report)", state.reported_standard);
    println!("Wi-Fi 7 requested: {}", state.wifi7_requested);

    Ok(())
}

fn run_capabilities(args: &CapabilitiesArgs, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let report = wifi7core::orchestrator::query_capabilities(&args.bridge_path, executor);
    let json = if args.json {
        serde_json::to_string(&report)?
    } else {
        serde_json::to_string_pretty(&report)?
    };
    println!("{json}");
    Ok(())
}

fn run_links(args: &StatusArgs, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let report = wifi7core::orchestrator::query_links(executor);
    let json = if args.json {
        serde_json::to_string(&report)?
    } else {
        serde_json::to_string_pretty(&report)?
    };
    println!("{json}");
    Ok(())
}

fn run_channels(args: &ChannelsArgs, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let band = Band::from_key(&args.band).ok_or_else(|| format!("unsupported band: '{}'", args.band))?;

    let bandwidth = Bandwidth::from_mhz_ceiling(args.width);

    let profile = RadioProfile {
        band,
        bandwidth,
        channel: None,
        security: Security::Wpa3Sae,
        wifi7: true,
    };

    profile.validate().map_err(|errors| format!("{errors:?}"))?;
    let channels = if args.device {
        wifi7core::orchestrator::query_channels(
            &profile,
            wifi7core::orchestrator::DEFAULT_BRIDGE_PATH,
            executor,
        )?
    } else {
        ChannelPlanner::plan(&profile).to_vec()
    };

    if args.json {
        println!("{}", serde_json::to_string(&channels)?);
    } else {
        println!("{channels:?}");
    }

    Ok(())
}

fn run_antisleep(args: &AntiSleepArgs, lang: Lang, executor: &dyn PrivilegeExecutor) {
    // 命令组统一维护于 vendor 层常量，此处仅按方向选择并逐条 best-effort 下发
    let (cmds, msg_key) = if args.restore {
        (ANTI_SLEEP_UNLOCK_COMMANDS, MsgKey::AntiSleepUnlocked)
    } else {
        (ANTI_SLEEP_LOCK_COMMANDS, MsgKey::AntiSleepLocked)
    };
    for cmd in cmds {
        executor.exec_quiet(cmd);
    }
    println!("{}", lang.msg(msg_key));
}

fn run_watchdog(
    args: &WatchdogArgs,
    lang: Lang,
    executor: &dyn PrivilegeExecutor,
) -> Result<(), Box<dyn Error>> {
    println!("{}", lang.msg(MsgKey::WatchdogRunning));
    let interval = Duration::from_secs(args.interval.max(1));

    loop {
        let state = HotspotState::query(executor)?;
        if state.is_running {
            // 定期重申防休眠锁定（命令组与 antisleep/post_configure 共享同一事实来源）
            for cmd in ANTI_SLEEP_LOCK_COMMANDS {
                executor.exec_quiet(cmd);
            }
        }
        sleep(interval);
    }
}
