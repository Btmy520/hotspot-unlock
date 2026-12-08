//! # `wifi7core` CLI — Privileged Hotspot Control Terminal
//!
//! Declarative `clap` CLI replacing the legacy manual `getArg` loop, running as a zero-ART
//! native ELF via on-device Shizuku/UID 2000 or host ADB.
//!
//! 中文：`wifi7core` 热点解锁特权控制终端。采用 `clap` 声明式解析器替代旧 Java 版手工 `getArg`
//! 循环；零 ART 开销原生 ELF 执行，支持本机 Shizuku/UID 2000 与 PC 端 ADB 远程驱动。

use std::error::Error;
use std::io::Write;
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
use wifi7core::orchestrator::{ApplyRfProfileUseCase, DEFAULT_BRIDGE_PATH, StopHotspotUseCase};
use wifi7core::status::HotspotState;

#[derive(Parser, Debug)]
#[command(
    name = "wifi7core",
    version,
    about = "hotspot unlock core (OPPO / OnePlus / Qualcomm)"
)]
struct Cli {
    /// 强制界面与日志语言 (zh | en)
    #[arg(long, global = true)]
    lang: Option<String>,

    /// PC ADB 执行，替代本机 Shell
    #[arg(long, global = true)]
    adb: bool,

    /// ADB 设备序列号（多设备选择）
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

    /// Local Root: read actual client PHY samples.
    Clients(StatusArgs),

    /// Read-only framework/driver capabilities; no MLO/HBS activation.
    Capabilities(CapabilitiesArgs),

    /// Read-only Binder reflection API availability probe (Android 12-16+).
    ProbeApi(CapabilitiesArgs),

    /// Read-only Qualcomm 6 GHz hardware, driver, INI, and toolchain probe.
    #[command(name = "probe-6g")]
    Probe6g(StatusArgs),

    /// Transactional in-memory Qualcomm INI driver injector / revert (Root).
    #[command(name = "driver-inject")]
    DriverInject(DriverInjectArgs),

    /// Local Root AP-interface snapshot; not MLO evidence.
    Links(StatusArgs),

    /// Root AP MLO prerequisites/interfaces; no activation.
    MloDiagnostics(CapabilitiesArgs),

    /// Plan/preflight two independent 5 GHz links (local Root); no MLO activation.
    MloExperiment(MloExperimentArgs),

    /// Save/check Root-private config; no restore or MLO activation.
    MloCheckpoint(MloCheckpointArgs),

    /// Saved idle-flag transaction (local Root).
    ConfigTransaction(ConfigTransactionArgs),

    /// 查询指定频段与频宽的规划信道集
    Channels(ChannelsArgs),

    /// Read/set saved idle-shutdown policy; no hotspot restart.
    IdleTimeout(IdleTimeoutArgs),

    /// Standalone 6 GHz unicast DHCP responder.
    DhcpServer(DhcpServerArgs),

    /// Deprecated: use idle-timeout; never changes policy.
    Antisleep(AntiSleepArgs),

    /// Deprecated: no watchdog loop or policy writes.
    Watchdog(WatchdogArgs),
}

#[derive(Args, Debug)]
struct ApplyArgs {
    /// 频段: 2.4g | 5g | 6g
    #[arg(short, long, default_value = "5g")]
    band: String,

    /// 频宽 MHz: 20 | 40 | 80 | 160 | 320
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

    /// Security: open | wpa2 | `wpa2_wpa3` | wpa3
    #[arg(short, long, visible_alias = "security", default_value = "wpa3")]
    sec: String,

    /// 是否开启 Wi-Fi 6 (802.11ax)
    #[arg(
        long,
        num_args = 0..=1,
        default_missing_value = "true",
        default_value = "true",
        action = clap::ArgAction::Set
    )]
    ax: bool,

    /// 是否开启 Wi-Fi 7 (802.11be)
    #[arg(
        long,
        num_args = 0..=1,
        default_missing_value = "true",
        default_value = "true",
        action = clap::ArgAction::Set
    )]
    be: bool,

    /// Passphrase; omit to keep current.
    #[arg(short = 'p', long, visible_alias = "password")]
    pass: Option<String>,

    /// Hidden SSID broadcast (default: true for 6GHz, false for 2.4/5GHz).
    #[arg(long)]
    hidden_ssid: Option<bool>,

    /// Binder bridge path on the selected executor.
    #[arg(long, default_value = DEFAULT_BRIDGE_PATH)]
    bridge_path: String,
}

#[derive(Args, Debug)]
struct StopArgs {
    /// Binder bridge path on the selected executor.
    #[arg(long, default_value = DEFAULT_BRIDGE_PATH)]
    bridge_path: String,
}

#[derive(Args, Debug)]
struct StatusArgs {
    /// Output JSON.
    #[arg(long)]
    json: bool,
}

#[derive(Args, Debug)]
struct DriverInjectArgs {
    /// Also patch STA+AP concurrency bypass keys (`SCC=0`, `SBS=1`).
    #[arg(long)]
    concurrency_bypass: bool,

    /// Revert any in-memory INI overlay and reload stock vendor `.ko`.
    #[arg(long)]
    revert: bool,

    /// Output compact JSON.
    #[arg(long)]
    json: bool,
}

#[derive(Args, Debug)]
struct CapabilitiesArgs {
    /// Output JSON.
    #[arg(long)]
    json: bool,

    /// Binder bridge path on the selected executor.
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
    /// Validate geometry and future startup/recovery requirements.
    Plan(MloExperimentOptions),
    /// Check geometry; read local driver flags/SAP channel membership.
    Preflight(MloExperimentOptions),
}

#[derive(Args, Debug)]
struct MloExperimentOptions {
    /// Explicit 5 GHz primary; no ACS; independent links.
    #[arg(long, value_parser = parse_mlo_integer)]
    link_a_channel: u16,
    /// Exact link width (MHz): 20|40|80|160.
    #[arg(long, value_parser = parse_mlo_integer)]
    link_a_width: u16,
    /// Explicit 5 GHz primary; no ACS; independent links.
    #[arg(long, value_parser = parse_mlo_integer)]
    link_b_channel: u16,
    /// Exact link width (MHz): 20|40|80|160.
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
    /// Save full private snapshot; never overwrite.
    Create(CapabilitiesArgs),
    /// Inspect checkpoint/PING native socket; never start it.
    Status(CapabilitiesArgs),
    /// Compare saved config/checkpoint; no writes.
    Check(CapabilitiesArgs),
    /// Remove this app's valid checkpoint only; no hotspot change.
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
    /// 频段: 2.4g | 5g | 6g
    #[arg(short, long, default_value = "5g")]
    band: String,

    /// 频宽 MHz: 20 | 40 | 80 | 160 | 320
    #[arg(
        short,
        long,
        visible_alias = "bandwidth",
        visible_alias = "bw",
        default_value_t = 160
    )]
    width: u16,

    /// Query current SAP channels instead of the static plan.
    #[arg(long)]
    device: bool,

    /// Output JSON.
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
    /// Read saved and active idle policies independently.
    Status(IdleTimeoutStatusArgs),
    /// Save flag/optional duration; keep other settings.
    Set(IdleTimeoutSetArgs),
}

#[derive(Args, Debug)]
struct IdleTimeoutStatusArgs {
    /// Output JSON.
    #[arg(long)]
    json: bool,
    /// Binder bridge path on the selected executor.
    #[arg(long, default_value = DEFAULT_BRIDGE_PATH)]
    bridge_path: String,
}

#[derive(Args, Debug)]
struct IdleTimeoutSetArgs {
    /// Explicit boolean; keep duration unless --timeout-ms is set.
    #[arg(long, action = clap::ArgAction::Set)]
    enabled: bool,
    /// Omit: keep; -1: system default; else 60000..86400000 ms.
    #[arg(long, allow_hyphen_values = true)]
    timeout_ms: Option<IdleTimeoutDuration>,
    #[command(flatten)]
    status: IdleTimeoutStatusArgs,
}

#[derive(Args, Debug)]
struct AntiSleepArgs {
    /// Legacy: deprecation error only; no restore.
    #[arg(long)]
    restore: bool,
}

#[derive(Args, Debug)]
struct DhcpServerArgs {
    /// Interface name (default: swlan0)
    #[arg(long, default_value = "swlan0")]
    iface: String,
}

#[derive(Args, Debug)]
struct WatchdogArgs {
    /// Legacy: deprecation error only; no loop.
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
            | Commands::DriverInject(_)
    );
    let result = match cli.command {
        Commands::Apply(args) => run_apply(&args, lang, &*executor),
        Commands::Stop(args) => run_stop(&args, lang, &*executor),
        Commands::Status(args) => run_status(&args, lang, &*executor),
        Commands::Clients(_) => serde_json::to_string(&wifi7core::orchestrator::query_clients(&*executor))
            .map(|json| println!("{json}"))
            .map_err(Into::into),
        Commands::Capabilities(args) => run_capabilities(&args, &*executor),
        Commands::ProbeApi(args) => {
            wifi7core::orchestrator::probe_bridge_api(&args.bridge_path, &*executor)
                .map(|probe| emit_json(&probe.to_json(), args.json))
                .map_err(Into::into)
        }
        Commands::Probe6g(args) => {
            let report = wifi7core::orchestrator::probe_6g_support(&*executor);
            emit_json(&report.to_json(), args.json);
            Ok(())
        }
        Commands::DriverInject(args) => {
            let report = if args.revert {
                wifi7core::orchestrator::revert_qcom_driver(&*executor)
            } else {
                wifi7core::orchestrator::inject_qcom_driver(args.concurrency_bypass, true, &*executor)
            };
            emit_json(&report.to_json(), args.json);
            if report.ok {
                Ok(())
            } else {
                Err(report.reason.into())
            }
        }
        Commands::Links(args) => run_links(&args, &*executor),
        Commands::MloDiagnostics(args) => run_mlo_diagnostics(&args, &*executor),
        Commands::MloExperiment(args) => run_mlo_experiment(&args, &*executor, !cli.adb),
        Commands::MloCheckpoint(args) => run_mlo_checkpoint(&args, &*executor, !cli.adb),
        Commands::ConfigTransaction(args) => run_config_transaction(args, &*executor, !cli.adb),
        Commands::Channels(args) => run_channels(&args, &*executor),
        Commands::DhcpServer(args) => {
            wifi7core::orchestrator::standalone_6g::run_dhcp_server(&args.iface)
                .map_err(|e| -> Box<dyn std::error::Error> { format!("DHCP server error: {e}").into() })
        }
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
            "unsupported security: '{}' (open, wpa2, wpa2_wpa3, wpa3)",
            args.sec
        )
    })?;

    let channel = if args.channel == 0 {
        None
    } else {
        Some(args.channel)
    };

    let hidden = args.hidden_ssid.unwrap_or(false);
    let profile = RadioProfile {
        band,
        bandwidth,
        channel,
        security,
        wifi6: args.ax,
        wifi7: args.be,
        hidden_ssid: hidden,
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
    let _ = std::io::stdout().flush();

    let summary =
        if profile.band == Band::B6G && wifi7core::orchestrator::standalone_6g::is_supported(executor) {
            let normalized = profile.normalized();
            normalized.validate().map_err(|errors| format!("{errors:?}"))?;
            wifi7core::orchestrator::standalone_6g::start_standalone_6g(
                &normalized,
                args.pass.clone(),
                normalized.hidden_ssid,
                executor,
            )?
        } else {
            let use_case = ApplyRfProfileUseCase::new(&args.bridge_path);
            use_case.execute(&profile, args.pass.clone(), executor)?
        };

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
    if wifi7core::orchestrator::standalone_6g::is_active(executor) {
        let _ = wifi7core::orchestrator::standalone_6g::stop_standalone_6g(executor);
    }
    let use_case = StopHotspotUseCase::new(&args.bridge_path);
    use_case.execute(executor)?;
    println!("{}", lang.msg(MsgKey::StoppedSuccess));
    Ok(())
}

fn run_status(args: &StatusArgs, lang: Lang, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let state = if let Some(standalone) =
        wifi7core::orchestrator::standalone_6g::query_standalone_6g_status(executor)
    {
        standalone
    } else {
        HotspotState::query(executor)?
    };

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

    let hidden_suffix = if state.is_hidden { " (Hidden)" } else { "" };
    let band_str = state.band.map_or("--", Band::key);
    let bw_str = state
        .bandwidth_mhz
        .map_or_else(|| "--".to_string(), |w| format!("{w} MHz"));
    let sec_str = state.security.map_or("--", Security::key);
    println!(
        "=== Hotspot Status ===\n\
         State:         {status_str}\n\
         SSID:          {}{hidden_suffix}\n\
         Band:          {band_str}\n\
         Bandwidth:     {bw_str}\n\
         Channel:       {}\n\
         Frequency:     {} MHz\n\
         Security:      {sec_str}\n\
         Wi-Fi 7:       {}\n\
         PHY estimate:  {} Mbps (2x2, not measured)\n\
         AP instances:  {}\n\
         AP standard:   {:?} (Framework report)\n\
         Wi-Fi 7 requested: {}",
        state.ssid,
        state.channel,
        state.frequency,
        state.wifi7,
        state.phy_rate_mbps,
        state.ap_instance_count,
        state.reported_standard,
        state.wifi7_requested,
    );

    Ok(())
}

fn emit_json(compact: &str, compact_only: bool) {
    if compact_only {
        println!("{compact}");
        return;
    }
    let mut out = String::with_capacity(compact.len() + 64);
    let mut indent = 0usize;
    let mut in_string = false;
    let mut escaped = false;
    let bytes = compact.as_bytes();
    for (i, ch) in compact.char_indices() {
        if in_string {
            out.push(ch);
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == '"' {
                in_string = false;
            }
            continue;
        }
        match ch {
            '"' => {
                in_string = true;
                out.push('"');
            }
            '{' | '[' => {
                out.push(ch);
                let next = bytes.get(i + 1).copied();
                if !matches!((ch, next), ('{', Some(b'}')) | ('[', Some(b']'))) {
                    indent += 2;
                    out.push('\n');
                    for _ in 0..indent {
                        out.push(' ');
                    }
                }
            }
            '}' | ']' => {
                let prev = i.checked_sub(1).and_then(|idx| bytes.get(idx).copied());
                if !matches!((prev, ch), (Some(b'{'), '}') | (Some(b'['), ']')) {
                    indent = indent.saturating_sub(2);
                    out.push('\n');
                    for _ in 0..indent {
                        out.push(' ');
                    }
                }
                out.push(ch);
            }
            ',' => {
                out.push(',');
                out.push('\n');
                for _ in 0..indent {
                    out.push(' ');
                }
            }
            ':' => out.push_str(": "),
            _ => out.push(ch),
        }
    }
    println!("{out}");
}

fn run_capabilities(args: &CapabilitiesArgs, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let report = wifi7core::orchestrator::query_capabilities(&args.bridge_path, executor);
    emit_json(&serde_json::to_string(&report)?, args.json);
    Ok(())
}

fn run_mlo_diagnostics(
    args: &CapabilitiesArgs,
    executor: &dyn PrivilegeExecutor,
) -> Result<(), Box<dyn Error>> {
    let report = wifi7core::orchestrator::query_mlo_diagnostics(&args.bridge_path, executor);
    emit_json(&serde_json::to_string(&report)?, args.json);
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
    emit_json(&serde_json::to_string(&report)?, options.output.json);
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
    emit_json(&serde_json::to_string(&report)?, options.json);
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
    emit_json(&serde_json::to_string(&report)?, args.output.json);
    if report.status.is_success() {
        Ok(())
    } else {
        Err("Transaction failed; inspect status before retrying.".into())
    }
}

fn run_links(args: &StatusArgs, executor: &dyn PrivilegeExecutor) -> Result<(), Box<dyn Error>> {
    let report = wifi7core::orchestrator::query_links(executor);
    emit_json(&serde_json::to_string(&report)?, args.json);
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
        wifi6: true,
        wifi7: true,
        hidden_ssid: false,
    };

    profile.validate().map_err(|errors| format!("{errors:?}"))?;
    let channels = if args.device {
        let queried = wifi7core::orchestrator::query_channels(
            &profile,
            wifi7core::orchestrator::DEFAULT_BRIDGE_PATH,
            executor,
        );
        match queried {
            Ok(list) if !list.is_empty() => list,
            _ if band == Band::B6G => ChannelPlanner::plan(&profile).to_vec(),
            Ok(empty) => empty,
            Err(err) => return Err(err.into()),
        }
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
    emit_json(&serde_json::to_string(&report)?, options.json);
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
mod security_cli_tests {
    use super::*;

    #[test]
    fn secured_modes_and_transition_alias_reach_the_domain_parser() {
        for (key, expected) in [
            ("wpa2", Security::Wpa2Psk),
            ("wpa2_wpa3", Security::Wpa2Wpa3Transition),
            ("wpa3_transition", Security::Wpa2Wpa3Transition),
            ("wpa3", Security::Wpa3Sae),
        ] {
            let cli = Cli::try_parse_from(["wifi7core", "apply", "--sec", key]).expect("security flag");
            let Commands::Apply(options) = cli.command else {
                panic!("apply expected")
            };
            assert_eq!(Security::from_key(&options.sec), Some(expected));
        }
    }

    #[test]
    fn ax_be_and_hidden_ssid_flags_parse_explicit_booleans() {
        let wifi5 = Cli::try_parse_from([
            "wifi7core",
            "apply",
            "--band",
            "5g",
            "--width",
            "80",
            "--ax",
            "false",
            "--be",
            "false",
            "--hidden-ssid",
            "true",
        ])
        .expect("wifi5 apply flags");
        let Commands::Apply(options) = wifi5.command else {
            panic!("apply expected")
        };
        assert!(!options.ax);
        assert!(!options.be);
        assert_eq!(options.hidden_ssid, Some(true));

        let legacy = Cli::try_parse_from(["wifi7core", "apply", "--band", "5g", "--be", "false"])
            .expect("legacy flags without --ax");
        let Commands::Apply(legacy_opts) = legacy.command else {
            panic!("apply expected")
        };
        assert!(legacy_opts.ax);
        assert!(!legacy_opts.be);
        assert_eq!(legacy_opts.hidden_ssid, None);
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

    #[test]
    fn probe_6g_parses_read_only_flags() {
        let cli = Cli::try_parse_from(["wifi7core", "probe-6g", "--json"]).expect("probe-6g --json");
        let Commands::Probe6g(args) = cli.command else {
            panic!("probe-6g expected");
        };
        assert!(args.json);

        let pretty = Cli::try_parse_from(["wifi7core", "probe-6g"]).expect("probe-6g default");
        let Commands::Probe6g(pretty_args) = pretty.command else {
            panic!("probe-6g expected");
        };
        assert!(!pretty_args.json);

        let inject = Cli::try_parse_from(["wifi7core", "driver-inject", "--concurrency-bypass", "--json"])
            .expect("driver-inject --concurrency-bypass --json");
        let Commands::DriverInject(inj_args) = inject.command else {
            panic!("driver-inject expected");
        };
        assert!(inj_args.concurrency_bypass && !inj_args.revert && inj_args.json);

        let revert =
            Cli::try_parse_from(["wifi7core", "driver-inject", "--revert"]).expect("driver-inject --revert");
        let Commands::DriverInject(rev_args) = revert.command else {
            panic!("driver-inject expected");
        };
        assert!(rev_args.revert && !rev_args.concurrency_bypass && !rev_args.json);
    }
}
