//! Bounded, read-only `hostapd` liveness transport. Only the literal `PING` is sent.
//! 中文：有界、只读的 `hostapd` 存活探针传输层，仅发送字面量 `PING`。

use std::io;
use std::os::fd::AsRawFd;
use std::os::linux::net::SocketAddrExt;
use std::os::unix::fs::FileTypeExt;
use std::os::unix::net::{SocketAddr, UnixDatagram};
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant};

const MAX_TIMEOUT: Duration = Duration::from_millis(500);
const MAX_REPLY: usize = 4096;
static NEXT_SOCKET: AtomicU64 = AtomicU64::new(0);

/// Transport outcome without raw daemon output or filesystem details.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum PingError {
    /// No usable socket exists at the selected endpoint.
    Unavailable,
    /// The entire exchange exceeded its bounded deadline.
    TimedOut,
    /// The daemon did not return the exact protocol reply.
    InvalidResponse,
    /// Another local IPC error prevented the exchange.
    Io,
}

impl From<io::Error> for PingError {
    fn from(error: io::Error) -> Self {
        match error.kind() {
            io::ErrorKind::NotFound | io::ErrorKind::ConnectionRefused => Self::Unavailable,
            io::ErrorKind::TimedOut => Self::TimedOut,
            _ => Self::Io,
        }
    }
}

/// Send one literal PING to a filesystem socket and accept only `PONG\n`.
///
/// The caller selects a vendor-owned path and verifies local Root before calling.
/// No arbitrary command or write operation is accepted. The abstract client
/// address disappears on close; it never creates or removes filesystem entries.
///
/// # Errors
/// Returns a typed unavailable, timeout, invalid-response, or IPC error.
pub(crate) fn ping(path: &Path, timeout: Duration) -> Result<(), PingError> {
    let deadline = Instant::now() + timeout.min(MAX_TIMEOUT);
    let metadata = path.symlink_metadata().map_err(PingError::from)?;
    if !metadata.file_type().is_socket() {
        // symlink_metadata deliberately does not follow a final symlink.
        return Err(PingError::Unavailable);
    }
    let name = format!(
        "hotspot-unlock-ping-{}-{}",
        std::process::id(),
        NEXT_SOCKET.fetch_add(1, Ordering::Relaxed)
    );
    let address = SocketAddr::from_abstract_name(name).map_err(PingError::from)?;
    let socket = UnixDatagram::bind_addr(&address).map_err(PingError::from)?;
    socket.set_nonblocking(true).map_err(PingError::from)?;
    ensure_time(deadline)?;
    socket.connect(path).map_err(PingError::from)?;

    loop {
        ensure_time(deadline)?;
        match socket.send(b"PING") {
            Ok(4) => break,
            Ok(_) => return Err(PingError::Io),
            Err(error) if error.kind() == io::ErrorKind::Interrupted => {}
            Err(error) if error.kind() == io::ErrorKind::WouldBlock => {
                wait(&socket, libc::POLLOUT, deadline)?;
            }
            Err(error) => return Err(error.into()),
        }
    }

    // One extra byte makes every oversized datagram invalid even if truncated.
    let mut reply = [0_u8; MAX_REPLY + 1];
    loop {
        ensure_time(deadline)?;
        match socket.recv(&mut reply) {
            Ok(length) => {
                ensure_time(deadline)?;
                return if &reply[..length] == b"PONG\n" {
                    Ok(())
                } else {
                    Err(PingError::InvalidResponse)
                };
            }
            Err(error) if error.kind() == io::ErrorKind::Interrupted => {}
            Err(error) if error.kind() == io::ErrorKind::WouldBlock => {
                wait(&socket, libc::POLLIN, deadline)?;
            }
            Err(error) => return Err(error.into()),
        }
    }
}

fn ensure_time(deadline: Instant) -> Result<Duration, PingError> {
    let remaining = deadline.saturating_duration_since(Instant::now());
    if remaining.is_zero() {
        Err(PingError::TimedOut)
    } else {
        Ok(remaining)
    }
}

fn wait(socket: &UnixDatagram, events: i16, deadline: Instant) -> Result<(), PingError> {
    loop {
        let remaining = ensure_time(deadline)?;
        // Round up sub-millisecond remainders, always preserving the same deadline.
        let timeout = i32::try_from(remaining.as_nanos().div_ceil(1_000_000)).map_err(|_| PingError::Io)?;
        let mut descriptor = libc::pollfd {
            fd: socket.as_raw_fd(),
            events,
            revents: 0,
        };
        // SAFETY: the single pollfd is valid for this synchronous call; socket
        // stays alive, and the timeout is bounded by the exchange's 500 ms cap.
        let result = unsafe { libc::poll(&raw mut descriptor, 1, timeout) };
        if result < 0 {
            let error = io::Error::last_os_error();
            if error.kind() == io::ErrorKind::Interrupted {
                continue;
            }
            return Err(error.into());
        }
        if descriptor.revents & libc::POLLNVAL != 0 {
            return Err(PingError::Io);
        }
        if descriptor.revents & (events | libc::POLLERR | libc::POLLHUP) != 0 {
            return Ok(());
        }
        // Timeout and spurious wakeups both recheck the original deadline.
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::symlink;
    use std::path::PathBuf;
    use std::thread;

    struct Endpoint {
        directory: PathBuf,
        path: PathBuf,
    }

    impl Endpoint {
        fn new() -> Self {
            let directory = std::env::temp_dir().join(format!(
                "wifi7-control-test-{}-{}",
                std::process::id(),
                NEXT_SOCKET.fetch_add(1, Ordering::Relaxed)
            ));
            std::fs::create_dir(&directory).expect("unique test directory");
            Self {
                path: directory.join("control"),
                directory,
            }
        }

        fn bind(&self) -> UnixDatagram {
            let socket = UnixDatagram::bind(&self.path).expect("test server");
            socket
                .set_read_timeout(Some(Duration::from_secs(2)))
                .expect("server timeout");
            socket
        }
    }

    impl Drop for Endpoint {
        fn drop(&mut self) {
            let _ = std::fs::remove_file(&self.path);
            let _ = std::fs::remove_dir(&self.directory);
        }
    }

    fn exchange(reply: Vec<u8>) -> Result<(), PingError> {
        let endpoint = Endpoint::new();
        let server = endpoint.bind();
        let worker = thread::spawn(move || {
            let mut message = [0_u8; 16];
            let (length, sender) = server.recv_from(&mut message).expect("PING request");
            assert_eq!(&message[..length], b"PING");
            assert!(sender.as_abstract_name().is_some());
            server.send_to_addr(&reply, &sender).expect("test reply");
        });
        let result = ping(&endpoint.path, MAX_TIMEOUT);
        worker.join().expect("server thread");
        result
    }

    #[test]
    fn literal_ping_accepts_exact_pong() {
        assert_eq!(exchange(b"PONG\n".to_vec()), Ok(()));
    }

    #[test]
    fn rejects_non_pong_and_protocol_variations() {
        for reply in [b"FAIL\n".as_slice(), b"PONG", b"PONG\n\0", b"", b"<3>event\n"] {
            assert_eq!(exchange(reply.to_vec()), Err(PingError::InvalidResponse));
        }
    }

    #[test]
    fn oversized_datagram_cannot_be_mistaken_for_pong() {
        let mut reply = b"PONG\n".to_vec();
        reply.resize(MAX_REPLY * 2, b'x');
        assert_eq!(exchange(reply), Err(PingError::InvalidResponse));
    }

    #[test]
    fn silent_server_hits_one_bounded_deadline() {
        let endpoint = Endpoint::new();
        let _server = endpoint.bind();
        let start = Instant::now();
        assert_eq!(
            ping(&endpoint.path, Duration::from_millis(25)),
            Err(PingError::TimedOut)
        );
        assert!(start.elapsed() >= Duration::from_millis(25));
        assert!(start.elapsed() < Duration::from_secs(1));
    }

    #[test]
    fn caller_cannot_extend_timeout_past_500_ms() {
        let endpoint = Endpoint::new();
        let _server = endpoint.bind();
        let start = Instant::now();
        assert_eq!(
            ping(&endpoint.path, Duration::from_secs(30)),
            Err(PingError::TimedOut)
        );
        assert!(start.elapsed() >= MAX_TIMEOUT);
        assert!(start.elapsed() < Duration::from_secs(2));
    }

    #[test]
    fn missing_regular_and_symlink_paths_are_unavailable() {
        let endpoint = Endpoint::new();
        assert_eq!(ping(&endpoint.path, MAX_TIMEOUT), Err(PingError::Unavailable));
        std::fs::write(&endpoint.path, b"not a socket").expect("regular file");
        assert_eq!(ping(&endpoint.path, MAX_TIMEOUT), Err(PingError::Unavailable));
        std::fs::remove_file(&endpoint.path).expect("remove regular file");
        let real = Endpoint::new();
        let _server = real.bind();
        symlink(&real.path, &endpoint.path).expect("socket symlink");
        assert_eq!(ping(&endpoint.path, MAX_TIMEOUT), Err(PingError::Unavailable));
    }

    #[test]
    fn stale_socket_is_unavailable() {
        let endpoint = Endpoint::new();
        drop(endpoint.bind());
        assert_eq!(ping(&endpoint.path, MAX_TIMEOUT), Err(PingError::Unavailable));
    }
}
