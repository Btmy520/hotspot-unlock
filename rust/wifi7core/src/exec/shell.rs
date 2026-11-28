//! On-device in-process shell executor.
//! 中文：手机端本进程直接执行器。

use std::process::Command;

use super::{ExecError, Output, PrivilegeExecutor};

/// POSIX shell 路径候选（Android 为 `/system/bin/sh`，桌面 Linux 为 `/bin/sh`；
/// 供宿主机单测与手机端运行共用同一套代码）。
const SH_CANDIDATES: &[&str] = &["/system/bin/sh", "/bin/sh"];

/// 解析当前环境可用的 shell 路径。
fn resolve_sh() -> &'static str {
    SH_CANDIDATES
        .iter()
        .copied()
        .find(|p| std::path::Path::new(p).exists())
        .unwrap_or("sh")
}

/// On-device executor that runs commands directly via system `sh -c`.
/// 中文：手机端执行器：经系统 `sh -c` 直接执行命令。
///
/// 运行前提：本进程已被 Shizuku（UID 2000）或 adb shell 拉起，
/// 天然继承其特权上下文，无需额外提权。
///
/// ```
/// use wifi7core::exec::{PrivilegeExecutor, ShellExecutor};
/// let out = ShellExecutor.exec("echo wifi7").expect("spawn sh");
/// assert!(out.success());
/// ```
#[derive(Debug, Clone, Copy, Default)]
pub struct ShellExecutor;

impl PrivilegeExecutor for ShellExecutor {
    fn exec(&self, cmd: &str) -> Result<Output, ExecError> {
        let raw = Command::new(resolve_sh()).arg("-c").arg(cmd).output()?;
        Ok(Output::from(raw))
    }

    #[cfg(unix)]
    fn send_datagram(&self, path: &str, message: &[u8]) -> Result<(), ExecError> {
        let socket = std::os::unix::net::UnixDatagram::unbound()?;
        socket.set_write_timeout(Some(std::time::Duration::from_secs(1)))?;
        socket.connect(path)?;
        if socket.send(message)? != message.len() {
            return Err(std::io::Error::new(std::io::ErrorKind::WriteZero, "short Unix datagram").into());
        }
        Ok(())
    }

    fn name(&self) -> &'static str {
        "shell(on-device)"
    }
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;
    use std::os::unix::net::UnixDatagram;
    use std::time::Duration;

    #[test]
    fn datagram_send_requires_no_reply_or_client_socket_file() {
        let path = std::env::temp_dir().join(format!("wifi7core-ipc-{}", std::process::id()));
        let server = UnixDatagram::bind(&path).expect("test socket");
        server
            .set_read_timeout(Some(Duration::from_secs(1)))
            .expect("timeout");
        ShellExecutor
            .send_datagram(path.to_str().expect("path"), b"STATUS")
            .expect("send");
        let mut buffer = [0; 32];
        let count = server.recv(&mut buffer).expect("receive");
        assert_eq!(&buffer[..count], b"STATUS");
        std::fs::remove_file(path).expect("cleanup");
    }
}
