//! Daemon accept loop.
//!
//! Each connection is authenticated with `SO_PEERCRED` against the configured
//! backend uid and gid before the frame is read. The worker uid is rejected
//! with [`BrokerResult::PeerDenied`] and the request is left queued. Only
//! [`BrokerOperation::SealInput`], [`BrokerOperation::ClaimOutput`] and
//! [`BrokerOperation::AckOutput`] reach an [`Effect`]. `reconcile_lost_ack` is
//! not an opcode. Unknown framing is answered [`BrokerResult::Rejected`] and
//! does not call the effect. The binary's effect is [`ClosedDispatcher`]: this
//! slice does not wire the production runtime adapter, so a recognized
//! operation still has no store, mount or systemd effect.

use std::mem::MaybeUninit;
use std::os::fd::{AsFd, OwnedFd};
use std::path::Path;

use rustix::io::IoSliceMut;
use rustix::net::sockopt::socket_peercred;
use rustix::net::{
    RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, ReturnFlags, SocketFlags, accept_with,
    recvmsg,
};

use crate::config::DaemonConfig;
use crate::listen::bind_for_daemon;
use crate::protocol::{
    BrokerOperation, BrokerRequest, BrokerResponse, BrokerResult, REQUEST_LENGTH,
};
use crate::transport::{TransportError, send_response};

const DENIAL_REVISION: u64 = 1;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ServeError {
    Unavailable,
    PeerDenied,
    RejectedFrame,
}

/// Closed operations a connection may invoke. Anything else never reaches this
/// trait.
pub trait Effect {
    fn seal(&mut self, request: BrokerRequest, input: impl AsFd) -> BrokerResult;
    fn claim(&mut self, request: BrokerRequest) -> BrokerResult;
    fn acknowledge(&mut self, request: BrokerRequest) -> BrokerResult;
}

/// Fail-closed effect used by the daemon binary. Recognized operations are
/// answered `Rejected` and do not touch the journal, mounts or systemd.
#[derive(Clone, Copy, Debug, Default)]
pub struct ClosedDispatcher;

impl Effect for ClosedDispatcher {
    fn seal(&mut self, _request: BrokerRequest, _input: impl AsFd) -> BrokerResult {
        BrokerResult::Rejected
    }

    fn claim(&mut self, _request: BrokerRequest) -> BrokerResult {
        BrokerResult::Rejected
    }

    fn acknowledge(&mut self, _request: BrokerRequest) -> BrokerResult {
        BrokerResult::Rejected
    }
}

struct Running {
    config: DaemonConfig,
    listener: OwnedFd,
}

/// Runs the daemon from one config path. The owner check is [`crate::config::ROOT_OWNER`].
///
/// # Errors
///
/// Returns `1` when the arguments, the config or the socket bind fail. A
/// listening daemon returns `1` only when `accept` itself fails. One rejected
/// connection does not stop the process.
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
    let Ok(running) = prepare(Path::new(path.as_ref())) else {
        return 1;
    };
    serve_forever(&running)
}

fn prepare(path: &Path) -> Result<Running, ServeError> {
    let config = DaemonConfig::load(path).map_err(|_| ServeError::Unavailable)?;
    let listener = bind_for_daemon(config.socket_path()).map_err(|_| ServeError::Unavailable)?;
    Ok(Running { config, listener })
}

fn serve_forever(running: &Running) -> i32 {
    loop {
        let Ok(connection) = accept_with(&running.listener, SocketFlags::CLOEXEC) else {
            return 1;
        };
        let mut effect = ClosedDispatcher;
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
    let result = match request.operation() {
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
        BrokerOperation::Unknown => return reject_frame(socket.as_fd()),
    };
    let result = if result == BrokerResult::Unknown {
        BrokerResult::Rejected
    } else {
        result
    };
    let response = BrokerResponse::create(result, request.job_id(), request.revision())
        .ok_or(ServeError::Unavailable)?;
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
    use super::{ClosedDispatcher, Effect, ServeError, run, serve_connection};
    use crate::protocol::{BrokerOperation, BrokerRequest, BrokerResult, REQUEST_LENGTH};
    use crate::transport::{receive_response, send_request};
    use rustix::fd::OwnedFd;
    use rustix::net::{
        AddressFamily, Protocol, RecvFlags, SendFlags, SocketFlags, SocketType, send, socketpair,
    };
    use rustix::process::{getgid, getuid};
    use std::fs::File;
    use std::os::fd::AsFd;
    use std::os::unix::fs::PermissionsExt;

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

    #[derive(Default)]
    struct Recording {
        calls: u32,
        last: Option<BrokerOperation>,
    }

    impl Effect for Recording {
        fn seal(&mut self, request: BrokerRequest, _input: impl AsFd) -> BrokerResult {
            self.note(request);
            BrokerResult::Rejected
        }

        fn claim(&mut self, request: BrokerRequest) -> BrokerResult {
            self.note(request);
            BrokerResult::Rejected
        }

        fn acknowledge(&mut self, request: BrokerRequest) -> BrokerResult {
            self.note(request);
            BrokerResult::Rejected
        }
    }

    impl Recording {
        fn note(&mut self, request: BrokerRequest) {
            self.calls += 1;
            self.last = Some(request.operation());
        }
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

    fn other_uid() -> u32 {
        let uid = getuid().as_raw();
        if uid <= 1 { 2 } else { uid - 1 }
    }
}
