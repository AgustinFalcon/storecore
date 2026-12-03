#![allow(clippy::similar_names)]
//! Root-owned daemon configuration.
//!
//! [`DaemonConfig::load`] is the production entry and always requires uid 0.
//! The walk opens `/` and every later component with `openat` and `O_NOFOLLOW`.
//! The config file, its immediate parent, and every directory from the first
//! private directory downward must be owned by that uid and must not grant any
//! group or other permission bit (`st_mode & 0o077`), the same mask as
//! [`crate::journal::Journal::open`]. Directories above that private parent are
//! only ancestors: `/` and `/run` are mode `0755` on Linux and cannot satisfy
//! the journal mask, so they must be owned by root or the expected uid and must
//! not be group- or other-writable unless the sticky bit stops replacement
//! (`/tmp` is `1777`). A later chmod of the path is not how peers authenticate.

use std::collections::BTreeMap;
use std::path::{Component, Path, PathBuf};

use rustix::fs::{FileType, Mode, OFlags, fstat, open, openat};
use rustix::io::Errno;

use crate::budget::BudgetLimits;
use crate::runtime::{ApprovedRuntime, RuntimeError};

/// Uid the production daemon requires for the config file, its private parent,
/// and the socket directory. [`DaemonConfig::load`] always passes this value.
pub const ROOT_OWNER: u32 = 0;

const MAX_CONFIG_BYTES: usize = 4096;
const KEYS: [&str; 18] = [
    "backend_uid",
    "backend_gid",
    "worker_uid",
    "worker_gid",
    "socket_path",
    "journal_path",
    "mount_root",
    "jobs",
    "mounts",
    "bytes",
    "inodes",
    "quarantine_bytes",
    "quarantine_inodes",
    "java_path",
    "java_sha256",
    "jar_path",
    "jar_sha256",
    "unacked_ttl_ms",
];

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
enum Leaf {
    RegularFile,
    Directory,
}

/// Closed failures of the config loader. Callers do not receive a path.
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
    Runtime(RuntimeError),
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
    runtime: ApprovedRuntime,
    unacked_ttl_ms: u64,
}

impl DaemonConfig {
    /// Loads a config file that is owned by [`ROOT_OWNER`].
    ///
    /// # Errors
    ///
    /// Returns a closed [`ConfigError`] when the file, its private parent, or a
    /// referenced directory fails the trust walk, or when the text names the
    /// worker uid as the backend, names uid or gid 0, or is not the closed key
    /// set.
    pub fn load(path: &Path) -> Result<Self, ConfigError> {
        Self::open_with_owner(path, ROOT_OWNER)
    }

    /// Shared checker. Production [`Self::load`] fixes the owner at uid 0.
    /// In-crate tests pass the fixture uid so the unprivileged job can reach
    /// the mode, symlink and identity checks. No other production caller uses it.
    pub(crate) fn open_with_owner(path: &Path, expected_owner: u32) -> Result<Self, ConfigError> {
        let file = open_trusted(path, expected_owner, Leaf::RegularFile)?;
        let before = fstat(&file).map_err(|_| ConfigError::Unavailable)?;
        let bytes = read_exact(&file, before.st_size)?;
        let after = fstat(&file).map_err(|_| ConfigError::Unavailable)?;
        if after.st_dev != before.st_dev
            || after.st_ino != before.st_ino
            || after.st_size != before.st_size
        {
            return Err(ConfigError::Unavailable);
        }
        let text = str::from_utf8(&bytes).map_err(|_| ConfigError::Parse)?;
        let parsed = parse(text)?;
        check_identity(
            parsed.backend_uid,
            parsed.backend_gid,
            parsed.worker_uid,
            parsed.worker_gid,
        )?;
        let limits = BudgetLimits::create(
            parsed.jobs,
            parsed.mounts,
            parsed.bytes,
            parsed.inodes,
            parsed.quarantine_bytes,
            parsed.quarantine_inodes,
        )
        .ok_or(ConfigError::Limits)?;
        let socket_parent = parent_path(&parsed.socket_path)?;
        open_trusted(&socket_parent, expected_owner, Leaf::Directory)?;
        open_trusted(&parsed.journal_path, expected_owner, Leaf::Directory)?;
        open_trusted(&parsed.mount_root, expected_owner, Leaf::Directory)?;
        let runtime = build_runtime(&parsed, expected_owner)?;
        Ok(Self {
            backend_uid: parsed.backend_uid,
            backend_gid: parsed.backend_gid,
            worker_uid: parsed.worker_uid,
            worker_gid: parsed.worker_gid,
            socket_path: parsed.socket_path,
            journal_path: parsed.journal_path,
            mount_root: parsed.mount_root,
            limits,
            runtime,
            unacked_ttl_ms: parsed.unacked_ttl_ms,
        })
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

    /// The Java binary and jar this config approves, already opened and hashed.
    #[must_use]
    pub const fn runtime(&self) -> &ApprovedRuntime {
        &self.runtime
    }

    /// Root-configured TTL for terminal work that never received an ACK (D5).
    #[must_use]
    pub const fn unacked_ttl_ms(&self) -> u64 {
        self.unacked_ttl_ms
    }
}

/// Opens the approved Java and jar named by the config. Leaves must be owned by
/// `expected_owner`, exact mode `0555` (Java) and `0444` (jar), a single link,
/// and match their digests; parents may not be writable by group or others.
fn build_runtime(parsed: &Parsed, expected_owner: u32) -> Result<ApprovedRuntime, ConfigError> {
    ApprovedRuntime::open(
        &parsed.java_path,
        &parsed.jar_path,
        expected_owner,
        parsed.java_digest,
        parsed.jar_digest,
    )
    .map_err(ConfigError::Runtime)
}

struct Parsed {
    backend_uid: u32,
    backend_gid: u32,
    worker_uid: u32,
    worker_gid: u32,
    socket_path: PathBuf,
    journal_path: PathBuf,
    mount_root: PathBuf,
    jobs: u32,
    mounts: u32,
    bytes: u64,
    inodes: u64,
    quarantine_bytes: u64,
    quarantine_inodes: u64,
    java_path: PathBuf,
    java_digest: [u8; 32],
    jar_path: PathBuf,
    jar_digest: [u8; 32],
    unacked_ttl_ms: u64,
}

pub(crate) fn open_trusted_directory(
    path: &Path,
    expected_owner: u32,
) -> Result<std::os::fd::OwnedFd, ConfigError> {
    open_trusted(path, expected_owner, Leaf::Directory)
}

fn open_trusted(
    path: &Path,
    expected_owner: u32,
    leaf: Leaf,
) -> Result<std::os::fd::OwnedFd, ConfigError> {
    let names = path_names(path)?;
    let root = open(
        "/",
        OFlags::RDONLY | OFlags::DIRECTORY | OFlags::NONBLOCK | OFlags::CLOEXEC,
        Mode::empty(),
    )
    .map_err(|_| ConfigError::Unavailable)?;
    let root_meta = fstat(&root).map_err(|_| ConfigError::Unavailable)?;
    if names.len() == 1 {
        trust_directory(&root_meta, expected_owner, true)?;
    } else {
        trust_directory(&root_meta, expected_owner, false)?;
    }
    let mut current = root;
    let mut strict_tree = names.len() == 1;
    let last = names.len() - 1;
    for (index, name) in names.iter().enumerate() {
        let is_leaf = index == last;
        let flags = if is_leaf && matches!(leaf, Leaf::RegularFile) {
            OFlags::RDONLY | OFlags::NOFOLLOW | OFlags::NONBLOCK | OFlags::CLOEXEC
        } else {
            OFlags::RDONLY
                | OFlags::NOFOLLOW
                | OFlags::DIRECTORY
                | OFlags::NONBLOCK
                | OFlags::CLOEXEC
        };
        let next = match openat(&current, name, flags, Mode::empty()) {
            Ok(next) => next,
            Err(error) => return Err(classify_open(&current, name, error)),
        };
        let metadata = fstat(&next).map_err(|_| ConfigError::Unavailable)?;
        if is_leaf {
            match leaf {
                Leaf::RegularFile => trust_file(&metadata, expected_owner)?,
                Leaf::Directory => trust_directory(&metadata, expected_owner, true)?,
            }
        } else {
            // A config file's parent is the private directory. A directory
            // leaf (socket, journal, mount) is itself that private directory,
            // so its parent stays an ancestor: `/run` and `/tmp` cannot be `0700`.
            let file_parent = matches!(leaf, Leaf::RegularFile) && index + 1 == last;
            let strict = strict_tree || file_parent;
            trust_directory(&metadata, expected_owner, strict)?;
            if strict || is_private_directory(&metadata, expected_owner) {
                strict_tree = true;
            }
        }
        current = next;
    }
    Ok(current)
}

fn trust_directory(
    metadata: &rustix::fs::Stat,
    expected_owner: u32,
    strict: bool,
) -> Result<(), ConfigError> {
    if FileType::from_raw_mode(metadata.st_mode) != FileType::Directory {
        return Err(ConfigError::NotDirectory);
    }
    if strict {
        if metadata.st_mode & 0o077 != 0 {
            return Err(ConfigError::Permissions);
        }
        if metadata.st_uid != expected_owner {
            return Err(ConfigError::Ownership);
        }
        return Ok(());
    }
    if metadata.st_uid != 0 && metadata.st_uid != expected_owner {
        return Err(ConfigError::Ownership);
    }
    let group_or_other_write = metadata.st_mode & 0o022 != 0;
    let sticky = metadata.st_mode & 0o1000 != 0;
    if group_or_other_write && !sticky {
        return Err(ConfigError::Permissions);
    }
    Ok(())
}

fn trust_file(metadata: &rustix::fs::Stat, expected_owner: u32) -> Result<(), ConfigError> {
    if FileType::from_raw_mode(metadata.st_mode) != FileType::RegularFile {
        return Err(ConfigError::NotRegular);
    }
    if metadata.st_mode & 0o077 != 0 {
        return Err(ConfigError::Permissions);
    }
    if metadata.st_uid != expected_owner {
        return Err(ConfigError::Ownership);
    }
    if metadata.st_nlink != 1 {
        return Err(ConfigError::LinkCount);
    }
    Ok(())
}

#[allow(clippy::verbose_bit_mask)]
fn is_private_directory(metadata: &rustix::fs::Stat, expected_owner: u32) -> bool {
    FileType::from_raw_mode(metadata.st_mode) == FileType::Directory
        && metadata.st_uid == expected_owner
        && metadata.st_mode & 0o077 == 0
}

fn classify_open(
    directory: &std::os::fd::OwnedFd,
    name: &std::ffi::OsStr,
    error: Errno,
) -> ConfigError {
    if error == Errno::LOOP {
        return ConfigError::Symlink;
    }
    if error == Errno::NOTDIR
        && rustix::fs::statat(directory, name, rustix::fs::AtFlags::SYMLINK_NOFOLLOW)
            .is_ok_and(|metadata| FileType::from_raw_mode(metadata.st_mode) == FileType::Symlink)
    {
        return ConfigError::Symlink;
    }
    if error == Errno::NOTDIR {
        return ConfigError::NotDirectory;
    }
    ConfigError::Unavailable
}

fn read_exact(fd: &std::os::fd::OwnedFd, size: i64) -> Result<Vec<u8>, ConfigError> {
    if size <= 0 || size > i64::try_from(MAX_CONFIG_BYTES).unwrap_or(i64::MAX) {
        return Err(ConfigError::Parse);
    }
    let size = usize::try_from(size).map_err(|_| ConfigError::Parse)?;
    let mut buffer = vec![0_u8; size];
    let mut filled = 0;
    while filled < size {
        match rustix::io::read(fd, &mut buffer[filled..]) {
            Ok(0) => return Err(ConfigError::Parse),
            Ok(count) => filled += count,
            Err(_) => return Err(ConfigError::Unavailable),
        }
    }
    Ok(buffer)
}

fn parse(text: &str) -> Result<Parsed, ConfigError> {
    let mut lines: Vec<&str> = text.split('\n').collect();
    if lines.last() == Some(&"") {
        lines.pop();
    }
    if lines.len() != KEYS.len() {
        return Err(ConfigError::Parse);
    }
    let mut values = BTreeMap::new();
    for line in lines {
        if line.is_empty() || line.contains('\r') {
            return Err(ConfigError::Parse);
        }
        let Some((key, value)) = line.split_once('=') else {
            return Err(ConfigError::Parse);
        };
        if !KEYS.contains(&key) || value.is_empty() || values.insert(key, value).is_some() {
            return Err(ConfigError::Parse);
        }
    }
    if values.len() != KEYS.len() {
        return Err(ConfigError::Parse);
    }
    Ok(Parsed {
        backend_uid: parse_u32(values["backend_uid"])?,
        backend_gid: parse_u32(values["backend_gid"])?,
        worker_uid: parse_u32(values["worker_uid"])?,
        worker_gid: parse_u32(values["worker_gid"])?,
        socket_path: parse_path(values["socket_path"])?,
        journal_path: parse_path(values["journal_path"])?,
        mount_root: parse_path(values["mount_root"])?,
        jobs: parse_u32(values["jobs"])?,
        mounts: parse_u32(values["mounts"])?,
        bytes: parse_u64(values["bytes"])?,
        inodes: parse_u64(values["inodes"])?,
        quarantine_bytes: parse_u64(values["quarantine_bytes"])?,
        quarantine_inodes: parse_u64(values["quarantine_inodes"])?,
        java_path: parse_path(values["java_path"])?,
        java_digest: parse_digest(values["java_sha256"])?,
        jar_path: parse_path(values["jar_path"])?,
        jar_digest: parse_digest(values["jar_sha256"])?,
        unacked_ttl_ms: parse_ttl(values["unacked_ttl_ms"])?,
    })
}

fn parse_digest(value: &str) -> Result<[u8; 32], ConfigError> {
    let bytes = value.as_bytes();
    if bytes.len() != 64 {
        return Err(ConfigError::Parse);
    }
    let mut digest = [0_u8; 32];
    let (pairs, _) = bytes.as_chunks::<2>();
    for (slot, pair) in digest.iter_mut().zip(pairs) {
        *slot = (nibble(pair[0])? << 4) | nibble(pair[1])?;
    }
    Ok(digest)
}

fn nibble(byte: u8) -> Result<u8, ConfigError> {
    match byte {
        b'0'..=b'9' => Ok(byte - b'0'),
        b'a'..=b'f' => Ok(byte - b'a' + 10),
        _ => Err(ConfigError::Parse),
    }
}

fn check_identity(
    backend_uid: u32,
    backend_gid: u32,
    worker_uid: u32,
    worker_gid: u32,
) -> Result<(), ConfigError> {
    if backend_uid == 0 || backend_gid == 0 || worker_uid == 0 || worker_gid == 0 {
        return Err(ConfigError::RootIdentity);
    }
    if backend_uid == worker_uid {
        return Err(ConfigError::WorkerIsBackend);
    }
    Ok(())
}

fn parse_ttl(value: &str) -> Result<u64, ConfigError> {
    let ttl = parse_u64(value)?;
    if ttl == 0 {
        return Err(ConfigError::Parse);
    }
    Ok(ttl)
}

fn parse_u32(value: &str) -> Result<u32, ConfigError> {
    parse_u64(value)?.try_into().map_err(|_| ConfigError::Parse)
}

fn parse_u64(value: &str) -> Result<u64, ConfigError> {
    if value.bytes().any(|byte| !byte.is_ascii_digit())
        || (value.len() > 1 && value.starts_with('0'))
    {
        return Err(ConfigError::Parse);
    }
    value.parse().map_err(|_| ConfigError::Parse)
}

fn parse_path(value: &str) -> Result<PathBuf, ConfigError> {
    if !value.starts_with('/') || value.contains('\0') || value.len() > 1024 {
        return Err(ConfigError::Parse);
    }
    let mut names = value.split('/');
    if names.next() != Some("") {
        return Err(ConfigError::Parse);
    }
    let parts: Vec<&str> = names.collect();
    if parts.is_empty()
        || parts
            .iter()
            .any(|part| part.is_empty() || *part == "." || *part == "..")
    {
        return Err(ConfigError::Parse);
    }
    let mut path = PathBuf::from("/");
    for part in parts {
        path.push(part);
    }
    Ok(path)
}

fn path_names(path: &Path) -> Result<Vec<std::ffi::OsString>, ConfigError> {
    if !path.is_absolute() {
        return Err(ConfigError::Parse);
    }
    let mut names = Vec::new();
    for component in path.components() {
        match component {
            Component::RootDir => {}
            Component::Normal(name) => names.push(name.to_os_string()),
            Component::Prefix(_) | Component::CurDir | Component::ParentDir => {
                return Err(ConfigError::Parse);
            }
        }
    }
    if names.is_empty() {
        return Err(ConfigError::Parse);
    }
    Ok(names)
}

fn parent_path(path: &Path) -> Result<PathBuf, ConfigError> {
    let names = path_names(path)?;
    if names.len() < 2 {
        return Err(ConfigError::Parse);
    }
    let mut parent = PathBuf::from("/");
    for name in &names[..names.len() - 1] {
        parent.push(name);
    }
    Ok(parent)
}

#[cfg(test)]
mod tests {
    use super::{ConfigError, DaemonConfig, ROOT_OWNER};
    use crate::runtime::RuntimeError;
    use sha2::{Digest, Sha256};
    use std::fs::{self, OpenOptions};
    use std::io::Write;
    use std::os::unix::fs::{OpenOptionsExt, PermissionsExt, symlink};
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicU64, Ordering};

    static NEXT: AtomicU64 = AtomicU64::new(1);

    const JAVA_BYTES: &[u8] = b"approved java";
    const JAR_BYTES: &[u8] = b"approved jar";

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
        write_runtime(&private);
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
        assert_eq!(config.unacked_ttl_ms(), 86_400_000);
    }

    #[test]
    fn a_tree_with_an_approved_runtime_exposes_it_to_the_daemon() {
        let fixture = Fixture::new();
        let config = DaemonConfig::open_with_owner(&fixture.config, fixture.owner).expect("load");
        let runtime = config.runtime();
        assert_eq!(runtime.java_path(), fixture.root.join("java"));
        assert_eq!(runtime.jar_path(), fixture.root.join("app.jar"));
        assert_eq!(
            runtime.java().digest(),
            <[u8; 32]>::from(Sha256::digest(JAVA_BYTES))
        );
        assert_eq!(
            runtime.jar().digest(),
            <[u8; 32]>::from(Sha256::digest(JAR_BYTES))
        );
        assert_eq!(runtime.confirm(), Ok(()));
    }

    #[test]
    fn a_zero_or_missing_unacked_ttl_is_rejected() {
        let fixture = Fixture::new();
        let text = fs::read_to_string(&fixture.config).expect("read").replacen(
            "unacked_ttl_ms=86400000\n",
            "unacked_ttl_ms=0\n",
            1,
        );
        fs::remove_file(&fixture.config).expect("remove");
        write_config(&fixture.config, 0o600, &text);
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::Parse)
        );

        let missing = Fixture::new();
        let text = fs::read_to_string(&missing.config)
            .expect("read")
            .lines()
            .filter(|line| !line.starts_with("unacked_ttl_ms="))
            .collect::<Vec<_>>()
            .join("\n")
            + "\n";
        fs::remove_file(&missing.config).expect("remove");
        write_config(&missing.config, 0o600, &text);
        assert_eq!(
            DaemonConfig::open_with_owner(&missing.config, missing.owner),
            Err(ConfigError::Parse)
        );
    }

    #[test]
    fn a_config_without_runtime_keys_or_with_a_repeated_one_is_rejected() {
        for key in ["java_path", "java_sha256", "jar_path", "jar_sha256"] {
            let fixture = Fixture::new();
            let text = fs::read_to_string(&fixture.config).expect("read");
            let prefix = format!("{key}=");
            let kept = text
                .lines()
                .filter(|line| !line.starts_with(&prefix))
                .collect::<Vec<_>>()
                .join("\n")
                + "\n";
            fs::remove_file(&fixture.config).expect("remove");
            write_config(&fixture.config, 0o600, &kept);
            assert_eq!(
                DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
                Err(ConfigError::Parse),
                "missing {key}"
            );
        }
        let fixture = Fixture::new();
        let text = fs::read_to_string(&fixture.config).expect("read");
        let repeated = text.replacen("jobs=1\n", "java_path=/other\n", 1);
        fs::remove_file(&fixture.config).expect("remove");
        write_config(&fixture.config, 0o600, &repeated);
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::Parse)
        );
    }

    #[test]
    fn a_malformed_digest_or_relative_runtime_path_is_rejected() {
        let digest = hex(Sha256::digest(JAVA_BYTES).into());
        let cases = [
            ("short", digest[..63].to_owned()),
            ("long", format!("{digest}0")),
            ("uppercase", digest.to_uppercase()),
            ("non hex", format!("{}g", &digest[..63])),
        ];
        for (label, bad) in cases {
            let fixture = Fixture::new();
            let text = fs::read_to_string(&fixture.config).expect("read").replacen(
                &format!("java_sha256={digest}"),
                &format!("java_sha256={bad}"),
                1,
            );
            fs::remove_file(&fixture.config).expect("remove");
            write_config(&fixture.config, 0o600, &text);
            assert_eq!(
                DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
                Err(ConfigError::Parse),
                "{label}"
            );
        }
        let fixture = Fixture::new();
        let text = fs::read_to_string(&fixture.config).expect("read").replacen(
            &format!("java_path={}", fixture.root.join("java").display()),
            "java_path=java",
            1,
        );
        fs::remove_file(&fixture.config).expect("remove");
        write_config(&fixture.config, 0o600, &text);
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::Parse)
        );
    }

    #[test]
    fn a_runtime_leaf_with_another_mode_link_or_digest_is_rejected() {
        let fixture = Fixture::new();
        fs::set_permissions(fixture.root.join("java"), fs::Permissions::from_mode(0o755))
            .expect("java mode");
        assert_eq!(
            DaemonConfig::open_with_owner(&fixture.config, fixture.owner),
            Err(ConfigError::Runtime(RuntimeError::Permissions))
        );

        let jar = Fixture::new();
        fs::set_permissions(jar.root.join("app.jar"), fs::Permissions::from_mode(0o644))
            .expect("jar mode");
        assert_eq!(
            DaemonConfig::open_with_owner(&jar.config, jar.owner),
            Err(ConfigError::Runtime(RuntimeError::Permissions))
        );

        let linked = Fixture::new();
        fs::hard_link(linked.root.join("app.jar"), linked.root.join("second.jar")).expect("link");
        assert_eq!(
            DaemonConfig::open_with_owner(&linked.config, linked.owner),
            Err(ConfigError::Runtime(RuntimeError::LinkCount))
        );

        let drift = Fixture::new();
        fs::remove_file(drift.root.join("app.jar")).expect("remove");
        write_file(&drift.root.join("app.jar"), 0o444, b"another jar");
        assert_eq!(
            DaemonConfig::open_with_owner(&drift.config, drift.owner),
            Err(ConfigError::Runtime(RuntimeError::DigestMismatch))
        );
    }

    #[test]
    fn a_missing_or_symlinked_runtime_leaf_is_rejected() {
        let missing = Fixture::new();
        fs::remove_file(missing.root.join("java")).expect("remove");
        assert_eq!(
            DaemonConfig::open_with_owner(&missing.config, missing.owner),
            Err(ConfigError::Runtime(RuntimeError::Unavailable))
        );

        let linked = Fixture::new();
        fs::rename(linked.root.join("app.jar"), linked.root.join("real.jar")).expect("rename");
        symlink(linked.root.join("real.jar"), linked.root.join("app.jar")).expect("symlink");
        assert_eq!(
            DaemonConfig::open_with_owner(&linked.config, linked.owner),
            Err(ConfigError::Runtime(RuntimeError::Unavailable))
        );
    }

    #[test]
    fn a_runtime_directory_another_user_can_write_is_rejected() {
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let shared = std::env::temp_dir().join(format!(
            "storecore-media-broker-runtime-dir-{}-{id}",
            std::process::id()
        ));
        fs::create_dir(&shared).expect("shared");
        write_runtime(&shared);
        fs::set_permissions(&shared, fs::Permissions::from_mode(0o777)).expect("shared mode");
        let fixture = Fixture::new();
        let text = fs::read_to_string(&fixture.config)
            .expect("read")
            .replace(
                &fixture.root.join("java").display().to_string(),
                &shared.join("java").display().to_string(),
            )
            .replace(
                &fixture.root.join("app.jar").display().to_string(),
                &shared.join("app.jar").display().to_string(),
            );
        fs::remove_file(&fixture.config).expect("remove");
        write_config(&fixture.config, 0o600, &text);
        let result = DaemonConfig::open_with_owner(&fixture.config, fixture.owner);
        let _ = fs::remove_dir_all(&shared);
        assert_eq!(result, Err(ConfigError::Runtime(RuntimeError::Permissions)));
    }

    #[test]
    fn a_runtime_the_runner_owns_is_not_accepted_for_production() {
        let fixture = Fixture::new();
        let parsed = super::parse(&fs::read_to_string(&fixture.config).expect("read"))
            .expect("closed key set");
        assert_eq!(
            super::build_runtime(&parsed, ROOT_OWNER).map(|_| ()),
            Err(ConfigError::Runtime(RuntimeError::Ownership))
        );
    }

    #[test]
    fn replacing_the_jar_after_load_is_reported_as_identity_drift() {
        let fixture = Fixture::new();
        let config = DaemonConfig::open_with_owner(&fixture.config, fixture.owner).expect("load");
        let replacement = fixture.root.join("app.jar.next");
        write_file(&replacement, 0o444, JAR_BYTES);
        fs::rename(&replacement, fixture.root.join("app.jar")).expect("replace");
        assert_eq!(config.runtime().confirm(), Err(RuntimeError::IdentityDrift));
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
            write_runtime(&root);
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
        let runtime = socket.parent().expect("socket parent");
        format!(
            "backend_uid={backend_uid}\nbackend_gid={backend_gid}\nworker_uid={worker_uid}\nworker_gid={worker_gid}\nsocket_path={}\njournal_path={}\nmount_root={}\njobs=1\nmounts=1\nbytes=1\ninodes=1\nquarantine_bytes=1\nquarantine_inodes=1\njava_path={}\njava_sha256={}\njar_path={}\njar_sha256={}\nunacked_ttl_ms=86400000\n",
            socket.display(),
            journal.display(),
            mounts.display(),
            runtime.join("java").display(),
            hex(Sha256::digest(JAVA_BYTES).into()),
            runtime.join("app.jar").display(),
            hex(Sha256::digest(JAR_BYTES).into()),
        )
    }

    fn hex(bytes: [u8; 32]) -> String {
        use std::fmt::Write as _;
        let mut text = String::new();
        for byte in bytes {
            write!(text, "{byte:02x}").expect("string write");
        }
        text
    }

    fn write_file(path: &Path, mode: u32, body: &[u8]) {
        let mut file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o600)
            .open(path)
            .expect("create");
        file.write_all(body).expect("write");
        file.sync_all().expect("sync");
        fs::set_permissions(path, fs::Permissions::from_mode(mode)).expect("mode");
    }

    fn write_runtime(directory: &Path) {
        write_file(&directory.join("java"), 0o555, JAVA_BYTES);
        write_file(&directory.join("app.jar"), 0o444, JAR_BYTES);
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
