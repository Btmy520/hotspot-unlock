//! Temporary read-only, local UID0 GET_INTERFACE evidence probe.
mod netlink;
use netlink::{Netlink, NetlinkError, attribute, attributes, u32_value};
use std::time::Duration;

const GET_INTERFACE: u8 = 5;
const NEW_INTERFACE: u8 = 7;
const WIPHY: u16 = 1;
const IFINDEX: u16 = 3;
const IFTYPE: u16 = 5;
const MAC: u16 = 6;
const FREQ: u16 = 38;
const WIDTH: u16 = 159;
const CENTER1: u16 = 160;
const CENTER2: u16 = 161;
const MLO_LINKS: u16 = 312;
const LINK_ID: u16 = 313;
const MLD_ADDR: u16 = 314;

type Attrs<'a> = Vec<(u16, &'a [u8])>;
fn fail(reason: &'static str) -> NetlinkError {
    NetlinkError::Malformed(reason)
}
fn unique<'a>(attrs: &Attrs<'a>, id: u16) -> Result<Option<&'a [u8]>, NetlinkError> {
    let mut matches = attrs.iter().filter(|(kind, _)| *kind == id);
    let value = matches.next().map(|(_, value)| *value);
    if matches.next().is_some() {
        return Err(fail("duplicate typed attribute"));
    }
    Ok(value)
}
fn number(attrs: &Attrs<'_>, id: u16) -> Result<Option<u32>, NetlinkError> {
    unique(attrs, id)?.map(u32_value).transpose()
}
fn present_mac(attrs: &Attrs<'_>, id: u16) -> Result<bool, NetlinkError> {
    match unique(attrs, id)? {
        Some(value) if value.len() == 6 => Ok(true),
        None => Ok(false),
        _ => Err(fail("address length")),
    }
}
fn optional(value: Option<u32>) -> String {
    value.map_or_else(|| "null".into(), |value| value.to_string())
}
fn inventory(attrs: &Attrs<'_>) -> String {
    let values: Vec<_> = attrs
        .iter()
        .map(|(kind, value)| format!("{{\"id\":{kind},\"length\":{}}}", value.len()))
        .collect();
    format!("[{}]", values.join(","))
}
fn channels(attrs: &Attrs<'_>) -> Result<String, NetlinkError> {
    Ok(format!(
        "\"frequency_mhz\":{},\"channel_width_enum\":{},\"center_frequency1_mhz\":{},\"center_frequency2_mhz\":{}",
        optional(number(attrs, FREQ)?),
        optional(number(attrs, WIDTH)?),
        optional(number(attrs, CENTER1)?),
        optional(number(attrs, CENTER2)?)
    ))
}
fn observe(reply: &[u8], expected_index: u32, expected_phy: u32) -> Result<String, NetlinkError> {
    let attrs = attributes(reply)?;
    if number(&attrs, IFINDEX)? != Some(expected_index)
        || number(&attrs, WIPHY)? != Some(expected_phy)
    {
        return Err(fail("interface identity mismatch"));
    }
    let iftype = number(&attrs, IFTYPE)?.ok_or_else(|| fail("missing interface type"))?;
    let link_data = unique(&attrs, MLO_LINKS)?;
    let mut links = Vec::new();
    let mut ids = Vec::new();
    if let Some(link_data) = link_data {
        let entries = attributes(link_data)?;
        if entries.len() > 16 {
            return Err(fail("link count bound"));
        }
        for (nest_index, bytes) in entries {
            let inner = attributes(bytes)?;
            let id_bytes =
                unique(&inner, LINK_ID)?.ok_or_else(|| fail("missing nested link ID"))?;
            if id_bytes.len() != 1 || id_bytes[0] > 15 {
                return Err(fail("invalid nested link ID"));
            }
            let id = id_bytes[0];
            if ids.contains(&id) {
                return Err(fail("duplicate link ID"));
            }
            ids.push(id);
            links.push(format!("{{\"nested_index\":{nest_index},\"link_id\":{id},\"link_mac_present\":{}, {},\"attributes\":{}}}",
                present_mac(&inner,MAC)?, channels(&inner)?, inventory(&inner)));
        }
    }
    Ok(format!(
        "{{\"schema_version\":1,\"read_only\":true,\"operation\":\"get_interface\",\"executor_uid\":0,\"status\":\"observed\",\"ifindex\":{expected_index},\"wiphy\":{expected_phy},\"iftype_enum\":{iftype},\"mld_addr_present\":{},\"interface_mac_present\":{},\"mlo_links_attribute_present\":{},\"top_level_channel\":{{{}}},\"links\":[{}],\"attributes\":{}}}",
        present_mac(&attrs, MLD_ADDR)?,
        present_mac(&attrs, MAC)?,
        link_data.is_some(),
        channels(&attrs)?,
        links.join(","),
        inventory(&attrs)
    ))
}
fn run(ifindex: u32, wiphy: u32) -> Result<String, NetlinkError> {
    let mut socket = Netlink::open(Duration::from_secs(3))?;
    let replies = socket.request_checked(
        GET_INTERFACE,
        &attribute(IFINDEX, &ifindex.to_ne_bytes())?,
        false,
        NEW_INTERFACE,
    )?;
    if replies.len() != 1 {
        return Err(fail("response count"));
    }
    observe(&replies[0], ifindex, wiphy)
}
fn main() {
    // Root/local gate before socket access; no ADB support or arbitrary command selector.
    let uid = unsafe { libc::geteuid() };
    if uid != 0 {
        println!(
            "{{\"schema_version\":1,\"read_only\":true,\"operation\":\"get_interface\",\"status\":\"root_required\",\"executor_uid\":{uid}}}"
        );
        std::process::exit(1);
    }
    let args: Vec<String> = std::env::args().skip(1).collect();
    let parsed = match args.as_slice() {
        [ifindex, wiphy]
            if ifindex.bytes().all(|b| b.is_ascii_digit())
                && wiphy.bytes().all(|b| b.is_ascii_digit()) =>
        {
            ifindex
                .parse::<u32>()
                .ok()
                .filter(|value| *value > 0)
                .zip(wiphy.parse::<u32>().ok())
        }
        _ => None,
    };
    let Some((ifindex, wiphy)) = parsed else {
        println!(
            "{{\"schema_version\":1,\"read_only\":true,\"operation\":\"get_interface\",\"status\":\"invalid_request\",\"executor_uid\":0}}"
        );
        std::process::exit(1);
    };
    match run(ifindex, wiphy) {
        Ok(json) => println!("{json}"),
        Err(error) => {
            let (status, errno, reason) = match error {
                NetlinkError::Io(error) => ("io_error", error.raw_os_error(), "io"),
                NetlinkError::Timeout => ("timeout", None, "deadline"),
                NetlinkError::Malformed(reason) => ("invalid_response", None, reason),
            };
            let errno = errno.map_or_else(|| "null".into(), |value| value.to_string());
            // Reasons are fixed source literals, never kernel payload or personal data.
            println!(
                "{{\"schema_version\":1,\"read_only\":true,\"operation\":\"get_interface\",\"status\":\"{status}\",\"executor_uid\":0,\"errno\":{errno},\"reason\":\"{reason}\"}}"
            );
            std::process::exit(1);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn a(id: u16, bytes: &[u8]) -> Vec<u8> {
        attribute(id, bytes).expect("fixture")
    }
    fn base() -> Vec<u8> {
        [
            a(IFINDEX, &36u32.to_ne_bytes()),
            a(WIPHY, &0u32.to_ne_bytes()),
            a(IFTYPE, &3u32.to_ne_bytes()),
        ]
        .concat()
    }
    fn link(id: u8, freq: u32) -> Vec<u8> {
        [
            a(LINK_ID, &[id]),
            a(FREQ, &freq.to_ne_bytes()),
            a(MAC, &[2, 3, 4, 5, 6, 7]),
        ]
        .concat()
    }
    #[test]
    fn missing_mlo_is_observation_not_negative_capability() {
        let r = observe(&base(), 36, 0).unwrap();
        assert!(r.contains("\"mlo_links_attribute_present\":false"));
        assert!(r.contains("\"links\":[]"));
        assert!(!r.contains("supported"));
    }
    #[test]
    fn nested_index_is_not_link_id() {
        let mut b = base();
        b.extend(a(MLO_LINKS, &a(1, &link(0, 5180))));
        let r = observe(&b, 36, 0).unwrap();
        assert!(r.contains("\"nested_index\":1,\"link_id\":0"));
        assert!(r.contains("\"frequency_mhz\":5180"));
        assert!(!r.contains("02:03"));
    }
    #[test]
    fn two_links_distinct_and_addresses_redacted() {
        let mut b = base();
        b.extend(a(
            MLO_LINKS,
            &[a(1, &link(0, 5180)), a(2, &link(1, 5745))].concat(),
        ));
        let r = observe(&b, 36, 0).unwrap();
        assert!(r.contains("\"link_id\":0"));
        assert!(r.contains("\"link_id\":1"));
        assert!(!r.contains("HBS"));
    }
    #[test]
    fn duplicate_ids_or_typed_attrs_rejected() {
        let mut b = base();
        b.extend(a(
            MLO_LINKS,
            &[a(1, &link(0, 5180)), a(2, &link(0, 5745))].concat(),
        ));
        assert!(observe(&b, 36, 0).is_err());
        let mut b = base();
        b.extend(a(IFINDEX, &36u32.to_ne_bytes()));
        assert!(observe(&b, 36, 0).is_err());
    }
    #[test]
    fn identity_mismatch_rejected() {
        assert!(observe(&base(), 37, 0).is_err());
        assert!(observe(&base(), 36, 1).is_err());
    }
    #[test]
    fn malformed_nested_values_rejected() {
        for value in [vec![], vec![16], vec![0, 1]] {
            let mut b = base();
            b.extend(a(MLO_LINKS, &a(1, &a(LINK_ID, &value))));
            assert!(observe(&b, 36, 0).is_err());
        }
    }
    #[test]
    fn absent_and_empty_nested_attribute_distinct() {
        let mut b = base();
        b.extend(a(MLO_LINKS, &[]));
        let r = observe(&b, 36, 0).unwrap();
        assert!(r.contains("\"mlo_links_attribute_present\":true"));
        assert!(r.contains("\"links\":[]"));
    }
    #[test]
    fn malformed_nested_attribute_rejected() {
        let mut b = base();
        b.extend(a(MLO_LINKS, &[1, 0, 0, 0]));
        assert!(observe(&b, 36, 0).is_err());
    }
    #[test]
    fn bad_address_length_rejected() {
        let mut b = base();
        b.extend(a(MLD_ADDR, &[0, 1]));
        assert!(observe(&b, 36, 0).is_err());
    }
}
