#![allow(clippy::similar_names)]
//! Root-owned daemon configuration.
//!
//! RED: the loader does not trust or parse a config yet.

use std::path::{Path, PathBuf};

use crate::budget::BudgetLimits;

/// Uid the production daemon requires. [`DaemonConfig::load`] passes this value.
pub const ROOT_OWNER: u32 = 0;

/// Closed failures of the config loader.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ConfigError {
    Unavailable,
    Symlink,
    NotDirectory,
    NotRegular,
    Ownership,
    Permissions,
    LinkCount,
    Parse,
    RootIdentity,
    WorkerIsBackend,
    Limits,
}

/// Identity, paths and budget read from one trusted config file.
#[derive(Clone, Debug, Eq, PartialEq)]
pub struct DaemonConfig {
    backend_uid: u32,
    backend_gid: u32,
    worker_uid: u32,
    worker_gid: u32,
    socket_path: PathBuf,
    journal_path: PathBuf,
    mount_root: PathBuf,
    limits: BudgetLimits,
}

impl DaemonConfig {
    /// Loads a config file that is owned by [`ROOT_OWNER`].
    ///
    /// # Errors
    ///
    /// Returns [`ConfigError::Unavailable`] until the trust walk exists.
    pub fn load(path: &Path) -> Result<Self, ConfigError> {
        Self::open_with_owner(path, ROOT_OWNER)
    }

    fn open_with_owner(_path: &Path, _expected_owner: u32) -> Result<Self, ConfigError> {
        Err(ConfigError::Unavailable)
    }

    #[must_use]
    pub const fn backend_uid(&self) -> u32 {
        self.backend_uid
    }

    #[must_use]
    pub const fn backend_gid(&self) -> u32 {
        self.backend_gid
    }

    #[must_use]
    pub const fn worker_uid(&self) -> u32 {
        self.worker_uid
    }

    #[must_use]
    pub const fn worker_gid(&self) -> u32 {
        self.worker_gid
    }

    #[must_use]
    pub fn socket_path(&self) -> &Path {
        &self.socket_path
    }

    #[must_use]
    pub fn journal_path(&self) -> &Path {
        &self.journal_path
    }

    #[must_use]
    pub fn mount_root(&self) -> &Path {
        &self.mount_root
    }

    #[must_use]
    pub const fn limits(&self) -> BudgetLimits {
        self.limits
    }
}

pub(crate) fn open_trusted_directory(
    _path: &Path,
    _expected_owner: u32,
) -> Result<std::os::fd::OwnedFd, ConfigError> {
    Err(ConfigError::Unavailable)
}

#[cfg(test)]
mod tests {
    use super::{ConfigError, DaemonConfig, ROOT_OWNER};
    use std::fs::{self, OpenOptions};
    use std::io::Write;
    use std::os::unix::fs::{OpenOptionsExt, PermissionsExt, symlink};
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicU64, Ordering};

    static NEXT: AtomicU64 = AtomicU64::new(1);

    #[test]
    fn production_load_rejects_a_tree_the_runner_owns() {
        let fixture = Fixture::new();
        assert_eq!(ROOT_OWNER, 0);
        assert_eq!(
            DaemonConfig::load(&fixture.config),
            Err(ConfigError::Ownership)
        );
    }

    #[test]
    fn owner_mismatch_is_rejected_when_the_mode_is_private() {
        let fixture = Fixture::new();
        let other = other_uid(fixture.owner);
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, other),
            Err(ConfigError::Ownership)
        );
    }

    #[test]
    fn group_or_other_bits_on_the_file_are_rejected() {
        let modes = [0o660_u32, 0o640, 0o604, 0o606, 0o670, 0o607];
        for mode in modes {
            let fixture = Fixture::new();
            fs::set_permissions(&fixture.config, fs::Permissions::from_mode(mode)).expect("mode");
            assert_eq!(
                DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
                Err(ConfigError::Permissions),
                "mode {mode:o}"
            );
        }
    }

    #[test]
    fn group_or_other_bits_on_the_parent_are_rejected() {
        let modes = [0o750_u32, 0o705, 0o770, 0o755];
        for mode in modes {
            let fixture = Fixture::new();
            fs::set_permissions(&fixture.root, fs::Permissions::from_mode(mode)).expect("mode");
            assert_eq!(
                DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
                Err(ConfigError::Permissions),
                "mode {mode:o}"
            );
        }
    }

    #[test]
    fn a_symlink_config_or_parent_is_rejected() {
        let fixture = Fixture::new();
        let linked = fixture.root.join("linked.conf");
        symlink(&fixture.config, &linked).expect("symlink");
        assert_eq!(
            DaemonConfig::open_with_owner(&linked, fixture.owner),
            Err(ConfigError::Symlink)
        );

        let via = Fixture::new();
        let real = via.root.join("real");
        fs::create_dir(&real).expect("real");
        fs::set_permissions(&real, fs::Permissions::from_mode(0o700)).expect("real mode");
        let link = via.root.join("link");
        symlink(&real, &link).expect("parent symlink");
        let config = link.join("broker.conf");
        assert_eq!(
            DaemonConfig::open_with_owner(&config, via.owner),
            Err(ConfigError::Symlink)
        );
    }

    #[test]
    fn a_non_regular_config_is_rejected() {
        let fixture = Fixture::new();
        fs::remove_file(&fixture.config).expect("remove");
        fs::create_dir(&fixture.config).expect("directory");
        fs::set_permissions(&fixture.config, fs::Permissions::from_mode(0o700)).expect("mode");
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::NotRegular)
        );
    }

    #[test]
    fn a_world_writable_ancestor_without_sticky_is_rejected() {
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let ancestor = std::env::temp_dir().join(format!(
            "storecore-media-broker-ancestor-{}-{id}",
            std::process::id()
        ));
        fs::create_dir(&ancestor).expect("ancestor");
        fs::set_permissions(&ancestor, fs::Permissions::from_mode(0o777)).expect("ancestor mode");
        let private = ancestor.join("private");
        fs::create_dir(&private).expect("private");
        fs::set_permissions(&private, fs::Permissions::from_mode(0o700)).expect("private mode");
        let journal = private.join("journal");
        let mounts = private.join("mounts");
        fs::create_dir(&journal).expect("journal");
        fs::create_dir(&mounts).expect("mounts");
        fs::set_permissions(&journal, fs::Permissions::from_mode(0o700)).expect("journal mode");
        fs::set_permissions(&mounts, fs::Permissions::from_mode(0o700)).expect("mounts mode");
        let config = private.join("broker.conf");
        let owner = rustix::process::geteuid().as_raw();
        write_config(
            &config,
            0o600,
            &document(
                &private.join("broker.sock"),
                &journal,
                &mounts,
                10,
                10,
                11,
                11,
            ),
        );
        let result = DaemonConfig::open_with_owner(&config, owner);
        let _ = fs::remove_dir_all(&ancestor);
        assert_eq!(result, Err(ConfigError::Permissions));
    }

    #[test]
    fn naming_the_worker_uid_as_the_backend_is_rejected() {
        let fixture = Fixture::new();
        write_config(
            &fixture.config,
            0o600,
            &document(
                &fixture.socket,
                &fixture.journal,
                &fixture.mounts,
                11,
                10,
                11,
                12,
            ),
        );
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::WorkerIsBackend)
        );
    }

    #[test]
    fn a_root_uid_or_gid_is_rejected() {
        let fixture = Fixture::new();
        for (backend_uid, backend_gid, worker_uid, worker_gid) in [
            (0, 10, 11, 12),
            (10, 0, 11, 12),
            (10, 11, 0, 12),
            (10, 11, 12, 0),
        ] {
            write_config(
                &fixture.config,
                0o600,
                &document(
                    &fixture.socket,
                    &fixture.journal,
                    &fixture.mounts,
                    backend_uid,
                    backend_gid,
                    worker_uid,
                    worker_gid,
                ),
            );
            assert_eq!(
                DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
                Err(ConfigError::RootIdentity),
                "{backend_uid},{backend_gid},{worker_uid},{worker_gid}"
            );
        }
    }

    #[test]
    fn a_lax_socket_journal_or_mount_directory_is_rejected() {
        let fixture = Fixture::new();
        fs::set_permissions(&fixture.root, fs::Permissions::from_mode(0o755)).expect("socket dir");
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::Permissions)
        );

        let journal = Fixture::new();
        fs::set_permissions(&journal.journal, fs::Permissions::from_mode(0o755)).expect("journal");
        assert_eq!(
            DaemonConfig::open_with_owner(&journal.config, journal.owner),
            Err(ConfigError::Permissions)
        );

        let mounts = Fixture::new();
        fs::set_permissions(&mounts.mounts, fs::Permissions::from_mode(0o707)).expect("mounts");
        assert_eq!(
            DaemonConfig::open_with_owner(&mounts.config, mounts.owner),
            Err(ConfigError::Permissions)
        );
    }

    #[test]
    fn an_unknown_key_duplicate_or_leading_zero_is_rejected() {
        let fixture = Fixture::new();
        let mut text = document(
            &fixture.socket,
            &fixture.journal,
            &fixture.mounts,
            10,
            10,
            11,
            11,
        );
        text.push_str("extra=1\n");
        write_config(&fixture.config, 0o600, &text);
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::Parse)
        );

        let duplicate = Fixture::new();
        let mut text = document(
            &duplicate.socket,
            &duplicate.journal,
            &duplicate.mounts,
            10,
            10,
            11,
            11,
        );
        text = text.replacen("jobs=1\n", "jobs=1\njobs=2\n", 1);
        // Drop one required line so the only failure left to catch is the duplicate
        // when the count still matches: replace mounts line by repeating jobs.
        text = text.replacen("mounts=1\n", "", 1);
        write_config(&duplicate.config, 0o600, &text);
        assert_eq!(
            DaemonConfig::open_with_owner(&duplicate.config, duplicate.owner),
            Err(ConfigError::Parse)
        );

        let zero = Fixture::new();
        let text = document(&zero.socket, &zero.journal, &zero.mounts, 10, 10, 11, 11).replacen(
            "jobs=1\n",
            "jobs=01\n",
            1,
        );
        write_config(&zero.config, 0o600, &text);
        assert_eq!(
            DaemonConfig::open_with_owner(&zero.config, zero.owner),
            Err(ConfigError::Parse)
        );
    }

    #[test]
    fn a_private_tree_loads_for_its_owner_and_records_the_identity() {
        let fixture = Fixture::new();
        let config = DaemonConfig::open_with_owner(&fixture.config, fixture.owner).expect("load");
        assert_eq!(config.backend_uid(), 10);
        assert_eq!(config.backend_gid(), 10);
        assert_eq!(config.worker_uid(), 11);
        assert_eq!(config.worker_gid(), 11);
        assert_eq!(config.socket_path(), fixture.socket);
        assert_eq!(config.journal_path(), fixture.journal);
        assert_eq!(config.mount_root(), fixture.mounts);
        assert_eq!(
            config.limits(),
            crate::budget::BudgetLimits::create(1, 1, 1, 1, 1, 1).expect("limits")
        );
    }

    struct Fixture {
        root: PathBuf,
        config: PathBuf,
        socket: PathBuf,
        journal: PathBuf,
        mounts: PathBuf,
        owner: u32,
    }

    impl Fixture {
        fn new() -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-config-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("root");
            fs::set_permissions(&root, fs::Permissions::from_mode(0o700)).expect("root mode");
            let journal = root.join("journal");
            let mounts = root.join("mounts");
            fs::create_dir(&journal).expect("journal");
            fs::create_dir(&mounts).expect("mounts");
            fs::set_permissions(&journal, fs::Permissions::from_mode(0o700)).expect("journal mode");
            fs::set_permissions(&mounts, fs::Permissions::from_mode(0o700)).expect("mounts mode");
            let socket = root.join("broker.sock");
            let config = root.join("broker.conf");
            write_config(
                &config,
                0o600,
                &document(&socket, &journal, &mounts, 10, 10, 11, 11),
            );
            Self {
                root,
                config,
                socket,
                journal,
                mounts,
                owner: rustix::process::geteuid().as_raw(),
            }
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }

    fn document(
        socket: &Path,
        journal: &Path,
        mounts: &Path,
        backend_uid: u32,
        backend_gid: u32,
        worker_uid: u32,
        worker_gid: u32,
    ) -> String {
        format!(
            "backend_uid={backend_uid}\nbackend_gid={backend_gid}\nworker_uid={worker_uid}\nworker_gid={worker_gid}\nsocket_path={}\njournal_path={}\nmount_root={}\njobs=1\nmounts=1\nbytes=1\ninodes=1\nquarantine_bytes=1\nquarantine_inodes=1\n",
            socket.display(),
            journal.display(),
            mounts.display()
        )
    }

    fn write_config(path: &Path, mode: u32, body: &str) {
        let mut file = OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(0o600)
            .open(path)
            .expect("create");
        file.write_all(body.as_bytes()).expect("write");
        file.sync_all().expect("sync");
        fs::set_permissions(path, fs::Permissions::from_mode(mode)).expect("mode");
    }

    fn other_uid(uid: u32) -> u32 {
        if uid <= 1 { 2 } else { uid - 1 }
    }
}
