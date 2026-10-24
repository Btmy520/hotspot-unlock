mod netlink;

use std::collections::{BTreeMap, BTreeSet};
use std::ffi::CString;
use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::os::unix::fs::{MetadataExt, OpenOptionsExt, PermissionsExt};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

type Result<T> = std::result::Result<T, &'static str>;
const HOSTAPD: &str = "/vendor/bin/hw/hostapd";
const GET_SYSCALL_INFO: u32 = 0x420e;
const PACKET_LIMIT: usize = 65_536;
const TOTAL_LIMIT: usize = 4 * 1024 * 1024;
const EVENT_LIMIT: usize = 8192;

struct Options {
    session: String,
    ifindex: u32,
    seconds: u64,
}

impl Options {
    fn parse(arguments: &[String]) -> Result<Self> {
        if arguments.len() != 6
            || arguments[0] != "--session"
            || arguments[2] != "--ifindex"
            || arguments[4] != "--seconds"
        {
            return Err("usage_session_uuid_ifindex_number_seconds_number");
        }
        let session = &arguments[1];
        if session.len() != 36
            || session.bytes().enumerate().any(|(i, b)| {
                if matches!(i, 8 | 13 | 18 | 23) {
                    b != b'-'
                } else {
                    !b.is_ascii_digit() && !(b'a'..=b'f').contains(&b)
                }
            })
        {
            return Err("invalid_session_uuid");
        }
        let ifindex = arguments[3].parse::<u32>().map_err(|_| "invalid_ifindex")?;
        let seconds = arguments[5].parse::<u64>().map_err(|_| "invalid_seconds")?;
        if ifindex == 0 || !(5..=180).contains(&seconds) {
            return Err("parameters_out_of_range");
        }
        Ok(Self {
            session: session.clone(),
            ifindex,
            seconds,
        })
    }
}

struct Output {
    file: File,
    started: Instant,
    count: usize,
}

impl Output {
    fn event(&mut self, tid: i32, body: &str) -> Result<()> {
        if self.count >= EVENT_LIMIT {
            return Err("event_limit");
        }
        let body = body.strip_prefix('{').ok_or("internal_event_shape")?;
        writeln!(
            self.file,
            "{{\"elapsed_us\":{},\"tid\":{tid},{body}",
            self.started.elapsed().as_micros()
        )
        .map_err(|_| "output_write_failed")?;
        self.file.flush().map_err(|_| "output_flush_failed")?;
        self.count += 1;
        Ok(())
    }
}

fn trace(request: impl TryInto<u32>, pid: i32, address: usize, data: usize) -> Result<i64> {
    let request: u32 = request.try_into().map_err(|_| "invalid_ptrace_request")?;
    let value = unsafe {
        libc::ptrace(
            request as _,
            pid,
            address as *mut libc::c_void,
            data as *mut libc::c_void,
        )
    };
    if value == -1 {
        Err("ptrace_failed")
    } else {
        Ok(value as i64)
    }
}

fn memory(pid: i32, address: u64, length: usize) -> Result<Vec<u8>> {
    if address == 0 || length > PACKET_LIMIT || address.checked_add(length as u64).is_none() {
        return Err("invalid_memory_range");
    }
    let mut buffer = vec![0_u8; length];
    if length == 0 {
        return Ok(buffer);
    }
    let local = libc::iovec {
        iov_base: buffer.as_mut_ptr().cast(),
        iov_len: length,
    };
    let remote = libc::iovec {
        iov_base: address as usize as *mut libc::c_void,
        iov_len: length,
    };
    let copied = unsafe { libc::process_vm_readv(pid, &local, 1, &remote, 1, 0) };
    if copied == length as isize {
        return Ok(buffer);
    }
    // UID changes can make process_vm_readv unavailable even to an existing
    // tracer. PEEKDATA retains ptrace's established relationship; no policy edit.
    for offset in (0..length).step_by(8) {
        unsafe {
            *libc::__errno_location() = 0;
        }
        let word = unsafe {
            libc::ptrace(
                libc::PTRACE_PEEKDATA,
                pid,
                (address as usize + offset) as *mut libc::c_void,
                std::ptr::null_mut::<libc::c_void>(),
            )
        };
        if word == -1 && unsafe { *libc::__errno_location() } != 0 {
            return Err("tracee_memory_unreadable");
        }
        let bytes = (word as u64).to_ne_bytes();
        let count = (length - offset).min(8);
        buffer[offset..offset + count].copy_from_slice(&bytes[..count]);
    }
    Ok(buffer)
}

fn u64_at(data: &[u8], at: usize) -> Result<u64> {
    Ok(u64::from_ne_bytes(
        data.get(at..at + 8)
            .ok_or("short_u64")?
            .try_into()
            .map_err(|_| "short_u64")?,
    ))
}

fn message_buffer(pid: i32, address: u64, received: Option<usize>) -> Result<Vec<u8>> {
    // The tracee is an ELF64 little-endian AArch64 process; msghdr has this ABI.
    let header = memory(pid, address, 56)?;
    let name_address = u64_at(&header, 0)?;
    let name_length = netlink::u32_at(&header, 8)?;
    if name_length < 12 {
        return Err("netlink_peer_not_confirmed");
    }
    let peer = memory(pid, name_address, 12)?;
    if peer[..2] != (libc::AF_NETLINK as u16).to_ne_bytes() || netlink::u32_at(&peer, 4)? != 0 {
        return Err("netlink_peer_not_kernel");
    }
    let vector_address = u64_at(&header, 16)?;
    let vector_count = usize::try_from(u64_at(&header, 24)?).map_err(|_| "invalid_vector_count")?;
    if !(1..=32).contains(&vector_count) {
        return Err("invalid_vector_count");
    }
    let vectors = memory(pid, vector_address, vector_count * 16)?;
    let mut remaining = received.unwrap_or(PACKET_LIMIT);
    if remaining > PACKET_LIMIT {
        return Err("packet_limit");
    }
    let mut bytes = Vec::new();
    for i in 0..vector_count {
        let pointer = u64_at(&vectors, i * 16)?;
        let capacity =
            usize::try_from(u64_at(&vectors, i * 16 + 8)?).map_err(|_| "invalid_vector_length")?;
        let length = if received.is_some() {
            capacity.min(remaining)
        } else {
            capacity
        };
        if length > PACKET_LIMIT - bytes.len() {
            return Err("packet_limit");
        }
        if length != 0 {
            bytes.extend(memory(pid, pointer, length)?);
        }
        remaining = remaining.saturating_sub(length);
        if received.is_some() && remaining == 0 {
            break;
        }
    }
    if received.is_some() && remaining != 0 {
        return Err("truncated_receive");
    }
    Ok(bytes)
}

#[derive(Clone, Copy)]
enum Pending {
    Socket,
    Close(i32),
    Duplicate,
    Send { fd: i32, message: u64 },
    Receive { fd: i32, message: u64 },
    ExtAck { fd: i32, enabled: bool },
}

#[derive(Default)]
struct Task {
    pending: Option<Pending>,
    outgoing: Option<Vec<u8>>,
}

struct Monitor {
    child: i32,
    start_time: u64,
    tasks: BTreeMap<i32, Task>,
    generic_sockets: BTreeSet<i32>,
    decoder: netlink::Decoder,
    bytes: usize,
    output: Output,
    exec_seen: bool,
    child_exit: Option<i32>,
}

fn start_time(pid: i32) -> Result<u64> {
    let value = fs::read_to_string(format!("/proc/{pid}/stat"))
        .map_err(|_| "process_identity_unreadable")?;
    value
        .rsplit_once(')')
        .ok_or("invalid_process_stat")?
        .1
        .split_whitespace()
        .nth(19)
        .ok_or("short_process_stat")?
        .parse()
        .map_err(|_| "invalid_start_time")
}

impl Monitor {
    fn identity(&self) -> bool {
        start_time(self.child) == Ok(self.start_time)
    }

    fn syscall(&mut self, tid: i32) -> Result<()> {
        // UAPI struct ptrace_syscall_info is 88 bytes. Entry nr/args and exit
        // result overlap at byte 24. This avoids toggles desynchronizing on signals.
        let mut info = [0_u64; 11];
        let length = trace(GET_SYSCALL_INFO, tid, 88, info.as_mut_ptr() as usize)?;
        let bytes = unsafe { std::slice::from_raw_parts(info.as_ptr().cast::<u8>(), 88) };
        if length < 24 {
            return Err("short_syscall_info");
        }
        #[cfg(target_arch = "aarch64")]
        const ARCH: u32 = 0xc00000b7;
        #[cfg(target_arch = "x86_64")]
        const ARCH: u32 = 0xc000003e;
        if netlink::u32_at(bytes, 4)? != ARCH {
            return Err("unexpected_tracee_arch");
        }
        match bytes[0] {
            1 => {
                if length < 80 {
                    return Err("short_syscall_entry");
                }
                let nr = u64_at(bytes, 24)? as i64;
                let mut args = [0_u64; 6];
                for (index, argument) in args.iter_mut().enumerate() {
                    *argument = u64_at(bytes, 32 + index * 8)?;
                }
                self.entry(tid, nr, args)
            }
            2 => {
                if length < 33 {
                    return Err("short_syscall_exit");
                }
                self.exit(tid, u64_at(bytes, 24)? as i64)
            }
            _ => Err("unexpected_syscall_stop"),
        }
    }

    fn entry(&mut self, tid: i32, nr: i64, args: [u64; 6]) -> Result<()> {
        let fd = i32::try_from(args[0]).unwrap_or(-1);
        let pending =
            if nr == libc::SYS_socket && args[0] == libc::AF_NETLINK as u64 && args[2] == 16 {
                Some(Pending::Socket)
            } else if nr == libc::SYS_close && self.generic_sockets.contains(&fd) {
                Some(Pending::Close(fd))
            } else if (nr == libc::SYS_dup
                || nr == libc::SYS_dup3
                || (nr == libc::SYS_fcntl
                    && matches!(args[1] as i32, libc::F_DUPFD | libc::F_DUPFD_CLOEXEC)))
                && self.generic_sockets.contains(&fd)
            {
                Some(Pending::Duplicate)
            } else if nr == libc::SYS_sendmsg && self.generic_sockets.contains(&fd) {
                Some(Pending::Send {
                    fd,
                    message: args[1],
                })
            } else if nr == libc::SYS_recvmsg
                && self.generic_sockets.contains(&fd)
                && args[2] & libc::MSG_PEEK as u64 == 0
            {
                Some(Pending::Receive {
                    fd,
                    message: args[1],
                })
            } else if nr == libc::SYS_setsockopt
                && self.generic_sockets.contains(&fd)
                && args[1] == 270
                && args[2] == 11
                && args[4] == 4
            {
                let value = netlink::u32_at(&memory(tid, args[3], 4)?, 0)?;
                Some(Pending::ExtAck {
                    fd,
                    enabled: value != 0,
                })
            } else {
                None
            };
        let outgoing = if let Some(Pending::Send { message, .. }) = pending {
            Some(message_buffer(tid, message, None)?)
        } else {
            None
        };
        let task = self.tasks.get_mut(&tid).ok_or("unknown_task")?;
        task.pending = pending;
        task.outgoing = outgoing;
        Ok(())
    }

    fn exit(&mut self, tid: i32, returned: i64) -> Result<()> {
        let task = self.tasks.get_mut(&tid).ok_or("unknown_task")?;
        let pending = task.pending.take();
        let outgoing = task.outgoing.take();
        match pending {
            Some(Pending::Socket | Pending::Duplicate) if returned >= 0 => {
                let fd = i32::try_from(returned).map_err(|_| "invalid_socket_fd")?;
                self.generic_sockets.insert(fd);
                let status = fs::read_to_string(format!("/proc/{tid}/status"))
                    .map_err(|_| "tracee_status_unreadable")?;
                let uid = status
                    .lines()
                    .find_map(|line| line.strip_prefix("Uid:"))
                    .and_then(|line| line.split_whitespace().nth(1))
                    .and_then(|value| value.parse::<u32>().ok())
                    .ok_or("tracee_uid_unreadable")?;
                self.output.event(tid, &format!("{{\"event\":\"generic_socket_observed\",\"fd\":{fd},\"tracee_euid\":{uid}}}"))?;
            }
            Some(Pending::Close(fd)) if returned == 0 => {
                self.generic_sockets.remove(&fd);
                self.decoder.close_fd(fd);
            }
            Some(Pending::Send { fd, .. }) => {
                let bytes = outgoing.ok_or("missing_send_capture")?;
                self.decode(tid, fd, false, &bytes)?;
                self.output.event(tid, &format!("{{\"event\":\"sendmsg_result\",\"fd\":{fd},\"bytes_requested\":{},\"syscall_return\":{returned}}}", bytes.len()))?;
            }
            Some(Pending::Receive { fd, message }) if returned > 0 => {
                let bytes = message_buffer(tid, message, Some(returned as usize))?;
                self.decode(tid, fd, true, &bytes)?;
            }
            Some(Pending::ExtAck { fd, enabled }) => {
                self.output.event(tid, &format!("{{\"event\":\"ext_ack_socket_option\",\"fd\":{fd},\"requested_enabled\":{enabled},\"syscall_return\":{returned}}}"))?;
            }
            _ => {}
        }
        Ok(())
    }

    fn decode(&mut self, tid: i32, fd: i32, incoming: bool, bytes: &[u8]) -> Result<()> {
        self.bytes = self
            .bytes
            .checked_add(bytes.len())
            .ok_or("byte_counter_overflow")?;
        if self.bytes > TOTAL_LIMIT {
            return Err("total_capture_limit");
        }
        for event in self.decoder.datagram(fd, incoming, bytes)? {
            self.output.event(tid, &event)?;
        }
        Ok(())
    }

    fn run(&mut self, seconds: u64) -> Result<()> {
        let options = libc::PTRACE_O_TRACESYSGOOD
            | libc::PTRACE_O_TRACECLONE
            | libc::PTRACE_O_TRACEEXEC
            | libc::PTRACE_O_EXITKILL;
        trace(libc::PTRACE_SETOPTIONS, self.child, 0, options as usize)?;
        trace(libc::PTRACE_SYSCALL, self.child, 0, 0)?;
        while !self.tasks.is_empty() {
            if self.output.started.elapsed() > Duration::from_secs(seconds) {
                return Err("trace_deadline");
            }
            let mut status = 0;
            let tid = unsafe { libc::waitpid(-1, &mut status, libc::__WALL | libc::WNOHANG) };
            if tid == 0 {
                std::thread::sleep(Duration::from_micros(100));
                continue;
            }
            if tid < 0 {
                return Err("wait_failed");
            }
            if libc::WIFEXITED(status) || libc::WIFSIGNALED(status) {
                self.tasks.remove(&tid);
                if tid == self.child {
                    self.child_exit = Some(if libc::WIFEXITED(status) {
                        libc::WEXITSTATUS(status)
                    } else {
                        128 + libc::WTERMSIG(status)
                    });
                }
                self.output.event(
                    tid,
                    &format!(
                        "{{\"event\":\"tracee_exit\",\"exit_code\":{},\"signal\":{}}}",
                        if libc::WIFEXITED(status) {
                            libc::WEXITSTATUS(status)
                        } else {
                            -1
                        },
                        if libc::WIFSIGNALED(status) {
                            libc::WTERMSIG(status)
                        } else {
                            0
                        }
                    ),
                )?;
                continue;
            }
            if !libc::WIFSTOPPED(status) {
                return Err("unexpected_wait_status");
            }
            if !self.tasks.contains_key(&tid) {
                if !Path::new(&format!("/proc/{}/task/{tid}", self.child)).is_dir() {
                    return Err("non_thread_descendant_refused");
                }
                self.tasks.insert(tid, Task::default());
            }
            let signal = libc::WSTOPSIG(status);
            let event = status >> 16;
            let mut deliver = 0;
            if event == libc::PTRACE_EVENT_EXEC {
                if tid != self.child
                    || self.exec_seen
                    || fs::read_link(format!("/proc/{tid}/exe")).ok().as_deref()
                        != Some(Path::new(HOSTAPD))
                {
                    return Err("unexpected_exec_identity");
                }
                self.exec_seen = true;
                self.output
                    .event(tid, "{\"event\":\"hostapd_exec_observed\"}")?;
            } else if event == libc::PTRACE_EVENT_CLONE {
                let mut created: libc::c_ulong = 0;
                trace(
                    libc::PTRACE_GETEVENTMSG,
                    tid,
                    0,
                    &mut created as *mut _ as usize,
                )?;
                let created = i32::try_from(created).map_err(|_| "invalid_thread_id")?;
                if !Path::new(&format!("/proc/{}/task/{created}", self.child)).is_dir() {
                    return Err("non_thread_descendant_refused");
                }
                self.tasks.entry(created).or_default();
            } else if signal == libc::SIGTRAP | 0x80 {
                self.syscall(tid)?;
            } else if signal != libc::SIGSTOP {
                deliver = signal;
            }
            trace(libc::PTRACE_SYSCALL, tid, 0, deliver as usize)?;
        }
        Ok(())
    }

    fn detach(&mut self) -> bool {
        if self.tasks.is_empty() {
            return true;
        }
        if !self.identity() {
            return false;
        }
        // Signal only the original unreaped child with the same start time.
        if unsafe { libc::kill(self.child, libc::SIGSTOP) } != 0 {
            return false;
        }
        let deadline = Instant::now() + Duration::from_secs(2);
        while !self.tasks.is_empty() && Instant::now() < deadline {
            // A failure can occur while a task is already at a ptrace stop.
            let tids: Vec<i32> = self.tasks.keys().copied().collect();
            for tid in tids {
                if trace(libc::PTRACE_DETACH, tid, 0, 0).is_ok() {
                    self.tasks.remove(&tid);
                }
            }
            if self.tasks.is_empty() {
                break;
            }
            let mut status = 0;
            let tid = unsafe { libc::waitpid(-1, &mut status, libc::__WALL | libc::WNOHANG) };
            if tid > 0 && (libc::WIFEXITED(status) || libc::WIFSIGNALED(status)) {
                self.tasks.remove(&tid);
            }
            std::thread::sleep(Duration::from_millis(1));
        }
        let detached = self.tasks.is_empty();
        if detached && self.identity() {
            unsafe {
                libc::kill(self.child, libc::SIGCONT);
            }
        }
        detached
    }
}

fn private_directory(path: &Path, modes: &[u32]) -> Result<()> {
    let metadata = fs::symlink_metadata(path).map_err(|_| "directory_missing")?;
    if !metadata.is_dir()
        || !modes.contains(&(metadata.mode() & 0o777))
        || fs::canonicalize(path).ok().as_deref() != Some(path)
    {
        return Err("unsafe_directory");
    }
    Ok(())
}

fn no_existing_hostapd() -> Result<()> {
    for entry in fs::read_dir("/proc").map_err(|_| "proc_unavailable")? {
        let entry = entry.map_err(|_| "proc_entry_unavailable")?;
        if entry
            .file_name()
            .to_str()
            .is_some_and(|n| n.bytes().all(|c| c.is_ascii_digit()))
            && fs::read_to_string(entry.path().join("comm"))
                .ok()
                .is_some_and(|n| n.trim() == "hostapd")
        {
            return Err("existing_hostapd_refused");
        }
    }
    Ok(())
}

fn trace_file(stage: &Path, name: &str) -> Result<File> {
    let file = OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(0o600)
        .custom_flags(libc::O_NOFOLLOW | libc::O_CLOEXEC)
        .open(stage.join(name))
        .map_err(|_| "trace_file_creation_failed")?;
    file.set_permissions(fs::Permissions::from_mode(0o600))
        .map_err(|_| "trace_file_permissions_failed")?;
    Ok(file)
}

fn family_request() -> Vec<u8> {
    let mut request = Vec::from(32_u32.to_ne_bytes());
    request.extend(16_u16.to_ne_bytes());
    request.extend(1_u16.to_ne_bytes());
    request.extend(7_u32.to_ne_bytes());
    request.extend(0_u32.to_ne_bytes());
    request.extend([3, 1, 0, 0, 12, 0, 2, 0]);
    request.extend(b"nl80211\0");
    request
}

/// Run after fork using only preallocated buffers and libc system calls.
/// The only Netlink request is CTRL_CMD_GETFAMILY, with no radio mutation.
fn read_only_child(request: &mut [u8], response: &mut [u8]) -> ! {
    unsafe {
        if libc::ptrace(
            libc::PTRACE_TRACEME,
            0,
            std::ptr::null_mut::<libc::c_void>(),
            std::ptr::null_mut::<libc::c_void>(),
        ) == -1
        {
            libc::_exit(122);
        }
        libc::raise(libc::SIGSTOP);
        if libc::geteuid() == 0 && (libc::setgid(1010) != 0 || libc::setuid(1010) != 0) {
            libc::_exit(124);
        }
        let socket = libc::socket(libc::AF_NETLINK, libc::SOCK_RAW, 16);
        if socket < 0 {
            libc::_exit(125);
        }
        let timeout = libc::timeval {
            tv_sec: 1,
            tv_usec: 0,
        };
        libc::setsockopt(
            socket,
            libc::SOL_SOCKET,
            libc::SO_RCVTIMEO,
            (&timeout as *const libc::timeval).cast(),
            std::mem::size_of_val(&timeout) as _,
        );
        let mut address: libc::sockaddr_nl = std::mem::zeroed();
        address.nl_family = libc::AF_NETLINK as _;
        let mut vector = libc::iovec {
            iov_base: request.as_mut_ptr().cast(),
            iov_len: request.len(),
        };
        let mut message: libc::msghdr = std::mem::zeroed();
        message.msg_name = (&mut address as *mut libc::sockaddr_nl).cast();
        message.msg_namelen = std::mem::size_of_val(&address) as _;
        message.msg_iov = &mut vector;
        message.msg_iovlen = 1;
        if libc::sendmsg(socket, &message, 0) != request.len() as isize {
            libc::_exit(126);
        }
        let mut receive_vector = libc::iovec {
            iov_base: response.as_mut_ptr().cast(),
            iov_len: response.len(),
        };
        message.msg_iov = &mut receive_vector;
        if libc::recvmsg(socket, &mut message, 0) <= 0 {
            libc::_exit(127);
        }
        libc::close(socket);
        libc::_exit(0);
    }
}

fn self_test(options: Options) -> Result<()> {
    if unsafe { libc::geteuid() } != 0 {
        return Err("root_required");
    }
    let stage = PathBuf::from(format!("/data/local/tmp/hu-mlo-{}", options.session));
    private_directory(&stage, &[0o700])?;
    let file = trace_file(&stage, "netlink-trace-selftest.jsonl")?;
    let mut request = family_request();
    let mut response = vec![0_u8; PACKET_LIMIT];
    let child = unsafe { libc::fork() };
    if child < 0 {
        return Err("fork_failed");
    }
    if child == 0 {
        read_only_child(&mut request, &mut response);
    }
    supervise(child, file, &options, true)
}

fn execute(options: Options) -> Result<()> {
    if unsafe { libc::geteuid() } != 0 {
        return Err("root_required");
    }
    let stage = PathBuf::from(format!("/data/local/tmp/hu-mlo-{}", options.session));
    let session = PathBuf::from(format!(
        "/data/vendor/wifi/hostapd/hu-mlo-{}",
        options.session
    ));
    private_directory(&stage, &[0o700])?;
    private_directory(&session, &[0o700, 0o770])?;
    if fs::symlink_metadata(session.join("global")).is_ok() {
        return Err("existing_socket_refused");
    }
    no_existing_hostapd()?;
    let file = trace_file(&stage, "netlink-trace.jsonl")?;
    let executable = c"/vendor/bin/hw/hostapd";
    let debug = c"-dd";
    let global_flag = c"-g";
    let global = CString::new(session.join("global").as_os_str().as_encoded_bytes())
        .map_err(|_| "invalid_socket_path")?;
    let arguments = [
        executable.as_ptr(),
        debug.as_ptr(),
        global_flag.as_ptr(),
        global.as_ptr(),
        std::ptr::null(),
    ];
    let null = c"/dev/null";
    let child = unsafe { libc::fork() };
    if child < 0 {
        return Err("fork_failed");
    }
    if child == 0 {
        unsafe {
            let descriptor = libc::open(null.as_ptr(), libc::O_RDWR);
            if descriptor < 0 {
                libc::_exit(120);
            }
            for target in 0..=2 {
                if libc::dup2(descriptor, target) < 0 {
                    libc::_exit(121);
                }
            }
            if descriptor > 2 {
                libc::close(descriptor);
            }
            if libc::ptrace(
                libc::PTRACE_TRACEME,
                0,
                std::ptr::null_mut::<libc::c_void>(),
                std::ptr::null_mut::<libc::c_void>(),
            ) == -1
            {
                libc::_exit(122);
            }
            libc::raise(libc::SIGSTOP);
            libc::execv(executable.as_ptr(), arguments.as_ptr());
            libc::_exit(123);
        }
    }
    supervise(child, file, &options, false)
}

fn supervise(child: i32, file: File, options: &Options, self_test: bool) -> Result<()> {
    let mut status = 0;
    let waited = unsafe { libc::waitpid(child, &mut status, 0) };
    if waited != child || !libc::WIFSTOPPED(status) || libc::WSTOPSIG(status) != libc::SIGSTOP {
        return Err("initial_trace_stop_failed");
    }
    let start_time = match start_time(child) {
        Ok(value) => value,
        Err(label) => {
            // Still our unreaped stopped child; hand it SIGTERM before leaving.
            let _ = trace(libc::PTRACE_DETACH, child, 0, libc::SIGTERM as usize);
            return Err(label);
        }
    };
    let mut monitor = Monitor {
        child,
        start_time,
        tasks: BTreeMap::from([(child, Task::default())]),
        generic_sockets: BTreeSet::new(),
        decoder: netlink::Decoder::new(options.ifindex),
        bytes: 0,
        output: Output {
            file,
            started: Instant::now(),
            count: 0,
        },
        exec_seen: false,
        child_exit: None,
    };
    let mut outcome = monitor.output.event(child, &format!("{{\"event\":\"tracee_started\",\"pid\":{child},\"start_time_ticks\":{start_time},\"expected_ifindex\":{},\"deadline_seconds\":{},\"self_test\":{self_test}}}", options.ifindex, options.seconds))
        .and_then(|()| monitor.run(options.seconds));
    if outcome.is_ok() {
        if self_test && (monitor.child_exit != Some(0) || monitor.decoder.family.is_none()) {
            outcome = Err("self_test_observation_incomplete");
        } else if !self_test && !monitor.exec_seen {
            outcome = Err("hostapd_exec_not_observed");
        }
    }
    let detached = if outcome.is_err() {
        monitor.detach()
    } else {
        true
    };
    let label = outcome.err().unwrap_or("tracee_completed");
    let child_exit = monitor
        .child_exit
        .map_or_else(|| "null".to_owned(), |code| code.to_string());
    monitor.output.event(child, &format!("{{\"event\":\"trace_finished\",\"reason\":\"{label}\",\"detached_or_exited\":{detached},\"captured_bytes\":{},\"family_observed\":{},\"child_exit\":{child_exit},\"self_test\":{self_test}}}", monitor.bytes, monitor.decoder.family.is_some()))?;
    monitor
        .output
        .file
        .sync_all()
        .map_err(|_| "trace_sync_failed")?;
    if !detached {
        return Err("detach_incomplete_exitkill_applies");
    }
    if label != "tracee_completed" {
        return Err(label);
    }
    Ok(())
}

fn main() {
    let arguments: Vec<_> = std::env::args().skip(1).collect();
    if arguments == ["--help"] {
        println!("hu-mlo-netlink-trace [--self-test] --session UUID --ifindex N --seconds 5..180");
        return;
    }
    let outcome = if arguments
        .first()
        .is_some_and(|value| value == "--self-test")
    {
        Options::parse(&arguments[1..]).and_then(self_test)
    } else {
        Options::parse(&arguments).and_then(execute)
    };
    if let Err(label) = outcome {
        eprintln!("{{\"error\":\"{label}\"}}");
        std::process::exit(1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    #[ignore = "Requires host ptrace permission; the current host sandbox rejects PTRACE_TRACEME"]
    fn host_ptrace_observes_only_its_own_read_only_netlink_child() {
        let mut request = family_request();
        let mut response = vec![0_u8; PACKET_LIMIT];
        let log =
            std::env::temp_dir().join(format!("hu-trace-host-test-{}.jsonl", std::process::id()));
        let file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o600)
            .open(&log)
            .unwrap();
        let child = unsafe { libc::fork() };
        assert!(child >= 0);
        if child == 0 {
            read_only_child(&mut request, &mut response);
        }
        let mut status = 0;
        assert_eq!(unsafe { libc::waitpid(child, &mut status, 0) }, child);
        if !libc::WIFSTOPPED(status) {
            fs::remove_file(&log).unwrap();
            panic!("Host sandbox did not permit self-child ptrace");
        }
        let mut monitor = Monitor {
            child,
            start_time: start_time(child).unwrap(),
            tasks: BTreeMap::from([(child, Task::default())]),
            generic_sockets: BTreeSet::new(),
            decoder: netlink::Decoder::new(41),
            bytes: 0,
            output: Output {
                file,
                started: Instant::now(),
                count: 0,
            },
            exec_seen: false,
            child_exit: None,
        };
        let outcome = monitor.run(5);
        if outcome.is_err() {
            assert!(monitor.detach());
        }
        assert_eq!(outcome, Ok(()));
        let contents = fs::read_to_string(&log).unwrap();
        fs::remove_file(log).unwrap();
        assert!(contents.contains("generic_socket_observed"));
        assert!(contents.contains("sendmsg_result"));
        assert!(contents.contains("\"exit_code\":0"));
        assert!(!contents.contains("PRIVATE"));
    }

    #[test]
    fn arguments_refuse_attach_paths_and_unbounded_time() {
        let valid: Vec<String> = [
            "--session",
            "00000000-0000-4000-8000-000000000001",
            "--ifindex",
            "41",
            "--seconds",
            "60",
        ]
        .map(str::to_owned)
        .into();
        assert!(Options::parse(&valid).is_ok());
        for (index, value) in [
            (0, "--pid"),
            (1, "../../other"),
            (3, "0"),
            (5, "0"),
            (5, "181"),
        ] {
            let mut changed = valid.clone();
            changed[index] = value.into();
            assert!(Options::parse(&changed).is_err());
        }
    }
}
