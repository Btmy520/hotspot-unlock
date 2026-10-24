//! PHY120 hostapd control-path liveness. No radio or daemon lifecycle changes.

use std::path::Path;
use std::time::Duration;

use serde::{Deserialize, Serialize};

use crate::exec::hostapd_control::{self, PingError};

const GLOBAL_CONTROL: &str = "/data/vendor/wifi/hostapd/global";

/// Result of a read-only control-path probe; responsive does not mean MLO works.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ControlStatus {
    /// The local Root prerequisites have not permitted a probe.
    #[default]
    NotChecked,
    /// A connected endpoint returned the exact hostapd PONG response.
    Responsive,
    /// The expected socket is absent, stale, or not a direct socket entry.
    Unavailable,
    /// No protocol reply was received within 500 milliseconds.
    TimedOut,
    /// A reply arrived but did not match the PONG protocol.
    InvalidResponse,
    /// Another filesystem or IPC error prevented the probe.
    IoError,
}

/// Probe only the fixed global endpoint from the audited PHY120 init service.
///
/// The caller must first verify local UID 0. The fixed path alone does not identify
/// the firmware or prove compatibility with a future control backend.
/// This sends only PING. It neither starts hostapd nor enables any AP or link.
#[must_use]
pub fn probe_global_control() -> ControlStatus {
    match hostapd_control::ping(Path::new(GLOBAL_CONTROL), Duration::from_millis(500)) {
        Ok(()) => ControlStatus::Responsive,
        Err(PingError::Unavailable) => ControlStatus::Unavailable,
        Err(PingError::TimedOut) => ControlStatus::TimedOut,
        Err(PingError::InvalidResponse) => ControlStatus::InvalidResponse,
        Err(PingError::Io) => ControlStatus::IoError,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn control_status_protocol_has_stable_snake_case_values() {
        for (status, wire) in [
            (ControlStatus::NotChecked, "not_checked"),
            (ControlStatus::Responsive, "responsive"),
            (ControlStatus::Unavailable, "unavailable"),
            (ControlStatus::TimedOut, "timed_out"),
            (ControlStatus::InvalidResponse, "invalid_response"),
            (ControlStatus::IoError, "io_error"),
        ] {
            let json = serde_json::to_string(&status).expect("serialize status");
            assert_eq!(json, format!("\"{wire}\""));
            assert_eq!(
                serde_json::from_str::<ControlStatus>(&json).expect("deserialize status"),
                status
            );
        }
    }
}
