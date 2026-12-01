//! Production runtime inventory (4B-3b, D2).
//!
//! `enumerate` reads three independent sources and requires them to agree:
//! systemd (`ListUnitsByPatterns` with exactly two derived patterns),
//! `/proc/self/mountinfo` and the worker cgroups. Every item is attributed to a
//! job by exact derived identity. An item that cannot be attributed or
//! classified is never omitted: the whole inventory fails closed, and a job
//! whose sources disagree is [`RuntimeState::Unknown`].

use std::collections::{BTreeMap, BTreeSet};
use std::ffi::OsStr;
use std::fs;
use std::os::unix::ffi::OsStrExt;
use std::path::{Component, Path, PathBuf};
use std::thread;
use std::time::Duration;

use crate::dbus::ZbusSystemd;
use crate::reconcile::{AdapterError, ObservedJob, RuntimeAdapter, RuntimeState};
use crate::runtime::ApprovedRuntime;
use crate::state::{JobId, Principal};
use crate::systemd::{MOUNT_BYTES, MOUNT_INODES, SystemdControl, SystemdError, TransientUnits};
use crate::unit::{UnitKind, UnitState, mount_unit_name};

const WORKER_PATTERN: &str = "storecore-media-*.service";
const WORKER_PREFIX: &str = "storecore-media-";
const WORKER_SUFFIX: &str = ".service";
const MOUNT_SUFFIX: &str = ".mount";
const JOB_HEX_LEN: usize = 32;
const UNIT_NAME_MAX: usize = 255;
const SYSTEM_MOUNTINFO: &str = "/proc/self/mountinfo";
const SYSTEM_CGROUP_ROOT: &str = "/sys/fs/cgroup";
const WORKER_SLICE: &str = "system.slice";
const LOADED: &str = "loaded";

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum InventoryError {
    /// `mount_root` cannot produce a safe, unambiguous `.mount` glob.
    InvalidMountRoot,
    /// A `ListUnitsByPatterns` request asked for a pattern outside D2.
    PatternNotAllowed,
    /// A source could not be read completely.
    Unavailable,
    /// An item matched a pattern or lives under `mount_root` but has no exact
    /// derived job identity.
    Unclassifiable,
}

/// The two `ListUnitsByPatterns` patterns D2 allows: the fixed worker pattern
/// and the `.mount` pattern derived from `mount_root`.
#[derive(Clone, Debug, Eq, PartialEq)]
pub struct UnitPatterns {
    mount_stem: String,
    mount: String,
}

impl UnitPatterns {
    /// Derives the `.mount` glob from the systemd escape of `mount_root`.
    ///
    /// Roots whose escape needs `\x` sequences are rejected: `fnmatch` would
    /// read the backslash as an escape and the glob could silently miss units.
    ///
    /// # Errors
    ///
    /// Returns [`InventoryError::InvalidMountRoot`] when the root is not an
    /// absolute normalized path or its escape is not glob-literal.
    pub fn derive(mount_root: &Path) -> Result<Self, InventoryError> {
        let name = mount_unit_name(mount_root).ok_or(InventoryError::InvalidMountRoot)?;
        let stem = name
            .as_bytes()
            .strip_suffix(MOUNT_SUFFIX.as_bytes())
            .ok_or(InventoryError::InvalidMountRoot)?;
        let literal = stem
            .iter()
            .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'_' | b'-' | b'.' | b':'));
        let fits = stem.len() + 1 + JOB_HEX_LEN + MOUNT_SUFFIX.len() <= UNIT_NAME_MAX;
        if stem.is_empty() || stem == b"-" || !literal || !fits {
            return Err(InventoryError::InvalidMountRoot);
        }
        let stem =
            String::from_utf8(stem.to_vec()).map_err(|_| InventoryError::InvalidMountRoot)?;
        let mount = format!("{stem}-*{MOUNT_SUFFIX}");
        Ok(Self {
            mount_stem: stem,
            mount,
        })
    }

    #[must_use]
    pub fn as_array(&self) -> [&str; 2] {
        [WORKER_PATTERN, &self.mount]
    }
}

/// A `ListUnitsByPatterns` request. It can only be built from the two derived
/// patterns, so the bus layer cannot send anything else.
#[derive(Clone, Debug, Eq, PartialEq)]
pub struct ListUnitsRequest {
    patterns: Vec<String>,
}

impl ListUnitsRequest {
    /// # Errors
    ///
    /// Returns [`InventoryError::PatternNotAllowed`] unless `requested` is
    /// exactly the worker pattern followed by the derived `.mount` pattern.
    pub fn new(allowed: &UnitPatterns, requested: &[&str]) -> Result<Self, InventoryError> {
        if requested != allowed.as_array() {
            return Err(InventoryError::PatternNotAllowed);
        }
        Ok(Self::derive(allowed))
    }

    #[must_use]
    pub fn derive(allowed: &UnitPatterns) -> Self {
        Self {
            patterns: allowed.as_array().iter().map(|p| (*p).to_owned()).collect(),
        }
    }

    #[must_use]
    pub fn patterns(&self) -> &[String] {
        &self.patterns
    }
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct ListedUnit {
    pub name: String,
    pub load_state: String,
    pub active_state: String,
}

pub trait UnitLister {
    /// Lists the units matching `request`, which is already authorized.
    ///
    /// # Errors
    ///
    /// Returns [`InventoryError::Unavailable`] when systemd cannot answer.
    fn list_units_by_patterns(
        &mut self,
        request: &ListUnitsRequest,
    ) -> Result<Vec<ListedUnit>, InventoryError>;
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct MountEntry {
    mount_point: PathBuf,
    fstype: String,
    source: Vec<u8>,
    options: String,
    super_options: String,
}

impl MountEntry {
    #[must_use]
    pub fn mount_point(&self) -> &Path {
        &self.mount_point
    }

    #[must_use]
    pub fn fstype(&self) -> &str {
        &self.fstype
    }

    #[must_use]
    pub fn source(&self) -> &[u8] {
        &self.source
    }
}

/// Parses `mountinfo`. One illegible line, a bad escape or a missing final
/// newline (truncated read) fails the whole parse.
///
/// # Errors
///
/// Returns [`InventoryError::Unavailable`] when any part is not legible.
pub fn parse_mountinfo(text: &[u8]) -> Result<Vec<MountEntry>, InventoryError> {
    let body = text
        .strip_suffix(b"\n")
        .ok_or(InventoryError::Unavailable)?;
    body.split(|byte| *byte == b'\n').map(parse_line).collect()
}

fn parse_line(line: &[u8]) -> Result<MountEntry, InventoryError> {
    let fields: Vec<&[u8]> = line.split(|byte| *byte == b' ').collect();
    if fields.len() < 10 || fields.iter().any(|field| field.is_empty()) {
        return Err(InventoryError::Unavailable);
    }
    let numeric = |field: &[u8]| field.iter().all(u8::is_ascii_digit);
    if !numeric(fields[0]) || !numeric(fields[1]) {
        return Err(InventoryError::Unavailable);
    }
    let device = fields[2];
    let mut parts = device.split(|byte| *byte == b':');
    if !matches!(
        (parts.next(), parts.next(), parts.next()),
        (Some(major), Some(minor), None) if numeric(major) && numeric(minor)
    ) {
        return Err(InventoryError::Unavailable);
    }
    let separator = fields[6..]
        .iter()
        .position(|field| *field == b"-")
        .map(|index| index + 6)
        .ok_or(InventoryError::Unavailable)?;
    if fields.len() != separator + 4 {
        return Err(InventoryError::Unavailable);
    }
    let text =
        |field: &[u8]| String::from_utf8(field.to_vec()).map_err(|_| InventoryError::Unavailable);
    let mount_point = unescape(fields[4])?;
    Ok(MountEntry {
        mount_point: PathBuf::from(OsStr::from_bytes(&mount_point)),
        fstype: text(fields[separator + 1])?,
        source: unescape(fields[separator + 2])?,
        options: text(fields[5])?,
        super_options: text(fields[separator + 3])?,
    })
}

fn unescape(field: &[u8]) -> Result<Vec<u8>, InventoryError> {
    let mut out = Vec::with_capacity(field.len());
    let mut index = 0;
    while index < field.len() {
        if field[index] != b'\\' {
            out.push(field[index]);
            index += 1;
            continue;
        }
        let digits = field
            .get(index + 1..index + 4)
            .ok_or(InventoryError::Unavailable)?;
        if !digits.iter().all(|digit| (b'0'..=b'7').contains(digit)) || digits[0] > b'3' {
            return Err(InventoryError::Unavailable);
        }
        out.push(
            digits
                .iter()
                .fold(0_u8, |value, digit| (value << 3) | (digit - b'0')),
        );
        index += 4;
    }
    Ok(out)
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum MountView {
    /// The mount has the exact derived `Where`, type, flags, size and owner.
    Exact,
    /// A mount for this job exists but is not the exact derived one.
    Anomalous,
}

/// Classifies every mount under `mount_root` by job. The root itself and
/// mounts outside it are not part of the inventory.
///
/// # Errors
///
/// Returns [`InventoryError::Unclassifiable`] when a mount under the root has
/// no exact job identity: it is never omitted.
pub fn classify_mounts(
    entries: &[MountEntry],
    mount_root: &Path,
    worker: Principal,
) -> Result<BTreeMap<JobId, MountView>, InventoryError> {
    let mut views = BTreeMap::new();
    for entry in entries {
        let Ok(relative) = entry.mount_point.strip_prefix(mount_root) else {
            continue;
        };
        let mut components = relative.components();
        let Some(first) = components.next() else {
            continue;
        };
        let Component::Normal(first) = first else {
            return Err(InventoryError::Unclassifiable);
        };
        let first = first.as_bytes();
        let job = first
            .get(..JOB_HEX_LEN)
            .and_then(parse_job_hex)
            .ok_or(InventoryError::Unclassifiable)?;
        let exact = first.len() == JOB_HEX_LEN
            && components.next().is_none()
            && expected_mount(entry, worker);
        let view = if exact && !views.contains_key(&job) {
            MountView::Exact
        } else {
            MountView::Anomalous
        };
        views.insert(job, view);
    }
    Ok(views)
}

fn expected_mount(entry: &MountEntry, worker: Principal) -> bool {
    let flags: BTreeSet<&str> = entry.options.split(',').collect();
    let super_tokens: Vec<&str> = entry.super_options.split(',').collect();
    let required = [
        "mode=3770".to_owned(),
        format!("size={}k", MOUNT_BYTES / 1024),
        format!("nr_inodes={MOUNT_INODES}"),
        format!("gid={}", worker.gid()),
    ];
    entry.fstype == "tmpfs"
        && entry.source == b"tmpfs"
        && ["nosuid", "nodev", "noexec"]
            .iter()
            .all(|flag| flags.contains(flag))
        && required
            .iter()
            .all(|token| super_tokens.contains(&token.as_str()))
        && super_tokens
            .iter()
            .all(|token| !token.starts_with("uid=") || *token == "uid=0")
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct UnitView {
    worker: Option<UnitState>,
    mount: Option<UnitState>,
}

impl UnitView {
    #[must_use]
    pub const fn new(worker: Option<UnitState>, mount: Option<UnitState>) -> Self {
        Self { worker, mount }
    }
}

/// Attributes each listed unit to a job by exact derived name.
///
/// # Errors
///
/// Returns [`InventoryError::Unclassifiable`] for a unit that matches a
/// pattern but is not exactly `storecore-media-<hex>.service` or
/// `<stem>-<hex>.mount`, and for duplicate rows.
pub fn classify_units(
    units: &[ListedUnit],
    patterns: &UnitPatterns,
) -> Result<BTreeMap<JobId, UnitView>, InventoryError> {
    let mount_prefix = format!("{}-", patterns.mount_stem);
    let mut views: BTreeMap<JobId, UnitView> = BTreeMap::new();
    for unit in units {
        let state = if unit.load_state == LOADED {
            UnitState::from_active_state(&unit.active_state)
        } else {
            UnitState::Unknown
        };
        let (hex, is_worker) = if let Some(hex) = unit
            .name
            .strip_prefix(WORKER_PREFIX)
            .and_then(|rest| rest.strip_suffix(WORKER_SUFFIX))
        {
            (hex, true)
        } else if let Some(hex) = unit
            .name
            .strip_prefix(mount_prefix.as_str())
            .and_then(|rest| rest.strip_suffix(MOUNT_SUFFIX))
        {
            (hex, false)
        } else {
            return Err(InventoryError::Unclassifiable);
        };
        let job = parse_job_hex(hex.as_bytes()).ok_or(InventoryError::Unclassifiable)?;
        let view = views.entry(job).or_insert(UnitView::new(None, None));
        let slot = if is_worker {
            &mut view.worker
        } else {
            &mut view.mount
        };
        if slot.replace(state).is_some() {
            return Err(InventoryError::Unclassifiable);
        }
    }
    Ok(views)
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum CgroupView {
    Empty,
    Processes,
    UnknownChildren,
}

/// Reads the worker cgroups under `<root>/system.slice`.
///
/// # Errors
///
/// Returns [`InventoryError::Unavailable`] when the slice or a derived cgroup
/// cannot be read, and [`InventoryError::Unclassifiable`] when an entry starts
/// with the worker prefix but is not exactly a derived worker cgroup.
pub fn read_cgroups(root: &Path) -> Result<BTreeMap<JobId, CgroupView>, InventoryError> {
    let slice = root.join(WORKER_SLICE);
    let mut views = BTreeMap::new();
    for entry in fs::read_dir(&slice).map_err(|_| InventoryError::Unavailable)? {
        let entry = entry.map_err(|_| InventoryError::Unavailable)?;
        let name = entry.file_name();
        let Some(rest) = name.as_bytes().strip_prefix(WORKER_PREFIX.as_bytes()) else {
            continue;
        };
        let job = rest
            .strip_suffix(WORKER_SUFFIX.as_bytes())
            .and_then(parse_job_hex)
            .ok_or(InventoryError::Unclassifiable)?;
        let kind = entry.file_type().map_err(|_| InventoryError::Unavailable)?;
        if !kind.is_dir() {
            return Err(InventoryError::Unclassifiable);
        }
        views.insert(job, read_group(&entry.path())?);
    }
    Ok(views)
}

fn read_group(path: &Path) -> Result<CgroupView, InventoryError> {
    let mut children = false;
    for child in fs::read_dir(path).map_err(|_| InventoryError::Unavailable)? {
        let child = child.map_err(|_| InventoryError::Unavailable)?;
        let kind = child.file_type().map_err(|_| InventoryError::Unavailable)?;
        children |= kind.is_dir();
    }
    let procs = fs::read(path.join("cgroup.procs")).map_err(|_| InventoryError::Unavailable)?;
    if children {
        Ok(CgroupView::UnknownChildren)
    } else if procs.iter().any(|byte| !byte.is_ascii_whitespace()) {
        Ok(CgroupView::Processes)
    } else {
        Ok(CgroupView::Empty)
    }
}

/// Folds the three sources into one state per observed job. Jobs seen by no
/// source do not appear (they are `Absent`).
#[must_use]
pub fn aggregate(
    units: &BTreeMap<JobId, UnitView>,
    mounts: &BTreeMap<JobId, MountView>,
    cgroups: &BTreeMap<JobId, CgroupView>,
) -> Vec<ObservedJob> {
    let jobs: BTreeSet<JobId> = units
        .keys()
        .chain(mounts.keys())
        .chain(cgroups.keys())
        .copied()
        .collect();
    jobs.into_iter()
        .map(|job| {
            let state = decide(
                units.get(&job).copied(),
                mounts.get(&job).copied(),
                cgroups.get(&job).copied(),
            );
            ObservedJob::create(job, state)
        })
        .collect()
}

fn decide(
    units: Option<UnitView>,
    mount: Option<MountView>,
    cgroup: Option<CgroupView>,
) -> RuntimeState {
    let UnitView {
        worker,
        mount: mount_unit,
    } = units.unwrap_or(UnitView::new(None, None));
    let visible = match mount {
        Some(MountView::Anomalous) => return RuntimeState::Unknown,
        Some(MountView::Exact) => true,
        None => false,
    };
    if cgroup == Some(CgroupView::UnknownChildren)
        || (cgroup.is_some() && worker.is_none())
        || worker == Some(UnitState::Unknown)
    {
        return RuntimeState::Unknown;
    }
    match mount_unit {
        Some(UnitState::Active) if visible => {}
        Some(UnitState::Inactive | UnitState::Failed) | None if !visible => {}
        _ => return RuntimeState::Unknown,
    }
    let worker_running = matches!(
        worker,
        Some(UnitState::Active | UnitState::Activating | UnitState::Deactivating)
    ) || matches!(cgroup, Some(CgroupView::Empty | CgroupView::Processes));
    if worker_running {
        RuntimeState::Active
    } else if mount_unit == Some(UnitState::Active) {
        RuntimeState::Retained
    } else if worker.is_some() || mount_unit.is_some() {
        RuntimeState::Terminal
    } else {
        RuntimeState::Unknown
    }
}

fn parse_job_hex(hex: &[u8]) -> Option<JobId> {
    if hex.len() != JOB_HEX_LEN {
        return None;
    }
    let mut bytes = [0_u8; 16];
    for (slot, pair) in bytes.iter_mut().zip(hex.as_chunks::<2>().0) {
        *slot = (nibble(pair[0])? << 4) | nibble(pair[1])?;
    }
    JobId::create(bytes)
}

const fn nibble(byte: u8) -> Option<u8> {
    match byte {
        b'0'..=b'9' => Some(byte - b'0'),
        b'a'..=b'f' => Some(byte - b'a' + 10),
        _ => None,
    }
}

/// Everything the production adapter needs from PID 1: the D2 inventory
/// query and the internally derived stop. Callers cannot pass unit names.
pub trait RuntimeHost: UnitLister + SystemdControl {}

impl<T: UnitLister + SystemdControl> RuntimeHost for T {}

const SETTLE_ATTEMPTS: u32 = 10;
const SETTLE_INTERVAL: Duration = Duration::from_millis(50);

/// Production [`RuntimeAdapter`]: aggregate inventory, worker-only terminate
/// and post-ACK mount cleanup, each verified against the inventory.
pub struct ProductionAdapter<H: RuntimeHost> {
    host: H,
    runtime: ApprovedRuntime,
    patterns: UnitPatterns,
    request: ListUnitsRequest,
    mount_root: PathBuf,
    worker: Principal,
    mountinfo: PathBuf,
    cgroup_root: PathBuf,
    settle_attempts: u32,
    settle_interval: Duration,
}

impl ProductionAdapter<ZbusSystemd> {
    /// Connects to the system bus and reads the real `mountinfo` and cgroup
    /// hierarchy.
    ///
    /// # Errors
    ///
    /// Returns [`InventoryError::InvalidMountRoot`] for an unusable root and
    /// [`InventoryError::Unavailable`] when the system bus cannot be opened.
    pub fn system(
        mount_root: PathBuf,
        worker: Principal,
        runtime: ApprovedRuntime,
    ) -> Result<Self, InventoryError> {
        let host = ZbusSystemd::connect_system().map_err(|_| InventoryError::Unavailable)?;
        Self::with_sources(
            host,
            runtime,
            mount_root,
            worker,
            PathBuf::from(SYSTEM_MOUNTINFO),
            PathBuf::from(SYSTEM_CGROUP_ROOT),
        )
    }
}

impl<H: RuntimeHost> ProductionAdapter<H> {
    /// Builds the adapter over injectable sources (tests use fixtures).
    ///
    /// # Errors
    ///
    /// Returns [`InventoryError::InvalidMountRoot`] when `mount_root` cannot
    /// produce the D2 patterns.
    pub fn with_sources(
        host: H,
        runtime: ApprovedRuntime,
        mount_root: PathBuf,
        worker: Principal,
        mountinfo: PathBuf,
        cgroup_root: PathBuf,
    ) -> Result<Self, InventoryError> {
        let patterns = UnitPatterns::derive(&mount_root)?;
        let request = ListUnitsRequest::derive(&patterns);
        Ok(Self {
            host,
            runtime,
            patterns,
            request,
            mount_root,
            worker,
            mountinfo,
            cgroup_root,
            settle_attempts: SETTLE_ATTEMPTS,
            settle_interval: SETTLE_INTERVAL,
        })
    }

    /// Bounds how long a verification waits for systemd and the kernel to
    /// finish removing a stopped unit before it fails closed.
    #[must_use]
    pub const fn with_settle(mut self, attempts: u32, interval: Duration) -> Self {
        self.settle_attempts = attempts;
        self.settle_interval = interval;
        self
    }

    #[must_use]
    pub const fn host(&self) -> &H {
        &self.host
    }

    fn units_for(&self, job_id: JobId) -> Result<TransientUnits, AdapterError> {
        TransientUnits::derive(job_id, self.mount_root.clone(), self.worker, &self.runtime)
            .map_err(|_| AdapterError::Unavailable)
    }

    fn job_state(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
        let observed = self.inventory().map_err(|_| AdapterError::Unavailable)?;
        Ok(observed
            .iter()
            .find(|job| job.job_id() == job_id)
            .map_or(RuntimeState::Absent, |job| job.state()))
    }

    /// Re-reads the inventory until `done` accepts the job's state or the
    /// bounded attempts run out; the last state read is what the caller
    /// classifies. An unreadable inventory aborts immediately.
    fn settle(
        &mut self,
        job_id: JobId,
        done: impl Fn(RuntimeState) -> bool,
    ) -> Result<RuntimeState, AdapterError> {
        let mut remaining = self.settle_attempts.max(1);
        loop {
            let state = self.job_state(job_id)?;
            remaining -= 1;
            if remaining == 0 || done(state) {
                return Ok(state);
            }
            thread::sleep(self.settle_interval);
        }
    }

    fn inventory(&mut self) -> Result<Vec<ObservedJob>, InventoryError> {
        let listed = self.host.list_units_by_patterns(&self.request)?;
        let units = classify_units(&listed, &self.patterns)?;
        let text = fs::read(&self.mountinfo).map_err(|_| InventoryError::Unavailable)?;
        let mounts = classify_mounts(&parse_mountinfo(&text)?, &self.mount_root, self.worker)?;
        let cgroups = read_cgroups(&self.cgroup_root)?;
        Ok(aggregate(&units, &mounts, &cgroups))
    }
}

impl<H: RuntimeHost> RuntimeAdapter for ProductionAdapter<H> {
    fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
        self.inventory().map_err(|_| AdapterError::Unavailable)
    }

    fn terminate(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
        if self.job_state(job_id)? == RuntimeState::Unknown {
            return Err(AdapterError::Unavailable);
        }
        let spec = self.units_for(job_id)?;
        require_stopped(self.host.stop(UnitKind::Worker, &spec))?;
        match self.settle(job_id, |state| {
            !matches!(state, RuntimeState::Active | RuntimeState::Unknown)
        })? {
            RuntimeState::Active => Err(AdapterError::Residual),
            RuntimeState::Unknown => Err(AdapterError::Unavailable),
            RuntimeState::Absent | RuntimeState::Retained | RuntimeState::Terminal => {
                Ok(RuntimeState::Terminal)
            }
        }
    }

    fn cleanup(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
        let spec = self.units_for(job_id)?;
        match self.job_state(job_id)? {
            RuntimeState::Absent => return Ok(RuntimeState::Absent),
            RuntimeState::Active => return Err(AdapterError::Residual),
            RuntimeState::Unknown => return Err(AdapterError::Unavailable),
            RuntimeState::Retained | RuntimeState::Terminal => {}
        }
        require_stopped(self.host.stop(UnitKind::Mount, &spec))?;
        // Inactive units may still be awaiting systemd collection. Only
        // complete absence finishes cleanup before the settle budget expires.
        match self.settle(job_id, |state| state == RuntimeState::Absent)? {
            proof @ (RuntimeState::Absent | RuntimeState::Terminal) => Ok(proof),
            RuntimeState::Retained | RuntimeState::Active => Err(AdapterError::Residual),
            RuntimeState::Unknown => Err(AdapterError::Unavailable),
        }
    }
}

fn require_stopped(result: Result<UnitState, SystemdError>) -> Result<(), AdapterError> {
    match result {
        Ok(UnitState::Inactive | UnitState::Failed) => Ok(()),
        _ => Err(AdapterError::Unavailable),
    }
}

#[cfg(test)]
mod tests;
