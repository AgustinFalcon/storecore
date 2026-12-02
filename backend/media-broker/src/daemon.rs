use std::os::fd::AsFd;
use std::path::Path;
use std::path::PathBuf;

use crate::cleanup::{CleanupOutcome, cleanup};
use crate::reconcile::{AdapterError, RuntimeAdapter, RuntimeState};
use crate::runtime::{ApprovedRuntime, RuntimeError};
use crate::snapshot::{SnapshotError, copy_snapshot};
use crate::state::{BootId, JobId, JobRecord, JobState, OutputPhase, Principal, StateError};
use crate::store::{AdmissionBlock, AdmissionStatus, BrokerStore, StoreError};
use crate::systemd::{SystemdControl, SystemdError, TransientUnits};
use crate::unit::{UnitKind, UnitState};

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum DaemonError {
    Store(StoreError),
    Systemd(SystemdError),
    Runtime(RuntimeError),
    Snapshot(SnapshotError),
    NotAllocated,
    NotSealed,
    AttestationFailed,
    RollbackFailed,
    NotRunning,
    NotAcked,
    TerminationUnverified,
    TerminationResidual,
    CleanupUnverified,
    CleanupResidual,
}

pub struct BrokerDaemon<Control> {
    store: BrokerStore,
    systemd: Control,
    runtime: ApprovedRuntime,
    mount_root: PathBuf,
    worker: Principal,
}

impl<Control: SystemdControl> BrokerDaemon<Control> {
    #[must_use]
    pub fn new(
        store: BrokerStore,
        systemd: Control,
        runtime: ApprovedRuntime,
        mount_root: PathBuf,
        worker: Principal,
    ) -> Self {
        Self {
            store,
            systemd,
            runtime,
            mount_root,
            worker,
        }
    }

    #[must_use]
    pub const fn store(&self) -> &BrokerStore {
        &self.store
    }

    #[must_use]
    pub fn store_mut(&mut self) -> &mut BrokerStore {
        &mut self.store
    }

    #[must_use]
    pub fn systemd(&self) -> &Control {
        &self.systemd
    }

    /// Internally derived mount/worker specs for a job. Callers cannot supply
    /// unit names, `Where` or `ExecStart`.
    ///
    /// # Errors
    ///
    /// Returns [`SystemdError::Unavailable`] when the mount `Where` cannot be
    /// escaped into a systemd unit name.
    pub fn derived_units(&self, job_id: JobId) -> Result<TransientUnits, SystemdError> {
        TransientUnits::derive(job_id, self.mount_root.clone(), self.worker, &self.runtime)
    }

    /// Starts PID-1 transient mount and worker units for a sealed job.
    ///
    /// Unit names, `Where` and `ExecStart` are derived internally. A non-`Active`
    /// attestation fails closed and does not invent `Running`.
    ///
    /// # Errors
    ///
    /// Returns a closed [`DaemonError`] without claiming a live runtime when
    /// the durable transition or D-Bus attestation cannot be proven.
    pub fn start(
        &mut self,
        job_id: JobId,
        expected_revision: u64,
        principal: Principal,
        boot_id: BootId,
        now_ms: u64,
    ) -> Result<JobRecord, DaemonError> {
        let current = self.store.record(job_id).map_err(DaemonError::Store)?;
        if current.principal() != principal || current.boot_id() != boot_id {
            return Err(DaemonError::Store(StoreError::AuthorityDenied));
        }
        if current.state() != JobState::InputSealed {
            return Err(DaemonError::NotSealed);
        }
        self.runtime.confirm().map_err(DaemonError::Runtime)?;
        let spec =
            TransientUnits::derive(job_id, self.mount_root.clone(), self.worker, &self.runtime)
                .map_err(DaemonError::Systemd)?;
        let starting = self
            .store
            .transition(
                job_id,
                expected_revision,
                principal,
                boot_id,
                JobState::Starting,
                now_ms,
            )
            .map_err(DaemonError::Store)?;
        if let Err(error) = self.start_kind(UnitKind::Mount, &spec) {
            return Err(self.abort_start(error, &spec, &starting, now_ms));
        }
        if let Err(error) = self.start_kind(UnitKind::Worker, &spec) {
            return Err(self.abort_start(error, &spec, &starting, now_ms));
        }
        match self.store.transition(
            job_id,
            starting.revision(),
            principal,
            boot_id,
            JobState::Running,
            now_ms,
        ) {
            Ok(record) => Ok(record),
            Err(error) => {
                Err(self.abort_start(DaemonError::Store(error), &spec, &starting, now_ms))
            }
        }
    }

    /// Starts the derived mount (if needed), copies the sealed input into
    /// `snapshot.bin` on that mount, and records `InputSealed`.
    ///
    /// # Errors
    ///
    /// Returns a closed [`DaemonError`] without claiming `InputSealed` when
    /// authority, the mount, or the snapshot copy cannot be proven. A snapshot
    /// failure quarantines the job and latches admission after best-effort
    /// mount stop.
    #[allow(clippy::too_many_arguments)]
    pub fn seal_input(
        &mut self,
        job_id: JobId,
        expected_revision: u64,
        principal: Principal,
        boot_id: BootId,
        now_ms: u64,
        source: impl AsFd,
        expected_size: u64,
        expected_digest: [u8; 32],
    ) -> Result<JobRecord, DaemonError> {
        let current = self.store.record(job_id).map_err(DaemonError::Store)?;
        if current.principal() != principal || current.boot_id() != boot_id {
            return Err(DaemonError::Store(StoreError::AuthorityDenied));
        }
        if current.state() != JobState::Allocated {
            return Err(DaemonError::NotAllocated);
        }
        if current.revision() != expected_revision {
            return Err(DaemonError::Store(StoreError::State(
                StateError::StaleRevision,
            )));
        }
        if self.store.admission_status() != AdmissionStatus::Open {
            return Err(DaemonError::Store(StoreError::AdmissionClosed));
        }
        let spec = self.derived_units(job_id).map_err(DaemonError::Systemd)?;
        self.start_kind(UnitKind::Mount, &spec)?;
        let destination = spec.mount().where_path().join("snapshot.bin");
        if let Err(error) = copy_snapshot(
            source.as_fd(),
            Path::new(&destination),
            expected_size,
            expected_digest,
        ) {
            let _ = self.systemd.stop(UnitKind::Mount, &spec);
            let _ = self
                .store
                .quarantine_and_latch(job_id, expected_revision, now_ms);
            return Err(DaemonError::Snapshot(error));
        }
        self.store
            .transition(
                job_id,
                expected_revision,
                principal,
                boot_id,
                JobState::InputSealed,
                now_ms,
            )
            .map_err(DaemonError::Store)
    }
}

impl<Control: SystemdControl> BrokerDaemon<Control> {
    /// Stops only the worker of a started job and records `Terminal`. The
    /// mount and the budget stay held until the output is durably acknowledged.
    ///
    /// # Errors
    ///
    /// Returns a closed [`DaemonError`]; the job never reaches `Terminal`
    /// without a verified worker absence.
    pub fn terminate(
        &mut self,
        job_id: JobId,
        expected_revision: u64,
        principal: Principal,
        boot_id: BootId,
        now_ms: u64,
        adapter: &mut impl RuntimeAdapter,
    ) -> Result<JobRecord, DaemonError> {
        let current = self.store.record(job_id).map_err(DaemonError::Store)?;
        if current.principal() != principal || current.boot_id() != boot_id {
            return Err(DaemonError::Store(StoreError::AuthorityDenied));
        }
        if !current.state().expects_runtime() {
            return Err(DaemonError::NotRunning);
        }
        if self.store.admission_status() != AdmissionStatus::Open {
            return Err(DaemonError::Store(StoreError::AdmissionClosed));
        }
        let terminating = if current.state() == JobState::Terminating {
            if current.revision() != expected_revision {
                return Err(DaemonError::Store(StoreError::State(
                    StateError::StaleRevision,
                )));
            }
            current
        } else {
            self.store
                .transition(
                    job_id,
                    expected_revision,
                    principal,
                    boot_id,
                    JobState::Terminating,
                    now_ms,
                )
                .map_err(DaemonError::Store)?
        };
        match adapter.terminate(job_id) {
            Ok(RuntimeState::Terminal) => self
                .store
                .transition(
                    job_id,
                    terminating.revision(),
                    principal,
                    boot_id,
                    JobState::Terminal,
                    now_ms,
                )
                .map_err(DaemonError::Store),
            Err(AdapterError::Residual) => {
                self.store
                    .quarantine_and_latch(job_id, terminating.revision(), now_ms)
                    .map_err(DaemonError::Store)?;
                Err(DaemonError::TerminationResidual)
            }
            _ => Err(DaemonError::TerminationUnverified),
        }
    }

    /// Removes the derived mount of a `Terminal` job whose output is durably
    /// acknowledged. Persists [`JobState::Released`] and frees the budget only
    /// when cleanup returns [`RuntimeState::Absent`]. Any unverifiable cleanup
    /// leaves the job `Terminal`, retains its budget and closes admission.
    ///
    /// # Errors
    ///
    /// Returns [`DaemonError::NotAcked`] without adapter effects unless the job
    /// is `Terminal` with durable `OutputPhase::Acked`. Cleanup failures latch
    /// admission; a residual mount also quarantines the record.
    pub fn cleanup_after_ack(
        &mut self,
        job_id: JobId,
        principal: Principal,
        now_ms: u64,
        adapter: &mut impl RuntimeAdapter,
    ) -> Result<RuntimeState, DaemonError> {
        let current = self.store.record(job_id).map_err(DaemonError::Store)?;
        if current.principal() != principal {
            return Err(DaemonError::Store(StoreError::AuthorityDenied));
        }
        if current.state() != JobState::Terminal || current.output_phase() != OutputPhase::Acked {
            return Err(DaemonError::NotAcked);
        }
        match cleanup(current, adapter) {
            Ok(CleanupOutcome::Absent(proof)) => {
                if let Err(error) = self.store.release_after_cleanup(proof, now_ms) {
                    self.store
                        .block_durably(
                            crate::journal::DurableBlockReason::ReconciliationUnavailable,
                            AdmissionBlock::ReconciliationUnavailable,
                        )
                        .map_err(DaemonError::Store)?;
                    return Err(DaemonError::Store(error));
                }
                Ok(RuntimeState::Absent)
            }
            Err(AdapterError::Residual) => {
                self.store
                    .quarantine_and_latch(job_id, current.revision(), now_ms)
                    .map_err(DaemonError::Store)?;
                Err(DaemonError::CleanupResidual)
            }
            _ => {
                self.store
                    .block_durably(
                        crate::journal::DurableBlockReason::ReconciliationUnavailable,
                        AdmissionBlock::ReconciliationUnavailable,
                    )
                    .map_err(DaemonError::Store)?;
                Err(DaemonError::CleanupUnverified)
            }
        }
    }

    fn start_kind(&mut self, kind: UnitKind, spec: &TransientUnits) -> Result<(), DaemonError> {
        // Only the mount may short-circuit: seal_input already activated it.
        // The worker always goes through start_transient + attest.
        if kind == UnitKind::Mount
            && let Ok(state) = self.systemd.attest(kind, spec)
            && state.is_active()
        {
            return Ok(());
        }
        match self.systemd.start_transient(kind, spec) {
            Ok(UnitState::Active) => {}
            Ok(UnitState::Unknown) => return Err(DaemonError::Systemd(SystemdError::UnknownState)),
            Ok(_) => return Err(DaemonError::AttestationFailed),
            Err(error) => return Err(DaemonError::Systemd(error)),
        }
        match self.systemd.attest(kind, spec) {
            Ok(state) if state.is_active() => Ok(()),
            Ok(UnitState::Unknown) => Err(DaemonError::Systemd(SystemdError::UnknownState)),
            Ok(_) => Err(DaemonError::AttestationFailed),
            Err(error) => Err(DaemonError::Systemd(error)),
        }
    }

    fn abort_start(
        &mut self,
        error: DaemonError,
        spec: &TransientUnits,
        starting: &JobRecord,
        now_ms: u64,
    ) -> DaemonError {
        self.rollback_units(spec, starting, now_ms)
            .err()
            .unwrap_or(error)
    }

    fn rollback_units(
        &mut self,
        spec: &TransientUnits,
        starting: &JobRecord,
        now_ms: u64,
    ) -> Result<(), DaemonError> {
        let worker_cleared = unit_cleared(self.systemd.stop(UnitKind::Worker, spec));
        let mount_cleared = unit_cleared(self.systemd.stop(UnitKind::Mount, spec));
        if worker_cleared && mount_cleared {
            if self.store.admission_status() != AdmissionStatus::Open {
                return Ok(());
            }
            self.store
                .transition(
                    starting.job_id(),
                    starting.revision(),
                    starting.principal(),
                    starting.boot_id(),
                    JobState::Terminal,
                    now_ms,
                )
                .map(|_| ())
                .map_err(DaemonError::Store)
        } else {
            self.store
                .quarantine_and_latch(starting.job_id(), starting.revision(), now_ms)
                .map_err(DaemonError::Store)?;
            Err(DaemonError::RollbackFailed)
        }
    }
}

fn unit_cleared(result: Result<UnitState, SystemdError>) -> bool {
    matches!(result, Ok(UnitState::Inactive | UnitState::Failed))
}

#[cfg(test)]
mod tests {
    use super::{BrokerDaemon, DaemonError};
    use crate::budget::BudgetLimits;
    use crate::journal::{DurableBlockReason, JournalError};
    use crate::reconcile::{
        AdapterError, ObservedJob, ReconcileStatus, RuntimeAdapter, RuntimeState, reconcile,
    };
    use crate::runtime::{ApprovedRuntime, RuntimeError};
    use crate::state::{JobId, JobRecord, JobState, OutputPhase, Principal, Reservation};
    use crate::store::{AdmissionBlock, AdmissionStatus, BrokerStore, StoreError};
    use crate::systemd::{FakeSystemd, SystemdError};
    use crate::unit::{UnitKind, UnitState};
    use sha2::{Digest, Sha256};
    use std::fs::{self, OpenOptions};
    use std::io::Write;
    use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
    use std::sync::atomic::{AtomicU64, Ordering};

    static NEXT: AtomicU64 = AtomicU64::new(1);

    #[test]
    fn start_derives_units_and_reaches_running() {
        let mut fixture = Fixture::new();
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([9; 16], principal(), [3; 16], reservation(), 1)
            .expect("allocate");
        let sealed = fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        let running = fixture
            .daemon
            .start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3,
            )
            .expect("start");
        assert_eq!(running.state(), JobState::Running);
    }

    #[test]
    fn start_rejects_unsealed_jobs_without_dbus() {
        let mut fixture = Fixture::new();
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([10; 16], principal(), [4; 16], reservation(), 1)
            .expect("allocate");
        assert_eq!(
            fixture
                .daemon
                .start(allocated.job_id(), 1, principal(), allocated.boot_id(), 2),
            Err(DaemonError::NotSealed)
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(allocated.job_id())
                .expect("record")
                .state(),
            JobState::Allocated
        );
    }

    #[test]
    fn start_rejects_relative_where_before_starting() {
        let mut fixture = Fixture::with_relative_mount();
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([18; 16], principal(), [10; 16], reservation(), 1)
            .expect("allocate");
        let sealed = fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        assert_eq!(
            fixture.daemon.start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3
            ),
            Err(DaemonError::Systemd(SystemdError::Unavailable))
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(sealed.job_id())
                .expect("record")
                .state(),
            JobState::InputSealed
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Open
        );
    }

    #[test]
    fn start_stops_units_when_worker_fails_after_mount() {
        let mut fixture = Fixture::failing(UnitKind::Worker);
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([11; 16], principal(), [5; 16], reservation(), 1)
            .expect("allocate");
        let sealed = fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        assert_eq!(
            fixture.daemon.start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3
            ),
            Err(DaemonError::Systemd(SystemdError::AttestationFailed))
        );
        let names = fixture
            .daemon
            .derived_units(sealed.job_id())
            .expect("names");
        assert_ne!(
            fixture.daemon.systemd().recorded(names.mount().name()),
            Some(UnitState::Active)
        );
        assert_ne!(
            fixture.daemon.systemd().recorded(names.worker().name()),
            Some(UnitState::Active)
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(sealed.job_id())
                .expect("record")
                .state(),
            JobState::Terminal
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Open
        );
    }

    #[test]
    fn start_blocks_admission_when_stop_is_not_attested() {
        let mut fixture = Fixture::failing_stop(UnitKind::Worker);
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([12; 16], principal(), [6; 16], reservation(), 1)
            .expect("allocate");
        let sealed = fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        assert_eq!(
            fixture.daemon.start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3
            ),
            Err(DaemonError::RollbackFailed)
        );
        let names = fixture
            .daemon
            .derived_units(sealed.job_id())
            .expect("names");
        assert_eq!(
            fixture.daemon.systemd().recorded(names.mount().name()),
            Some(UnitState::Active)
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(sealed.job_id())
                .expect("record")
                .state(),
            JobState::Quarantined
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            fixture.daemon.store().durable_block(),
            Some(DurableBlockReason::ReconciliationMismatch)
        );
    }

    #[test]
    fn start_quarantines_when_stop_stays_in_transition() {
        for (suffix, state) in [
            (15_u8, UnitState::Activating),
            (16, UnitState::Deactivating),
        ] {
            let mut fixture = Fixture::stop_as(UnitKind::Worker, state);
            let allocated = fixture
                .daemon
                .store_mut()
                .allocate([suffix; 16], principal(), [suffix; 16], reservation(), 1)
                .expect("allocate");
            let sealed = fixture
                .daemon
                .store_mut()
                .transition(
                    allocated.job_id(),
                    1,
                    principal(),
                    allocated.boot_id(),
                    JobState::InputSealed,
                    2,
                )
                .expect("seal");
            assert_eq!(
                fixture.daemon.start(
                    sealed.job_id(),
                    sealed.revision(),
                    principal(),
                    sealed.boot_id(),
                    3
                ),
                Err(DaemonError::RollbackFailed)
            );
            assert_eq!(
                fixture
                    .daemon
                    .store()
                    .record(sealed.job_id())
                    .expect("record")
                    .state(),
                JobState::Quarantined
            );
            assert_eq!(
                fixture.daemon.store().admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
            );
            assert_eq!(
                fixture.daemon.store().durable_block(),
                Some(DurableBlockReason::ReconciliationMismatch)
            );
        }
    }

    #[test]
    fn start_quarantines_when_running_persist_and_stop_fail() {
        let mut fixture = Fixture::stop_fails();
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([17; 16], principal(), [9; 16], reservation(), 1)
            .expect("allocate");
        let sealed = fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        fixture
            .daemon
            .store_mut()
            .fail_persist_after_rename_skipping(1);
        assert_eq!(
            fixture.daemon.start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3
            ),
            Err(DaemonError::RollbackFailed)
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(sealed.job_id())
                .expect("record")
                .state(),
            JobState::Quarantined
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(
            fixture.daemon.store().durable_block(),
            Some(DurableBlockReason::ReconciliationMismatch)
        );
    }

    #[test]
    fn start_stops_units_when_running_persist_fails() {
        let mut fixture = Fixture::new();
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([13; 16], principal(), [7; 16], reservation(), 1)
            .expect("allocate");
        let sealed = fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        fixture
            .daemon
            .store_mut()
            .fail_persist_after_rename_skipping(1);
        assert_eq!(
            fixture.daemon.start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3
            ),
            Err(DaemonError::Store(StoreError::Journal(
                JournalError::DirectorySyncFailed
            )))
        );
        let names = fixture
            .daemon
            .derived_units(sealed.job_id())
            .expect("names");
        assert_ne!(
            fixture.daemon.systemd().recorded(names.mount().name()),
            Some(UnitState::Active)
        );
        assert_ne!(
            fixture.daemon.systemd().recorded(names.worker().name()),
            Some(UnitState::Active)
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(sealed.job_id())
                .expect("record")
                .state(),
            JobState::Starting
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::JournalFailure)
        );
    }

    #[test]
    fn start_rejects_replaced_runtime_before_starting() {
        let mut fixture = Fixture::new();
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate([14; 16], principal(), [8; 16], reservation(), 1)
            .expect("allocate");
        let sealed = fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal");
        fs::remove_file(&fixture.java).expect("unlink");
        let mut file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o555)
            .open(&fixture.java)
            .expect("replace");
        file.write_all(b"java-replaced").expect("write");
        file.sync_all().expect("sync");
        assert_eq!(
            fixture.daemon.start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3
            ),
            Err(DaemonError::Runtime(RuntimeError::DigestMismatch))
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(sealed.job_id())
                .expect("record")
                .state(),
            JobState::InputSealed
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Open
        );
    }

    #[test]
    fn terminate_stops_only_the_worker_and_keeps_mount_and_budget() {
        let mut fixture = Fixture::new();
        let running = start_running(&mut fixture, [21; 16]);
        let usage = fixture.daemon.store().usage();
        let spec = fixture
            .daemon
            .derived_units(running.job_id())
            .expect("spec");
        let mut adapter = Scripted::new(Ok(RuntimeState::Terminal), Err(AdapterError::Unavailable));
        let terminal = fixture
            .daemon
            .terminate(
                running.job_id(),
                running.revision(),
                principal(),
                running.boot_id(),
                10,
                &mut adapter,
            )
            .expect("terminate");
        assert_eq!(terminal.state(), JobState::Terminal);
        assert_eq!(terminal.output_phase(), OutputPhase::None);
        assert_eq!(adapter.calls, vec!["terminate"]);
        assert_eq!(fixture.daemon.store().usage(), usage);
        assert_eq!(
            fixture.daemon.systemd().recorded(spec.mount().name()),
            Some(UnitState::Active)
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Open
        );
    }

    #[test]
    fn unverified_worker_stop_never_reaches_terminal_and_can_be_retried() {
        for unverified in [
            Err(AdapterError::Unavailable),
            Ok(RuntimeState::Active),
            Ok(RuntimeState::Retained),
            Ok(RuntimeState::Unknown),
        ] {
            let mut fixture = Fixture::new();
            let running = start_running(&mut fixture, [22; 16]);
            let mut adapter = Scripted::new(unverified, Err(AdapterError::Unavailable));
            assert_eq!(
                fixture.daemon.terminate(
                    running.job_id(),
                    running.revision(),
                    principal(),
                    running.boot_id(),
                    10,
                    &mut adapter,
                ),
                Err(DaemonError::TerminationUnverified)
            );
            let terminating = fixture
                .daemon
                .store()
                .record(running.job_id())
                .expect("record");
            assert_eq!(terminating.state(), JobState::Terminating);
            assert_eq!(
                fixture.daemon.store().admission_status(),
                AdmissionStatus::Open
            );
            let mut retry =
                Scripted::new(Ok(RuntimeState::Terminal), Err(AdapterError::Unavailable));
            let terminal = fixture
                .daemon
                .terminate(
                    running.job_id(),
                    terminating.revision(),
                    principal(),
                    terminating.boot_id(),
                    11,
                    &mut retry,
                )
                .expect("retry");
            assert_eq!(terminal.state(), JobState::Terminal);
        }
    }

    #[test]
    fn residual_worker_after_stop_is_quarantined_and_closes_admission() {
        let mut fixture = Fixture::new();
        let running = start_running(&mut fixture, [23; 16]);
        let mut adapter =
            Scripted::new(Err(AdapterError::Residual), Err(AdapterError::Unavailable));
        assert_eq!(
            fixture.daemon.terminate(
                running.job_id(),
                running.revision(),
                principal(),
                running.boot_id(),
                10,
                &mut adapter,
            ),
            Err(DaemonError::TerminationResidual)
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(running.job_id())
                .expect("record")
                .state(),
            JobState::Quarantined
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
    }

    #[test]
    fn terminate_rejects_non_started_jobs_and_foreign_principals_without_effects() {
        let mut fixture = Fixture::new();
        let sealed = seal(&mut fixture, [24; 16]);
        let mut adapter = Scripted::new(Ok(RuntimeState::Terminal), Err(AdapterError::Unavailable));
        assert_eq!(
            fixture.daemon.terminate(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                10,
                &mut adapter,
            ),
            Err(DaemonError::NotRunning)
        );
        let running = start_running(&mut fixture, [25; 16]);
        assert_eq!(
            fixture.daemon.terminate(
                running.job_id(),
                running.revision(),
                Principal::create(1001, 1001),
                running.boot_id(),
                11,
                &mut adapter,
            ),
            Err(DaemonError::Store(StoreError::AuthorityDenied))
        );
        assert_eq!(adapter.calls, Vec::<&str>::new());
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(running.job_id())
                .expect("record")
                .state(),
            JobState::Running
        );
    }

    #[test]
    fn terminate_makes_no_runtime_effect_while_admission_is_closed() {
        let mut fixture = Fixture::new();
        let first = start_running(&mut fixture, [32; 16]);
        let second = start_running(&mut fixture, [33; 16]);
        let mut residual =
            Scripted::new(Err(AdapterError::Residual), Err(AdapterError::Unavailable));
        assert_eq!(
            fixture.daemon.terminate(
                first.job_id(),
                first.revision(),
                principal(),
                first.boot_id(),
                10,
                &mut residual,
            ),
            Err(DaemonError::TerminationResidual)
        );
        let mut adapter = Scripted::new(Ok(RuntimeState::Terminal), Err(AdapterError::Unavailable));
        assert_eq!(
            fixture.daemon.terminate(
                second.job_id(),
                second.revision(),
                principal(),
                second.boot_id(),
                11,
                &mut adapter,
            ),
            Err(DaemonError::Store(StoreError::AdmissionClosed))
        );
        assert_eq!(adapter.calls, Vec::<&str>::new());
        assert_eq!(fixture.daemon.store().record(second.job_id()), Ok(second));
    }

    #[test]
    fn terminating_retry_makes_no_runtime_effect_while_admission_is_closed() {
        let mut fixture = Fixture::new();
        let first = start_running(&mut fixture, [34; 16]);
        let second = start_running(&mut fixture, [35; 16]);
        let mut unverified = Scripted::new(
            Err(AdapterError::Unavailable),
            Err(AdapterError::Unavailable),
        );
        assert_eq!(
            fixture.daemon.terminate(
                first.job_id(),
                first.revision(),
                principal(),
                first.boot_id(),
                10,
                &mut unverified,
            ),
            Err(DaemonError::TerminationUnverified)
        );
        let terminating = fixture
            .daemon
            .store()
            .record(first.job_id())
            .expect("record");
        assert_eq!(terminating.state(), JobState::Terminating);

        let mut residual =
            Scripted::new(Err(AdapterError::Residual), Err(AdapterError::Unavailable));
        assert_eq!(
            fixture.daemon.terminate(
                second.job_id(),
                second.revision(),
                principal(),
                second.boot_id(),
                11,
                &mut residual,
            ),
            Err(DaemonError::TerminationResidual)
        );
        let mut retry = Scripted::new(Ok(RuntimeState::Terminal), Err(AdapterError::Unavailable));
        assert_eq!(
            fixture.daemon.terminate(
                first.job_id(),
                terminating.revision(),
                principal(),
                terminating.boot_id(),
                12,
                &mut retry,
            ),
            Err(DaemonError::Store(StoreError::AdmissionClosed))
        );
        assert_eq!(retry.calls, Vec::<&'static str>::new());
        assert_eq!(
            fixture.daemon.store().record(first.job_id()),
            Ok(terminating)
        );
    }

    #[test]
    fn cleanup_is_refused_without_a_durable_ack_and_never_calls_the_adapter() {
        for phase in [OutputPhase::None, OutputPhase::Claimed] {
            let mut fixture = Fixture::new();
            let terminal = terminal_with(&mut fixture, [26; 16], phase);
            let mut adapter =
                Scripted::new(Err(AdapterError::Unavailable), Ok(RuntimeState::Absent));
            assert_eq!(
                fixture
                    .daemon
                    .cleanup_after_ack(terminal.job_id(), principal(), 30, &mut adapter),
                Err(DaemonError::NotAcked)
            );
            assert_eq!(adapter.calls, Vec::<&str>::new());
        }
        let mut fixture = Fixture::new();
        let running = start_running(&mut fixture, [27; 16]);
        let mut adapter = Scripted::new(Err(AdapterError::Unavailable), Ok(RuntimeState::Absent));
        assert_eq!(
            fixture
                .daemon
                .cleanup_after_ack(running.job_id(), principal(), 30, &mut adapter),
            Err(DaemonError::NotAcked)
        );
        assert_eq!(adapter.calls, Vec::<&str>::new());
    }

    #[test]
    fn cleanup_after_ack_releases_only_on_absent_proof() {
        let mut fixture = Fixture::new();
        let terminal = terminal_with(&mut fixture, [28; 16], OutputPhase::Acked);
        assert_eq!(fixture.daemon.store().usage().jobs(), 1);
        let mut adapter = Scripted::new(Err(AdapterError::Unavailable), Ok(RuntimeState::Absent));
        assert_eq!(
            fixture
                .daemon
                .cleanup_after_ack(terminal.job_id(), principal(), 30, &mut adapter),
            Ok(RuntimeState::Absent)
        );
        assert_eq!(adapter.calls, vec!["cleanup"]);
        let released = fixture
            .daemon
            .store()
            .record(terminal.job_id())
            .expect("record");
        assert_eq!(released.state(), JobState::Released);
        assert_eq!(released.output_phase(), OutputPhase::Acked);
        assert_eq!(fixture.daemon.store().usage().jobs(), 0);
        assert_eq!(fixture.daemon.store().usage().mounts(), 0);
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Open
        );
        let _ = start_running(&mut fixture, [90; 16]);
        assert_eq!(fixture.daemon.store().usage().jobs(), 1);
    }

    #[test]
    fn release_commit_failure_keeps_admission_closed_after_reopen() {
        let mut fixture = Fixture::new();
        let terminal = terminal_with(&mut fixture, [92; 16], OutputPhase::Acked);
        let usage = fixture.daemon.store().usage();
        fixture.daemon.store().fail_next_persist_after_rename();
        let mut adapter = Scripted::new(Err(AdapterError::Unavailable), Ok(RuntimeState::Absent));
        assert_eq!(
            fixture
                .daemon
                .cleanup_after_ack(terminal.job_id(), principal(), 30, &mut adapter),
            Err(DaemonError::Store(StoreError::Journal(
                JournalError::DirectorySyncFailed
            )))
        );
        assert_eq!(
            fixture.daemon.store().record(terminal.job_id()),
            Ok(terminal)
        );
        assert_eq!(fixture.daemon.store().usage(), usage);
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::JournalFailure)
        );
        assert_eq!(
            fixture.daemon.store().durable_block(),
            Some(DurableBlockReason::ReconciliationUnavailable)
        );

        // Preserve the journal while dropping the daemon and its directory lock.
        let preserved = fixture.root.with_extension("reopen");
        fs::rename(&fixture.root, &preserved).expect("preserve journal");
        drop(fixture);
        let mut restored = BrokerStore::open(
            &preserved.join("journal"),
            rustix::process::geteuid().as_raw(),
            BudgetLimits::create(8, 8, 4096, 256, 4096, 256).expect("limits"),
        )
        .expect("reopen");
        // The rename may have committed even though its directory sync failed.
        assert_eq!(
            restored.record(terminal.job_id()).expect("record").state(),
            JobState::Released
        );
        let mut absent = EmptyAdapter;
        let report = reconcile(&mut restored, &mut absent, 40).expect("reconcile");
        assert_eq!(report.status(), ReconcileStatus::AdmissionBlocked);
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
        assert_eq!(
            restored.allocate([93; 16], principal(), [3; 16], reservation(), 41),
            Err(StoreError::AdmissionClosed)
        );
        drop(restored);
        fs::remove_dir_all(preserved).expect("remove preserved journal");
    }

    #[test]
    fn cleanup_after_ack_with_loaded_inactive_units_keeps_terminal_and_closes_admission() {
        let mut fixture = Fixture::new();
        let terminal = terminal_with(&mut fixture, [91; 16], OutputPhase::Acked);
        let usage = fixture.daemon.store().usage();
        let mut adapter = Scripted::new(Err(AdapterError::Unavailable), Ok(RuntimeState::Terminal));
        assert_eq!(
            fixture
                .daemon
                .cleanup_after_ack(terminal.job_id(), principal(), 30, &mut adapter),
            Err(DaemonError::CleanupUnverified)
        );
        assert_eq!(
            fixture.daemon.store().record(terminal.job_id()),
            Ok(terminal)
        );
        assert_eq!(fixture.daemon.store().usage(), usage);
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );
    }

    #[test]
    fn residual_mount_after_cleanup_is_quarantined_and_closes_admission() {
        let mut fixture = Fixture::new();
        let terminal = terminal_with(&mut fixture, [29; 16], OutputPhase::Acked);
        let usage = fixture.daemon.store().usage();
        let mut adapter =
            Scripted::new(Err(AdapterError::Unavailable), Err(AdapterError::Residual));
        assert_eq!(
            fixture
                .daemon
                .cleanup_after_ack(terminal.job_id(), principal(), 30, &mut adapter),
            Err(DaemonError::CleanupResidual)
        );
        assert_eq!(
            fixture
                .daemon
                .store()
                .record(terminal.job_id())
                .expect("record")
                .state(),
            JobState::Quarantined
        );
        assert_eq!(
            fixture.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
        assert_eq!(fixture.daemon.store().usage().jobs(), usage.jobs());
        assert_eq!(fixture.daemon.store().usage().mounts(), usage.mounts());
    }

    #[test]
    fn unverifiable_cleanup_retains_budget_and_closes_admission_durably_after_reopen() {
        for unverified in [
            Err(AdapterError::Unavailable),
            Ok(RuntimeState::Retained),
            Ok(RuntimeState::Active),
            Ok(RuntimeState::Unknown),
        ] {
            let mut fixture = Fixture::new();
            let terminal = terminal_with(&mut fixture, [30; 16], OutputPhase::Acked);
            let usage = fixture.daemon.store().usage();
            let mut adapter = Scripted::new(Err(AdapterError::Unavailable), unverified);
            assert_eq!(
                fixture
                    .daemon
                    .cleanup_after_ack(terminal.job_id(), principal(), 30, &mut adapter),
                Err(DaemonError::CleanupUnverified)
            );
            assert_eq!(
                fixture.daemon.store().record(terminal.job_id()),
                Ok(terminal)
            );
            assert_eq!(fixture.daemon.store().usage(), usage);
            assert_eq!(
                fixture.daemon.store().admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
            );
            assert_eq!(
                fixture.daemon.store().durable_block(),
                Some(DurableBlockReason::ReconciliationUnavailable)
            );

            let preserved = fixture.root.with_extension("reopen");
            fs::rename(&fixture.root, &preserved).expect("preserve journal");
            drop(fixture);
            let mut restored = BrokerStore::open(
                &preserved.join("journal"),
                rustix::process::geteuid().as_raw(),
                BudgetLimits::create(8, 8, 4096, 256, 4096, 256).expect("limits"),
            )
            .expect("reopen");
            assert_eq!(restored.record(terminal.job_id()), Ok(terminal));
            assert_eq!(restored.usage(), usage);
            assert_eq!(
                restored.durable_block(),
                Some(DurableBlockReason::ReconciliationUnavailable)
            );
            let mut unverified = EmptyAdapter;
            assert_eq!(
                reconcile(&mut restored, &mut unverified, 40),
                Err(crate::reconcile::ReconcileError::CleanupUnverified)
            );
            assert_eq!(restored.record(terminal.job_id()), Ok(terminal));
            assert_eq!(restored.usage(), usage);
            assert_eq!(
                restored.admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
            );
            assert_eq!(
                restored.allocate([94; 16], principal(), [3; 16], reservation(), 41),
                Err(StoreError::AdmissionClosed)
            );
            drop(restored);
            fs::remove_dir_all(preserved).expect("remove preserved journal");
        }
    }

    #[test]
    fn unverifiable_cleanup_reports_latch_failure_and_keeps_admission_closed() {
        for unverified in [Err(AdapterError::Unavailable), Ok(RuntimeState::Unknown)] {
            let mut fixture = Fixture::new();
            let terminal = terminal_with(&mut fixture, [95; 16], OutputPhase::Acked);
            let usage = fixture.daemon.store().usage();
            fixture.daemon.store().fail_next_latch_before_create();
            let mut adapter = Scripted::new(Err(AdapterError::Unavailable), unverified);
            assert_eq!(
                fixture
                    .daemon
                    .cleanup_after_ack(terminal.job_id(), principal(), 30, &mut adapter),
                Err(DaemonError::Store(StoreError::Journal(
                    JournalError::WriteFailed
                )))
            );
            assert_eq!(
                fixture.daemon.store().record(terminal.job_id()),
                Ok(terminal)
            );
            assert_eq!(fixture.daemon.store().usage(), usage);
            assert_eq!(fixture.daemon.store().durable_block(), None);
            assert_eq!(
                fixture.daemon.store().admission_status(),
                AdmissionStatus::Blocked(AdmissionBlock::JournalFailure)
            );
            assert_eq!(
                fixture.daemon.store_mut().allocate(
                    [96; 16],
                    principal(),
                    [3; 16],
                    reservation(),
                    31
                ),
                Err(StoreError::AdmissionClosed)
            );
        }
    }

    #[test]
    fn cleanup_rejects_foreign_principals_without_effects() {
        let mut fixture = Fixture::new();
        let terminal = terminal_with(&mut fixture, [31; 16], OutputPhase::Acked);
        let mut adapter = Scripted::new(Err(AdapterError::Unavailable), Ok(RuntimeState::Absent));
        assert_eq!(
            fixture.daemon.cleanup_after_ack(
                terminal.job_id(),
                Principal::create(1001, 1001),
                30,
                &mut adapter
            ),
            Err(DaemonError::Store(StoreError::AuthorityDenied))
        );
        assert_eq!(adapter.calls, Vec::<&str>::new());
    }

    fn seal(fixture: &mut Fixture, job: [u8; 16]) -> JobRecord {
        let allocated = fixture
            .daemon
            .store_mut()
            .allocate(job, principal(), [3; 16], reservation(), 1)
            .expect("allocate");
        fixture
            .daemon
            .store_mut()
            .transition(
                allocated.job_id(),
                1,
                principal(),
                allocated.boot_id(),
                JobState::InputSealed,
                2,
            )
            .expect("seal")
    }

    fn start_running(fixture: &mut Fixture, job: [u8; 16]) -> JobRecord {
        let sealed = seal(fixture, job);
        fixture
            .daemon
            .start(
                sealed.job_id(),
                sealed.revision(),
                principal(),
                sealed.boot_id(),
                3,
            )
            .expect("start")
    }

    fn terminal_with(fixture: &mut Fixture, job: [u8; 16], phase: OutputPhase) -> JobRecord {
        let running = start_running(fixture, job);
        let mut adapter = Scripted::new(Ok(RuntimeState::Terminal), Err(AdapterError::Unavailable));
        let mut record = fixture
            .daemon
            .terminate(
                running.job_id(),
                running.revision(),
                principal(),
                running.boot_id(),
                10,
                &mut adapter,
            )
            .expect("terminate");
        for next in [OutputPhase::Claimed, OutputPhase::Acked] {
            if record.output_phase() == phase {
                break;
            }
            record = fixture
                .daemon
                .store_mut()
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
        record
    }

    struct Scripted {
        terminate: Result<RuntimeState, AdapterError>,
        cleanup: Result<RuntimeState, AdapterError>,
        calls: Vec<&'static str>,
    }

    impl Scripted {
        const fn new(
            terminate: Result<RuntimeState, AdapterError>,
            cleanup: Result<RuntimeState, AdapterError>,
        ) -> Self {
            Self {
                terminate,
                cleanup,
                calls: Vec::new(),
            }
        }
    }

    impl RuntimeAdapter for Scripted {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Err(AdapterError::Unavailable)
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            self.calls.push("terminate");
            self.terminate
        }

        fn cleanup(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            self.calls.push("cleanup");
            self.cleanup
        }
    }

    const fn principal() -> Principal {
        Principal::create(1000, 1000)
    }

    fn reservation() -> Reservation {
        Reservation::create(100, 4, 1).expect("reservation")
    }

    struct Fixture {
        daemon: BrokerDaemon<FakeSystemd>,
        root: std::path::PathBuf,
        java: std::path::PathBuf,
    }

    impl Fixture {
        fn new() -> Self {
            Self::with_systemd(FakeSystemd::new())
        }

        fn failing(kind: UnitKind) -> Self {
            Self::with_systemd(FakeSystemd::new().fail_kind(kind))
        }

        fn failing_stop(kind: UnitKind) -> Self {
            Self::with_systemd(FakeSystemd::new().fail_kind(kind).fail_stop())
        }

        fn stop_fails() -> Self {
            Self::with_systemd(FakeSystemd::new().fail_stop())
        }

        fn stop_as(kind: UnitKind, state: UnitState) -> Self {
            Self::with_systemd(FakeSystemd::new().fail_kind(kind).stop_as(state))
        }

        fn with_relative_mount() -> Self {
            Self::assemble(FakeSystemd::new(), false)
        }

        fn with_systemd(systemd: FakeSystemd) -> Self {
            Self::assemble(systemd, true)
        }

        fn assemble(systemd: FakeSystemd, absolute_mount: bool) -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-daemon-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("root");
            fs::set_permissions(&root, fs::Permissions::from_mode(0o700)).expect("perm");
            let journal = root.join("journal");
            fs::create_dir(&journal).expect("journal");
            fs::set_permissions(&journal, fs::Permissions::from_mode(0o700)).expect("jperm");
            let owner = rustix::process::geteuid().as_raw();
            let mut store = BrokerStore::open(
                &journal,
                owner,
                BudgetLimits::create(8, 8, 4096, 256, 4096, 256).expect("limits"),
            )
            .expect("store");
            let mut empty = EmptyAdapter;
            let report = reconcile(&mut store, &mut empty, 1).expect("reconcile");
            assert_eq!(report.status(), ReconcileStatus::Clean);
            assert_eq!(store.admission_status(), AdmissionStatus::Open);

            let java = root.join("java");
            let jar = root.join("worker.jar");
            let java_digest = write(&java, 0o555, b"java");
            let jar_digest = write(&jar, 0o444, b"jar");
            let runtime = ApprovedRuntime::open(&java, &jar, owner, java_digest, jar_digest)
                .expect("runtime");
            let mount_root = if absolute_mount {
                root.join("mnt")
            } else {
                std::path::PathBuf::from("mnt")
            };
            let daemon = BrokerDaemon::new(
                store,
                systemd,
                runtime,
                mount_root,
                Principal::create(2000, 2000),
            );
            Self { daemon, root, java }
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }

    struct EmptyAdapter;

    impl RuntimeAdapter for EmptyAdapter {
        fn enumerate(
            &mut self,
        ) -> Result<Vec<crate::reconcile::ObservedJob>, crate::reconcile::AdapterError> {
            Ok(Vec::new())
        }

        fn terminate(
            &mut self,
            _job_id: JobId,
        ) -> Result<crate::reconcile::RuntimeState, crate::reconcile::AdapterError> {
            Err(crate::reconcile::AdapterError::Unavailable)
        }
    }

    fn write(path: &std::path::Path, mode: u32, bytes: &[u8]) -> [u8; 32] {
        let mut file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(mode)
            .open(path)
            .expect("create");
        file.write_all(bytes).expect("write");
        file.sync_all().expect("sync");
        Sha256::digest(bytes).into()
    }
}
