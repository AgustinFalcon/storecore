use crate::cleanup::CleanupAbsenceProof;
use crate::protocol::MAX_REVISION;

#[derive(Clone, Copy, Debug, Eq, Ord, PartialEq, PartialOrd)]
pub struct JobId([u8; 16]);

impl JobId {
    #[must_use]
    pub fn create(value: [u8; 16]) -> Option<Self> {
        if value == [0; 16] {
            None
        } else {
            Some(Self(value))
        }
    }

    #[must_use]
    pub const fn bytes(self) -> [u8; 16] {
        self.0
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Principal {
    uid: u32,
    gid: u32,
}

impl Principal {
    #[must_use]
    pub const fn create(uid: u32, gid: u32) -> Self {
        Self { uid, gid }
    }

    #[must_use]
    pub const fn uid(self) -> u32 {
        self.uid
    }

    #[must_use]
    pub const fn gid(self) -> u32 {
        self.gid
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct BootId([u8; 16]);

impl BootId {
    #[must_use]
    pub fn create(value: [u8; 16]) -> Option<Self> {
        if value == [0; 16] {
            None
        } else {
            Some(Self(value))
        }
    }

    #[must_use]
    pub const fn bytes(self) -> [u8; 16] {
        self.0
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Reservation {
    bytes: u64,
    inodes: u64,
    mounts: u32,
}

impl Reservation {
    #[must_use]
    pub const fn create(bytes: u64, inodes: u64, mounts: u32) -> Option<Self> {
        if bytes == 0 || inodes == 0 || mounts == 0 {
            None
        } else {
            Some(Self {
                bytes,
                inodes,
                mounts,
            })
        }
    }

    #[must_use]
    pub const fn bytes(self) -> u64 {
        self.bytes
    }

    #[must_use]
    pub const fn inodes(self) -> u64 {
        self.inodes
    }

    #[must_use]
    pub const fn mounts(self) -> u32 {
        self.mounts
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum JobState {
    Allocated,
    InputSealed,
    Starting,
    Running,
    Terminating,
    Terminal,
    Released,
    Quarantined,
    Unknown,
}

impl JobState {
    #[must_use]
    pub const fn from_wire(value: u8) -> Self {
        match value {
            1 => Self::Allocated,
            2 => Self::InputSealed,
            3 => Self::Starting,
            4 => Self::Running,
            5 => Self::Terminating,
            6 => Self::Terminal,
            7 => Self::Quarantined,
            8 => Self::Released,
            _ => Self::Unknown,
        }
    }

    #[must_use]
    pub(crate) const fn to_wire(self) -> u8 {
        match self {
            Self::Allocated => 1,
            Self::InputSealed => 2,
            Self::Starting => 3,
            Self::Running => 4,
            Self::Terminating => 5,
            Self::Terminal => 6,
            Self::Quarantined => 7,
            Self::Released => 8,
            Self::Unknown => 0,
        }
    }

    #[must_use]
    pub fn allows(self, next: Self) -> bool {
        if matches!(next, Self::Unknown) || self == next {
            return false;
        }
        if matches!(next, Self::Quarantined) {
            return !matches!(self, Self::Unknown | Self::Quarantined);
        }
        matches!(
            (self, next),
            (Self::Allocated, Self::InputSealed)
                | (Self::InputSealed, Self::Starting)
                | (
                    Self::Starting,
                    Self::Running | Self::Terminating | Self::Terminal
                )
                | (Self::Running, Self::Terminating | Self::Terminal)
                | (Self::Terminating, Self::Terminal)
        )
    }

    #[must_use]
    pub const fn expects_runtime(self) -> bool {
        matches!(self, Self::Starting | Self::Running | Self::Terminating)
    }
}

/// Durable claim/ACK progress of a `Terminal` job's output. Monotonic:
/// `None -> Claimed -> Acked`. It is not a [`JobState`]; the job stays
/// `Terminal` while the phase advances.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum OutputPhase {
    None,
    Claimed,
    Acked,
}

impl OutputPhase {
    #[must_use]
    pub const fn from_wire(value: u8) -> Option<Self> {
        match value {
            0 => Some(Self::None),
            1 => Some(Self::Claimed),
            2 => Some(Self::Acked),
            _ => Option::None,
        }
    }

    #[must_use]
    pub(crate) const fn to_wire(self) -> u8 {
        match self {
            Self::None => 0,
            Self::Claimed => 1,
            Self::Acked => 2,
        }
    }

    const fn successor(self) -> Option<Self> {
        match self {
            Self::None => Some(Self::Claimed),
            Self::Claimed => Some(Self::Acked),
            Self::Acked => Option::None,
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum StateError {
    InvalidJobId,
    InvalidBootId,
    InvalidReservation,
    InvalidRevision,
    InvalidTimestamp,
    UnknownState,
    StaleRevision,
    RevisionExhausted,
    InvalidTransition,
    InvalidCleanupProof,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct JobRecord {
    job_id: JobId,
    revision: u64,
    state: JobState,
    principal: Principal,
    boot_id: BootId,
    reservation: Reservation,
    created_at_ms: u64,
    updated_at_ms: u64,
    output_phase: OutputPhase,
}

impl JobRecord {
    /// Restores a validated record from the durable journal boundary.
    ///
    /// # Errors
    ///
    /// Returns a closed [`StateError`] for every invalid or unknown field.
    pub fn restore(fields: JobRecordFields) -> Result<Self, StateError> {
        let job_id = JobId::create(fields.job_id).ok_or(StateError::InvalidJobId)?;
        let boot_id = BootId::create(fields.boot_id).ok_or(StateError::InvalidBootId)?;
        let reservation = Reservation::create(fields.bytes, fields.inodes, fields.mounts)
            .ok_or(StateError::InvalidReservation)?;
        if fields.revision == 0 || fields.revision > MAX_REVISION {
            return Err(StateError::InvalidRevision);
        }
        if fields.state == JobState::Unknown {
            return Err(StateError::UnknownState);
        }
        if fields.created_at_ms == 0 || fields.updated_at_ms < fields.created_at_ms {
            return Err(StateError::InvalidTimestamp);
        }
        if fields.output_phase != OutputPhase::None
            && !matches!(
                fields.state,
                JobState::Terminal | JobState::Released | JobState::Quarantined
            )
        {
            return Err(StateError::InvalidTransition);
        }
        if fields.state == JobState::Released && fields.output_phase != OutputPhase::Acked {
            return Err(StateError::InvalidTransition);
        }
        Ok(Self {
            job_id,
            revision: fields.revision,
            state: fields.state,
            principal: fields.principal,
            boot_id,
            reservation,
            created_at_ms: fields.created_at_ms,
            updated_at_ms: fields.updated_at_ms,
            output_phase: fields.output_phase,
        })
    }

    /// Creates the first monotonic state of a broker job.
    ///
    /// # Errors
    ///
    /// Returns a closed [`StateError`] when any durable identity or reservation
    /// field is invalid.
    pub fn allocate(
        job_id: [u8; 16],
        principal: Principal,
        boot_id: [u8; 16],
        reservation: Reservation,
        now_ms: u64,
    ) -> Result<Self, StateError> {
        Self::restore(JobRecordFields {
            job_id,
            revision: 1,
            state: JobState::Allocated,
            principal,
            boot_id,
            bytes: reservation.bytes(),
            inodes: reservation.inodes(),
            mounts: reservation.mounts(),
            created_at_ms: now_ms,
            updated_at_ms: now_ms,
            output_phase: OutputPhase::None,
        })
    }

    /// Applies one compare-and-set state transition.
    ///
    /// # Errors
    ///
    /// Returns a closed [`StateError`] for a stale revision, invalid edge,
    /// exhausted revision or invalid timestamp.
    pub fn transition(
        self,
        expected_revision: u64,
        next: JobState,
        now_ms: u64,
    ) -> Result<Self, StateError> {
        if self.revision != expected_revision {
            return Err(StateError::StaleRevision);
        }
        if self.revision == MAX_REVISION {
            return Err(StateError::RevisionExhausted);
        }
        if !self.state.allows(next) {
            return Err(StateError::InvalidTransition);
        }
        if now_ms < self.updated_at_ms {
            return Err(StateError::InvalidTimestamp);
        }
        Ok(Self {
            revision: self.revision + 1,
            state: next,
            updated_at_ms: now_ms,
            ..self
        })
    }

    /// Advances to the budget-free state using a cleanup-built absence proof.
    ///
    /// # Errors
    ///
    /// Returns a closed [`StateError`] unless the record is `Terminal` with
    /// durable `OutputPhase::Acked` and proof for the same job/revision, or for
    /// an exhausted revision or invalid clock.
    ///
    /// Releasing without a cleanup-built proof must not compile:
    ///
    /// ```compile_fail
    /// use storecore_media_broker::state::JobRecord;
    /// fn release_without_cleanup(record: JobRecord) {
    ///     let revision = record.revision();
    ///     let _ = record.release(revision, 0);
    /// }
    /// ```
    ///
    /// A proof is consumed and cannot be reused after a CAS attempt:
    ///
    /// ```compile_fail
    /// use storecore_media_broker::{cleanup::CleanupAbsenceProof, state::JobRecord};
    /// fn reuse(record: JobRecord, proof: CleanupAbsenceProof) {
    ///     let _ = record.release(proof, 1);
    ///     let _ = record.release(proof, 2);
    /// }
    /// ```
    pub fn release(self, proof: CleanupAbsenceProof, now_ms: u64) -> Result<Self, StateError> {
        let (job_id, revision) = proof.into_identity();
        if self.job_id != job_id {
            return Err(StateError::InvalidCleanupProof);
        }
        if self.revision != revision {
            return Err(StateError::StaleRevision);
        }
        if self.revision == MAX_REVISION {
            return Err(StateError::RevisionExhausted);
        }
        if self.state != JobState::Terminal || self.output_phase != OutputPhase::Acked {
            return Err(StateError::InvalidTransition);
        }
        if now_ms < self.updated_at_ms {
            return Err(StateError::InvalidTimestamp);
        }
        Ok(Self {
            revision: self.revision + 1,
            state: JobState::Released,
            updated_at_ms: now_ms,
            ..self
        })
    }

    /// Applies one compare-and-set output-phase advance. The job stays
    /// `Terminal`; the revision grows by one and identity is preserved.
    ///
    /// # Errors
    ///
    /// Returns a closed [`StateError`] for a stale revision, a job that is not
    /// `Terminal`, a phase that is not the exact successor, an exhausted
    /// revision or an invalid timestamp.
    pub fn advance_output_phase(
        self,
        expected_revision: u64,
        next: OutputPhase,
        now_ms: u64,
    ) -> Result<Self, StateError> {
        if self.revision != expected_revision {
            return Err(StateError::StaleRevision);
        }
        if self.revision == MAX_REVISION {
            return Err(StateError::RevisionExhausted);
        }
        if self.state != JobState::Terminal || self.output_phase.successor() != Some(next) {
            return Err(StateError::InvalidTransition);
        }
        if now_ms < self.updated_at_ms {
            return Err(StateError::InvalidTimestamp);
        }
        Ok(Self {
            revision: self.revision + 1,
            updated_at_ms: now_ms,
            output_phase: next,
            ..self
        })
    }

    #[must_use]
    pub const fn output_phase(self) -> OutputPhase {
        self.output_phase
    }

    #[must_use]
    pub const fn job_id(self) -> JobId {
        self.job_id
    }
    #[must_use]
    pub const fn revision(self) -> u64 {
        self.revision
    }
    #[must_use]
    pub const fn state(self) -> JobState {
        self.state
    }
    #[must_use]
    pub const fn principal(self) -> Principal {
        self.principal
    }
    #[must_use]
    pub const fn boot_id(self) -> BootId {
        self.boot_id
    }
    #[must_use]
    pub const fn reservation(self) -> Reservation {
        self.reservation
    }
    #[must_use]
    pub const fn created_at_ms(self) -> u64 {
        self.created_at_ms
    }
    #[must_use]
    pub const fn updated_at_ms(self) -> u64 {
        self.updated_at_ms
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct JobRecordFields {
    pub job_id: [u8; 16],
    pub revision: u64,
    pub state: JobState,
    pub principal: Principal,
    pub boot_id: [u8; 16],
    pub bytes: u64,
    pub inodes: u64,
    pub mounts: u32,
    pub created_at_ms: u64,
    pub updated_at_ms: u64,
    pub output_phase: OutputPhase,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn transition_graph_is_closed_and_monotonic() {
        let record = record();
        let sealed = record
            .transition(1, JobState::InputSealed, 11)
            .expect("seal transition");
        assert_eq!(sealed.revision(), 2);
        assert_eq!(sealed.state(), JobState::InputSealed);
        assert_eq!(
            sealed.transition(1, JobState::Starting, 12),
            Err(StateError::StaleRevision)
        );
        assert_eq!(
            sealed.transition(2, JobState::Running, 12),
            Err(StateError::InvalidTransition)
        );
        assert_eq!(
            sealed.transition(2, JobState::Unknown, 12),
            Err(StateError::InvalidTransition)
        );
    }

    #[test]
    fn every_known_non_quarantined_state_can_fail_closed_to_quarantine() {
        for state in [
            JobState::Allocated,
            JobState::InputSealed,
            JobState::Starting,
            JobState::Running,
            JobState::Terminating,
            JobState::Terminal,
            JobState::Released,
        ] {
            assert!(state.allows(JobState::Quarantined));
        }
        assert!(!JobState::Unknown.allows(JobState::Quarantined));
        assert!(!JobState::Quarantined.allows(JobState::Quarantined));
    }

    #[test]
    fn released_is_only_reachable_from_terminal_with_a_durable_ack() {
        let terminal = terminal_record();
        assert!(!JobState::Terminal.allows(JobState::Released));
        assert_eq!(
            terminal.release(cleanup_proof(terminal), 20),
            Err(StateError::InvalidTransition)
        );
        let acked = terminal
            .advance_output_phase(terminal.revision(), OutputPhase::Claimed, 20)
            .and_then(|record| {
                record.advance_output_phase(record.revision(), OutputPhase::Acked, 21)
            })
            .expect("acked");
        let released = acked.release(cleanup_proof(acked), 22).expect("release");
        assert_eq!(released.state(), JobState::Released);
        assert_eq!(released.output_phase(), OutputPhase::Acked);
        assert_eq!(released.revision(), acked.revision() + 1);
        assert!(!JobState::Released.allows(JobState::Terminal));
        assert!(JobState::Released.allows(JobState::Quarantined));
        assert_eq!(
            record().release(cleanup_proof(record()), 20),
            Err(StateError::InvalidTransition)
        );
        let quarantined = record()
            .transition(1, JobState::Quarantined, 20)
            .expect("quarantine");
        assert_eq!(
            quarantined.release(cleanup_proof(quarantined), 21),
            Err(StateError::InvalidTransition)
        );
    }

    #[test]
    fn release_rejects_cleanup_proof_for_another_job_or_revision() {
        let terminal = terminal_record();
        let stale_proof = cleanup_proof(terminal);
        let acked = terminal
            .advance_output_phase(terminal.revision(), OutputPhase::Claimed, 20)
            .and_then(|record| {
                record.advance_output_phase(record.revision(), OutputPhase::Acked, 21)
            })
            .expect("acked");
        assert_eq!(
            acked.release(stale_proof, 22),
            Err(StateError::StaleRevision)
        );
        let mut other_fields = fields();
        other_fields.job_id = [99; 16];
        let other = JobRecord::restore(other_fields).expect("other job");
        assert_eq!(
            other.release(cleanup_proof(acked), 22),
            Err(StateError::InvalidCleanupProof)
        );
    }

    #[test]
    fn restore_rejects_released_without_a_durable_ack() {
        let mut fields = fields();
        fields.state = JobState::Released;
        fields.output_phase = OutputPhase::None;
        assert_eq!(
            JobRecord::restore(fields),
            Err(StateError::InvalidTransition)
        );
        fields.output_phase = OutputPhase::Claimed;
        assert_eq!(
            JobRecord::restore(fields),
            Err(StateError::InvalidTransition)
        );
        fields.output_phase = OutputPhase::Acked;
        assert!(JobRecord::restore(fields).is_ok());
    }

    #[test]
    fn restore_rejects_unknown_state_and_signed_wire_overflow() {
        let mut fields = fields();
        fields.state = JobState::Unknown;
        assert_eq!(JobRecord::restore(fields), Err(StateError::UnknownState));
        fields.state = JobState::Allocated;
        fields.revision = MAX_REVISION + 1;
        assert_eq!(JobRecord::restore(fields), Err(StateError::InvalidRevision));
    }

    #[test]
    fn output_phase_wire_is_closed() {
        for (wire, phase) in [
            (0, OutputPhase::None),
            (1, OutputPhase::Claimed),
            (2, OutputPhase::Acked),
        ] {
            assert_eq!(OutputPhase::from_wire(wire), Some(phase));
            assert_eq!(phase.to_wire(), wire);
        }
        assert_eq!(OutputPhase::from_wire(3), None);
        assert_eq!(OutputPhase::from_wire(0xff), None);
    }

    #[test]
    fn output_phase_advances_only_on_terminal_through_the_exact_successor() {
        let terminal = terminal_record();
        assert_eq!(terminal.output_phase(), OutputPhase::None);
        assert_eq!(
            terminal.advance_output_phase(1, OutputPhase::Acked, 20),
            Err(StateError::InvalidTransition)
        );
        assert_eq!(
            terminal.advance_output_phase(1, OutputPhase::None, 20),
            Err(StateError::InvalidTransition)
        );
        let claimed = terminal
            .advance_output_phase(1, OutputPhase::Claimed, 20)
            .expect("claimed");
        assert_eq!(claimed.state(), JobState::Terminal);
        assert_eq!(claimed.revision(), 2);
        assert_eq!(claimed.output_phase(), OutputPhase::Claimed);
        assert_eq!(claimed.principal(), terminal.principal());
        assert_eq!(claimed.boot_id(), terminal.boot_id());
        assert_eq!(
            claimed.advance_output_phase(2, OutputPhase::Claimed, 21),
            Err(StateError::InvalidTransition)
        );
        assert_eq!(
            claimed.advance_output_phase(1, OutputPhase::Acked, 21),
            Err(StateError::StaleRevision)
        );
        let acked = claimed
            .advance_output_phase(2, OutputPhase::Acked, 21)
            .expect("acked");
        assert_eq!(acked.output_phase(), OutputPhase::Acked);
        assert_eq!(
            acked.advance_output_phase(3, OutputPhase::Acked, 22),
            Err(StateError::InvalidTransition)
        );
        assert_eq!(
            acked.transition(3, JobState::Terminal, 22),
            Err(StateError::InvalidTransition)
        );
        assert_eq!(
            acked
                .transition(3, JobState::Quarantined, 22)
                .expect("quarantine keeps the phase")
                .output_phase(),
            OutputPhase::Acked
        );
    }

    #[test]
    fn output_phase_rejects_non_terminal_jobs_clock_regression_and_exhaustion() {
        assert_eq!(
            record().advance_output_phase(1, OutputPhase::Claimed, 20),
            Err(StateError::InvalidTransition)
        );
        assert_eq!(
            terminal_record().advance_output_phase(1, OutputPhase::Claimed, 9),
            Err(StateError::InvalidTimestamp)
        );
        let mut exhausted = fields();
        exhausted.state = JobState::Terminal;
        exhausted.revision = MAX_REVISION;
        let exhausted = JobRecord::restore(exhausted).expect("record");
        assert_eq!(
            exhausted.advance_output_phase(MAX_REVISION, OutputPhase::Claimed, 20),
            Err(StateError::RevisionExhausted)
        );
    }

    #[test]
    fn restore_rejects_an_output_phase_before_the_job_is_terminal() {
        for state in [
            JobState::Allocated,
            JobState::InputSealed,
            JobState::Starting,
            JobState::Running,
            JobState::Terminating,
        ] {
            let mut candidate = fields();
            candidate.state = state;
            candidate.output_phase = OutputPhase::Claimed;
            assert_eq!(
                JobRecord::restore(candidate),
                Err(StateError::InvalidTransition)
            );
        }
        for state in [JobState::Terminal, JobState::Quarantined] {
            let mut candidate = fields();
            candidate.state = state;
            candidate.output_phase = OutputPhase::Acked;
            assert!(JobRecord::restore(candidate).is_ok());
        }
    }

    fn cleanup_proof(record: JobRecord) -> CleanupAbsenceProof {
        let outcome =
            crate::cleanup::cleanup(record, &mut crate::cleanup::test_support::AbsentRuntime)
                .expect("cleanup");
        match outcome {
            crate::cleanup::CleanupOutcome::Absent(proof) => proof,
            crate::cleanup::CleanupOutcome::Unverified(_) => {
                panic!("cleanup did not prove absence")
            }
        }
    }

    fn terminal_record() -> JobRecord {
        let mut terminal = fields();
        terminal.state = JobState::Terminal;
        JobRecord::restore(terminal).expect("terminal record")
    }

    fn record() -> JobRecord {
        JobRecord::restore(fields()).expect("valid record")
    }

    fn fields() -> JobRecordFields {
        JobRecordFields {
            job_id: [1; 16],
            revision: 1,
            state: JobState::Allocated,
            principal: Principal::create(1000, 1000),
            boot_id: [2; 16],
            bytes: 1024,
            inodes: 4,
            mounts: 1,
            created_at_ms: 10,
            updated_at_ms: 10,
            output_phase: OutputPhase::None,
        }
    }
}
