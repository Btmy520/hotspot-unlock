//! Root-only, fixed-shape nl80211 forced-link research helper.
//!
//! This binary intentionally knows a small command set and a small attribute set.
//! It is not a generic netlink shell: names, addresses and numbers are validated
//! before a message is built, and every write requires a kernel ACK.

mod netlink;

use netlink::{Netlink, NetlinkError, attribute, attributes, u32_value};

const GET_INTERFACE: u8 = 5;
const NEW_INTERFACE: u8 = 7;
const DEL_INTERFACE: u8 = 8;
const ADD_LINK: u8 = 148;
const REMOVE_LINK: u8 = 149;

const ATTR_WIPHY: u16 = 1;
const ATTR_IFINDEX: u16 = 3;
const ATTR_IFNAME: u16 = 4;
const ATTR_IFTYPE: u16 = 5;
const ATTR_MAC: u16 = 6;
const ATTR_WIPHY_FREQ: u16 = 38;
const ATTR_CHANNEL_WIDTH: u16 = 159;
const ATTR_CENTER_FREQ1: u16 = 160;
const ATTR_MLO_LINKS: u16 = 312;
const ATTR_MLO_LINK_ID: u16 = 313;
const ATTR_MLD_ADDR: u16 = 314;
const IFTYPE_AP: u32 = 3;

#[derive(Debug)]
enum Command {
    Get {
        ifindex: u32,
        wiphy: u32,
    },
    NewAp {
        ifname: String,
        wiphy: u32,
        mld_addr: Option<[u8; 6]>,
        link_id: Option<u8>,
        dry_run: bool,
    },
    AddLink {
        ifindex: u32,
        link_id: u8,
        mld_addr: Option<[u8; 6]>,
        mac: Option<[u8; 6]>,
        freq: Option<u32>,
        width: Option<u32>,
        center: Option<u32>,
        dry_run: bool,
    },
    DelLink {
        ifindex: u32,
        link_id: u8,
    },
    DelIface {
        ifindex: u32,
    },
}

fn main() {
    let uid = unsafe { libc::geteuid() };
    let args: Vec<String> = std::env::args().skip(1).collect();
    if uid != 0 {
        print_json(&format!(
            "{{\"schema_version\":1,\"status\":\"root_required\",\"executor_uid\":{uid}}}"
        ));
        std::process::exit(1);
    }
    let command = match parse(&args) {
        Ok(command) => command,
        Err(reason) => {
            print_json(&format!(
                "{{\"schema_version\":1,\"status\":\"invalid_request\",\"executor_uid\":{uid},\"reason\":\"{reason}\"}}"
            ));
            std::process::exit(1);
        }
    };
    match execute(command) {
        Ok(output) => {
            print_json(&output);
        }
        Err((operation, error)) => {
            let (status, errno, reason) = match error {
                NetlinkError::Io(error) => ("io_error", error.raw_os_error(), "io"),
                NetlinkError::Timeout => ("timeout", None, "deadline"),
                NetlinkError::Malformed(reason) => ("invalid_response", None, reason),
            };
            let errno = errno.map_or_else(|| "null".into(), |value| value.to_string());
            print_json(&format!(
                "{{\"schema_version\":1,\"read_only\":false,\"operation\":\"{operation}\",\"status\":\"{status}\",\"errno\":{errno},\"reason\":\"{reason}\"}}"
            ));
            std::process::exit(1);
        }
    }
}

fn execute(command: Command) -> Result<String, (&'static str, NetlinkError)> {
    match command {
        Command::Get { ifindex, wiphy } => {
            let mut socket =
                Netlink::open(std::time::Duration::from_secs(3)).map_err(|error| ("get", error))?;
            let request =
                attribute(ATTR_IFINDEX, &ifindex.to_ne_bytes()).map_err(|error| ("get", error))?;
            let replies = socket
                .request_checked(GET_INTERFACE, &request, false, NEW_INTERFACE)
                .map_err(|error| ("get", error))?;
            if replies.len() != 1 {
                return Err(("get", NetlinkError::Malformed("response count")));
            }
            observe_interface(&replies[0], ifindex, wiphy).map_err(|error| ("get", error))
        }
        Command::NewAp {
            ifname,
            wiphy,
            mld_addr,
            link_id,
            dry_run,
        } => {
            let attrs = new_ap_attributes(&ifname, wiphy, mld_addr, link_id)
                .map_err(|error| ("new_ap", error))?;
            if dry_run {
                return Ok(dry_run_json("new_ap", NEW_INTERFACE, &attrs));
            }
            let mut socket = Netlink::open(std::time::Duration::from_secs(5))
                .map_err(|error| ("new_ap", error))?;
            socket
                .request_ack(NEW_INTERFACE, &attrs)
                .map_err(|error| ("new_ap", error))?;
            Ok(format!(
                "{{\"schema_version\":1,\"read_only\":false,\"operation\":\"new_ap\",\"status\":\"ok\",\"command\":{NEW_INTERFACE},\"ifname\":\"{ifname}\"}}"
            ))
        }
        Command::AddLink {
            ifindex,
            link_id,
            mld_addr,
            mac,
            freq,
            width,
            center,
            dry_run,
        } => {
            let attrs = add_link_attributes(ifindex, link_id, mld_addr, mac, freq, width, center)
                .map_err(|error| ("add_link", error))?;
            if dry_run {
                return Ok(dry_run_json("add_link", ADD_LINK, &attrs));
            }
            let mut socket = Netlink::open(std::time::Duration::from_secs(5))
                .map_err(|error| ("add_link", error))?;
            socket
                .request_ack(ADD_LINK, &attrs)
                .map_err(|error| ("add_link", error))?;
            Ok(format!(
                "{{\"schema_version\":1,\"read_only\":false,\"operation\":\"add_link\",\"status\":\"ok\",\"command\":{ADD_LINK},\"ifindex\":{ifindex},\"link_id\":{link_id}}}"
            ))
        }
        Command::DelLink { ifindex, link_id } => {
            let mut attrs = attribute(ATTR_IFINDEX, &ifindex.to_ne_bytes())
                .map_err(|error| ("del_link", error))?;
            attrs.extend(
                attribute(ATTR_MLO_LINK_ID, &[link_id]).map_err(|error| ("del_link", error))?,
            );
            let mut socket = Netlink::open(std::time::Duration::from_secs(5))
                .map_err(|error| ("del_link", error))?;
            socket
                .request_ack(REMOVE_LINK, &attrs)
                .map_err(|error| ("del_link", error))?;
            Ok(format!(
                "{{\"schema_version\":1,\"read_only\":false,\"operation\":\"del_link\",\"status\":\"ok\",\"command\":{REMOVE_LINK},\"ifindex\":{ifindex},\"link_id\":{link_id}}}"
            ))
        }
        Command::DelIface { ifindex } => {
            let attrs = attribute(ATTR_IFINDEX, &ifindex.to_ne_bytes())
                .map_err(|error| ("del_iface", error))?;
            let mut socket = Netlink::open(std::time::Duration::from_secs(5))
                .map_err(|error| ("del_iface", error))?;
            socket
                .request_ack(DEL_INTERFACE, &attrs)
                .map_err(|error| ("del_iface", error))?;
            Ok(format!(
                "{{\"schema_version\":1,\"read_only\":false,\"operation\":\"del_iface\",\"status\":\"ok\",\"command\":{DEL_INTERFACE},\"ifindex\":{ifindex}}}"
            ))
        }
    }
}

fn new_ap_attributes(
    ifname: &str,
    wiphy: u32,
    mld_addr: Option<[u8; 6]>,
    link_id: Option<u8>,
) -> Result<Vec<u8>, NetlinkError> {
    let mut attrs = attribute(ATTR_IFNAME, ifname.as_bytes())?;
    attrs.extend(attribute(ATTR_WIPHY, &wiphy.to_ne_bytes())?);
    attrs.extend(attribute(ATTR_IFTYPE, &IFTYPE_AP.to_ne_bytes())?);
    if let Some(address) = mld_addr {
        attrs.extend(attribute(ATTR_MLD_ADDR, &address)?);
    }
    if let Some(link) = link_id {
        attrs.extend(attribute(ATTR_MLO_LINK_ID, &[link])?);
    }
    Ok(attrs)
}

fn add_link_attributes(
    ifindex: u32,
    link_id: u8,
    mld_addr: Option<[u8; 6]>,
    mac: Option<[u8; 6]>,
    freq: Option<u32>,
    width: Option<u32>,
    center: Option<u32>,
) -> Result<Vec<u8>, NetlinkError> {
    let mut attrs = attribute(ATTR_IFINDEX, &ifindex.to_ne_bytes())?;
    attrs.extend(attribute(ATTR_MLO_LINK_ID, &[link_id])?);
    if let Some(address) = mld_addr {
        attrs.extend(attribute(ATTR_MLD_ADDR, &address)?);
    }
    if let Some(address) = mac {
        attrs.extend(attribute(ATTR_MAC, &address)?);
    }
    if let Some(value) = freq {
        attrs.extend(attribute(ATTR_WIPHY_FREQ, &value.to_ne_bytes())?);
    }
    if let Some(value) = width {
        attrs.extend(attribute(ATTR_CHANNEL_WIDTH, &value.to_ne_bytes())?);
    }
    if let Some(value) = center {
        attrs.extend(attribute(ATTR_CENTER_FREQ1, &value.to_ne_bytes())?);
    }
    Ok(attrs)
}

fn observe_interface(
    reply: &[u8],
    expected_index: u32,
    expected_phy: u32,
) -> Result<String, NetlinkError> {
    let attrs = attributes(reply)?;
    if u32_value(
        attributes(reply)?
            .iter()
            .find(|(kind, _)| *kind == ATTR_IFINDEX)
            .map(|(_, value)| *value)
            .ok_or(NetlinkError::Malformed("missing ifindex"))?,
    )? != expected_index
        || u32_value(
            attrs
                .iter()
                .find(|(kind, _)| *kind == ATTR_WIPHY)
                .map(|(_, value)| *value)
                .ok_or(NetlinkError::Malformed("missing wiphy"))?,
        )? != expected_phy
    {
        return Err(NetlinkError::Malformed("interface identity mismatch"));
    }
    let iftype = attrs
        .iter()
        .find(|(kind, _)| *kind == ATTR_IFTYPE)
        .map(|(_, value)| *value)
        .ok_or(NetlinkError::Malformed("missing interface type"))?;
    let iftype = u32_value(iftype)?;
    let mld_present = attrs
        .iter()
        .any(|(kind, value)| *kind == ATTR_MLD_ADDR && value.len() == 6);
    let mut links = Vec::new();
    if let Some((_, data)) = attrs.iter().find(|(kind, _)| *kind == ATTR_MLO_LINKS) {
        for (_, link) in attributes(data)? {
            let inner = attributes(link)?;
            let id = inner
                .iter()
                .find(|(kind, _)| *kind == ATTR_MLO_LINK_ID)
                .map(|(_, value)| *value)
                .ok_or(NetlinkError::Malformed("missing link id"))?;
            if id.len() != 1 || id[0] > 15 {
                return Err(NetlinkError::Malformed("invalid link id"));
            }
            let number = |kind: u16| -> Result<Option<u32>, NetlinkError> {
                inner
                    .iter()
                    .find(|(key, _)| *key == kind)
                    .map(|(_, value)| u32_value(value))
                    .transpose()
            };
            let mac_present = inner
                .iter()
                .any(|(kind, value)| *kind == ATTR_MAC && value.len() == 6);
            links.push(format!(
                "{{\"link_id\":{},\"link_mac_present\":{},\"frequency_mhz\":{},\"channel_width_enum\":{},\"center_frequency1_mhz\":{}}}",
                id[0],
                mac_present,
                optional(number(ATTR_WIPHY_FREQ)?),
                optional(number(ATTR_CHANNEL_WIDTH)?),
                optional(number(ATTR_CENTER_FREQ1)?)
            ));
        }
    }
    Ok(format!(
        "{{\"schema_version\":1,\"read_only\":true,\"operation\":\"get_interface\",\"status\":\"observed\",\"ifindex\":{expected_index},\"wiphy\":{expected_phy},\"iftype_enum\":{iftype},\"mld_addr_present\":{mld_present},\"mlo_links_present\":{},\"links\":[{}]}}",
        !links.is_empty(),
        links.join(",")
    ))
}

fn optional(value: Option<u32>) -> String {
    value.map_or_else(|| "null".into(), |value| value.to_string())
}

fn dry_run_json(operation: &str, command: u8, attrs: &[u8]) -> String {
    let inventory: Vec<_> = attributes(attrs)
        .unwrap_or_default()
        .iter()
        .map(|(kind, value)| format!("{{\"id\":{kind},\"length\":{}}}", value.len()))
        .collect();
    format!(
        "{{\"schema_version\":1,\"read_only\":true,\"operation\":\"{operation}\",\"status\":\"dry_run\",\"command\":{command},\"attributes\":[{}]}}",
        inventory.join(",")
    )
}

fn print_json(value: &str) {
    println!("{value}");
}

// --- parsing ---------------------------------------------------------------

fn parse(args: &[String]) -> Result<Command, &'static str> {
    let (head, rest) = args.split_first().ok_or("missing_operation")?;
    match head.as_str() {
        "get" => {
            if rest.len() != 2 {
                return Err("invalid_get_arguments");
            }
            Ok(Command::Get {
                ifindex: parse_u32(&rest[0], 1, 1_000_000)?,
                wiphy: parse_u32(&rest[1], 0, 1_000_000)?,
            })
        }
        "new-ap" => {
            let mut ifname = None;
            let mut wiphy = None;
            let mut mld_addr = None;
            let mut link_id = None;
            let mut dry_run = false;
            let mut index = 0;
            while index < rest.len() {
                match rest[index].as_str() {
                    "--ifname" => {
                        index += 1;
                        ifname = Some(parse_ifname(rest.get(index).ok_or("missing_ifname")?)?);
                    }
                    "--wiphy" => {
                        index += 1;
                        wiphy = Some(parse_u32(
                            rest.get(index).ok_or("missing_wiphy")?,
                            0,
                            1_000_000,
                        )?);
                    }
                    "--mld-addr" => {
                        index += 1;
                        mld_addr = Some(parse_mac(rest.get(index).ok_or("missing_mld_addr")?)?);
                    }
                    "--link-id" => {
                        index += 1;
                        link_id = Some(parse_u8(rest.get(index).ok_or("missing_link_id")?, 0, 15)?);
                    }
                    "--dry-run" => dry_run = true,
                    _ => return Err("unknown_argument"),
                }
                index += 1;
            }
            Ok(Command::NewAp {
                ifname: ifname.ok_or("missing_ifname")?,
                wiphy: wiphy.ok_or("missing_wiphy")?,
                mld_addr,
                link_id,
                dry_run,
            })
        }
        "add-link" => {
            let mut ifindex = None;
            let mut link_id = None;
            let mut mld_addr = None;
            let mut mac = None;
            let mut freq = None;
            let mut width = None;
            let mut center = None;
            let mut dry_run = false;
            let mut index = 0;
            while index < rest.len() {
                match rest[index].as_str() {
                    "--ifindex" => {
                        index += 1;
                        ifindex = Some(parse_u32(
                            rest.get(index).ok_or("missing_ifindex")?,
                            1,
                            1_000_000,
                        )?);
                    }
                    "--link-id" => {
                        index += 1;
                        link_id = Some(parse_u8(rest.get(index).ok_or("missing_link_id")?, 0, 15)?);
                    }
                    "--mld-addr" => {
                        index += 1;
                        mld_addr = Some(parse_mac(rest.get(index).ok_or("missing_mld_addr")?)?);
                    }
                    "--mac" => {
                        index += 1;
                        mac = Some(parse_mac(rest.get(index).ok_or("missing_mac")?)?);
                    }
                    "--freq" => {
                        index += 1;
                        freq = Some(parse_u32(
                            rest.get(index).ok_or("missing_freq")?,
                            2400,
                            6000,
                        )?);
                    }
                    "--width" => {
                        index += 1;
                        width = Some(parse_u32(rest.get(index).ok_or("missing_width")?, 0, 8)?);
                    }
                    "--center" => {
                        index += 1;
                        center = Some(parse_u32(
                            rest.get(index).ok_or("missing_center")?,
                            2400,
                            6000,
                        )?);
                    }
                    "--dry-run" => dry_run = true,
                    _ => return Err("unknown_argument"),
                }
                index += 1;
            }
            Ok(Command::AddLink {
                ifindex: ifindex.ok_or("missing_ifindex")?,
                link_id: link_id.ok_or("missing_link_id")?,
                mld_addr,
                mac,
                freq,
                width,
                center,
                dry_run,
            })
        }
        "del-link" => {
            if rest.len() != 4 || rest[0] != "--ifindex" || rest[2] != "--link-id" {
                return Err("invalid_del_link_arguments");
            }
            Ok(Command::DelLink {
                ifindex: parse_u32(&rest[1], 1, 1_000_000)?,
                link_id: parse_u8(&rest[3], 0, 15)?,
            })
        }
        "del-iface" => {
            if rest.len() != 2 || rest[0] != "--ifindex" {
                return Err("invalid_del_iface_arguments");
            }
            Ok(Command::DelIface {
                ifindex: parse_u32(&rest[1], 1, 1_000_000)?,
            })
        }
        _ => Err("unknown_operation"),
    }
}

fn parse_u32(value: &str, min: u32, max: u32) -> Result<u32, &'static str> {
    if value.is_empty() || !value.bytes().all(|byte| byte.is_ascii_digit()) {
        return Err("invalid_number");
    }
    let parsed: u32 = value.parse().map_err(|_| "invalid_number")?;
    if parsed < min || parsed > max {
        return Err("number_out_of_range");
    }
    Ok(parsed)
}

fn parse_u8(value: &str, min: u8, max: u8) -> Result<u8, &'static str> {
    let parsed = parse_u32(value, u32::from(min), u32::from(max))?;
    u8::try_from(parsed).map_err(|_| "invalid_number")
}

fn parse_ifname(value: &str) -> Result<String, &'static str> {
    if value.is_empty() || value.len() > 15 {
        return Err("invalid_ifname");
    }
    if !value
        .bytes()
        .all(|byte| byte.is_ascii_lowercase() || byte.is_ascii_digit() || byte == b'_')
    {
        return Err("invalid_ifname");
    }
    Ok(value.to_owned())
}

fn parse_mac(value: &str) -> Result<[u8; 6], &'static str> {
    let parts: Vec<&str> = value.split(':').collect();
    if parts.len() != 6 {
        return Err("invalid_mac");
    }
    let mut result = [0u8; 6];
    for (index, part) in parts.iter().enumerate() {
        if part.len() != 2 || !part.bytes().all(|byte| byte.is_ascii_hexdigit()) {
            return Err("invalid_mac");
        }
        result[index] = u8::from_str_radix(part, 16).map_err(|_| "invalid_mac")?;
    }
    if result[0] & 1 != 0 || result.iter().all(|byte| *byte == 0) {
        return Err("invalid_mac");
    }
    Ok(result)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::netlink::build_request;

    fn args(values: &[&str]) -> Vec<String> {
        values.iter().map(|value| (*value).to_owned()).collect()
    }

    #[test]
    fn parses_fixed_new_ap_and_dry_run() {
        let command = parse(&args(&[
            "new-ap",
            "--ifname",
            "hmlo1",
            "--wiphy",
            "11",
            "--mld-addr",
            "02:11:22:33:44:55",
            "--link-id",
            "1",
            "--dry-run",
        ]))
        .expect("command");
        match command {
            Command::NewAp {
                ifname,
                wiphy,
                mld_addr,
                link_id,
                dry_run,
            } => {
                assert_eq!(ifname, "hmlo1");
                assert_eq!(wiphy, 11);
                assert_eq!(mld_addr, Some([2, 17, 34, 51, 68, 85]));
                assert_eq!(link_id, Some(1));
                assert!(dry_run);
            }
            _ => panic!("unexpected command"),
        }
    }

    #[test]
    fn rejects_arbitrary_names_and_bad_addresses() {
        for bad in [
            args(&["new-ap", "--ifname", "a b", "--wiphy", "11"]),
            args(&["new-ap", "--ifname", "Upper", "--wiphy", "11"]),
            args(&[
                "new-ap",
                "--ifname",
                "hmlo1",
                "--wiphy",
                "11",
                "--mld-addr",
                "01:11:22:33:44:55",
            ]),
            args(&[
                "add-link",
                "--ifindex",
                "12",
                "--link-id",
                "2",
                "--freq",
                "7000",
            ]),
            args(&["add-link", "--ifindex", "12", "--link-id", "16"]),
            args(&[
                "add-link",
                "--ifindex",
                "12",
                "--link-id",
                "2",
                "--mac",
                "zz:11:22:33:44:55",
            ]),
        ] {
            assert!(parse(&bad).is_err());
        }
    }

    #[test]
    fn dry_run_attributes_include_only_requested_fields() {
        let attrs = add_link_attributes(
            12,
            1,
            Some([2, 17, 34, 51, 68, 85]),
            Some([2, 1, 2, 3, 4, 5]),
            Some(5745),
            Some(3),
            Some(5775),
        )
        .expect("attributes");
        let inventory: Vec<_> = attributes(&attrs)
            .expect("parse")
            .iter()
            .map(|(id, value)| (*id, value.len()))
            .collect();
        assert!(inventory.contains(&(ATTR_IFINDEX, 4)));
        assert!(inventory.contains(&(ATTR_MLO_LINK_ID, 1)));
        assert!(inventory.contains(&(ATTR_MLD_ADDR, 6)));
        assert!(inventory.contains(&(ATTR_MAC, 6)));
        assert!(inventory.contains(&(ATTR_WIPHY_FREQ, 4)));
        assert!(inventory.contains(&(ATTR_CHANNEL_WIDTH, 4)));
        assert!(inventory.contains(&(ATTR_CENTER_FREQ1, 4)));
        let text = dry_run_json("add_link", ADD_LINK, &attrs);
        assert!(text.contains("\"status\":\"dry_run\""));
        assert!(text.contains("\"command\":148"));
    }

    #[test]
    fn request_header_has_length_family_flags_and_command() {
        let attrs = attribute(ATTR_IFINDEX, &12u32.to_ne_bytes()).expect("attribute");
        let message = build_request(0x12, ADD_LINK, 1 | 4, 7, &attrs).expect("request");
        assert_eq!(
            u32_value(&message[0..4]).expect("length"),
            message.len() as u32
        );
        assert_eq!(u16::from_ne_bytes([message[4], message[5]]), 0x12);
        assert_eq!(u16::from_ne_bytes([message[6], message[7]]), 5);
        assert_eq!(u32_value(&message[8..12]).expect("sequence"), 7);
        assert_eq!(message[16], ADD_LINK);
        assert_eq!(message[17], 1);
    }

    #[test]
    fn optional_numbers_render_as_null_or_decimal() {
        assert_eq!(optional(None), "null");
        assert_eq!(optional(Some(5180)), "5180");
    }
}
