use std::collections::{BTreeMap, BTreeSet};

use crate::cleanup::{CleanupOutcome, cleanup};
use crate::journal::DurableBlockReason;
use crate::state::{JobId, JobState, OutputPhase};
use crate::store::{AdmissionBlock, BrokerStore, StoreError};

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum RuntimeState {
    Absent,
    Active,
    Terminal,
    /// Worker and worker cgroup absent, derived mount present and attested by
    /// systemd and `mountinfo`.
    Retained,
    Unknown,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct ObservedJob {
    job_id: JobId,
    state: RuntimeState,
}

impl ObservedJob {
    #[must_use]
    pub const fn create(job_id: JobId, state: RuntimeState) -> Self {
        Self { job_id, state }
    }

    #[must_use]
    pub const fn job_id(self) -> JobId {
        self.job_id
    }
    #[must_use]
    pub const fn state(self) -> RuntimeState {
        self.state
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum AdapterError {
    Unavailable,
    /// The stop was requested but a worker process, worker cgroup or mount
    /// provably remains. Callers quarantine instead of retrying.
    Residual,
}

pub trait RuntimeAdapter {
    /// Enumerates the complete broker-owned aggregate runtime inventory. One
    /// state represents the exact unit, cgroup and mount identity of a job;
    /// adapters must return `Unknown` rather than omit unverifiable evidence.
    ///
    /// # Errors
    ///
    /// Returns [`AdapterError::Unavailable`] when completeness cannot be
    /// proven.
    fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError>;

    /// Terminates one internally derived runtime identity. Only
    /// `Ok(`[`RuntimeState::Terminal`]`)` is a verified stop of the worker.
    ///
    /// # Errors
    ///
    /// Returns [`AdapterError::Residual`] when the worker or its cgroup
    /// survived the bounded stop (callers quarantine) and
    /// [`AdapterError::Unavailable`] when termination cannot be requested
    /// or verified.
    fn terminate(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError>;

    /// Removes the derived mount of a job whose output is durably
    /// acknowledged and proves the job left no mount behind. Returns
    /// [`RuntimeState::Absent`] or [`RuntimeState::Terminal`] (loaded but
    /// inactive units, no visible mount) only after that proof.
    ///
    /// # Errors
    ///
    /// Returns [`AdapterError::Residual`] when the mount, worker or cgroup
    /// provably remains, and [`AdapterError::Unavailable`] when absence cannot
    /// be proven. The default fails closed.
    fn cleanup(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
        Err(AdapterError::Unavailable)
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ReconcileStatus {
    Clean,
    AdmissionBlocked,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct ReconcileReport {
    status: ReconcileStatus,
    terminated: u32,
    transitioned: u32,
    mismatches: u32,
}

impl ReconcileReport {
    #[must_use]
    pub const fn status(self) -> ReconcileStatus {
        self.status
    }
    #[must_use]
    pub const fn terminated(self) -> u32 {
        self.terminated
    }
    #[must_use]
    pub const fn transitioned(self) -> u32 {
        self.transitioned
    }
    #[must_use]
    pub const fn mismatches(self) -> u32 {
        self.mismatches
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ReconcileError {
    InventoryUnavailable,
    DuplicateObservation,
    UnknownObservation,
    TerminationUnverified,
    CleanupUnverified,
    Store(StoreError),
}

/// Root-configured TTL for terminal work that never received an ACK (D5).
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum UnackedTtl {
    /// Keep terminal evidence indefinitely. Safe default used by tests that
    /// are not the D5 slice.
    Retain,
    /// Latch `AckLost` once `now_ms` is at least this many milliseconds after
    /// the job's last durable update, and only when terminate/unmount is proven
    /// (`Absent` or `Terminal`). A retained mount is never evicted.
    ExpireAfter(u64),
}

/// Reconciles durable jobs against an exact fake/real runtime inventory.
///
/// # Errors
///
/// Any unavailable observation, unknown observation of a non-released job,
/// duplicate identity, unverified termination or durable transition failure
/// closes admission and returns a closed [`ReconcileError`]. Unknown runtime
/// of a released job instead quarantines it and restores its reservation.
pub fn reconcile(
    store: &mut BrokerStore,
    adapter: &mut impl RuntimeAdapter,
    now_ms: u64,
) -> Result<ReconcileReport, ReconcileError> {
    reconcile_with_ttl(store, adapter, now_ms, UnackedTtl::Retain)
}

/// Reconciles durable jobs and applies [`UnackedTtl`] for terminal work without ACK.
///
/// # Errors
///
/// Same closed failures as [`reconcile`].
pub fn reconcile_with_ttl(
    store: &mut BrokerStore,
    adapter: &mut impl RuntimeAdapter,
    now_ms: u64,
    ttl: UnackedTtl,
) -> Result<ReconcileReport, ReconcileError> {
    store
        .require_recovery_pending()
        .map_err(ReconcileError::Store)?;
    let observations = adapter.enumerate().map_err(|_| {
        fail_closed(
            store,
            DurableBlockReason::ReconciliationUnavailable,
            AdmissionBlock::ReconciliationUnavailable,
            ReconcileError::InventoryUnavailable,
        )
    })?;
    let mut inventory = BTreeMap::new();
    for observation in observations {
        if observation.state() == RuntimeState::Unknown
            && !store
                .record(observation.job_id())
                .is_ok_and(|record| record.state() == JobState::Released)
        {
            return Err(fail_closed(
                store,
                DurableBlockReason::ReconciliationUnavailable,
                AdmissionBlock::ReconciliationUnavailable,
                ReconcileError::UnknownObservation,
            ));
        }
        if inventory
            .insert(observation.job_id(), observation.state())
            .is_some()
        {
            return Err(fail_closed(
                store,
                DurableBlockReason::ReconciliationMismatch,
                AdmissionBlock::ReconciliationMismatch,
                ReconcileError::DuplicateObservation,
            ));
        }
    }

    let records: Vec<_> = store.records().collect();
    let durable_ids: BTreeSet<_> = records.iter().map(|record| record.job_id()).collect();
    let mut report = MutableReport::default();

    for (job_id, state) in inventory
        .iter()
        .filter(|(job_id, _)| !durable_ids.contains(job_id))
    {
        record_mismatch(store, &mut report)?;
        if *state == RuntimeState::Active {
            terminate_verified(store, adapter, *job_id)?;
            report.terminated += 1;
        }
    }

    for record in records {
        let observed = inventory
            .get(&record.job_id())
            .copied()
            .unwrap_or(RuntimeState::Absent);
        if record.state().expects_runtime() {
            reconcile_expected(store, adapter, record, observed, now_ms, &mut report)?;
        } else {
            reconcile_non_running(store, adapter, record, observed, now_ms, ttl, &mut report)?;
        }
    }

    let admission = store
        .finish_reconciliation(report.mismatches != 0)
        .map_err(ReconcileError::Store)?;
    Ok(report.freeze(admission))
}

fn reconcile_expected(
    store: &mut BrokerStore,
    adapter: &mut impl RuntimeAdapter,
    record: crate::state::JobRecord,
    observed: RuntimeState,
    now_ms: u64,
    report: &mut MutableReport,
) -> Result<(), ReconcileError> {
    match observed {
        RuntimeState::Active => {
            if stop_worker(store, adapter, record.job_id())? == Stop::Residual {
                return quarantine_residual(store, &record, now_ms, report);
            }
            report.terminated += 1;
            transition(
                store,
                record.job_id(),
                record.revision(),
                JobState::Terminal,
                now_ms,
            )?;
            report.transitioned += 1;
        }
        RuntimeState::Retained => {
            if stop_worker(store, adapter, record.job_id())? == Stop::Residual {
                return quarantine_residual(store, &record, now_ms, report);
            }
            transition(
                store,
                record.job_id(),
                record.revision(),
                JobState::Terminal,
                now_ms,
            )?;
            report.transitioned += 1;
        }
        RuntimeState::Terminal => {
            transition(
                store,
                record.job_id(),
                record.revision(),
                JobState::Terminal,
                now_ms,
            )?;
            report.transitioned += 1;
        }
        RuntimeState::Absent => {
            record_mismatch(store, report)?;
            quarantine(store, record.job_id(), record.revision(), now_ms)?;
            report.transitioned += 1;
        }
        RuntimeState::Unknown => {
            unreachable!("unknown observations are rejected at the boundary")
        }
    }
    Ok(())
}

fn reconcile_non_running(
    store: &mut BrokerStore,
    adapter: &mut impl RuntimeAdapter,
    record: crate::state::JobRecord,
    observed: RuntimeState,
    now_ms: u64,
    ttl: UnackedTtl,
    report: &mut MutableReport,
) -> Result<(), ReconcileError> {
    if record.state() == JobState::Released {
        return if observed == RuntimeState::Absent {
            Ok(())
        } else {
            record_mismatch(store, report)?;
            quarantine(store, record.job_id(), record.revision(), now_ms)?;
            report.transitioned += 1;
            // Restore the reservation durably before a stop can fail or crash.
            if observed == RuntimeState::Active
                && stop_worker(store, adapter, record.job_id())? == Stop::Verified
            {
                report.terminated += 1;
            }
            Ok(())
        };
    }
    if record.state() == JobState::Terminal
        && record.output_phase() == OutputPhase::Acked
        && matches!(
            observed,
            RuntimeState::Retained | RuntimeState::Absent | RuntimeState::Terminal
        )
    {
        return resume_cleanup(store, adapter, record, now_ms, report);
    }
    if record.state() == JobState::Terminal && observed == RuntimeState::Retained {
        return Ok(());
    }
    let consistent = matches!(
        (record.state(), observed),
        (
            JobState::Allocated | JobState::InputSealed,
            RuntimeState::Absent
        ) | (
            JobState::Terminal,
            RuntimeState::Absent | RuntimeState::Terminal
        )
    );
    if consistent {
        expire_unacked_if_due(store, record, observed, now_ms, ttl)?;
        return Ok(());
    }
    record_mismatch(store, report)?;
    if observed == RuntimeState::Active
        && stop_worker(store, adapter, record.job_id())? == Stop::Verified
    {
        report.terminated += 1;
    }
    if record.state() != JobState::Quarantined {
        quarantine(store, record.job_id(), record.revision(), now_ms)?;
        report.transitioned += 1;
    }
    Ok(())
}

fn expire_unacked_if_due(
    store: &mut BrokerStore,
    record: crate::state::JobRecord,
    observed: RuntimeState,
    now_ms: u64,
    ttl: UnackedTtl,
) -> Result<(), ReconcileError> {
    let UnackedTtl::ExpireAfter(ttl_ms) = ttl else {
        return Ok(());
    };
    if record.state() != JobState::Terminal || record.output_phase() == OutputPhase::Acked {
        return Ok(());
    }
    if !matches!(observed, RuntimeState::Absent | RuntimeState::Terminal) {
        return Ok(());
    }
    if now_ms.saturating_sub(record.updated_at_ms()) < ttl_ms {
        return Ok(());
    }
    store
        .persist_intervention(DurableBlockReason::AckLost)
        .map_err(ReconcileError::Store)
}

fn resume_cleanup(
    store: &mut BrokerStore,
    adapter: &mut impl RuntimeAdapter,
    record: crate::state::JobRecord,
    now_ms: u64,
    report: &mut MutableReport,
) -> Result<(), ReconcileError> {
    match cleanup(record, adapter) {
        Ok(CleanupOutcome::Absent(proof)) => {
            store
                .release_after_cleanup(proof, now_ms)
                .map_err(|error| {
                    fail_closed(
                        store,
                        DurableBlockReason::ReconciliationUnavailable,
                        AdmissionBlock::ReconciliationUnavailable,
                        ReconcileError::Store(error),
                    )
                })?;
            report.transitioned += 1;
            Ok(())
        }
        Err(AdapterError::Residual) => {
            record_mismatch(store, report)?;
            quarantine(store, record.job_id(), record.revision(), now_ms)?;
            report.transitioned += 1;
            Ok(())
        }
        // Loaded-inactive `Terminal`, `Unavailable`, and every other non-Absent
        // proof keep the job `Terminal`, retain the budget, and close admission.
        _ => Err(fail_closed(
            store,
            DurableBlockReason::ReconciliationUnavailable,
            AdmissionBlock::ReconciliationUnavailable,
            ReconcileError::CleanupUnverified,
        )),
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Stop {
    Verified,
    Residual,
}

fn terminate_verified(
    store: &mut BrokerStore,
    adapter: &mut impl RuntimeAdapter,
    job_id: JobId,
) -> Result<(), ReconcileError> {
    match stop_worker(store, adapter, job_id)? {
        Stop::Verified => Ok(()),
        Stop::Residual => Err(fail_closed(
            store,
            DurableBlockReason::ReconciliationUnavailable,
            AdmissionBlock::ReconciliationUnavailable,
            ReconcileError::TerminationUnverified,
        )),
    }
}

fn stop_worker(
    store: &mut BrokerStore,
    adapter: &mut impl RuntimeAdapter,
    job_id: JobId,
) -> Result<Stop, ReconcileError> {
    match adapter.terminate(job_id) {
        Ok(RuntimeState::Terminal) => Ok(Stop::Verified),
        Err(AdapterError::Residual) => Ok(Stop::Residual),
        _ => Err(fail_closed(
            store,
            DurableBlockReason::ReconciliationUnavailable,
            AdmissionBlock::ReconciliationUnavailable,
            ReconcileError::TerminationUnverified,
        )),
    }
}

fn quarantine_residual(
    store: &mut BrokerStore,
    record: &crate::state::JobRecord,
    now_ms: u64,
    report: &mut MutableReport,
) -> Result<(), ReconcileError> {
    record_mismatch(store, report)?;
    quarantine(store, record.job_id(), record.revision(), now_ms)?;
    report.transitioned += 1;
    Ok(())
}

fn quarantine(
    store: &mut BrokerStore,
    job_id: JobId,
    revision: u64,
    now_ms: u64,
) -> Result<(), ReconcileError> {
    transition(store, job_id, revision, JobState::Quarantined, now_ms)
}

fn transition(
    store: &mut BrokerStore,
    job_id: JobId,
    revision: u64,
    next: JobState,
    now_ms: u64,
) -> Result<(), ReconcileError> {
    if let Err(error) = store.transition_reconciled(job_id, revision, next, now_ms) {
        Err(fail_closed(
            store,
            DurableBlockReason::ReconciliationUnavailable,
            AdmissionBlock::ReconciliationUnavailable,
            ReconcileError::Store(error),
        ))
    } else {
        Ok(())
    }
}

fn fail_closed(
    store: &mut BrokerStore,
    durable_reason: DurableBlockReason,
    admission_reason: AdmissionBlock,
    error: ReconcileError,
) -> ReconcileError {
    match store.block_durably(durable_reason, admission_reason) {
        Ok(()) => error,
        Err(store_error) => ReconcileError::Store(store_error),
    }
}

fn record_mismatch(
    store: &mut BrokerStore,
    report: &mut MutableReport,
) -> Result<(), ReconcileError> {
    store
        .persist_intervention(DurableBlockReason::ReconciliationMismatch)
        .map_err(ReconcileError::Store)?;
    report.mismatch();
    Ok(())
}

#[derive(Default)]
struct MutableReport {
    terminated: u32,
    transitioned: u32,
    mismatches: u32,
}

impl MutableReport {
    fn mismatch(&mut self) {
        self.mismatches += 1;
    }

    const fn freeze(self, admission: crate::store::AdmissionStatus) -> ReconcileReport {
        ReconcileReport {
            status: if self.mismatches == 0
                && matches!(admission, crate::store::AdmissionStatus::Open)
            {
                ReconcileStatus::Clean
            } else {
                ReconcileStatus::AdmissionBlocked
            },
            terminated: self.terminated,
            transitioned: self.transitioned,
            mismatches: self.mismatches,
        }
    }
}

#[cfg(test)]
mod tests {
    use std::collections::BTreeMap;
    use std::fs;
    use std::os::unix::fs::PermissionsExt;
    use std::panic::{AssertUnwindSafe, catch_unwind};
    use std::sync::atomic::{AtomicU64, Ordering};

    use super::*;
    use crate::budget::BudgetLimits;
    use crate::state::{JobRecord, OutputPhase, Principal, Reservation};
    use crate::store::{AdmissionBlock, AdmissionStatus, BrokerStore};

    static NEXT_FIXTURE: AtomicU64 = AtomicU64::new(1);

    #[test]
    fn allocated_job_survives_restart_with_absent_runtime() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let allocated = store
            .allocate([40; 16], principal(), [41; 16], reservation(), 2)
            .expect("allocate");
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut adapter, 3).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(restored.admission_status(), AdmissionStatus::Open);
        assert_eq!(restored.record(allocated.job_id()), Ok(allocated));
    }

    #[test]
    fn input_sealed_job_survives_restart_with_absent_runtime() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let allocated = store
            .allocate([42; 16], principal(), [43; 16], reservation(), 2)
            .expect("allocate");
        let sealed = store
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                3,
            )
            .expect("seal");
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut adapter, 4).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(restored.admission_status(), AdmissionStatus::Open);
        assert_eq!(restored.record(sealed.job_id()), Ok(sealed));
    }

    #[test]
    fn starting_job_is_quarantined_after_restart_with_absent_runtime() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let allocated = store
            .allocate([44; 16], principal(), [45; 16], reservation(), 2)
            .expect("allocate");
        let sealed = store
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                3,
            )
            .expect("seal");
        let starting = store
            .transition(
                sealed.job_id(),
                2,
                principal(),
                sealed.boot_id(),
                JobState::Starting,
                4,
            )
            .expect("starting");
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut adapter, 5).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 1);
        assert_eq!(
            restored.record(starting.job_id()).expect("record").state(),
            JobState::Quarantined
        );
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            restored.allocate([46; 16], principal(), [47; 16], reservation(), 6),
            Err(StoreError::AdmissionClosed)
        );
    }

    #[test]
    fn running_job_is_quarantined_after_restart_with_absent_runtime() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let allocated = store
            .allocate([48; 16], principal(), [49; 16], reservation(), 2)
            .expect("allocate");
        let sealed = store
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                3,
            )
            .expect("seal");
        let starting = store
            .transition(
                sealed.job_id(),
                2,
                principal(),
                sealed.boot_id(),
                JobState::Starting,
                4,
            )
            .expect("starting");
        let running = store
            .transition(
                starting.job_id(),
                3,
                principal(),
                starting.boot_id(),
                JobState::Running,
                5,
            )
            .expect("running");
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut adapter, 6).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 1);
        assert_eq!(
            restored.record(running.job_id()).expect("record").state(),
            JobState::Quarantined
        );
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            restored.allocate([50; 16], principal(), [51; 16], reservation(), 7),
            Err(StoreError::AdmissionClosed)
        );
    }

    #[test]
    fn terminating_job_is_quarantined_after_restart_with_absent_runtime() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let running = running_job(&mut store, [52; 16]);
        let terminating = store
            .transition(
                running.job_id(),
                running.revision(),
                principal(),
                running.boot_id(),
                JobState::Terminating,
                5,
            )
            .expect("terminating");
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut adapter, 6).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 1);
        assert_eq!(
            restored
                .record(terminating.job_id())
                .expect("record")
                .state(),
            JobState::Quarantined
        );
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            restored.allocate([53; 16], principal(), [54; 16], reservation(), 7),
            Err(StoreError::AdmissionClosed)
        );
    }

    #[test]
    fn terminal_job_survives_restart_with_absent_runtime() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let running = running_job(&mut store, [56; 16]);
        let terminal = store
            .transition(
                running.job_id(),
                running.revision(),
                principal(),
                running.boot_id(),
                JobState::Terminal,
                5,
            )
            .expect("terminal");
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut adapter, 6).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(restored.admission_status(), AdmissionStatus::Open);
        assert_eq!(restored.record(terminal.job_id()), Ok(terminal));
    }

    #[test]
    fn quarantined_job_stays_blocked_after_restart_with_absent_runtime() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let allocated = store
            .allocate([60; 16], principal(), [61; 16], reservation(), 2)
            .expect("allocate");
        let sealed = store
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                3,
            )
            .expect("seal");
        let starting = store
            .transition(
                sealed.job_id(),
                2,
                principal(),
                sealed.boot_id(),
                JobState::Starting,
                4,
            )
            .expect("starting");
        drop(store);
        let mut restored = fixture.pending_store();
        let mut adapter = FakeAdapter::empty();
        let first = reconcile(&mut restored, &mut adapter, 5).expect("first reconcile");
        assert_eq!(first.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(
            restored.record(starting.job_id()).expect("record").state(),
            JobState::Quarantined
        );
        drop(restored);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut adapter, 6).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(
            restored.record(starting.job_id()).expect("record").state(),
            JobState::Quarantined
        );
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            restored.allocate([62; 16], principal(), [63; 16], reservation(), 7),
            Err(StoreError::AdmissionClosed)
        );
    }

    #[test]
    fn expected_active_runtime_is_terminated_and_made_terminal() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let running = running_job(&mut active, [1; 16]);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(running.job_id(), RuntimeState::Active);
        let report = reconcile(&mut store, &mut adapter, 5).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(report.terminated(), 1);
        assert_eq!(report.transitioned(), 1);
        assert_eq!(
            store.record(running.job_id()).expect("record").state(),
            JobState::Terminal
        );
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
    }

    #[test]
    fn unexpected_runtime_is_terminated_quarantined_and_blocks_admission() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let allocated = active
            .allocate([2; 16], principal(), [9; 16], reservation(), 1)
            .expect("allocate");
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(allocated.job_id(), RuntimeState::Active);
        let report = reconcile(&mut store, &mut adapter, 2).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 1);
        assert_eq!(
            store.record(allocated.job_id()).expect("record").state(),
            JobState::Quarantined
        );
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
    }

    #[test]
    fn terminal_retained_without_ack_is_consistent_and_untouched() {
        for phase in [OutputPhase::None, OutputPhase::Claimed] {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let terminal = terminal_job(&mut active, [11; 16], phase);
            let usage = active.usage();
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Retained);
            let report = reconcile(&mut store, &mut adapter, 9).expect("reconcile");
            assert_eq!(report.status(), ReconcileStatus::Clean);
            assert_eq!(report.mismatches(), 0);
            assert_eq!(report.terminated(), 0);
            assert_eq!(report.transitioned(), 0);
            assert_eq!(adapter.terminate_calls, Vec::new());
            assert_eq!(adapter.cleanup_calls, Vec::new());
            assert_eq!(store.record(terminal.job_id()), Ok(terminal));
            assert_eq!(store.usage(), usage);
            assert_eq!(store.admission_status(), AdmissionStatus::Open);
        }
    }

    #[test]
    fn terminal_retained_with_ack_resumes_cleanup_and_releases_the_budget() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [12; 16], OutputPhase::Acked);
        assert_eq!(active.usage().jobs(), 1);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Retained)
            .cleaning(terminal.job_id(), Ok(RuntimeState::Absent));
        let report = reconcile(&mut store, &mut adapter, 30).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(report.transitioned(), 1);
        assert_eq!(adapter.cleanup_calls, vec![terminal.job_id()]);
        assert_eq!(adapter.terminate_calls, Vec::new());
        assert_eq!(
            store.record(terminal.job_id()).expect("record").state(),
            JobState::Released
        );
        assert_eq!(store.usage().jobs(), 0);
        assert_eq!(store.usage().mounts(), 0);
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
    }

    #[test]
    fn terminal_retained_with_ack_and_loaded_inactive_cleanup_keeps_terminal() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [38; 16], OutputPhase::Acked);
        let usage = active.usage();
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Retained)
            .cleaning(terminal.job_id(), Ok(RuntimeState::Terminal));
        assert_eq!(
            reconcile(&mut store, &mut adapter, 30),
            Err(ReconcileError::CleanupUnverified)
        );
        assert_eq!(store.record(terminal.job_id()), Ok(terminal));
        assert_eq!(store.usage(), usage);
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
    }

    #[test]
    fn terminal_retained_with_ack_and_a_residual_mount_is_quarantined() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [13; 16], OutputPhase::Acked);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Retained)
            .cleaning(terminal.job_id(), Err(AdapterError::Residual));
        let report = reconcile(&mut store, &mut adapter, 30).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 1);
        assert_eq!(report.transitioned(), 1);
        assert_eq!(
            store.record(terminal.job_id()).expect("record").state(),
            JobState::Quarantined
        );
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
    }

    #[test]
    fn terminal_retained_with_ack_and_unverifiable_cleanup_fails_closed() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [14; 16], OutputPhase::Acked);
        let usage = active.usage();
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Retained)
            .cleaning(terminal.job_id(), Err(AdapterError::Unavailable));
        assert_eq!(
            reconcile(&mut store, &mut adapter, 9),
            Err(ReconcileError::CleanupUnverified)
        );
        assert_eq!(store.record(terminal.job_id()), Ok(terminal));
        assert_eq!(store.usage(), usage);
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
    }

    #[test]
    fn release_commit_failure_during_recovery_keeps_admission_closed_after_reopen() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [40; 16], OutputPhase::Acked);
        let usage = active.usage();
        drop(active);
        let mut store = fixture.pending_store();
        store.fail_next_persist_after_rename();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Absent)
            .cleaning(terminal.job_id(), Ok(RuntimeState::Absent));
        assert_eq!(
            reconcile(&mut store, &mut adapter, 30),
            Err(ReconcileError::Store(StoreError::Journal(
                crate::journal::JournalError::DirectorySyncFailed
            )))
        );
        assert_eq!(store.record(terminal.job_id()), Ok(terminal));
        assert_eq!(store.usage(), usage);
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::JournalFailure)
        );
        assert_eq!(
            store.durable_block(),
            Some(DurableBlockReason::ReconciliationUnavailable)
        );
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.record(terminal.job_id()).expect("record").state(),
            JobState::Released
        );
        let mut absent = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut absent, 40).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
        assert_eq!(
            restored.allocate([41; 16], principal(), [8; 16], reservation(), 41),
            Err(StoreError::AdmissionClosed)
        );
    }

    #[test]
    fn terminal_with_ack_and_absent_runtime_releases_on_reopen() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [15; 16], OutputPhase::Acked);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Absent)
            .cleaning(terminal.job_id(), Ok(RuntimeState::Absent));
        let report = reconcile(&mut store, &mut adapter, 30).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(adapter.cleanup_calls, vec![terminal.job_id()]);
        assert_eq!(
            store.record(terminal.job_id()).expect("record").state(),
            JobState::Released
        );
        assert_eq!(store.usage().jobs(), 0);
    }

    #[test]
    fn terminal_with_ack_and_loaded_inactive_runtime_resumes_cleanup_without_releasing_on_terminal_proof()
     {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [39; 16], OutputPhase::Acked);
        let usage = active.usage();
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Terminal)
            .cleaning(terminal.job_id(), Ok(RuntimeState::Terminal));
        assert_eq!(
            reconcile(&mut store, &mut adapter, 30),
            Err(ReconcileError::CleanupUnverified)
        );
        assert_eq!(store.record(terminal.job_id()), Ok(terminal));
        assert_eq!(store.usage(), usage);
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
    }

    #[test]
    fn terminal_without_ack_stays_terminal_when_units_are_inactive() {
        for observed in [RuntimeState::Absent, RuntimeState::Terminal] {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let terminal = terminal_job(&mut active, [35; 16], OutputPhase::None);
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(terminal.job_id(), observed);
            let report = reconcile(&mut store, &mut adapter, 9).expect("reconcile");
            assert_eq!(report.status(), ReconcileStatus::Clean);
            assert_eq!(adapter.cleanup_calls, Vec::new());
            assert_eq!(store.record(terminal.job_id()), Ok(terminal));
            assert_eq!(store.usage().jobs(), 1);
        }
    }

    #[test]
    fn unacked_ttl_latches_ack_lost_when_terminate_is_proven() {
        for (phase, job) in [
            (OutputPhase::None, [0x41; 16]),
            (OutputPhase::Claimed, [0x42; 16]),
        ] {
            for observed in [RuntimeState::Absent, RuntimeState::Terminal] {
                let fixture = Fixture::new();
                let mut active = fixture.ready_store();
                let terminal = terminal_job(&mut active, job, phase);
                let usage = active.usage();
                drop(active);
                let mut store = fixture.pending_store();
                let mut adapter = FakeAdapter::with(terminal.job_id(), observed);
                let report =
                    reconcile_with_ttl(&mut store, &mut adapter, 100, UnackedTtl::ExpireAfter(1))
                        .expect("ttl");
                assert_eq!(
                    report.status(),
                    ReconcileStatus::AdmissionBlocked,
                    "{phase:?} {observed:?}"
                );
                assert_eq!(adapter.cleanup_calls, Vec::new(), "{phase:?} {observed:?}");
                assert_eq!(
                    store.record(terminal.job_id()),
                    Ok(terminal),
                    "{phase:?} {observed:?}"
                );
                assert_eq!(store.usage(), usage, "{phase:?} {observed:?}");
                assert_eq!(
                    store.admission_status(),
                    AdmissionStatus::Blocked(AdmissionBlock::AckLost),
                    "{phase:?} {observed:?}"
                );
                assert_eq!(
                    store.durable_block(),
                    Some(DurableBlockReason::AckLost),
                    "{phase:?} {observed:?}"
                );
            }
        }
    }

    #[test]
    fn unacked_ttl_does_not_evict_a_retained_mount() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [0x43; 16], OutputPhase::None);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Retained);
        let report = reconcile_with_ttl(&mut store, &mut adapter, 100, UnackedTtl::ExpireAfter(1))
            .expect("ttl");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(adapter.cleanup_calls, Vec::new());
        assert_eq!(store.record(terminal.job_id()), Ok(terminal));
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
        assert_eq!(store.durable_block(), None);
    }

    #[test]
    fn unacked_ttl_does_not_latch_before_the_deadline() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [0x44; 16], OutputPhase::None);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Absent);
        let report = reconcile_with_ttl(&mut store, &mut adapter, 9, UnackedTtl::ExpireAfter(100))
            .expect("ttl");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(store.record(terminal.job_id()), Ok(terminal));
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
    }

    #[test]
    fn unacked_ttl_does_not_release_or_latch_an_acked_job() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [0x45; 16], OutputPhase::Acked);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(terminal.job_id(), RuntimeState::Absent)
            .cleaning(terminal.job_id(), Ok(RuntimeState::Absent));
        let report = reconcile_with_ttl(&mut store, &mut adapter, 100, UnackedTtl::ExpireAfter(1))
            .expect("acked");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(
            store.record(terminal.job_id()).expect("record").state(),
            JobState::Released
        );
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
        assert_eq!(store.durable_block(), None);
    }

    #[test]
    fn released_with_absent_runtime_is_consistent_and_keeps_admission_open() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [36; 16], OutputPhase::Acked);
        let released = active
            .release_after_cleanup(cleanup_proof(terminal), 30)
            .expect("release");
        assert_eq!(active.usage().jobs(), 0);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(released.job_id(), RuntimeState::Absent);
        let report = reconcile(&mut store, &mut adapter, 40).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::Clean);
        assert_eq!(adapter.cleanup_calls, Vec::new());
        assert_eq!(adapter.terminate_calls, Vec::new());
        assert_eq!(store.record(released.job_id()), Ok(released));
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
    }

    #[test]
    fn released_with_reappearing_units_is_quarantined() {
        for observed in [
            RuntimeState::Active,
            RuntimeState::Retained,
            RuntimeState::Terminal,
        ] {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let terminal = terminal_job(&mut active, [37; 16], OutputPhase::Acked);
            let released = active
                .release_after_cleanup(cleanup_proof(terminal), 30)
                .expect("release");
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(released.job_id(), observed);
            let report = reconcile(&mut store, &mut adapter, 40).expect("reconcile");
            assert_eq!(
                report.status(),
                ReconcileStatus::AdmissionBlocked,
                "{observed:?}"
            );
            assert_eq!(report.transitioned(), 1);
            assert_eq!(
                store.record(released.job_id()).expect("record").state(),
                JobState::Quarantined
            );
            assert_eq!(store.usage().jobs(), 1);
            assert_eq!(store.usage().mounts(), 1);
            assert_eq!(store.usage().quarantine_bytes(), 100);
        }
    }

    #[test]
    fn released_with_active_runtime_stops_worker_and_retains_quarantine_for_every_outcome() {
        for stopped in [
            Ok(RuntimeState::Terminal),
            Err(AdapterError::Residual),
            Err(AdapterError::Unavailable),
            Ok(RuntimeState::Unknown),
        ] {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let terminal = terminal_job(&mut active, [45; 16], OutputPhase::Acked);
            let released = active
                .release_after_cleanup(cleanup_proof(terminal), 30)
                .expect("release");
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(released.job_id(), RuntimeState::Active);
            match stopped {
                Ok(state) => {
                    adapter.termination.insert(released.job_id(), state);
                }
                Err(AdapterError::Residual) => {
                    adapter.residual.insert(released.job_id());
                }
                Err(AdapterError::Unavailable) => adapter.termination.clear(),
            }
            let outcome = reconcile(&mut store, &mut adapter, 40);
            assert_eq!(adapter.terminate_calls, vec![released.job_id()]);
            assert_eq!(adapter.cleanup_calls, Vec::new());
            match stopped {
                Ok(RuntimeState::Terminal) | Err(AdapterError::Residual) => {
                    let report = outcome.expect("quarantine report");
                    assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
                    assert_eq!(report.transitioned(), 1);
                    assert_eq!(
                        report.terminated(),
                        u32::from(stopped == Ok(RuntimeState::Terminal))
                    );
                }
                _ => assert_eq!(outcome, Err(ReconcileError::TerminationUnverified)),
            }
            let quarantined = store.record(released.job_id()).expect("record");
            assert_eq!(quarantined.state(), JobState::Quarantined);
            assert_eq!(store.usage().jobs(), 1);
            assert_eq!(store.usage().mounts(), 1);
            assert_eq!(store.usage().bytes(), 0);
            assert_eq!(store.usage().inodes(), 0);
            assert_eq!(store.usage().quarantine_bytes(), 100);
            assert_eq!(store.usage().quarantine_inodes(), 4);
            assert_eq!(
                store.durable_block(),
                Some(DurableBlockReason::ReconciliationMismatch)
            );
            let usage = store.usage();
            drop(store);
            let mut restored = fixture.pending_store();
            assert_eq!(restored.record(released.job_id()), Ok(quarantined));
            assert_eq!(restored.usage(), usage);
            let mut absent = FakeAdapter::empty();
            let report = reconcile(&mut restored, &mut absent, 50).expect("reconcile");
            assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
            assert_eq!(
                restored.admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
            );
            assert_eq!(
                restored.allocate([46; 16], principal(), [8; 16], reservation(), 51),
                Err(StoreError::AdmissionClosed)
            );
        }
    }

    #[test]
    fn released_with_active_runtime_is_durably_quarantined_before_stop_can_crash() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [47; 16], OutputPhase::Acked);
        let released = active
            .release_after_cleanup(cleanup_proof(terminal), 30)
            .expect("release");
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = CrashOnTerminateAdapter {
            orphan: released.job_id(),
        };
        assert!(
            catch_unwind(AssertUnwindSafe(|| {
                let _ = reconcile(&mut store, &mut adapter, 40);
            }))
            .is_err()
        );
        drop(store);
        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.record(released.job_id()).expect("record").state(),
            JobState::Quarantined
        );
        assert_eq!(restored.usage().jobs(), 1);
        assert_eq!(restored.usage().mounts(), 1);
        assert_eq!(restored.usage().quarantine_bytes(), 100);
        assert_eq!(
            restored.durable_block(),
            Some(DurableBlockReason::ReconciliationMismatch)
        );
        let mut absent = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut absent, 50).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
    }

    #[test]
    fn released_with_unknown_runtime_is_quarantined_and_stays_budgeted_after_reopen() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let terminal = terminal_job(&mut active, [42; 16], OutputPhase::Acked);
        let released = active
            .release_after_cleanup(cleanup_proof(terminal), 30)
            .expect("release");
        assert_eq!(active.usage().jobs(), 0);
        drop(active);

        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(released.job_id(), RuntimeState::Unknown);
        let outcome = reconcile(&mut store, &mut adapter, 40);
        let quarantined = store.record(released.job_id()).expect("record");
        assert_eq!(quarantined.state(), JobState::Quarantined);
        let report = outcome.expect("quarantine report");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.transitioned(), 1);
        assert_eq!(adapter.terminate_calls, Vec::new());
        assert_eq!(adapter.cleanup_calls, Vec::new());
        assert_eq!(store.usage().jobs(), 1);
        assert_eq!(store.usage().mounts(), 1);
        assert_eq!(store.usage().bytes(), 0);
        assert_eq!(store.usage().inodes(), 0);
        assert_eq!(store.usage().quarantine_bytes(), 100);
        assert_eq!(store.usage().quarantine_inodes(), 4);
        let usage = store.usage();
        assert_eq!(
            store.durable_block(),
            Some(DurableBlockReason::ReconciliationMismatch)
        );
        drop(store);

        let mut restored = fixture.pending_store();
        assert_eq!(restored.record(released.job_id()), Ok(quarantined));
        assert_eq!(restored.usage(), usage);
        let mut absent = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut absent, 50).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            restored.allocate([43; 16], principal(), [8; 16], reservation(), 51),
            Err(StoreError::AdmissionClosed)
        );
    }

    #[test]
    fn unknown_runtime_of_an_unreleased_job_keeps_the_existing_fail_closed_error() {
        for state in [
            JobState::Allocated,
            JobState::InputSealed,
            JobState::Starting,
            JobState::Running,
            JobState::Terminating,
            JobState::Terminal,
        ] {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let record = job_in(&mut active, [44; 16], state);
            let usage = active.usage();
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(record.job_id(), RuntimeState::Unknown);
            assert_eq!(
                reconcile(&mut store, &mut adapter, 40),
                Err(ReconcileError::UnknownObservation)
            );
            assert_eq!(store.record(record.job_id()), Ok(record));
            assert_eq!(store.usage(), usage);
            assert_eq!(
                store.admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
            );
            assert_eq!(adapter.terminate_calls, Vec::new());
            assert_eq!(adapter.cleanup_calls, Vec::new());
        }
    }

    #[test]
    fn expected_runtime_with_a_retained_mount_verifies_the_worker_and_becomes_terminal() {
        for state in [JobState::Starting, JobState::Running, JobState::Terminating] {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let job = job_in(&mut active, [16; 16], state);
            let usage = active.usage();
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(job.job_id(), RuntimeState::Retained);
            let report = reconcile(&mut store, &mut adapter, 9).expect("reconcile");
            assert_eq!(report.status(), ReconcileStatus::Clean);
            assert_eq!(report.terminated(), 0);
            assert_eq!(report.transitioned(), 1);
            assert_eq!(adapter.terminate_calls, vec![job.job_id()]);
            assert_eq!(adapter.cleanup_calls, Vec::new());
            let record = store.record(job.job_id()).expect("record");
            assert_eq!(record.state(), JobState::Terminal);
            assert_eq!(record.output_phase(), OutputPhase::None);
            assert_eq!(store.usage(), usage);
            assert_eq!(store.admission_status(), AdmissionStatus::Open);
        }
    }

    #[test]
    fn expected_runtime_with_a_retained_mount_and_an_unverified_worker_stays_put() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let running = running_job(&mut active, [17; 16]);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(running.job_id(), RuntimeState::Retained);
        adapter.termination.clear();
        assert_eq!(
            reconcile(&mut store, &mut adapter, 9),
            Err(ReconcileError::TerminationUnverified)
        );
        assert_eq!(
            store.record(running.job_id()).expect("record").state(),
            JobState::Running
        );
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
    }

    #[test]
    fn a_residual_worker_after_a_bounded_stop_is_quarantined_instead_of_stuck() {
        let cases = [
            (JobState::Starting, RuntimeState::Active),
            (JobState::Running, RuntimeState::Active),
            (JobState::Running, RuntimeState::Retained),
            (JobState::Terminating, RuntimeState::Retained),
            (JobState::Allocated, RuntimeState::Active),
            (JobState::InputSealed, RuntimeState::Active),
            (JobState::Terminal, RuntimeState::Active),
        ];
        for (offset, (state, observed)) in cases.into_iter().enumerate() {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let job = job_in(
                &mut active,
                [60 + u8::try_from(offset).expect("case index"); 16],
                state,
            );
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(job.job_id(), observed);
            adapter.residual.insert(job.job_id());
            let report = reconcile(&mut store, &mut adapter, 9).expect("reconcile");
            assert_eq!(
                report.status(),
                ReconcileStatus::AdmissionBlocked,
                "{state:?} {observed:?}"
            );
            assert_eq!(report.mismatches(), 1);
            assert_eq!(report.terminated(), 0);
            assert_eq!(report.transitioned(), 1);
            assert_eq!(
                store.record(job.job_id()).expect("record").state(),
                JobState::Quarantined,
                "{state:?} {observed:?}"
            );
            assert_eq!(
                store.admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
            );
            assert_eq!(adapter.cleanup_calls, Vec::new());
        }
    }

    #[test]
    fn pre_start_jobs_with_a_retained_mount_are_quarantined_and_keep_the_mount() {
        for state in [JobState::Allocated, JobState::InputSealed] {
            let fixture = Fixture::new();
            let mut active = fixture.ready_store();
            let job = job_in(&mut active, [18; 16], state);
            drop(active);
            let mut store = fixture.pending_store();
            let mut adapter = FakeAdapter::with(job.job_id(), RuntimeState::Retained);
            let report = reconcile(&mut store, &mut adapter, 9).expect("reconcile");
            assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
            assert_eq!(report.mismatches(), 1);
            assert_eq!(adapter.terminate_calls, Vec::new());
            assert_eq!(adapter.cleanup_calls, Vec::new());
            assert_eq!(
                store.record(job.job_id()).expect("record").state(),
                JobState::Quarantined
            );
            assert_eq!(
                store.admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
            );
        }
    }

    #[test]
    fn orphan_retained_mount_is_a_mismatch_and_is_never_stopped() {
        let fixture = Fixture::new();
        let mut store = fixture.pending_store();
        let orphan = JobId::create([19; 16]).expect("job id");
        let mut adapter = FakeAdapter::with(orphan, RuntimeState::Retained)
            .cleaning(orphan, Ok(RuntimeState::Absent));
        let report = reconcile(&mut store, &mut adapter, 1).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 1);
        assert_eq!(adapter.terminate_calls, Vec::new());
        assert_eq!(adapter.cleanup_calls, Vec::new());
    }

    #[test]
    fn orphan_and_unknown_inventory_fail_closed() {
        let fixture = Fixture::new();
        let mut store = fixture.pending_store();
        let orphan = JobId::create([3; 16]).expect("job id");
        let mut adapter = FakeAdapter::with(orphan, RuntimeState::Terminal);
        let report = reconcile(&mut store, &mut adapter, 1).expect("orphan report");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);

        let second = Fixture::new();
        let mut store = second.pending_store();
        let mut adapter = FakeAdapter::with(orphan, RuntimeState::Unknown);
        assert_eq!(
            reconcile(&mut store, &mut adapter, 1),
            Err(ReconcileError::UnknownObservation)
        );
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
    }

    #[test]
    fn orphan_intervention_latch_survives_a_clean_restart_inventory() {
        let fixture = Fixture::new();
        let orphan = JobId::create([31; 16]).expect("job id");
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(orphan, RuntimeState::Active);
        let report = reconcile(&mut store, &mut adapter, 1).expect("orphan report");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.terminated(), 1);
        assert_eq!(report.mismatches(), 1);
        drop(store);

        let mut restored = fixture.pending_store();
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        let mut empty = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut empty, 2).expect("restart reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 0);
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            restored.allocate([32; 16], principal(), [33; 16], reservation(), 3),
            Err(StoreError::AdmissionClosed)
        );
    }

    #[test]
    fn intervention_is_durable_before_a_terminating_adapter_can_crash() {
        let fixture = Fixture::new();
        let orphan = JobId::create([36; 16]).expect("job id");
        let mut store = fixture.pending_store();
        let mut adapter = CrashOnTerminateAdapter { orphan };
        let crashed = catch_unwind(AssertUnwindSafe(|| {
            let _ = reconcile(&mut store, &mut adapter, 1);
        }));
        assert!(crashed.is_err());
        drop(store);

        let mut restored = fixture.pending_store();
        let mut empty = FakeAdapter::empty();
        let report = reconcile(&mut restored, &mut empty, 2).expect("restart reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
    }

    #[test]
    fn latch_failure_prevents_runtime_termination() {
        let fixture = Fixture::new();
        let orphan = JobId::create([37; 16]).expect("job id");
        let mut store = fixture.pending_store();
        store.fail_next_latch_before_create();
        let mut adapter = FailIfTerminatedAdapter { orphan };
        assert_eq!(
            reconcile(&mut store, &mut adapter, 1),
            Err(ReconcileError::Store(StoreError::Journal(
                crate::journal::JournalError::WriteFailed
            )))
        );
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::JournalFailure)
        );
    }

    #[test]
    fn reconciliation_rejects_non_pending_store_before_adapter_effects() {
        let fixture = Fixture::new();
        let mut store = fixture.ready_store();
        let mut adapter = PanicAdapter;
        assert_eq!(
            reconcile(&mut store, &mut adapter, 2),
            Err(ReconcileError::Store(StoreError::ReconciliationNotPending))
        );

        let allocated = store
            .allocate([34; 16], principal(), [35; 16], reservation(), 3)
            .expect("allocate");
        assert_eq!(
            store.transition(
                allocated.job_id(),
                allocated.revision(),
                principal(),
                allocated.boot_id(),
                JobState::Running,
                4,
            ),
            Err(StoreError::State(
                crate::state::StateError::InvalidTransition
            ))
        );
        assert_eq!(
            reconcile(&mut store, &mut adapter, 5),
            Err(ReconcileError::Store(StoreError::ReconciliationNotPending))
        );
    }

    #[test]
    fn unverified_termination_blocks_admission_without_faking_terminal() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let running = running_job(&mut active, [4; 16]);
        drop(active);
        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::with(running.job_id(), RuntimeState::Active);
        adapter.termination.clear();

        assert_eq!(
            reconcile(&mut store, &mut adapter, 5),
            Err(ReconcileError::TerminationUnverified)
        );
        assert_eq!(
            store.record(running.job_id()).expect("record").state(),
            JobState::Running
        );
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
    }

    #[test]
    fn persisted_quarantine_never_reopens_admission_after_restart() {
        let fixture = Fixture::new();
        let mut active = fixture.ready_store();
        let allocated = active
            .allocate([5; 16], principal(), [7; 16], reservation(), 1)
            .expect("allocate");
        active
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::Quarantined,
                2,
            )
            .expect("quarantine");
        drop(active);

        let mut store = fixture.pending_store();
        let mut adapter = FakeAdapter::empty();
        let report = reconcile(&mut store, &mut adapter, 3).expect("reconcile quarantine");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(report.mismatches(), 1);
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            store.allocate([6; 16], principal(), [8; 16], reservation(), 4),
            Err(StoreError::AdmissionClosed)
        );
    }

    fn job_in(store: &mut BrokerStore, job_id: [u8; 16], state: JobState) -> JobRecord {
        let mut record = store
            .allocate(job_id, principal(), [8; 16], reservation(), 1)
            .expect("allocate");
        for (offset, next) in [
            JobState::InputSealed,
            JobState::Starting,
            JobState::Running,
            JobState::Terminating,
            JobState::Terminal,
        ]
        .into_iter()
        .enumerate()
        {
            if record.state() == state {
                break;
            }
            record = store
                .transition(
                    record.job_id(),
                    record.revision(),
                    principal(),
                    record.boot_id(),
                    next,
                    2 + offset as u64,
                )
                .expect("advance");
        }
        assert_eq!(record.state(), state);
        record
    }

    fn cleanup_proof(record: JobRecord) -> crate::cleanup::CleanupAbsenceProof {
        let mut adapter = FakeAdapter::with(record.job_id(), RuntimeState::Absent)
            .cleaning(record.job_id(), Ok(RuntimeState::Absent));
        match cleanup(record, &mut adapter).expect("cleanup") {
            CleanupOutcome::Absent(proof) => {
                assert_eq!(adapter.cleanup_calls, vec![record.job_id()]);
                proof
            }
            CleanupOutcome::Unverified(_) => panic!("cleanup did not prove absence"),
        }
    }

    fn terminal_job(store: &mut BrokerStore, job_id: [u8; 16], phase: OutputPhase) -> JobRecord {
        let mut record = job_in(store, job_id, JobState::Terminal);
        for next in [OutputPhase::Claimed, OutputPhase::Acked] {
            if record.output_phase() == phase {
                break;
            }
            record = store
                .advance_output_phase(
                    record.job_id(),
                    record.revision(),
                    principal(),
                    record.boot_id(),
                    next,
                    20,
                )
                .expect("phase");
        }
        assert_eq!(record.output_phase(), phase);
        record
    }

    fn running_job(store: &mut BrokerStore, job_id: [u8; 16]) -> crate::state::JobRecord {
        let allocated = store
            .allocate(job_id, principal(), [8; 16], reservation(), 1)
            .expect("allocate");
        let sealed = store
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        let starting = store
            .transition(
                sealed.job_id(),
                2,
                principal(),
                sealed.boot_id(),
                JobState::Starting,
                3,
            )
            .expect("starting");
        store
            .transition(
                starting.job_id(),
                3,
                principal(),
                starting.boot_id(),
                JobState::Running,
                4,
            )
            .expect("running")
    }

    const fn principal() -> Principal {
        Principal::create(1000, 1000)
    }

    fn reservation() -> Reservation {
        Reservation::create(100, 4, 1).expect("reservation")
    }

    struct FakeAdapter {
        inventory: Vec<ObservedJob>,
        termination: BTreeMap<JobId, RuntimeState>,
        residual: BTreeSet<JobId>,
        cleanup: BTreeMap<JobId, Result<RuntimeState, AdapterError>>,
        terminate_calls: Vec<JobId>,
        cleanup_calls: Vec<JobId>,
    }

    impl FakeAdapter {
        const fn empty() -> Self {
            Self {
                inventory: Vec::new(),
                termination: BTreeMap::new(),
                residual: BTreeSet::new(),
                cleanup: BTreeMap::new(),
                terminate_calls: Vec::new(),
                cleanup_calls: Vec::new(),
            }
        }

        fn with(job_id: JobId, state: RuntimeState) -> Self {
            let mut termination = BTreeMap::new();
            termination.insert(job_id, RuntimeState::Terminal);
            Self {
                inventory: vec![ObservedJob::create(job_id, state)],
                termination,
                residual: BTreeSet::new(),
                cleanup: BTreeMap::new(),
                terminate_calls: Vec::new(),
                cleanup_calls: Vec::new(),
            }
        }

        fn cleaning(mut self, job_id: JobId, result: Result<RuntimeState, AdapterError>) -> Self {
            self.cleanup.insert(job_id, result);
            self
        }
    }

    impl RuntimeAdapter for FakeAdapter {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Ok(self.inventory.clone())
        }

        fn terminate(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
            self.terminate_calls.push(job_id);
            if self.residual.contains(&job_id) {
                return Err(AdapterError::Residual);
            }
            self.termination
                .get(&job_id)
                .copied()
                .ok_or(AdapterError::Unavailable)
        }

        fn cleanup(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
            self.cleanup_calls.push(job_id);
            self.cleanup
                .get(&job_id)
                .copied()
                .unwrap_or(Err(AdapterError::Unavailable))
        }
    }

    struct PanicAdapter;

    impl RuntimeAdapter for PanicAdapter {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            panic!("adapter enumeration must not run outside RecoveryPending")
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            panic!("adapter termination must not run outside RecoveryPending")
        }
    }

    struct CrashOnTerminateAdapter {
        orphan: JobId,
    }

    impl RuntimeAdapter for CrashOnTerminateAdapter {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Ok(vec![ObservedJob::create(self.orphan, RuntimeState::Active)])
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            panic!("simulated crash after the runtime termination effect")
        }
    }

    struct FailIfTerminatedAdapter {
        orphan: JobId,
    }

    impl RuntimeAdapter for FailIfTerminatedAdapter {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Ok(vec![ObservedJob::create(self.orphan, RuntimeState::Active)])
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            panic!("termination must not run before intervention is durable")
        }
    }

    struct Fixture {
        root: std::path::PathBuf,
        owner: u32,
    }

    impl Fixture {
        fn new() -> Self {
            let id = NEXT_FIXTURE.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-reconcile-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("create fixture");
            fs::set_permissions(&root, fs::Permissions::from_mode(0o700)).expect("permissions");
            Self {
                root,
                owner: rustix::process::geteuid().as_raw(),
            }
        }

        fn pending_store(&self) -> BrokerStore {
            BrokerStore::open(
                &self.root,
                self.owner,
                BudgetLimits::create(8, 8, 4096, 256, 4096, 256).expect("limits"),
            )
            .expect("store")
        }

        fn ready_store(&self) -> BrokerStore {
            let mut store = self.pending_store();
            let mut adapter = FakeAdapter::empty();
            let report = reconcile(&mut store, &mut adapter, 1).expect("initial reconcile");
            assert_eq!(report.status(), ReconcileStatus::Clean);
            store
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }
}
