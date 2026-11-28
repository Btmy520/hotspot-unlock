//! Conservative active-manager parsing; saved tracker and graveyard data are ignored.
//! 中文：保守解析活跃 `SoftApManager` 运行时空闲关闭策略，忽略历史与已销毁记录。

use crate::domain::idle_timeout::{IdleRuntimeSource, IdleRuntimeState, IdleTimeoutRuntime};

/// Filter the bounded dump to manager boundaries and policy fields only. Consume
/// the rest of dumpsys after the closing boundary so pipefail cannot turn an
/// intentional early awk exit into a failed query. No full dump reaches Rust.
pub(super) const RUNTIME_COMMAND: &str = r"set -o pipefail; dumpsys wifi | awk '
/^Dump of WifiActiveModeWarden$/ { selected=1 }
selected && (/^Dump of / || /^[[:space:]]*mRole:/ || /^[[:space:]]*mIfaceIsUp:/ || /^[[:space:]]*mTimeoutEnabled:/ || /^[[:space:]]*mCurrentSoftApInfoMap[[:space:]=]/) { print }
/^Dump of ActiveModeWarden.Graveyard$/ { selected=0 }
'";

pub(super) fn parse_runtime(text: &str) -> IdleTimeoutRuntime {
    parse_complete_runtime(text).unwrap_or_default()
}

fn parse_complete_runtime(text: &str) -> Option<IdleTimeoutRuntime> {
    let lines: Vec<_> = text.lines().map(str::trim).collect();
    if lines.iter().any(|line| line.len() > 8192)
        || lines
            .iter()
            .filter(|line| **line == "Dump of WifiActiveModeWarden")
            .count()
            != 1
        || lines
            .iter()
            .filter(|line| **line == "Dump of ActiveModeWarden.Graveyard")
            .count()
            != 1
    {
        return None;
    }
    let start = lines
        .iter()
        .position(|line| *line == "Dump of WifiActiveModeWarden")?;
    let end = lines
        .iter()
        .position(|line| *line == "Dump of ActiveModeWarden.Graveyard")?;
    if end <= start {
        return None;
    }
    let first_graveyard = (start + 1..=end)
        .find(|&index| lines[index].starts_with("Dump of ") && lines[index].ends_with(".Graveyard"))?;
    // A SoftAp manager between different graveyards has an unexplained lifetime;
    // do not turn it into a definite no-active result by truncating too early.
    if lines[first_graveyard + 1..end]
        .iter()
        .any(|line| line.starts_with("Dump of SoftApManager"))
    {
        return None;
    }
    let mut current = None;
    let mut managers = Vec::new();
    let mut ids = Vec::new();
    for (index, line) in lines.iter().enumerate().take(first_graveyard).skip(start + 1) {
        if let Some(id) = line.strip_prefix("Dump of SoftApManager id=") {
            if id.is_empty() || !id.bytes().all(|byte| byte.is_ascii_digit()) || ids.contains(&id) {
                return None;
            }
            ids.push(id);
            if let Some(begin) = current.take() {
                managers.push(&lines[begin..index]);
            }
            current = Some(index + 1);
        } else if line.starts_with("Dump of ") {
            if let Some(begin) = current.take() {
                managers.push(&lines[begin..index]);
            }
            if !line.starts_with("Dump of ClientModeManager id=")
                && !line.starts_with("Dump of ConcreteClientModeManager id=")
            {
                return None;
            }
        }
    }
    if let Some(begin) = current {
        managers.push(&lines[begin..first_graveyard]);
    }
    let mut observed = None;
    for manager in managers {
        if let ManagerPolicy::Active(active) = parse_manager(manager)? {
            if observed.replace(active).is_some() {
                return None;
            }
        }
    }
    Some(observed.unwrap_or(IdleTimeoutRuntime {
        state: IdleRuntimeState::NoActive,
        ..IdleTimeoutRuntime::default()
    }))
}

fn unique_field<'a>(lines: &[&'a str], prefix: &str) -> Option<&'a str> {
    let mut values = lines.iter().filter_map(|line| line.strip_prefix(prefix));
    let value = values.next()?.trim();
    if values.next().is_some() {
        None
    } else {
        Some(value)
    }
}

enum ManagerPolicy {
    Active(IdleTimeoutRuntime),
    Inactive,
}

fn parse_manager(lines: &[&str]) -> Option<ManagerPolicy> {
    let role = unique_field(lines, "mRole:")?;
    if !matches!(role, "ROLE_SOFTAP_TETHERED" | "ROLE_SOFTAP_LOCAL_ONLY" | "null") {
        return None;
    }
    let up = parse_bool(unique_field(lines, "mIfaceIsUp:")?)?;
    let map = unique_field(lines, "mCurrentSoftApInfoMap")?;
    let map = map.strip_prefix('=').unwrap_or(map).trim();
    if !map.starts_with('{') || !map.ends_with('}') || !balanced_braces(map) {
        return None;
    }
    let empty = map == "{}" || map[1..map.len() - 1].trim().is_empty();
    if !empty && !map.contains("SoftApInfo{") {
        return None;
    }
    if !up && empty {
        return Some(ManagerPolicy::Inactive);
    }
    if !up || empty || role == "null" {
        return None;
    }
    if role == "ROLE_SOFTAP_LOCAL_ONLY" {
        return Some(ManagerPolicy::Inactive);
    }
    let enabled = parse_bool(unique_field(lines, "mTimeoutEnabled:")?)?;
    Some(ManagerPolicy::Active(IdleTimeoutRuntime {
        state: IdleRuntimeState::Observed,
        enabled: Some(enabled),
        timeout_ms: effective_timeout(map),
        source: IdleRuntimeSource::ActiveSoftapManager,
    }))
}

fn parse_bool(value: &str) -> Option<bool> {
    match value {
        "true" => Some(true),
        "false" => Some(false),
        _ => None,
    }
}

fn balanced_braces(value: &str) -> bool {
    let mut depth = 0;
    for (index, byte) in value.bytes().enumerate() {
        match byte {
            b'{' => depth += 1,
            b'}' => {
                depth -= 1;
                if depth < 0 || (depth == 0 && index + 1 != value.len()) {
                    return false;
                }
            }
            _ => {}
        }
    }
    depth == 0
}

fn effective_timeout(map: &str) -> Option<i64> {
    // Each instance must report the same nonnegative timeout; a default sentinel,
    // unsupported format or different per-instance values remains unknown.
    let instances = map.matches("SoftApInfo{").count();
    let mut result = None;
    let mut count = 0;
    for marker in ["mIdleShutdownTimeoutMillis=", "autoShutdownTimeoutMillis="] {
        for (_, rest) in map
            .match_indices(marker)
            .map(|(index, _)| (index, &map[index + marker.len()..]))
        {
            let number = rest.split([',', '}']).next()?.trim();
            if number.is_empty() || !number.bytes().all(|byte| byte.is_ascii_digit()) {
                return None;
            }
            let timeout = number.parse::<i64>().ok()?;
            if result.is_some_and(|previous| previous != timeout) {
                return None;
            }
            result = Some(timeout);
            count += 1;
        }
    }
    if count == instances { result } else { None }
}

#[cfg(test)]
mod tests {
    use super::*;
    const REAL: &str = include_str!("../../tests/fixtures/phy120-idle-timeout-active-sanitized.txt");

    #[test]
    fn real_active_manager_is_separate_from_historical_managers() {
        let value = parse_runtime(REAL);
        assert_eq!(value.state, IdleRuntimeState::Observed);
        assert_eq!(value.enabled, Some(true));
        assert_eq!(value.timeout_ms, Some(2_147_483_647));
        assert_eq!(value.source, IdleRuntimeSource::ActiveSoftapManager);
        let disabled = REAL.replacen("mTimeoutEnabled: true", "mTimeoutEnabled: false", 1);
        assert_eq!(parse_runtime(&disabled).enabled, Some(false));
    }

    #[test]
    fn historical_only_is_no_active_but_partial_and_tracker_only_stay_unknown() {
        let no_active = "Dump of WifiActiveModeWarden\nDump of ClientModeManager id=1\nDump of ConcreteClientModeManager.Graveyard\nDump of ActiveModeWarden.Graveyard\nDump of SoftApManager id=1\nmRole: ROLE_SOFTAP_TETHERED\nmIfaceIsUp: true\nmTimeoutEnabled: true\nmCurrentSoftApInfoMap {wlan2=SoftApInfo{}}\n";
        let value = parse_runtime(no_active);
        assert_eq!(value.state, IdleRuntimeState::NoActive);
        assert_eq!(value.enabled, None);
        for text in [
            "",
            "mCurrentSoftApConfiguration:\n AutoShutdownEnabled = true",
            "Dump of WifiActiveModeWarden\n",
            "Dump of ActiveModeWarden.Graveyard\n",
        ] {
            assert_eq!(parse_runtime(text), IdleTimeoutRuntime::default());
        }
        for text in [
            REAL.replace("Dump of ActiveModeWarden.Graveyard", "truncated"),
            REAL.replacen("mIfaceIsUp: true", "mIfaceIsUp: false", 1),
            REAL.replacen("mRole: ROLE_SOFTAP_TETHERED", "mRole: null", 1),
            REAL.replacen("mTimeoutEnabled: true", "mTimeoutEnabled: 1", 1),
            REAL.replacen(
                "mTimeoutEnabled: true",
                "mTimeoutEnabled: true\nmTimeoutEnabled: false",
                1,
            ),
            REAL.replacen(
                "mCurrentSoftApInfoMap {wlan2=SoftApInfo{mIdleShutdownTimeoutMillis= 2147483647}}",
                "mCurrentSoftApInfoMap {}",
                1,
            ),
        ] {
            assert_eq!(parse_runtime(&text).state, IdleRuntimeState::Unknown);
        }
    }

    #[test]
    fn ambiguous_managers_never_choose_first_and_missing_timeout_is_not_defaulted() {
        let extra = "Dump of SoftApManager id=2\nmRole: ROLE_SOFTAP_TETHERED\nmIfaceIsUp: true\nmTimeoutEnabled: false\nmCurrentSoftApInfoMap {wlan3=SoftApInfo{}}\n";
        let text = REAL.replacen(
            "Dump of ClientModeManager",
            &format!("{extra}Dump of ClientModeManager"),
            1,
        );
        assert_eq!(parse_runtime(&text).state, IdleRuntimeState::Unknown);
        let between_graveyards = format!(
            "Dump of WifiActiveModeWarden\nDump of ClientModeManager id=1\nDump of ConcreteClientModeManager.Graveyard\n{extra}Dump of ActiveModeWarden.Graveyard\n"
        );
        assert_eq!(
            parse_runtime(&between_graveyards).state,
            IdleRuntimeState::Unknown
        );
        for field in [
            "",
            "mIdleShutdownTimeoutMillis= -1",
            "mIdleShutdownTimeoutMillis= malformed",
            "mIdleShutdownTimeoutMillis= 9223372036854775808",
        ] {
            let text = REAL.replace("mIdleShutdownTimeoutMillis= 2147483647", field);
            let value = parse_runtime(&text);
            assert_eq!(value.state, IdleRuntimeState::Observed);
            assert_eq!(value.timeout_ms, None);
        }
        assert_eq!(
            effective_timeout("{a=SoftApInfo{mIdleShutdownTimeoutMillis= 0}}"),
            Some(0)
        );
        assert_eq!(
            effective_timeout(
                "{a=SoftApInfo{mIdleShutdownTimeoutMillis=600000}, b=SoftApInfo{mIdleShutdownTimeoutMillis=600000}}"
            ),
            Some(600_000)
        );
        assert_eq!(
            effective_timeout(
                "{a=SoftApInfo{mIdleShutdownTimeoutMillis=600000}, b=SoftApInfo{mIdleShutdownTimeoutMillis=1200000}}"
            ),
            None
        );
    }
}
