//! Bounded generic-netlink transport. This module knows no vendor ABI.

use std::io;
use std::mem;
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
use std::time::{Duration, Instant};

const HEADER_LEN: usize = 16;
const GENERIC_HEADER_LEN: usize = 4;
const NLM_F_REQUEST: u16 = 1;
const NLM_F_ACK: u16 = 4;
const NLM_F_DUMP: u16 = 0x300;
const NLM_F_DUMP_INTR: u16 = 0x10;
const NLMSG_ERROR: u16 = 2;
const NLMSG_DONE: u16 = 3;
const GENL_ID_CTRL: u16 = 0x10;
const CTRL_CMD_GETFAMILY: u8 = 3;
const CTRL_ATTR_FAMILY_ID: u16 = 1;
const CTRL_ATTR_FAMILY_NAME: u16 = 2;
const MAX_RESPONSE_BYTES: usize = 1_048_576;

#[derive(Debug)]
pub(crate) enum NetlinkError {
    Io(io::Error),
    Malformed(&'static str),
    Timeout,
}

impl From<io::Error> for NetlinkError {
    fn from(value: io::Error) -> Self {
        Self::Io(value)
    }
}

pub(crate) fn align(length: usize) -> usize {
    (length + 3) & !3
}

pub(crate) fn u32_value(bytes: &[u8]) -> Result<u32, NetlinkError> {
    let value = bytes
        .try_into()
        .map_err(|_| NetlinkError::Malformed("u32 length"))?;
    Ok(u32::from_ne_bytes(value))
}

pub(crate) fn attributes(mut bytes: &[u8]) -> Result<Vec<(u16, &[u8])>, NetlinkError> {
    let mut result = Vec::new();
    while !bytes.is_empty() {
        if bytes.len() < 4 {
            return Err(NetlinkError::Malformed("attribute header"));
        }
        let length = usize::from(u16::from_ne_bytes([bytes[0], bytes[1]]));
        if length < 4 || length > bytes.len() {
            return Err(NetlinkError::Malformed("attribute length"));
        }
        let kind = u16::from_ne_bytes([bytes[2], bytes[3]]) & 0x3fff;
        result.push((kind, &bytes[4..length]));
        // The final attribute can omit alignment padding, but cannot be truncated.
        if length == bytes.len() {
            break;
        }
        bytes = bytes
            .get(align(length)..)
            .ok_or(NetlinkError::Malformed("attribute padding"))?;
    }
    Ok(result)
}

pub(crate) fn attribute(kind: u16, bytes: &[u8]) -> Result<Vec<u8>, NetlinkError> {
    let length = u16::try_from(bytes.len() + 4)
        .map_err(|_| NetlinkError::Malformed("request attribute too large"))?;
    let mut result = Vec::from(length.to_ne_bytes());
    result.extend(kind.to_ne_bytes());
    result.extend(bytes);
    result.resize(align(result.len()), 0);
    Ok(result)
}

pub(crate) fn find<'a>(attrs: &[(u16, &'a [u8])], kind: u16) -> Option<&'a [u8]> {
    attrs
        .iter()
        .find(|(key, _)| *key == kind)
        .map(|(_, value)| *value)
}

/// Owns the socket and one absolute deadline for the complete collection.
pub(crate) struct Netlink {
    socket: OwnedFd,
    sequence: u32,
    deadline: Instant,
    pub(crate) family: u16,
}

impl Netlink {
    pub(crate) fn open(budget: Duration) -> Result<Self, NetlinkError> {
        // SAFETY: socket has no pointer arguments; successful ownership is transferred once.
        let raw = unsafe {
            libc::socket(
                libc::AF_NETLINK,
                libc::SOCK_RAW | libc::SOCK_CLOEXEC,
                libc::NETLINK_GENERIC,
            )
        };
        if raw < 0 {
            return Err(io::Error::last_os_error().into());
        }
        // SAFETY: raw is a new, valid descriptor exclusively owned by this instance.
        let socket = unsafe { OwnedFd::from_raw_fd(raw) };
        let mut transport = Self {
            socket,
            sequence: 0,
            deadline: Instant::now() + budget,
            family: 0,
        };
        let request = attribute(CTRL_ATTR_FAMILY_NAME, b"nl80211\0")?;
        let replies =
            transport.exchange(GENL_ID_CTRL, CTRL_CMD_GETFAMILY, &request, false, Some(1))?;
        let reply = replies
            .first()
            .ok_or(NetlinkError::Malformed("missing family response"))?;
        let attrs = attributes(reply)?;
        let id = find(&attrs, CTRL_ATTR_FAMILY_ID)
            .ok_or(NetlinkError::Malformed("missing family ID"))?;
        transport.family = u16::from_ne_bytes(
            id.try_into()
                .map_err(|_| NetlinkError::Malformed("family ID length"))?,
        );
        Ok(transport)
    }

    /// Issue one fixed write command and require a successful kernel ACK.
    pub(crate) fn request_ack(&mut self, command: u8, attrs: &[u8]) -> Result<(), NetlinkError> {
        self.sequence = self.sequence.wrapping_add(1);
        let message = build_request(
            self.family,
            command,
            NLM_F_REQUEST | NLM_F_ACK,
            self.sequence,
            attrs,
        )?;
        self.send(&message)?;
        loop {
            let buffer = self.receive()?;
            let mut offset = 0;
            while offset < buffer.len() {
                let header = buffer
                    .get(offset..offset + HEADER_LEN)
                    .ok_or(NetlinkError::Malformed("message header"))?;
                let length = usize::try_from(u32_value(&header[..4])?)
                    .map_err(|_| NetlinkError::Malformed("message size"))?;
                if length < HEADER_LEN {
                    return Err(NetlinkError::Malformed("message size"));
                }
                let message = buffer
                    .get(offset..offset + length)
                    .ok_or(NetlinkError::Malformed("truncated message"))?;
                offset += align(length);
                if u32_value(&header[8..12])? != self.sequence {
                    continue;
                }
                let kind = u16::from_ne_bytes([header[4], header[5]]);
                if kind != NLMSG_ERROR {
                    continue;
                }
                let payload = &message[HEADER_LEN..];
                let code = payload
                    .get(..4)
                    .ok_or(NetlinkError::Malformed("error code"))?;
                let code = i32::from_ne_bytes(
                    code.try_into()
                        .map_err(|_| NetlinkError::Malformed("error code"))?,
                );
                if code == 0 {
                    return Ok(());
                }
                if code < 0 {
                    return Err(io::Error::from_raw_os_error(code.saturating_neg()).into());
                }
                return Err(NetlinkError::Malformed("positive completion status"));
            }
        }
    }

    /// Issue a fixed read whose response command must match its documented UAPI.
    pub(crate) fn request_checked(
        &mut self,
        command: u8,
        attrs: &[u8],
        dump: bool,
        response_command: u8,
    ) -> Result<Vec<Vec<u8>>, NetlinkError> {
        self.exchange(self.family, command, attrs, dump, Some(response_command))
    }

    fn receive(&self) -> Result<Vec<u8>, NetlinkError> {
        let remaining = self
            .deadline
            .checked_duration_since(Instant::now())
            .ok_or(NetlinkError::Timeout)?;
        let milliseconds = i32::try_from(remaining.as_millis())
            .unwrap_or(i32::MAX)
            .max(1);
        let mut poll = libc::pollfd {
            fd: self.socket.as_raw_fd(),
            events: libc::POLLIN,
            revents: 0,
        };
        // SAFETY: poll points to one initialized pollfd for the duration of the call.
        let ready = unsafe { libc::poll(&raw mut poll, 1, milliseconds) };
        if ready == 0 {
            return Err(NetlinkError::Timeout);
        }
        if ready < 0 {
            return Err(io::Error::last_os_error().into());
        }
        let mut buffer = vec![0u8; 65536];
        // SAFETY: sockaddr_nl accepts zero initialization; recvfrom fills the valid buffer.
        let mut sender: libc::sockaddr_nl = unsafe { mem::zeroed() };
        let mut sender_len = libc::socklen_t::try_from(mem::size_of_val(&sender))
            .map_err(|_| NetlinkError::Malformed("socket address size"))?;
        // SAFETY: all pointers refer to writable storage with the declared lengths.
        let received = unsafe {
            libc::recvfrom(
                self.socket.as_raw_fd(),
                buffer.as_mut_ptr().cast(),
                buffer.len(),
                libc::MSG_TRUNC | libc::MSG_DONTWAIT,
                (&raw mut sender).cast(),
                &raw mut sender_len,
            )
        };
        let received = usize::try_from(received).map_err(|_| io::Error::last_os_error())?;
        if sender_len as usize != mem::size_of_val(&sender)
            || sender.nl_family != libc::AF_NETLINK as u16
            || sender.nl_pid != 0
            || received > buffer.len()
        {
            return Err(NetlinkError::Malformed("non-kernel or truncated datagram"));
        }
        buffer.truncate(received);
        Ok(buffer)
    }

    fn send(&self, message: &[u8]) -> Result<(), NetlinkError> {
        // SAFETY: sockaddr_nl is fully initialized before use; kernel destination PID is 0.
        let mut address: libc::sockaddr_nl = unsafe { mem::zeroed() };
        address.nl_family = u16::try_from(libc::AF_NETLINK)
            .map_err(|_| NetlinkError::Malformed("address family"))?;
        let address_length = libc::socklen_t::try_from(mem::size_of_val(&address))
            .map_err(|_| NetlinkError::Malformed("socket address size"))?;
        // SAFETY: read-only pointers and lengths describe valid live storage.
        let sent = unsafe {
            libc::sendto(
                self.socket.as_raw_fd(),
                message.as_ptr().cast(),
                message.len(),
                libc::MSG_DONTWAIT,
                (&raw const address).cast(),
                address_length,
            )
        };
        if usize::try_from(sent).ok() != Some(message.len()) {
            return Err(io::Error::last_os_error().into());
        }
        Ok(())
    }

    fn exchange(
        &mut self,
        family: u16,
        command: u8,
        attrs: &[u8],
        dump: bool,
        response_command: Option<u8>,
    ) -> Result<Vec<Vec<u8>>, NetlinkError> {
        self.sequence = self.sequence.wrapping_add(1);
        let flags = NLM_F_REQUEST | if dump { NLM_F_DUMP } else { 0 };
        let message = build_request(family, command, flags, self.sequence, attrs)?;
        self.send(&message)?;
        let mut result = Vec::new();
        let mut total = 0;
        loop {
            let buffer = self.receive()?;
            total += buffer.len();
            if total > MAX_RESPONSE_BYTES {
                return Err(NetlinkError::Malformed("response limit"));
            }
            let mut offset = 0;
            while offset < buffer.len() {
                let header = buffer
                    .get(offset..offset + HEADER_LEN)
                    .ok_or(NetlinkError::Malformed("message header"))?;
                let length = usize::try_from(u32_value(&header[..4])?)
                    .map_err(|_| NetlinkError::Malformed("message size"))?;
                if length < HEADER_LEN {
                    return Err(NetlinkError::Malformed("message size"));
                }
                let message = buffer
                    .get(offset..offset + length)
                    .ok_or(NetlinkError::Malformed("truncated message"))?;
                if length != buffer.len() - offset && align(length) > buffer.len() - offset {
                    return Err(NetlinkError::Malformed("message alignment"));
                }
                offset += align(length);
                if u32_value(&header[8..12])? != self.sequence {
                    continue;
                }
                let kind = u16::from_ne_bytes([header[4], header[5]]);
                let flags = u16::from_ne_bytes([header[6], header[7]]);
                if flags & NLM_F_DUMP_INTR != 0 {
                    return Err(NetlinkError::Malformed("interrupted dump"));
                }
                let payload = &message[HEADER_LEN..];
                if kind == NLMSG_ERROR || kind == NLMSG_DONE {
                    if validate_completion(kind, payload)? {
                        return Ok(result);
                    }
                    continue;
                }
                if kind != family {
                    continue;
                }
                let data = response_attributes(payload, response_command)?;
                result.push(data.to_vec());
                if !dump {
                    return Ok(result);
                }
            }
        }
    }
}

pub(crate) fn build_request(
    family: u16,
    command: u8,
    flags: u16,
    sequence: u32,
    attrs: &[u8],
) -> Result<Vec<u8>, NetlinkError> {
    let length = u32::try_from(HEADER_LEN + GENERIC_HEADER_LEN + attrs.len())
        .map_err(|_| NetlinkError::Malformed("request too large"))?;
    let mut message = Vec::from(length.to_ne_bytes());
    message.extend(family.to_ne_bytes());
    message.extend(flags.to_ne_bytes());
    message.extend(sequence.to_ne_bytes());
    message.extend(0u32.to_ne_bytes());
    message.extend([command, 1, 0, 0]);
    message.extend(attrs);
    Ok(message)
}

// An ACK (NLMSG_ERROR with zero status) does not finish a multipart dump.
// DONE can omit status on older kernels; an ERROR packet cannot omit its code.
fn validate_completion(kind: u16, payload: &[u8]) -> Result<bool, NetlinkError> {
    if !(kind == NLMSG_DONE && payload.is_empty()) {
        let code = payload
            .get(..4)
            .ok_or(NetlinkError::Malformed("error code"))?;
        let code = i32::from_ne_bytes(
            code.try_into()
                .map_err(|_| NetlinkError::Malformed("error code"))?,
        );
        if code < 0 {
            return Err(io::Error::from_raw_os_error(code.saturating_neg()).into());
        }
        if code > 0 {
            return Err(NetlinkError::Malformed("positive completion status"));
        }
    }
    Ok(kind == NLMSG_DONE)
}

fn response_attributes(
    payload: &[u8],
    expected_command: Option<u8>,
) -> Result<&[u8], NetlinkError> {
    let data = payload
        .get(GENERIC_HEADER_LEN..)
        .ok_or(NetlinkError::Malformed("generic header"))?;
    if expected_command.is_some_and(|command| payload[0] != command) {
        return Err(NetlinkError::Malformed(
            "unexpected generic response command",
        ));
    }
    Ok(data)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_truncated_or_invalid_attributes() {
        for bytes in [&[1u8][..], &[3, 0, 1, 0][..], &[8, 0, 1, 0, 1][..]] {
            assert!(attributes(bytes).is_err());
        }
    }

    #[test]
    fn preserves_duplicate_array_entries_and_masks_flags() {
        let mut bytes = attribute(0x8033, &[1, 2, 3, 4]).expect("fixture");
        bytes.extend(attribute(0x33, &[5, 6, 7, 8]).expect("fixture"));
        let parsed = attributes(&bytes).expect("attributes");
        assert_eq!(parsed.len(), 2);
        assert_eq!(parsed[0].0, 51);
        assert_eq!(parsed[1].1, &[5, 6, 7, 8]);
    }

    #[test]
    fn completion_distinguishes_ack_success_error_and_malformed_status() {
        assert!(validate_completion(NLMSG_DONE, &[]).expect("legacy DONE"));
        assert!(validate_completion(NLMSG_DONE, &0i32.to_ne_bytes()).expect("DONE"));
        assert!(!validate_completion(NLMSG_ERROR, &0i32.to_ne_bytes()).expect("ACK"));
        assert!(validate_completion(NLMSG_ERROR, &[]).is_err());
        for kind in [NLMSG_DONE, NLMSG_ERROR] {
            for payload in [&[0u8][..], &[0, 0, 0][..], &1i32.to_ne_bytes()[..]] {
                assert!(matches!(
                    validate_completion(kind, payload),
                    Err(NetlinkError::Malformed(_))
                ));
            }
            let error = validate_completion(kind, &(-libc::EOPNOTSUPP).to_ne_bytes())
                .expect_err("negative errno");
            assert!(
                matches!(error, NetlinkError::Io(error) if error.raw_os_error() == Some(libc::EOPNOTSUPP))
            );
        }
    }

    #[test]
    fn checked_response_rejects_another_command_and_truncated_generic_header() {
        let mut payload = vec![3, 1, 0, 0]; // NEW_WIPHY response to GET_WIPHY.
        payload.extend(attribute(1, &0u32.to_ne_bytes()).expect("attribute"));
        assert_eq!(
            response_attributes(&payload, Some(3)).expect("correct response"),
            &payload[4..]
        );
        assert!(response_attributes(&payload, Some(1)).is_err());
        assert!(response_attributes(&payload, None).is_ok());
        for length in 0..GENERIC_HEADER_LEN {
            assert!(response_attributes(&payload[..length], Some(3)).is_err());
        }
    }
}
