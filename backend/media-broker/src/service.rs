//! Daemon accept loop.
//!
//! RED: peer checks and opcode dispatch are not implemented. `reconcile_lost_ack`
//! is not an opcode.

use std::os::fd::AsFd;

use crate::protocol::{BrokerRequest, BrokerResult};

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ServeError {
    Unavailable,
    PeerDenied,
    RejectedFrame,
}

/// Closed operations a connection may invoke.
pub trait Effect {
    fn seal(&mut self, request: BrokerRequest, input: impl AsFd) -> BrokerResult;
    fn claim(&mut self, request: BrokerRequest) -> BrokerResult;
    fn acknowledge(&mut self, request: BrokerRequest) -> BrokerResult;
}

/// Fail-closed effect used by the daemon binary.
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

/// Runs the daemon from one config path.
///
/// # Errors
///
/// Returns `1` once startup exists. The RED stub returns `0`.
pub fn run<I, S>(_args: I) -> i32
where
    I: IntoIterator<Item = S>,
    S: AsRef<std::ffi::OsStr>,
{
    0
}

#[allow(clippy::similar_names)]
pub(crate) fn serve_connection(
    _socket: impl AsFd,
    _backend_uid: u32,
    _backend_gid: u32,
    _worker_uid: u32,
    _effect: &mut impl Effect,
) -> Result<BrokerResult, ServeError> {
    Err(ServeError::Unavailable)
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
