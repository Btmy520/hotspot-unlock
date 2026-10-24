//! Root-only reader for two configuration fields in the audited QCA module.
//! The child mount namespace dies with this process; no driver setter is called.
use std::{fs::File, io::Read, process};

const BUILD_NOTE: &str = "040000001400000003000000474e55001baf6ae581cd9c2716cc2b424818b3fa4ed11dbe";
const DEBUGFS_CONFIG: &str = "/sys/kernel/debug/qca_cld3_kiwi_v2/ini_config";
const MAX_CONFIG_BYTES: usize = 32768;
const SCC_KEY: &str = "gWlanMccToSccSwitchMode";
const SBS_KEY: &str = "enable_sbs";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Field {
    NotObserved,
    Invalid,
    Observed(u32),
}

impl Field {
    fn json(self) -> String {
        match self {
            Self::NotObserved => r#"{"state":"not_observed","value":null}"#.into(),
            Self::Invalid => r#"{"state":"invalid","value":null}"#.into(),
            Self::Observed(value) => format!(r#"{{"state":"observed","value":{value}}}"#),
        }
    }
}

fn main() {
    if let Err(error) = run() {
        // Errors never include config text, addresses, or command output.
        eprintln!("{error}");
        process::exit(1);
    }
}

fn run() -> Result<(), &'static str> {
    if std::env::args_os().count() != 1 {
        return Err("takes_no_arguments");
    }
    // Check the device's effective UID before any filesystem access or mount.
    if unsafe { libc::geteuid() } != 0 {
        return Err("root_required");
    }
    verify_loaded_module()?;
    private_debugfs()?;
    let bytes = read_bounded(DEBUGFS_CONFIG, MAX_CONFIG_BYTES)?;
    let text = std::str::from_utf8(&bytes).map_err(|_| "config_not_utf8")?;
    let scc = parse_field(text, SCC_KEY, 6);
    let sbs = parse_field(text, SBS_KEY, 1);
    println!(
        "{{\"schema_version\":1,\"executor_uid\":0,\"source\":\"loaded_cfg_store\",\
        \"gWlanMccToSccSwitchMode\":{},\"enable_sbs\":{},\
        \"effective_policy_observed\":false,\"firmware_sbs_bit_observed\":false,\
        \"activation_supported\":false}}",
        scc.json(),
        sbs.json()
    );
    Ok(())
}

fn verify_loaded_module() -> Result<(), &'static str> {
    let note = read_bounded("/sys/module/qca_cld3_kiwi_v2/notes/.note.gnu.build-id", 36)?;
    let hex: String = note.iter().map(|byte| format!("{byte:02x}")).collect();
    if hex != BUILD_NOTE {
        return Err("loaded_module_identity_changed");
    }
    Ok(())
}

fn private_debugfs() -> Result<(), &'static str> {
    // No child process or namespace descriptor is exported. Exit (including
    // SIGKILL) releases the namespace and its mounts; no persistent mount is made.
    if unsafe { libc::unshare(libc::CLONE_NEWNS) } != 0 {
        return Err("unshare_failed");
    }
    // Source/fstype/data are unused for propagation-only mount operations.
    if unsafe {
        libc::mount(
            std::ptr::null(),
            c"/".as_ptr(),
            std::ptr::null(),
            libc::MS_REC | libc::MS_PRIVATE,
            std::ptr::null(),
        )
    } != 0
    {
        return Err("make_mounts_private_failed");
    }
    let info = read_bounded("/proc/self/mountinfo", 1024 * 1024)?;
    let text = std::str::from_utf8(&info).map_err(|_| "mountinfo_not_utf8")?;
    if !mounts_are_private(text) {
        return Err("mount_propagation_not_private");
    }
    if unsafe {
        libc::mount(
            c"debugfs".as_ptr(),
            c"/sys/kernel/debug".as_ptr(),
            c"debugfs".as_ptr(),
            libc::MS_RDONLY | libc::MS_NOSUID | libc::MS_NODEV | libc::MS_NOEXEC,
            std::ptr::null(),
        )
    } != 0
    {
        return Err("mount_debugfs_failed");
    }
    Ok(())
}

fn mounts_are_private(text: &str) -> bool {
    !text.is_empty()
        && text.lines().all(|line| {
            let Some((fields, _)) = line.split_once(" - ") else {
                return false;
            };
            fields.split_whitespace().count() >= 6
                && !fields.split_whitespace().any(|v| {
                    v.starts_with("shared:")
                        || v.starts_with("master:")
                        || v.starts_with("propagate_from:")
                })
        })
}

fn read_bounded(path: &str, maximum: usize) -> Result<Vec<u8>, &'static str> {
    let file = File::open(path).map_err(|_| "read_open_failed")?;
    let mut bytes = Vec::new();
    file.take((maximum + 1) as u64)
        .read_to_end(&mut bytes)
        .map_err(|_| "read_failed")?;
    if bytes.len() > maximum {
        return Err("read_limit_exceeded");
    }
    Ok(bytes)
}

fn parse_field(text: &str, key: &str, maximum: u32) -> Field {
    let mut observed = Field::NotObserved;
    for line in text.lines() {
        // Debugfs uses 'key value', not INI '='. Never infer a missing default.
        let mut words = line.split_whitespace();
        if words.next() != Some(key) {
            continue;
        }
        if observed != Field::NotObserved {
            return Field::Invalid;
        }
        // A truncated final line may contain a prefix of an otherwise valid value.
        if !text.ends_with('\n') && text.lines().last() == Some(line) {
            return Field::Invalid;
        }
        let Some(value) = words.next() else {
            return Field::Invalid;
        };
        if words.next().is_some() || !value.bytes().all(|byte| byte.is_ascii_digit()) {
            return Field::Invalid;
        }
        observed = match value.parse::<u32>() {
            Ok(number) if number <= maximum => Field::Observed(number),
            _ => Field::Invalid,
        };
    }
    observed
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_actual_two_key_sample() {
        let text = "gWlanMccToSccSwitchMode 3\nenable_sbs 0\n";
        assert_eq!(parse_field(text, SCC_KEY, 6), Field::Observed(3));
        assert_eq!(parse_field(text, SBS_KEY, 1), Field::Observed(0));
    }

    #[test]
    fn missing_key_is_not_a_default_or_hardware_claim() {
        assert_eq!(
            parse_field("some_other_key 1\n", SBS_KEY, 1),
            Field::NotObserved
        );
        assert_eq!(
            Field::NotObserved.json(),
            r#"{"state":"not_observed","value":null}"#
        );
    }

    #[test]
    fn rejects_duplicate_and_truncated_fields() {
        for text in [
            "enable_sbs 0\nenable_sbs 1\n",
            "enable_sbs 1",
            "enable_sbs\n",
        ] {
            assert_eq!(parse_field(text, SBS_KEY, 1), Field::Invalid);
        }
    }

    #[test]
    fn rejects_non_numeric_out_of_range_or_extra_values() {
        for value in [
            "-1",
            "+1",
            "2",
            "4294967296",
            "true",
            "0x1",
            "1 secret",
            "= 1",
        ] {
            assert_eq!(
                parse_field(&format!("enable_sbs {value}\n"), SBS_KEY, 1),
                Field::Invalid
            );
        }
    }

    #[test]
    fn does_not_match_commented_or_prefix_keys() {
        assert_eq!(
            parse_field("#enable_sbs 1\nenable_sbs_extra 1\n", SBS_KEY, 1),
            Field::NotObserved
        );
    }

    #[test]
    fn accepts_only_complete_private_mount_records() {
        assert!(mounts_are_private("62 61 0:23 / / ro - erofs /dev/dm ro\n"));
        for text in [
            "",
            "malformed",
            "62 61 0:23 / / ro shared:1 - erofs /dev/dm ro\n",
            "62 61 0:23 / / ro master:2 - erofs /dev/dm ro\n",
            "62 61 0:23 / / ro propagate_from:3 - erofs /dev/dm ro\n",
        ] {
            assert!(!mounts_are_private(text));
        }
    }

    #[test]
    fn bounds_reads_and_does_not_echo_rejected_content() {
        let path = std::env::temp_dir().join(format!("hu-policy-read-test-{}", process::id()));
        std::fs::write(&path, b"private text").expect("write fixture");
        assert_eq!(
            read_bounded(path.to_str().expect("path"), 4),
            Err("read_limit_exceeded")
        );
        std::fs::remove_file(path).expect("remove fixture");
    }
}
