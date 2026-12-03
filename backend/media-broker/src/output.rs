//! `ClaimOutput` / `AckOutput` handlers.
//!
//! The handlers never trust a worker path: every file is opened once from an
//! already-open broker-derived directory descriptor with `O_NOFOLLOW`, and size,
//! owner, link count and digest are measured on that same descriptor. The
//! verified bytes are copied into a broker-created, create-only copy through an
//! injectable [`CopyStore`] port and the proof describes that copy, not the
//! worker path. The durable `Claimed` phase is persisted before any proof is
//! returned.

use std::fs::File;
use std::io::{Read, Seek, SeekFrom, Write};
use std::os::fd::{AsFd, BorrowedFd, OwnedFd};
use std::os::unix::fs::PermissionsExt;
use std::path::PathBuf;

use rustix::fs::{FileType, Mode, OFlags, Stat, fstat, fsync, open, openat};
use sha2::{Digest, Sha256};

use crate::journal::DurableBlockReason;
use crate::protocol::{BrokerOperation, BrokerRequest, BrokerResponse, BrokerResult};
use crate::state::{BootId, JobId, JobRecord, JobState, OutputPhase, Principal, StateError};
use crate::store::{AdmissionBlock, AdmissionStatus, BrokerStore, StoreError};
use crate::unit::encode_job_hex;

const OUTPUT_NAME: &str = "output.bin";
const RESULT_NAME: &str = "result.bin";
const COPY_MODE: u32 = 0o444;
const COPY_OWNER: u32 = 0;
const COPY_SUFFIX: &[u8] = b".out";
const FORBIDDEN_SOURCE_MODE: u32 = 0o7022;
const CHUNK: usize = 8192;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum OutputRejection {
    UnknownJob,
    WrongOperation,
    AuthorityDenied,
    NotTerminal,
    NotClaimed,
    AlreadyClaimed,
    AlreadyAcked,
    StaleRevision,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ArtifactFault {
    SourceUnavailable,
    NotRegular,
    LinkCount,
    Owner,
    Mode,
    Size,
    Digest,
    SourceChanged,
    CopyIo,
    CopyMismatch,
    CopyOwner,
    CopyMode,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum OutputError {
    /// Client-facing refusal. It has no durable or admission effect.
    Rejected(OutputRejection),
    /// The artifact disagreed with the broker's measurement. The job is
    /// quarantined, the intervention latch is durable and no proof exists.
    Quarantined(ArtifactFault),
    /// The copy port could not create the destination. Nothing changed.
    CopyUnavailable,
    Store(StoreError),
}

impl OutputError {
    #[must_use]
    pub const fn result(self) -> BrokerResult {
        match self {
            Self::Rejected(OutputRejection::StaleRevision) => BrokerResult::StaleRevision,
            Self::Rejected(OutputRejection::AuthorityDenied) => BrokerResult::PeerDenied,
            Self::Rejected(_) | Self::Quarantined(_) | Self::CopyUnavailable | Self::Store(_) => {
                BrokerResult::Rejected
            }
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct CopyError;

/// What a copy port attests about the stored destination. The real adapter
/// fills it from `fstat` on the destination descriptor; the unprivileged fake
/// records the contract it would enforce.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct StoredCopy {
    pub owner: u32,
    pub mode: u32,
    pub size: u64,
    pub digest: [u8; 32],
}

pub trait CopyStore {
    /// The broker-owned copy directory, opened once by the adapter. The
    /// handler creates `<job hex>.out` in it with `openat`
    /// (`O_CREAT|O_EXCL|O_NOFOLLOW`, mode 0444), so the port never receives a
    /// full path and cannot hand back a pre-existing or followed inode.
    fn directory(&self) -> BorrowedFd<'_>;

    /// Attests owner, mode, size and digest of the stored copy.
    ///
    /// # Errors
    ///
    /// Returns [`CopyError`] when the copy cannot be inspected.
    fn inspect(&mut self, job_id: JobId, copy: BorrowedFd<'_>) -> Result<StoredCopy, CopyError>;
}

/// Root-owned production [`CopyStore`]. The directory is created once next to
/// the journal (`…/copies`) and opened with `O_DIRECTORY|O_NOFOLLOW`.
pub struct RootCopyStore {
    directory: OwnedFd,
}

impl RootCopyStore {
    /// Creates `path` when missing (mode `0700`) and opens it for exclusive
    /// create-only copies. The directory must be owned by `expected_owner` and
    /// must not grant group or other bits.
    ///
    /// # Errors
    ///
    /// Returns [`CopyError`] when the path cannot be created, opened, or does
    /// not satisfy the ownership and mode contract.
    pub fn open(path: &std::path::Path, expected_owner: u32) -> Result<Self, CopyError> {
        if !path.exists() {
            std::fs::create_dir(path).map_err(|_| CopyError)?;
            std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o700))
                .map_err(|_| CopyError)?;
        }
        let directory = open(path, directory_flags(), Mode::empty()).map_err(|_| CopyError)?;
        let metadata = fstat(&directory).map_err(|_| CopyError)?;
        if FileType::from_raw_mode(metadata.st_mode) != FileType::Directory {
            return Err(CopyError);
        }
        if metadata.st_uid != expected_owner {
            return Err(CopyError);
        }
        if metadata.st_mode & 0o077 != 0 {
            return Err(CopyError);
        }
        Ok(Self { directory })
    }
}

impl CopyStore for RootCopyStore {
    fn directory(&self) -> BorrowedFd<'_> {
        self.directory.as_fd()
    }

    fn inspect(&mut self, _job_id: JobId, copy: BorrowedFd<'_>) -> Result<StoredCopy, CopyError> {
        let metadata = fstat(copy).map_err(|_| CopyError)?;
        if FileType::from_raw_mode(metadata.st_mode) != FileType::RegularFile {
            return Err(CopyError);
        }
        let owned = copy.try_clone_to_owned().map_err(|_| CopyError)?;
        let mut file = File::from(owned);
        file.seek(SeekFrom::Start(0)).map_err(|_| CopyError)?;
        let mut hasher = Sha256::new();
        let mut buffer = [0_u8; CHUNK];
        let mut size = 0_u64;
        loop {
            let read = file.read(&mut buffer).map_err(|_| CopyError)?;
            if read == 0 {
                break;
            }
            hasher.update(&buffer[..read]);
            size = size
                .checked_add(u64::try_from(read).map_err(|_| CopyError)?)
                .ok_or(CopyError)?;
        }
        Ok(StoredCopy {
            owner: metadata.st_uid,
            mode: metadata.st_mode & 0o7777,
            size,
            digest: hasher.finalize().into(),
        })
    }
}

/// Evidence describing the broker copy, never the worker path.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct ArtifactProof {
    owner: u32,
    mode: u32,
    size: u64,
    digest: [u8; 32],
}

impl ArtifactProof {
    #[must_use]
    pub const fn owner(self) -> u32 {
        self.owner
    }
    #[must_use]
    pub const fn mode(self) -> u32 {
        self.mode
    }
    #[must_use]
    pub const fn size(self) -> u64 {
        self.size
    }
    #[must_use]
    pub const fn digest(self) -> [u8; 32] {
        self.digest
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct ClaimOutcome {
    proof: ArtifactProof,
    response: BrokerResponse,
}

impl ClaimOutcome {
    #[must_use]
    pub const fn proof(self) -> ArtifactProof {
        self.proof
    }
    #[must_use]
    pub const fn response(self) -> BrokerResponse {
        self.response
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub(crate) enum Stage {
    SourceOpened,
    SourceMeasured,
    CopyWritten,
}

enum Failure {
    Fault(ArtifactFault),
    CopyUnavailable,
}

impl From<ArtifactFault> for Failure {
    fn from(fault: ArtifactFault) -> Self {
        Self::Fault(fault)
    }
}

pub struct OutputBroker<Copies: CopyStore> {
    mount_root: PathBuf,
    worker: Principal,
    copies: Copies,
}

impl<Copies: CopyStore> OutputBroker<Copies> {
    #[must_use]
    pub const fn new(mount_root: PathBuf, worker: Principal, copies: Copies) -> Self {
        Self {
            mount_root,
            worker,
            copies,
        }
    }

    #[must_use]
    pub const fn copies(&self) -> &Copies {
        &self.copies
    }

    /// Verifies, copies and remeasures a terminal job's `output.bin`, persists
    /// the `Claimed` phase and only then returns the proof.
    ///
    /// # Errors
    ///
    /// Returns [`OutputError::Rejected`] for client-facing refusals without
    /// admission effect, [`OutputError::Quarantined`] after a discrepancy, and
    /// [`OutputError::Store`] for closed admission or journal failure.
    pub fn claim(
        &mut self,
        store: &mut BrokerStore,
        request: BrokerRequest,
        principal: Principal,
        boot_id: BootId,
        now_ms: u64,
    ) -> Result<ClaimOutcome, OutputError> {
        self.claim_observed(store, request, principal, boot_id, now_ms, &mut |_| {})
    }

    pub(crate) fn claim_observed(
        &mut self,
        store: &mut BrokerStore,
        request: BrokerRequest,
        principal: Principal,
        boot_id: BootId,
        now_ms: u64,
        observe: &mut dyn FnMut(Stage),
    ) -> Result<ClaimOutcome, OutputError> {
        if request.operation() != BrokerOperation::ClaimOutput {
            return Err(OutputError::Rejected(OutputRejection::WrongOperation));
        }
        let record = admit(store, request, principal, boot_id)?;
        match record.output_phase() {
            OutputPhase::None => {}
            OutputPhase::Claimed => {
                return Err(OutputError::Rejected(OutputRejection::AlreadyClaimed));
            }
            OutputPhase::Acked => {
                return Err(OutputError::Rejected(OutputRejection::AlreadyAcked));
            }
        }
        if record.revision() != request.revision() {
            return Err(OutputError::Rejected(OutputRejection::StaleRevision));
        }
        let proof = match self.verify_and_copy(record, request, observe) {
            Ok(proof) => proof,
            Err(Failure::CopyUnavailable) => return Err(OutputError::CopyUnavailable),
            Err(Failure::Fault(fault)) => {
                return Err(
                    match store.quarantine_and_latch(record.job_id(), record.revision(), now_ms) {
                        Ok(_) => OutputError::Quarantined(fault),
                        Err(error) => OutputError::Store(error),
                    },
                );
            }
        };
        let claimed = store
            .advance_output_phase(
                record.job_id(),
                record.revision(),
                principal,
                boot_id,
                OutputPhase::Claimed,
                now_ms,
            )
            .map_err(OutputError::Store)?;
        let response = response(BrokerResult::ArtifactReady, claimed)?;
        Ok(ClaimOutcome { proof, response })
    }

    /// Accepts the ACK of a claimed output; the job stays `Terminal`.
    ///
    /// # Errors
    ///
    /// Returns [`OutputError::Rejected`] for an ACK without claim, a repeated
    /// ACK, a stale revision or an authority mismatch, none of which change
    /// admission, and [`OutputError::Store`] for closed admission or journal
    /// failure.
    pub fn ack(
        &self,
        store: &mut BrokerStore,
        request: BrokerRequest,
        principal: Principal,
        boot_id: BootId,
        now_ms: u64,
    ) -> Result<BrokerResponse, OutputError> {
        if request.operation() != BrokerOperation::AckOutput {
            return Err(OutputError::Rejected(OutputRejection::WrongOperation));
        }
        let record = admit(store, request, principal, boot_id)?;
        match record.output_phase() {
            OutputPhase::None => {
                return Err(OutputError::Rejected(OutputRejection::NotClaimed));
            }
            OutputPhase::Claimed => {}
            OutputPhase::Acked => {
                return Err(OutputError::Rejected(OutputRejection::AlreadyAcked));
            }
        }
        if record.revision() != request.revision() {
            return Err(OutputError::Rejected(OutputRejection::StaleRevision));
        }
        let acked = store
            .advance_output_phase(
                record.job_id(),
                record.revision(),
                principal,
                boot_id,
                OutputPhase::Acked,
                now_ms,
            )
            .map_err(OutputError::Store)?;
        response(BrokerResult::AckAccepted, acked)
    }

    fn verify_and_copy(
        &mut self,
        record: JobRecord,
        request: BrokerRequest,
        observe: &mut dyn FnMut(Stage),
    ) -> Result<ArtifactProof, Failure> {
        let job_dir = self.open_job_directory(record.job_id())?;
        let uid = self.worker.uid();
        let (output, first) = open_worker_file(&job_dir, OUTPUT_NAME, uid)?;
        observe(Stage::SourceOpened);
        if size_of(&first) != Some(request.size()) {
            return Err(ArtifactFault::Size.into());
        }
        let mut output = File::from(output);
        let (length, digest) = measure(&mut output, request.size())?;
        if length != request.size() {
            return Err(ArtifactFault::Size.into());
        }
        if digest != request.digest() {
            return Err(ArtifactFault::Digest.into());
        }
        observe(Stage::SourceMeasured);
        open_worker_file(&job_dir, RESULT_NAME, uid)?;

        let destination = openat(
            self.copies.directory(),
            copy_name(record.job_id()).as_slice(),
            OFlags::RDWR | OFlags::CREATE | OFlags::EXCL | OFlags::NOFOLLOW | OFlags::CLOEXEC,
            Mode::from_bits_truncate(COPY_MODE),
        )
        .map_err(|_| Failure::CopyUnavailable)?;
        let mut destination = File::from(destination);
        check_fresh_copy(&fstat(&destination).map_err(|_| ArtifactFault::CopyIo)?)?;
        let (copied, copied_digest) = copy_exact(&mut output, &mut destination, request.size())?;
        if copied != length || copied_digest != digest {
            return Err(ArtifactFault::SourceChanged.into());
        }
        destination.sync_all().map_err(|_| ArtifactFault::CopyIo)?;
        fsync(self.copies.directory()).map_err(|_| ArtifactFault::CopyIo)?;
        observe(Stage::CopyWritten);
        let after = fstat(&output).map_err(|_| ArtifactFault::SourceUnavailable)?;
        if identity(&after) != identity(&first) {
            return Err(ArtifactFault::SourceChanged.into());
        }

        let (remeasured, remeasured_digest) = measure(&mut destination, request.size())?;
        let metadata = fstat(&destination).map_err(|_| ArtifactFault::CopyIo)?;
        if FileType::from_raw_mode(metadata.st_mode) != FileType::RegularFile {
            return Err(ArtifactFault::NotRegular.into());
        }
        let mode = metadata.st_mode & 0o7777;
        if mode != COPY_MODE {
            return Err(ArtifactFault::CopyMode.into());
        }
        if size_of(&metadata) != Some(length) || remeasured != length || remeasured_digest != digest
        {
            return Err(ArtifactFault::CopyMismatch.into());
        }
        let stored = self
            .copies
            .inspect(record.job_id(), destination.as_fd())
            .map_err(|CopyError| ArtifactFault::CopyIo)?;
        if stored.owner != COPY_OWNER {
            return Err(ArtifactFault::CopyOwner.into());
        }
        if stored.mode != mode {
            return Err(ArtifactFault::CopyMode.into());
        }
        if stored.size != remeasured || stored.digest != remeasured_digest {
            return Err(ArtifactFault::CopyMismatch.into());
        }
        Ok(ArtifactProof {
            owner: stored.owner,
            mode,
            size: remeasured,
            digest: remeasured_digest,
        })
    }

    fn open_job_directory(&self, job_id: JobId) -> Result<OwnedFd, ArtifactFault> {
        let root = open(&self.mount_root, directory_flags(), Mode::empty())
            .map_err(|_| ArtifactFault::SourceUnavailable)?;
        let hex = encode_job_hex(job_id);
        openat(&root, hex.as_slice(), directory_flags(), Mode::empty())
            .map_err(|_| ArtifactFault::SourceUnavailable)
    }
}

/// Raises the durable `AckLost` latch for a `Claimed` job whose client never
/// acknowledged. Boot reconcile applies the root-configured unacked TTL (D5)
/// for `Terminal` jobs whose terminate/unmount is proven; this helper remains
/// the explicit caller-supplied path. The job and its copy stay retained and
/// the gate survives restarts.
///
/// # Errors
///
/// Returns [`OutputError::Rejected`] for an unknown or not-`Claimed` job and
/// [`OutputError::Store`] if the latch cannot be persisted.
pub fn reconcile_lost_ack(store: &mut BrokerStore, job_id: JobId) -> Result<(), OutputError> {
    let record = store
        .record(job_id)
        .map_err(|_| OutputError::Rejected(OutputRejection::UnknownJob))?;
    if record.output_phase() != OutputPhase::Claimed {
        return Err(OutputError::Rejected(OutputRejection::NotClaimed));
    }
    store
        .block_durably(DurableBlockReason::AckLost, AdmissionBlock::AckLost)
        .map_err(OutputError::Store)
}

fn admit(
    store: &BrokerStore,
    request: BrokerRequest,
    principal: Principal,
    boot_id: BootId,
) -> Result<JobRecord, OutputError> {
    if store.admission_status() != AdmissionStatus::Open {
        return Err(OutputError::Store(StoreError::AdmissionClosed));
    }
    let job_id = JobId::create(request.job_id())
        .ok_or(OutputError::Rejected(OutputRejection::UnknownJob))?;
    let record = store
        .record(job_id)
        .map_err(|_| OutputError::Rejected(OutputRejection::UnknownJob))?;
    if record.principal() != principal || record.boot_id() != boot_id {
        return Err(OutputError::Rejected(OutputRejection::AuthorityDenied));
    }
    if record.state() != JobState::Terminal {
        return Err(OutputError::Rejected(OutputRejection::NotTerminal));
    }
    Ok(record)
}

fn response(result: BrokerResult, record: JobRecord) -> Result<BrokerResponse, OutputError> {
    BrokerResponse::create(result, record.job_id().bytes(), record.revision()).ok_or(
        OutputError::Store(StoreError::State(StateError::InvalidRevision)),
    )
}

const fn directory_flags() -> OFlags {
    OFlags::RDONLY
        .union(OFlags::DIRECTORY)
        .union(OFlags::NOFOLLOW)
        .union(OFlags::CLOEXEC)
}

fn open_worker_file(
    directory: &OwnedFd,
    name: &str,
    worker_uid: u32,
) -> Result<(OwnedFd, Stat), ArtifactFault> {
    let descriptor = openat(
        directory,
        name,
        OFlags::RDONLY | OFlags::NOFOLLOW | OFlags::NONBLOCK | OFlags::CLOEXEC,
        Mode::empty(),
    )
    .map_err(|_| ArtifactFault::SourceUnavailable)?;
    let metadata = fstat(&descriptor).map_err(|_| ArtifactFault::SourceUnavailable)?;
    if FileType::from_raw_mode(metadata.st_mode) != FileType::RegularFile {
        return Err(ArtifactFault::NotRegular);
    }
    if metadata.st_nlink != 1 {
        return Err(ArtifactFault::LinkCount);
    }
    if metadata.st_uid != worker_uid {
        return Err(ArtifactFault::Owner);
    }
    if metadata.st_mode & FORBIDDEN_SOURCE_MODE != 0 {
        return Err(ArtifactFault::Mode);
    }
    Ok((descriptor, metadata))
}

fn copy_name(job_id: JobId) -> Vec<u8> {
    let mut name = encode_job_hex(job_id).to_vec();
    name.extend_from_slice(COPY_SUFFIX);
    name
}

fn check_fresh_copy(metadata: &Stat) -> Result<(), ArtifactFault> {
    if FileType::from_raw_mode(metadata.st_mode) != FileType::RegularFile {
        return Err(ArtifactFault::NotRegular);
    }
    if metadata.st_nlink != 1 {
        return Err(ArtifactFault::LinkCount);
    }
    if metadata.st_mode & 0o7777 != COPY_MODE {
        return Err(ArtifactFault::CopyMode);
    }
    if metadata.st_size != 0 {
        return Err(ArtifactFault::CopyMismatch);
    }
    Ok(())
}

fn size_of(metadata: &Stat) -> Option<u64> {
    u64::try_from(metadata.st_size).ok()
}

fn identity(metadata: &Stat) -> (u64, u64, i64, u32, u32) {
    (
        metadata.st_dev,
        metadata.st_ino,
        metadata.st_size,
        metadata.st_uid,
        metadata.st_mode,
    )
}

/// Reads at most `expected + 1` bytes from the start of `file` so a growing or
/// oversized file is reported instead of exhausting memory or time.
fn measure(file: &mut File, expected: u64) -> Result<(u64, [u8; 32]), ArtifactFault> {
    file.seek(SeekFrom::Start(0))
        .map_err(|_| ArtifactFault::CopyIo)?;
    let mut limited = file.take(expected.saturating_add(1));
    let mut hasher = Sha256::new();
    let mut buffer = [0_u8; CHUNK];
    let mut total = 0_u64;
    loop {
        let read = limited
            .read(&mut buffer)
            .map_err(|_| ArtifactFault::SourceUnavailable)?;
        if read == 0 {
            break;
        }
        hasher.update(&buffer[..read]);
        total += read as u64;
    }
    Ok((total, hasher.finalize().into()))
}

fn copy_exact(
    source: &mut File,
    destination: &mut File,
    expected: u64,
) -> Result<(u64, [u8; 32]), ArtifactFault> {
    source
        .seek(SeekFrom::Start(0))
        .map_err(|_| ArtifactFault::CopyIo)?;
    let mut limited = source.take(expected.saturating_add(1));
    let mut hasher = Sha256::new();
    let mut buffer = [0_u8; CHUNK];
    let mut total = 0_u64;
    loop {
        let read = limited
            .read(&mut buffer)
            .map_err(|_| ArtifactFault::SourceUnavailable)?;
        if read == 0 {
            break;
        }
        hasher.update(&buffer[..read]);
        destination
            .write_all(&buffer[..read])
            .map_err(|_| ArtifactFault::CopyIo)?;
        total += read as u64;
    }
    Ok((total, hasher.finalize().into()))
}

#[cfg(test)]
mod tests {
    use std::fs;
    use std::os::unix::fs::{FileExt, PermissionsExt, symlink};
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicU64, Ordering};

    use super::*;
    use crate::budget::BudgetLimits;
    use crate::state::Reservation;

    static NEXT: AtomicU64 = AtomicU64::new(1);
    const NOW: u64 = 100;
    const CONTENT: &[u8] = b"verified worker output";

    #[test]
    fn claim_of_a_job_that_is_not_terminal_is_rejected_without_effect() {
        let world = World::new();
        let mut store = world.store();
        let allocated = store
            .allocate(
                [9; 16],
                world.principal(),
                BOOT,
                Reservation::create(100, 2, 1).expect("reservation"),
                1,
            )
            .expect("allocate");
        let request = BrokerRequest::create(
            BrokerOperation::ClaimOutput,
            allocated.job_id().bytes(),
            1,
            [0; 32],
            1,
        )
        .expect("request");
        let before = snapshot(&store);
        let mut broker = world.broker();
        assert_eq!(
            broker
                .claim(&mut store, request, world.principal(), boot(), NOW)
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::NotTerminal))
        );
        assert_untouched(&store, &before);
        assert_eq!(world.copy_names().len(), 0);
    }

    #[test]
    fn identity_mismatches_and_wrong_operations_are_rejected_without_effect() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let before = snapshot(&store);
        let mut broker = world.broker();

        let other_boot = BootId::create([0x55; 16]).expect("boot");
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    other_boot,
                    NOW
                )
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::AuthorityDenied))
        );
        let other_principal = Principal::create(world.owner + 1, 1000);
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    other_principal,
                    boot(),
                    NOW
                )
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::AuthorityDenied))
        );
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.ack(&staged),
                    world.principal(),
                    boot(),
                    NOW
                )
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::WrongOperation))
        );
        assert_eq!(
            broker.ack(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW
            ),
            Err(OutputError::Rejected(OutputRejection::WrongOperation))
        );
        let stale = BrokerRequest::create(
            BrokerOperation::ClaimOutput,
            staged.id.bytes(),
            staged.record.revision() - 1,
            digest(CONTENT),
            CONTENT.len() as u64,
        )
        .expect("request");
        assert_eq!(
            broker
                .claim(&mut store, stale, world.principal(), boot(), NOW)
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::StaleRevision))
        );
        let unknown =
            BrokerRequest::create(BrokerOperation::ClaimOutput, [0xee; 16], 1, [0; 32], 1)
                .expect("request");
        assert_eq!(
            broker
                .claim(&mut store, unknown, world.principal(), boot(), NOW)
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::UnknownJob))
        );
        assert_untouched(&store, &before);
        assert_eq!(world.copy_names().len(), 0);
    }

    #[test]
    fn claim_returns_a_proof_of_the_broker_copy_after_persisting_claimed() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let outcome = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        let proof = outcome.proof();
        assert_eq!(proof.owner(), 0);
        assert_eq!(proof.mode(), 0o444);
        assert_eq!(proof.size(), CONTENT.len() as u64);
        assert_eq!(proof.digest(), digest(CONTENT));
        assert_eq!(outcome.response().result(), BrokerResult::ArtifactReady);
        assert_eq!(outcome.response().revision(), staged.record.revision() + 1);

        let record = store.record(staged.id).expect("record");
        assert_eq!(record.state(), JobState::Terminal);
        assert_eq!(record.output_phase(), OutputPhase::Claimed);
        assert_eq!(store.admission_status(), AdmissionStatus::Open);

        let copy = world.copy_path(staged.id);
        assert_eq!(fs::read(&copy).expect("copy"), CONTENT);
        assert_eq!(
            fs::metadata(&copy).expect("metadata").permissions().mode() & 0o7777,
            0o444
        );
        assert_eq!(
            fs::read(staged.dir.join("output.bin")).expect("source"),
            CONTENT
        );
        drop(store);

        let mut reopened = world.pending();
        assert_eq!(
            reopened.finish_reconciliation(false),
            Ok(AdmissionStatus::Open)
        );
        assert_eq!(
            reopened.record(staged.id).expect("record").output_phase(),
            OutputPhase::Claimed
        );
    }

    #[test]
    fn second_claim_and_claim_after_ack_are_rejected_without_proof_or_admission_close() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let claimed = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        let revision = claimed.response().revision();
        let before = snapshot(&store);
        for stale in [staged.record.revision(), revision] {
            let repeated = world.claim_at(&staged, stale);
            assert_eq!(
                broker
                    .claim(&mut store, repeated, world.principal(), boot(), NOW)
                    .map(|_| ()),
                Err(OutputError::Rejected(OutputRejection::AlreadyClaimed))
            );
        }
        assert_untouched(&store, &before);

        let acked = broker
            .ack(
                &mut store,
                world.ack_at(&staged, revision),
                world.principal(),
                boot(),
                NOW + 1,
            )
            .expect("ack");
        let before = snapshot(&store);
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.claim_at(&staged, acked.revision()),
                    world.principal(),
                    boot(),
                    NOW + 2,
                )
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::AlreadyAcked))
        );
        assert_untouched(&store, &before);
    }

    #[test]
    fn ack_requires_a_claim_and_a_second_ack_is_rejected_even_after_reopen() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let before = snapshot(&store);
        assert_eq!(
            broker.ack(
                &mut store,
                world.ack(&staged),
                world.principal(),
                boot(),
                NOW
            ),
            Err(OutputError::Rejected(OutputRejection::NotClaimed))
        );
        assert_untouched(&store, &before);

        let claimed = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        let revision = claimed.response().revision();
        let before = snapshot(&store);
        assert_eq!(
            broker.ack(
                &mut store,
                world.ack_at(&staged, revision - 1),
                world.principal(),
                boot(),
                NOW,
            ),
            Err(OutputError::Rejected(OutputRejection::StaleRevision))
        );
        assert_eq!(
            broker.ack(
                &mut store,
                world.ack_at(&staged, revision),
                Principal::create(world.owner + 1, 1000),
                boot(),
                NOW,
            ),
            Err(OutputError::Rejected(OutputRejection::AuthorityDenied))
        );
        assert_untouched(&store, &before);

        let response = broker
            .ack(
                &mut store,
                world.ack_at(&staged, revision),
                world.principal(),
                boot(),
                NOW + 1,
            )
            .expect("ack");
        assert_eq!(response.result(), BrokerResult::AckAccepted);
        assert_eq!(response.revision(), revision + 1);
        let record = store.record(staged.id).expect("record");
        assert_eq!(record.state(), JobState::Terminal);
        assert_eq!(record.output_phase(), OutputPhase::Acked);
        drop(store);

        let mut reopened = world.pending();
        assert_eq!(
            reopened.finish_reconciliation(false),
            Ok(AdmissionStatus::Open)
        );
        let before = snapshot(&reopened);
        assert_eq!(
            broker.ack(
                &mut reopened,
                world.ack_at(&staged, response.revision()),
                world.principal(),
                boot(),
                NOW + 2,
            ),
            Err(OutputError::Rejected(OutputRejection::AlreadyAcked))
        );
        assert_untouched(&reopened, &before);
    }

    #[test]
    fn a_reopened_claimed_job_rejects_a_second_claim_and_still_accepts_its_ack() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let claimed = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        drop(store);
        let mut reopened = world.pending();
        assert_eq!(
            reopened.finish_reconciliation(false),
            Ok(AdmissionStatus::Open)
        );
        assert_eq!(
            broker
                .claim(
                    &mut reopened,
                    world.claim_at(&staged, claimed.response().revision()),
                    world.principal(),
                    boot(),
                    NOW + 1,
                )
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::AlreadyClaimed))
        );
        assert!(
            broker
                .ack(
                    &mut reopened,
                    world.ack_at(&staged, claimed.response().revision()),
                    world.principal(),
                    boot(),
                    NOW + 2,
                )
                .is_ok()
        );
    }

    #[test]
    fn artifact_discrepancies_quarantine_with_a_durable_latch_and_no_copy() {
        type Prepare = fn(&Staged);
        let cases: [(&str, Prepare, u32, ArtifactFault); 11] = [
            (
                "symlink",
                symlink_output,
                0,
                ArtifactFault::SourceUnavailable,
            ),
            ("hardlink", hardlink_output, 0, ArtifactFault::LinkCount),
            ("directory", directory_output, 0, ArtifactFault::NotRegular),
            ("other owner", noop, 1, ArtifactFault::Owner),
            ("group write", group_writable_output, 0, ArtifactFault::Mode),
            ("setuid", setuid_output, 0, ArtifactFault::Mode),
            ("truncated", truncated_output, 0, ArtifactFault::Size),
            (
                "wrong digest",
                other_content_output,
                0,
                ArtifactFault::Digest,
            ),
            (
                "missing result",
                remove_result,
                0,
                ArtifactFault::SourceUnavailable,
            ),
            (
                "result hardlink",
                hardlink_result,
                0,
                ArtifactFault::LinkCount,
            ),
            (
                "result group write",
                group_writable_result,
                0,
                ArtifactFault::Mode,
            ),
        ];
        for (label, prepare, worker_offset, fault) in cases {
            let world = World::new();
            let mut store = world.store();
            let staged = world.stage(&mut store, 1, CONTENT);
            prepare(&staged);
            let mut broker = OutputBroker::new(
                world.mounts.clone(),
                Principal::create(world.owner + worker_offset, 1000),
                world.copies(),
            );
            let result = broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW,
                )
                .map(|_| ());
            assert_eq!(result, Err(OutputError::Quarantined(fault)), "{label}");
            assert_quarantined(&world, store, &staged, label);
            assert_eq!(world.copy_names().len(), 0, "{label}");
        }
    }

    #[test]
    fn entry_replaced_after_the_first_fstat_does_not_change_what_is_claimed() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let outcome = broker
            .claim_observed(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
                &mut |stage| {
                    if stage == Stage::SourceOpened {
                        replace_output(&staged, b"substituted after fstat!");
                    }
                },
            )
            .expect("claim");
        assert_eq!(outcome.proof().digest(), digest(CONTENT));
        assert_eq!(fs::read(world.copy_path(staged.id)).expect("copy"), CONTENT);
    }

    #[test]
    fn source_replaced_after_the_digest_and_before_the_copy_still_copies_the_measured_inode() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let outcome = broker
            .claim_observed(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
                &mut |stage| {
                    if stage == Stage::SourceMeasured {
                        replace_output(&staged, b"substituted after digest");
                    }
                },
            )
            .expect("claim");
        assert_eq!(outcome.proof().digest(), digest(CONTENT));
        assert_eq!(fs::read(world.copy_path(staged.id)).expect("copy"), CONTENT);
    }

    #[test]
    fn source_changed_in_place_after_the_digest_quarantines() {
        for replacement in [
            b"verified worker outpuX".to_vec(),
            b"verified worker output plus growth".to_vec(),
        ] {
            let world = World::new();
            let mut store = world.store();
            let staged = world.stage(&mut store, 1, CONTENT);
            let mut broker = world.broker();
            let result = broker
                .claim_observed(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW,
                    &mut |stage| {
                        if stage == Stage::SourceMeasured {
                            fs::write(staged.dir.join("output.bin"), &replacement)
                                .expect("rewrite in place");
                        }
                    },
                )
                .map(|_| ());
            assert_eq!(
                result,
                Err(OutputError::Quarantined(ArtifactFault::SourceChanged))
            );
            assert_quarantined(&world, store, &staged, "in place");
        }
    }

    #[test]
    fn destination_path_replaced_before_remeasure_leaves_the_proof_on_the_measured_descriptor() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let copy = world.copy_path(staged.id);
        let outcome = broker
            .claim_observed(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
                &mut |stage| {
                    if stage == Stage::CopyWritten {
                        fs::remove_file(&copy).expect("unlink copy");
                        fs::write(&copy, b"someone else's bytes").expect("replacement");
                        fs::set_permissions(&copy, fs::Permissions::from_mode(0o444))
                            .expect("mode");
                    }
                },
            )
            .expect("claim");
        assert_eq!(outcome.proof().digest(), digest(CONTENT));
        assert_eq!(outcome.proof().size(), CONTENT.len() as u64);
    }

    #[test]
    fn short_or_divergent_copies_never_produce_a_proof() {
        type Tamper = fn(&Path);
        let cases: [(&str, Tamper, ArtifactFault); 3] = [
            ("short copy", shorten_copy, ArtifactFault::CopyMismatch),
            (
                "divergent digest",
                corrupt_copy,
                ArtifactFault::CopyMismatch,
            ),
            ("mode drift", loosen_copy_mode, ArtifactFault::CopyMode),
        ];
        for (label, tamper, fault) in cases {
            let world = World::new();
            let mut store = world.store();
            let staged = world.stage(&mut store, 1, CONTENT);
            let mut broker = world.broker();
            let copy = world.copy_path(staged.id);
            let result = broker
                .claim_observed(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW,
                    &mut |stage| {
                        if stage == Stage::CopyWritten {
                            tamper(&copy);
                        }
                    },
                )
                .map(|_| ());
            assert_eq!(result, Err(OutputError::Quarantined(fault)), "{label}");
            assert_quarantined(&world, store, &staged, label);
            assert!(copy.exists(), "{label}: evidence retained");
        }
    }

    #[test]
    fn a_port_that_attests_another_owner_mode_size_or_digest_is_quarantined() {
        let cases: [(&str, Report, ArtifactFault); 4] = [
            (
                "owner",
                Report {
                    owner: Some(1000),
                    ..Report::default()
                },
                ArtifactFault::CopyOwner,
            ),
            (
                "mode",
                Report {
                    mode: Some(0o644),
                    ..Report::default()
                },
                ArtifactFault::CopyMode,
            ),
            (
                "size",
                Report {
                    size: Some(1),
                    ..Report::default()
                },
                ArtifactFault::CopyMismatch,
            ),
            (
                "digest",
                Report {
                    digest: Some([7; 32]),
                    ..Report::default()
                },
                ArtifactFault::CopyMismatch,
            ),
        ];
        for (label, report, fault) in cases {
            let world = World::new();
            let mut store = world.store();
            let staged = world.stage(&mut store, 1, CONTENT);
            let mut copies = world.copies();
            copies.report = report;
            let mut broker = OutputBroker::new(world.mounts.clone(), world.principal(), copies);
            let result = broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW,
                )
                .map(|_| ());
            assert_eq!(result, Err(OutputError::Quarantined(fault)), "{label}");
            assert_quarantined(&world, store, &staged, label);
        }
    }

    #[test]
    fn a_port_that_cannot_inspect_the_copy_quarantines() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut copies = world.copies();
        copies.fail_inspect = true;
        let mut broker = OutputBroker::new(world.mounts.clone(), world.principal(), copies);
        let result = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .map(|_| ());
        assert_eq!(result, Err(OutputError::Quarantined(ArtifactFault::CopyIo)));
        assert_quarantined(&world, store, &staged, "inspect");
    }

    #[test]
    fn a_copy_directory_that_cannot_create_the_copy_changes_nothing() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let copies = world.copies();
        fs::remove_dir_all(&world.copies).expect("remove copy directory");
        let mut broker = OutputBroker::new(world.mounts.clone(), world.principal(), copies);
        let before = snapshot(&store);
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW
                )
                .map(|_| ()),
            Err(OutputError::CopyUnavailable)
        );
        assert_untouched(&store, &before);
    }

    #[test]
    fn a_symlink_at_the_copy_name_is_never_followed() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let target = world.base.join("victim");
        fs::write(&target, b"victim").expect("victim");
        symlink(&target, world.copy_path(staged.id)).expect("symlink");
        let mut broker = world.broker();
        let before = snapshot(&store);
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW
                )
                .map(|_| ()),
            Err(OutputError::CopyUnavailable)
        );
        assert_untouched(&store, &before);
        assert_eq!(fs::read(&target).expect("victim"), b"victim");
    }

    #[test]
    fn a_fresh_copy_must_be_an_empty_single_link_regular_0444_file() {
        let world = World::new();
        let stat = |path: &Path| {
            let file = File::open(path).expect("open");
            fstat(&file).expect("fstat")
        };
        let fresh = world.base.join("fresh");
        fs::write(&fresh, b"").expect("fresh");
        fs::set_permissions(&fresh, fs::Permissions::from_mode(0o444)).expect("mode");
        assert_eq!(check_fresh_copy(&stat(&fresh)), Ok(()));

        let writable = world.base.join("writable");
        fs::write(&writable, b"").expect("writable");
        fs::set_permissions(&writable, fs::Permissions::from_mode(0o644)).expect("mode");
        assert_eq!(
            check_fresh_copy(&stat(&writable)),
            Err(ArtifactFault::CopyMode)
        );

        let used = world.base.join("used");
        fs::write(&used, b"x").expect("used");
        fs::set_permissions(&used, fs::Permissions::from_mode(0o444)).expect("mode");
        assert_eq!(
            check_fresh_copy(&stat(&used)),
            Err(ArtifactFault::CopyMismatch)
        );

        fs::hard_link(&fresh, world.base.join("alias")).expect("link");
        assert_eq!(
            check_fresh_copy(&stat(&fresh)),
            Err(ArtifactFault::LinkCount)
        );
        assert_eq!(
            check_fresh_copy(&stat(&world.base)),
            Err(ArtifactFault::NotRegular)
        );
    }

    #[test]
    fn an_existing_copy_name_is_never_overwritten() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        fs::write(world.copy_path(staged.id), b"pre-existing evidence").expect("seed");
        let mut broker = world.broker();
        let before = snapshot(&store);
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW
                )
                .map(|_| ()),
            Err(OutputError::CopyUnavailable)
        );
        assert_untouched(&store, &before);
        assert_eq!(
            fs::read(world.copy_path(staged.id)).expect("seed"),
            b"pre-existing evidence"
        );
    }

    #[test]
    fn result_bin_is_checked_as_a_file_but_not_against_the_request_size_or_digest() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        fs::write(
            staged.dir.join("result.bin"),
            b"a much longer and different result",
        )
        .expect("result");
        let mut broker = world.broker();
        let outcome = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        assert_eq!(outcome.proof().digest(), digest(CONTENT));
    }

    #[test]
    fn failing_to_persist_claimed_withholds_the_proof_closes_admission_and_keeps_the_copy() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        store.fail_next_persist_after_rename();
        let result = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .map(|_| ());
        assert!(matches!(
            result,
            Err(OutputError::Store(StoreError::Journal(_)))
        ));
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::JournalFailure)
        );
        assert_eq!(fs::read(world.copy_path(staged.id)).expect("copy"), CONTENT);
        assert_eq!(
            broker
                .claim(
                    &mut store,
                    world.claim(&staged),
                    world.principal(),
                    boot(),
                    NOW
                )
                .map(|_| ()),
            Err(OutputError::Store(StoreError::AdmissionClosed))
        );
        drop(store);

        let mut reopened = world.pending();
        assert_eq!(
            reopened.finish_reconciliation(false),
            Ok(AdmissionStatus::Open)
        );
        let record = reopened.record(staged.id).expect("record");
        assert_eq!(record.output_phase(), OutputPhase::Claimed);
        assert_eq!(
            broker
                .claim(
                    &mut reopened,
                    world.claim_at(&staged, record.revision()),
                    world.principal(),
                    boot(),
                    NOW,
                )
                .map(|_| ()),
            Err(OutputError::Rejected(OutputRejection::AlreadyClaimed))
        );
    }

    #[test]
    fn failing_to_persist_acked_closes_admission() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let claimed = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        store.fail_next_persist_after_rename();
        let result = broker.ack(
            &mut store,
            world.ack_at(&staged, claimed.response().revision()),
            world.principal(),
            boot(),
            NOW,
        );
        assert!(matches!(
            result,
            Err(OutputError::Store(StoreError::Journal(_)))
        ));
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::JournalFailure)
        );
    }

    #[test]
    fn lost_ack_retains_the_job_and_closes_admission_durably() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        assert_eq!(
            reconcile_lost_ack(&mut store, staged.id),
            Err(OutputError::Rejected(OutputRejection::NotClaimed))
        );
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
        assert_eq!(store.durable_block(), None);
        broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        assert_eq!(reconcile_lost_ack(&mut store, staged.id), Ok(()));
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::AckLost)
        );
        assert_eq!(store.durable_block(), Some(DurableBlockReason::AckLost));
        let record = store.record(staged.id).expect("record");
        assert_eq!(record.state(), JobState::Terminal);
        assert_eq!(record.output_phase(), OutputPhase::Claimed);
        assert_eq!(
            broker.ack(
                &mut store,
                world.ack_at(&staged, record.revision()),
                world.principal(),
                boot(),
                NOW,
            ),
            Err(OutputError::Store(StoreError::AdmissionClosed))
        );
        drop(store);

        let mut reopened = world.pending();
        assert_eq!(
            reopened.finish_reconciliation(false),
            Ok(AdmissionStatus::Blocked(AdmissionBlock::AckLost))
        );
        assert_eq!(reopened.durable_block(), Some(DurableBlockReason::AckLost));
        assert_eq!(
            reopened.record(staged.id).expect("record").output_phase(),
            OutputPhase::Claimed
        );
        assert_eq!(fs::read(world.copy_path(staged.id)).expect("copy"), CONTENT);
        assert_eq!(
            fs::read(staged.dir.join("output.bin")).expect("source"),
            CONTENT
        );
    }

    #[test]
    fn lost_ack_is_not_available_for_unknown_acked_or_already_quarantined_jobs() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let unknown = JobId::create([0xdd; 16]).expect("job id");
        assert_eq!(
            reconcile_lost_ack(&mut store, unknown),
            Err(OutputError::Rejected(OutputRejection::UnknownJob))
        );
        let claimed = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        broker
            .ack(
                &mut store,
                world.ack_at(&staged, claimed.response().revision()),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("ack");
        assert_eq!(
            reconcile_lost_ack(&mut store, staged.id),
            Err(OutputError::Rejected(OutputRejection::NotClaimed))
        );
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
    }

    #[test]
    fn handlers_never_delete_evidence_without_an_ack() {
        let world = World::new();
        let mut store = world.store();
        let staged = world.stage(&mut store, 1, CONTENT);
        let mut broker = world.broker();
        let claimed = broker
            .claim(
                &mut store,
                world.claim(&staged),
                world.principal(),
                boot(),
                NOW,
            )
            .expect("claim");
        let _ = broker.claim(
            &mut store,
            world.claim(&staged),
            world.principal(),
            boot(),
            NOW,
        );
        assert_eq!(
            fs::read(staged.dir.join("output.bin")).expect("output"),
            CONTENT
        );
        assert!(staged.dir.join("result.bin").exists());
        assert_eq!(world.copy_names().len(), 1);
        let _ = reconcile_lost_ack(&mut store, staged.id);
        assert_eq!(
            fs::read(staged.dir.join("output.bin")).expect("output"),
            CONTENT
        );
        assert_eq!(world.copy_names().len(), 1);
        assert_eq!(claimed.response().result(), BrokerResult::ArtifactReady);
    }

    #[test]
    fn rejections_map_to_closed_wire_results() {
        assert_eq!(
            OutputError::Rejected(OutputRejection::StaleRevision).result(),
            BrokerResult::StaleRevision
        );
        assert_eq!(
            OutputError::Rejected(OutputRejection::AuthorityDenied).result(),
            BrokerResult::PeerDenied
        );
        for error in [
            OutputError::Rejected(OutputRejection::AlreadyClaimed),
            OutputError::Quarantined(ArtifactFault::Digest),
            OutputError::CopyUnavailable,
            OutputError::Store(StoreError::AdmissionClosed),
        ] {
            assert_eq!(error.result(), BrokerResult::Rejected);
        }
    }

    const BOOT: [u8; 16] = [0x42; 16];

    fn boot() -> BootId {
        BootId::create(BOOT).expect("boot")
    }

    fn digest(bytes: &[u8]) -> [u8; 32] {
        Sha256::digest(bytes).into()
    }

    fn snapshot(store: &BrokerStore) -> Vec<JobRecord> {
        store.records().collect()
    }

    fn assert_untouched(store: &BrokerStore, before: &[JobRecord]) {
        assert_eq!(snapshot(store), before);
        assert_eq!(store.admission_status(), AdmissionStatus::Open);
        assert_eq!(store.durable_block(), None);
    }

    fn assert_quarantined(world: &World, store: BrokerStore, staged: &Staged, label: &str) {
        let record = store.record(staged.id).expect("record");
        assert_eq!(record.state(), JobState::Quarantined, "{label}");
        assert_eq!(record.output_phase(), OutputPhase::None, "{label}");
        assert_eq!(
            store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch),
            "{label}"
        );
        assert_eq!(
            store.durable_block(),
            Some(DurableBlockReason::ReconciliationMismatch),
            "{label}"
        );
        drop(store);
        let mut reopened = world.pending();
        assert_eq!(
            reopened.finish_reconciliation(false),
            Ok(AdmissionStatus::Blocked(
                AdmissionBlock::ReconciliationMismatch
            )),
            "{label}"
        );
        assert_eq!(
            reopened.record(staged.id).expect("record").state(),
            JobState::Quarantined,
            "{label}"
        );
    }

    struct Staged {
        id: JobId,
        record: JobRecord,
        dir: PathBuf,
    }

    struct World {
        base: PathBuf,
        journal: PathBuf,
        mounts: PathBuf,
        copies: PathBuf,
        owner: u32,
    }

    impl World {
        fn new() -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let base = std::env::temp_dir().join(format!(
                "storecore-media-broker-output-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&base).expect("base");
            let make = |name: &str| {
                let path = base.join(name);
                fs::create_dir(&path).expect("directory");
                fs::set_permissions(&path, fs::Permissions::from_mode(0o700)).expect("mode");
                path
            };
            let journal = make("journal");
            let mounts = make("mounts");
            let copies = make("copies");
            fs::set_permissions(&base, fs::Permissions::from_mode(0o700)).expect("mode");
            Self {
                base,
                journal,
                mounts,
                copies,
                owner: rustix::process::geteuid().as_raw(),
            }
        }

        const fn principal(&self) -> Principal {
            Principal::create(self.owner, 1000)
        }

        fn limits() -> BudgetLimits {
            BudgetLimits::create(4, 4, 1000, 100, 1000, 100).expect("limits")
        }

        fn pending(&self) -> BrokerStore {
            BrokerStore::open(&self.journal, self.owner, Self::limits()).expect("store")
        }

        fn store(&self) -> BrokerStore {
            let mut store = self.pending();
            assert_eq!(
                store.finish_reconciliation(false),
                Ok(AdmissionStatus::Open)
            );
            store
        }

        fn copies(&self) -> FakeCopies {
            let directory = open(&self.copies, directory_flags(), Mode::empty()).expect("copies");
            FakeCopies {
                directory,
                report: Report::default(),
                fail_inspect: false,
            }
        }

        fn broker(&self) -> OutputBroker<FakeCopies> {
            OutputBroker::new(self.mounts.clone(), self.principal(), self.copies())
        }

        fn copy_path(&self, id: JobId) -> PathBuf {
            self.copies.join(copy_file_name(id))
        }

        fn copy_names(&self) -> Vec<String> {
            fs::read_dir(&self.copies)
                .expect("copies")
                .map(|entry| {
                    entry
                        .expect("entry")
                        .file_name()
                        .to_string_lossy()
                        .into_owned()
                })
                .collect()
        }

        fn stage(&self, store: &mut BrokerStore, seed: u8, content: &[u8]) -> Staged {
            let allocated = store
                .allocate(
                    [seed; 16],
                    self.principal(),
                    BOOT,
                    Reservation::create(100, 2, 1).expect("reservation"),
                    1,
                )
                .expect("allocate");
            let mut record = allocated;
            for (revision, state) in [
                (1, JobState::InputSealed),
                (2, JobState::Starting),
                (3, JobState::Running),
                (4, JobState::Terminal),
            ] {
                record = store
                    .transition(
                        allocated.job_id(),
                        revision,
                        self.principal(),
                        boot(),
                        state,
                        1 + revision,
                    )
                    .expect("transition");
            }
            let id = allocated.job_id();
            let dir = self
                .mounts
                .join(String::from_utf8(encode_job_hex(id).to_vec()).expect("hex"));
            fs::create_dir(&dir).expect("job dir");
            fs::set_permissions(&dir, fs::Permissions::from_mode(0o700)).expect("mode");
            for (name, bytes) in [
                ("output.bin", content),
                ("result.bin", b"result".as_slice()),
            ] {
                fs::write(dir.join(name), bytes).expect("write");
                fs::set_permissions(dir.join(name), fs::Permissions::from_mode(0o644))
                    .expect("mode");
            }
            Staged { id, record, dir }
        }

        fn claim(&self, staged: &Staged) -> BrokerRequest {
            self.claim_at(staged, staged.record.revision())
        }

        #[allow(clippy::unused_self)]
        fn claim_at(&self, staged: &Staged, revision: u64) -> BrokerRequest {
            request(BrokerOperation::ClaimOutput, staged, revision)
        }

        fn ack(&self, staged: &Staged) -> BrokerRequest {
            self.ack_at(staged, staged.record.revision())
        }

        #[allow(clippy::unused_self)]
        fn ack_at(&self, staged: &Staged, revision: u64) -> BrokerRequest {
            request(BrokerOperation::AckOutput, staged, revision)
        }
    }

    impl Drop for World {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.base);
        }
    }

    fn request(operation: BrokerOperation, staged: &Staged, revision: u64) -> BrokerRequest {
        BrokerRequest::create(
            operation,
            staged.id.bytes(),
            revision,
            digest(CONTENT),
            CONTENT.len() as u64,
        )
        .expect("request")
    }

    fn noop(_: &Staged) {}

    fn symlink_output(staged: &Staged) {
        let target = staged.dir.join("target.bin");
        fs::write(&target, CONTENT).expect("target");
        fs::remove_file(staged.dir.join("output.bin")).expect("remove");
        symlink(&target, staged.dir.join("output.bin")).expect("symlink");
    }

    fn hardlink_output(staged: &Staged) {
        fs::hard_link(staged.dir.join("output.bin"), staged.dir.join("alias.bin")).expect("link");
    }

    fn directory_output(staged: &Staged) {
        fs::remove_file(staged.dir.join("output.bin")).expect("remove");
        fs::create_dir(staged.dir.join("output.bin")).expect("directory");
    }

    fn group_writable_output(staged: &Staged) {
        fs::set_permissions(
            staged.dir.join("output.bin"),
            fs::Permissions::from_mode(0o664),
        )
        .expect("mode");
    }

    fn setuid_output(staged: &Staged) {
        fs::set_permissions(
            staged.dir.join("output.bin"),
            fs::Permissions::from_mode(0o4644),
        )
        .expect("mode");
    }

    fn truncated_output(staged: &Staged) {
        fs::write(staged.dir.join("output.bin"), &CONTENT[..4]).expect("truncate");
    }

    fn other_content_output(staged: &Staged) {
        fs::write(staged.dir.join("output.bin"), vec![b'x'; CONTENT.len()]).expect("rewrite");
    }

    fn remove_result(staged: &Staged) {
        fs::remove_file(staged.dir.join("result.bin")).expect("remove");
    }

    fn hardlink_result(staged: &Staged) {
        fs::hard_link(staged.dir.join("result.bin"), staged.dir.join("alias.bin")).expect("link");
    }

    fn group_writable_result(staged: &Staged) {
        fs::set_permissions(
            staged.dir.join("result.bin"),
            fs::Permissions::from_mode(0o666),
        )
        .expect("mode");
    }

    fn replace_output(staged: &Staged, bytes: &[u8]) {
        let replacement = staged.dir.join("replacement.bin");
        fs::write(&replacement, bytes).expect("replacement");
        fs::set_permissions(&replacement, fs::Permissions::from_mode(0o644)).expect("mode");
        fs::rename(&replacement, staged.dir.join("output.bin")).expect("rename over");
    }

    fn shorten_copy(path: &Path) {
        with_writable(path, |file| file.set_len(3).expect("truncate"));
    }

    fn corrupt_copy(path: &Path) {
        with_writable(path, |file| file.write_all_at(b"Z", 0).expect("overwrite"));
    }

    fn loosen_copy_mode(path: &Path) {
        fs::set_permissions(path, fs::Permissions::from_mode(0o644)).expect("mode");
    }

    fn with_writable(path: &Path, edit: impl FnOnce(&File)) {
        fs::set_permissions(path, fs::Permissions::from_mode(0o644)).expect("writable");
        let file = fs::OpenOptions::new().write(true).open(path).expect("open");
        edit(&file);
        file.sync_all().expect("sync");
        fs::set_permissions(path, fs::Permissions::from_mode(0o444)).expect("read only");
    }

    fn copy_file_name(id: JobId) -> String {
        format!(
            "{}.out",
            String::from_utf8(encode_job_hex(id).to_vec()).expect("hex")
        )
    }

    #[derive(Clone, Copy, Debug, Default)]
    struct Report {
        owner: Option<u32>,
        mode: Option<u32>,
        size: Option<u64>,
        digest: Option<[u8; 32]>,
    }

    struct FakeCopies {
        directory: OwnedFd,
        report: Report,
        fail_inspect: bool,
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
            if self.fail_inspect {
                return Err(CopyError);
            }
            let file = File::from(copy.try_clone_to_owned().map_err(|_| CopyError)?);
            let size = file.metadata().map_err(|_| CopyError)?.len();
            let mut bytes = vec![0_u8; usize::try_from(size).map_err(|_| CopyError)?];
            file.read_exact_at(&mut bytes, 0).map_err(|_| CopyError)?;
            Ok(StoredCopy {
                owner: self.report.owner.unwrap_or(COPY_OWNER),
                mode: self.report.mode.unwrap_or(COPY_MODE),
                size: self.report.size.unwrap_or(size),
                digest: self.report.digest.unwrap_or_else(|| digest(&bytes)),
            })
        }
    }
}
