//! Observed AP interfaces from a single `iw dev` snapshot, not MLO link evidence.
//! 中文：来自单次 `iw dev` 快照的 AP 接口观测模型（不作为 MLO 链路证据）。

use serde::Serialize;

use super::Band;
use super::capabilities::CheckStatus;

/// Result of the current AP-interface observation.
/// 中文：当前 AP 接口快照观测结果状态。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum LinksState {
    /// At least one AP-role interface was observed, with any available radio fields.
    /// 中文：至少观测到一个 AP 角色接口（附带可用射频字段）。
    Observed,
    /// This snapshot contains no AP-role interface; not proof that tethering is off.
    /// 中文：本次快照中未发现 AP 角色接口（不证明共享已关闭）。
    NoAp,
    /// Identity, command execution or response parsing did not provide usable evidence.
    /// 中文：身份校验、命令执行或响应解析未能提供可用证据。
    Unknown,
    /// The executor is not verified UID 0 and the driver query was skipped.
    /// 中文：执行器非已验证 UID 0，已跳过驱动查询。
    RootRequired,
}

/// Runtime MLO/HBS state cannot be inferred from AP interface counts or frequencies.
/// 中文：运行时 MLO/HBS 状态（无法仅凭 AP 接口数量或频率推断）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MultiLinkRuntime {
    /// No associated MLD/link or simultaneous-transmission evidence was collected.
    /// 中文：未采集到关联的 MLD/链路或并发发射直接证据。
    Unknown,
}

/// An observed channel width. Noncontiguous 80+80 stays distinct from 160 MHz.
/// 中文：实测信道频宽；非连续 80+80 MHz 与连续 160 MHz 保持区分。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum ObservedWidth {
    /// One 20 MHz channel, including non-HT reports.
    /// 中文：单个 20 MHz 信道（含 non-HT 报告）。
    #[serde(rename = "20")]
    W20,
    /// One contiguous 40 MHz channel.
    /// 中文：单个连续 40 MHz 信道。
    #[serde(rename = "40")]
    W40,
    /// One contiguous 80 MHz channel.
    /// 中文：单个连续 80 MHz 信道。
    #[serde(rename = "80")]
    W80,
    /// Two noncontiguous 80 MHz segments; does not indicate MLO.
    /// 中文：两段非连续 80 MHz 分段（不代表 MLO）。
    #[serde(rename = "80+80")]
    W80P80,
    /// One contiguous 160 MHz channel.
    /// 中文：单个连续 160 MHz 信道。
    #[serde(rename = "160")]
    W160,
    /// One contiguous 320 MHz channel.
    /// 中文：单个连续 320 MHz 信道。
    #[serde(rename = "320")]
    W320,
}

/// Whitelisted AP-interface fields, without MAC addresses, SSIDs or raw logs.
/// 中文：白名单化的 AP 接口观测字段（不含 MAC、SSID 或原始日志）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ObservedApInterface {
    /// Validated kernel interface name, at most 15 ASCII bytes.
    /// 中文：经校验的内核接口名称（最多 15 个 ASCII 字节）。
    pub name: String,
    /// Observed primary frequency in MHz, or null when no channel line was reported.
    /// 中文：实测主频率 (MHz)；未上报信道行时为 null。
    pub frequency_mhz: Option<u32>,
    /// Band derived from the observed frequency, never from the requested profile.
    /// 中文：由实测频率推导的频段（绝不取自请求配置）。
    pub band: Option<Band>,
    /// Observed primary channel, validated against its frequency.
    /// 中文：经频率一致性校验的实测主信道号。
    pub channel: Option<u8>,
    /// Observed channel width; 80+80 is not flattened into 160.
    /// 中文：实测信道频宽（80+80 不会被拍平为 160）。
    pub width: Option<ObservedWidth>,
    /// First center frequency reported by the driver, in MHz.
    /// 中文：驱动上报的第一中心频率 (MHz)。
    pub center1_mhz: Option<u32>,
    /// Second center frequency for an 80+80 report, in MHz; zero is normalized to null.
    /// 中文：80+80 报告的第二中心频率 (MHz)，0 值归一化为 null。
    pub center2_mhz: Option<u32>,
}

/// Source for a sanitized runtime observation check.
/// 中文：脱敏运行时观测检查的数据源。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum LinksSource {
    /// Bounded executor identity query.
    /// 中文：受限的执行器身份查询。
    Identity,
    /// One bounded `iw dev` query.
    /// 中文：单次受限的 `iw dev` 查询。
    IwDev,
}

/// Sanitized diagnostic check; no command output is included.
/// 中文：脱敏后的链路观测检查记录（不含原始命令输出）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct LinksCheck {
    /// Query source.
    /// 中文：查询数据源。
    pub source: LinksSource,
    /// Query/parse result.
    /// 中文：查询与解析结果状态。
    pub status: CheckStatus,
}

/// Versioned snapshot of AP-role interfaces, separate from capability diagnostics.
/// 中文：版本化的 AP 角色接口快照报告，与能力诊断报告独立。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct LinksReport {
    /// Wire schema version, currently 1.
    /// 中文：协议版本号，当前为 1。
    pub schema_version: u8,
    /// Verified UID or null when identity was unavailable.
    /// 中文：已核验的执行器 UID；无法确认时为 null。
    pub executor_uid: Option<u32>,
    /// Overall observation state.
    /// 中文：整体观测状态。
    pub state: LinksState,
    /// AP-role interface count, not MLO links. Null when the observation failed.
    /// 中文：AP 角色接口计数（非 MLO 链路数）；观测失败时为 null。
    pub ap_interface_count: Option<usize>,
    /// Independent interface observations from this one snapshot.
    /// 中文：本次快照中各独立接口的观测记录。
    pub interfaces: Vec<ObservedApInterface>,
    /// AP MLO requires evidence beyond this snapshot and remains unknown.
    /// 中文：AP MLO 需要超出本快照的直接证据，因此保持未知。
    pub ap_mlo_runtime: MultiLinkRuntime,
    /// HBS requires evidence beyond this snapshot and remains unknown.
    /// 中文：HBS 需要超出本快照的直接证据，因此保持未知。
    pub hbs_runtime: MultiLinkRuntime,
    /// Identity and driver-query diagnostics.
    /// 中文：身份与驱动查询诊断明细。
    pub checks: Vec<LinksCheck>,
}

impl Default for LinksReport {
    fn default() -> Self {
        Self {
            schema_version: 1,
            executor_uid: None,
            state: LinksState::Unknown,
            ap_interface_count: None,
            interfaces: Vec::new(),
            ap_mlo_runtime: MultiLinkRuntime::Unknown,
            hbs_runtime: MultiLinkRuntime::Unknown,
            checks: Vec::new(),
        }
    }
}

const MAX_INTERFACES: usize = 32;
const MAX_LINE_BYTES: usize = 1024;
const MAX_PHY_COUNT: usize = 16;

struct InterfaceBlock<'a> {
    name: Option<&'a str>,
    indent: usize,
    role: Option<(&'a str, usize)>,
    channels: Vec<(&'a str, usize)>,
}

/// Parse only AP-role interfaces from bounded `iw dev` text.
///
/// No radio values are borrowed from a neighboring interface or nested link.
/// Invalid/truncated records fail the snapshot instead of returning a partial count.
pub(crate) fn parse_ap_interfaces(text: &str) -> Result<Vec<ObservedApInterface>, CheckStatus> {
    let mut phys = Vec::new();
    let mut names = Vec::new();
    let mut interfaces = Vec::new();
    let mut block = None;
    let mut block_count = 0;
    let mut phy_block_count = 0;
    for line in text.lines().filter(|line| !line.trim().is_empty()) {
        if line.len() > MAX_LINE_BYTES {
            return Err(CheckStatus::InvalidResponse);
        }
        let trimmed = line.trim();
        let indent = line.len() - line.trim_start().len();
        if let Some(phy) = trimmed.strip_prefix("phy#") {
            finish_block(&mut block, &mut interfaces)?;
            let phy = strict_number::<u16>(phy)?;
            if indent != 0
                || phys.len() == MAX_PHY_COUNT
                || phys.contains(&phy)
                || (!phys.is_empty() && phy_block_count == 0)
            {
                return Err(CheckStatus::InvalidResponse);
            }
            phys.push(phy);
            phy_block_count = 0;
        } else if let Some(name) = trimmed.strip_prefix("Interface ") {
            finish_block(&mut block, &mut interfaces)?;
            if phys.is_empty() || indent == 0 || !valid_name(name) || names.contains(&name) {
                return Err(CheckStatus::InvalidResponse);
            }
            names.push(name);
            block_count += 1;
            phy_block_count += 1;
            block = Some(InterfaceBlock {
                name: Some(name),
                indent,
                role: None,
                channels: Vec::new(),
            });
        } else if trimmed == "Unnamed/non-netdev interface" {
            finish_block(&mut block, &mut interfaces)?;
            if phys.is_empty() || indent == 0 {
                return Err(CheckStatus::InvalidResponse);
            }
            block_count += 1;
            phy_block_count += 1;
            block = Some(InterfaceBlock {
                name: None,
                indent,
                role: None,
                channels: Vec::new(),
            });
        } else if let Some(current) = &mut block {
            if indent <= current.indent {
                return Err(CheckStatus::InvalidResponse);
            }
            if let Some(role) = trimmed.strip_prefix("type ") {
                if current.role.replace((role, indent)).is_some() {
                    return Err(CheckStatus::InvalidResponse);
                }
            } else if trimmed.starts_with("channel ") {
                current.channels.push((trimmed, indent));
                if current.channels.len() > MAX_INTERFACES {
                    return Err(CheckStatus::InvalidResponse);
                }
            }
            // Unselected iw attributes, including addr/ssid, are never retained.
        } else {
            return Err(CheckStatus::InvalidResponse);
        }
        if block_count > MAX_INTERFACES {
            return Err(CheckStatus::InvalidResponse);
        }
    }
    finish_block(&mut block, &mut interfaces)?;
    // iw emits a PHY heading as part of an interface record. A bare heading
    // is incomplete evidence, including a trailing PHY after valid AP records.
    if phys.is_empty() || phy_block_count == 0 {
        return Err(CheckStatus::InvalidResponse);
    }
    Ok(interfaces)
}

fn valid_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 15
        && name
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || b"_.-".contains(&byte))
}

fn strict_number<T: std::str::FromStr>(text: &str) -> Result<T, CheckStatus> {
    if text.is_empty() || !text.bytes().all(|byte| byte.is_ascii_digit()) {
        return Err(CheckStatus::InvalidResponse);
    }
    text.parse().map_err(|_| CheckStatus::InvalidResponse)
}

fn finish_block(
    block: &mut Option<InterfaceBlock<'_>>,
    interfaces: &mut Vec<ObservedApInterface>,
) -> Result<(), CheckStatus> {
    let Some(block) = block.take() else {
        return Ok(());
    };
    let (role, role_indent) = block.role.ok_or(CheckStatus::InvalidResponse)?;
    if role != "AP" {
        return if matches!(
            role,
            "managed"
                | "P2P-client"
                | "P2P-GO"
                | "P2P-device"
                | "monitor"
                | "AP/VLAN"
                | "mesh point"
                | "IBSS"
                | "WDS"
                | "OCB"
                | "NAN"
        ) {
            Ok(())
        } else {
            Err(CheckStatus::InvalidResponse)
        };
    }
    let name = block.name.ok_or(CheckStatus::InvalidResponse)?;
    let mut interface = ObservedApInterface {
        name: name.to_string(),
        frequency_mhz: None,
        band: None,
        channel: None,
        width: None,
        center1_mhz: None,
        center2_mhz: None,
    };
    let mut channels = block
        .channels
        .into_iter()
        .filter(|(_, indent)| *indent == role_indent);
    if let Some((line, _)) = channels.next() {
        parse_radio(line, &mut interface)?;
        if channels.next().is_some() {
            return Err(CheckStatus::InvalidResponse);
        }
    }
    interfaces.push(interface);
    Ok(())
}

fn parse_radio(line: &str, interface: &mut ObservedApInterface) -> Result<(), CheckStatus> {
    let fields: Vec<_> = line.split(',').map(str::trim).collect();
    if !(2..=4).contains(&fields.len()) {
        return Err(CheckStatus::InvalidResponse);
    }
    let primary = fields[0]
        .strip_prefix("channel ")
        .ok_or(CheckStatus::InvalidResponse)?;
    let (number, frequency) = primary.split_once(" (").ok_or(CheckStatus::InvalidResponse)?;
    let channel = strict_number::<u8>(number)?;
    let frequency = strict_number::<u32>(
        frequency
            .strip_suffix(" MHz)")
            .ok_or(CheckStatus::InvalidResponse)?,
    )?;
    let band = observed_band(channel, frequency).ok_or(CheckStatus::InvalidResponse)?;
    let width = match fields[1].strip_prefix("width: ") {
        Some("20 MHz" | "20 MHz (no HT)") => ObservedWidth::W20,
        Some("40 MHz") => ObservedWidth::W40,
        Some("80 MHz") => ObservedWidth::W80,
        Some("80+80 MHz") => ObservedWidth::W80P80,
        Some("160 MHz") => ObservedWidth::W160,
        Some("320 MHz") => ObservedWidth::W320,
        _ => return Err(CheckStatus::InvalidResponse),
    };
    let mut center1 = None;
    let mut center2 = None;
    for field in &fields[2..] {
        let (prefix, value) = field.split_once(": ").ok_or(CheckStatus::InvalidResponse)?;
        let frequency =
            strict_number::<u32>(value.strip_suffix(" MHz").ok_or(CheckStatus::InvalidResponse)?)?;
        let slot = match prefix {
            "center1" => &mut center1,
            "center2" => &mut center2,
            _ => return Err(CheckStatus::InvalidResponse),
        };
        if slot.replace(frequency).is_some() {
            return Err(CheckStatus::InvalidResponse);
        }
    }
    validate_centers(band, frequency, width, center1, center2)?;
    interface.frequency_mhz = Some(frequency);
    interface.band = Some(band);
    interface.channel = Some(channel);
    interface.width = Some(width);
    interface.center1_mhz = center1.filter(|value| *value != 0);
    interface.center2_mhz = center2.filter(|value| *value != 0);
    Ok(())
}

fn observed_band(primary: u8, frequency: u32) -> Option<Band> {
    if primary == 14 && frequency == 2484 {
        return Some(Band::B2G4);
    }
    Band::ALL.into_iter().find(|band| {
        let known =
            band.is_valid_channel(primary) || (*band == Band::B5G && [169, 173, 177].contains(&primary));
        known && band.frequency_of(primary) == frequency
    })
}

fn validate_centers(
    band: Band,
    primary: u32,
    width: ObservedWidth,
    center1: Option<u32>,
    center2: Option<u32>,
) -> Result<(), CheckStatus> {
    if (band == Band::B2G4 && !matches!(width, ObservedWidth::W20 | ObservedWidth::W40))
        || (band != Band::B6G && width == ObservedWidth::W320)
        || (primary == 5935 && width != ObservedWidth::W20)
        || (width != ObservedWidth::W80P80 && center2.is_some_and(|center| center != 0))
    {
        return Err(CheckStatus::InvalidResponse);
    }
    let offset = match width {
        ObservedWidth::W20 => 0,
        ObservedWidth::W40 => 10,
        ObservedWidth::W80 | ObservedWidth::W80P80 => 30,
        ObservedWidth::W160 => 70,
        ObservedWidth::W320 => 150,
    };
    for center in [center1, center2]
        .into_iter()
        .flatten()
        .filter(|center| *center != 0)
    {
        let in_band = match band {
            Band::B2G4 => (2412..=2484).contains(&center),
            Band::B5G => (5180..=5885).contains(&center),
            Band::B6G => center == 5935 || (5955..=7115).contains(&center),
        };
        if !in_band || center % 5 != primary % 5 {
            return Err(CheckStatus::InvalidResponse);
        }
    }
    if let Some(center) = center1.filter(|center| *center != 0) {
        let distance = primary.abs_diff(center);
        if distance > offset || (offset == 0 && distance != 0) || (offset > 0 && distance % 20 != 10) {
            return Err(CheckStatus::InvalidResponse);
        }
    }
    if width == ObservedWidth::W80P80
        && center1
            .zip(center2)
            .is_some_and(|(one, two)| one != 0 && two != 0 && one.abs_diff(two) <= 80)
    {
        return Err(CheckStatus::InvalidResponse);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fmt::Write;

    const AP_WITHOUT_CHANNEL: &str =
        include_str!("../../tests/fixtures/phy120-iw-dev-ap-without-channel.txt");
    const NO_AP: &str = include_str!("../../tests/fixtures/phy120-iw-dev-no-ap.txt");

    fn interface(name: &str, role: &str, radio: Option<&str>) -> String {
        let radio = radio.map_or_else(String::new, |line| format!("\t\t{line}\n"));
        format!("\tInterface {name}\n\t\tifindex 2\n\t\ttype {role}\n{radio}")
    }

    #[test]
    fn actual_snapshots_keep_present_ap_without_radio_separate_from_no_ap() {
        let observed = parse_ap_interfaces(AP_WITHOUT_CHANNEL).expect("real AP snapshot");
        assert_eq!(observed.len(), 1);
        assert_eq!(observed[0].name, "wlan2");
        assert_eq!(observed[0].frequency_mhz, None);
        assert_eq!(observed[0].band, None);
        assert_eq!(observed[0].channel, None);
        assert_eq!(observed[0].width, None);
        assert_eq!(observed[0].center1_mhz, None);
        assert_eq!(observed[0].center2_mhz, None);
        assert_eq!(parse_ap_interfaces(NO_AP).expect("real no AP snapshot"), []);
        let json = serde_json::to_string(&observed).expect("serialize");
        for excluded in ["addr", "ssid", "redacted", "02:00", "ifindex", "wdev", "txpower"] {
            assert!(!json.contains(excluded));
        }
    }

    #[test]
    fn each_ap_retains_its_own_radio_without_borrowing_sta_or_neighbor_fields() {
        let source = format!(
            "phy#0\n{}{}{}{}",
            interface(
                "wlan0",
                "managed",
                Some("channel 6 (2437 MHz), width: 20 MHz, center1: 2437 MHz")
            ),
            interface(
                "ap0",
                "AP",
                Some("channel 36 (5180 MHz), width: 160 MHz, center1: 5250 MHz")
            ),
            interface(
                "ap1",
                "AP",
                Some("channel 149 (5745 MHz), width: 80 MHz, center1: 5775 MHz")
            ),
            interface("ap2", "AP", None)
        );
        let parsed = parse_ap_interfaces(&source).expect("independent APs");
        assert_eq!(parsed.len(), 3);
        assert_eq!(parsed[0].frequency_mhz, Some(5180));
        assert_eq!(parsed[0].width, Some(ObservedWidth::W160));
        assert_eq!(parsed[0].center1_mhz, Some(5250));
        assert_eq!(parsed[1].frequency_mhz, Some(5745));
        assert_eq!(parsed[1].width, Some(ObservedWidth::W80));
        assert_eq!(parsed[1].center1_mhz, Some(5775));
        assert_eq!(parsed[2].frequency_mhz, None);
        assert_eq!(parsed[2].width, None);
    }

    #[test]
    fn non_ap_roles_and_unnamed_p2p_device_are_not_counted() {
        let mut source = "phy#0\n".to_string();
        for (index, role) in [
            "managed",
            "P2P-client",
            "P2P-GO",
            "P2P-device",
            "monitor",
            "AP/VLAN",
            "mesh point",
            "IBSS",
            "WDS",
            "OCB",
            "NAN",
        ]
        .iter()
        .enumerate()
        {
            source.push_str(&interface(
                &format!("if{index}"),
                role,
                Some("channel 36 (5180 MHz), width: 80 MHz, center1: 5210 MHz"),
            ));
        }
        source.push_str("\tUnnamed/non-netdev interface\n\t\twdev 0x10\n\t\ttype P2P-device\n");
        assert_eq!(parse_ap_interfaces(&source).expect("non AP roles"), []);
        assert!(parse_ap_interfaces("phy#0\n\tUnnamed/non-netdev interface\n\t\ttype AP\n").is_err());
    }

    #[test]
    fn nested_link_channels_are_not_misreported_as_interface_channels() {
        let source = "phy#0\n\tInterface ap0\n\t\ttype AP\n\t\tlink 0:\n\t\t\tchannel 36 (5180 MHz), width: 80 MHz, center1: 5210 MHz\n\t\tlink 1:\n\t\t\tchannel 149 (5745 MHz), width: 80 MHz, center1: 5775 MHz\n";
        let parsed = parse_ap_interfaces(source).expect("nested records remain unclaimed");
        assert_eq!(parsed.len(), 1);
        assert_eq!(parsed[0].frequency_mhz, None);
        assert_eq!(parsed[0].width, None);
    }

    #[test]
    fn recognized_widths_bands_and_special_channels_remain_literal_observations() {
        for (line, band, width, center2) in [
            (
                "channel 1 (2412 MHz), width: 20 MHz (no HT), center1: 2412 MHz",
                Band::B2G4,
                ObservedWidth::W20,
                None,
            ),
            (
                "channel 14 (2484 MHz), width: 20 MHz, center1: 2484 MHz",
                Band::B2G4,
                ObservedWidth::W20,
                None,
            ),
            (
                "channel 6 (2437 MHz), width: 40 MHz, center1: 2447 MHz",
                Band::B2G4,
                ObservedWidth::W40,
                None,
            ),
            (
                "channel 36 (5180 MHz), width: 80+80 MHz, center1: 5210 MHz, center2: 5775 MHz",
                Band::B5G,
                ObservedWidth::W80P80,
                Some(5775),
            ),
            (
                "channel 177 (5885 MHz), width: 20 MHz, center1: 5885 MHz, center2: 0 MHz",
                Band::B5G,
                ObservedWidth::W20,
                None,
            ),
            (
                "channel 2 (5935 MHz), width: 20 MHz, center1: 5935 MHz",
                Band::B6G,
                ObservedWidth::W20,
                None,
            ),
            (
                "channel 1 (5955 MHz), width: 320 MHz, center1: 6105 MHz",
                Band::B6G,
                ObservedWidth::W320,
                None,
            ),
        ] {
            let source = format!("phy#0\n{}", interface("ap0", "AP", Some(line)));
            let observed = parse_ap_interfaces(&source).expect(line);
            assert_eq!(observed[0].band, Some(band));
            assert_eq!(observed[0].width, Some(width));
            assert_eq!(observed[0].center2_mhz, center2);
        }
        assert_eq!(
            serde_json::to_string(&ObservedWidth::W80P80).expect("width JSON"),
            "\"80+80\""
        );
    }

    #[test]
    fn malformed_radio_never_partially_invents_or_merges_an_observation() {
        for line in [
            "channel 36 (5745 MHz), width: 80 MHz, center1: 5775 MHz",
            "channel 0 (5000 MHz), width: 20 MHz",
            "channel 255 (9999 MHz), width: 20 MHz",
            "channel +36 (5180 MHz), width: 80 MHz",
            "channel 36 (5181 MHz), width: 80 MHz",
            "channel 36 (5180 MHz), width: 10 MHz",
            "channel 36 (5180 MHz), width: 240 MHz",
            "channel 36 (5180 MHz), width: 320 MHz",
            "channel 1 (2412 MHz), width: 80 MHz",
            "channel 2 (5935 MHz), width: 80 MHz",
            "channel 36 (5180 MHz)",
            "channel 36 (5180 MHz), width: 80 MHz, center1: 5975 MHz",
            "channel 36 (5180 MHz), width: 80 MHz, center1: 5210 MHz, center1: 5210 MHz",
            "channel 36 (5180 MHz), width: 80 MHz, center1: 5250 MHz",
            "channel 36 (5180 MHz), width: 20 MHz, center1: 5190 MHz",
            "channel 36 (5180 MHz), width: 80 MHz, center1: 5210 MHz, center2: 5775 MHz",
            "channel 36 (5180 MHz), width: 80+80 MHz, center1: 5210 MHz, center2: 5250 MHz",
            "channel 36 (5180 MHz), width: 80 MHz, unknown: 5210 MHz",
        ] {
            let source = format!(
                "phy#0\n{}{}",
                interface("valid", "AP", None),
                interface("invalid", "AP", Some(line))
            );
            assert!(parse_ap_interfaces(&source).is_err(), "{line}");
        }
    }

    #[test]
    fn missing_duplicate_or_ambiguous_records_fail_the_whole_snapshot() {
        for source in [
            "",
            "  \n",
            "Permission denied",
            "Usage: iw dev",
            "Error: failed\nphy#0",
            "phy#oops",
            "phy#0\n",
            "phy#0\n\tInterface ap0\n\t\ttype AP\nphy#1\n",
            "phy#0\nphy#1\n\tInterface ap0\n\t\ttype AP\n",
            "phy#0\nphy#0",
            "phy#0\n\tInterface ap0\n\t\tifindex 2",
            "phy#0\n\tInterface ap0\n\t\ttype AP\n\t\ttype managed",
            "phy#0\n\tInterface ap0\n\t\ttype future-role",
            "phy#0\n\tInterface ap0\n\t\ttype AP\n\tInterface ap0\n\t\ttype AP",
            "phy#0\n\tInterface ap0\n\t\ttype AP\nphy#1\n\tInterface ap0\n\t\ttype AP",
            "phy#0\n\tInterface bad name\n\t\ttype AP",
            "phy#0\n\tInterface bad;cmd\n\t\ttype AP",
            "phy#0\n\tInterface 0123456789abcdef\n\t\ttype AP",
            "phy#0\n\tInterface ap0\n\t\ttype AP\n\t\tchannel 36 (5180 MHz), width: 80 MHz\n\t\tchannel 149 (5745 MHz), width: 80 MHz",
        ] {
            assert!(parse_ap_interfaces(source).is_err(), "{source}");
        }
    }

    #[test]
    fn multiple_phys_are_independent_and_record_limits_are_enforced() {
        let two = format!(
            "phy#0\n{}phy#1\n{}",
            interface("ap0", "AP", None),
            interface("ap1", "AP", None)
        );
        assert_eq!(parse_ap_interfaces(&two).expect("two PHYs").len(), 2);
        let mut excessive = "phy#0\n".to_string();
        for index in 0..=MAX_INTERFACES {
            excessive.push_str(&interface(&format!("ap{index}"), "AP", None));
        }
        assert!(parse_ap_interfaces(&excessive).is_err());
        let mut phys = String::new();
        for index in 0..=MAX_PHY_COUNT {
            writeln!(phys, "phy#{index}").expect("write fixture");
            phys.push_str(&interface(&format!("if{index}"), "managed", None));
        }
        assert!(parse_ap_interfaces(&phys).is_err());
        let long_line = format!(
            "phy#0\n{}\t\tssid {}",
            interface("ap0", "AP", None),
            "x".repeat(MAX_LINE_BYTES)
        );
        assert!(parse_ap_interfaces(&long_line).is_err());
    }
}
