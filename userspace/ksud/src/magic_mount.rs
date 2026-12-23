//! Folk Mount: built-in module mounting.
//!
//! Phase 1 provided the configuration file, the `auto | builtin | metamodule`
//! provider decision and the `ksud mount status` / `set-mode` protocol. Phase 2
//! adds the tmpfs+bind executor (delegated to the host-testable planner in
//! `mount_plan`), metadata/SELinux cloning, transaction rollback, unmount
//! registration and the per-boot runtime record.

use std::fs;
use std::io::Write;
use std::os::fd::AsRawFd;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, bail};
use log::{info, warn};
use rustix::fs::{FlockOperation, Gid, MetadataExt, Mode, Uid, chmod, chown, flock};
use rustix::mount::{
    MountFlags, MountPropagationFlags, UnmountFlags, mount, mount_bind, mount_change, mount_move,
    unmount,
};
use serde_json::json;

use crate::defs;
use crate::mount_flow::{MountFailure, MountPaths, ProviderRun, RuntimeRecord};
pub use crate::mount_flow::{MountMode, MountOutcome, Provider};
use crate::mount_guard;
use crate::mount_plan::{self, FileMeta, MountOps, Node, NodeFileType, RealDirEntry};

/// Read the configured mount mode from [`defs::FOLK_MOUNT_CONFIG`].
///
/// A missing file selects [`MountMode::Auto`] for a fresh install and an upgrade
/// alike: the built-in engine injects the modules unless an enabled metamodule
/// asks for the mount stage, which is what every device did before NoMount
/// existed. NoMount is the one provider that has to load an embedded kernel
/// module, and a load that wedges the kernel cannot be undone from userspace, so
/// it stays a deliberate choice. An unrecognised value falls back to
/// [`MountMode::Auto`] with a warning. Other I/O errors are returned so an
/// unreadable configuration never silently selects a provider.
///
/// # Errors
/// Returns an error when the configuration file exists but cannot be read.
pub fn read_mount_mode() -> Result<MountMode> {
    crate::mount_flow::read_mount_mode_at(Path::new(defs::FOLK_MOUNT_CONFIG))
}

/// Atomically persist `mode` to [`defs::FOLK_MOUNT_CONFIG`].
///
/// This only affects the next boot; it never triggers a mount or unmount.
///
/// # Errors
/// Returns an error when the directory cannot be created or the file cannot be
/// written, synced and renamed.
pub fn write_mount_mode(mode: MountMode) -> Result<()> {
    crate::mount_flow::write_mount_mode_at(Path::new(defs::FOLK_MOUNT_CONFIG), mode)
}

/// Return `(id, enabled)` for the installed metamodule, if any.
///
/// A metamodule marked with `disable` or `remove` is reported but disabled, so
/// `auto` does not select a provider that would be a no-op.
fn metamodule_state() -> (Option<String>, bool) {
    let Some(path) = crate::metamodule::get_metamodule_path() else {
        return (None, false);
    };
    let enabled =
        !path.join(defs::DISABLE_FILE_NAME).exists() && !path.join(defs::REMOVE_FILE_NAME).exists();
    let id = path
        .file_name()
        .and_then(|name| name.to_str())
        .map(ToString::to_string);
    (id, enabled)
}

/// Resolve which provider the next boot should use.
///
/// In `auto` mode an enabled metamodule wins; a disabled or removal-marked
/// metamodule is ignored so Folk Mount can take over. An enabled metamodule
/// without a `metamount.sh` is still selected (the script is a no-op) so the
/// provider never silently switches away from the user's metamodule. `builtin`
/// and `metamodule` force their provider.
///
/// # Errors
/// Returns an error when the configuration file exists but cannot be read.
pub fn resolve_provider() -> Result<Provider> {
    let (_, metamodule_enabled) = metamodule_state();
    crate::mount_flow::resolve_provider_at(Path::new(defs::FOLK_MOUNT_CONFIG), metamodule_enabled)
}

// ---------------------------------------------------------------------------
// Runtime record
// ---------------------------------------------------------------------------

fn current_boot_id() -> Option<String> {
    fs::read_to_string("/proc/sys/kernel/random/boot_id")
        .ok()
        .map(|value| value.trim().to_string())
}

fn write_runtime(record: &RuntimeRecord) -> Result<()> {
    crate::mount_flow::write_runtime_at(Path::new(defs::FOLK_MOUNT_RUNTIME), record)
}

fn read_runtime() -> Option<RuntimeRecord> {
    crate::mount_flow::read_runtime_at(Path::new(defs::FOLK_MOUNT_RUNTIME))
}

/// Best-effort record that this boot did not mount modules.
fn record_skipped() {
    let epoch = crate::startup_epoch::current_or_create().unwrap_or_default();
    if read_runtime().is_some_and(|record| crate::mount_flow::may_have_mounts(&record, &epoch)) {
        return;
    }
    let record = RuntimeRecord {
        boot_id: epoch.boot_id,
        generation: epoch.generation,
        provider: None,
        result: "skipped".to_string(),
        target_count: None,
        error: None,
        warning: None,
        warning_code: None,
    };
    if let Err(e) = write_runtime(&record) {
        warn!("folk mount: failed to record skipped state: {e:#}");
    }
}

/// Refuse a second run in the same boot and diagnose a `mounting` residue
/// without trying to clean unknown old mounts.
fn guard_reentrancy(boot_id: &str, generation: u64, provider: Provider) -> Result<()> {
    let Some(record) = read_runtime() else {
        return Ok(());
    };
    if boot_id.is_empty() || record.boot_id != boot_id {
        return Ok(());
    }
    if record.generation != generation {
        return Ok(());
    }
    if record.result == "mounting" {
        bail!(
            "Folk Mount left a 'mounting' record for boot {boot_id}; refusing to mount again. \
             Diagnose the residue manually (work dir / umount list) before rebooting"
        );
    }
    bail!(
        "Folk Mount already ran this boot (provider={provider}); refusing to mount again",
        provider = provider.as_str()
    );
}

/// Hold an exclusive lock on [`defs::FOLK_MOUNT_LOCK`] for the duration of one
/// mount attempt, preventing concurrent runs.
struct MountLock {
    file: fs::File,
}

impl MountLock {
    fn acquire() -> Result<Self> {
        fs::create_dir_all(defs::WORKING_DIR)
            .with_context(|| format!("failed to create {}", defs::WORKING_DIR))?;
        let file = fs::OpenOptions::new()
            .create(true)
            .truncate(false)
            .write(true)
            .open(defs::FOLK_MOUNT_LOCK)
            .with_context(|| format!("failed to open {}", defs::FOLK_MOUNT_LOCK))?;
        flock(&file, FlockOperation::NonBlockingLockExclusive)
            .context("another Folk Mount attempt is already running")?;
        Ok(Self { file })
    }
}

// ---------------------------------------------------------------------------
// Android executor
// ---------------------------------------------------------------------------

/// Executor primitives backed by std/std::fs, rustix, extattr and ksucalls.
struct AndroidOps;

pub fn read_opaque(path: &Path) -> Result<bool> {
    const REPLACE_DIR_XATTR: &str = "trusted.overlay.opaque";
    match extattr::lgetxattr(path, REPLACE_DIR_XATTR) {
        Ok(value) => Ok(String::from_utf8_lossy(&value) == "y"),
        // `extattr` reports `errno::Errno`; ENODATA/ENOATTR means "absent".
        Err(e) if e.0 == libc::ENODATA => Ok(false),
        Err(e) => Err(e).with_context(|| format!("read {REPLACE_DIR_XATTR} of {}", path.display())),
    }
}

impl MountOps for AndroidOps {
    fn read_dir(&self, path: &Path) -> Result<Vec<RealDirEntry>> {
        let mut entries = Vec::new();
        for entry in fs::read_dir(path).with_context(|| format!("read dir {}", path.display()))? {
            let entry = entry.with_context(|| format!("read entry in {}", path.display()))?;
            let meta = entry
                .metadata()
                .with_context(|| format!("stat {}", entry.path().display()))?;
            if let Some(file_type) = NodeFileType::from_entry_meta(mount_plan::entry_meta(&meta)) {
                entries.push(RealDirEntry {
                    name: entry.file_name().to_string_lossy().into_owned(),
                    file_type,
                });
            } else {
                warn!(
                    "folk mount: ignoring unsupported entry {}",
                    entry.path().display()
                );
            }
        }
        Ok(entries)
    }

    fn symlink_metadata(&self, path: &Path) -> Result<mount_plan::EntryMeta> {
        let meta =
            fs::symlink_metadata(path).with_context(|| format!("stat {}", path.display()))?;
        Ok(mount_plan::entry_meta(&meta))
    }

    fn metadata(&self, path: &Path) -> Result<FileMeta> {
        let meta = fs::metadata(path).with_context(|| format!("stat {}", path.display()))?;
        Ok(FileMeta {
            mode: meta.mode(),
            uid: meta.uid(),
            gid: meta.gid(),
        })
    }

    fn read_link(&self, path: &Path) -> Result<PathBuf> {
        fs::read_link(path).with_context(|| format!("read link {}", path.display()))
    }

    fn exists(&self, path: &Path) -> bool {
        path.exists()
    }

    fn is_dir(&self, path: &Path) -> bool {
        path.is_dir()
    }

    fn create_dir_all(&self, path: &Path) -> Result<()> {
        fs::create_dir_all(path).with_context(|| format!("create dir {}", path.display()))
    }

    fn create_file(&self, path: &Path) -> Result<()> {
        fs::File::create(path).with_context(|| format!("create file {}", path.display()))?;
        Ok(())
    }

    fn symlink(&self, target: &Path, link: &Path) -> Result<()> {
        std::os::unix::fs::symlink(target, link)
            .with_context(|| format!("symlink {} -> {}", link.display(), target.display()))
    }

    fn chmod(&self, path: &Path, mode: u32) -> Result<()> {
        chmod(path, Mode::from_raw_mode(mode)).with_context(|| format!("chmod {}", path.display()))
    }

    fn chown(&self, path: &Path, uid: u32, gid: u32) -> Result<()> {
        chown(path, Some(Uid::from_raw(uid)), Some(Gid::from_raw(gid)))
            .with_context(|| format!("chown {}", path.display()))
    }

    fn lgetfilecon(&self, path: &Path) -> Result<String> {
        crate::restorecon::lgetfilecon(path)
    }

    fn lsetfilecon(&self, path: &Path, con: &str) -> Result<()> {
        crate::restorecon::lsetfilecon(path, con)
    }

    fn mount_tmpfs(&self, name: &str, target: &Path) -> Result<()> {
        mount(name, target, "tmpfs", MountFlags::empty(), None)
            .with_context(|| format!("mount tmpfs on {}", target.display()))
    }

    fn mount_bind(&self, source: &Path, target: &Path) -> Result<()> {
        mount_bind(source, target)
            .with_context(|| format!("bind {} -> {}", source.display(), target.display()))
    }

    fn mount_move(&self, source: &Path, target: &Path) -> Result<()> {
        mount_move(source, target)
            .with_context(|| format!("move {} -> {}", source.display(), target.display()))
    }

    fn make_private(&self, path: &Path) -> Result<()> {
        // Recursive on purpose: privatise the whole subtree so every bind clone
        // we created below `path` leaves its source mount's peer group as well.
        mount_change(
            path,
            MountPropagationFlags::PRIVATE | MountPropagationFlags::REC,
        )
        .with_context(|| format!("make {} private", path.display()))
    }

    fn unmount_detach(&self, path: &Path) -> Result<()> {
        unmount(path, UnmountFlags::DETACH).with_context(|| format!("detach {}", path.display()))
    }

    fn register_umount(&self, path: &Path) -> Result<()> {
        let path = path
            .to_str()
            .with_context(|| format!("umount target {} is not valid UTF-8", path.display()))?;
        crate::ksucalls::umount_list_add(path, libc::MNT_DETACH as u32)
    }

    fn unregister_umount(&self, path: &Path) -> Result<()> {
        let path = path
            .to_str()
            .with_context(|| format!("umount target {} is not valid UTF-8", path.display()))?;
        crate::ksucalls::umount_list_del(path)
    }

    fn report_mounted(&self) -> Result<()> {
        crate::ksucalls::report_module_mounted();
        Ok(())
    }
}

// ---------------------------------------------------------------------------
// Orchestration
// ---------------------------------------------------------------------------

/// Build the merged plan from the real module directory, or `None` when no
/// module contributes any file.
fn collect_plan() -> Result<Option<Node>> {
    let cfg = mount_plan::PlanConfig::new(
        Path::new(defs::MODULE_DIR),
        Path::new("/"),
        Path::new("/system"),
    );
    let fs = mount_plan::StdFs::new(read_opaque as fn(&Path) -> Result<bool>);
    mount_plan::collect_module_files(&fs, &cfg, |path| {
        crate::module::read_module_prop(path)
            .is_ok_and(|props| crate::metamodule::is_metamodule(&props))
    })
}

/// Reject a symlinked or already-mounted work dir and make it root-only.
fn prepare_work_dir(work_dir: &Path) -> Result<()> {
    if work_dir.is_symlink() {
        bail!(
            "Folk Mount work dir {} is a symlink, refusing",
            work_dir.display()
        );
    }
    if is_mount_point(work_dir) {
        bail!(
            "Folk Mount work dir {} is already a mount point, refusing",
            work_dir.display()
        );
    }
    fs::create_dir_all(work_dir)
        .with_context(|| format!("failed to create {}", work_dir.display()))?;
    chmod(work_dir, Mode::from_raw_mode(0o700))
        .with_context(|| format!("chmod {}", work_dir.display()))?;
    chown(work_dir, Some(Uid::from_raw(0)), Some(Gid::from_raw(0)))
        .with_context(|| format!("chown {}", work_dir.display()))?;
    Ok(())
}

fn is_mount_point(path: &Path) -> bool {
    let Ok(canonical) = path.canonicalize() else {
        return false;
    };
    let Ok(mounts) = fs::read_to_string("/proc/self/mounts") else {
        return false;
    };
    mounts.lines().any(|line| {
        let mut fields = line.split_whitespace();
        let _source = fields.next();
        fields
            .next()
            .is_some_and(|mount_point| Path::new(mount_point) == canonical)
    })
}

/// Ensure the process shares PID 1's mount namespace so mounts are visible to
/// the rest of the system. Failing to compare namespaces only warns; failing to
/// switch aborts the mount.
fn ensure_init_mnt_ns() -> Result<()> {
    let self_ns = fs::read_link("/proc/self/ns/mnt");
    let init_ns = fs::read_link("/proc/1/ns/mnt");
    match (self_ns, init_ns) {
        (Ok(current), Ok(init)) if current == init => Ok(()),
        (Ok(_), Ok(_)) => {
            info!("folk mount: switching to PID 1 mount namespace");
            crate::utils::switch_mnt_ns(1)
        }
        _ => {
            warn!("folk mount: cannot compare mount namespaces, continuing");
            Ok(())
        }
    }
}

/// Run the built-in executor and preserve the partial outcome on error.
fn run_builtin() -> (MountOutcome, Option<anyhow::Error>) {
    let plan = match collect_plan() {
        Ok(plan) => plan,
        Err(e) => return (MountOutcome::failed(Provider::Builtin), Some(e)),
    };
    if plan.is_none() {
        info!("folk mount: no modules to mount, skipping");
        return (MountOutcome::empty(Provider::Builtin), None);
    }

    let work_dir = Path::new(defs::FOLK_MOUNT_WORK_DIR);
    if let Err(e) = prepare_work_dir(work_dir) {
        return (MountOutcome::failed(Provider::Builtin), Some(e));
    }

    let report = mount_plan::run_mount(
        plan,
        Path::new("/"),
        work_dir,
        defs::FOLK_MOUNT_FS_NAME,
        &AndroidOps,
    );
    let outcome = MountOutcome {
        provider: Provider::Builtin,
        target_count: report.outcome.target_count,
        skipped_count: report.outcome.skipped_count,
        partial: report.outcome.partial,
        residue: report.outcome.residue,
        noop: report.error.is_none() && report.outcome.target_count == 0,
        warnings: Vec::new(),
    };
    (outcome, report.error)
}

/// Run the selected metamodule's mount script. A disabled metamodule or a
/// missing script is a no-op; the provider is never switched to builtin.
fn run_metamodule() -> Result<MountOutcome> {
    let mut outcome = MountOutcome::empty(Provider::Metamodule);
    outcome.noop = !crate::metamodule::exec_mount_script(defs::MODULE_DIR)?;
    Ok(outcome)
}

/// Run the built-in NoMount backend.
///
/// The driver is probed first and loaded from the embedded assets when the
/// kernel has no support. A load is never treated as success on its own: the
/// API has to answer afterwards, because the loader rewrites vermagic and
/// relocates symbols and can therefore install a module that does not work.
fn run_nomount() -> Result<MountOutcome> {
    let result = crate::nomount::apply_current_plan()?;
    for warning in &result.warnings {
        warn!("nomount: {warning}");
    }
    Ok(MountOutcome {
        provider: Provider::Nomount,
        target_count: result.applied,
        skipped_count: result.skipped,
        partial: false,
        residue: Vec::new(),
        noop: result.applied == 0,
        warnings: result.warnings,
    })
}

/// Android built-in executor entry point.
///
/// # Errors
/// Returns an error carrying the partial outcome when any final target bind,
/// move, PRIVATE or unmount registration fails.
pub fn mount_modules() -> Result<MountOutcome> {
    let (outcome, error) = run_builtin();
    match error {
        Some(source) => Err(MountFailure { outcome, source }.into()),
        None => Ok(outcome),
    }
}

fn run_provider(provider: Provider) -> ProviderRun {
    match provider {
        Provider::Metamodule => match run_metamodule() {
            Ok(outcome) => ProviderRun::Ok(outcome),
            Err(error) => ProviderRun::Failed {
                outcome: MountOutcome {
                    partial: !error.is::<crate::module::BootScriptDeadlineElapsed>(),
                    ..MountOutcome::failed(Provider::Metamodule)
                },
                error,
            },
        },
        Provider::Builtin => match mount_modules() {
            Ok(outcome) => ProviderRun::Ok(outcome),
            Err(error) => {
                let outcome = error.downcast_ref::<MountFailure>().map_or_else(
                    || MountOutcome::failed(Provider::Builtin),
                    |failure| failure.outcome.clone(),
                );
                ProviderRun::Failed { outcome, error }
            }
        },
        Provider::Nomount => match run_nomount() {
            Ok(outcome) => ProviderRun::Ok(outcome),
            Err(error) => ProviderRun::Failed {
                outcome: MountOutcome {
                    partial: error.is::<crate::nomount::UnconfirmedCleanup>()
                        || error.is::<crate::nomount::RulesUnconfirmed>(),
                    ..MountOutcome::failed(Provider::Nomount)
                },
                error,
            },
        },
        // Handled before this point: mounting is disabled for this boot.
        Provider::None => ProviderRun::Ok(MountOutcome::empty(Provider::None)),
    }
}

/// Execute the provider selected by [`resolve_provider`].
///
/// Used by both cold boot (`on_post_fs_data`) and late-load. Guards against
/// concurrent runs and a second run in the same boot, validates the UAPI,
/// rejects Magisk/safe mode, and switches to PID 1's mount namespace.
///
/// # Errors
/// Returns an error when the configuration cannot be read, the environment
/// checks fail, or the selected provider fails.
pub fn mount_selected_provider() -> Result<MountOutcome> {
    if crate::utils::has_magisk() {
        warn!("folk mount: Magisk detected, skip module mount");
        record_skipped();
        return Ok(MountOutcome::empty(Provider::Builtin));
    }
    if crate::utils::is_safe_mode() {
        warn!("folk mount: safe mode, skip module mount");
        record_skipped();
        return Ok(MountOutcome::empty(Provider::Builtin));
    }
    if let Err(e) = crate::ksucalls::ensure_uapi_version_matched() {
        warn!("folk mount: {e:#}, skip module mount");
        record_skipped();
        return Ok(MountOutcome::empty(Provider::Builtin));
    }

    let lock = MountLock::acquire()?;
    let configured = resolve_provider()?;
    let mut provider = configured;
    let epoch = crate::startup_epoch::current_or_create()?;
    let paths = mount_paths();
    if provider != Provider::None {
        crate::nomount::preserve_legacy_load_guard()
            .context("Folk Mount refused to overwrite an unfinished NoMount load record")?;
        ensure_init_mnt_ns()?;
        guard_reentrancy(&epoch.boot_id, epoch.generation, provider)?;
    }

    let boot_id = epoch.boot_id.clone();

    // A provider that stopped an earlier boot does not get to run again on its
    // own: the boot would stop the same way. NoMount and the metamodule step
    // aside for one boot and the built-in engine mounts in their place; a
    // recorded failure of the built-in engine boots without module mounts.
    let mut guard_note = None;
    let mut guard_code = None;
    let mut ui_fallback = false;
    if provider == Provider::Nomount
        && let Some(owner) = crate::nomount::installed_driver_module()
    {
        provider = Provider::Metamodule;
        guard_note = Some(format!("Deferred to the installed NoMount module {owner}"));
    }
    if provider == Provider::Nomount {
        match crate::mount_ui::previous(&boot_id) {
            crate::mount_ui::Previous::Failed(note) => {
                guard_note = Some(note);
                guard_code = Some("nomount_ui_fallback");
                provider = Provider::Builtin;
                ui_fallback = true;
            }
            crate::mount_ui::Previous::Inconclusive(note) => {
                // A boot that ended before the observation window says nothing
                // about the UI: drop the stale marker and let NoMount run.
                crate::mount_ui::clear();
                crate::mount_ui::note(&note);
            }
            crate::mount_ui::Previous::None => {}
        }
    }
    let lock_fd = lock.file.as_raw_fd();
    let epoch_generation = epoch.generation;
    crate::mount_flow::run_mount_flow(
        paths,
        &epoch,
        configured,
        provider,
        guard_note,
        guard_code,
        ui_fallback,
        |started_provider| {
            if crate::mount_capture::enabled().is_some() {
                crate::mount_capture::spawn(lock_fd);
            }
            if started_provider == Provider::Nomount {
                crate::mount_ui::arm(&boot_id, epoch_generation, lock_fd);
            }
        },
        crate::mount_ui::clear,
        run_provider,
    )
}

/// Where the in-flight step record lives on a device.
fn inflight_path() -> &'static Path {
    Path::new(defs::MOUNT_INFLIGHT)
}

fn mount_paths() -> MountPaths<'static> {
    MountPaths {
        runtime: Path::new(defs::FOLK_MOUNT_RUNTIME),
        inflight: Path::new(defs::MOUNT_INFLIGHT),
        log: Path::new(defs::MOUNT_LOG),
        log_max_bytes: defs::MOUNT_LOG_MAX_BYTES,
    }
}

pub fn record_ui_warning(boot_id: &str, generation: u64, message: &str) {
    if let Some(mut record) = read_runtime()
        && record.boot_id == boot_id
        && record.generation == generation
        && record.provider.as_deref() == Some("nomount")
    {
        record.warning = Some(message.to_string());
        record.warning_code = Some("nomount_ui_unconfirmed".to_string());
        let _ = write_runtime(&record);
    }
}

// ---------------------------------------------------------------------------
// Status
// ---------------------------------------------------------------------------

/// Print the current Folk Mount status.
///
/// By default this emits stable `key=value` lines; with `json` it emits a single
/// JSON object whose `schema_version` is `1`. Only protocol data is written to
/// stdout; diagnostics go to stderr/log.
///
/// # Errors
/// Returns an error when writing to stdout fails.
pub fn print_status(json: bool) -> Result<()> {
    let (metamodule_id, metamodule_enabled) = metamodule_state();
    let (configured_mode, config_error) = match read_mount_mode() {
        Ok(mode) => (Some(mode), None),
        Err(e) => (None, Some(format!("{e:#}"))),
    };
    let next_provider =
        configured_mode.map(|mode| crate::mount_flow::provider_for(mode, metamodule_enabled));

    let boot_id = current_boot_id();
    let runtime = read_runtime();
    let (
        boot_id,
        boot_provider,
        boot_result,
        target_count,
        runtime_error,
        boot_warning,
        boot_warning_code,
    ) = match (&runtime, &boot_id) {
        (Some(record), Some(current)) if &record.boot_id == current => (
            Some(record.boot_id.clone()),
            record.provider.clone(),
            if record.result.is_empty() {
                "unknown".to_string()
            } else {
                record.result.clone()
            },
            record.target_count,
            record.error.clone(),
            record.warning.clone(),
            record.warning_code.clone(),
        ),
        _ => (None, None, "unknown".to_string(), None, None, None, None),
    };
    let error = config_error.or(runtime_error);

    let stdout = std::io::stdout();
    let mut out = stdout.lock();
    if json {
        writeln!(
            out,
            "{}",
            json!({
                "schema_version": 2,
                "configured_mode": configured_mode.map(MountMode::as_str),
                "next_provider": next_provider.map(Provider::as_str),
                "metamodule_id": metamodule_id,
                "metamodule_enabled": metamodule_enabled,
                "boot_id": boot_id,
                "boot_provider": boot_provider,
                "boot_result": boot_result,
                "target_count": target_count,
                "boot_warning": boot_warning,
                "boot_warning_code": boot_warning_code,
                "error": error,
            })
        )
        .context("failed to write mount status")?;
    } else {
        writeln!(out, "schema_version=2").context("failed to write mount status")?;
        writeln!(
            out,
            "configured_mode={}",
            configured_mode.map_or("", MountMode::as_str)
        )
        .context("failed to write mount status")?;
        writeln!(
            out,
            "next_provider={}",
            next_provider.map_or("", Provider::as_str)
        )
        .context("failed to write mount status")?;
        writeln!(
            out,
            "metamodule_id={}",
            metamodule_id.as_deref().unwrap_or("")
        )
        .context("failed to write mount status")?;
        writeln!(out, "metamodule_enabled={metamodule_enabled}")
            .context("failed to write mount status")?;
        writeln!(out, "boot_id={}", boot_id.as_deref().unwrap_or(""))
            .context("failed to write mount status")?;
        writeln!(
            out,
            "boot_provider={}",
            boot_provider.as_deref().unwrap_or("")
        )
        .context("failed to write mount status")?;
        writeln!(out, "boot_result={boot_result}").context("failed to write mount status")?;
        writeln!(
            out,
            "target_count={}",
            target_count.map_or_else(String::new, |count| count.to_string())
        )
        .context("failed to write mount status")?;
        writeln!(
            out,
            "boot_warning={}",
            boot_warning.as_deref().unwrap_or("")
        )
        .context("failed to write mount status")?;
        writeln!(
            out,
            "boot_warning_code={}",
            boot_warning_code.as_deref().unwrap_or("")
        )
        .context("failed to write mount status")?;
        writeln!(out, "error={}", error.as_deref().unwrap_or(""))
            .context("failed to write mount status")?;
    }
    out.flush().context("failed to flush mount status")?;
    Ok(())
}

/// Persist a new mount mode from a CLI token.
///
/// # Errors
/// Returns an error for an unknown mode token or a failed atomic write.
pub fn set_mode(mode: &str) -> Result<()> {
    let Some(parsed) = MountMode::parse(mode) else {
        bail!(
            "invalid mount mode {mode:?}; expected one of: auto, builtin, metamodule, nomount, off"
        );
    };
    if parsed == MountMode::Nomount {
        crate::utils::ensure_dir_exists(defs::MODULE_DIR)?;
    }
    // Asking for NoMount by hand is also the retry that the guards are waiting
    // for, so a record of a step that stopped an earlier boot must not outlive
    // the request.
    let _lock = MountLock::acquire()?;
    if parsed == MountMode::Nomount {
        crate::nomount::forget_inflight()?;
        crate::mount_ui::clear();
    }
    if parsed != MountMode::Off
        && let Some(record) = mount_guard::read(inflight_path())
        && record.stage != mount_guard::Stage::Load
    {
        if record.boot_id != mount_guard::current_boot_id() {
            mount_guard::try_clear(inflight_path())?;
        } else if record.stage == mount_guard::Stage::Failed {
            mount_guard::begin(
                inflight_path(),
                mount_guard::Stage::RetryOnReboot,
                &record.provider,
                &record.detail,
                &record.boot_id,
                record.generation,
            )?;
        }
    }
    write_mount_mode(parsed)
}
