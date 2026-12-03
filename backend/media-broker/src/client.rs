//! Unprivileged `storecore-media-broker-client`.
//!
//! Lives in this workspace (D4). Argv is closed: exactly one absolute Unix
//! socket path. Stdin is the v1 request frame plus, for [`BrokerOperation::SealInput`]
//! only, the ingress bytes that become one regular file descriptor. Other
//! opcodes send the frame with no ancillary data. Stdout is the v1 response
//! frame. The helper never loads JNA, never takes commands or unit names, and
//! does not enable Ready.

use std::ffi::OsStr;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::os::fd::AsFd;
use std::os::unix::fs::OpenOptionsExt;
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};

use rustix::net::{AddressFamily, SocketAddrUnix, SocketFlags, SocketType, connect, socket_with};

use crate::protocol::{BrokerOperation, BrokerRequest, REQUEST_LENGTH, RESPONSE_LENGTH};
use crate::transport::{receive_response, send_request, send_request_frame};

static NEXT_INGRESS: AtomicU64 = AtomicU64::new(1);

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ClientError {
    Arguments,
    Unavailable,
    Truncated,
    ExcessInput,
    InvalidFrame,
}

/// Runs the helper from argv. Exit `0` is a complete response on stdout.
#[must_use]
pub fn run<I, S>(args: I) -> i32
where
    I: IntoIterator<Item = S>,
    S: AsRef<OsStr>,
{
    match exchange(args, std::io::stdin().lock(), std::io::stdout().lock()) {
        Ok(()) => 0,
        Err(_) => 1,
    }
}

fn exchange<I, S, In, Out>(args: I, mut input: In, mut output: Out) -> Result<(), ClientError>
where
    I: IntoIterator<Item = S>,
    S: AsRef<OsStr>,
    In: Read,
    Out: Write,
{
    let socket_path = socket_arg(args)?;
    let request = read_request(&mut input)?;
    let ingress = match request.operation() {
        BrokerOperation::SealInput => {
            let payload = read_payload(&mut input, request.size())?;
            ensure_eof(&mut input)?;
            Some(ingress_from_bytes(&payload)?)
        }
        BrokerOperation::Unknown => return Err(ClientError::InvalidFrame),
        BrokerOperation::AckOutput
        | BrokerOperation::ClaimOutput
        | BrokerOperation::Allocate
        | BrokerOperation::Start
        | BrokerOperation::Terminate
        | BrokerOperation::Inspect
        | BrokerOperation::Quarantine => {
            ensure_eof(&mut input)?;
            None
        }
    };
    let socket = connect_seqpacket(&socket_path)?;
    match ingress {
        Some(file) => {
            send_request(&socket, request, file.as_fd()).map_err(|_| ClientError::Unavailable)?;
        }
        None => {
            send_request_frame(&socket, request).map_err(|_| ClientError::Unavailable)?;
        }
    }
    let response = receive_response(&socket).map_err(|_| ClientError::Unavailable)?;
    let bytes = response.encode();
    output
        .write_all(&bytes)
        .map_err(|_| ClientError::Unavailable)?;
    output.flush().map_err(|_| ClientError::Unavailable)?;
    debug_assert_eq!(bytes.len(), RESPONSE_LENGTH);
    Ok(())
}

fn socket_arg<I, S>(args: I) -> Result<std::path::PathBuf, ClientError>
where
    I: IntoIterator<Item = S>,
    S: AsRef<OsStr>,
{
    let mut args = args.into_iter();
    let Some(path) = args.next() else {
        return Err(ClientError::Arguments);
    };
    if args.next().is_some() {
        return Err(ClientError::Arguments);
    }
    let path = Path::new(path.as_ref());
    if !path.is_absolute() || path.as_os_str().is_empty() {
        return Err(ClientError::Arguments);
    }
    Ok(path.to_path_buf())
}

fn connect_seqpacket(path: &Path) -> Result<rustix::fd::OwnedFd, ClientError> {
    let address = SocketAddrUnix::new(path).map_err(|_| ClientError::Unavailable)?;
    let fd = socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None::<rustix::net::Protocol>,
    )
    .map_err(|_| ClientError::Unavailable)?;
    connect(&fd, &address).map_err(|_| ClientError::Unavailable)?;
    Ok(fd)
}

fn read_request(input: &mut impl Read) -> Result<BrokerRequest, ClientError> {
    let mut header = [0_u8; REQUEST_LENGTH];
    input
        .read_exact(&mut header)
        .map_err(|_| ClientError::Truncated)?;
    BrokerRequest::decode(&header).map_err(|_| ClientError::InvalidFrame)
}

fn read_payload(input: &mut impl Read, size: u64) -> Result<Vec<u8>, ClientError> {
    let size = usize::try_from(size).map_err(|_| ClientError::InvalidFrame)?;
    let mut payload = vec![0_u8; size];
    input
        .read_exact(&mut payload)
        .map_err(|_| ClientError::Truncated)?;
    Ok(payload)
}

fn ensure_eof(input: &mut impl Read) -> Result<(), ClientError> {
    let mut extra = [0_u8; 1];
    match input.read(&mut extra) {
        Ok(0) => Ok(()),
        Ok(_) => Err(ClientError::ExcessInput),
        Err(_) => Err(ClientError::Unavailable),
    }
}

fn ingress_from_bytes(payload: &[u8]) -> Result<File, ClientError> {
    let id = NEXT_INGRESS.fetch_add(1, Ordering::Relaxed);
    let path = std::env::temp_dir().join(format!(
        "storecore-media-broker-client-{}-{id}",
        std::process::id()
    ));
    let mut file = OpenOptions::new()
        .read(true)
        .write(true)
        .create_new(true)
        .mode(0o600)
        .open(&path)
        .map_err(|_| ClientError::Unavailable)?;
    let _ = fs::remove_file(&path);
    file.write_all(payload)
        .map_err(|_| ClientError::Unavailable)?;
    file.flush().map_err(|_| ClientError::Unavailable)?;
    file.seek(SeekFrom::Start(0))
        .map_err(|_| ClientError::Unavailable)?;
    Ok(file)
}

#[cfg(test)]
mod tests {
    use super::{ClientError, exchange, run};
    use crate::protocol::{BrokerOperation, BrokerRequest, BrokerResponse, BrokerResult};
    use crate::transport::{receive_request, send_response};
    use rustix::net::{
        AddressFamily, SocketAddrUnix, SocketFlags, SocketType, accept_with, bind, listen,
        socket_with,
    };
    use rustix::process::{getgid, getuid};
    use std::fs;
    use std::io::Cursor;
    use std::os::unix::fs::PermissionsExt;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::thread;

    static NEXT: AtomicU64 = AtomicU64::new(1);

    #[test]
    fn missing_relative_or_extra_argv_is_rejected() {
        assert_eq!(run(std::iter::empty::<&std::ffi::OsStr>()), 1);
        assert_eq!(run(["broker.sock"]), 1);
        assert_eq!(run(["/tmp/broker.sock", "/tmp/other"]), 1);
    }

    #[test]
    fn seal_sends_exactly_one_regular_descriptor_and_writes_the_response() {
        let listener = Listener::bind();
        let payload = b"ingress-bytes";
        let request = BrokerRequest::create(
            BrokerOperation::SealInput,
            [3; 16],
            1,
            [9; 32],
            payload.len() as u64,
        )
        .expect("seal");
        let mut stdin = request.encode().to_vec();
        stdin.extend_from_slice(payload);
        let path = listener.path.clone();
        let worker = thread::spawn(move || {
            let mut stdout = Vec::new();
            exchange([path.as_os_str()], Cursor::new(stdin), &mut stdout).map(|()| stdout)
        });
        let connection = accept_with(&listener.fd, SocketFlags::CLOEXEC).expect("accept");
        let received = receive_request(
            &connection,
            crate::transport::ExpectedPeer::create(getuid().as_raw(), getgid().as_raw()),
        )
        .expect("receive");
        assert_eq!(received.request(), request);
        let mut from_fd = [0_u8; 13];
        rustix::io::read(received.input(), &mut from_fd).expect("read fd");
        assert_eq!(&from_fd, payload);
        let response =
            BrokerResponse::create(BrokerResult::SnapshotAccepted, [3; 16], 1).expect("response");
        send_response(&connection, response).expect("respond");
        let stdout = worker.join().expect("join").expect("helper");
        assert_eq!(stdout, response.encode());
        drop(listener);
    }

    #[test]
    fn identity_only_sends_no_descriptor() {
        let listener = Listener::bind();
        let request = BrokerRequest::create(BrokerOperation::Inspect, [4; 16], 1, [0; 32], 0)
            .expect("inspect");
        let path = listener.path.clone();
        let stdin = request.encode().to_vec();
        let worker = thread::spawn(move || {
            let mut stdout = Vec::new();
            exchange([path.as_os_str()], Cursor::new(stdin), &mut stdout).map(|()| stdout)
        });
        let connection = accept_with(&listener.fd, SocketFlags::CLOEXEC).expect("accept");
        let mut payload = [0_u8; crate::protocol::REQUEST_LENGTH + 1];
        let mut slices = [std::io::IoSliceMut::new(&mut payload)];
        let mut space = [std::mem::MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(2))];
        let mut ancillary = rustix::net::RecvAncillaryBuffer::new(&mut space);
        let received = rustix::net::recvmsg(
            &connection,
            &mut slices,
            &mut ancillary,
            rustix::net::RecvFlags::CMSG_CLOEXEC,
        )
        .expect("recv");
        assert_eq!(received.bytes, crate::protocol::REQUEST_LENGTH);
        assert!(ancillary.drain().next().is_none());
        let response =
            BrokerResponse::create(BrokerResult::Inspected, [4; 16], 1).expect("response");
        send_response(&connection, response).expect("respond");
        let stdout = worker.join().expect("join").expect("helper");
        assert_eq!(stdout, response.encode());
        drop(listener);
    }

    #[test]
    fn extra_stdin_on_inspect_is_rejected_before_connect() {
        let request = BrokerRequest::create(BrokerOperation::Inspect, [4; 16], 1, [0; 32], 0)
            .expect("inspect");
        let mut stdin = request.encode().to_vec();
        stdin.push(1);
        let mut stdout = Vec::new();
        assert_eq!(
            exchange(
                ["/tmp/does-not-matter"].as_slice(),
                Cursor::new(stdin),
                &mut stdout
            ),
            Err(ClientError::ExcessInput)
        );
        assert_eq!(stdout, [] as [u8; 0]);
    }

    #[test]
    fn truncated_stdin_is_rejected() {
        let mut stdout = Vec::new();
        assert_eq!(
            exchange(
                ["/tmp/does-not-matter"].as_slice(),
                Cursor::new(*b"SCM"),
                &mut stdout
            ),
            Err(ClientError::Truncated)
        );
    }

    struct Listener {
        fd: rustix::fd::OwnedFd,
        path: PathBuf,
        root: PathBuf,
    }

    impl Listener {
        fn bind() -> Self {
            let id = NEXT.fetch_add(1, Ordering::Relaxed);
            let root = std::env::temp_dir().join(format!(
                "storecore-media-broker-client-listen-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&root).expect("root");
            fs::set_permissions(&root, fs::Permissions::from_mode(0o700)).expect("mode");
            let path = root.join("broker.sock");
            let fd = socket_with(
                AddressFamily::UNIX,
                SocketType::SEQPACKET,
                SocketFlags::CLOEXEC,
                None::<rustix::net::Protocol>,
            )
            .expect("socket");
            let address = SocketAddrUnix::new(&path).expect("addr");
            bind(&fd, &address).expect("bind");
            listen(&fd, 1).expect("listen");
            Self { fd, path, root }
        }
    }

    impl Drop for Listener {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.root);
        }
    }
}
