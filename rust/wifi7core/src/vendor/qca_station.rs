//! Qualcomm read-only station telemetry (QCA OUI 00:13:74).
//! 中文：高通只读客户端站台遥测（QCA OUI 00:13:74）。
//!
//! `GET_STATION/REMOTE` returns *kbps* for an associated peer, but the disconnected
//! cache uses Mbps. Only the connected response layout is accepted, and a second
//! station dump verifies association continuity before publishing anything.
//! PHY120's ordinary `nl80211` MCS/rate fields are inconsistent for EHT; they must
//! not override the firmware's remote last-TX/last-RX measurements.

use std::time::{Duration, Instant};

use crate::domain::client::{ClientLink, ClientProtocol, ProtocolEvidence};
use crate::exec::netlink::{Netlink, NetlinkError, attribute, attributes, find, u32_value};

const COLLECTION_BUDGET: Duration = Duration::from_millis(1800);
const CMD_GET_INTERFACE: u8 = 5;
const CMD_GET_STATION: u8 = 17;
const CMD_VENDOR: u8 = 103;
const ATTR_IFINDEX: u16 = 3;
const ATTR_IFNAME: u16 = 4;
const ATTR_IFTYPE: u16 = 5;
const ATTR_MAC: u16 = 6;
const ATTR_STA_INFO: u16 = 21;
const ATTR_IE: u16 = 42;
const ATTR_VENDOR_ID: u16 = 195;
const ATTR_VENDOR_SUBCMD: u16 = 196;
const ATTR_VENDOR_DATA: u16 = 197;
const NLA_F_NESTED: u16 = 0x8000;
const IFTYPE_AP: u32 = 3;
const QCA_OUI: u32 = 0x0000_1374;
const GET_STATION: u32 = 121;
const GET_STA_INFO: u32 = 186;
const REMOTE_MAC: u16 = 3;
const EXTENDED_MAC: u16 = 1;
const REMOTE_TX_PACKETS: u16 = 11;
const REMOTE_RX_PACKETS: u16 = 13;
const REMOTE_LAST_TX_RATE: u16 = 15;
const REMOTE_LAST_RX_RATE: u16 = 16;
const REMOTE_SUPPORTED_MODE: u16 = 18;
const PER_MCS_TX_PACKETS: u16 = 51;
const PER_MCS_RX_PACKETS: u16 = 52;
const STA_INACTIVE_TIME: u16 = 1;
const STA_TX_BITRATE: u16 = 8;
const STA_RX_BITRATE: u16 = 14;
const STA_CONNECTED_TIME: u16 = 16;
const RATE_VHT_MCS: u16 = 6;
const RATE_HE_MCS: u16 = 13;
const RATE_EHT_MCS: u16 = 19;
const EXTENSION_IE: u8 = 255;
const EHT_CAPABILITIES: u8 = 108;
const EHT_MIN_CAPABILITY_LEN: usize = 15;
const QCA_MCS_COUNT: usize = 16;
const EHT_4096_QAM_MCS: [usize; 2] = [12, 13];

struct AccessPoint {
    index: u32,
    name: String,
}

#[derive(Debug)]
struct Station {
    mac: [u8; 6],
    connected_seconds: u32,
    inactive_ms: Option<u32>,
    eht_association: bool,
    explicit_protocol: Option<ClientProtocol>,
}

fn required_u32(attrs: &[(u16, &[u8])], key: u16) -> Result<u32, NetlinkError> {
    u32_value(find(attrs, key).ok_or(NetlinkError::Malformed("missing station field"))?)
}

fn optional_u32(attrs: &[(u16, &[u8])], key: u16) -> Result<Option<u32>, NetlinkError> {
    find(attrs, key).map(u32_value).transpose()
}

fn parse_station(raw: &[u8]) -> Result<Station, NetlinkError> {
    let attrs = attributes(raw)?;
    let mac = find(&attrs, ATTR_MAC)
        .ok_or(NetlinkError::Malformed("missing MAC"))?
        .try_into()
        .map_err(|_| NetlinkError::Malformed("MAC length"))?;
    let info =
        attributes(find(&attrs, ATTR_STA_INFO).ok_or(NetlinkError::Malformed("missing station info"))?)?;
    let mut explicit_protocol = None;
    for rate_key in [STA_TX_BITRATE, STA_RX_BITRATE] {
        if let Some(raw) = find(&info, rate_key) {
            let rate = attributes(raw)?;
            let current = if find(&rate, RATE_EHT_MCS).is_some() {
                Some(ClientProtocol::Wifi7)
            } else if find(&rate, RATE_HE_MCS).is_some() {
                Some(ClientProtocol::Wifi6)
            } else if find(&rate, RATE_VHT_MCS).is_some() {
                Some(ClientProtocol::Wifi5)
            } else {
                None
            };
            // An EHT/HE peer may send individual lower-format frames. Keep the
            // highest directly observed modulation in this sample.
            explicit_protocol = higher_protocol(explicit_protocol, current);
        }
    }
    Ok(Station {
        mac,
        connected_seconds: required_u32(&info, STA_CONNECTED_TIME)?,
        inactive_ms: optional_u32(&info, STA_INACTIVE_TIME)?,
        eht_association: find(&attrs, ATTR_IE)
            .map(has_eht_ie)
            .transpose()?
            .unwrap_or(false),
        explicit_protocol,
    })
}

fn higher_protocol(left: Option<ClientProtocol>, right: Option<ClientProtocol>) -> Option<ClientProtocol> {
    use ClientProtocol::{Wifi5, Wifi6, Wifi7};
    match (left, right) {
        (Some(Wifi7), _) | (_, Some(Wifi7)) => Some(Wifi7),
        (Some(Wifi6), _) | (_, Some(Wifi6)) => Some(Wifi6),
        (Some(Wifi5), _) | (_, Some(Wifi5)) => Some(Wifi5),
        _ => None,
    }
}

fn has_eht_ie(mut bytes: &[u8]) -> Result<bool, NetlinkError> {
    let mut found = false;
    while !bytes.is_empty() {
        if bytes.len() < 2 {
            return Err(NetlinkError::Malformed("IE header"));
        }
        let length = usize::from(bytes[1]);
        let data = bytes
            .get(2..2 + length)
            .ok_or(NetlinkError::Malformed("IE length"))?;
        if bytes[0] == EXTENSION_IE && data.first() == Some(&EHT_CAPABILITIES) {
            if length < EHT_MIN_CAPABILITY_LEN {
                return Err(NetlinkError::Malformed("short EHT capability"));
            }
            found = true;
        }
        bytes = &bytes[2 + length..];
    }
    Ok(found)
}

fn interfaces(socket: &mut Netlink) -> Result<Vec<AccessPoint>, NetlinkError> {
    let mut result = Vec::new();
    for raw in socket.request(CMD_GET_INTERFACE, &[], true)? {
        let attrs = attributes(&raw)?;
        if optional_u32(&attrs, ATTR_IFTYPE)? != Some(IFTYPE_AP) {
            continue;
        }
        let index = required_u32(&attrs, ATTR_IFINDEX)?;
        let name = find(&attrs, ATTR_IFNAME).ok_or(NetlinkError::Malformed("interface name"))?;
        let name = std::str::from_utf8(name)
            .map_err(|_| NetlinkError::Malformed("interface UTF-8"))?
            .trim_end_matches('\0')
            .to_string();
        result.push(AccessPoint { index, name });
    }
    Ok(result)
}

fn stations(socket: &mut Netlink, index: u32) -> Result<Vec<Station>, NetlinkError> {
    socket
        .request(
            CMD_GET_STATION,
            &attribute(ATTR_IFINDEX, &index.to_ne_bytes())?,
            true,
        )?
        .iter()
        .map(|raw| parse_station(raw))
        .collect()
}

fn vendor_query(
    socket: &mut Netlink,
    index: u32,
    mac: [u8; 6],
    command: u32,
    mac_key: u16,
) -> Result<Vec<u8>, NetlinkError> {
    let mut request = attribute(ATTR_IFINDEX, &index.to_ne_bytes())?;
    request.extend(attribute(ATTR_VENDOR_ID, &QCA_OUI.to_ne_bytes())?);
    request.extend(attribute(ATTR_VENDOR_SUBCMD, &command.to_ne_bytes())?);
    request.extend(attribute(
        ATTR_VENDOR_DATA | NLA_F_NESTED,
        &attribute(mac_key, &mac)?,
    )?);
    let responses = socket.request(CMD_VENDOR, &request, false)?;
    let response = responses
        .first()
        .ok_or(NetlinkError::Malformed("empty vendor reply"))?;
    vendor_data(response)
}

fn vendor_data(raw: &[u8]) -> Result<Vec<u8>, NetlinkError> {
    let attrs = attributes(raw)?;
    Ok(find(&attrs, ATTR_VENDOR_DATA)
        .ok_or(NetlinkError::Malformed("missing vendor data"))?
        .to_vec())
}

fn apply_rates(link: &mut ClientLink, raw: &[u8]) -> Result<(), NetlinkError> {
    let attrs = attributes(raw)?;
    // The connected ABI uses a u8 mode; the disconnected cache uses a u32
    // capability mask and rates in another unit. Never interpret that cache.
    if find(&attrs, REMOTE_SUPPORTED_MODE).map(<[u8]>::len) != Some(1) {
        return Err(NetlinkError::Malformed("not a connected-peer response"));
    }
    let tx_packets = required_u32(&attrs, REMOTE_TX_PACKETS)?;
    let rx_packets = required_u32(&attrs, REMOTE_RX_PACKETS)?;
    let tx = optional_u32(&attrs, REMOTE_LAST_TX_RATE)?.filter(|rate| *rate > 0);
    let rx = optional_u32(&attrs, REMOTE_LAST_RX_RATE)?.filter(|rate| *rate > 0);
    if tx.is_none() && rx.is_none() {
        return Err(NetlinkError::Malformed("firmware omitted both PHY rates"));
    }
    link.tx_packets = Some(tx_packets);
    link.rx_packets = Some(rx_packets);
    link.tx_kbps = tx;
    link.rx_kbps = rx;
    Ok(())
}

fn eht_frame_evidence(raw: &[u8], expected_mac: [u8; 6]) -> Result<bool, NetlinkError> {
    let attrs = attributes(raw)?;
    if find(&attrs, EXTENDED_MAC) != Some(expected_mac.as_slice()) {
        return Err(NetlinkError::Malformed("extended peer MAC mismatch"));
    }
    let mut observed = false;
    for key in [PER_MCS_TX_PACKETS, PER_MCS_RX_PACKETS] {
        if let Some(array) = find(&attrs, key) {
            let counters = attributes(array)?;
            // This verified firmware ABI reports a 16-entry per-MCS histogram;
            // do not interpret arbitrary vendor array formats as EHT evidence.
            if counters.len() != QCA_MCS_COUNT {
                continue;
            }
            for (index, (kind, value)) in counters.iter().enumerate() {
                // Qualcomm's RX encoder also labels its children with TX's ID.
                if ![PER_MCS_TX_PACKETS, key].contains(kind) {
                    return Err(NetlinkError::Malformed("MCS counter attribute"));
                }
                let count = u32_value(value)?;
                if EHT_4096_QAM_MCS.contains(&index) && count > 0 {
                    observed = true;
                }
            }
        }
    }
    Ok(observed)
}

fn initial_link(ap: &AccessPoint, peer: &Station) -> ClientLink {
    ClientLink {
        interface: ap.name.clone(),
        mac: peer
            .mac
            .iter()
            .map(|byte| format!("{byte:02x}"))
            .collect::<Vec<_>>()
            .join(":"),
        connected_seconds: peer.connected_seconds,
        inactive_ms: peer.inactive_ms,
        tx_kbps: None,
        rx_kbps: None,
        tx_packets: None,
        rx_packets: None,
        protocol: peer.explicit_protocol,
        protocol_evidence: peer.explicit_protocol.map(|_| ProtocolEvidence::KernelRate),
        rate_source: "qca_remote_last_frame",
        error: None,
    }
}

fn same_association(before: &Station, after: &Station, elapsed: Duration) -> bool {
    before.mac == after.mac
        && after.connected_seconds >= before.connected_seconds
        && u64::from(after.connected_seconds - before.connected_seconds) <= elapsed.as_secs() + 2
        && before.eht_association == after.eht_association
}

pub(super) fn query() -> Result<(bool, Vec<ClientLink>), NetlinkError> {
    let started = Instant::now();
    let mut socket = Netlink::open(COLLECTION_BUDGET)?;
    let aps = interfaces(&mut socket)?;
    let has_ap = !aps.is_empty();
    let mut links = Vec::new();
    for ap in aps {
        let before = stations(&mut socket, ap.index)?;
        let mut sampled = Vec::new();
        for peer in &before {
            let mut link = initial_link(&ap, peer);
            match vendor_query(&mut socket, ap.index, peer.mac, GET_STATION, REMOTE_MAC)
                .and_then(|raw| apply_rates(&mut link, &raw))
            {
                Ok(()) => {}
                Err(error) => link.error = Some(error.to_string()),
            }
            // EHT capability alone is not a negotiation result. On this firmware
            // require actual per-peer MCS 12/13 frames as a separate corroboration.
            // No frames / unsupported ABI => unknown, never inferred Wi-Fi 6.
            if peer.eht_association && peer.explicit_protocol != Some(ClientProtocol::Wifi7) {
                let evidence = vendor_query(&mut socket, ap.index, peer.mac, GET_STA_INFO, EXTENDED_MAC)
                    .and_then(|raw| eht_frame_evidence(&raw, peer.mac));
                if matches!(evidence, Ok(true)) {
                    link.protocol = Some(ClientProtocol::Wifi7);
                    link.protocol_evidence = Some(ProtocolEvidence::EhtAssociationAndFrames);
                }
            }
            sampled.push(link);
        }
        let after = stations(&mut socket, ap.index)?;
        for (peer, link) in before.iter().zip(sampled) {
            if after
                .iter()
                .any(|now| same_association(peer, now, started.elapsed()))
            {
                links.push(link);
            }
        }
    }
    Ok((has_ap, links))
}

#[cfg(test)]
mod tests {
    use super::*;
    const STATION: &[u8] = include_bytes!("../../tests/fixtures/phy120-station.bin");
    const REMOTE: &[u8] = include_bytes!("../../tests/fixtures/phy120-remote.bin");
    const EXTENDED: &[u8] = include_bytes!("../../tests/fixtures/phy120-extended.bin");

    #[test]
    fn real_eht_peer_has_bad_legacy_rate_markers_but_valid_firmware_rates() {
        let station = parse_station(STATION).expect("real station");
        assert!(station.eht_association);
        assert_eq!(station.explicit_protocol, None);
        let ap = AccessPoint {
            index: 48,
            name: "wlan2".to_string(),
        };
        let mut link = initial_link(&ap, &station);
        apply_rates(&mut link, &vendor_data(REMOTE).expect("vendor")).expect("rates");
        assert_eq!(link.tx_kbps, Some(1_729_400));
        assert_eq!(link.rx_kbps, Some(2_402_000));
        assert_eq!(
            link.protocol, None,
            "capability alone never proves negotiated protocol"
        );
        assert!(eht_frame_evidence(&vendor_data(EXTENDED).expect("vendor"), station.mac).expect("frames"));
    }

    #[test]
    fn rejects_cached_units_and_wrong_peer() {
        let station = parse_station(STATION).expect("station");
        let mut link = initial_link(
            &AccessPoint {
                index: 48,
                name: "wlan2".into(),
            },
            &station,
        );
        let mut cache = attribute(REMOTE_SUPPORTED_MODE, &8u32.to_ne_bytes()).expect("attr");
        cache.extend(attribute(REMOTE_LAST_TX_RATE, &2402u32.to_ne_bytes()).expect("attr"));
        assert!(apply_rates(&mut link, &cache).is_err());
        assert_eq!(link.tx_kbps, None);
        assert!(eht_frame_evidence(&vendor_data(EXTENDED).expect("vendor"), [0; 6]).is_err());
    }

    #[test]
    fn truncated_fixture_and_information_elements_fail_closed() {
        assert!(parse_station(&STATION[..STATION.len() - 5]).is_err());
        assert!(has_eht_ie(&[255, 18, 108, 0]).is_err());
        assert!(!has_eht_ie(&[0, 1, 0]).expect("non-EHT"));
    }

    #[test]
    fn association_change_discards_sample() {
        let before = parse_station(STATION).expect("station");
        let mut after = parse_station(STATION).expect("station");
        assert!(same_association(&before, &after, Duration::from_secs(1)));
        after.connected_seconds = 0;
        assert!(!same_association(&before, &after, Duration::from_secs(1)));
        after.connected_seconds = before.connected_seconds;
        after.mac[0] ^= 2;
        assert!(!same_association(&before, &after, Duration::from_secs(1)));
    }

    #[test]
    fn no_high_mcs_frames_does_not_prove_eht() {
        let peer = parse_station(STATION).expect("peer");
        let mut data = attribute(EXTENDED_MAC, &peer.mac).expect("MAC");
        let mut counters = Vec::new();
        for _ in 0..QCA_MCS_COUNT {
            counters.extend(attribute(PER_MCS_TX_PACKETS, &0u32.to_ne_bytes()).expect("counter"));
        }
        data.extend(attribute(PER_MCS_TX_PACKETS | NLA_F_NESTED, &counters).expect("array"));
        assert!(!eht_frame_evidence(&data, peer.mac).expect("counts"));
    }
}
