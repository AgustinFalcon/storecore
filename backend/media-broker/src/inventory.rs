//! Production runtime inventory (4B-3b, D2).

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

use crate::reconcile::{AdapterError, ObservedJob, RuntimeAdapter};
use crate::state::{JobId, Principal};
use crate::unit::UnitState;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum InventoryError {
    InvalidMountRoot,
    PatternNotAllowed,
    Unavailable,
    Unclassifiable,
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct UnitPatterns {
    mount: String,
}

impl UnitPatterns {
    /// # Errors
    ///
    /// Stub.
    pub fn derive(_mount_root: &Path) -> Result<Self, InventoryError> {
        todo!()
    }

    #[must_use]
    pub fn as_array(&self) -> [&str; 2] {
        todo!()
    }
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct ListUnitsRequest {
    patterns: Vec<String>,
}

impl ListUnitsRequest {
    /// # Errors
    ///
    /// Stub.
    pub fn new(_allowed: &UnitPatterns, _requested: &[&str]) -> Result<Self, InventoryError> {
        todo!()
    }

    #[must_use]
    pub fn derive(_allowed: &UnitPatterns) -> Self {
        todo!()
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
    /// # Errors
    ///
    /// Stub.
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

/// # Errors
///
/// Stub.
pub fn parse_mountinfo(_text: &[u8]) -> Result<Vec<MountEntry>, InventoryError> {
    todo!()
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum MountView {
    Exact,
    Anomalous,
}

/// # Errors
///
/// Stub.
pub fn classify_mounts(
    _entries: &[MountEntry],
    _mount_root: &Path,
    _worker: Principal,
) -> Result<BTreeMap<JobId, MountView>, InventoryError> {
    todo!()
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

/// # Errors
///
/// Stub.
pub fn classify_units(
    _units: &[ListedUnit],
    _patterns: &UnitPatterns,
) -> Result<BTreeMap<JobId, UnitView>, InventoryError> {
    todo!()
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum CgroupView {
    Empty,
    Processes,
    UnknownChildren,
}

/// # Errors
///
/// Stub.
pub fn read_cgroups(_root: &Path) -> Result<BTreeMap<JobId, CgroupView>, InventoryError> {
    todo!()
}

#[must_use]
pub fn aggregate(
    _units: &BTreeMap<JobId, UnitView>,
    _mounts: &BTreeMap<JobId, MountView>,
    _cgroups: &BTreeMap<JobId, CgroupView>,
) -> Vec<ObservedJob> {
    todo!()
}

pub struct ProductionAdapter<L: UnitLister> {
    lister: L,
}

impl<L: UnitLister> ProductionAdapter<L> {
    /// # Errors
    ///
    /// Stub.
    pub fn with_sources(
        _lister: L,
        _mount_root: PathBuf,
        _worker: Principal,
        _mountinfo: PathBuf,
        _cgroup_root: PathBuf,
    ) -> Result<Self, InventoryError> {
        todo!()
    }

    #[must_use]
    pub const fn lister(&self) -> &L {
        &self.lister
    }
}

impl<L: UnitLister> RuntimeAdapter for ProductionAdapter<L> {
    fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
        todo!()
    }

    fn terminate(
        &mut self,
        _job_id: JobId,
    ) -> Result<crate::reconcile::RuntimeState, AdapterError> {
        todo!()
    }
}

#[cfg(test)]
mod tests;
