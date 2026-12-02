pub const REQUEST_LENGTH: usize = 72;
pub const RESPONSE_LENGTH: usize = 32;
pub const MAX_INPUT_BYTES: u64 = 10 * 1024 * 1024;
pub const MAX_REVISION: u64 = i64::MAX as u64;

const REQUEST_MAGIC: [u8; 4] = *b"SCMB";
const RESPONSE_MAGIC: [u8; 4] = *b"SCMR";
const VERSION: u16 = 1;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum BrokerOperation {
    SealInput,
    AckOutput,
    ClaimOutput,
    Allocate,
    Start,
    Terminate,
    Inspect,
    Quarantine,
    Unknown,
}

impl BrokerOperation {
    #[must_use]
    pub const fn from_wire(raw: u8) -> Self {
        match raw {
            1 => Self::SealInput,
            2 => Self::AckOutput,
            3 => Self::ClaimOutput,
            4 => Self::Allocate,
            5 => Self::Start,
            6 => Self::Terminate,
            7 => Self::Inspect,
            8 => Self::Quarantine,
            _ => Self::Unknown,
        }
    }

    const fn to_wire(self) -> u8 {
        match self {
            Self::SealInput => 1,
            Self::AckOutput => 2,
            Self::ClaimOutput => 3,
            Self::Allocate => 4,
            Self::Start => 5,
            Self::Terminate => 6,
            Self::Inspect => 7,
            Self::Quarantine => 8,
            Self::Unknown => 0,
        }
    }

    /// Operations whose body carries only the job id and revision. Digest and
    /// size must be zero; the broker derives paths and limits itself.
    #[must_use]
    pub const fn identity_only(self) -> bool {
        matches!(
            self,
            Self::Start | Self::Terminate | Self::Inspect | Self::Quarantine
        )
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum BrokerResult {
    SnapshotAccepted,
    Rejected,
    PeerDenied,
    StaleRevision,
    AckAccepted,
    ArtifactReady,
    /// Durable job was found and the caller is authorized to inspect it.
    Inspected,
    Unknown,
}

impl BrokerResult {
    #[must_use]
    pub const fn from_wire(raw: u8) -> Self {
        match raw {
            1 => Self::SnapshotAccepted,
            2 => Self::Rejected,
            3 => Self::PeerDenied,
            4 => Self::StaleRevision,
            5 => Self::AckAccepted,
            6 => Self::ArtifactReady,
            7 => Self::Inspected,
            _ => Self::Unknown,
        }
    }

    const fn to_wire(self) -> u8 {
        match self {
            Self::SnapshotAccepted => 1,
            Self::Rejected => 2,
            Self::PeerDenied => 3,
            Self::StaleRevision => 4,
            Self::AckAccepted => 5,
            Self::ArtifactReady => 6,
            Self::Inspected => 7,
            Self::Unknown => 0,
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ProtocolError {
    InvalidLength,
    InvalidMagic,
    UnsupportedVersion,
    UnknownOperation,
    UnknownResult,
    InvalidReservedByte,
    InvalidRevision,
    InvalidSize,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct BrokerRequest {
    operation: BrokerOperation,
    job_id: [u8; 16],
    revision: u64,
    digest: [u8; 32],
    size: u64,
}

impl BrokerRequest {
    #[must_use]
    pub const fn create(
        operation: BrokerOperation,
        job_id: [u8; 16],
        revision: u64,
        digest: [u8; 32],
        size: u64,
    ) -> Option<Self> {
        if matches!(operation, BrokerOperation::Unknown)
            || revision == 0
            || revision > MAX_REVISION
            || !payload_allowed(operation, digest, size)
        {
            return None;
        }
        Some(Self {
            operation,
            job_id,
            revision,
            digest,
            size,
        })
    }

    #[must_use]
    pub const fn operation(self) -> BrokerOperation {
        self.operation
    }
    #[must_use]
    pub const fn job_id(self) -> [u8; 16] {
        self.job_id
    }
    #[must_use]
    pub const fn revision(self) -> u64 {
        self.revision
    }
    #[must_use]
    pub const fn digest(self) -> [u8; 32] {
        self.digest
    }
    #[must_use]
    pub const fn size(self) -> u64 {
        self.size
    }

    #[must_use]
    pub fn encode(self) -> [u8; REQUEST_LENGTH] {
        let mut bytes = [0_u8; REQUEST_LENGTH];
        bytes[0..4].copy_from_slice(&REQUEST_MAGIC);
        bytes[4..6].copy_from_slice(&VERSION.to_be_bytes());
        bytes[6] = self.operation.to_wire();
        bytes[7] = 0;
        bytes[8..24].copy_from_slice(&self.job_id);
        bytes[24..32].copy_from_slice(&self.revision.to_be_bytes());
        bytes[32..64].copy_from_slice(&self.digest);
        bytes[64..72].copy_from_slice(&self.size.to_be_bytes());
        bytes
    }

    /// Decodes one complete protocol-v1 request.
    ///
    /// # Errors
    ///
    /// Returns a closed [`ProtocolError`] when the frame is malformed or contains
    /// a value that protocol v1 does not recognize.
    pub fn decode(bytes: &[u8]) -> Result<Self, ProtocolError> {
        if bytes.len() != REQUEST_LENGTH {
            return Err(ProtocolError::InvalidLength);
        }
        if bytes[0..4] != REQUEST_MAGIC {
            return Err(ProtocolError::InvalidMagic);
        }
        if u16::from_be_bytes([bytes[4], bytes[5]]) != VERSION {
            return Err(ProtocolError::UnsupportedVersion);
        }
        if bytes[7] != 0 {
            return Err(ProtocolError::InvalidReservedByte);
        }
        let operation = BrokerOperation::from_wire(bytes[6]);
        if operation == BrokerOperation::Unknown {
            return Err(ProtocolError::UnknownOperation);
        }
        let mut job_id = [0_u8; 16];
        job_id.copy_from_slice(&bytes[8..24]);
        let mut revision_bytes = [0_u8; 8];
        revision_bytes.copy_from_slice(&bytes[24..32]);
        let revision = u64::from_be_bytes(revision_bytes);
        let mut digest = [0_u8; 32];
        digest.copy_from_slice(&bytes[32..64]);
        let mut size_bytes = [0_u8; 8];
        size_bytes.copy_from_slice(&bytes[64..72]);
        let size = u64::from_be_bytes(size_bytes);
        Self::create(operation, job_id, revision, digest, size).ok_or({
            if revision == 0 || revision > MAX_REVISION {
                ProtocolError::InvalidRevision
            } else {
                ProtocolError::InvalidSize
            }
        })
    }
}

const fn payload_allowed(operation: BrokerOperation, digest: [u8; 32], size: u64) -> bool {
    if operation.identity_only() {
        size == 0 && digest_is_zero(digest)
    } else {
        size > 0 && size <= MAX_INPUT_BYTES
    }
}

const fn digest_is_zero(digest: [u8; 32]) -> bool {
    let mut index = 0;
    while index < digest.len() {
        if digest[index] != 0 {
            return false;
        }
        index += 1;
    }
    true
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct BrokerResponse {
    result: BrokerResult,
    job_id: [u8; 16],
    revision: u64,
}

impl BrokerResponse {
    #[must_use]
    pub const fn create(result: BrokerResult, job_id: [u8; 16], revision: u64) -> Option<Self> {
        if matches!(result, BrokerResult::Unknown) || revision == 0 || revision > MAX_REVISION {
            return None;
        }
        Some(Self {
            result,
            job_id,
            revision,
        })
    }

    #[must_use]
    pub const fn result(self) -> BrokerResult {
        self.result
    }
    #[must_use]
    pub const fn job_id(self) -> [u8; 16] {
        self.job_id
    }
    #[must_use]
    pub const fn revision(self) -> u64 {
        self.revision
    }

    #[must_use]
    pub fn encode(self) -> [u8; RESPONSE_LENGTH] {
        let mut bytes = [0_u8; RESPONSE_LENGTH];
        bytes[0..4].copy_from_slice(&RESPONSE_MAGIC);
        bytes[4..6].copy_from_slice(&VERSION.to_be_bytes());
        bytes[6] = self.result.to_wire();
        bytes[7] = 0;
        bytes[8..24].copy_from_slice(&self.job_id);
        bytes[24..32].copy_from_slice(&self.revision.to_be_bytes());
        bytes
    }

    /// Decodes one complete protocol-v1 response.
    ///
    /// # Errors
    ///
    /// Returns a closed [`ProtocolError`] when the frame is malformed or contains
    /// a value that protocol v1 does not recognize.
    pub fn decode(bytes: &[u8]) -> Result<Self, ProtocolError> {
        if bytes.len() != RESPONSE_LENGTH {
            return Err(ProtocolError::InvalidLength);
        }
        if bytes[0..4] != RESPONSE_MAGIC {
            return Err(ProtocolError::InvalidMagic);
        }
        if u16::from_be_bytes([bytes[4], bytes[5]]) != VERSION {
            return Err(ProtocolError::UnsupportedVersion);
        }
        if bytes[7] != 0 {
            return Err(ProtocolError::InvalidReservedByte);
        }
        let result = BrokerResult::from_wire(bytes[6]);
        if result == BrokerResult::Unknown {
            return Err(ProtocolError::UnknownResult);
        }
        let mut job_id = [0_u8; 16];
        job_id.copy_from_slice(&bytes[8..24]);
        let mut revision_bytes = [0_u8; 8];
        revision_bytes.copy_from_slice(&bytes[24..32]);
        let revision = u64::from_be_bytes(revision_bytes);
        Self::create(result, job_id, revision).ok_or(ProtocolError::InvalidRevision)
    }
}

#[cfg(test)]
mod tests {
    use super::{BrokerOperation, BrokerRequest, ProtocolError, REQUEST_LENGTH};

    #[test]
    fn lifecycle_opcodes_round_trip_on_the_shared_frame() {
        for (operation, size, digest) in [
            (BrokerOperation::Allocate, 5_u64, [1; 32]),
            (BrokerOperation::Start, 0, [0; 32]),
            (BrokerOperation::Terminate, 0, [0; 32]),
            (BrokerOperation::Inspect, 0, [0; 32]),
            (BrokerOperation::Quarantine, 0, [0; 32]),
        ] {
            let request =
                BrokerRequest::create(operation, [9; 16], 3, digest, size).expect("create");
            let encoded = request.encode();
            assert_eq!(encoded.len(), REQUEST_LENGTH);
            assert_eq!(BrokerRequest::decode(&encoded), Ok(request));
        }
    }

    #[test]
    fn identity_only_opcodes_reject_a_non_zero_digest_or_size() {
        assert!(BrokerRequest::create(BrokerOperation::Start, [9; 16], 3, [1; 32], 0).is_none());
        assert!(
            BrokerRequest::create(BrokerOperation::Terminate, [9; 16], 3, [0; 32], 1).is_none()
        );
        let mut bytes = BrokerRequest::create(BrokerOperation::Inspect, [9; 16], 3, [0; 32], 0)
            .expect("inspect")
            .encode();
        bytes[64..72].copy_from_slice(&1_u64.to_be_bytes());
        assert_eq!(
            BrokerRequest::decode(&bytes),
            Err(ProtocolError::InvalidSize)
        );
    }

    #[test]
    fn undefined_opcode_bytes_stay_unknown() {
        assert_eq!(BrokerOperation::from_wire(0), BrokerOperation::Unknown);
        assert_eq!(BrokerOperation::from_wire(9), BrokerOperation::Unknown);
        assert_eq!(BrokerOperation::from_wire(99), BrokerOperation::Unknown);
        let mut bytes = BrokerRequest::create(BrokerOperation::Allocate, [9; 16], 3, [1; 32], 5)
            .expect("allocate")
            .encode();
        bytes[6] = 9;
        assert_eq!(
            BrokerRequest::decode(&bytes),
            Err(ProtocolError::UnknownOperation)
        );
    }

    #[test]
    fn wrong_frame_length_fails_closed() {
        assert_eq!(
            BrokerRequest::decode(&[0; REQUEST_LENGTH - 1]),
            Err(ProtocolError::InvalidLength)
        );
        assert_eq!(
            BrokerRequest::decode(&[0; REQUEST_LENGTH + 1]),
            Err(ProtocolError::InvalidLength)
        );
    }
}
