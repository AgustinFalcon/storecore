//! Unix socket bind for the daemon.
//!
//! RED: bind and the post-bind check are not implemented.

use std::ffi::OsStr;
use std::os::fd::OwnedFd;
use std::path::Path;

use crate::config::{ConfigError, ROOT_OWNER};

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

pub(crate) struct BoundSocket;

/// Binds the daemon socket and requires a root-owned mode `0600` inode.
///
/// # Errors
///
/// Returns [`ListenError::Unavailable`] until bind and the `fstatat` check exist.
pub(crate) fn bind_for_daemon(socket_path: &Path) -> Result<OwnedFd, ListenError> {
    bind_with_owner(socket_path, ROOT_OWNER)
}

fn bind_with_owner(_socket_path: &Path, _expected_owner: u32) -> Result<OwnedFd, ListenError> {
    Err(ListenError::Unavailable)
}

pub(crate) fn confirm_bound(_bound: &BoundSocket, _expected_owner: u32) -> Result<(), ListenError> {
    Err(ListenError::Unavailable)
}

fn create_bound(_directory: &OwnedFd, _name: &OsStr) -> Result<BoundSocket, ListenError> {
    Err(ListenError::Unavailable)
}

#[cfg(test)]
fn create_bound_permissive(
    _directory: &OwnedFd,
    _name: &OsStr,
) -> Result<BoundSocket, ListenError> {
    Err(ListenError::Unavailable)
}

#[allow(dead_code)]
fn from_config(error: ConfigError) -> ListenError {
    match error {
        ConfigError::Ownership => ListenError::Ownership,
        ConfigError::Permissions => ListenError::Permissions,
        ConfigError::Symlink => ListenError::Symlink,
        ConfigError::NotDirectory => ListenError::NotDirectory,
        _ => ListenError::Unavailable,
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
    use std::sync::atomic::{AtomicU64, Ordering};

    static NEXT: AtomicU64 = AtomicU64::new(1);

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

    #[test]
    fn a_private_directory_binds_a_mode_0600_socket_for_its_owner() {
        let fixture = Fixture::new(0o700);
        bind_with_owner(&fixture.socket, fixture.owner).expect("bind");
        let metadata = fs::symlink_metadata(&fixture.socket).expect("stat");
        assert!(metadata.file_type().is_socket());
        assert_eq!(metadata.mode() & 0o7777, 0o600);
        assert_eq!(metadata.uid(), fixture.owner);
    }

    #[test]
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

    #[test]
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

    #[test]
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

    #[test]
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
