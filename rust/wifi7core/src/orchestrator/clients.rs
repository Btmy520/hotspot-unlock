//! Local, bounded client telemetry use case. Remote callers must invoke the core on the phone.

use std::time::{Instant, SystemTime, UNIX_EPOCH};

use crate::domain::client::ClientSnapshot;
use crate::exec::PrivilegeExecutor;
use crate::vendor::{DeviceInfo, detect_adapter};

/// Collect real client measurements through the selected vendor adapter.
/// The returned error state is serializable and contains no cached rates.
#[must_use]
pub fn query_clients(executor: &dyn PrivilegeExecutor) -> ClientSnapshot {
    let start = Instant::now();
    let mut snapshot = ClientSnapshot {
        schema_version: 1,
        status: "unavailable",
        sampled_at_ms: SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_millis(),
        collection_ms: 0,
        clients: Vec::new(),
        error: None,
    };
    // SAFETY: geteuid has no arguments and does not mutate process state.
    if unsafe { libc::geteuid() } != 0 {
        snapshot.status = "root_required";
        return snapshot;
    }
    let result = DeviceInfo::from_executor(executor)
        .map_err(crate::vendor::VendorError::from)
        .and_then(|device| detect_adapter(&device).query_clients());
    match result {
        Ok((has_ap, clients)) => {
            snapshot.status = if has_ap { "ready" } else { "no_ap" };
            snapshot.clients = clients;
        }
        Err(error) => snapshot.error = Some(error.to_string()),
    }
    snapshot.collection_ms = start.elapsed().as_millis();
    snapshot
}
