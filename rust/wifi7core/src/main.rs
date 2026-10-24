//! # `wifi7core` CLI — hotspot unlock 特权控制终端
//!
//! 采用 `clap` 声明式解析器替代旧 Java 版手工 `getArg` 循环；
//! 零 ART 开销原生 ELF 执行，支持本机 Shizuku/UID 2000 执行与 PC 端 ADB 远程驱动。

use std::error::Error;
use std::process::ExitCode;
use std::str::FromStr;

use clap::{Args, Parser, Subcommand};
use wifi7core::domain::config_transaction::{
    AutoShutdown, TransactionId, TransactionOperation, TransactionRequest,
};
use wifi7core::domain::idle_timeout::{IdleTimeoutDuration, IdleTimeoutRequest};
use wifi7core::domain::mlo_checkpoint::CheckpointOperation;
use wifi7core::domain::mlo_experiment::{MloExperimentOperation, MloExperimentRequest, MloLinkRequest};
use wifi7core::domain::{Band, Bandwidth, ChannelPlanner, RadioProfile, Security};
use wifi7core::exec::{AdbExecutor, PrivilegeExecutor, ShellExecutor};
use wifi7core::i18n::{Lang, MsgKey};
use wifi7core::orchestrator::{ApplyRfProfileUseCase, StopHotspotUseCase, DEFAULT_BRIDGE_PATH};
use wifi7core::status::HotspotState;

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

    /// Read Root AP MLO prerequisites and AP interfaces without activating a mode.
    MloDiagnostics(CapabilitiesArgs),

    /// Plan two independent 5 GHz links and read prerequisites locally as Root; never activates MLO.
    MloExperiment(MloExperimentArgs),

    /// Save/check a Root-private configuration checkpoint; never restores or activates MLO.
    MloCheckpoint(MloCheckpointArgs),

    /// Saved idle-flag transaction (local Root).
    ConfigTransaction(ConfigTransactionArgs),

    /// 查询指定频段与频宽的规划信道集
    Channels(ChannelsArgs),

    /// Read/change only saved idle-shutdown policy; does not restart the hotspot.
    IdleTimeout(IdleTimeoutArgs),

    /// Deprecated: use idle-timeout; never changes policy.
    Antisleep(AntiSleepArgs),

    /// Deprecated: no watchdog loop or policy writes are performed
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
struct MloExperimentArgs {
    #[command(subcommand)]
    command: MloExperimentCommand,
}

#[derive(Subcommand, Debug)]
enum MloExperimentCommand {
    /// Validate requested geometry and describe future startup/recovery requirements.
    Plan(MloExperimentOptions),
    /// Validate geometry, then read local driver flags and SAP channel membership.
    Preflight(MloExperimentOptions),
}

#[derive(Args, Debug)]
struct MloExperimentOptions {
    /// Explicit 5 GHz primary for the first link; ACS is not supported.
    #[arg(long, value_parser = parse_mlo_integer)]
    link_a_channel: u16,
    /// Exact first-link width in MHz: 20, 40, 80 or 160.
    #[arg(long, value_parser = parse_mlo_integer)]
    link_a_width: u16,
    /// Explicit 5 GHz primary for the second independent link.
    #[arg(long, value_parser = parse_mlo_integer)]
    link_b_channel: u16,
    /// Exact second-link width in MHz: 20, 40, 80 or 160.
    #[arg(long, value_parser = parse_mlo_integer)]
    link_b_width: u16,
    #[command(flatten)]
    output: CapabilitiesArgs,
}

fn parse_mlo_integer(text: &str) -> Result<u16, &'static str> {
    if text.is_empty() || !text.bytes().all(|byte| byte.is_ascii_digit()) {
        return Err("expected an unsigned decimal integer");
    }
    text.parse().map_err(|_| "integer exceeds 65535")
}

#[derive(Args, Debug)]
struct MloCheckpointArgs {
    #[command(subcommand)]
    command: MloCheckpointCommand,
}

#[derive(Subcommand, Debug)]
enum MloCheckpointCommand {
    /// Save a complete private snapshot without overwriting an existing checkpoint.
    Create(CapabilitiesArgs),
    /// Inspect the checkpoint and PING the native control socket without starting it.
    Status(CapabilitiesArgs),
    /// Compare current saved configuration with the checkpoint; no configuration writes.
    Check(CapabilitiesArgs),
    /// Remove only a valid checkpoint owned by this app; no hotspot changes.
    Discard(CapabilitiesArgs),
}

#[derive(Args, Debug)]
struct ConfigTransactionArgs {
    /// prepare/status/apply/restore/discard
    operation: TransactionOperation,
    /// prepare: keep (default), enabled, disabled
    #[arg(long)]
    auto_shutdown: Option<AutoShutdown>,
    /// apply/restore/discard: canonical lowercase UUID
    #[arg(long)]
    transaction_id: Option<TransactionId>,
    #[command(flatten)]
    output: CapabilitiesArgs,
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
struct IdleTimeoutArgs {
    #[command(subcommand)]
    command: IdleTimeoutCommand,
}

#[derive(Subcommand, Debug)]
enum IdleTimeoutCommand {
    /// Read saved configuration and independently observe the active policy.
    Status(IdleTimeoutStatusArgs),
    /// Save the flag and an optional explicit duration, preserving other settings.
    Set(IdleTimeoutSetArgs),
}

#[derive(Args, Debug)]
struct IdleTimeoutStatusArgs {
    /// Emit the complete versioned report as JSON.
    #[arg(long)]
    json: bool,
    /// Existing Binder bridge path on the selected executor.
    #[arg(long, default_value = DEFAULT_BRIDGE_PATH)]
    bridge_path: String,
}

#[derive(Args, Debug)]
struct IdleTimeoutSetArgs {
    /// Explicit boolean; duration is preserved unless --timeout-ms is supplied.
    #[arg(long, action = clap::ArgAction::Set)]
    enabled: bool,
    /// Omit to preserve; -1 requests system default; otherwise 60000..86400000 ms.
    #[arg(long, allow_hyphen_values = true)]
    timeout_ms: Option<IdleTimeoutDuration>,
    #[command(flatten)]
    status: IdleTimeoutStatusArgs,
}

#[derive(Args, Debug)]
struct AntiSleepArgs {
    /// Legacy option accepted only to print a deprecation error; no restore occurs.
    #[arg(long)]
    restore: bool,
}

#[derive(Args, Debug)]
struct WatchdogArgs {
    /// Legacy option accepted only to print a deprecation error; no loop starts.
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

    // ShellSession merges stdout/stderr: typed failures must remain one JSON object.
    let structured_result = matches!(
        &cli.command,
        Commands::IdleTimeout(_)
            | Commands::MloExperiment(_)
            | Commands::MloCheckpoint(_)
            | Commands::ConfigTransaction(_)
    );
    let result = match cli.command {
        Commands::Apply(args) => run_apply(&args, lang, &*executor),
        Commands::Stop(args) => run_stop(&args, lang, &*executor),
        Commands::Status(args) => run_status(&args, lang, &*executor),
        Commands::Clients(_) => serde_json::to_string(&wifi7core::orchestrator::query_clients(&*executor))
            .map(|json| println!("{json}"))
            .map_err(Into::into),
        Commands::Capabilities(args) => run_capabilities(&args, &*executor),
        Commands::Links(args) => run_links(&args, &*executor),
        Commands::MloDiagnostics(args) => run_mlo_diagnostics(&args, &*executor),
        Commands::MloExperiment(args) => run_mlo_experiment(&args, &*executor, !cli.adb),
        Commands::MloCheckpoint(args) => run_mlo_checkpoint(&args, &*executor, !cli.adb),
        Commands::ConfigTransaction(args) => run_config_transaction(args, &*executor, !cli.adb),
        Commands::Channels(args) => run_channels(&args, &*executor),
        Commands::IdleTimeout(args) => run_idle_timeout(&args, &*executor),
        Commands::Antisleep(_) | Commands::Watchdog(_) => Err(
            "Deprecated: use idle-timeout status/set; no policy was changed. / 此命令已弃用，请使用 idle-timeout status/set；未修改策略。".into(),
        ),
    };

    match result {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            if !structured_result {
                eprintln!("{}{}", lang.msg(MsgKey::OperationFailed), e);
            }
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

fn run_mlo_diagnostics(
    args: &CapabilitiesArgs,
    executor: &dyn PrivilegeExecutor,
) -> Result<(), Box<dyn Error>> {
    let report = wifi7core::orchestrator::query_mlo_diagnostics(&args.bridge_path, executor);
    let json = if args.json {
        serde_json::to_string(&report)?
    } else {
        serde_json::to_string_pretty(&report)?
    };
    println!("{json}");
    Ok(())
}

fn run_mlo_experiment(
    args: &MloExperimentArgs,
    executor: &dyn PrivilegeExecutor,
    local_execution: bool,
) -> Result<(), Box<dyn Error>> {
    let (operation, options) = match &args.command {
        MloExperimentCommand::Plan(options) => (MloExperimentOperation::Plan, options),
        MloExperimentCommand::Preflight(options) => (MloExperimentOperation::Preflight, options),
    };
    let request = MloExperimentRequest {
        link_a: MloLinkRequest {
            primary_channel: options.link_a_channel,
            width_mhz: options.link_a_width,
        },
        link_b: MloLinkRequest {
            primary_channel: options.link_b_channel,
            width_mhz: options.link_b_width,
        },
    };
    let report = wifi7core::orchestrator::execute_mlo_experiment(
        operation,
        request,
        &options.output.bridge_path,
        executor,
        local_execution,
    );
    if options.output.json {
        println!("{}", serde_json::to_string(&report)?);
    } else {
        println!("{}", serde_json::to_string_pretty(&report)?);
    }
    match report.error {
        Some(error) => Err(error.into()),
        None => Ok(()),
    }
}

fn run_mlo_checkpoint(
    args: &MloCheckpointArgs,
    executor: &dyn PrivilegeExecutor,
    local_execution: bool,
) -> Result<(), Box<dyn Error>> {
    let (operation, options) = match &args.command {
        MloCheckpointCommand::Create(options) => (CheckpointOperation::Create, options),
        MloCheckpointCommand::Status(options) => (CheckpointOperation::Status, options),
        MloCheckpointCommand::Check(options) => (CheckpointOperation::Check, options),
        MloCheckpointCommand::Discard(options) => (CheckpointOperation::Discard, options),
    };
    let report = wifi7core::orchestrator::execute_mlo_checkpoint(
        operation,
        &options.bridge_path,
        executor,
        local_execution,
    );
    if options.json {
        println!("{}", serde_json::to_string(&report)?);
    } else {
        println!("{}", serde_json::to_string_pretty(&report)?);
    }
    if report.response.status.is_success() {
        Ok(())
    } else {
        Err("Checkpoint operation failed; inspect the structured result.".into())
    }
}

fn run_config_transaction(
    args: ConfigTransactionArgs,
    executor: &dyn PrivilegeExecutor,
    local_execution: bool,
) -> Result<(), Box<dyn Error>> {
    let request = TransactionRequest {
        operation: args.operation,
        auto_shutdown: if args.operation == TransactionOperation::Prepare {
            Some(args.auto_shutdown.unwrap_or(AutoShutdown::Keep))
        } else {
            args.auto_shutdown
        },
        transaction_id: args.transaction_id,
    };
    let report = wifi7core::orchestrator::execute_config_transaction(
        &request,
        &args.output.bridge_path,
        executor,
        local_execution,
    );
    if args.output.json {
        println!("{}", serde_json::to_string(&report)?);
    } else {
        println!("{}", serde_json::to_string_pretty(&report)?);
    }
    if report.status.is_success() {
        Ok(())
    } else {
        Err("Transaction failed; inspect status before retrying.".into())
    }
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

fn run_idle_timeout(args: &IdleTimeoutArgs, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let (requested, options) = match &args.command {
        IdleTimeoutCommand::Status(options) => (IdleTimeoutRequest::Status, options),
        IdleTimeoutCommand::Set(options) => (
            IdleTimeoutRequest::Set {
                enabled: options.enabled,
                timeout: options.timeout_ms,
            },
            &options.status,
        ),
    };
    let report = wifi7core::orchestrator::execute_idle_timeout(requested, &options.bridge_path, executor);
    // Both modes retain a stable structured result; errors never leak raw bridge output.
    if options.json {
        println!("{}", serde_json::to_string(&report)?);
    } else {
        println!("{}", serde_json::to_string_pretty(&report)?);
    }
    if report.response.is_success() {
        Ok(())
    } else {
        Err("Idle policy was not verified; inspect the structured result. / 自动关闭策略未核对通过，请查看结构化结果。".into())
    }
}

#[cfg(test)]
mod mlo_experiment_cli_tests {
    use super::*;

    fn arguments(operation: &str) -> Vec<&str> {
        vec![
            "wifi7core",
            "mlo-experiment",
            operation,
            "--link-a-channel",
            "36",
            "--link-a-width",
            "160",
            "--link-b-channel",
            "149",
            "--link-b-width",
            "80",
            "--json",
        ]
    }

    #[test]
    fn two_explicit_links_and_read_only_operation_are_required() {
        for operation in ["plan", "preflight"] {
            let args = arguments(operation);
            let cli = Cli::try_parse_from(&args).expect("complete read-only request");
            let Commands::MloExperiment(MloExperimentArgs { command }) = cli.command else {
                panic!("experiment expected")
            };
            let (actual_operation, options) = match command {
                MloExperimentCommand::Plan(options) => ("plan", options),
                MloExperimentCommand::Preflight(options) => ("preflight", options),
            };
            assert_eq!(actual_operation, operation);
            assert_eq!((options.link_a_channel, options.link_a_width), (36, 160));
            assert_eq!((options.link_b_channel, options.link_b_width), (149, 80));
            assert!(options.output.json);
            for index in [3, 5, 7, 9] {
                let mut incomplete = args.clone();
                incomplete.drain(index..index + 2);
                assert!(Cli::try_parse_from(incomplete).is_err());
            }
        }
        for operation in ["apply", "start", "enable", "rollback", "add-link"] {
            assert!(Cli::try_parse_from(arguments(operation)).is_err());
        }
    }

    #[test]
    fn decimal_input_has_no_shell_payload_and_geometry_errors_remain_typed() {
        for invalid in [
            "-1", "+36", "36.0", "3e1", "0x24", " 36", "36 ", "$(id)", "36;id", "65536", "",
        ] {
            let mut args = arguments("preflight");
            args[4] = invalid;
            assert!(Cli::try_parse_from(args).is_err(), "{invalid}");
        }
        // Exact geometry validation belongs to the domain so JSON callers receive
        // invalid_width/invalid_channel instead of silently rounded parameters.
        let mut args = arguments("preflight");
        args[6] = "100";
        assert!(Cli::try_parse_from(args).is_ok());
        let mut duplicate = arguments("plan");
        duplicate.extend(["--link-a-channel", "40"]);
        assert!(Cli::try_parse_from(duplicate).is_err());
        let mut write_option = arguments("plan");
        write_option.push("--apply");
        assert!(Cli::try_parse_from(write_option).is_err());
    }

    #[test]
    fn global_adb_is_parsed_for_structured_local_execution_rejection() {
        let mut args = arguments("preflight");
        args.push("--adb");
        assert!(Cli::try_parse_from(args).expect("wrapper rejects with JSON").adb);
    }
}

#[cfg(test)]
mod idle_cli_tests {
    use super::*;

    #[test]
    fn idle_set_requires_an_explicit_boolean_and_status_is_a_separate_operation() {
        for invalid in [
            vec!["wifi7core", "idle-timeout", "set"],
            vec!["wifi7core", "idle-timeout", "set", "--enabled"],
            vec!["wifi7core", "idle-timeout", "set", "--enabled", "0"],
            vec!["wifi7core", "idle-timeout", "set", "--enabled", "yes"],
            vec!["wifi7core", "idle-timeout", "status", "--enabled", "true"],
        ] {
            assert!(Cli::try_parse_from(invalid).is_err());
        }
        for enabled in ["true", "false"] {
            let cli =
                Cli::try_parse_from(["wifi7core", "idle-timeout", "set", "--enabled", enabled, "--json"])
                    .expect("explicit bool");
            let Commands::IdleTimeout(IdleTimeoutArgs {
                command: IdleTimeoutCommand::Set(options),
            }) = cli.command
            else {
                panic!("wrong operation")
            };
            assert_eq!(options.enabled, enabled == "true");
            assert!(options.status.json);
        }
    }

    #[test]
    fn idle_duration_is_optional_but_explicit_values_are_strict_and_bounded() {
        for text in ["-1", "60000", "600000", "1800000", "3600000", "86400000"] {
            let cli = Cli::try_parse_from([
                "wifi7core",
                "idle-timeout",
                "set",
                "--enabled",
                "true",
                "--timeout-ms",
                text,
            ])
            .expect("valid duration");
            let Commands::IdleTimeout(IdleTimeoutArgs {
                command: IdleTimeoutCommand::Set(options),
            }) = cli.command
            else {
                panic!("set expected")
            };
            assert_eq!(
                options.timeout_ms.expect("explicit timeout").millis(),
                text.parse::<i64>().expect("integer")
            );
        }
        for text in [
            "0",
            "59999",
            "86400001",
            "-2",
            "null",
            "true",
            "1.5",
            "6e4",
            "+60000",
            " 60000",
            "9223372036854775808",
        ] {
            assert!(
                Cli::try_parse_from([
                    "wifi7core",
                    "idle-timeout",
                    "set",
                    "--enabled",
                    "true",
                    "--timeout-ms",
                    text
                ])
                .is_err(),
                "{text}"
            );
        }
        assert!(
            Cli::try_parse_from(["wifi7core", "idle-timeout", "status", "--timeout-ms", "60000"]).is_err()
        );
        let cli = Cli::try_parse_from(["wifi7core", "idle-timeout", "set", "--enabled", "false"])
            .expect("legacy flag-only");
        let Commands::IdleTimeout(IdleTimeoutArgs {
            command: IdleTimeoutCommand::Set(options),
        }) = cli.command
        else {
            panic!("set expected")
        };
        assert_eq!(options.timeout_ms, None);
    }
}

#[cfg(test)]
mod checkpoint_cli_tests {
    use super::*;

    #[test]
    fn only_four_storage_operations_are_available() {
        for operation in ["create", "status", "check", "discard"] {
            assert!(Cli::try_parse_from(["wifi7core", "mlo-checkpoint", operation, "--json"]).is_ok());
        }
        for operation in ["restore", "apply", "start", "remove-link", "overwrite"] {
            assert!(Cli::try_parse_from(["wifi7core", "mlo-checkpoint", operation]).is_err());
        }
        assert!(Cli::try_parse_from(["wifi7core", "mlo-checkpoint"]).is_err());
        assert!(
            Cli::try_parse_from(["wifi7core", "mlo-checkpoint", "create", "--path", "/tmp/custom"]).is_err()
        );
    }
}
