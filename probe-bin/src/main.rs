#[cfg(target_os = "linux")]
mod linux_probe {
    use std::ffi::CStr;
    use std::io;
    use std::net::{TcpListener, TcpStream};
    use std::os::fd::AsRawFd;
    use std::thread;
    use std::time::Duration;

    const TCP_ULP: libc::c_int = 31;

    pub fn run(op: &str) -> i32 {
        let uid = unsafe { libc::getuid() };
        let pid = std::process::id();

        match op {
            "memfd" => {
                let name = c"cg_probe";
                let rc = unsafe { libc::syscall(libc::SYS_memfd_create, name.as_ptr(), 1u32) };
                if rc >= 0 {
                    unsafe { libc::close(rc as libc::c_int) };
                }
                report(uid, pid, op, rc)
            }
            "userfaultfd" => {
                let rc = unsafe { libc::syscall(libc::SYS_userfaultfd, 0i32) };
                if rc >= 0 {
                    unsafe { libc::close(rc as libc::c_int) };
                }
                report(uid, pid, op, rc)
            }
            "ptrace" => {
                // PTRACE_TRACEME (0) or invalid pid (-1) cleanly triggers kprobe/__arm64_sys_ptrace
                let rc = unsafe { libc::syscall(libc::SYS_ptrace, 16isize, -1i32, 0usize, 0usize) };
                report(uid, pid, op, rc)
            }
            "bpf" => {
                // BPF_PROG_GET_NEXT_ID with zero args triggers kprobe/__arm64_sys_bpf safely
                let rc = unsafe { libc::syscall(libc::SYS_bpf, 12i32, 0usize, 0usize) };
                report(uid, pid, op, rc)
            }
            "splice" => {
                let mut fds = [-1i32; 2];
                let _ = unsafe { libc::pipe2(fds.as_mut_ptr(), libc::O_CLOEXEC) };
                let rc = unsafe {
                    libc::syscall(
                        libc::SYS_splice,
                        fds[0],
                        0usize,
                        fds[1],
                        0usize,
                        0usize,
                        0u32,
                    )
                };
                for fd in fds {
                    if fd >= 0 {
                        unsafe { libc::close(fd) };
                    }
                }
                report(uid, pid, op, rc)
            }
            "unshare" => {
                let rc = unsafe { libc::syscall(libc::SYS_unshare, libc::CLONE_NEWUSER) };
                report(uid, pid, op, rc)
            }
            "perf" | "perf_event_open" => {
                let rc = unsafe {
                    libc::syscall(libc::SYS_perf_event_open, 0usize, 0i32, -1i32, -1i32, 0u64)
                };
                report(uid, pid, op, rc)
            }
            "io_uring" | "io_uring_setup" => {
                let rc = unsafe { libc::syscall(libc::SYS_io_uring_setup, 1u32, 0usize) };
                report(uid, pid, op, rc)
            }
            "ktls" => run_ktls_probe(uid, pid),
            _ => {
                eprintln!("unknown probe op: {op}");
                2
            }
        }
    }

    fn run_ktls_probe(uid: u32, pid: u32) -> i32 {
        let listener = match TcpListener::bind("127.0.0.1:0") {
            Ok(l) => l,
            Err(err) => {
                println!("uid={uid} pid={pid} ktls: bind failed: {err}");
                return 1;
            }
        };
        let addr = match listener.local_addr() {
            Ok(a) => a,
            Err(err) => {
                println!("uid={uid} pid={pid} ktls: local_addr failed: {err}");
                return 1;
            }
        };

        thread::spawn(move || {
            if let Ok((_conn, _)) = listener.accept() {
                thread::sleep(Duration::from_millis(200));
            }
        });

        let stream = match TcpStream::connect_timeout(&addr, Duration::from_secs(2)) {
            Ok(s) => s,
            Err(err) => {
                println!("uid={uid} pid={pid} ktls: connect failed: {err}");
                return 1;
            }
        };

        let tls_name: &CStr = c"tls";
        let rc = unsafe {
            libc::setsockopt(
                stream.as_raw_fd(),
                libc::IPPROTO_TCP,
                TCP_ULP,
                tls_name.as_ptr().cast(),
                tls_name.to_bytes_with_nul().len() as libc::socklen_t,
            )
        };
        let code = report(uid, pid, "ktls", rc as libc::c_long);
        drop(stream);
        code
    }

    fn report(uid: u32, pid: u32, op: &str, rc: libc::c_long) -> i32 {
        if rc >= 0 {
            println!("uid={uid} pid={pid} {op}: rc={rc} (ok)");
        } else {
            let err = io::Error::last_os_error();
            let errno = err.raw_os_error().unwrap_or(0);
            println!("uid={uid} pid={pid} {op}: rc={rc} errno={errno} ({err})");
        }
        0
    }
}

#[cfg(not(target_os = "linux"))]
mod linux_probe {
    pub fn run(op: &str) -> i32 {
        eprintln!("probe-bin op '{op}' is only supported on Linux/Android");
        1
    }
}

fn main() {
    let op = std::env::args()
        .nth(1)
        .unwrap_or_else(|| "help".to_string());
    if op == "help" || op == "--help" || op == "-h" {
        println!(
            "Usage: probe-bin <ktls|memfd|userfaultfd|ptrace|splice|bpf|unshare|perf|io_uring>"
        );
        return;
    }
    std::process::exit(linux_probe::run(&op));
}
