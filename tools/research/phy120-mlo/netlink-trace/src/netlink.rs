//! Decode only reviewed structural fields. Raw datagrams never leave memory.

use std::collections::BTreeMap;

pub type Result<T> = std::result::Result<T, &'static str>;

fn u16_at(data: &[u8], at: usize) -> Result<u16> {
    Ok(u16::from_ne_bytes(
        data.get(at..at + 2)
            .ok_or("short_u16")?
            .try_into()
            .map_err(|_| "short_u16")?,
    ))
}

pub fn u32_at(data: &[u8], at: usize) -> Result<u32> {
    Ok(u32::from_ne_bytes(
        data.get(at..at + 4)
            .ok_or("short_u32")?
            .try_into()
            .map_err(|_| "short_u32")?,
    ))
}

fn align(length: usize) -> Result<usize> {
    length
        .checked_add(3)
        .map(|n| n & !3)
        .ok_or("length_overflow")
}

fn attrs(mut data: &[u8]) -> Result<Vec<(u16, &[u8])>> {
    let mut result = Vec::new();
    while !data.is_empty() {
        let length = usize::from(u16_at(data, 0)?);
        if length < 4 || length > data.len() {
            return Err("invalid_attribute_length");
        }
        let kind = u16_at(data, 2)? & 0x3fff;
        result.push((kind, &data[4..length]));
        let padded = align(length)?;
        if length == data.len() {
            break;
        }
        data = data.get(padded..).ok_or("short_attribute_padding")?;
    }
    Ok(result)
}

fn number(value: Option<u32>) -> String {
    value.map_or_else(|| "null".to_owned(), |n| n.to_string())
}

#[derive(Clone, Debug, Default, PartialEq)]
struct Radio {
    ifindex: Option<u32>,
    link_id: Option<u32>,
    frequency: Option<u32>,
    width: Option<u32>,
    center1: Option<u32>,
    center2: Option<u32>,
}

impl Radio {
    fn parse(data: &[u8]) -> Result<Self> {
        let mut result = Self::default();
        for (kind, value) in attrs(data)? {
            let target = match kind {
                3 => &mut result.ifindex,
                38 => &mut result.frequency,
                159 => &mut result.width,
                160 => &mut result.center1,
                161 => &mut result.center2,
                313 => &mut result.link_id,
                _ => continue,
            };
            if target.is_some() {
                return Err("duplicate_radio_attribute");
            }
            let numeric = if kind == 313 {
                if value.len() != 1 || value[0] > 15 {
                    return Err("invalid_link_id");
                }
                u32::from(value[0])
            } else {
                if value.len() != 4 {
                    return Err("invalid_numeric_attribute");
                }
                u32_at(value, 0)?
            };
            *target = Some(numeric);
        }
        Ok(result)
    }

    fn json(&self, expected: u32) -> String {
        format!(
            "\"ifindex\":{},\"expected_ifindex_match\":{},\"link_id\":{},\"frequency_mhz\":{},\"width_enum\":{},\"center1_mhz\":{},\"center2_mhz\":{}",
            number(self.ifindex),
            self.ifindex == Some(expected),
            number(self.link_id),
            number(self.frequency),
            number(self.width),
            number(self.center1),
            number(self.center2)
        )
    }
}

#[derive(Clone)]
struct Request {
    command: u8,
    radio: Radio,
}

pub struct Decoder {
    pub family: Option<u16>,
    expected_ifindex: u32,
    requests: BTreeMap<(i32, u32), Request>,
}

impl Decoder {
    pub fn new(expected_ifindex: u32) -> Self {
        Self {
            family: None,
            expected_ifindex,
            requests: BTreeMap::new(),
        }
    }

    pub fn close_fd(&mut self, fd: i32) {
        self.requests.retain(|(socket, _), _| *socket != fd);
    }

    pub fn datagram(&mut self, fd: i32, incoming: bool, mut bytes: &[u8]) -> Result<Vec<String>> {
        let mut events = Vec::new();
        while !bytes.is_empty() {
            let length = u32_at(bytes, 0)? as usize;
            if length < 16 || length > bytes.len() {
                return Err("invalid_message_length");
            }
            let kind = u16_at(bytes, 4)?;
            let flags = u16_at(bytes, 6)?;
            let seq = u32_at(bytes, 8)?;
            let payload = &bytes[16..length];
            if incoming && kind == 16 {
                if payload.len() < 4 {
                    return Err("short_control_header");
                }
                let mut name_matches = false;
                let mut family = None;
                for (attribute, value) in attrs(&payload[4..])? {
                    if attribute == 1 {
                        if value.len() != 2 || family.is_some() {
                            return Err("invalid_family_id");
                        }
                        family = Some(u16_at(value, 0)?);
                    } else if attribute == 2 {
                        name_matches = value == b"nl80211\0";
                    }
                }
                if name_matches {
                    let family = family.filter(|id| *id > 16).ok_or("missing_family_id")?;
                    if self.family.is_some_and(|old| old != family) {
                        return Err("family_changed");
                    }
                    self.family = Some(family);
                    events.push(format!(
                        "{{\"event\":\"family_observed\",\"family_id\":{family}}}"
                    ));
                }
            } else if incoming && kind == 2 {
                if let Some(ack) = self.ack(fd, seq, flags, payload)? {
                    events.push(ack);
                }
            } else if Some(kind) == self.family {
                let command = *payload.first().ok_or("short_generic_header")?;
                if payload.len() < 4 {
                    return Err("short_generic_header");
                }
                if matches!(command, 14 | 15 | 16 | 33 | 34 | 35 | 148 | 149) {
                    let radio = Radio::parse(&payload[4..])?;
                    events.push(format!("{{\"event\":\"{}\",\"fd\":{fd},\"seq\":{seq},\"command\":{command},\"family_id\":{kind},\"nl_flags\":{flags},{}}}",
                        if incoming { "nl80211_received" } else { "nl80211_send_attempt" }, radio.json(self.expected_ifindex)));
                    if !incoming {
                        if self.requests.len() >= 128 {
                            return Err("pending_request_limit");
                        }
                        if self
                            .requests
                            .insert((fd, seq), Request { command, radio })
                            .is_some()
                        {
                            return Err("duplicate_pending_sequence");
                        }
                    }
                }
            }
            if length == bytes.len() {
                break;
            }
            bytes = bytes.get(align(length)?..).ok_or("short_message_padding")?;
        }
        Ok(events)
    }

    fn ack(&mut self, fd: i32, seq: u32, flags: u16, payload: &[u8]) -> Result<Option<String>> {
        if payload.len() < 20 {
            return Err("short_error_message");
        }
        let error = u32_at(payload, 0)? as i32;
        let original_length = u32_at(payload, 4)? as usize;
        let original_type = u16_at(payload, 8)?;
        let original_seq = u32_at(payload, 12)?;
        if original_length < 16 || original_seq != seq {
            return Err("invalid_ack_identity");
        }
        if Some(original_type) != self.family {
            return Ok(None);
        }
        let Some(request) = self.requests.get(&(fd, seq)).cloned() else {
            return Ok(None);
        };
        let mut text_present = false;
        let mut offset = None;
        let mut missing_type = None;
        let mut missing_nest = None;
        if flags & 0x200 != 0 {
            let start = if error == 0 || flags & 0x100 != 0 {
                20
            } else {
                align(
                    original_length
                        .checked_add(4)
                        .ok_or("ack_length_overflow")?,
                )?
            };
            for (kind, value) in attrs(payload.get(start..).ok_or("short_ack_echo")?)? {
                if kind == 1 {
                    if text_present || value.is_empty() || value.last() != Some(&0) {
                        return Err("invalid_ext_ack_text");
                    }
                    text_present = true; // Never format or return the text itself.
                } else if matches!(kind, 2 | 5 | 6) {
                    let target = match kind {
                        2 => &mut offset,
                        5 => &mut missing_type,
                        _ => &mut missing_nest,
                    };
                    if target.is_some() || value.len() != 4 {
                        return Err("invalid_ext_ack_numeric");
                    }
                    *target = Some(u32_at(value, 0)?);
                }
            }
        }
        self.requests.remove(&(fd, seq));
        Ok(Some(format!(
            "{{\"event\":\"netlink_ack\",\"fd\":{fd},\"seq\":{seq},\"command\":{},\"error\":{error},\"ack_tlvs\":{},\"request_capped\":{},\"ext_ack_message_present\":{text_present},\"ext_ack_message_redacted\":{text_present},\"ext_ack_offset\":{},\"ext_ack_missing_type\":{},\"ext_ack_missing_nest\":{},{}}}",
            request.command,
            flags & 0x200 != 0,
            flags & 0x100 != 0,
            number(offset),
            number(missing_type),
            number(missing_nest),
            request.radio.json(self.expected_ifindex)
        )))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn attr(kind: u16, data: &[u8]) -> Vec<u8> {
        let mut out = Vec::from(((data.len() + 4) as u16).to_ne_bytes());
        out.extend(kind.to_ne_bytes());
        out.extend(data);
        out.resize((out.len() + 3) & !3, 0);
        out
    }
    fn message(kind: u16, flags: u16, seq: u32, payload: &[u8]) -> Vec<u8> {
        let mut out = Vec::from(((payload.len() + 16) as u32).to_ne_bytes());
        out.extend(kind.to_ne_bytes());
        out.extend(flags.to_ne_bytes());
        out.extend(seq.to_ne_bytes());
        out.extend(0_u32.to_ne_bytes());
        out.extend(payload);
        out
    }
    fn request() -> Vec<u8> {
        let mut payload = vec![15, 1, 0, 0];
        payload.extend(attr(3, &41_u32.to_ne_bytes()));
        payload.extend(attr(313, &[1]));
        payload.extend(attr(38, &5745_u32.to_ne_bytes()));
        payload.extend(attr(52, b"PRIVATE_SSID"));
        payload.extend(attr(6, &[1, 2, 3, 4, 5, 6]));
        message(40, 5, 7, &payload)
    }
    fn decoder() -> Decoder {
        let mut d = Decoder::new(41);
        d.family = Some(40);
        d
    }

    #[test]
    fn start_ap_retains_only_numeric_identity() {
        let output = decoder().datagram(4, false, &request()).unwrap().join("");
        assert!(output.contains("\"command\":15"));
        assert!(output.contains("\"link_id\":1"));
        assert!(output.contains("\"frequency_mhz\":5745"));
        assert!(!output.contains("PRIVATE"));
    }
    #[test]
    fn capped_ext_ack_is_correlated_and_text_redacted() {
        let mut d = decoder();
        let original = request();
        d.datagram(4, false, &original).unwrap();
        let mut payload = Vec::from((-114_i32).to_ne_bytes());
        payload.extend(&original[..16]);
        payload.extend(attr(1, b"secret SSID and key\0"));
        payload.extend(attr(2, &40_u32.to_ne_bytes()));
        let out = d
            .datagram(4, true, &message(2, 0x300, 7, &payload))
            .unwrap()
            .join("");
        assert!(out.contains("\"error\":-114"));
        assert!(out.contains("\"ext_ack_offset\":40"));
        assert!(out.contains("\"ext_ack_message_present\":true"));
        assert!(!out.contains("secret"));
    }
    #[test]
    fn uncapped_error_echo_is_skipped_before_ext_ack() {
        let mut d = decoder();
        let original = request();
        d.datagram(4, false, &original).unwrap();
        let mut payload = Vec::from((-22_i32).to_ne_bytes());
        payload.extend(&original);
        payload.extend(attr(5, &313_u32.to_ne_bytes()));
        let out = d
            .datagram(4, true, &message(2, 0x200, 7, &payload))
            .unwrap()
            .join("");
        assert!(out.contains("\"ext_ack_missing_type\":313"));
        assert!(!out.contains("PRIVATE"));
    }
    #[test]
    fn ack_from_other_fd_or_sequence_is_not_attributed() {
        let mut d = decoder();
        let original = request();
        d.datagram(4, false, &original).unwrap();
        let mut payload = Vec::from(0_i32.to_ne_bytes());
        payload.extend(&original[..16]);
        assert!(
            d.datagram(5, true, &message(2, 0, 7, &payload))
                .unwrap()
                .is_empty()
        );
        assert!(d.datagram(4, true, &message(2, 0, 8, &payload)).is_err());
        d.close_fd(4);
        assert!(
            d.datagram(4, true, &message(2, 0, 7, &payload))
                .unwrap()
                .is_empty()
        );
    }
    #[test]
    fn malformed_or_duplicate_numeric_attributes_are_rejected() {
        for values in [vec![1, 2], vec![]] {
            assert!(Radio::parse(&attr(313, &values)).is_err());
        }
        assert!(Radio::parse(&attr(313, &[16])).is_err());
        let mut duplicate = attr(3, &1_u32.to_ne_bytes());
        duplicate.extend(&duplicate.clone());
        assert!(Radio::parse(&duplicate).is_err());
        for length in 0..request().len() {
            assert!(decoder().datagram(4, false, &request()[..length]).is_err() || length == 0);
        }
    }
    #[test]
    fn family_discovery_requires_exact_name_and_valid_numeric_id() {
        let mut d = Decoder::new(41);
        let mut payload = vec![1, 2, 0, 0];
        payload.extend(attr(1, &40_u16.to_ne_bytes()));
        payload.extend(attr(2, b"nl80211\0"));
        assert_eq!(
            d.datagram(4, true, &message(16, 0, 1, &payload))
                .unwrap()
                .len(),
            1
        );
        assert_eq!(d.family, Some(40));
    }
}
