//! Unix socket bind for the daemon.
//!
//! The socket directory is the same trusted directory the config loader accepts.
//! The socket is created inside that held directory through `/proc/self/fd`,
//! under a restrictive umask, then forced to mode `0600`. Linux `fstat` on a
//! Unix socket descriptor returns the sockfs node, not the directory entry, so
//! the identity that detects a path replacement is the `statat(AT_SYMLINK_NOFOLLOW)`
//! inode captured on the directory fd immediately after bind and checked again
//! before `listen`. A different inode, a non-socket, or a mode or owner other
//! than the expected `0600` refuses startup. Umask is restored immediately so a
//! later `0444` copy is not stripped.

use std::ffi::{CString, OsStr};
use std::os::fd::{AsFd, AsRawFd, OwnedFd};
use std::path::Path;
use std::sync::{Mutex, PoisonError};

use rustix::fs::{AtFlags, FileType, Mode, fchmod, statat};
use rustix::io::Errno;
use rustix::net::{AddressFamily, SocketFlags, SocketType, bind, listen, socket_with};
use rustix::process::umask;

use crate::config::{self, ConfigError, ROOT_OWNER};

const SOCKET_MODE: u32 = 0o600;
const BIND_UMASK: u32 = 0o177;
const BACKLOG: i32 = 16;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(crate) enum ListenError {
    Unavailable,
    Ownership,
    Permissions,
    Symlink,
    NotDirectory,
    Replaced,
    NotSocket,
    Exists,
}

pub(crate) struct BoundSocket {
    fd: OwnedFd,
    directory: OwnedFd,
    name: CString,
    dev: u64,
    ino: u64,
}

/// Binds the daemon socket and requires a root-owned mode `0600` inode.
///
/// # Errors
///
/// Returns a closed [`ListenError`] when the directory is not trusted, the
/// name already exists, or the bound inode is not the root-owned `0600` socket
/// still linked at that name.
pub(crate) fn bind_for_daemon(socket_path: &Path) -> Result<OwnedFd, ListenError> {
    bind_with_owner(socket_path, ROOT_OWNER)
}

pub(crate) fn bind_with_owner(
    socket_path: &Path,
    expected_owner: u32,
) -> Result<OwnedFd, ListenError> {
    let (parent, name) = split_socket(socket_path)?;
    let directory = config::open_trusted_directory(&parent, expected_owner).map_err(from_config)?;
    let bound = create_bound(&directory, &name)?;
    confirm_bound(&bound, expected_owner)?;
    listen(&bound.fd, BACKLOG).map_err(|_| ListenError::Unavailable)?;
    confirm_bound(&bound, expected_owner)?;
    Ok(bound.fd)
}

pub(crate) fn confirm_bound(bound: &BoundSocket, expected_owner: u32) -> Result<(), ListenError> {
    let named = statat(&bound.directory, &bound.name, AtFlags::SYMLINK_NOFOLLOW)
        .map_err(|_| ListenError::Replaced)?;
    if named.st_dev != bound.dev || named.st_ino != bound.ino {
        return Err(ListenError::Replaced);
    }
    if FileType::from_raw_mode(named.st_mode) != FileType::Socket {
        return Err(ListenError::NotSocket);
    }
    if named.st_mode & 0o7777 != SOCKET_MODE {
        return Err(ListenError::Permissions);
    }
    if named.st_uid != expected_owner {
        return Err(ListenError::Ownership);
    }
    Ok(())
}

fn create_bound(directory: &OwnedFd, name: &OsStr) -> Result<BoundSocket, ListenError> {
    create_bound_with(directory, name, true)
}

#[cfg(test)]
fn create_bound_permissive(directory: &OwnedFd, name: &OsStr) -> Result<BoundSocket, ListenError> {
    create_bound_with(directory, name, false)
}

fn create_bound_with(
    directory: &OwnedFd,
    name: &OsStr,
    lock_mode: bool,
) -> Result<BoundSocket, ListenError> {
    let name_text = name.to_str().ok_or(ListenError::Unavailable)?;
    if name_text.is_empty()
        || name_text.contains('/')
        || name_text.contains('\0')
        || name_text == "."
        || name_text == ".."
    {
        return Err(ListenError::Unavailable);
    }
    let proc_path = format!("/proc/self/fd/{}/{name_text}", directory.as_raw_fd());
    let address = rustix::net::SocketAddrUnix::new(proc_path.as_str())
        .map_err(|_| ListenError::Unavailable)?;
    let fd = socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None::<rustix::net::Protocol>,
    )
    .map_err(|_| ListenError::Unavailable)?;
    let mask = if lock_mode { BIND_UMASK } else { 0 };
    with_umask(mask, || {
        bind(fd.as_fd(), &address).map_err(|error| {
            if error == Errno::ADDRINUSE || error == Errno::EXIST {
                ListenError::Exists
            } else {
                ListenError::Unavailable
            }
        })?;
        if lock_mode {
            fchmod(fd.as_fd(), Mode::from_bits_truncate(SOCKET_MODE))
                .map_err(|_| ListenError::Unavailable)?;
        }
        Ok(())
    })?;
    let name = CString::new(name_text).map_err(|_| ListenError::Unavailable)?;
    let named = statat(directory, &name, AtFlags::SYMLINK_NOFOLLOW)
        .map_err(|_| ListenError::Unavailable)?;
    if FileType::from_raw_mode(named.st_mode) != FileType::Socket {
        return Err(ListenError::NotSocket);
    }
    let directory = rustix::io::dup(directory).map_err(|_| ListenError::Unavailable)?;
    Ok(BoundSocket {
        fd,
        directory,
        name,
        dev: named.st_dev,
        ino: named.st_ino,
    })
}

fn split_socket(path: &Path) -> Result<(std::path::PathBuf, std::ffi::OsString), ListenError> {
    let parent = path.parent().ok_or(ListenError::Unavailable)?;
    let name = path.file_name().ok_or(ListenError::Unavailable)?;
    if parent.as_os_str().is_empty() || name.is_empty() {
        return Err(ListenError::Unavailable);
    }
    Ok((parent.to_path_buf(), name.to_os_string()))
}

fn from_config(error: ConfigError) -> ListenError {
    match error {
        ConfigError::Ownership => ListenError::Ownership,
        ConfigError::Permissions => ListenError::Permissions,
        ConfigError::Symlink => ListenError::Symlink,
        ConfigError::NotDirectory => ListenError::NotDirectory,
        ConfigError::Unavailable
        | ConfigError::NotRegular
        | ConfigError::LinkCount
        | ConfigError::Parse
        | ConfigError::RootIdentity
        | ConfigError::WorkerIsBackend
        | ConfigError::Limits
        | ConfigError::Runtime(_) => ListenError::Unavailable,
    }
}

fn with_umask<T>(
    mask: u32,
    body: impl FnOnce() -> Result<T, ListenError>,
) -> Result<T, ListenError> {
    static LOCK: Mutex<()> = Mutex::new(());
    #[cfg(test)]
    assert!(
        tests::in_isolated_process(),
        "umask is process-wide: run this test through isolated_test! so it cannot strip the modes of tests running beside it"
    );
    let _guard = LOCK.lock().unwrap_or_else(PoisonError::into_inner);
    let previous = umask(Mode::from_bits_truncate(mask));
    let restore = RestoreUmask(previous);
    let result = body();
    drop(restore);
    result
}

struct RestoreUmask(Mode);

impl Drop for RestoreUmask {
    fn drop(&mut self) {
        umask(self.0);
    }
}

#[cfg(test)]
mod tests {
    use super::{
        ListenError, bind_for_daemon, bind_with_owner, confirm_bound, create_bound,
        create_bound_permissive,
    };
    use std::fs;
    use std::os::unix::fs::{FileTypeExt, MetadataExt, PermissionsExt, symlink};
    use std::path::PathBuf;
    use std::process::Command;
    use std::sync::atomic::{AtomicU64, Ordering};

    static NEXT: AtomicU64 = AtomicU64::new(1);

    const ISOLATED: &str = "STORECORE_MEDIA_BROKER_LISTEN_ISOLATED";

    pub(super) fn in_isolated_process() -> bool {
        std::env::var_os(ISOLATED).is_some()
    }

    /// Runs `body` in a re-executed copy of the test binary. Binding changes the
    /// umask of the whole process, so in the shared test process it would strip
    /// the modes of any other test creating a file or directory at that moment.
    fn isolated(name: &str, body: impl FnOnce()) {
        if in_isolated_process() {
            body();
            return;
        }
        let output = Command::new(std::env::current_exe().expect("test binary"))
            .args(["--exact", name, "--test-threads=1"])
            .env(ISOLATED, "1")
            .output()
            .expect("spawn isolated test");
        let stdout = String::from_utf8_lossy(&output.stdout);
        let stderr = String::from_utf8_lossy(&output.stderr);
        assert!(
            output.status.success() && stdout.contains("1 passed"),
            "isolated test {name} failed or matched no test\n{stdout}\n{stderr}"
        );
    }

    macro_rules! isolated_test {
        ($(fn $name:ident() $body:block)+) => {
            $(
                #[test]
                fn $name() {
                    isolated(concat!("listen::tests::", stringify!($name)), || $body);
                }
            )+
        };
    }

    #[test]
    fn the_daemon_entry_rejects_a_runner_owned_socket_directory() {
        let fixture = Fixture::new(0o700);
        assert_eq!(
            bind_for_daemon(&fixture.socket).map(|_| ()),
            Err(ListenError::Ownership)
        );
    }

    #[test]
    fn a_lax_socket_directory_is_rejected() {
        let fixture = Fixture::new(0o755);
        assert_eq!(
            bind_with_owner(&fixture.socket, fixture.owner).map(|_| ()),
            Err(ListenError::Permissions)
        );
    }

    isolated_test! {
    fn a_private_directory_binds_a_mode_0600_socket_for_its_owner() {
        let fixture = Fixture::new(0o700);
        bind_with_owner(&fixture.socket, fixture.owner).expect("bind");
        let metadata = fs::symlink_metadata(&fixture.socket).expect("stat");
        assert!(metadata.file_type().is_socket());
        assert_eq!(metadata.mode() & 0o7777, 0o600);
        assert_eq!(metadata.uid(), fixture.owner);
    }

    fn a_socket_whose_mode_or_owner_is_not_the_expected_one_is_rejected() {
        let fixture = Fixture::new(0o700);
        let directory =
            crate::config::open_trusted_directory(&fixture.root, fixture.owner).expect("dir");
        let permissive =
            create_bound_permissive(&directory, std::ffi::OsStr::new("broker.sock")).expect("bind");
        let metadata = fs::symlink_metadata(&fixture.socket).expect("stat");
        assert_ne!(metadata.mode() & 0o7777, 0o600);
        assert_eq!(
            confirm_bound(&permissive, fixture.owner),
            Err(ListenError::Permissions)
        );

        let owned = Fixture::new(0o700);
        let directory =
            crate::config::open_trusted_directory(&owned.root, owned.owner).expect("dir");
        let bound = create_bound(&directory, std::ffi::OsStr::new("broker.sock")).expect("bind");
        assert_eq!(confirm_bound(&bound, 0), Err(ListenError::Ownership));
    }

    fn replacing_the_socket_path_between_bind_and_confirm_is_detected() {
        let fixture = Fixture::new(0o700);
        let directory =
            crate::config::open_trusted_directory(&fixture.root, fixture.owner).expect("dir");
        let bound = create_bound(&directory, std::ffi::OsStr::new("broker.sock")).expect("bind");
        fs::rename(&fixture.socket, fixture.root.join("held.sock")).expect("rename");
        let other =
            create_bound(&directory, std::ffi::OsStr::new("broker.sock")).expect("replacement");
        assert_eq!(
            confirm_bound(&bound, fixture.owner),
            Err(ListenError::Replaced)
        );
        drop(other);
    }

    fn a_symlink_at_the_socket_name_is_not_followed() {
        let fixture = Fixture::new(0o700);
        let target = fixture.root.join("target");
        fs::write(&target, b"keep").expect("target");
        symlink(&target, &fixture.socket).expect("symlink");
        assert_eq!(
            bind_with_owner(&fixture.socket, fixture.owner).map(|_| ()),
            Err(ListenError::Exists)
        );
        assert_eq!(fs::read(&target).expect("target bytes"), b"keep");
    }

    fn chmod_between_bind_and_confirm_is_rejected() {
        let fixture = Fixture::new(0o700);
        let directory =
            crate::config::open_trusted_directory(&fixture.root, fixture.owner).expect("dir");
        let bound = create_bound(&directory, std::ffi::OsStr::new("broker.sock")).expect("bind");
        fs::set_permissions(&fixture.socket, fs::Permissions::from_mode(0o666)).expect("chmod");
        assert_eq!(
            confirm_bound(&bound, fixture.owner),
            Err(ListenError::Permissions)
        );
    }
    }

    struct Fixture {
        root: PathBuf,
        socket: PathBuf,
        owner: u32,
    }

    impl Fixture {
        fn new(mode: u32) -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-listen-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("root");
            fs::set_permissions(&root, fs::Permissions::from_mode(mode)).expect("mode");
            Self {
                socket: root.join("broker.sock"),
                root,
                owner: rustix::process::geteuid().as_raw(),
            }
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }
}
