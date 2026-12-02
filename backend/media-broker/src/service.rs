//! Daemon accept loop.
//!
//! Boot opens [`BrokerStore`], runs one [`reconcile`] against the production
//! runtime adapter, then binds the socket. No client is accepted before that
//! reconcile finishes. Each connection is authenticated with `SO_PEERCRED`
//! against the configured backend uid and gid before the frame is read. The
//! worker uid is rejected with [`BrokerResult::PeerDenied`] and the request is
//! left queued. Recognized opcodes — seal, claim, ack, and the lifecycle set
//! allocate/start/terminate/inspect/quarantine — reach [`crate::effect::LiveEffect`]
//! over [`BrokerDaemon`], [`OutputBroker`] and the production adapter.
//! `reconcile_lost_ack` is not an opcode. Unknown framing is answered
//! [`BrokerResult::Rejected`] and does not call the effect.

use std::fs;
use std::mem::MaybeUninit;
use std::os::fd::{AsFd, OwnedFd};
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use rustix::io::IoSliceMut;
use rustix::net::sockopt::socket_peercred;
use rustix::net::{
    RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, ReturnFlags, SocketFlags, accept_with,
    recvmsg,
};

use crate::config::{DaemonConfig, ROOT_OWNER};
use crate::daemon::BrokerDaemon;
use crate::dbus::ZbusSystemd;
use crate::effect::LiveEffect;
use crate::inventory::ProductionAdapter;
use crate::listen::bind_for_daemon;
use crate::output::{OutputBroker, RootCopyStore};
use crate::protocol::{
    BrokerOperation, BrokerRequest, BrokerResponse, BrokerResult, REQUEST_LENGTH,
};
use crate::reconcile::{UnackedTtl, reconcile_with_ttl};
use crate::state::{BootId, Principal};
use crate::store::BrokerStore;
use crate::transport::{TransportError, send_response};

const DENIAL_REVISION: u64 = 1;
const SYSTEM_BOOT_ID: &str = "/proc/sys/kernel/random/boot_id";

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ServeError {
    Unavailable,
    PeerDenied,
    RejectedFrame,
}

/// Closed operations a connection may invoke. Anything else never reaches this
/// trait. Responses carry the durable revision after a successful mutation.
pub trait Effect {
    fn seal(&mut self, request: BrokerRequest, input: impl AsFd) -> BrokerResponse;
    fn claim(&mut self, request: BrokerRequest) -> BrokerResponse;
    fn acknowledge(&mut self, request: BrokerRequest) -> BrokerResponse;
    fn allocate(&mut self, request: BrokerRequest) -> BrokerResponse;
    fn start(&mut self, request: BrokerRequest) -> BrokerResponse;
    fn terminate(&mut self, request: BrokerRequest) -> BrokerResponse;
    fn inspect(&mut self, request: BrokerRequest) -> BrokerResponse;
    fn quarantine(&mut self, request: BrokerRequest) -> BrokerResponse;
}

/// Fail-closed effect kept for tests and closed fixtures. Recognized operations
/// are answered `Rejected` and do not touch the journal, mounts or systemd.
#[derive(Clone, Copy, Debug, Default)]
pub struct ClosedDispatcher;

impl Effect for ClosedDispatcher {
    fn seal(&mut self, request: BrokerRequest, _input: impl AsFd) -> BrokerResponse {
        closed(request)
    }

    fn claim(&mut self, request: BrokerRequest) -> BrokerResponse {
        closed(request)
    }

    fn acknowledge(&mut self, request: BrokerRequest) -> BrokerResponse {
        closed(request)
    }

    fn allocate(&mut self, request: BrokerRequest) -> BrokerResponse {
        closed(request)
    }

    fn start(&mut self, request: BrokerRequest) -> BrokerResponse {
        closed(request)
    }

    fn terminate(&mut self, request: BrokerRequest) -> BrokerResponse {
        closed(request)
    }

    fn inspect(&mut self, request: BrokerRequest) -> BrokerResponse {
        closed(request)
    }

    fn quarantine(&mut self, request: BrokerRequest) -> BrokerResponse {
        closed(request)
    }
}

fn closed(request: BrokerRequest) -> BrokerResponse {
    BrokerResponse::create(BrokerResult::Rejected, request.job_id(), request.revision())
        .expect("decoded request revision is valid")
}

struct Running {
    config: DaemonConfig,
    daemon: BrokerDaemon<ZbusSystemd>,
    adapter: ProductionAdapter<ZbusSystemd>,
    output: OutputBroker<RootCopyStore>,
    principal: Principal,
    boot_id: BootId,
    listener: OwnedFd,
}

/// Runs the daemon from one config path. The owner check is [`crate::config::ROOT_OWNER`].
///
/// # Errors
///
/// Returns `1` when the arguments, the config, the journal open, the production
/// adapter, reconciliation or the socket bind fail. A listening daemon returns
/// `1` only when `accept` itself fails. One rejected connection does not stop
/// the process.
pub fn run<I, S>(args: I) -> i32
where
    I: IntoIterator<Item = S>,
    S: AsRef<std::ffi::OsStr>,
{
    let mut args = args.into_iter();
    let Some(path) = args.next() else {
        return 1;
    };
    if args.next().is_some() {
        return 1;
    }
    let Ok(mut running) = prepare(Path::new(path.as_ref())) else {
        return 1;
    };
    serve_forever(&mut running)
}

fn prepare(path: &Path) -> Result<Running, ServeError> {
    let config = DaemonConfig::load(path).map_err(|_| ServeError::Unavailable)?;
    let mut store = BrokerStore::open(config.journal_path(), ROOT_OWNER, config.limits())
        .map_err(|_| ServeError::Unavailable)?;
    let worker = Principal::create(config.worker_uid(), config.worker_gid());
    let mut adapter = ProductionAdapter::system(
        config.mount_root().to_path_buf(),
        worker,
        config.runtime().clone(),
    )
    .map_err(|_| ServeError::Unavailable)?;
    reconcile_with_ttl(
        &mut store,
        &mut adapter,
        wall_clock_ms(),
        UnackedTtl::ExpireAfter(config.unacked_ttl_ms()),
    )
    .map_err(|_| ServeError::Unavailable)?;
    let systemd = ZbusSystemd::connect_system().map_err(|_| ServeError::Unavailable)?;
    let daemon = BrokerDaemon::new(
        store,
        systemd,
        config.runtime().clone(),
        config.mount_root().to_path_buf(),
        worker,
    );
    let copies_dir = copies_directory(config.journal_path()).ok_or(ServeError::Unavailable)?;
    let copies =
        RootCopyStore::open(&copies_dir, ROOT_OWNER).map_err(|_| ServeError::Unavailable)?;
    let output = OutputBroker::new(config.mount_root().to_path_buf(), worker, copies);
    let principal = Principal::create(config.backend_uid(), config.backend_gid());
    let boot_id = system_boot_id().ok_or(ServeError::Unavailable)?;
    let listener = bind_for_daemon(config.socket_path()).map_err(|_| ServeError::Unavailable)?;
    Ok(Running {
        config,
        daemon,
        adapter,
        output,
        principal,
        boot_id,
        listener,
    })
}

fn copies_directory(journal_path: &Path) -> Option<PathBuf> {
    Some(journal_path.parent()?.join("copies"))
}

fn system_boot_id() -> Option<BootId> {
    let text = fs::read_to_string(SYSTEM_BOOT_ID).ok()?;
    parse_boot_id(text.trim())
}

fn parse_boot_id(text: &str) -> Option<BootId> {
    let mut bytes = [0_u8; 16];
    let mut index = 0_usize;
    for byte in text.bytes() {
        if byte == b'-' {
            continue;
        }
        let value = match byte {
            b'0'..=b'9' => byte - b'0',
            b'a'..=b'f' => byte - b'a' + 10,
            b'A'..=b'F' => byte - b'A' + 10,
            _ => return None,
        };
        if index >= 32 {
            return None;
        }
        let slot = index / 2;
        if index.is_multiple_of(2) {
            bytes[slot] = value << 4;
        } else {
            bytes[slot] |= value;
        }
        index += 1;
    }
    if index != 32 {
        return None;
    }
    BootId::create(bytes)
}

#[cfg(test)]
struct Booted {
    store: BrokerStore,
}

/// Test seam: load config, open the journal and run one reconcile before any bind.
#[cfg(test)]
fn boot_with(
    path: &Path,
    expected_owner: u32,
    adapter: &mut impl crate::reconcile::RuntimeAdapter,
    now_ms: u64,
) -> Result<Booted, ServeError> {
    let config =
        DaemonConfig::open_with_owner(path, expected_owner).map_err(|_| ServeError::Unavailable)?;
    let mut store = BrokerStore::open(config.journal_path(), expected_owner, config.limits())
        .map_err(|_| ServeError::Unavailable)?;
    reconcile_with_ttl(
        &mut store,
        adapter,
        now_ms,
        UnackedTtl::ExpireAfter(config.unacked_ttl_ms()),
    )
    .map_err(|_| ServeError::Unavailable)?;
    let _ = config;
    Ok(Booted { store })
}

fn wall_clock_ms() -> u64 {
    match SystemTime::now().duration_since(UNIX_EPOCH) {
        Ok(duration) => u64::try_from(duration.as_millis()).unwrap_or(u64::MAX),
        Err(_) => 0,
    }
}

fn serve_forever(running: &mut Running) -> i32 {
    loop {
        let Ok(connection) = accept_with(&running.listener, SocketFlags::CLOEXEC) else {
            return 1;
        };
        let mut effect = LiveEffect::new(
            &mut running.daemon,
            &mut running.adapter,
            &mut running.output,
            running.principal,
            running.boot_id,
            wall_clock_ms(),
        );
        // A denied or malformed client must not stop the listener.
        let _ = serve_connection(
            &connection,
            running.config.backend_uid(),
            running.config.backend_gid(),
            running.config.worker_uid(),
            &mut effect,
        );
    }
}

#[allow(clippy::similar_names)]
pub(crate) fn serve_connection(
    socket: impl AsFd,
    backend_uid: u32,
    backend_gid: u32,
    worker_uid: u32,
    effect: &mut impl Effect,
) -> Result<BrokerResult, ServeError> {
    let peer = socket_peercred(socket.as_fd()).map_err(|_| ServeError::Unavailable)?;
    if peer.uid.as_raw() == worker_uid
        || peer.uid.as_raw() != backend_uid
        || peer.gid.as_raw() != backend_gid
    {
        send_fixed(socket.as_fd(), BrokerResult::PeerDenied)?;
        return Err(ServeError::PeerDenied);
    }

    let mut payload = [0_u8; REQUEST_LENGTH + 1];
    let mut slices = [IoSliceMut::new(&mut payload)];
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(2))];
    let mut ancillary = RecvAncillaryBuffer::new(&mut space);
    let received = recvmsg(
        socket.as_fd(),
        &mut slices,
        &mut ancillary,
        RecvFlags::CMSG_CLOEXEC,
    )
    .map_err(|_| ServeError::Unavailable)?;
    if received
        .flags
        .intersects(ReturnFlags::TRUNC | ReturnFlags::CTRUNC)
    {
        return reject_frame(socket.as_fd());
    }
    let mut descriptors = Vec::new();
    let mut unexpected = false;
    for message in ancillary.drain() {
        match message {
            RecvAncillaryMessage::ScmRights(rights) => descriptors.extend(rights),
            _ => unexpected = true,
        }
    }
    if unexpected || received.bytes != REQUEST_LENGTH {
        return reject_frame(socket.as_fd());
    }
    let Ok(request) = BrokerRequest::decode(&payload[..REQUEST_LENGTH]) else {
        return reject_frame(socket.as_fd());
    };
    let response = match request.operation() {
        BrokerOperation::SealInput => {
            if descriptors.len() != 1 {
                return reject_frame(socket.as_fd());
            }
            let input = descriptors.remove(0);
            effect.seal(request, input)
        }
        BrokerOperation::ClaimOutput => {
            if !descriptors.is_empty() {
                return reject_frame(socket.as_fd());
            }
            effect.claim(request)
        }
        BrokerOperation::AckOutput => {
            if !descriptors.is_empty() {
                return reject_frame(socket.as_fd());
            }
            effect.acknowledge(request)
        }
        BrokerOperation::Allocate => {
            if !descriptors.is_empty() {
                return reject_frame(socket.as_fd());
            }
            effect.allocate(request)
        }
        BrokerOperation::Start => {
            if !descriptors.is_empty() {
                return reject_frame(socket.as_fd());
            }
            effect.start(request)
        }
        BrokerOperation::Terminate => {
            if !descriptors.is_empty() {
                return reject_frame(socket.as_fd());
            }
            effect.terminate(request)
        }
        BrokerOperation::Inspect => {
            if !descriptors.is_empty() {
                return reject_frame(socket.as_fd());
            }
            effect.inspect(request)
        }
        BrokerOperation::Quarantine => {
            if !descriptors.is_empty() {
                return reject_frame(socket.as_fd());
            }
            effect.quarantine(request)
        }
        BrokerOperation::Unknown => return reject_frame(socket.as_fd()),
    };
    let response = if response.result() == BrokerResult::Unknown {
        BrokerResponse::create(BrokerResult::Rejected, request.job_id(), request.revision())
            .ok_or(ServeError::Unavailable)?
    } else {
        response
    };
    let result = response.result();
    send_response(socket.as_fd(), response).map_err(|error| from_transport(&error))?;
    Ok(result)
}

fn reject_frame(socket: impl AsFd) -> Result<BrokerResult, ServeError> {
    send_fixed(socket, BrokerResult::Rejected)?;
    Err(ServeError::RejectedFrame)
}

fn send_fixed(socket: impl AsFd, result: BrokerResult) -> Result<(), ServeError> {
    let response =
        BrokerResponse::create(result, [0; 16], DENIAL_REVISION).ok_or(ServeError::Unavailable)?;
    send_response(socket, response).map_err(|error| from_transport(&error))
}

fn from_transport(error: &TransportError) -> ServeError {
    match error {
        TransportError::PeerDenied => ServeError::PeerDenied,
        TransportError::Io | TransportError::PartialWrite => ServeError::Unavailable,
        TransportError::Truncated
        | TransportError::InvalidFrame
        | TransportError::MissingFileDescriptor
        | TransportError::ExcessFileDescriptors
        | TransportError::UnexpectedAncillary => ServeError::RejectedFrame,
    }
}

#[cfg(test)]
mod tests {
    use super::{
        ClosedDispatcher, Effect, ServeError, boot_with, parse_boot_id, run, serve_connection,
    };
    use crate::budget::BudgetLimits;
    use crate::protocol::{
        BrokerOperation, BrokerRequest, BrokerResponse, BrokerResult, REQUEST_LENGTH,
    };
    use crate::reconcile::{AdapterError, ObservedJob, RuntimeAdapter, RuntimeState, reconcile};
    use crate::state::{JobId, JobState, OutputPhase, Principal, Reservation};
    use crate::store::{AdmissionBlock, AdmissionStatus, BrokerStore};
    use crate::transport::{receive_response, send_request};
    use rustix::fd::OwnedFd;
    use rustix::net::{
        AddressFamily, Protocol, RecvFlags, SendFlags, SocketFlags, SocketType, send, socketpair,
    };
    use rustix::process::{getgid, getuid};
    use sha2::{Digest, Sha256};
    use std::collections::{BTreeMap, BTreeSet};
    use std::fs::{self, File};
    use std::os::fd::AsFd;
    use std::os::unix::fs::PermissionsExt;
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::sync::{Mutex, OnceLock};

    #[test]
    fn the_binary_entry_rejects_missing_args_and_a_runner_owned_config() {
        assert_eq!(run(std::iter::empty::<&std::ffi::OsStr>()), 1);
        assert_eq!(run(["/no/such/storecore-broker.conf"]), 1);
        let path =
            std::env::temp_dir().join(format!("storecore-media-broker-run-{}", std::process::id()));
        std::fs::create_dir(&path).expect("dir");
        std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o700)).expect("mode");
        let config = path.join("broker.conf");
        std::fs::write(&config, b"not a config\n").expect("write");
        std::fs::set_permissions(&config, std::fs::Permissions::from_mode(0o600)).expect("mode");
        let code = run([config.as_os_str()]);
        let _ = std::fs::remove_dir_all(&path);
        assert_eq!(code, 1);
        assert_eq!(run([config.as_os_str(), path.as_os_str()]), 1);
    }

    #[test]
    fn boot_quarantines_active_jobs_that_lost_their_units() {
        let fixture = Fixture::new();
        let job = fixture.seed_active(JobState::Starting);
        let mut adapter = FakeAdapter::empty();
        let booted = boot_with(&fixture.config, fixture.owner, &mut adapter, 9).expect("boot");
        assert_eq!(
            booted.store.record(job).expect("record").state(),
            JobState::Quarantined
        );
        assert_eq!(
            booted.store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
    }

    #[test]
    fn boot_with_an_unknown_observation_closes_admission_and_refuses_to_serve() {
        let fixture = Fixture::new();
        let job = fixture.seed_active(JobState::Running);
        let mut adapter = FakeAdapter::with(job, RuntimeState::Unknown);
        assert!(matches!(
            boot_with(&fixture.config, fixture.owner, &mut adapter, 9),
            Err(ServeError::Unavailable)
        ));
        let restored =
            BrokerStore::open(&fixture.journal, fixture.owner, Fixture::limits()).expect("reopen");
        assert_eq!(
            restored.admission_status(),
            AdmissionStatus::RecoveryPending
        );
        assert_eq!(
            restored.durable_block(),
            Some(crate::journal::DurableBlockReason::ReconciliationUnavailable)
        );
    }

    #[test]
    fn boot_with_a_consistent_empty_inventory_opens_admission() {
        let fixture = Fixture::new();
        let mut adapter = FakeAdapter::empty();
        let booted = boot_with(&fixture.config, fixture.owner, &mut adapter, 1).expect("boot");
        assert_eq!(booted.store.admission_status(), AdmissionStatus::Open);
    }

    #[test]
    fn boot_keeps_a_prior_quarantine_closed() {
        let fixture = Fixture::new();
        {
            let mut store = fixture.ready_store();
            let allocated = store
                .allocate([0x51; 16], principal(), [0x52; 16], reservation(), 1)
                .expect("allocate");
            store
                .quarantine_and_latch(allocated.job_id(), allocated.revision(), 2)
                .expect("quarantine");
        }
        let mut adapter = FakeAdapter::empty();
        let booted = boot_with(&fixture.config, fixture.owner, &mut adapter, 3).expect("boot");
        assert_eq!(
            booted.store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::ReconciliationMismatch)
        );
    }

    #[test]
    fn boot_reopens_terminal_without_ack_and_retained_mount_without_quarantine() {
        let fixture = Fixture::new();
        let terminal = fixture.seed_terminal(OutputPhase::None);
        let mut adapter = FakeAdapter::with(terminal, RuntimeState::Retained);
        let first = boot_with(&fixture.config, fixture.owner, &mut adapter, 4).expect("first");
        assert_eq!(first.store.admission_status(), AdmissionStatus::Open);
        assert_eq!(
            first.store.record(terminal).expect("record").state(),
            JobState::Terminal
        );
        drop(first);
        let mut adapter = FakeAdapter::with(terminal, RuntimeState::Retained);
        let second = boot_with(&fixture.config, fixture.owner, &mut adapter, 5).expect("second");
        assert_eq!(second.store.admission_status(), AdmissionStatus::Open);
        assert_eq!(
            second.store.record(terminal).expect("record").state(),
            JobState::Terminal
        );
        assert_eq!(second.store.durable_block(), None);
    }

    #[test]
    fn boot_latches_ack_lost_when_unacked_ttl_elapses_and_units_are_absent() {
        let fixture = Fixture::new();
        fixture.set_unacked_ttl(1);
        let terminal = fixture.seed_terminal(OutputPhase::None);
        let mut adapter = FakeAdapter::with(terminal, RuntimeState::Absent);
        let booted = boot_with(&fixture.config, fixture.owner, &mut adapter, 100).expect("boot");
        assert_eq!(
            booted.store.admission_status(),
            AdmissionStatus::Blocked(AdmissionBlock::AckLost)
        );
        assert_eq!(
            booted.store.durable_block(),
            Some(crate::journal::DurableBlockReason::AckLost)
        );
        assert_eq!(
            booted.store.record(terminal).expect("record").state(),
            JobState::Terminal
        );
        assert_eq!(booted.store.usage().jobs(), 1);
    }

    #[test]
    fn boot_does_not_evict_retained_unacked_work_past_ttl() {
        let fixture = Fixture::new();
        fixture.set_unacked_ttl(1);
        let terminal = fixture.seed_terminal(OutputPhase::None);
        let mut adapter = FakeAdapter::with(terminal, RuntimeState::Retained);
        let booted = boot_with(&fixture.config, fixture.owner, &mut adapter, 100).expect("boot");
        assert_eq!(booted.store.admission_status(), AdmissionStatus::Open);
        assert_eq!(booted.store.durable_block(), None);
        assert_eq!(
            booted.store.record(terminal).expect("record").state(),
            JobState::Terminal
        );
    }

    #[test]
    fn boot_with_unit_mount_disagreement_refuses_to_serve() {
        let fixture = Fixture::new();
        let job = fixture.seed_active(JobState::Running);
        let mut adapter = FakeAdapter::with(job, RuntimeState::Unknown);
        assert!(matches!(
            boot_with(&fixture.config, fixture.owner, &mut adapter, 6),
            Err(ServeError::Unavailable)
        ));
    }

    #[test]
    fn boot_keeps_terminal_acked_when_cleanup_only_proves_loaded_inactive() {
        let fixture = Fixture::new();
        let terminal = fixture.seed_terminal(OutputPhase::Acked);
        let mut adapter = FakeAdapter::with(terminal, RuntimeState::Terminal)
            .cleaning(terminal, Ok(RuntimeState::Terminal));
        assert!(matches!(
            boot_with(&fixture.config, fixture.owner, &mut adapter, 7),
            Err(ServeError::Unavailable)
        ));
        let pending =
            BrokerStore::open(&fixture.journal, fixture.owner, Fixture::limits()).expect("reopen");
        assert_eq!(
            pending.record(terminal).expect("record").state(),
            JobState::Terminal
        );
        assert_eq!(
            pending.durable_block(),
            Some(crate::journal::DurableBlockReason::ReconciliationUnavailable)
        );
    }

    #[test]
    fn boot_releases_terminal_acked_when_cleanup_proves_absence() {
        let fixture = Fixture::new();
        let terminal = fixture.seed_terminal(OutputPhase::Acked);
        let mut adapter = FakeAdapter::with(terminal, RuntimeState::Retained)
            .cleaning(terminal, Ok(RuntimeState::Absent));
        let mut booted =
            boot_with(&fixture.config, fixture.owner, &mut adapter, 30).expect("release");
        assert_eq!(
            booted.store.record(terminal).expect("record").state(),
            JobState::Released
        );
        assert_eq!(booted.store.admission_status(), AdmissionStatus::Open);
        assert_eq!(booted.store.usage().jobs(), 0);
        booted
            .store
            .allocate([0x61; 16], principal(), [0x62; 16], reservation(), 9)
            .expect("new job fits");
    }

    #[test]
    fn boot_runs_reconcile_before_any_socket_bind() {
        let fixture = Fixture::new();
        let stages = stage_log();
        stages.lock().expect("stages").clear();
        let mut adapter = StageAdapter {
            stages: stages.clone(),
            socket: fixture.socket.clone(),
        };
        let booted = boot_with(&fixture.config, fixture.owner, &mut adapter, 1).expect("boot");
        assert_eq!(booted.store.admission_status(), AdmissionStatus::Open);
        assert!(!fixture.socket.exists(), "boot must not bind the socket");
        let recorded = stages.lock().expect("stages").clone();
        assert_eq!(recorded, vec!["enumerate"]);
        assert!(!fixture.socket.exists());
    }

    #[test]
    fn a_worker_or_unknown_peer_is_denied_without_reading_the_frame_or_an_effect() {
        let (client, broker) = pair();
        let source = File::open("/dev/null").expect("null");
        send_request(client.as_fd(), claim(), source.as_fd()).expect("send");
        let mut effect = Recording::default();
        let worker = getuid().as_raw();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                worker.saturating_add(1),
                getgid().as_raw(),
                worker,
                &mut effect
            ),
            Err(ServeError::PeerDenied)
        );
        assert_eq!(effect.calls, 0);
        assert_eq!(
            receive_response(client.as_fd()).expect("denial").result(),
            BrokerResult::PeerDenied
        );
        let mut frame = [0_u8; REQUEST_LENGTH];
        let (initialized, received) =
            rustix::net::recv(broker.as_fd(), &mut frame, RecvFlags::empty()).expect("queued");
        assert_eq!(initialized, frame.len());
        assert_eq!(received, frame.len());

        let (client, broker) = pair();
        send(client.as_fd(), &claim().encode(), SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                worker.saturating_add(1),
                getgid().as_raw(),
                worker.saturating_add(2),
                &mut effect
            ),
            Err(ServeError::PeerDenied)
        );
        assert_eq!(effect.calls, 0);
        assert_eq!(
            receive_response(client.as_fd()).expect("denial").result(),
            BrokerResult::PeerDenied
        );
    }

    #[test]
    fn a_gid_mismatch_is_denied() {
        let (client, broker) = pair();
        send(client.as_fd(), &claim().encode(), SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw().saturating_add(1),
                getuid().as_raw().saturating_add(2),
                &mut effect
            ),
            Err(ServeError::PeerDenied)
        );
        assert_eq!(effect.calls, 0);
    }

    #[test]
    fn an_unknown_opcode_or_short_frame_has_no_effect() {
        let (client, broker) = pair();
        let mut bytes = claim().encode();
        bytes[6] = 9;
        send(client.as_fd(), &bytes, SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Err(ServeError::RejectedFrame)
        );
        assert_eq!(effect.calls, 0);
        assert_eq!(
            receive_response(client.as_fd()).expect("rejected").result(),
            BrokerResult::Rejected
        );

        let (client, broker) = pair();
        send(client.as_fd(), b"nope", SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Err(ServeError::RejectedFrame)
        );
        assert_eq!(effect.calls, 0);
    }

    #[test]
    fn a_claim_with_a_descriptor_or_a_seal_without_one_has_no_effect() {
        let (client, broker) = pair();
        let source = File::open("/dev/null").expect("null");
        send_request(client.as_fd(), claim(), source.as_fd()).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Err(ServeError::RejectedFrame)
        );
        assert_eq!(effect.calls, 0);

        let (client, broker) = pair();
        send(client.as_fd(), &seal().encode(), SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Err(ServeError::RejectedFrame)
        );
        assert_eq!(effect.calls, 0);
    }

    #[test]
    fn recognized_operations_are_dispatched_once_and_the_closed_effect_rejects_them() {
        let (client, broker) = pair();
        send(client.as_fd(), &claim().encode(), SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Ok(BrokerResult::Rejected)
        );
        assert_eq!(effect.calls, 1);
        assert_eq!(effect.last, Some(BrokerOperation::ClaimOutput));
        assert_eq!(
            receive_response(client.as_fd()).expect("response").result(),
            BrokerResult::Rejected
        );

        let (client, broker) = pair();
        send(client.as_fd(), &ack().encode(), SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Ok(BrokerResult::Rejected)
        );
        assert_eq!(effect.last, Some(BrokerOperation::AckOutput));

        let (client, broker) = pair();
        let source = File::open("/dev/null").expect("null");
        send_request(client.as_fd(), seal(), source.as_fd()).expect("send");
        let mut closed = ClosedDispatcher;
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut closed
            ),
            Ok(BrokerResult::Rejected)
        );
    }

    #[test]
    fn lifecycle_opcodes_reach_the_closed_effect_without_descriptors() {
        for request in [
            allocate_request(),
            start_request(),
            terminate_request(),
            inspect_request(),
            quarantine_request(),
        ] {
            let (client, broker) = pair();
            send(client.as_fd(), &request.encode(), SendFlags::NOSIGNAL).expect("send");
            let mut effect = Recording::default();
            assert_eq!(
                serve_connection(
                    broker.as_fd(),
                    getuid().as_raw(),
                    getgid().as_raw(),
                    other_uid(),
                    &mut effect
                ),
                Ok(BrokerResult::Rejected)
            );
            assert_eq!(effect.calls, 1);
            assert_eq!(effect.last, Some(request.operation()));
            assert_eq!(
                receive_response(client.as_fd()).expect("response").result(),
                BrokerResult::Rejected
            );
        }

        let (client, broker) = pair();
        let source = File::open("/dev/null").expect("null");
        send_request(client.as_fd(), start_request(), source.as_fd()).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Err(ServeError::RejectedFrame)
        );
        assert_eq!(effect.calls, 0);
    }

    #[test]
    fn an_undefined_opcode_never_reaches_an_effect() {
        let (client, broker) = pair();
        let mut bytes = claim().encode();
        bytes[6] = 9;
        send(client.as_fd(), &bytes, SendFlags::NOSIGNAL).expect("send");
        let mut effect = Recording::default();
        assert_eq!(
            serve_connection(
                broker.as_fd(),
                getuid().as_raw(),
                getgid().as_raw(),
                other_uid(),
                &mut effect
            ),
            Err(ServeError::RejectedFrame)
        );
        assert_eq!(effect.calls, 0);
    }

    #[derive(Default)]
    struct Recording {
        calls: u32,
        last: Option<BrokerOperation>,
    }

    impl Effect for Recording {
        fn seal(&mut self, request: BrokerRequest, _input: impl AsFd) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }

        fn claim(&mut self, request: BrokerRequest) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }

        fn acknowledge(&mut self, request: BrokerRequest) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }

        fn allocate(&mut self, request: BrokerRequest) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }

        fn start(&mut self, request: BrokerRequest) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }

        fn terminate(&mut self, request: BrokerRequest) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }

        fn inspect(&mut self, request: BrokerRequest) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }

        fn quarantine(&mut self, request: BrokerRequest) -> BrokerResponse {
            self.note(request);
            closed_response(request)
        }
    }

    fn closed_response(request: BrokerRequest) -> BrokerResponse {
        BrokerResponse::create(BrokerResult::Rejected, request.job_id(), request.revision())
            .expect("decoded request revision is valid")
    }

    #[test]
    fn system_boot_id_parses_dashed_hex() {
        let id = parse_boot_id("01234567-89ab-cdef-0123-456789abcdef").expect("boot");
        assert_eq!(
            id.bytes(),
            [
                0x01, 0x23, 0x45, 0x67, 0x89, 0xab, 0xcd, 0xef, 0x01, 0x23, 0x45, 0x67, 0x89, 0xab,
                0xcd, 0xef
            ]
        );
        assert!(parse_boot_id("not-a-boot-id").is_none());
        assert!(parse_boot_id("0123456789abcdef0123456789abcdef00").is_none());
    }

    impl Recording {
        fn note(&mut self, request: BrokerRequest) {
            self.calls += 1;
            self.last = Some(request.operation());
        }
    }

    struct FakeAdapter {
        inventory: Vec<ObservedJob>,
        termination: BTreeMap<JobId, RuntimeState>,
        residual: BTreeSet<JobId>,
        cleanup: BTreeMap<JobId, Result<RuntimeState, AdapterError>>,
    }

    impl FakeAdapter {
        const fn empty() -> Self {
            Self {
                inventory: Vec::new(),
                termination: BTreeMap::new(),
                residual: BTreeSet::new(),
                cleanup: BTreeMap::new(),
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
            if self.residual.contains(&job_id) {
                return Err(AdapterError::Residual);
            }
            self.termination
                .get(&job_id)
                .copied()
                .ok_or(AdapterError::Unavailable)
        }

        fn cleanup(&mut self, job_id: JobId) -> Result<RuntimeState, AdapterError> {
            self.cleanup
                .get(&job_id)
                .copied()
                .unwrap_or(Err(AdapterError::Unavailable))
        }
    }

    struct StageAdapter {
        stages: std::sync::Arc<Mutex<Vec<&'static str>>>,
        socket: PathBuf,
    }

    impl RuntimeAdapter for StageAdapter {
        fn enumerate(&mut self) -> Result<Vec<ObservedJob>, AdapterError> {
            assert!(
                !self.socket.exists(),
                "socket must not exist before reconcile finishes"
            );
            self.stages.lock().expect("stages").push("enumerate");
            Ok(Vec::new())
        }

        fn terminate(&mut self, _job_id: JobId) -> Result<RuntimeState, AdapterError> {
            Err(AdapterError::Unavailable)
        }
    }

    fn stage_log() -> std::sync::Arc<Mutex<Vec<&'static str>>> {
        static STAGES: OnceLock<std::sync::Arc<Mutex<Vec<&'static str>>>> = OnceLock::new();
        STAGES
            .get_or_init(|| std::sync::Arc::new(Mutex::new(Vec::new())))
            .clone()
    }

    struct Fixture {
        root: PathBuf,
        config: PathBuf,
        socket: PathBuf,
        journal: PathBuf,
        owner: u32,
    }

    impl Fixture {
        fn new() -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-service-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("root");
            fs::set_permissions(&root, fs::Permissions::from_mode(0o700)).expect("root mode");
            let journal = root.join("journal");
            let mounts = root.join("mounts");
            fs::create_dir(&journal).expect("journal");
            fs::create_dir(&mounts).expect("mounts");
            fs::set_permissions(&journal, fs::Permissions::from_mode(0o700)).expect("journal mode");
            fs::set_permissions(&mounts, fs::Permissions::from_mode(0o700)).expect("mounts mode");
            let socket = root.join("broker.sock");
            write_runtime(&root);
            let config = root.join("broker.conf");
            write_config(
                &config,
                &document(
                    &socket,
                    &journal,
                    &mounts,
                    principal().uid(),
                    principal().gid(),
                    principal().uid().saturating_add(1),
                    principal().gid().saturating_add(1),
                ),
            );
            Self {
                root,
                config,
                socket,
                journal,
                owner: getuid().as_raw(),
            }
        }

        fn limits() -> BudgetLimits {
            BudgetLimits::create(8, 8, 4096, 256, 4096, 256).expect("limits")
        }

        fn ready_store(&self) -> BrokerStore {
            let mut store =
                BrokerStore::open(&self.journal, self.owner, Self::limits()).expect("store");
            let mut adapter = FakeAdapter::empty();
            let _ = reconcile(&mut store, &mut adapter, 1).expect("open");
            store
        }

        fn seed_active(&self, target: JobState) -> JobId {
            let mut store = self.ready_store();
            let allocated = store
                .allocate([0x71; 16], principal(), [0x72; 16], reservation(), 1)
                .expect("allocate");
            let sealed = store
                .transition(
                    allocated.job_id(),
                    allocated.revision(),
                    principal(),
                    allocated.boot_id(),
                    JobState::InputSealed,
                    2,
                )
                .expect("seal");
            let mut current = sealed;
            for (offset, next) in [JobState::Starting, JobState::Running, JobState::Terminating]
                .into_iter()
                .enumerate()
            {
                if current.state() == target {
                    break;
                }
                current = store
                    .transition(
                        current.job_id(),
                        current.revision(),
                        principal(),
                        current.boot_id(),
                        next,
                        3 + offset as u64,
                    )
                    .expect("advance");
                if current.state() == target {
                    break;
                }
            }
            assert_eq!(current.state(), target);
            current.job_id()
        }

        fn seed_terminal(&self, phase: OutputPhase) -> JobId {
            let mut store = self.ready_store();
            let allocated = store
                .allocate([0x81; 16], principal(), [0x82; 16], reservation(), 1)
                .expect("allocate");
            let mut current = allocated;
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
                current = store
                    .transition(
                        current.job_id(),
                        current.revision(),
                        principal(),
                        current.boot_id(),
                        next,
                        2 + offset as u64,
                    )
                    .expect("advance");
            }
            if phase != OutputPhase::None {
                current = store
                    .advance_output_phase(
                        current.job_id(),
                        current.revision(),
                        principal(),
                        current.boot_id(),
                        OutputPhase::Claimed,
                        20,
                    )
                    .expect("claimed");
                if phase == OutputPhase::Acked {
                    current = store
                        .advance_output_phase(
                            current.job_id(),
                            current.revision(),
                            principal(),
                            current.boot_id(),
                            OutputPhase::Acked,
                            21,
                        )
                        .expect("acked");
                }
            }
            current.job_id()
        }

        fn set_unacked_ttl(&self, ttl_ms: u64) {
            let text = fs::read_to_string(&self.config).expect("read").replacen(
                "unacked_ttl_ms=86400000",
                &format!("unacked_ttl_ms={ttl_ms}"),
                1,
            );
            fs::remove_file(&self.config).expect("remove");
            write_config(&self.config, &text);
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }

    static NEXT: AtomicU64 = AtomicU64::new(1);
    const JAVA_BYTES: &[u8] = b"approved java";
    const JAR_BYTES: &[u8] = b"approved jar";

    fn principal() -> Principal {
        Principal::create(1000, 1000)
    }

    fn reservation() -> Reservation {
        Reservation::create(100, 4, 1).expect("reservation")
    }

    fn pair() -> (OwnedFd, OwnedFd) {
        socketpair(
            AddressFamily::UNIX,
            SocketType::SEQPACKET,
            SocketFlags::CLOEXEC,
            None::<Protocol>,
        )
        .expect("socketpair")
    }

    fn claim() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::ClaimOutput, [4; 16], 1, [5; 32], 1).expect("claim")
    }

    fn ack() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::AckOutput, [4; 16], 1, [5; 32], 1).expect("ack")
    }

    fn seal() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::SealInput, [4; 16], 1, [5; 32], 1).expect("seal")
    }

    fn allocate_request() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::Allocate, [4; 16], 1, [5; 32], 1).expect("allocate")
    }

    fn start_request() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::Start, [4; 16], 1, [0; 32], 0).expect("start")
    }

    fn terminate_request() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::Terminate, [4; 16], 1, [0; 32], 0)
            .expect("terminate")
    }

    fn inspect_request() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::Inspect, [4; 16], 1, [0; 32], 0).expect("inspect")
    }

    fn quarantine_request() -> BrokerRequest {
        BrokerRequest::create(BrokerOperation::Quarantine, [4; 16], 1, [0; 32], 0)
            .expect("quarantine")
    }

    fn other_uid() -> u32 {
        let uid = getuid().as_raw();
        if uid <= 1 { 2 } else { uid - 1 }
    }

    #[allow(clippy::similar_names)]
    fn document(
        socket: &Path,
        journal: &Path,
        mounts: &Path,
        backend_uid: u32,
        backend_gid: u32,
        worker_uid: u32,
        worker_gid: u32,
    ) -> String {
        let runtime = socket.parent().expect("socket parent");
        format!(
            "backend_uid={backend_uid}\nbackend_gid={backend_gid}\nworker_uid={worker_uid}\nworker_gid={worker_gid}\nsocket_path={}\njournal_path={}\nmount_root={}\njobs=8\nmounts=8\nbytes=4096\ninodes=256\nquarantine_bytes=4096\nquarantine_inodes=256\njava_path={}\njava_sha256={}\njar_path={}\njar_sha256={}\nunacked_ttl_ms=86400000\n",
            socket.display(),
            journal.display(),
            mounts.display(),
            runtime.join("java").display(),
            hex(Sha256::digest(JAVA_BYTES).into()),
            runtime.join("app.jar").display(),
            hex(Sha256::digest(JAR_BYTES).into()),
        )
    }

    fn hex(bytes: [u8; 32]) -> String {
        use std::fmt::Write as _;
        let mut text = String::new();
        for byte in bytes {
            write!(text, "{byte:02x}").expect("string write");
        }
        text
    }

    fn write_runtime(directory: &Path) {
        write_file(&directory.join("java"), 0o555, JAVA_BYTES);
        write_file(&directory.join("app.jar"), 0o444, JAR_BYTES);
    }

    fn write_config(path: &Path, body: &str) {
        write_file(path, 0o600, body.as_bytes());
    }

    fn write_file(path: &Path, mode: u32, body: &[u8]) {
        fs::write(path, body).expect("write");
        fs::set_permissions(path, fs::Permissions::from_mode(mode)).expect("mode");
    }
}
