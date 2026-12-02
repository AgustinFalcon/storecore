use std::collections::{BTreeMap, VecDeque};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use super::{
    CgroupView, InventoryError, ListUnitsRequest, ListedUnit, MountView, ProductionAdapter,
    UnitLister, UnitPatterns, UnitView, aggregate, classify_mounts, classify_units,
    parse_mountinfo, read_cgroups,
};
use crate::reconcile::{AdapterError, ObservedJob, RuntimeAdapter, RuntimeState};
use crate::runtime::ApprovedRuntime;
use crate::state::{JobId, Principal};
use crate::systemd::{SystemdControl, SystemdError, TransientUnits};
use crate::unit::{UnitKind, UnitState};
use sha2::{Digest, Sha256};

static NEXT: AtomicU64 = AtomicU64::new(1);

const ROOT: &str = "/run/storecore_media/jobs";
const OTHER_ROOT: &str = "/srv/media/jobs";
const WORKER: Principal = Principal::create(2102, 2102);

fn job(byte: u8) -> JobId {
    JobId::create([byte; 16]).expect("job")
}

fn hex(byte: u8) -> String {
    format!("{byte:02x}").repeat(16)
}

fn good_super() -> String {
    "rw,size=49152k,nr_inodes=1024,mode=3770,gid=2102".to_owned()
}

fn mount_line(
    id: u32,
    mount_point: &str,
    options: &str,
    fstype: &str,
    super_options: &str,
) -> String {
    format!("{id} 1 0:42 / {mount_point} {options} - {fstype} tmpfs {super_options}\n")
}

fn tmpfs_line(id: u32, mount_point: &str) -> String {
    mount_line(
        id,
        mount_point,
        "rw,nosuid,nodev,noexec,relatime",
        "tmpfs",
        &good_super(),
    )
}

fn entries(text: &str) -> Vec<super::MountEntry> {
    parse_mountinfo(text.as_bytes()).expect("mountinfo")
}

fn listed(name: &str, load: &str, active: &str) -> ListedUnit {
    ListedUnit {
        name: name.to_owned(),
        load_state: load.to_owned(),
        active_state: active.to_owned(),
    }
}

fn worker_unit(byte: u8, active: &str) -> ListedUnit {
    listed(
        &format!("storecore-media-{}.service", hex(byte)),
        "loaded",
        active,
    )
}

fn mount_unit(root_stem: &str, byte: u8, active: &str) -> ListedUnit {
    listed(
        &format!("{root_stem}-{}.mount", hex(byte)),
        "loaded",
        active,
    )
}

fn fixture_dir() -> PathBuf {
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    let dir = std::env::temp_dir().join(format!(
        "storecore-media-broker-inventory-{}-{id}",
        std::process::id()
    ));
    fs::create_dir_all(&dir).expect("fixture dir");
    dir
}

fn cgroup_root(groups: &[(&str, &str, &[&str])]) -> PathBuf {
    let root = fixture_dir();
    fs::create_dir_all(root.join("system.slice")).expect("slice");
    fs::create_dir_all(root.join("system.slice/ssh.service")).expect("foreign");
    for (name, procs, children) in groups {
        let group = root.join("system.slice").join(name);
        fs::create_dir_all(&group).expect("group");
        fs::write(group.join("cgroup.procs"), procs).expect("procs");
        for child in *children {
            fs::create_dir_all(group.join(child)).expect("child");
        }
    }
    root
}

fn worker_group(byte: u8) -> String {
    format!("storecore-media-{}.service", hex(byte))
}

#[test]
fn default_root_derives_the_two_fixed_patterns() {
    let patterns = UnitPatterns::derive(Path::new(ROOT)).expect("patterns");
    assert_eq!(
        patterns.as_array(),
        [
            "storecore-media-*.service",
            "run-storecore_media-jobs-*.mount"
        ]
    );
}

#[test]
fn non_default_mount_root_derives_its_own_escaped_pattern() {
    let patterns = UnitPatterns::derive(Path::new(OTHER_ROOT)).expect("patterns");
    assert_eq!(
        patterns.as_array(),
        ["storecore-media-*.service", "srv-media-jobs-*.mount"]
    );
    assert!(
        !patterns
            .as_array()
            .contains(&"run-storecore_media-jobs-*.mount")
    );
}

#[test]
fn roots_that_need_backslash_escapes_or_are_not_absolute_are_rejected() {
    for root in [
        "/srv/media-jobs",
        "/srv/media jobs",
        "/srv/mediá",
        "/",
        "relative/jobs",
        "/srv/../etc",
    ] {
        assert_eq!(
            UnitPatterns::derive(Path::new(root)),
            Err(InventoryError::InvalidMountRoot),
            "{root}"
        );
    }
}

#[test]
fn list_units_request_accepts_exactly_the_two_derived_patterns() {
    let patterns = UnitPatterns::derive(Path::new(OTHER_ROOT)).expect("patterns");
    let request = ListUnitsRequest::new(
        &patterns,
        &["storecore-media-*.service", "srv-media-jobs-*.mount"],
    )
    .expect("request");
    assert_eq!(
        request.patterns(),
        ["storecore-media-*.service", "srv-media-jobs-*.mount"]
    );
    assert_eq!(
        ListUnitsRequest::derive(&patterns).patterns(),
        request.patterns()
    );
}

#[test]
fn list_units_request_rejects_any_other_pattern_before_the_bus() {
    let patterns = UnitPatterns::derive(Path::new(OTHER_ROOT)).expect("patterns");
    let cases: &[&[&str]] = &[
        &[],
        &["storecore-media-*.service"],
        &["srv-media-jobs-*.mount"],
        &["storecore-media-*"],
        &["*"],
        &["*.service", "*.mount"],
        &[
            "storecore-media-*.service",
            "run-storecore_media-jobs-*.mount",
        ],
        &[
            "storecore-media-*.service",
            "srv-media-jobs-*.mount",
            "ssh.service",
        ],
        &["srv-media-jobs-*.mount", "storecore-media-*.service"],
        &["storecore-media-*.service", "srv-media-*.mount"],
        &[
            "storecore-media-*.service",
            "srv-media-jobs-*.mount",
            "srv-media-jobs-*.mount",
        ],
    ];
    for requested in cases {
        assert_eq!(
            ListUnitsRequest::new(&patterns, requested).err(),
            Some(InventoryError::PatternNotAllowed),
            "{requested:?}"
        );
    }
}

#[test]
fn list_units_by_patterns_is_not_a_client_selectable_dbus_method() {
    use crate::systemd::DbusMethod;
    for wire in [4_u8, 5, 6, 255] {
        assert_eq!(DbusMethod::from_wire(wire), DbusMethod::Unknown);
    }
}

#[test]
fn parses_a_real_tmpfs_line_with_kernel_escapes() {
    let text = format!(
        "{}36 35 98:0 /mnt1 /with\\040space rw - ext4 /dev/root\\040x rw\n",
        tmpfs_line(171, "/run/storecore_media/jobs/abc")
    );
    let parsed = entries(&text);
    assert_eq!(parsed.len(), 2);
    assert_eq!(
        parsed[0].mount_point(),
        Path::new("/run/storecore_media/jobs/abc")
    );
    assert_eq!(parsed[0].fstype(), "tmpfs");
    assert_eq!(parsed[0].source(), b"tmpfs");
    assert_eq!(parsed[1].mount_point(), Path::new("/with space"));
    assert_eq!(parsed[1].source(), b"/dev/root x");
}

#[test]
fn parses_optional_fields_before_the_separator() {
    let text = "36 35 98:0 /mnt1 /mnt2 rw,noatime master:1 shared:2 - ext3 /dev/root rw\n";
    let parsed = entries(text);
    assert_eq!(parsed[0].fstype(), "ext3");
}

#[test]
fn illegible_or_truncated_mountinfo_fails_whole_not_partial() {
    let good = tmpfs_line(1, "/run/storecore_media/jobs/x");
    let cases = [
        String::new(),
        good.trim_end().to_owned(),
        format!("{good}garbage line\n"),
        format!("{good}1 2 3\n"),
        format!("{good}\n"),
        format!("{good}x 1 0:42 / /m rw - tmpfs tmpfs rw\n"),
        format!("{good}2 1 042 / /m rw - tmpfs tmpfs rw\n"),
        format!("{good}2 1 0:42 / /m rw tmpfs tmpfs rw\n"),
        format!("{good}2 1 0:42 / /m rw - tmpfs tmpfs\n"),
        format!("{good}2 1 0:42 / /m\\9 rw - tmpfs tmpfs rw\n"),
        format!("{good}2 1 0:42 / /m\\04 rw - tmpfs tmpfs rw\n"),
        format!("{good}2 1 0:42 / /m\\777 rw - tmpfs tmpfs rw\n"),
        format!("{good}2 1 0:42 / /m rw - tmpfs tmpfs rw extra\n"),
    ];
    for text in cases {
        assert_eq!(
            parse_mountinfo(text.as_bytes()).err(),
            Some(InventoryError::Unavailable),
            "{text:?}"
        );
    }
}

#[test]
fn exact_tmpfs_at_the_derived_where_is_visible() {
    let text = tmpfs_line(1, &format!("{ROOT}/{}", hex(7)));
    let views = classify_mounts(&entries(&text), Path::new(ROOT), WORKER).expect("views");
    assert_eq!(views, BTreeMap::from([(job(7), MountView::Exact)]));
}

#[test]
fn mounts_outside_the_root_or_the_root_itself_are_not_inventory() {
    let text = format!(
        "{}{}{}{}",
        tmpfs_line(1, ROOT),
        tmpfs_line(2, "/run/storecore_media"),
        tmpfs_line(3, &format!("{ROOT}x/{}", hex(7))),
        tmpfs_line(4, "/home/user"),
    );
    let views = classify_mounts(&entries(&text), Path::new(ROOT), WORKER).expect("views");
    assert!(views.is_empty());
}

#[test]
fn foreign_owner_other_type_or_other_options_under_the_root_are_unknown() {
    let where_path = format!("{ROOT}/{}", hex(7));
    let foreign_group = mount_line(
        1,
        &where_path,
        "rw,nosuid,nodev,noexec,relatime",
        "tmpfs",
        "rw,size=49152k,nr_inodes=1024,mode=3770,gid=2000",
    );
    let foreign_user = mount_line(
        2,
        &where_path,
        "rw,nosuid,nodev,noexec,relatime",
        "tmpfs",
        "rw,size=49152k,nr_inodes=1024,mode=3770,uid=1000,gid=2102",
    );
    let other_type = mount_line(
        3,
        &where_path,
        "rw,nosuid,nodev,noexec,relatime",
        "ext4",
        &good_super(),
    );
    let exec_allowed = mount_line(
        4,
        &where_path,
        "rw,nosuid,nodev,relatime",
        "tmpfs",
        &good_super(),
    );
    let other_mode = mount_line(
        5,
        &where_path,
        "rw,nosuid,nodev,noexec,relatime",
        "tmpfs",
        "rw,size=49152k,nr_inodes=1024,mode=777,gid=2102",
    );
    let other_size = mount_line(
        6,
        &where_path,
        "rw,nosuid,nodev,noexec,relatime",
        "tmpfs",
        "rw,size=1024000k,nr_inodes=1024,mode=3770,gid=2102",
    );
    for line in [
        foreign_group,
        foreign_user,
        other_type,
        exec_allowed,
        other_mode,
        other_size,
    ] {
        let views = classify_mounts(&entries(&line), Path::new(ROOT), WORKER).expect("views");
        assert_eq!(
            views,
            BTreeMap::from([(job(7), MountView::Anomalous)]),
            "{line}"
        );
    }
}

#[test]
fn nested_or_stacked_or_oddly_escaped_mounts_are_unknown_for_their_job() {
    let hex7 = hex(7);
    let nested = tmpfs_line(1, &format!("{ROOT}/{hex7}/sub"));
    let stacked = format!(
        "{}{}",
        tmpfs_line(1, &format!("{ROOT}/{hex7}")),
        tmpfs_line(2, &format!("{ROOT}/{hex7}"))
    );
    let odd = tmpfs_line(1, &format!("{ROOT}/{hex7}\\040x"));
    let newline = tmpfs_line(1, &format!("{ROOT}/{hex7}\\012"));
    for text in [nested, stacked, odd, newline] {
        let views = classify_mounts(&entries(&text), Path::new(ROOT), WORKER).expect("views");
        assert_eq!(
            views,
            BTreeMap::from([(job(7), MountView::Anomalous)]),
            "{text}"
        );
    }
}

#[test]
fn a_mount_under_the_root_with_no_job_identity_is_never_omitted() {
    for suffix in [
        "foo",
        "ABABABABABABABABABABABABABABABAB",
        "0000000000000000000000000000000",
        &"0".repeat(32),
    ] {
        let text = tmpfs_line(1, &format!("{ROOT}/{suffix}"));
        assert_eq!(
            classify_mounts(&entries(&text), Path::new(ROOT), WORKER).err(),
            Some(InventoryError::Unclassifiable),
            "{suffix}"
        );
    }
}

#[test]
fn non_default_root_classifies_its_own_mounts_only() {
    let text = format!(
        "{}{}",
        tmpfs_line(1, &format!("{OTHER_ROOT}/{}", hex(9))),
        tmpfs_line(2, &format!("{ROOT}/{}", hex(8))),
    );
    let views = classify_mounts(&entries(&text), Path::new(OTHER_ROOT), WORKER).expect("views");
    assert_eq!(views, BTreeMap::from([(job(9), MountView::Exact)]));
}

#[test]
fn units_are_attributed_by_exact_derived_name() {
    let patterns = UnitPatterns::derive(Path::new(ROOT)).expect("patterns");
    let units = vec![
        worker_unit(1, "active"),
        mount_unit("run-storecore_media-jobs", 1, "active"),
        worker_unit(2, "failed"),
        mount_unit("run-storecore_media-jobs", 3, "inactive"),
    ];
    let views = classify_units(&units, &patterns).expect("views");
    assert_eq!(
        views.get(&job(1)),
        Some(&UnitView::new(
            Some(UnitState::Active),
            Some(UnitState::Active)
        ))
    );
    assert_eq!(
        views.get(&job(2)),
        Some(&UnitView::new(Some(UnitState::Failed), None))
    );
    assert_eq!(
        views.get(&job(3)),
        Some(&UnitView::new(None, Some(UnitState::Inactive)))
    );
    assert_eq!(views.len(), 3);
}

#[test]
fn a_similarly_named_unit_is_not_conflated_with_the_derived_one() {
    let patterns = UnitPatterns::derive(Path::new(ROOT)).expect("patterns");
    let derived = worker_unit(1, "active");
    for name in [
        "storecore-media-foo.service".to_owned(),
        format!("storecore-media-{}x.service", hex(1)),
        format!("storecore-media-{}.service", hex(0xab).to_uppercase()),
        format!("storecore-media-{}.mount", hex(1)),
        format!("run-storecore_media-jobs-{}-extra.mount", hex(1)),
        format!("run-storecore_media-other-{}.mount", hex(1)),
        "ssh.service".to_owned(),
        format!("storecore-media-{}.service", "0".repeat(32)),
    ] {
        let units = vec![derived.clone(), listed(&name, "loaded", "active")];
        assert_eq!(
            classify_units(&units, &patterns).err(),
            Some(InventoryError::Unclassifiable),
            "{name}"
        );
    }
    assert!(classify_units(std::slice::from_ref(&derived), &patterns).is_ok());
}

#[test]
fn duplicate_unit_rows_and_unverifiable_states_are_not_trusted() {
    let patterns = UnitPatterns::derive(Path::new(ROOT)).expect("patterns");
    assert_eq!(
        classify_units(
            &[worker_unit(1, "active"), worker_unit(1, "active")],
            &patterns
        )
        .err(),
        Some(InventoryError::Unclassifiable)
    );
    for (load, active) in [
        ("not-found", "inactive"),
        ("masked", "inactive"),
        ("loaded", "reloading"),
        ("loaded", "maintenance"),
        ("loaded", ""),
    ] {
        let units = [listed(
            &format!("storecore-media-{}.service", hex(1)),
            load,
            active,
        )];
        let views = classify_units(&units, &patterns).expect("views");
        assert_eq!(
            views.get(&job(1)),
            Some(&UnitView::new(Some(UnitState::Unknown), None)),
            "{load}/{active}"
        );
    }
}

#[test]
fn cgroups_classify_empty_processes_and_unknown_children() {
    let root = cgroup_root(&[
        (&worker_group(1), "", &[]),
        (&worker_group(2), "1234\n5678\n", &[]),
        (&worker_group(3), "", &["unexpected.scope"]),
        (&worker_group(4), "99\n", &["unexpected.scope"]),
    ]);
    let views = read_cgroups(&root).expect("views");
    assert_eq!(
        views,
        BTreeMap::from([
            (job(1), CgroupView::Empty),
            (job(2), CgroupView::Processes),
            (job(3), CgroupView::UnknownChildren),
            (job(4), CgroupView::UnknownChildren),
        ])
    );
}

#[test]
fn cgroup_names_that_are_not_exactly_derived_fail_closed() {
    for name in [
        "storecore-media-foo.service".to_owned(),
        format!("storecore-media-{}.scope", hex(1)),
        format!("storecore-media-{}.service.d", hex(1)),
        format!("storecore-media-{}.service", hex(0xab).to_uppercase()),
    ] {
        let root = cgroup_root(&[(&name, "", &[])]);
        assert_eq!(
            read_cgroups(&root).err(),
            Some(InventoryError::Unclassifiable),
            "{name}"
        );
    }
}

#[test]
fn cgroup_reader_fails_closed_on_missing_or_unreadable_state() {
    let empty = fixture_dir();
    assert_eq!(
        read_cgroups(&empty).err(),
        Some(InventoryError::Unavailable)
    );
    let root = cgroup_root(&[]);
    fs::create_dir_all(root.join("system.slice").join(worker_group(1))).expect("group");
    assert_eq!(read_cgroups(&root).err(), Some(InventoryError::Unavailable));
    let root = cgroup_root(&[]);
    fs::write(root.join("system.slice").join(worker_group(2)), b"").expect("file");
    assert_eq!(
        read_cgroups(&root).err(),
        Some(InventoryError::Unclassifiable)
    );
}

fn state_of(
    units: &[(u8, Option<UnitState>, Option<UnitState>)],
    mounts: &[(u8, MountView)],
    cgroups: &[(u8, CgroupView)],
) -> Vec<ObservedJob> {
    let units = units
        .iter()
        .map(|(byte, worker, mount)| (job(*byte), UnitView::new(*worker, *mount)))
        .collect();
    let mounts = mounts
        .iter()
        .map(|(byte, view)| (job(*byte), *view))
        .collect();
    let cgroups = cgroups
        .iter()
        .map(|(byte, view)| (job(*byte), *view))
        .collect();
    aggregate(&units, &mounts, &cgroups)
}

fn one(state: RuntimeState) -> Vec<ObservedJob> {
    vec![ObservedJob::create(job(1), state)]
}

#[test]
fn active_means_the_worker_unit_or_its_cgroup_has_processes() {
    use UnitState::{Activating, Active, Deactivating};
    for worker in [Active, Activating, Deactivating] {
        assert_eq!(
            state_of(
                &[(1, Some(worker), Some(Active))],
                &[(1, MountView::Exact)],
                &[(1, CgroupView::Processes)]
            ),
            one(RuntimeState::Active)
        );
    }
    assert_eq!(
        state_of(
            &[(1, Some(Active), Some(Active))],
            &[(1, MountView::Exact)],
            &[]
        ),
        one(RuntimeState::Active)
    );
    assert_eq!(
        state_of(
            &[(1, Some(UnitState::Inactive), Some(Active))],
            &[(1, MountView::Exact)],
            &[(1, CgroupView::Processes)]
        ),
        one(RuntimeState::Active)
    );
}

#[test]
fn retained_needs_systemd_and_mountinfo_to_agree_and_no_worker() {
    use UnitState::{Active, Failed, Inactive};
    for worker in [None, Some(Inactive), Some(Failed)] {
        assert_eq!(
            state_of(&[(1, worker, Some(Active))], &[(1, MountView::Exact)], &[]),
            one(RuntimeState::Retained)
        );
    }
}

#[test]
fn empty_worker_cgroup_is_residual_even_without_processes() {
    use UnitState::{Active, Failed, Inactive};
    for worker in [Inactive, Failed] {
        for mount in [Some(Active), None] {
            let mounts = if mount.is_some() {
                vec![(1, MountView::Exact)]
            } else {
                Vec::new()
            };
            assert_eq!(
                state_of(
                    &[(1, Some(worker), mount)],
                    &mounts,
                    &[(1, CgroupView::Empty)]
                ),
                one(RuntimeState::Active)
            );
        }
    }
}

#[test]
fn mount_unit_active_without_a_visible_mount_is_unknown_never_retained() {
    use UnitState::{Active, Inactive};
    assert_eq!(
        state_of(&[(1, Some(Inactive), Some(Active))], &[], &[]),
        one(RuntimeState::Unknown)
    );
    assert_eq!(
        state_of(&[(1, None, Some(Active))], &[], &[]),
        one(RuntimeState::Unknown)
    );
    assert_eq!(
        state_of(&[(1, Some(Active), Some(Active))], &[], &[]),
        one(RuntimeState::Unknown)
    );
}

#[test]
fn visible_mount_without_an_active_unit_is_unknown() {
    use UnitState::{Active, Failed, Inactive};
    assert_eq!(
        state_of(&[], &[(1, MountView::Exact)], &[]),
        one(RuntimeState::Unknown)
    );
    assert_eq!(
        state_of(&[(1, Some(Active), None)], &[(1, MountView::Exact)], &[]),
        one(RuntimeState::Unknown)
    );
    for mount in [Inactive, Failed] {
        assert_eq!(
            state_of(
                &[(1, Some(Inactive), Some(mount))],
                &[(1, MountView::Exact)],
                &[]
            ),
            one(RuntimeState::Unknown)
        );
    }
}

#[test]
fn anomalies_transitions_and_cgroup_drift_are_unknown() {
    use UnitState::{Activating, Active, Deactivating, Inactive};
    assert_eq!(
        state_of(
            &[(1, Some(Active), Some(Active))],
            &[(1, MountView::Anomalous)],
            &[]
        ),
        one(RuntimeState::Unknown)
    );
    assert_eq!(
        state_of(&[], &[(1, MountView::Anomalous)], &[]),
        one(RuntimeState::Unknown)
    );
    assert_eq!(
        state_of(
            &[(1, Some(Active), Some(Active))],
            &[(1, MountView::Exact)],
            &[(1, CgroupView::UnknownChildren)]
        ),
        one(RuntimeState::Unknown)
    );
    for cgroup in [CgroupView::Empty, CgroupView::Processes] {
        assert_eq!(
            state_of(&[], &[], &[(1, cgroup)]),
            one(RuntimeState::Unknown)
        );
    }
    for mount in [Activating, Deactivating, UnitState::Unknown] {
        assert_eq!(
            state_of(
                &[(1, Some(Inactive), Some(mount))],
                &[(1, MountView::Exact)],
                &[]
            ),
            one(RuntimeState::Unknown)
        );
    }
    assert_eq!(
        state_of(&[(1, Some(UnitState::Unknown), None)], &[], &[]),
        one(RuntimeState::Unknown)
    );
}

#[test]
fn loaded_but_inactive_units_without_a_mount_are_terminal() {
    use UnitState::{Failed, Inactive};
    assert_eq!(
        state_of(&[(1, Some(Failed), None)], &[], &[]),
        one(RuntimeState::Terminal)
    );
    assert_eq!(
        state_of(&[(1, Some(Inactive), Some(Failed))], &[], &[]),
        one(RuntimeState::Terminal)
    );
    assert_eq!(
        state_of(&[(1, None, Some(Inactive))], &[], &[]),
        one(RuntimeState::Terminal)
    );
}

#[test]
fn absent_jobs_are_not_listed_and_every_observed_job_appears_once() {
    use UnitState::Active;
    assert_eq!(state_of(&[], &[], &[]), Vec::new());
    let observed = state_of(
        &[(2, Some(Active), Some(Active)), (1, None, Some(Active))],
        &[
            (1, MountView::Exact),
            (2, MountView::Exact),
            (3, MountView::Anomalous),
        ],
        &[],
    );
    assert_eq!(
        observed,
        vec![
            ObservedJob::create(job(1), RuntimeState::Retained),
            ObservedJob::create(job(2), RuntimeState::Active),
            ObservedJob::create(job(3), RuntimeState::Unknown),
        ]
    );
}

struct FakeHost {
    result: Result<Vec<ListedUnit>, InventoryError>,
    seen: Vec<Vec<String>>,
    stops: Vec<UnitKind>,
    mountinfo: Option<PathBuf>,
    cgroup_root: Option<PathBuf>,
    stop_error: bool,
    stop_reports: Option<UnitState>,
    leave_processes: bool,
    leave_mount: bool,
    after_mount_stop: VecDeque<Vec<ListedUnit>>,
}

impl FakeHost {
    fn with(units: Vec<ListedUnit>) -> Self {
        Self {
            result: Ok(units),
            seen: Vec::new(),
            stops: Vec::new(),
            mountinfo: None,
            cgroup_root: None,
            stop_error: false,
            stop_reports: None,
            leave_processes: false,
            leave_mount: false,
            after_mount_stop: VecDeque::new(),
        }
    }

    fn unload(&mut self, name: &str) {
        if let Ok(units) = &mut self.result {
            units.retain(|unit| unit.name != name);
        }
    }

    fn deactivate(&mut self, name: &str) {
        if let Ok(units) = &mut self.result {
            for unit in units.iter_mut().filter(|unit| unit.name == name) {
                "inactive".clone_into(&mut unit.active_state);
            }
        }
    }
}

impl UnitLister for FakeHost {
    fn list_units_by_patterns(
        &mut self,
        request: &ListUnitsRequest,
    ) -> Result<Vec<ListedUnit>, InventoryError> {
        self.seen.push(request.patterns().to_vec());
        if self.stops.contains(&UnitKind::Mount)
            && let Some(units) = self.after_mount_stop.pop_front()
        {
            self.result = Ok(units);
        }
        self.result.clone()
    }
}

impl SystemdControl for FakeHost {
    fn start_transient(
        &mut self,
        _kind: UnitKind,
        _spec: &TransientUnits,
    ) -> Result<UnitState, SystemdError> {
        Err(SystemdError::Unavailable)
    }

    fn stop(&mut self, kind: UnitKind, spec: &TransientUnits) -> Result<UnitState, SystemdError> {
        self.stops.push(kind);
        if self.stop_error {
            return Err(SystemdError::AttestationFailed);
        }
        if let Some(state) = self.stop_reports {
            return Ok(state);
        }
        match kind {
            UnitKind::Worker => {
                let name = spec
                    .worker()
                    .name()
                    .as_str()
                    .expect("worker name")
                    .to_owned();
                if self.leave_processes {
                    self.deactivate(&name);
                } else {
                    self.unload(&name);
                    if let Some(root) = &self.cgroup_root {
                        let _ = fs::remove_dir_all(root.join("system.slice").join(&name));
                    }
                }
            }
            UnitKind::Mount => {
                if !self.leave_mount {
                    let name = spec.mount().name().as_str().expect("mount name").to_owned();
                    self.unload(&name);
                    if let Some(path) = &self.mountinfo {
                        let marker = format!(" {} ", spec.mount().where_path().display());
                        let text = fs::read_to_string(path).expect("mountinfo");
                        let kept = text.lines().filter(|line| !line.contains(&marker)).fold(
                            String::new(),
                            |mut kept, line| {
                                kept.push_str(line);
                                kept.push('\n');
                                kept
                            },
                        );
                        fs::write(path, kept).expect("mountinfo");
                    }
                }
            }
            UnitKind::Unknown => return Err(SystemdError::UnexpectedKind),
        }
        Ok(UnitState::Inactive)
    }

    fn attest(
        &mut self,
        _kind: UnitKind,
        _spec: &TransientUnits,
    ) -> Result<UnitState, SystemdError> {
        Err(SystemdError::Unavailable)
    }
}

fn approved_runtime() -> ApprovedRuntime {
    let dir = fixture_dir();
    let write = |name: &str, mode: u32, bytes: &[u8]| {
        let path = dir.join(name);
        let mut file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(mode)
            .open(&path)
            .expect("create");
        file.write_all(bytes).expect("write");
        file.sync_all().expect("sync");
        (path, <[u8; 32]>::from(Sha256::digest(bytes)))
    };
    let (java, java_digest) = write("java", 0o555, b"java");
    let (jar, jar_digest) = write("worker.jar", 0o444, b"jar");
    let owner = rustix::process::geteuid().as_raw();
    ApprovedRuntime::open(&java, &jar, owner, java_digest, jar_digest).expect("runtime")
}

fn adapter(mut host: FakeHost, mountinfo: &str, cgroups: &Path) -> ProductionAdapter<FakeHost> {
    let dir = fixture_dir();
    let path = dir.join("mountinfo");
    let unrelated = tmpfs_line(99, "/unrelated");
    fs::write(&path, format!("{unrelated}{mountinfo}")).expect("mountinfo");
    host.mountinfo = Some(path.clone());
    host.cgroup_root = Some(cgroups.to_path_buf());
    ProductionAdapter::with_sources(
        host,
        approved_runtime(),
        PathBuf::from(ROOT),
        WORKER,
        path,
        cgroups.to_path_buf(),
    )
    .expect("adapter")
    .with_settle(3, Duration::ZERO)
}

#[test]
fn production_adapter_combines_systemd_mountinfo_and_cgroups() {
    let cgroups = cgroup_root(&[(&worker_group(2), "77\n", &[]), (&worker_group(3), "", &[])]);
    let lister = FakeHost::with(vec![
        mount_unit("run-storecore_media-jobs", 1, "active"),
        worker_unit(2, "active"),
        mount_unit("run-storecore_media-jobs", 2, "active"),
        worker_unit(3, "inactive"),
    ]);
    let mountinfo = format!(
        "{}{}{}",
        tmpfs_line(1, &format!("{ROOT}/{}", hex(1))),
        tmpfs_line(2, &format!("{ROOT}/{}", hex(2))),
        tmpfs_line(3, "/unrelated"),
    );
    let mut adapter = adapter(lister, &mountinfo, &cgroups);
    let observed = adapter.enumerate().expect("enumerate");
    assert_eq!(
        observed,
        vec![
            ObservedJob::create(job(1), RuntimeState::Retained),
            ObservedJob::create(job(2), RuntimeState::Active),
            ObservedJob::create(job(3), RuntimeState::Active),
        ]
    );
}

#[test]
fn production_adapter_queries_only_the_two_derived_patterns() {
    let cgroups = cgroup_root(&[]);
    let mut adapter = adapter(FakeHost::with(Vec::new()), &tmpfs_line(1, "/x"), &cgroups);
    assert_eq!(adapter.enumerate(), Ok(Vec::new()));
    assert_eq!(
        adapter.host().seen,
        vec![vec![
            "storecore-media-*.service".to_owned(),
            "run-storecore_media-jobs-*.mount".to_owned()
        ]]
    );
}

#[test]
fn production_adapter_fails_whole_when_any_source_is_unavailable() {
    let cgroups = cgroup_root(&[]);
    let mut failing = FakeHost::with(Vec::new());
    failing.result = Err(InventoryError::Unavailable);
    assert_eq!(
        adapter(failing, &tmpfs_line(1, "/x"), &cgroups).enumerate(),
        Err(AdapterError::Unavailable)
    );
    assert_eq!(
        adapter(FakeHost::with(Vec::new()), "truncated", &cgroups).enumerate(),
        Err(AdapterError::Unavailable)
    );
    assert_eq!(
        adapter(
            FakeHost::with(Vec::new()),
            &tmpfs_line(1, "/x"),
            &fixture_dir()
        )
        .enumerate(),
        Err(AdapterError::Unavailable)
    );
    let unattributable = tmpfs_line(1, &format!("{ROOT}/foo"));
    assert_eq!(
        adapter(FakeHost::with(Vec::new()), &unattributable, &cgroups).enumerate(),
        Err(AdapterError::Unavailable)
    );
    let similar = FakeHost::with(vec![listed(
        "storecore-media-foo.service",
        "loaded",
        "active",
    )]);
    assert_eq!(
        adapter(similar, &tmpfs_line(1, "/x"), &cgroups).enumerate(),
        Err(AdapterError::Unavailable)
    );
}

#[test]
fn production_adapter_missing_mountinfo_file_is_unavailable() {
    let cgroups = cgroup_root(&[]);
    let adapter = ProductionAdapter::with_sources(
        FakeHost::with(Vec::new()),
        approved_runtime(),
        PathBuf::from(ROOT),
        WORKER,
        fixture_dir().join("absent"),
        cgroups,
    );
    assert_eq!(
        adapter.expect("adapter").enumerate(),
        Err(AdapterError::Unavailable)
    );
}

#[test]
fn production_adapter_rejects_an_unusable_mount_root() {
    assert_eq!(
        ProductionAdapter::with_sources(
            FakeHost::with(Vec::new()),
            approved_runtime(),
            PathBuf::from("/srv/media-jobs"),
            WORKER,
            PathBuf::from("/proc/self/mountinfo"),
            PathBuf::from("/sys/fs/cgroup"),
        )
        .err(),
        Some(InventoryError::InvalidMountRoot)
    );
}

fn world(
    worker_state: &str,
    mount_state: Option<&str>,
    visible_mount: bool,
    procs: Option<&str>,
) -> (FakeHost, String, PathBuf) {
    let mut units = Vec::new();
    if mount_state.is_some() || visible_mount {
        units.push(mount_unit(
            "run-storecore_media-jobs",
            1,
            mount_state.unwrap_or("active"),
        ));
    }
    units.push(worker_unit(1, worker_state));
    let mountinfo = if visible_mount {
        tmpfs_line(1, &format!("{ROOT}/{}", hex(1)))
    } else {
        String::new()
    };
    let groups: Vec<(String, &str)> =
        procs.map_or_else(Vec::new, |procs| vec![(worker_group(1), procs)]);
    let refs: Vec<(&str, &str, &[&str])> = groups
        .iter()
        .map(|(name, procs)| (name.as_str(), *procs, &[][..]))
        .collect();
    (FakeHost::with(units), mountinfo, cgroup_root(&refs))
}

fn state_of_job_one(adapter: &mut ProductionAdapter<FakeHost>) -> Option<RuntimeState> {
    adapter
        .enumerate()
        .expect("enumerate")
        .into_iter()
        .find(|observed| observed.job_id() == job(1))
        .map(ObservedJob::state)
}

#[test]
fn terminate_stops_only_the_worker_and_leaves_the_retained_mount() {
    let (host, mountinfo, cgroups) = world("active", Some("active"), true, Some("77\n"));
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(state_of_job_one(&mut adapter), Some(RuntimeState::Active));
    assert_eq!(adapter.terminate(job(1)), Ok(RuntimeState::Terminal));
    assert_eq!(adapter.host().stops, vec![UnitKind::Worker]);
    assert_eq!(state_of_job_one(&mut adapter), Some(RuntimeState::Retained));
}

#[test]
fn terminate_with_the_worker_already_gone_still_verifies_and_never_stops_the_mount() {
    let (host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.terminate(job(1)), Ok(RuntimeState::Terminal));
    assert_eq!(adapter.host().stops, vec![UnitKind::Worker]);
    assert_eq!(state_of_job_one(&mut adapter), Some(RuntimeState::Retained));
}

#[test]
fn terminate_fails_closed_when_the_stop_is_not_proven() {
    let (mut host, mountinfo, cgroups) = world("active", Some("active"), true, Some("77\n"));
    host.stop_error = true;
    assert_eq!(
        adapter(host, &mountinfo, &cgroups).terminate(job(1)),
        Err(AdapterError::Unavailable)
    );
    for reported in [
        UnitState::Active,
        UnitState::Activating,
        UnitState::Deactivating,
        UnitState::Unknown,
    ] {
        let (mut host, mountinfo, cgroups) = world("active", Some("active"), true, Some("77\n"));
        host.stop_reports = Some(reported);
        let mut adapter = adapter(host, &mountinfo, &cgroups);
        assert_eq!(adapter.terminate(job(1)), Err(AdapterError::Unavailable));
        assert_eq!(state_of_job_one(&mut adapter), Some(RuntimeState::Active));
    }
}

#[test]
fn terminate_reports_a_residual_when_worker_processes_survive_the_stop() {
    let (mut host, mountinfo, cgroups) = world("active", Some("active"), true, Some("77\n"));
    host.leave_processes = true;
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.terminate(job(1)), Err(AdapterError::Residual));
    assert_eq!(adapter.host().stops, vec![UnitKind::Worker]);
}

#[test]
fn terminate_reports_a_residual_when_an_empty_worker_cgroup_survives() {
    let (mut host, mountinfo, cgroups) = world("active", Some("active"), true, Some(""));
    host.leave_processes = true;
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.terminate(job(1)), Err(AdapterError::Residual));
    assert_eq!(adapter.host().stops, vec![UnitKind::Worker]);
}

#[test]
fn terminate_never_stops_an_orphan_worker_cgroup() {
    for procs in ["", "77\n"] {
        let cgroups = cgroup_root(&[(&worker_group(1), procs, &[])]);
        let mut adapter = adapter(FakeHost::with(Vec::new()), "", &cgroups);
        assert_eq!(adapter.terminate(job(1)), Err(AdapterError::Unavailable));
        assert_eq!(adapter.host().stops, Vec::<UnitKind>::new());
    }
}

#[test]
fn terminate_fails_closed_when_the_inventory_cannot_classify_the_job() {
    let (host, _, cgroups) = world("active", Some("active"), true, Some("77\n"));
    let anomalous = mount_line(
        1,
        &format!("{ROOT}/{}", hex(1)),
        "rw,nosuid,nodev,noexec,relatime",
        "tmpfs",
        "rw,size=1k",
    );
    assert_eq!(
        adapter(host, &anomalous, &cgroups).terminate(job(1)),
        Err(AdapterError::Unavailable)
    );
    let (mut host, mountinfo, cgroups) = world("active", Some("active"), true, Some("77\n"));
    host.result = Err(InventoryError::Unavailable);
    assert_eq!(
        adapter(host, &mountinfo, &cgroups).terminate(job(1)),
        Err(AdapterError::Unavailable)
    );
}

#[test]
fn cleanup_stops_only_the_mount_of_a_retained_job_and_proves_absence() {
    let (host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(state_of_job_one(&mut adapter), Some(RuntimeState::Retained));
    assert_eq!(adapter.cleanup(job(1)), Ok(RuntimeState::Terminal));
    assert_eq!(adapter.host().stops, vec![UnitKind::Mount]);
    assert_eq!(state_of_job_one(&mut adapter), Some(RuntimeState::Terminal));
}

#[test]
fn production_cleanup_issues_a_release_proof_only_when_both_units_are_unloaded() {
    use crate::cleanup::{CleanupOutcome, cleanup};
    use crate::state::{JobRecord, JobState, OutputPhase, Reservation};

    let mut record = JobRecord::allocate(
        [1; 16],
        Principal::create(2101, 2101),
        [2; 16],
        Reservation::create(100, 4, 1).expect("reservation"),
        1,
    )
    .expect("record");
    for state in [
        JobState::InputSealed,
        JobState::Starting,
        JobState::Running,
        JobState::Terminating,
        JobState::Terminal,
    ] {
        record = record
            .transition(record.revision(), state, 2)
            .expect("transition");
    }
    for phase in [OutputPhase::Claimed, OutputPhase::Acked] {
        record = record
            .advance_output_phase(record.revision(), phase, 3)
            .expect("phase");
    }
    for unload_worker in [false, true] {
        let (mut host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
        if unload_worker {
            host.unload(&format!("storecore-media-{}.service", hex(1)));
        }
        let mut adapter = adapter(host, &mountinfo, &cgroups);
        match cleanup(record, &mut adapter).expect("cleanup") {
            CleanupOutcome::Absent(proof) => {
                assert!(unload_worker);
                let released = record.release(proof, 4).expect("release");
                assert_eq!(released.state(), JobState::Released);
                assert_eq!(released.revision(), record.revision() + 1);
            }
            CleanupOutcome::Unverified(state) => {
                assert!(!unload_worker);
                assert_eq!(state, RuntimeState::Terminal);
            }
        }
    }
}

#[test]
fn cleanup_waits_for_unit_collection_after_terminal_inventory() {
    for terminal_polls in [1, 2] {
        let (mut host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
        for _ in 0..terminal_polls {
            host.after_mount_stop
                .push_back(vec![worker_unit(1, "inactive")]);
        }
        host.after_mount_stop.push_back(Vec::new());
        let mut adapter = adapter(host, &mountinfo, &cgroups);
        assert_eq!(state_of_job_one(&mut adapter), Some(RuntimeState::Retained));
        let before = adapter.host().seen.len();
        assert_eq!(adapter.cleanup(job(1)), Ok(RuntimeState::Absent));
        assert_eq!(adapter.host().stops, vec![UnitKind::Mount]);
        assert_eq!(adapter.host().seen.len() - before, terminal_polls + 2);
        assert!(adapter.host().after_mount_stop.is_empty());
    }
}

#[test]
fn cleanup_reports_terminal_only_after_the_settle_budget_is_exhausted() {
    let (mut host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
    for _ in 0..3 {
        host.after_mount_stop
            .push_back(vec![worker_unit(1, "inactive")]);
    }
    host.after_mount_stop.push_back(Vec::new());
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.cleanup(job(1)), Ok(RuntimeState::Terminal));
    assert_eq!(adapter.host().seen.len(), 4);
    assert_eq!(adapter.host().after_mount_stop.len(), 1);
    assert_eq!(adapter.host().stops, vec![UnitKind::Mount]);
}

#[test]
fn cleanup_proves_absence_when_systemd_unloaded_both_units() {
    let (mut host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
    host.unload(&format!("storecore-media-{}.service", hex(1)));
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.cleanup(job(1)), Ok(RuntimeState::Absent));
    assert_eq!(state_of_job_one(&mut adapter), None);
}

#[test]
fn cleanup_of_an_already_absent_job_stops_nothing() {
    let mut adapter = adapter(FakeHost::with(Vec::new()), "", &cgroup_root(&[]));
    assert_eq!(adapter.cleanup(job(1)), Ok(RuntimeState::Absent));
    assert_eq!(adapter.host().stops, Vec::new());
}

#[test]
fn cleanup_never_stops_the_mount_under_a_running_worker() {
    let (host, mountinfo, cgroups) = world("active", Some("active"), true, Some("77\n"));
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.cleanup(job(1)), Err(AdapterError::Residual));
    assert_eq!(adapter.host().stops, Vec::new());
}

#[test]
fn cleanup_never_stops_the_mount_with_an_empty_worker_cgroup() {
    let (host, mountinfo, cgroups) = world("inactive", Some("active"), true, Some(""));
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.cleanup(job(1)), Err(AdapterError::Residual));
    assert_eq!(adapter.host().stops, Vec::new());
}

#[test]
fn cleanup_never_acts_on_an_unclassifiable_job() {
    let (host, _, cgroups) = world("inactive", Some("active"), true, None);
    let anomalous = mount_line(
        1,
        &format!("{ROOT}/{}", hex(1)),
        "rw,nosuid,nodev,noexec,relatime",
        "tmpfs",
        "rw,size=1k",
    );
    let mut adapter = adapter(host, &anomalous, &cgroups);
    assert_eq!(adapter.cleanup(job(1)), Err(AdapterError::Unavailable));
    assert_eq!(adapter.host().stops, Vec::new());
}

#[test]
fn cleanup_reports_a_residual_when_the_mount_survives_the_stop() {
    let (mut host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
    host.leave_mount = true;
    let mut adapter = adapter(host, &mountinfo, &cgroups);
    assert_eq!(adapter.cleanup(job(1)), Err(AdapterError::Residual));
    assert_eq!(adapter.host().stops, vec![UnitKind::Mount]);
}

#[test]
fn cleanup_fails_closed_when_the_stop_is_not_proven() {
    let (mut host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
    host.stop_error = true;
    assert_eq!(
        adapter(host, &mountinfo, &cgroups).cleanup(job(1)),
        Err(AdapterError::Unavailable)
    );
    let (mut host, mountinfo, cgroups) = world("inactive", Some("active"), true, None);
    host.stop_reports = Some(UnitState::Active);
    assert_eq!(
        adapter(host, &mountinfo, &cgroups).cleanup(job(1)),
        Err(AdapterError::Unavailable)
    );
}
