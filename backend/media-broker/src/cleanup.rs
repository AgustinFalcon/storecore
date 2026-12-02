use crate::reconcile::{AdapterError, RuntimeAdapter, RuntimeState};
use crate::state::{JobId, JobRecord};

/// Single-use evidence that cleanup proved absence for one job revision.
/// Only the cleanup operation constructs this value after the runtime port returns Absent.
///
/// Callers cannot manufacture a proof:
///
/// ```compile_fail
/// use storecore_media_broker::{cleanup::CleanupAbsenceProof, state::JobId};
/// let proof = CleanupAbsenceProof {
///     job_id: JobId::create([1; 16]).unwrap(),
///     revision: 1,
/// };
/// ```
#[derive(Debug, Eq, PartialEq)]
pub struct CleanupAbsenceProof {
    job_id: JobId,
    revision: u64,
}

impl CleanupAbsenceProof {
    pub(crate) const fn job_id(&self) -> JobId {
        self.job_id
    }

    pub(crate) fn into_identity(self) -> (JobId, u64) {
        (self.job_id, self.revision)
    }
}

#[derive(Debug, Eq, PartialEq)]
pub(crate) enum CleanupOutcome {
    Absent(CleanupAbsenceProof),
    Unverified(RuntimeState),
}

/// Executes cleanup and binds its absence evidence to the durable CAS identity.
pub(crate) fn cleanup(
    record: JobRecord,
    adapter: &mut impl RuntimeAdapter,
) -> Result<CleanupOutcome, AdapterError> {
    match adapter.cleanup(record.job_id())? {
        RuntimeState::Absent => Ok(CleanupOutcome::Absent(CleanupAbsenceProof {
            job_id: record.job_id(),
            revision: record.revision(),
        })),
        state => Ok(CleanupOutcome::Unverified(state)),
    }
}

#[cfg(test)]
pub(crate) mod test_support {
    use super::*;
    use crate::reconcile::ObservedJob;

    /// Fake runtime port; tests still execute the same cleanup operation.
    pub(crate) struct AbsentRuntime;

    impl RuntimeAdapter for AbsentRuntime {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Err(AdapterError::Unavailable)
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            Err(AdapterError::Unavailable)
        }

        fn cleanup(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            Ok(RuntimeState::Absent)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::reconcile::ObservedJob;
    use crate::state::{Principal, Reservation};

    #[test]
    fn only_absent_cleanup_constructs_a_proof_for_the_requested_revision() {
        let record = JobRecord::allocate(
            [1; 16],
            Principal::create(1000, 1000),
            [2; 16],
            Reservation::create(100, 4, 1).expect("reservation"),
            1,
        )
        .expect("record");
        for result in [
            Ok(RuntimeState::Absent),
            Ok(RuntimeState::Terminal),
            Ok(RuntimeState::Retained),
            Ok(RuntimeState::Active),
            Ok(RuntimeState::Unknown),
            Err(AdapterError::Unavailable),
            Err(AdapterError::Residual),
        ] {
            let mut adapter = Scripted {
                result,
                calls: Vec::new(),
            };
            let outcome = cleanup(record, &mut adapter);
            assert_eq!(adapter.calls, vec![record.job_id()]);
            match (result, outcome) {
                (Ok(RuntimeState::Absent), Ok(CleanupOutcome::Absent(proof))) => {
                    assert_eq!(proof.into_identity(), (record.job_id(), record.revision()));
                }
                (Ok(expected), Ok(CleanupOutcome::Unverified(actual))) => {
                    assert_eq!(actual, expected);
                }
                (Err(expected), Err(actual)) => assert_eq!(actual, expected),
                _ => panic!("cleanup returned evidence that the runtime did not prove"),
            }
        }
    }

    struct Scripted {
        result: Result<RuntimeState, AdapterError>,
        calls: Vec<JobId>,
    }

    impl RuntimeAdapter for Scripted {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            Err(AdapterError::Unavailable)
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            Err(AdapterError::Unavailable)
        }

        fn cleanup(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
            self.calls.push(job_id);
            self.result
        }
    }
}
