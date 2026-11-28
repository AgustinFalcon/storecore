//! Effective Ready attestation for MEDIA-NORMALIZE-003B-4C.
//!
//! ADR-001 only allows [`ReadyAttestation::Ready`] when live
//! `CPUQuotaPerSecUSec` is 100% and `RestrictAddressFamilies` denies
//! `AF_INET`/`AF_INET6`. Absence, a laxer value, or an unreadable value is
//! [`ReadyAttestation::Unavailable`]. This module does not close the factory
//! or `003B-4C`.

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ReadyAttestation {
    Ready,
    Unavailable,
    Unknown,
}

impl ReadyAttestation {
    #[must_use]
    pub fn from_wire(raw: &str) -> Self {
        match raw {
            "READY" => Self::Ready,
            "UNAVAILABLE" => Self::Unavailable,
            _ => Self::Unknown,
        }
    }

    /// Evaluate live PID 1 readings of `CPUQuotaPerSecUSec` and
    /// `RestrictAddressFamilies`.
    #[must_use]
    pub fn from_effective(cpu_quota: &str, address_families: &str) -> Self {
        if cpu_quota_is_100_percent(cpu_quota) && families_deny_inet(address_families) {
            Self::Ready
        } else {
            Self::Unavailable
        }
    }
}

fn cpu_quota_is_100_percent(value: &str) -> bool {
    let trimmed = value.trim();
    trimmed == "1000000"
        || trimmed == "1s"
        || trimmed == "1 s"
        || trimmed == "1000000us"
        || trimmed == "1,000,000"
}

/// Closed systemd `RestrictAddressFamilies` names. Unknown wire is `Unknown`.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
enum AddressFamily {
    Unix,
    Inet,
    Inet6,
    Netlink,
    Packet,
    Ax25,
    Ipx,
    AppleTalk,
    NetRom,
    Bridge,
    AtmPvc,
    X25,
    Rose,
    Decnet,
    NetBeui,
    Security,
    Key,
    Route,
    Ash,
    Econet,
    AtmSvc,
    Rds,
    Sna,
    Irda,
    Pppox,
    Wanpipe,
    Llc,
    Ib,
    Mpls,
    Can,
    Tipc,
    Bluetooth,
    Iucv,
    RxRpc,
    Isdn,
    Phonet,
    Ieee802154,
    Caif,
    Alg,
    Nfc,
    Vsock,
    Kcm,
    Qipcrtr,
    Smc,
    Xdp,
    Mctp,
    Unknown,
}

impl AddressFamily {
    fn from_wire(raw: &str) -> Self {
        match raw {
            "AF_UNIX" | "AF_LOCAL" => Self::Unix,
            "AF_INET" => Self::Inet,
            "AF_INET6" => Self::Inet6,
            "AF_NETLINK" => Self::Netlink,
            "AF_PACKET" => Self::Packet,
            "AF_AX25" => Self::Ax25,
            "AF_IPX" => Self::Ipx,
            "AF_APPLETALK" => Self::AppleTalk,
            "AF_NETROM" => Self::NetRom,
            "AF_BRIDGE" => Self::Bridge,
            "AF_ATMPVC" => Self::AtmPvc,
            "AF_X25" => Self::X25,
            "AF_ROSE" => Self::Rose,
            "AF_DECNET" => Self::Decnet,
            "AF_NETBEUI" => Self::NetBeui,
            "AF_SECURITY" => Self::Security,
            "AF_KEY" => Self::Key,
            "AF_ROUTE" => Self::Route,
            "AF_ASH" => Self::Ash,
            "AF_ECONET" => Self::Econet,
            "AF_ATMSVC" => Self::AtmSvc,
            "AF_RDS" => Self::Rds,
            "AF_SNA" => Self::Sna,
            "AF_IRDA" => Self::Irda,
            "AF_PPPOX" => Self::Pppox,
            "AF_WANPIPE" => Self::Wanpipe,
            "AF_LLC" => Self::Llc,
            "AF_IB" => Self::Ib,
            "AF_MPLS" => Self::Mpls,
            "AF_CAN" => Self::Can,
            "AF_TIPC" => Self::Tipc,
            "AF_BLUETOOTH" => Self::Bluetooth,
            "AF_IUCV" => Self::Iucv,
            "AF_RXRPC" => Self::RxRpc,
            "AF_ISDN" => Self::Isdn,
            "AF_PHONET" => Self::Phonet,
            "AF_IEEE802154" => Self::Ieee802154,
            "AF_CAIF" => Self::Caif,
            "AF_ALG" => Self::Alg,
            "AF_NFC" => Self::Nfc,
            "AF_VSOCK" => Self::Vsock,
            "AF_KCM" => Self::Kcm,
            "AF_QIPCRTR" => Self::Qipcrtr,
            "AF_SMC" => Self::Smc,
            "AF_XDP" => Self::Xdp,
            "AF_MCTP" => Self::Mctp,
            _ => Self::Unknown,
        }
    }

    fn is_inet(self) -> bool {
        matches!(self, Self::Inet | Self::Inet6)
    }
}

fn families_deny_inet(value: &str) -> bool {
    let trimmed = value.trim();
    if trimmed.is_empty() || trimmed == "~" {
        return false;
    }
    // systemd dump uses one leading `~` for the whole deny-list:
    // `~AF_INET AF_INET6` means both families are denied.
    let deny_list = trimmed.starts_with('~');
    let families: Vec<AddressFamily> = trimmed
        .trim_start_matches('~')
        .split_whitespace()
        .map(|token| {
            AddressFamily::from_wire(
                &token
                    .trim_start_matches('~')
                    .trim_matches(|c| c == '"' || c == '\'')
                    .to_ascii_uppercase(),
            )
        })
        .collect();
    if families.is_empty()
        || families
            .iter()
            .any(|family| *family == AddressFamily::Unknown)
    {
        return false;
    }
    if deny_list {
        return families.iter().any(|family| *family == AddressFamily::Inet)
            && families
                .iter()
                .any(|family| *family == AddressFamily::Inet6);
    }
    !families.iter().any(|family| family.is_inet())
}

#[cfg(test)]
mod tests {
    use super::ReadyAttestation;

    #[test]
    fn from_wire_ready_is_the_ready_literal() {
        assert_eq!(
            ReadyAttestation::from_wire("UNAVAILABLE"),
            ReadyAttestation::Unavailable
        );
        assert_eq!(
            ReadyAttestation::from_wire("READY"),
            ReadyAttestation::Ready
        );
        assert_eq!(
            ReadyAttestation::from_wire("unknown"),
            ReadyAttestation::Unknown
        );
        assert_eq!(
            ReadyAttestation::from_wire("ready"),
            ReadyAttestation::Unknown
        );
    }

    #[test]
    fn unbounded_cpu_quota_is_unavailable() {
        for cpu in ["", "~", "infinity", "n/a", "N/A", "100%"] {
            assert_eq!(
                ReadyAttestation::from_effective(cpu, "~AF_INET AF_INET6"),
                ReadyAttestation::Unavailable,
                "cpu {cpu:?}"
            );
        }
    }

    #[test]
    fn unrestricted_address_families_is_unavailable() {
        for families in [
            "",
            "~",
            "n/a",
            "yes",
            "error",
            "AF_INET,",
            "AF_INET6/AF_INET",
            "~AF_INET AF_INET6 n/a",
        ] {
            assert_eq!(
                ReadyAttestation::from_effective("1000000", families),
                ReadyAttestation::Unavailable,
                "families {families:?}"
            );
        }
    }

    #[test]
    fn hundred_percent_quota_and_inet_deny_list_are_ready() {
        assert_eq!(
            ReadyAttestation::from_effective("1000000", "~AF_INET AF_INET6"),
            ReadyAttestation::Ready
        );
        assert_eq!(
            ReadyAttestation::from_effective("1s", "~AF_INET ~AF_INET6"),
            ReadyAttestation::Ready
        );
        assert_eq!(
            ReadyAttestation::from_effective("1000000", "AF_UNIX AF_NETLINK"),
            ReadyAttestation::Ready
        );
    }

    #[test]
    fn allow_list_that_includes_inet_is_unavailable() {
        assert_eq!(
            ReadyAttestation::from_effective("1000000", "AF_UNIX AF_INET AF_INET6"),
            ReadyAttestation::Unavailable
        );
    }
}
