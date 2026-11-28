//! Read-only `nl80211` wiphy metadata. No interface or link commands are sent.
//! 中文：只读 `nl80211` wiphy 元数据查询，不发送任何接口或链路修改命令。

use std::collections::BTreeMap;
use std::time::Duration;

use crate::domain::mlo_experiment::MloPhyObservation;

use super::netlink::{Netlink, NetlinkError, attribute, attributes, u32_value};

// Stable Linux nl80211 UAPI, not vendor command numbers.
const CMD_GET_WIPHY: u8 = 1;
const CMD_NEW_WIPHY: u8 = 3;
const CMD_ADD_LINK: u32 = 148;
const CMD_REMOVE_LINK: u32 = 149;
const ATTR_WIPHY: u16 = 1;
const ATTR_WIPHY_NAME: u16 = 2;
const ATTR_GENERATION: u16 = 46;
const ATTR_SUPPORTED_COMMANDS: u16 = 50;
const ATTR_SPLIT_WIPHY_DUMP: u16 = 174;
const ATTR_MLO_SUPPORT: u16 = 315;
const MAX_PHYS: usize = 32;

/// Complete one bounded split wiphy dump and retain only prerequisite metadata.
/// The caller must already have verified local Root execution.
pub(crate) fn query() -> Result<Vec<MloPhyObservation>, NetlinkError> {
    let mut netlink = Netlink::open(Duration::from_secs(4))?;
    let request = attribute(ATTR_SPLIT_WIPHY_DUMP, &[])?;
    let fragments = netlink.request_checked(CMD_GET_WIPHY, &request, true, CMD_NEW_WIPHY)?;
    parse_fragments(&fragments)
}

#[derive(Default)]
struct WiphyFragments {
    name: Option<Vec<u8>>,
    generation: Option<u32>,
    mlo_support: bool,
    commands_seen: bool,
    commands: BTreeMap<u16, u32>,
}

fn consistent<T: PartialEq>(current: &mut Option<T>, incoming: T) -> Result<(), NetlinkError> {
    if current.as_ref().is_some_and(|previous| previous != &incoming) {
        return Err(NetlinkError::Malformed("inconsistent wiphy metadata"));
    }
    *current = Some(incoming);
    Ok(())
}

fn parse_fragments(fragments: &[Vec<u8>]) -> Result<Vec<MloPhyObservation>, NetlinkError> {
    let mut phys: BTreeMap<u32, WiphyFragments> = BTreeMap::new();
    let mut dump_generation = None;
    for fragment in fragments {
        let attrs = attributes(fragment)?;
        let mut index = None;
        for (kind, value) in &attrs {
            if *kind == ATTR_WIPHY {
                consistent(&mut index, u32_value(value)?)?;
            }
        }
        let index = index.ok_or(NetlinkError::Malformed("missing wiphy index"))?;
        let phy = phys.entry(index).or_default();
        for (kind, value) in attrs {
            match kind {
                ATTR_WIPHY_NAME => {
                    if value.len() < 2
                        || value.len() > 64
                        || value.last() != Some(&0)
                        || value[..value.len() - 1].contains(&0)
                    {
                        return Err(NetlinkError::Malformed("invalid wiphy name"));
                    }
                    consistent(&mut phy.name, value.to_vec())?;
                }
                ATTR_GENERATION => {
                    let generation = u32_value(value)?;
                    consistent(&mut phy.generation, generation)?;
                    consistent(&mut dump_generation, generation)?;
                }
                ATTR_MLO_SUPPORT => {
                    if !value.is_empty() {
                        return Err(NetlinkError::Malformed("invalid MLO flag"));
                    }
                    phy.mlo_support = true;
                }
                ATTR_SUPPORTED_COMMANDS => merge_commands(phy, value)?,
                _ => {}
            }
        }
        if phys.len() > MAX_PHYS {
            return Err(NetlinkError::Malformed("wiphy count limit"));
        }
    }
    if phys.is_empty() {
        return Err(NetlinkError::Malformed("empty wiphy dump"));
    }
    phys.into_iter()
        .map(|(index, phy)| {
            // Absence of an entire list is unknown, not an empty advertised list.
            if !phy.commands_seen {
                return Err(NetlinkError::Malformed("missing supported commands"));
            }
            Ok(MloPhyObservation {
                index,
                mlo_support: phy.mlo_support,
                add_link_command: phy.commands.values().any(|command| *command == CMD_ADD_LINK),
                remove_link_command: phy.commands.values().any(|command| *command == CMD_REMOVE_LINK),
            })
        })
        .collect()
}

fn merge_commands(phy: &mut WiphyFragments, bytes: &[u8]) -> Result<(), NetlinkError> {
    for (index, value) in attributes(bytes)? {
        let command = u32_value(value)?;
        if phy
            .commands
            .get(&index)
            .is_some_and(|previous| *previous != command)
        {
            return Err(NetlinkError::Malformed("conflicting command entry"));
        }
        phy.commands.insert(index, command);
    }
    phy.commands_seen = true;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(kind: u16, bytes: &[u8]) -> Vec<u8> {
        attribute(kind, bytes).expect("fixture attribute")
    }

    fn fragment(index: u32, attrs: &[Vec<u8>]) -> Vec<u8> {
        let mut bytes = entry(ATTR_WIPHY, &index.to_ne_bytes());
        for attr in attrs {
            bytes.extend(attr);
        }
        bytes
    }

    fn commands(values: &[(u16, u32)]) -> Vec<u8> {
        entry(
            ATTR_SUPPORTED_COMMANDS,
            &values
                .iter()
                .flat_map(|(index, command)| entry(*index, &command.to_ne_bytes()))
                .collect::<Vec<_>>(),
        )
    }

    #[test]
    #[cfg(target_endian = "little")]
    fn captured_phy120_projection_retains_independent_mlo_flag_and_command_list() {
        // Fixture retains only captured public capability attributes. No MAC/SSID.
        let fragments: Vec<Vec<u8>> = include_str!("../../tests/fixtures/phy120-wiphy-mlo.hex")
            .lines()
            .filter(|line| !line.is_empty() && !line.starts_with('#'))
            .map(|line| {
                line.as_bytes()
                    .chunks_exact(2)
                    .map(|pair| {
                        u8::from_str_radix(std::str::from_utf8(pair).expect("hex"), 16).expect("hex byte")
                    })
                    .collect()
            })
            .collect();
        let result = parse_fragments(&fragments).expect("captured split projection");
        assert_eq!(result.len(), 1);
        assert_eq!(
            result[0],
            MloPhyObservation {
                index: 0,
                mlo_support: true,
                add_link_command: false,
                remove_link_command: false,
            }
        );
    }

    #[test]
    fn fragments_merge_by_phy_and_never_mix_different_radios() {
        let data = [
            fragment(9, &[commands(&[(1, CMD_ADD_LINK)])]),
            fragment(2, &[entry(ATTR_MLO_SUPPORT, &[]), commands(&[])]),
            fragment(9, &[commands(&[(2, CMD_REMOVE_LINK)])]),
        ];
        let result = parse_fragments(&data).expect("split radios");
        assert_eq!(
            result[0],
            MloPhyObservation {
                index: 2,
                mlo_support: true,
                add_link_command: false,
                remove_link_command: false
            }
        );
        assert_eq!(
            result[1],
            MloPhyObservation {
                index: 9,
                mlo_support: false,
                add_link_command: true,
                remove_link_command: true
            }
        );
    }

    #[test]
    fn repeated_metadata_must_agree_even_after_mlo_flag_was_observed() {
        let baseline = fragment(
            0,
            &[
                commands(&[(1, 7)]),
                entry(ATTR_MLO_SUPPORT, &[]),
                entry(ATTR_GENERATION, &7u32.to_ne_bytes()),
                entry(ATTR_WIPHY_NAME, b"phy0\0"),
            ],
        );
        let repeated = fragment(
            0,
            &[
                commands(&[(1, 7)]),
                entry(ATTR_GENERATION, &7u32.to_ne_bytes()),
                entry(ATTR_WIPHY_NAME, b"phy0\0"),
            ],
        );
        assert!(parse_fragments(&[baseline.clone(), repeated]).is_ok());
        for conflicting in [
            fragment(0, &[commands(&[(1, 148)])]),
            fragment(0, &[entry(ATTR_GENERATION, &8u32.to_ne_bytes())]),
            fragment(0, &[entry(ATTR_WIPHY_NAME, b"phy1\0")]),
            fragment(1, &[entry(ATTR_GENERATION, &8u32.to_ne_bytes()), commands(&[])]),
        ] {
            assert!(parse_fragments(&[baseline.clone(), conflicting]).is_err());
        }
    }

    #[test]
    fn truncated_or_missing_metadata_cannot_become_negative_capability() {
        let valid = fragment(0, &[commands(&[(1, 7)])]);
        for invalid in [
            vec![1],
            Vec::new(),
            entry(ATTR_MLO_SUPPORT, &[]),
            fragment(0, &[]),
            fragment(0, &[commands(&[(1, 7)]), entry(ATTR_MLO_SUPPORT, &[1])]),
            fragment(0, &[entry(ATTR_SUPPORTED_COMMANDS, &[8, 0, 1, 0, 7])]),
            fragment(0, &[entry(ATTR_SUPPORTED_COMMANDS, &entry(1, &[7]))]),
            fragment(0, &[entry(ATTR_WIPHY, &1u32.to_ne_bytes())]),
            fragment(0, &[commands(&[]), entry(ATTR_GENERATION, &[1])]),
            fragment(0, &[commands(&[]), entry(ATTR_WIPHY_NAME, b"phy0")]),
            fragment(0, &[commands(&[]), entry(ATTR_WIPHY_NAME, b"phy\0x\0")]),
        ] {
            assert!(parse_fragments(&[invalid]).is_err());
        }
        for length in 1..valid.len() {
            assert!(parse_fragments(&[valid[..length].to_vec()]).is_err());
        }
        assert!(parse_fragments(&[]).is_err());
    }

    #[test]
    fn attr316_is_not_mlo_and_radio_count_is_bounded() {
        let data = [fragment(0, &[commands(&[]), entry(316, &5u16.to_ne_bytes())])];
        assert!(!parse_fragments(&data).expect("unrelated AKM attribute")[0].mlo_support);
        let excess = (0..=u32::try_from(MAX_PHYS).expect("small bound"))
            .map(|index| fragment(index, &[commands(&[])]))
            .collect::<Vec<_>>();
        assert!(parse_fragments(&excess).is_err());
    }
}
