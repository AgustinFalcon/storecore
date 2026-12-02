//! Production [`Effect`] over [`BrokerDaemon`], [`OutputBroker`] and the
//! runtime adapter. Authority is the backend principal already authenticated by
//! `SO_PEERCRED`; the worker never reaches these methods.

use std::os::fd::AsFd;

use crate::daemon::{BrokerDaemon, DaemonError};
use crate::output::{CopyStore, OutputBroker, OutputError};
use crate::protocol::{BrokerRequest, BrokerResponse, BrokerResult};
use crate::reconcile::RuntimeAdapter;
use crate::service::Effect;
use crate::state::{BootId, JobId, Principal, Reservation};
use crate::store::StoreError;
use crate::systemd::{MOUNT_BYTES, MOUNT_INODES, SystemdControl};

/// Live dispatcher used by the binary after boot reconcile.
pub struct LiveEffect<'a, Control, Adapter, Copies>
where
    Control: SystemdControl,
    Adapter: RuntimeAdapter,
    Copies: CopyStore,
{
    daemon: &'a mut BrokerDaemon<Control>,
    adapter: &'a mut Adapter,
    output: &'a mut OutputBroker<Copies>,
    principal: Principal,
    boot_id: BootId,
    now_ms: u64,
}

impl<'a, Control, Adapter, Copies> LiveEffect<'a, Control, Adapter, Copies>
where
    Control: SystemdControl,
    Adapter: RuntimeAdapter,
    Copies: CopyStore,
{
    #[must_use]
    pub fn new(
        daemon: &'a mut BrokerDaemon<Control>,
        adapter: &'a mut Adapter,
        output: &'a mut OutputBroker<Copies>,
        principal: Principal,
        boot_id: BootId,
        now_ms: u64,
    ) -> Self {
        Self {
            daemon,
            adapter,
            output,
            principal,
            boot_id,
            now_ms,
        }
    }
}

impl<Control, Adapter, Copies> Effect for LiveEffect<'_, Control, Adapter, Copies>
where
    Control: SystemdControl,
    Adapter: RuntimeAdapter,
    Copies: CopyStore,
{
    fn seal(&mut self, request: BrokerRequest, input: impl AsFd) -> BrokerResponse {
        let Some(job_id) = JobId::create(request.job_id()) else {
            return reject(request);
        };
        match self.daemon.seal_input(
            job_id,
            request.revision(),
            self.principal,
            self.boot_id,
            self.now_ms,
            input,
            request.size(),
            request.digest(),
        ) {
            Ok(record) => success(
                BrokerResult::SnapshotAccepted,
                record.job_id(),
                record.revision(),
            ),
            Err(error) => fail(request, from_daemon(error)),
        }
    }

    fn claim(&mut self, request: BrokerRequest) -> BrokerResponse {
        match self.output.claim(
            self.daemon.store_mut(),
            request,
            self.principal,
            self.boot_id,
            self.now_ms,
        ) {
            Ok(outcome) => outcome.response(),
            Err(error) => fail(request, error.result()),
        }
    }

    fn acknowledge(&mut self, request: BrokerRequest) -> BrokerResponse {
        let job_id = JobId::create(request.job_id());
        let response = match self.output.ack(
            self.daemon.store_mut(),
            request,
            self.principal,
            self.boot_id,
            self.now_ms,
        ) {
            Ok(response) => response,
            Err(error) => return fail(request, error.result()),
        };
        if let Some(job_id) = job_id {
            let _ =
                self.daemon
                    .cleanup_after_ack(job_id, self.principal, self.now_ms, self.adapter);
        }
        response
    }

    fn allocate(&mut self, request: BrokerRequest) -> BrokerResponse {
        let Some(reservation) = Reservation::create(MOUNT_BYTES, MOUNT_INODES, 1) else {
            return reject(request);
        };
        match self.daemon.store_mut().allocate(
            request.job_id(),
            self.principal,
            self.boot_id.bytes(),
            reservation,
            self.now_ms,
        ) {
            Ok(record) => success(
                BrokerResult::SnapshotAccepted,
                record.job_id(),
                record.revision(),
            ),
            Err(error) => fail(request, from_store(error)),
        }
    }

    fn start(&mut self, request: BrokerRequest) -> BrokerResponse {
        let Some(job_id) = JobId::create(request.job_id()) else {
            return reject(request);
        };
        match self.daemon.start(
            job_id,
            request.revision(),
            self.principal,
            self.boot_id,
            self.now_ms,
        ) {
            Ok(record) => success(
                BrokerResult::SnapshotAccepted,
                record.job_id(),
                record.revision(),
            ),
            Err(error) => fail(request, from_daemon(error)),
        }
    }

    fn terminate(&mut self, request: BrokerRequest) -> BrokerResponse {
        let Some(job_id) = JobId::create(request.job_id()) else {
            return reject(request);
        };
        match self.daemon.terminate(
            job_id,
            request.revision(),
            self.principal,
            self.boot_id,
            self.now_ms,
            self.adapter,
        ) {
            Ok(record) => success(
                BrokerResult::SnapshotAccepted,
                record.job_id(),
                record.revision(),
            ),
            Err(error) => fail(request, from_daemon(error)),
        }
    }

    fn inspect(&mut self, request: BrokerRequest) -> BrokerResponse {
        let Some(job_id) = JobId::create(request.job_id()) else {
            return reject(request);
        };
        match self.daemon.store().record(job_id) {
            Ok(record)
                if record.principal() == self.principal && record.boot_id() == self.boot_id =>
            {
                success(BrokerResult::Inspected, record.job_id(), record.revision())
            }
            Ok(_) => fail(request, BrokerResult::PeerDenied),
            Err(_) => reject(request),
        }
    }

    fn quarantine(&mut self, request: BrokerRequest) -> BrokerResponse {
        let Some(job_id) = JobId::create(request.job_id()) else {
            return reject(request);
        };
        // Principal must match. Boot may differ so a same-backend peer can
        // recover Allocated/InputSealed jobs left from a prior boot.
        match self.daemon.store().record(job_id) {
            Ok(record) if record.principal() == self.principal => {
                match self.daemon.store_mut().quarantine_and_latch(
                    job_id,
                    request.revision(),
                    self.now_ms,
                ) {
                    Ok(record) => success(
                        BrokerResult::SnapshotAccepted,
                        record.job_id(),
                        record.revision(),
                    ),
                    Err(error) => fail(request, from_store(error)),
                }
            }
            Ok(_) => fail(request, BrokerResult::PeerDenied),
            Err(_) => reject(request),
        }
    }
}

fn success(result: BrokerResult, job_id: JobId, revision: u64) -> BrokerResponse {
    BrokerResponse::create(result, job_id.bytes(), revision).expect("durable revision is valid")
}

fn reject(request: BrokerRequest) -> BrokerResponse {
    fail(request, BrokerResult::Rejected)
}

fn fail(request: BrokerRequest, result: BrokerResult) -> BrokerResponse {
    BrokerResponse::create(result, request.job_id(), request.revision())
        .expect("decoded request revision is valid")
}

fn from_daemon(error: DaemonError) -> BrokerResult {
    match error {
        DaemonError::Store(error) => from_store(error),
        _ => BrokerResult::Rejected,
    }
}

fn from_store(error: StoreError) -> BrokerResult {
    match error {
        StoreError::AuthorityDenied => BrokerResult::PeerDenied,
        StoreError::State(crate::state::StateError::StaleRevision) => BrokerResult::StaleRevision,
        _ => BrokerResult::Rejected,
    }
}

#[allow(dead_code)]
fn _output_error_is_mapped(error: OutputError) -> BrokerResult {
    error.result()
}

#[cfg(test)]
mod tests {
    use super::LiveEffect;
    use crate::budget::BudgetLimits;
    use crate::daemon::{BrokerDaemon, DaemonError};
    use crate::output::{CopyError, CopyStore, OutputBroker, StoredCopy};
    use crate::protocol::{BrokerOperation, BrokerRequest, BrokerResult};
    use crate::reconcile::{
        AdapterError, ObservedJob, ReconcileStatus, RuntimeAdapter, RuntimeState, reconcile,
    };
    use crate::runtime::ApprovedRuntime;
    use crate::service::Effect;
    use crate::state::{BootId, JobId, JobState, OutputPhase, Principal, Reservation};
    use crate::store::{AdmissionBlock, AdmissionStatus, BrokerStore};
    use crate::systemd::FakeSystemd;
    use rustix::fd::{AsFd, BorrowedFd, OwnedFd};
    use rustix::fs::{Mode, OFlags, open};
    use sha2::{Digest, Sha256};
    use std::collections::{BTreeMap, BTreeSet};
    use std::fs::{self, File, OpenOptions};
    use std::io::Write;
    use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};

    const BOOT: [u8; 16] = [9; 16];

    #[test]
    fn allocate_seal_start_and_inspect_drive_the_durable_lifecycle() {
        let mut world = World::new();
        let job = [0x11; 16];
        let content = b"payload-bytes";
        let digest = Sha256::digest(content);
        let allocate = BrokerRequest::create(
            BrokerOperation::Allocate,
            job,
            1,
            digest.into(),
            content.len() as u64,
        )
        .expect("allocate");
        let allocated = {
            let mut effect = world.effect(10);
            let response = effect.allocate(allocate);
            assert_eq!(response.result(), BrokerResult::SnapshotAccepted);
            assert_eq!(response.revision(), 1);
            response
        };
        assert_eq!(
            world
                .daemon
                .store()
                .record(JobId::create(job).unwrap())
                .unwrap()
                .state(),
            JobState::Allocated
        );

        let seal = BrokerRequest::create(
            BrokerOperation::SealInput,
            job,
            allocated.revision(),
            digest.into(),
            content.len() as u64,
        )
        .expect("seal");
        let source = world.write_source(content);
        let sealed = {
            let mut effect = world.effect(11);
            let response = effect.seal(seal, source.as_fd());
            assert_eq!(response.result(), BrokerResult::SnapshotAccepted);
            assert_eq!(response.revision(), 2);
            response
        };
        assert_eq!(
            world
                .daemon
                .store()
                .record(JobId::create(job).unwrap())
                .unwrap()
                .state(),
            JobState::InputSealed
        );

        let start =
            BrokerRequest::create(BrokerOperation::Start, job, sealed.revision(), [0; 32], 0)
                .expect("start");
        let started = {
            let mut effect = world.effect(12);
            let response = effect.start(start);
            assert_eq!(response.result(), BrokerResult::SnapshotAccepted);
            assert_eq!(response.revision(), 4);
            response
        };
        assert_eq!(
            world
                .daemon
                .store()
                .record(JobId::create(job).unwrap())
                .unwrap()
                .state(),
            JobState::Running
        );

        let inspect = BrokerRequest::create(
            BrokerOperation::Inspect,
            job,
            started.revision(),
            [0; 32],
            0,
        )
        .expect("inspect");
        let mut effect = world.effect(13);
        let response = effect.inspect(inspect);
        assert_eq!(response.result(), BrokerResult::Inspected);
        assert_eq!(response.revision(), started.revision());
    }

    #[test]
    fn unverified_cleanup_blocks_sealing_another_allocation_before_mount() {
        let mut world = World::new();
        let principal = world.principal;
        let boot = world.boot_id;
        let store = world.daemon.store_mut();
        let reservation = Reservation::create(1024, 4, 1).unwrap();
        let mut first = store
            .allocate([1; 16], principal, BOOT, reservation, 1)
            .unwrap();
        let second = store
            .allocate([2; 16], principal, BOOT, reservation, 1)
            .unwrap();
        for state in [
            JobState::InputSealed,
            JobState::Starting,
            JobState::Running,
            JobState::Terminating,
            JobState::Terminal,
        ] {
            first = store
                .transition(first.job_id(), first.revision(), principal, boot, state, 2)
                .unwrap();
        }
        for phase in [OutputPhase::Claimed, OutputPhase::Acked] {
            first = store
                .advance_output_phase(first.job_id(), first.revision(), principal, boot, phase, 3)
                .unwrap();
        }
        let usage = store.usage();
        world
            .adapter
            .cleanup
            .insert(first.job_id(), Ok(RuntimeState::Unknown));
        assert_eq!(
            world
                .daemon
                .cleanup_after_ack(first.job_id(), principal, 4, &mut world.adapter),
            Err(DaemonError::CleanupUnverified)
        );
        assert_eq!(
            world.daemon.store().admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationUnavailable)
        );

        let content = b"payload";
        let request = BrokerRequest::create(
            BrokerOperation::SealInput,
            second.job_id().bytes(),
            second.revision(),
            Sha256::digest(content).into(),
            content.len() as u64,
        )
        .unwrap();
        let source = world.write_source(content);
        let response = world.effect(5).seal(request, source.as_fd());
        assert_eq!(response.result(), BrokerResult::Rejected);
        assert_eq!(world.daemon.systemd().call_count(), 0);
        let spec = world.daemon.derived_units(second.job_id()).unwrap();
        assert!(!spec.mount().where_path().try_exists().unwrap());
        assert_eq!(world.daemon.store().record(second.job_id()), Ok(second));
        assert_eq!(world.daemon.store().record(first.job_id()), Ok(first));
        assert_eq!(world.daemon.store().usage(), usage);
    }

    #[test]
    fn inspect_denies_a_foreign_boot_id() {
        let mut world = World::new();
        let job = [0x22; 16];
        world.seed_allocated(job);
        let inspect =
            BrokerRequest::create(BrokerOperation::Inspect, job, 1, [0; 32], 0).expect("inspect");
        let mut effect = LiveEffect::new(
            &mut world.daemon,
            &mut world.adapter,
            &mut world.output,
            world.principal,
            BootId::create([8; 16]).unwrap(),
            20,
        );
        assert_eq!(effect.inspect(inspect).result(), BrokerResult::PeerDenied);
    }

    #[test]
    fn seal_start_and_terminate_deny_a_foreign_boot_id() {
        let mut world = World::new();
        let job = [0x44; 16];
        world.seed_allocated(job);
        let foreign = BootId::create([8; 16]).unwrap();
        let content = b"x";
        let digest = Sha256::digest(content);
        let seal = BrokerRequest::create(
            BrokerOperation::SealInput,
            job,
            1,
            digest.into(),
            content.len() as u64,
        )
        .expect("seal");
        let source = world.write_source(content);
        {
            let mut effect = LiveEffect::new(
                &mut world.daemon,
                &mut world.adapter,
                &mut world.output,
                world.principal,
                foreign,
                30,
            );
            assert_eq!(
                effect.seal(seal, source.as_fd()).result(),
                BrokerResult::PeerDenied
            );
        }
        assert_eq!(
            world
                .daemon
                .store()
                .record(JobId::create(job).unwrap())
                .unwrap()
                .state(),
            JobState::Allocated
        );

        // Advance under the real boot, then deny start/terminate on a foreign boot.
        let source2 = world.write_source_named("source2.bin", content);
        let seal = BrokerRequest::create(
            BrokerOperation::SealInput,
            job,
            1,
            digest.into(),
            content.len() as u64,
        )
        .expect("seal");
        let sealed = {
            let mut effect = world.effect(31);
            effect.seal(seal, source2.as_fd())
        };
        assert_eq!(sealed.result(), BrokerResult::SnapshotAccepted);
        let start =
            BrokerRequest::create(BrokerOperation::Start, job, sealed.revision(), [0; 32], 0)
                .expect("start");
        {
            let mut effect = LiveEffect::new(
                &mut world.daemon,
                &mut world.adapter,
                &mut world.output,
                world.principal,
                foreign,
                32,
            );
            assert_eq!(effect.start(start).result(), BrokerResult::PeerDenied);
        }
        let started = {
            let mut effect = world.effect(33);
            let start =
                BrokerRequest::create(BrokerOperation::Start, job, sealed.revision(), [0; 32], 0)
                    .expect("start");
            effect.start(start)
        };
        assert_eq!(started.result(), BrokerResult::SnapshotAccepted);
        let terminate = BrokerRequest::create(
            BrokerOperation::Terminate,
            job,
            started.revision(),
            [0; 32],
            0,
        )
        .expect("term");
        let mut effect = LiveEffect::new(
            &mut world.daemon,
            &mut world.adapter,
            &mut world.output,
            world.principal,
            foreign,
            34,
        );
        assert_eq!(
            effect.terminate(terminate).result(),
            BrokerResult::PeerDenied
        );
    }

    #[test]
    fn quarantine_recovers_a_prior_boot_job() {
        let mut world = World::new();
        let job = [0x55; 16];
        world
            .daemon
            .store_mut()
            .allocate(
                job,
                world.principal,
                [7; 16],
                Reservation::create(48 * 1024 * 1024, 1024, 1).expect("res"),
                5,
            )
            .expect("allocate");
        let request =
            BrokerRequest::create(BrokerOperation::Quarantine, job, 1, [0; 32], 0).expect("q");
        let mut effect = world.effect(40);
        assert_eq!(
            effect.quarantine(request).result(),
            BrokerResult::SnapshotAccepted
        );
        assert_eq!(
            world
                .daemon
                .store()
                .record(JobId::create(job).unwrap())
                .unwrap()
                .state(),
            JobState::Quarantined
        );
    }

    #[test]
    fn quarantine_latches_admission_for_an_authorized_job() {
        let mut world = World::new();
        let job = [0x33; 16];
        world.seed_allocated(job);
        let request =
            BrokerRequest::create(BrokerOperation::Quarantine, job, 1, [0; 32], 0).expect("q");
        let mut effect = world.effect(21);
        let response = effect.quarantine(request);
        assert_eq!(response.result(), BrokerResult::SnapshotAccepted);
        assert_eq!(
            world
                .daemon
                .store()
                .record(JobId::create(job).unwrap())
                .unwrap()
                .state(),
            JobState::Quarantined
        );
        assert_ne!(
            world.daemon.store().admission_status(),
            AdmissionStatus::Open
        );
    }

    struct World {
        root: PathBuf,
        daemon: BrokerDaemon<FakeSystemd>,
        adapter: FakeAdapter,
        output: OutputBroker<FakeCopies>,
        principal: Principal,
        boot_id: BootId,
    }

    impl World {
        fn new() -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-effect-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("root");
            fs::set_permissions(&root, fs::Permissions::from_mode(0o700)).expect("mode");
            let journal = root.join("journal");
            let mounts = root.join("mounts");
            let copies = root.join("copies");
            for path in [&journal, &mounts, &copies] {
                fs::create_dir(path).expect("dir");
                fs::set_permissions(path, fs::Permissions::from_mode(0o700)).expect("mode");
            }
            let owner = rustix::process::geteuid().as_raw();
            let principal = Principal::create(owner, 1000);
            let mut store = BrokerStore::open(
                &journal,
                owner,
                BudgetLimits::create(8, 8, 64 * 1024 * 1024, 4096, 64 * 1024 * 1024, 4096)
                    .expect("limits"),
            )
            .expect("store");
            let mut empty = EmptyAdapter;
            let report = reconcile(&mut store, &mut empty, 1).expect("reconcile");
            assert_eq!(report.status(), ReconcileStatus::Clean);
            let java = root.join("java");
            let jar = root.join("worker.jar");
            let java_digest = write_file(&java, 0o555, b"java");
            let jar_digest = write_file(&jar, 0o444, b"jar");
            let runtime = ApprovedRuntime::open(&java, &jar, owner, java_digest, jar_digest)
                .expect("runtime");
            let daemon = BrokerDaemon::new(
                store,
                FakeSystemd::new(),
                runtime,
                mounts.clone(),
                Principal::create(2000, 2000),
            );
            let directory = open(
                &copies,
                OFlags::RDONLY | OFlags::DIRECTORY | OFlags::NOFOLLOW | OFlags::CLOEXEC,
                Mode::empty(),
            )
            .expect("copies");
            let output = OutputBroker::new(
                mounts,
                Principal::create(2000, 2000),
                FakeCopies { directory },
            );
            Self {
                root,
                daemon,
                adapter: FakeAdapter::empty(),
                output,
                principal,
                boot_id: BootId::create(BOOT).unwrap(),
            }
        }

        fn effect(&mut self, now_ms: u64) -> LiveEffect<'_, FakeSystemd, FakeAdapter, FakeCopies> {
            LiveEffect::new(
                &mut self.daemon,
                &mut self.adapter,
                &mut self.output,
                self.principal,
                self.boot_id,
                now_ms,
            )
        }

        fn seed_allocated(&mut self, job: [u8; 16]) {
            self.daemon
                .store_mut()
                .allocate(
                    job,
                    self.principal,
                    BOOT,
                    Reservation::create(48 * 1024 * 1024, 1024, 1).expect("res"),
                    5,
                )
                .expect("allocate");
        }

        fn write_source(&self, bytes: &[u8]) -> File {
            self.write_source_named("source.bin", bytes)
        }

        fn write_source_named(&self, name: &str, bytes: &[u8]) -> File {
            let path = self.root.join(name);
            let mut file = OpenOptions::new()
                .write(true)
                .create_new(true)
                .mode(0o600)
                .open(&path)
                .expect("source");
            file.write_all(bytes).expect("write");
            file.sync_all().expect("sync");
            File::open(&path).expect("reopen")
        }
    }

    impl Drop for World {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }

    struct FakeCopies {
        directory: OwnedFd,
    }

    impl CopyStore for FakeCopies {
        fn directory(&self) -> BorrowedFd<'_> {
            self.directory.as_fd()
        }

        fn inspect(
            &mut self,
            _job_id: JobId,
            copy: BorrowedFd<'_>,
        ) -> Result<StoredCopy, CopyError> {
            let file = File::from(copy.try_clone_to_owned().map_err(|_| CopyError)?);
            let size = file.metadata().map_err(|_| CopyError)?.len();
            Ok(StoredCopy {
                owner: 0,
                mode: 0o444,
                size,
                digest: [0; 32],
            })
        }
    }

    struct FakeAdapter {
        termination: BTreeMap<JobId, RuntimeState>,
        residual: BTreeSet<JobId>,
        cleanup: BTreeMap<JobId, Result<RuntimeState, AdapterError>>,
    }

    impl FakeAdapter {
        const fn empty() -> Self {
            Self {
                termination: BTreeMap::new(),
                residual: BTreeSet::new(),
                cleanup: BTreeMap::new(),
            }
        }
    }

    impl RuntimeAdapter for FakeAdapter {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Ok(Vec::new())
        }

        fn terminate(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
            if self.residual.contains(&job_id) {
                return Err(AdapterError::Residual);
            }
            Ok(self
                .termination
                .get(&job_id)
                .copied()
                .unwrap_or(RuntimeState::Terminal))
        }

        fn cleanup(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
            self.cleanup
                .remove(&job_id)
                .unwrap_or(Ok(RuntimeState::Absent))
        }
    }

    struct EmptyAdapter;

    impl RuntimeAdapter for EmptyAdapter {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Ok(Vec::new())
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            Err(AdapterError::Unavailable)
        }

        fn cleanup(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            Err(AdapterError::Unavailable)
        }
    }

    fn write_file(path: &std::path::Path, mode: u32, bytes: &[u8]) -> [u8; 32] {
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

    static NEXT: AtomicU64 = AtomicU64::new(1);
}
