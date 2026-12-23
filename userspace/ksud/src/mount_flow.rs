//! Shared Folk Mount decision, guard and result flow.
//!
//! The Android executor in `magic_mount` supplies the real provider runners
//! and side effects; host tests supply a controlled runner and temporary paths.

use std::fmt::Write as _;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::Instant;

use anyhow::{Context, Result};
use log::{info, warn};

use crate::mount_guard;
use crate::startup_epoch::StartupEpoch;

/// User-visible mount mode stored in `mount_mode`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MountMode {
    Auto,
    Builtin,
    Metamodule,
    Nomount,
    Off,
}

impl MountMode {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Builtin => "builtin",
            Self::Metamodule => "metamodule",
            Self::Nomount => "nomount",
            Self::Off => "off",
        }
    }

    #[must_use]
    pub fn parse(value: &str) -> Option<Self> {
        match value.trim() {
            "auto" => Some(Self::Auto),
            "builtin" => Some(Self::Builtin),
            "metamodule" => Some(Self::Metamodule),
            "nomount" => Some(Self::Nomount),
            "off" => Some(Self::Off),
            _ => None,
        }
    }
}

/// The provider that performs the next boot's module mounting.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Provider {
    Builtin,
    Metamodule,
    Nomount,
    None,
}

impl Provider {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Builtin => "builtin",
            Self::Metamodule => "metamodule",
            Self::Nomount => "nomount",
            Self::None => "none",
        }
    }

    fn parse(value: &str) -> Option<Self> {
        match value {
            "builtin" => Some(Self::Builtin),
            "metamodule" => Some(Self::Metamodule),
            "nomount" => Some(Self::Nomount),
            _ => None,
        }
    }
}

/// Result of a mount attempt.
#[must_use]
#[derive(Debug, Clone)]
pub struct MountOutcome {
    pub provider: Provider,
    pub target_count: usize,
    pub skipped_count: usize,
    pub partial: bool,
    pub residue: Vec<PathBuf>,
    pub noop: bool,
    pub warnings: Vec<String>,
}

impl MountOutcome {
    pub const fn empty(provider: Provider) -> Self {
        Self {
            provider,
            target_count: 0,
            skipped_count: 0,
            partial: false,
            residue: Vec::new(),
            noop: true,
            warnings: Vec::new(),
        }
    }

    pub fn failed(provider: Provider) -> Self {
        Self {
            noop: false,
            ..Self::empty(provider)
        }
    }
}

/// Error carrying the partial outcome of a built-in mount that failed.
#[derive(Debug)]
pub struct MountFailure {
    pub outcome: MountOutcome,
    pub source: anyhow::Error,
}

impl std::fmt::Display for MountFailure {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{:#}", self.source)
    }
}

impl std::error::Error for MountFailure {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        Some(self.source.root_cause())
    }
}

/// Per-boot runtime record used by mount status and reentrancy checks.
#[derive(Debug, Clone, Default)]
pub struct RuntimeRecord {
    pub boot_id: String,
    pub generation: u64,
    pub provider: Option<String>,
    pub result: String,
    pub target_count: Option<usize>,
    pub error: Option<String>,
    pub warning: Option<String>,
    pub warning_code: Option<String>,
}

#[derive(Debug)]
pub struct RuntimeWarning {
    pub message: String,
    pub code: Option<&'static str>,
}

pub const FULL_REBOOT_REQUIRED: &str = "mount_full_reboot_required";

pub fn may_have_mounts(record: &RuntimeRecord, epoch: &StartupEpoch) -> bool {
    record.boot_id == epoch.boot_id
        && (matches!(
            record.result.as_str(),
            "mounting" | "mounted" | "partial" | "retained"
        ) || record.result == "noop" && record.provider.as_deref() == Some("nomount"))
}

pub enum ProviderRun {
    Ok(MountOutcome),
    Failed {
        outcome: MountOutcome,
        error: anyhow::Error,
    },
}

#[derive(Clone, Copy)]
pub struct MountPaths<'a> {
    pub runtime: &'a Path,
    pub inflight: &'a Path,
    pub log: &'a Path,
    pub log_max_bytes: u64,
}

/// Read the configured mount mode from a path the caller owns.
pub fn read_mount_mode_at(path: &Path) -> Result<MountMode> {
    match fs::read_to_string(path) {
        Ok(content) => Ok(MountMode::parse(&content).unwrap_or_else(|| {
            warn!(
                "invalid mount mode {:?} in {}, falling back to auto",
                content.trim(),
                path.display()
            );
            MountMode::Auto
        })),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            let mode = MountMode::Auto;
            if let Err(e) = write_mount_mode_at(path, mode) {
                warn!("folk mount: could not persist the default mode: {e:#}");
            }
            Ok(mode)
        }
        Err(e) => Err(e).with_context(|| format!("failed to read {}", path.display())),
    }
}

fn write_atomic(path: &Path, contents: &[u8]) -> Result<()> {
    let dir = path
        .parent()
        .context("atomic write target has no parent directory")?;
    fs::create_dir_all(dir).with_context(|| format!("failed to create {}", dir.display()))?;

    let mut tmp = tempfile::Builder::new()
        .prefix(".folk_mount.")
        .tempfile_in(dir)
        .with_context(|| format!("failed to create temp file in {}", dir.display()))?;
    tmp.write_all(contents)
        .context("failed to write temporary file")?;
    tmp.as_file()
        .sync_all()
        .context("failed to sync temporary file")?;
    tmp.persist(path)
        .with_context(|| format!("failed to persist {}", path.display()))?;

    fs::File::open(dir)
        .and_then(|handle| handle.sync_all())
        .with_context(|| format!("failed to sync {}", dir.display()))?;
    Ok(())
}

/// Atomically persist a mount mode to a path the caller owns.
pub fn write_mount_mode_at(path: &Path, mode: MountMode) -> Result<()> {
    write_atomic(path, format!("{}\n", mode.as_str()).as_bytes())
}

pub const fn provider_for(mode: MountMode, metamodule_enabled: bool) -> Provider {
    match mode {
        MountMode::Off => Provider::None,
        MountMode::Metamodule => Provider::Metamodule,
        MountMode::Nomount => Provider::Nomount,
        MountMode::Auto if metamodule_enabled => Provider::Metamodule,
        MountMode::Builtin | MountMode::Auto => Provider::Builtin,
    }
}

pub fn resolve_provider_at(path: &Path, metamodule_enabled: bool) -> Result<Provider> {
    Ok(provider_for(read_mount_mode_at(path)?, metamodule_enabled))
}

fn sanitize(value: &str) -> String {
    value.replace(['\n', '\r'], " ")
}

pub fn write_runtime_at(path: &Path, record: &RuntimeRecord) -> Result<()> {
    let contents = format!(
        "boot_id={}\ngeneration={}\nprovider={}\nresult={}\ntarget_count={}\nerror={}\nwarning={}\nwarning_code={}\n",
        record.boot_id,
        record.generation,
        record.provider.as_deref().unwrap_or(""),
        record.result,
        record
            .target_count
            .map_or_else(String::new, |count| count.to_string()),
        record.error.as_deref().map_or_else(String::new, sanitize),
        record.warning.as_deref().map_or_else(String::new, sanitize),
        record
            .warning_code
            .as_deref()
            .map_or_else(String::new, sanitize),
    );
    write_atomic(path, contents.as_bytes())
}

pub fn read_runtime_at(path: &Path) -> Option<RuntimeRecord> {
    let content = fs::read_to_string(path).ok()?;
    let mut record = RuntimeRecord::default();
    for line in content.lines() {
        let Some((key, value)) = line.split_once('=') else {
            continue;
        };
        match key {
            "boot_id" => record.boot_id = value.to_string(),
            "generation" => record.generation = value.parse().unwrap_or(0),
            "provider" => record.provider = (!value.is_empty()).then(|| value.to_string()),
            "result" => record.result = value.to_string(),
            "target_count" => record.target_count = value.parse().ok(),
            "error" => record.error = (!value.is_empty()).then(|| value.to_string()),
            "warning" => record.warning = (!value.is_empty()).then(|| value.to_string()),
            "warning_code" => {
                record.warning_code = (!value.is_empty()).then(|| value.to_string());
            }
            _ => {}
        }
    }
    Some(record)
}

#[allow(clippy::too_many_arguments)]
pub fn finish_runtime_at(
    paths: MountPaths<'_>,
    epoch: &StartupEpoch,
    provider: Provider,
    result: &str,
    target_count: Option<usize>,
    error: Option<String>,
    warning: Option<RuntimeWarning>,
    configured: Option<Provider>,
) {
    let record = RuntimeRecord {
        boot_id: epoch.boot_id.clone(),
        generation: epoch.generation,
        provider: Some(provider.as_str().to_string()),
        result: result.to_string(),
        target_count,
        error,
        warning: warning.as_ref().map(|warning| warning.message.clone()),
        warning_code: warning.and_then(|warning| warning.code).map(str::to_string),
    };
    if let Err(e) = write_runtime_at(paths.runtime, &record) {
        warn!("folk mount: failed to record runtime state: {e:#}");
    }
    log_mount_at(paths, &record, configured);
}

fn log_mount_at(paths: MountPaths<'_>, record: &RuntimeRecord, configured: Option<Provider>) {
    let mut body = format!(
        "--- folk mount boot={} generation={} stage=inject provider={} result={}",
        record.boot_id,
        record.generation,
        record.provider.as_deref().unwrap_or("none"),
        record.result
    );
    if let Some(configured) = configured {
        let _ = write!(body, " configured={}", configured.as_str());
    }
    let _ = writeln!(body);
    if let Some(count) = record.target_count {
        let _ = writeln!(body, "target_count={count}");
    }
    if let Some(error) = &record.error {
        let _ = writeln!(body, "error={error}");
    }
    if let Some(warning) = &record.warning {
        let _ = writeln!(body, "warning={warning}");
    }
    if let Err(e) = mount_guard::append_log(paths.log, &body, paths.log_max_bytes) {
        warn!("folk mount: could not write the mount log: {e:#}");
    }
}

/// Run the selected provider under the in-flight guard and persist the result.
///
/// # Errors
/// Returns the provider error after recording the failed step and runtime state.
#[allow(clippy::too_many_arguments)]
pub fn run_mount_flow(
    paths: MountPaths<'_>,
    epoch: &StartupEpoch,
    configured: Provider,
    mut provider: Provider,
    mut guard_note: Option<String>,
    mut guard_code: Option<&'static str>,
    ui_fallback: bool,
    on_started: impl FnOnce(Provider),
    mut clear_nomount_ui: impl FnMut(),
    mut run: impl FnMut(Provider) -> ProviderRun,
) -> Result<MountOutcome> {
    let boot_id = &epoch.boot_id;
    let inflight = mount_guard::read(paths.inflight);
    let previous = read_runtime_at(paths.runtime).filter(|record| may_have_mounts(record, epoch));
    let guarded = inflight
        .as_ref()
        .filter(|record| record.boot_id == *boot_id && record.stage != mount_guard::Stage::Load);
    if let Some(retained) = guarded
        .map(|record| record.provider.as_str())
        .or_else(|| {
            previous
                .as_ref()
                .filter(|record| {
                    matches!(record.result.as_str(), "mounting" | "partial" | "retained")
                })
                .and_then(|record| record.provider.as_deref())
        })
        .and_then(Provider::parse)
    {
        let message = "Previous module mounts or rules may still be active in this kernel; a full reboot is required before mounting again with this provider";
        warn!("folk mount: {message}");
        finish_runtime_at(
            paths,
            epoch,
            retained,
            "retained",
            previous.and_then(|record| record.target_count),
            None,
            Some(RuntimeWarning {
                message: message.into(),
                code: Some(FULL_REBOOT_REQUIRED),
            }),
            Some(configured),
        );
        return Ok(MountOutcome::empty(retained));
    }

    if configured == Provider::None {
        finish_runtime_at(paths, epoch, provider, "disabled", None, None, None, None);
        return Ok(MountOutcome::empty(provider));
    }

    if let Some(record) = inflight
        && record.blocks_provider(epoch, provider.as_str(), configured.as_str())
    {
        guard_note = Some(format!(
            "the previous {} failed or was interrupted; this boot does not repeat it",
            record.describe()
        ));
        guard_code = Some("mount_step_interrupted");
        if let Some(note) = &guard_note {
            warn!("folk mount: {note}");
        }
        provider = if record.provider == Provider::Builtin.as_str() {
            Provider::None
        } else {
            Provider::Builtin
        };
    }

    if provider == Provider::None {
        finish_runtime_at(
            paths,
            epoch,
            provider,
            "skipped",
            None,
            None,
            guard_note.map(|message| RuntimeWarning {
                message,
                code: guard_code,
            }),
            Some(configured),
        );
        return Ok(MountOutcome::empty(provider));
    }

    let mut running = RuntimeRecord {
        boot_id: boot_id.clone(),
        generation: epoch.generation,
        provider: Some(provider.as_str().to_string()),
        result: "mounting".to_string(),
        target_count: None,
        error: None,
        warning: None,
        warning_code: None,
    };

    mount_guard::begin(
        paths.inflight,
        mount_guard::Stage::Inject,
        provider.as_str(),
        &format!(
            "mode={} configured={}",
            provider.as_str(),
            configured.as_str()
        ),
        boot_id,
        epoch.generation,
    )
    .context("Folk Mount could not record the injection step")?;
    write_runtime_at(paths.runtime, &running)?;

    on_started(provider);

    let previous_nomount = previous
        .as_ref()
        .is_some_and(|record| record.provider.as_deref() == Some("nomount"));
    let started = Instant::now();
    let (provider, run, fallback) = match run(provider) {
        ProviderRun::Failed { outcome, error }
            if provider == Provider::Nomount
                && !outcome.partial
                && (!previous_nomount || error.is::<crate::nomount::RulesCleared>()) =>
        {
            clear_nomount_ui();
            warn!("nomount: {error:#}; falling back to the built-in engine");
            let note = format!("NoMount unavailable ({error:#}); switched to the built-in engine");
            mount_guard::begin(
                paths.inflight,
                mount_guard::Stage::Inject,
                Provider::Builtin.as_str(),
                "configured=nomount",
                boot_id,
                epoch.generation,
            )
            .context("Folk Mount could not record the fallback step")?;
            running.provider = Some(Provider::Builtin.as_str().to_string());
            write_runtime_at(paths.runtime, &running)?;
            (Provider::Builtin, run(Provider::Builtin), Some(note))
        }
        ProviderRun::Failed { mut outcome, error }
            if provider == Provider::Nomount && previous_nomount =>
        {
            outcome.partial = true;
            (provider, ProviderRun::Failed { outcome, error }, None)
        }
        run => (provider, run, None),
    };
    info!(
        "Folk Mount: configured={} actual={} elapsed={} ms",
        configured.as_str(),
        provider.as_str(),
        started.elapsed().as_millis()
    );

    let outcome = match &run {
        ProviderRun::Ok(outcome) | ProviderRun::Failed { outcome, .. } => outcome,
    };
    if outcome.partial
        && let Err(record_error) = mount_guard::begin(
            paths.inflight,
            mount_guard::Stage::Failed,
            provider.as_str(),
            &format!("configured={}", configured.as_str()),
            boot_id,
            epoch.generation,
        )
    {
        warn!("Folk Mount could not persist the failed step: {record_error:#}");
    }

    match run {
        ProviderRun::Ok(outcome) => {
            if ui_fallback {
                clear_nomount_ui();
            }
            let result = if outcome.partial {
                "partial"
            } else if outcome.noop {
                "noop"
            } else {
                "mounted"
            };
            log::debug!(
                "folk mount: provider={} targets={} skipped={}",
                outcome.provider.as_str(),
                outcome.target_count,
                outcome.skipped_count
            );
            let warning = guard_note
                .map(|message| RuntimeWarning {
                    message,
                    code: guard_code,
                })
                .or_else(|| {
                    fallback.map(|message| RuntimeWarning {
                        message,
                        code: Some("nomount_driver_unavailable"),
                    })
                })
                .or_else(|| {
                    outcome
                        .warnings
                        .first()
                        .cloned()
                        .map(|message| RuntimeWarning {
                            message,
                            code: None,
                        })
                });
            finish_runtime_at(
                paths,
                epoch,
                provider,
                result,
                (provider != Provider::Metamodule).then_some(outcome.target_count),
                None,
                warning,
                Some(configured),
            );
            Ok(outcome)
        }
        ProviderRun::Failed { outcome, error } => {
            if provider == Provider::Nomount {
                clear_nomount_ui();
            }
            let result = if outcome.partial { "partial" } else { "failed" };
            warn!(
                "folk mount: provider={} {} (targets={}, skipped={}, residue={:?}): {error:#}",
                outcome.provider.as_str(),
                result,
                outcome.target_count,
                outcome.skipped_count,
                outcome.residue
            );
            let warning = guard_note
                .map(|message| RuntimeWarning {
                    message,
                    code: guard_code,
                })
                .or_else(|| {
                    fallback.map(|message| RuntimeWarning {
                        message,
                        code: Some("nomount_driver_unavailable"),
                    })
                });
            finish_runtime_at(
                paths,
                epoch,
                provider,
                result,
                (provider != Provider::Metamodule).then_some(outcome.target_count),
                Some(format!("{error:#}")),
                warning,
                Some(configured),
            );
            Err(error)
        }
    }
}
