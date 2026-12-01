//! Effective worker attestation for TASK-005 slice A.
//!
//! [`EffectiveAttestation::Attested`] only means that every live reading in
//! the closed matrix below equals the value the broker derives for the
//! worker. It does not cover mount/quota or terminal state, it is not
//! [`crate::ready::ReadyAttestation::Ready`] and nothing wires it to the
//! factory or the capability. Absence, `Unknown`, a laxer or different value,
//! an ambiguous parse or an unreadable file is
//! [`EffectiveAttestation::Unavailable`].

use std::fs::File;
use std::io::Read;
use std::os::fd::OwnedFd;
use std::path::{Component, Path};

use rustix::fs::{FileType, Mode, OFlags, fstat, open, openat};

use crate::dbus::{
    WORKER_LIMIT_AS, WORKER_LIMIT_CORE, WORKER_LIMIT_CPU, WORKER_LIMIT_DATA, WORKER_LIMIT_FSIZE,
    WORKER_LIMIT_NOFILE, WORKER_LIMIT_NPROC, WORKER_LIMIT_STACK, WORKER_MEMORY_MAX_BYTES,
    WORKER_TASKS_MAX,
};
use crate::ready::ReadyAttestation;
use crate::runtime::{ApprovedRuntime, RuntimeError};
use crate::unit::UnitName;

/// Upper bound for one cgroup v2 interface file. Anything longer is not one
/// of the closed single-value readings.
const CGROUP_FILE_MAX: u64 = 64;
/// Any allow-list or deny-list that leaves `AF_INET`/`AF_INET6` usable fails
/// the address-family reading; this pair is the reference value for the
/// CPU-only half of [`ReadyAttestation::from_effective`].
const INET_DENY_REFERENCE: &str = "~AF_INET AF_INET6";
const CPU_REFERENCE: &str = "1000000";

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum EffectiveAttestation {
    Attested,
    Unavailable,
    Unknown,
}

/// One live D-Bus unit property, as read from PID 1.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum PropertyReading<'a> {
    Value(&'a str),
    Unknown,
    Unreadable,
}

/// SHA-256 of the runtime files the worker actually executes.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct RuntimeReading {
    java: [u8; 32],
    jar: [u8; 32],
}

impl RuntimeReading {
    #[must_use]
    pub const fn create(java: [u8; 32], jar: [u8; 32]) -> Self {
        Self { java, jar }
    }
}

impl From<&ApprovedRuntime> for RuntimeReading {
    fn from(runtime: &ApprovedRuntime) -> Self {
        Self::create(runtime.java().digest(), runtime.jar().digest())
    }
}

/// Values the broker approved for one worker. Everything else in the matrix
/// is derived from the same constants used to start the transient unit.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct ApprovedWorker {
    unit: UnitName,
    uid: u32,
    gid: u32,
    java_digest: [u8; 32],
    jar_digest: [u8; 32],
}

impl ApprovedWorker {
    /// `unit` is the broker-derived worker service name
    /// ([`crate::unit::DerivedUnits::worker`]); callers never supply it.
    #[must_use]
    pub const fn create(
        unit: UnitName,
        uid: u32,
        gid: u32,
        java_digest: [u8; 32],
        jar_digest: [u8; 32],
    ) -> Self {
        Self {
            unit,
            uid,
            gid,
            java_digest,
            jar_digest,
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
enum Rule {
    Decimal(u64),
    Yes,
    Literal(&'static str),
    CpuQuota,
    DenyInet,
}

impl EffectiveAttestation {
    #[must_use]
    pub fn from_wire(raw: &str) -> Self {
        match raw {
            "ATTESTED" => Self::Attested,
            "UNAVAILABLE" => Self::Unavailable,
            _ => Self::Unknown,
        }
    }

    /// Evaluates live unit properties, the worker cgroup v2 directory and the
    /// executed runtime digests against the approved worker.
    ///
    /// The worker cgroup is the live `ControlGroup` property resolved under
    /// `cgroup_root` (`/sys/fs/cgroup` in production, a tmp dir in tests).
    /// Its last component must be the approved worker unit; the root, every
    /// component and every interface file are opened with `NOFOLLOW`.
    #[must_use]
    pub fn evaluate(
        properties: &[(&str, PropertyReading<'_>)],
        cgroup_root: &Path,
        runtime: Result<RuntimeReading, RuntimeError>,
        approved: &ApprovedWorker,
    ) -> Self {
        if properties_hold(properties, approved)
            && single_value(properties, "ControlGroup")
                .is_some_and(|group| cgroup_holds(cgroup_root, group, &approved.unit))
            && runtime_holds(runtime, approved)
        {
            Self::Attested
        } else {
            Self::Unavailable
        }
    }
}

fn property_rules(approved: &ApprovedWorker) -> [(&'static str, Rule); 21] {
    [
        ("User", Rule::Decimal(u64::from(approved.uid))),
        ("Group", Rule::Decimal(u64::from(approved.gid))),
        ("NoNewPrivileges", Rule::Yes),
        ("PrivateNetwork", Rule::Yes),
        ("PrivateTmp", Rule::Yes),
        ("PrivateDevices", Rule::Yes),
        ("RestrictAddressFamilies", Rule::DenyInet),
        ("KillMode", Rule::Literal("control-group")),
        ("MemoryMax", Rule::Decimal(WORKER_MEMORY_MAX_BYTES)),
        ("MemorySwapMax", Rule::Decimal(0)),
        ("TasksMax", Rule::Decimal(WORKER_TASKS_MAX)),
        ("CPUQuotaPerSecUSec", Rule::CpuQuota),
        ("LimitNOFILE", Rule::Decimal(WORKER_LIMIT_NOFILE)),
        ("LimitNPROC", Rule::Decimal(WORKER_LIMIT_NPROC)),
        ("LimitCORE", Rule::Decimal(WORKER_LIMIT_CORE)),
        ("LimitFSIZE", Rule::Decimal(WORKER_LIMIT_FSIZE)),
        ("LimitCPU", Rule::Decimal(WORKER_LIMIT_CPU)),
        ("LimitAS", Rule::Decimal(WORKER_LIMIT_AS)),
        ("LimitDATA", Rule::Decimal(WORKER_LIMIT_DATA)),
        ("LimitSTACK", Rule::Decimal(WORKER_LIMIT_STACK)),
        // The worker always runs as a fixed, non-root identity.
        ("DynamicUser", Rule::Literal("no")),
    ]
}

fn properties_hold(properties: &[(&str, PropertyReading<'_>)], approved: &ApprovedWorker) -> bool {
    if approved.uid == 0 || approved.gid == 0 {
        return false;
    }
    property_rules(approved).iter().all(|(name, rule)| {
        single_value(properties, name).is_some_and(|raw| rule_holds(*rule, raw))
    })
}

/// The one `Value` reading for `name`. Absent, duplicated, `Unknown` or
/// unreadable is `None`.
fn single_value<'a>(properties: &[(&str, PropertyReading<'a>)], name: &str) -> Option<&'a str> {
    let mut matches = properties.iter().filter(|(key, _)| *key == name);
    match (matches.next(), matches.next()) {
        (Some((_, PropertyReading::Value(raw))), None) => Some(raw),
        _ => None,
    }
}

fn rule_holds(rule: Rule, raw: &str) -> bool {
    match rule {
        Rule::Decimal(expected) => strict_decimal(raw) == Some(expected),
        Rule::Yes => raw == "yes",
        Rule::Literal(expected) => raw == expected,
        Rule::CpuQuota => {
            ReadyAttestation::from_effective(raw, INET_DENY_REFERENCE) == ReadyAttestation::Ready
        }
        Rule::DenyInet => {
            ReadyAttestation::from_effective(CPU_REFERENCE, raw) == ReadyAttestation::Ready
        }
    }
}

/// Plain ASCII decimal without sign, whitespace or leading zeros that fits
/// `u64`. `max`, `infinity` and overflow are not decimal.
fn strict_decimal(raw: &str) -> Option<u64> {
    if raw.is_empty()
        || !raw.bytes().all(|byte| byte.is_ascii_digit())
        || (raw.len() > 1 && raw.starts_with('0'))
    {
        return None;
    }
    raw.parse().ok()
}

fn cgroup_holds(cgroup_root: &Path, control_group: &str, unit: &UnitName) -> bool {
    let Some(dir) = open_worker_cgroup(cgroup_root, control_group, unit) else {
        return false;
    };
    let decimal = |name: &str, expected: u64| {
        read_cgroup_value(&dir, name).is_some_and(|raw| strict_decimal(&raw) == Some(expected))
    };
    decimal("memory.max", WORKER_MEMORY_MAX_BYTES)
        && decimal("memory.swap.max", 0)
        && decimal("memory.oom.group", 1)
        && decimal("pids.max", WORKER_TASKS_MAX)
        && read_cgroup_value(&dir, "cpu.max").is_some_and(|raw| cpu_max_is_one_cpu(&raw))
}

/// Walks `control_group` (absolute, plain components only, ending in the
/// approved unit) from `cgroup_root` one `NOFOLLOW` directory at a time.
fn open_worker_cgroup(cgroup_root: &Path, control_group: &str, unit: &UnitName) -> Option<OwnedFd> {
    let relative = control_group.strip_prefix('/')?;
    if relative.is_empty() || relative.split('/').next_back()? != unit.as_str()? {
        return None;
    }
    let directory = OFlags::RDONLY | OFlags::DIRECTORY | OFlags::NOFOLLOW | OFlags::CLOEXEC;
    let mut current = open(cgroup_root, directory, Mode::empty()).ok()?;
    for part in relative.split('/') {
        if part.is_empty()
            || !matches!(
                Path::new(part).components().next(),
                Some(Component::Normal(_))
            )
        {
            return None;
        }
        current = openat(&current, part, directory, Mode::empty()).ok()?;
    }
    Some(current)
}

/// One `NOFOLLOW` open of a regular interface file, at most one line, with an
/// optional trailing newline.
fn read_cgroup_value(dir: &OwnedFd, name: &str) -> Option<String> {
    let descriptor = openat(
        dir,
        name,
        OFlags::RDONLY | OFlags::NOFOLLOW | OFlags::NONBLOCK | OFlags::CLOEXEC,
        Mode::empty(),
    )
    .ok()?;
    let metadata = fstat(&descriptor).ok()?;
    if FileType::from_raw_mode(metadata.st_mode) != FileType::RegularFile {
        return None;
    }
    let mut raw = String::new();
    File::from(descriptor)
        .take(CGROUP_FILE_MAX + 1)
        .read_to_string(&mut raw)
        .ok()?;
    if u64::try_from(raw.len()).ok()? > CGROUP_FILE_MAX {
        return None;
    }
    let value = raw.strip_suffix('\n').unwrap_or(&raw);
    if value.contains('\n') {
        return None;
    }
    Some(value.to_owned())
}

/// `cpu.max` is `<quota> <period>`; 100% is a quota equal to a non-zero
/// period. `max` or any other ratio is not one CPU.
fn cpu_max_is_one_cpu(raw: &str) -> bool {
    let mut fields = raw.split(' ');
    match (fields.next(), fields.next(), fields.next()) {
        (Some(quota), Some(period), None) => {
            match (strict_decimal(quota), strict_decimal(period)) {
                (Some(quota), Some(period)) => period > 0 && quota == period,
                _ => false,
            }
        }
        _ => false,
    }
}

fn runtime_holds(runtime: Result<RuntimeReading, RuntimeError>, approved: &ApprovedWorker) -> bool {
    runtime.is_ok_and(|reading| {
        reading.java == approved.java_digest && reading.jar == approved.jar_digest
    })
}

#[cfg(test)]
mod tests {
    use super::{ApprovedWorker, EffectiveAttestation, PropertyReading, RuntimeReading};
    use crate::dbus::{
        WORKER_LIMIT_AS, WORKER_LIMIT_CORE, WORKER_LIMIT_CPU, WORKER_LIMIT_DATA,
        WORKER_LIMIT_FSIZE, WORKER_LIMIT_NOFILE, WORKER_LIMIT_NPROC, WORKER_LIMIT_STACK,
        WORKER_MEMORY_MAX_BYTES, WORKER_TASKS_MAX,
    };
    use crate::ready::ReadyAttestation;
    use crate::runtime::RuntimeError;
    use crate::state::JobId;
    use crate::unit::{DerivedUnits, UnitName};
    use std::fs;
    use std::os::unix::fs::{PermissionsExt, symlink};
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicU64, Ordering};

    static NEXT: AtomicU64 = AtomicU64::new(0);

    const UID: u32 = 2102;
    const GID: u32 = 2102;
    const JAVA: [u8; 32] = [0x11; 32];
    const JAR: [u8; 32] = [0x22; 32];
    const OVERFLOW: &str = "18446744073709551616";

    const DECIMAL_PROPERTIES: [&str; 13] = [
        "User",
        "Group",
        "MemoryMax",
        "MemorySwapMax",
        "TasksMax",
        "LimitNOFILE",
        "LimitNPROC",
        "LimitCORE",
        "LimitFSIZE",
        "LimitCPU",
        "LimitAS",
        "LimitDATA",
        "LimitSTACK",
    ];
    const YES_PROPERTIES: [&str; 4] = [
        "NoNewPrivileges",
        "PrivateNetwork",
        "PrivateTmp",
        "PrivateDevices",
    ];
    const CGROUP_DECIMAL_FILES: [&str; 4] = [
        "memory.max",
        "memory.swap.max",
        "memory.oom.group",
        "pids.max",
    ];
    const CGROUP_FILES: [&str; 5] = [
        "memory.max",
        "memory.swap.max",
        "memory.oom.group",
        "pids.max",
        "cpu.max",
    ];

    const SLICE: &str = "system.slice";

    fn unit() -> UnitName {
        let job = JobId::create([0xab; 16]).expect("job");
        let where_path = Path::new("/run/storecore_media/jobs/abababababababababababababababab");
        *DerivedUnits::derive(job, where_path)
            .expect("units")
            .worker()
    }

    fn unit_str() -> String {
        unit().as_str().expect("utf8").to_owned()
    }

    fn control_group() -> String {
        format!("/{SLICE}/{}", unit_str())
    }

    fn approved() -> ApprovedWorker {
        ApprovedWorker::create(unit(), UID, GID, JAVA, JAR)
    }

    const RUNTIME: Result<RuntimeReading, RuntimeError> = Ok(RuntimeReading::create(JAVA, JAR));

    fn valid_properties() -> Vec<(String, String)> {
        [
            ("User", UID.to_string()),
            ("Group", GID.to_string()),
            ("NoNewPrivileges", "yes".to_owned()),
            ("PrivateNetwork", "yes".to_owned()),
            ("PrivateTmp", "yes".to_owned()),
            ("PrivateDevices", "yes".to_owned()),
            ("RestrictAddressFamilies", "~AF_INET AF_INET6".to_owned()),
            ("KillMode", "control-group".to_owned()),
            ("MemoryMax", WORKER_MEMORY_MAX_BYTES.to_string()),
            ("MemorySwapMax", "0".to_owned()),
            ("TasksMax", WORKER_TASKS_MAX.to_string()),
            ("CPUQuotaPerSecUSec", "1s".to_owned()),
            ("LimitNOFILE", WORKER_LIMIT_NOFILE.to_string()),
            ("LimitNPROC", WORKER_LIMIT_NPROC.to_string()),
            ("LimitCORE", WORKER_LIMIT_CORE.to_string()),
            ("LimitFSIZE", WORKER_LIMIT_FSIZE.to_string()),
            ("LimitCPU", WORKER_LIMIT_CPU.to_string()),
            ("LimitAS", WORKER_LIMIT_AS.to_string()),
            ("LimitDATA", WORKER_LIMIT_DATA.to_string()),
            ("LimitSTACK", WORKER_LIMIT_STACK.to_string()),
            ("DynamicUser", "no".to_owned()),
            ("ControlGroup", control_group()),
        ]
        .into_iter()
        .map(|(key, value)| (key.to_owned(), value))
        .collect()
    }

    fn valid_cgroup() -> Vec<(&'static str, String)> {
        vec![
            ("memory.max", format!("{WORKER_MEMORY_MAX_BYTES}\n")),
            ("memory.swap.max", "0\n".to_owned()),
            ("memory.oom.group", "1\n".to_owned()),
            ("pids.max", format!("{WORKER_TASKS_MAX}\n")),
            ("cpu.max", "100000 100000\n".to_owned()),
        ]
    }

    fn with_value(name: &str, value: &str) -> Vec<(String, String)> {
        let mut properties = valid_properties();
        let entry = properties
            .iter_mut()
            .find(|(key, _)| key == name)
            .unwrap_or_else(|| panic!("fixture property {name}"));
        value.clone_into(&mut entry.1);
        properties
    }

    fn evaluate_owned(
        properties: &[(String, String)],
        cgroup: &Path,
        runtime: Result<RuntimeReading, RuntimeError>,
    ) -> EffectiveAttestation {
        let readings: Vec<(&str, PropertyReading<'_>)> = properties
            .iter()
            .map(|(key, value)| (key.as_str(), PropertyReading::Value(value.as_str())))
            .collect();
        EffectiveAttestation::evaluate(&readings, cgroup, runtime, &approved())
    }

    struct Cgroup {
        root: PathBuf,
        dir: PathBuf,
    }

    impl Cgroup {
        fn new() -> Self {
            Self::with_files(&valid_cgroup())
        }

        fn with_files(files: &[(&str, String)]) -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-attestation-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("root");
            fs::set_permissions(&root, fs::Permissions::from_mode(0o700)).expect("perm");
            let dir = root.join(SLICE).join(unit_str());
            fs::create_dir_all(&dir).expect("cgroup dir");
            for (name, contents) in files {
                fs::write(dir.join(name), contents).expect("cgroup file");
            }
            Self { root, dir }
        }

        fn replaced(name: &str, contents: &str) -> Self {
            let files: Vec<(&str, String)> = valid_cgroup()
                .into_iter()
                .map(|(key, value)| {
                    if key == name {
                        (key, contents.to_owned())
                    } else {
                        (key, value)
                    }
                })
                .collect();
            Self::with_files(&files)
        }

        fn without(name: &str) -> Self {
            let files: Vec<(&str, String)> = valid_cgroup()
                .into_iter()
                .filter(|(key, _)| *key != name)
                .collect();
            Self::with_files(&files)
        }
    }

    impl Drop for Cgroup {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }

    #[test]
    fn from_wire_is_closed() {
        assert_eq!(
            EffectiveAttestation::from_wire("ATTESTED"),
            EffectiveAttestation::Attested
        );
        assert_eq!(
            EffectiveAttestation::from_wire("UNAVAILABLE"),
            EffectiveAttestation::Unavailable
        );
        for raw in ["attested", "READY", "", "ATTESTED "] {
            assert_eq!(
                EffectiveAttestation::from_wire(raw),
                EffectiveAttestation::Unknown,
                "wire {raw:?}"
            );
        }
    }

    #[test]
    fn attested_is_not_ready() {
        assert_eq!(
            ReadyAttestation::from_wire("ATTESTED"),
            ReadyAttestation::Unknown
        );
    }

    #[test]
    fn full_derived_matrix_is_attested() {
        let cgroup = Cgroup::new();
        assert_eq!(
            evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
            EffectiveAttestation::Attested
        );
    }

    #[test]
    fn cgroup_files_without_trailing_newline_are_attested() {
        let files: Vec<(&str, String)> = valid_cgroup()
            .into_iter()
            .map(|(key, value)| (key, value.trim_end().to_owned()))
            .collect();
        let cgroup = Cgroup::with_files(&files);
        assert_eq!(
            evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
            EffectiveAttestation::Attested
        );
    }

    #[test]
    fn no_absent_property_can_attest() {
        let cgroup = Cgroup::new();
        for (name, _) in valid_properties() {
            let properties: Vec<(String, String)> = valid_properties()
                .into_iter()
                .filter(|(key, _)| *key != name)
                .collect();
            assert_eq!(
                evaluate_owned(&properties, &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "absent {name}"
            );
        }
        assert_eq!(
            evaluate_owned(&[], &cgroup.root, RUNTIME),
            EffectiveAttestation::Unavailable
        );
    }

    #[test]
    fn unknown_or_unreadable_property_is_unavailable() {
        let cgroup = Cgroup::new();
        let owned = valid_properties();
        for (name, _) in &owned {
            for failed in [PropertyReading::Unknown, PropertyReading::Unreadable] {
                let readings: Vec<(&str, PropertyReading<'_>)> = owned
                    .iter()
                    .map(|(key, value)| {
                        if key == name {
                            (key.as_str(), failed)
                        } else {
                            (key.as_str(), PropertyReading::Value(value.as_str()))
                        }
                    })
                    .collect();
                assert_eq!(
                    EffectiveAttestation::evaluate(&readings, &cgroup.root, RUNTIME, &approved()),
                    EffectiveAttestation::Unavailable,
                    "{name} {failed:?}"
                );
            }
        }
    }

    #[test]
    fn duplicated_property_is_ambiguous() {
        let cgroup = Cgroup::new();
        for (name, value) in valid_properties() {
            let mut properties = valid_properties();
            properties.push((name.clone(), value));
            assert_eq!(
                evaluate_owned(&properties, &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "duplicated {name}"
            );
        }
    }

    #[test]
    fn decimal_property_that_is_laxer_or_not_strict_is_unavailable() {
        let cgroup = Cgroup::new();
        let valid = valid_properties();
        for name in DECIMAL_PROPERTIES {
            let current = &valid
                .iter()
                .find(|(key, _)| key == name)
                .expect("fixture")
                .1;
            let laxer = (current.parse::<u64>().expect("fixture decimal") + 1).to_string();
            for raw in [
                laxer.as_str(),
                "infinity",
                "max",
                "",
                "abc",
                OVERFLOW,
                &format!("+{current}"),
                &format!(" {current}"),
                &format!("{current} "),
                &format!("0{current}"),
                &format!("{current}\n"),
            ] {
                assert_eq!(
                    evaluate_owned(&with_value(name, raw), &cgroup.root, RUNTIME),
                    EffectiveAttestation::Unavailable,
                    "{name}={raw:?}"
                );
            }
        }
    }

    #[test]
    fn root_worker_identity_is_unavailable() {
        let cgroup = Cgroup::new();
        for (uid, gid) in [(0, GID), (UID, 0)] {
            let mut properties = with_value("User", &uid.to_string());
            let group = properties
                .iter_mut()
                .find(|(key, _)| key == "Group")
                .expect("group");
            group.1 = gid.to_string();
            let readings: Vec<(&str, PropertyReading<'_>)> = properties
                .iter()
                .map(|(key, value)| (key.as_str(), PropertyReading::Value(value.as_str())))
                .collect();
            assert_eq!(
                EffectiveAttestation::evaluate(
                    &readings,
                    &cgroup.root,
                    RUNTIME,
                    &ApprovedWorker::create(unit(), uid, gid, JAVA, JAR),
                ),
                EffectiveAttestation::Unavailable,
                "uid {uid} gid {gid}"
            );
        }
    }

    #[test]
    fn other_worker_identity_is_unavailable() {
        let cgroup = Cgroup::new();
        for name in ["User", "Group"] {
            for raw in ["0", "2103", "storecore-media", "root"] {
                assert_eq!(
                    evaluate_owned(&with_value(name, raw), &cgroup.root, RUNTIME),
                    EffectiveAttestation::Unavailable,
                    "{name}={raw}"
                );
            }
        }
        assert_eq!(
            evaluate_owned(&with_value("DynamicUser", "yes"), &cgroup.root, RUNTIME),
            EffectiveAttestation::Unavailable
        );
    }

    #[test]
    fn namespaces_and_no_new_privileges_absent_or_laxer_are_unavailable() {
        let cgroup = Cgroup::new();
        for name in YES_PROPERTIES {
            for raw in ["no", "", "true", "1", "YES", "yes ", "n/a"] {
                assert_eq!(
                    evaluate_owned(&with_value(name, raw), &cgroup.root, RUNTIME),
                    EffectiveAttestation::Unavailable,
                    "{name}={raw:?}"
                );
            }
        }
    }

    #[test]
    fn socket_families_absent_or_laxer_are_unavailable() {
        let cgroup = Cgroup::new();
        for raw in [
            "",
            "~",
            "~AF_INET",
            "~AF_INET6",
            "AF_UNIX AF_INET",
            "AF_UNIX AF_INET6",
            "AF_INET,",
            "~AF_INET AF_INET6 n/a",
            "n/a",
        ] {
            assert_eq!(
                evaluate_owned(
                    &with_value("RestrictAddressFamilies", raw),
                    &cgroup.root,
                    RUNTIME
                ),
                EffectiveAttestation::Unavailable,
                "families {raw:?}"
            );
        }
        assert_eq!(
            evaluate_owned(
                &with_value("RestrictAddressFamilies", "AF_UNIX AF_NETLINK"),
                &cgroup.root,
                RUNTIME
            ),
            EffectiveAttestation::Attested
        );
    }

    #[test]
    fn kill_mode_other_than_control_group_is_unavailable() {
        let cgroup = Cgroup::new();
        for raw in ["mixed", "process", "none", "", "control-group "] {
            assert_eq!(
                evaluate_owned(&with_value("KillMode", raw), &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "KillMode={raw:?}"
            );
        }
    }

    #[test]
    fn cpu_quota_other_than_one_cpu_is_unavailable() {
        let cgroup = Cgroup::new();
        for raw in ["infinity", "2s", "", "n/a", "100%", "1000001"] {
            assert_eq!(
                evaluate_owned(
                    &with_value("CPUQuotaPerSecUSec", raw),
                    &cgroup.root,
                    RUNTIME
                ),
                EffectiveAttestation::Unavailable,
                "CPUQuotaPerSecUSec={raw:?}"
            );
        }
    }

    #[test]
    fn absent_cgroup_file_is_unavailable() {
        for name in CGROUP_FILES {
            let cgroup = Cgroup::without(name);
            assert_eq!(
                evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "absent {name}"
            );
        }
    }

    #[test]
    fn cgroup_decimal_file_that_is_max_laxer_or_ambiguous_is_unavailable() {
        for name in CGROUP_DECIMAL_FILES {
            let current = valid_cgroup()
                .into_iter()
                .find(|(key, _)| *key == name)
                .expect("fixture")
                .1;
            let current = current.trim_end();
            let laxer = format!("{}\n", current.parse::<u64>().expect("decimal") + 1);
            for raw in [
                laxer.as_str(),
                "max\n",
                "\n",
                "",
                "abc\n",
                &format!("{OVERFLOW}\n"),
                &format!("{current}\n{current}\n"),
                &format!(" {current}\n"),
                &format!("{current}\n\n"),
                &format!("0{current}\n"),
            ] {
                let cgroup = Cgroup::replaced(name, raw);
                assert_eq!(
                    evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
                    EffectiveAttestation::Unavailable,
                    "{name}={raw:?}"
                );
            }
        }
    }

    #[test]
    fn oom_group_disabled_is_unavailable() {
        for raw in ["0\n", "0"] {
            let cgroup = Cgroup::replaced("memory.oom.group", raw);
            assert_eq!(
                evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "memory.oom.group={raw:?}"
            );
        }
    }

    #[test]
    fn cgroup_cpu_max_other_than_one_cpu_is_unavailable() {
        for raw in [
            "max 100000\n",
            "200000 100000\n",
            "50000 100000\n",
            "0 0\n",
            "100000\n",
            "100000  100000\n",
            "100000 100000 100000\n",
            "",
        ] {
            let cgroup = Cgroup::replaced("cpu.max", raw);
            assert_eq!(
                evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "cpu.max={raw:?}"
            );
        }
    }

    #[test]
    fn oversized_cgroup_file_is_unavailable() {
        let padded = format!("{}{WORKER_TASKS_MAX}\n", "0".repeat(80));
        let cgroup = Cgroup::replaced("pids.max", &padded);
        assert_eq!(
            evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
            EffectiveAttestation::Unavailable
        );
    }

    #[test]
    fn symlinked_or_non_regular_cgroup_file_is_unavailable() {
        for name in CGROUP_FILES {
            let cgroup = Cgroup::without(name);
            let target = cgroup.root.join("decoy");
            let contents = valid_cgroup()
                .into_iter()
                .find(|(key, _)| *key == name)
                .expect("fixture")
                .1;
            fs::write(&target, contents).expect("decoy");
            symlink(&target, cgroup.dir.join(name)).expect("symlink");
            assert_eq!(
                evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "symlinked {name}"
            );

            let cgroup = Cgroup::without(name);
            fs::create_dir(cgroup.dir.join(name)).expect("directory");
            assert_eq!(
                evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "directory {name}"
            );
        }
    }

    #[test]
    fn unreadable_cgroup_file_is_unavailable() {
        if rustix::process::geteuid().is_root() {
            return;
        }
        let cgroup = Cgroup::new();
        fs::set_permissions(
            cgroup.dir.join("memory.max"),
            fs::Permissions::from_mode(0o000),
        )
        .expect("chmod");
        assert_eq!(
            evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
            EffectiveAttestation::Unavailable
        );
    }

    #[test]
    fn missing_or_symlinked_cgroup_root_is_unavailable() {
        let cgroup = Cgroup::new();
        assert_eq!(
            evaluate_owned(&valid_properties(), &cgroup.root.join("absent"), RUNTIME),
            EffectiveAttestation::Unavailable
        );
        let link = cgroup.root.with_extension("link");
        symlink(&cgroup.root, &link).expect("symlink");
        let result = evaluate_owned(&valid_properties(), &link, RUNTIME);
        let _ = fs::remove_file(&link);
        assert_eq!(result, EffectiveAttestation::Unavailable);
        assert_eq!(
            evaluate_owned(&valid_properties(), &cgroup.dir.join("memory.max"), RUNTIME),
            EffectiveAttestation::Unavailable
        );
    }

    #[test]
    fn control_group_outside_the_approved_unit_is_unavailable() {
        let cgroup = Cgroup::new();
        let unit = unit_str();
        for raw in [
            String::new(),
            "/".to_owned(),
            format!("{SLICE}/{unit}"),
            format!("/{SLICE}/{unit}/"),
            format!("//{SLICE}/{unit}"),
            format!("/{SLICE}//{unit}"),
            format!("/{SLICE}/./{unit}"),
            format!("/{SLICE}/../{SLICE}/{unit}"),
            format!("/{SLICE}"),
            format!("/{SLICE}/storecore-media-cdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcd.service"),
            format!("/other.slice/{unit}"),
        ] {
            assert_eq!(
                evaluate_owned(&with_value("ControlGroup", &raw), &cgroup.root, RUNTIME),
                EffectiveAttestation::Unavailable,
                "ControlGroup={raw:?}"
            );
        }
    }

    #[test]
    fn symlinked_control_group_component_is_unavailable() {
        let cgroup = Cgroup::new();
        let unit = unit_str();
        symlink(cgroup.root.join(SLICE), cgroup.root.join("alias.slice")).expect("slice link");
        assert_eq!(
            evaluate_owned(
                &with_value("ControlGroup", &format!("/alias.slice/{unit}")),
                &cgroup.root,
                RUNTIME
            ),
            EffectiveAttestation::Unavailable
        );
        let decoy = cgroup.root.join("decoy");
        fs::rename(&cgroup.dir, &decoy).expect("move worker cgroup");
        symlink(&decoy, &cgroup.dir).expect("unit link");
        assert_eq!(
            evaluate_owned(&valid_properties(), &cgroup.root, RUNTIME),
            EffectiveAttestation::Unavailable
        );
    }

    #[test]
    fn runtime_dependency_failure_or_digest_drift_is_unavailable() {
        let cgroup = Cgroup::new();
        for error in [
            RuntimeError::UnknownKind,
            RuntimeError::Unavailable,
            RuntimeError::NotRegular,
            RuntimeError::Ownership,
            RuntimeError::Permissions,
            RuntimeError::LinkCount,
            RuntimeError::DigestMismatch,
            RuntimeError::IdentityDrift,
        ] {
            assert_eq!(
                evaluate_owned(&valid_properties(), &cgroup.root, Err(error)),
                EffectiveAttestation::Unavailable,
                "{error:?}"
            );
        }
        for reading in [
            RuntimeReading::create([0x33; 32], JAR),
            RuntimeReading::create(JAVA, [0x33; 32]),
            RuntimeReading::create(JAR, JAVA),
        ] {
            assert_eq!(
                evaluate_owned(&valid_properties(), &cgroup.root, Ok(reading)),
                EffectiveAttestation::Unavailable,
                "{reading:?}"
            );
        }
    }
}
