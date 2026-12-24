use crate::path_hide_state::{
    ConfigFile, KernelStatus, PATH_HIDE_MAX_RULES, PathHideError, RuntimeState, config_digest,
    derive_state, normalize, normalize_path,
};
use crate::{ksucalls, utils};
use anyhow::{Context, Error, Result, bail};
use log::{info, warn};
use serde::Deserialize;
use serde::de::DeserializeOwned;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::os::fd::AsRawFd;
use std::os::unix::fs::{DirBuilderExt, MetadataExt, OpenOptionsExt, PermissionsExt};
use std::path::{Path, PathBuf};

const WORKING_DIR: &str = "/data/adb/ksu";
const CONFIG_PATH: &str = "/data/adb/ksu/path_hide.json";
const LOCK_PATH: &str = "/data/adb/ksu/.path_hide.lock";
const RUNTIME_PATH: &str = "/data/adb/ksu/path_hide.runtime.json";
const BOOT_ID_PATH: &str = "/proc/sys/kernel/random/boot_id";
const MAX_CONFIG_BYTES: usize = 2 * 1024 * 1024;
const MAX_RUNTIME_BYTES: usize = 4 * 1024 * 1024;
const MAX_INPUT_BYTES: usize = 2 * 1024 * 1024;
const SUSFS_BLOCKED: &str = "SUSFS is active; independent path hiding is blocked";

#[derive(Debug, Clone, clap::Subcommand)]
pub enum Command {
    /// Show saved configuration and applied kernel state as JSON
    Status,
    /// Replace the persisted configuration from JSON on stdin and apply it
    Set,
    /// Add paths from JSON on stdin and apply them atomically
    Add,
    /// Remove a path from JSON on stdin and apply the result
    Remove,
    /// Replace a path from JSON on stdin and apply the result
    Replace,
    /// Enable path hiding using the persisted configuration
    Enable,
    /// Disable path hiding and clear applied rules
    Disable,
    /// Remove persisted state and clear applied rules
    Clear,
    /// Reapply the persisted configuration
    Apply,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct AddInput {
    paths: Vec<String>,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct RemoveInput {
    path: String,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct ReplaceInput {
    old: String,
    new: String,
}

struct ConfigLock(File);

impl Drop for ConfigLock {
    fn drop(&mut self) {
        unsafe {
            libc::flock(self.0.as_raw_fd(), libc::LOCK_UN);
        }
    }
}

fn ensure_root() -> Result<()> {
    if unsafe { libc::geteuid() } != 0 {
        bail!("Root is required for path hiding management");
    }
    Ok(())
}

fn ensure_working_dir() -> Result<()> {
    match fs::symlink_metadata(WORKING_DIR) {
        Ok(metadata) => {
            if !metadata.is_dir() || metadata.uid() != 0 {
                bail!("Unsafe path hiding working directory");
            }
            if metadata.mode() & 0o022 != 0 {
                let mode = metadata.mode() & 0o7777 & !0o022;
                fs::set_permissions(WORKING_DIR, fs::Permissions::from_mode(mode))
                    .context("Repair path hiding working directory permissions")?;
                let repaired = fs::symlink_metadata(WORKING_DIR)
                    .context("Inspect repaired path hiding directory")?;
                if !repaired.is_dir() || repaired.mode() & 0o022 != 0 {
                    bail!("Unsafe path hiding working directory");
                }
            }
        }
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => {
            fs::DirBuilder::new()
                .mode(0o755)
                .create(WORKING_DIR)
                .context("Create path hiding working directory")?;
        }
        Err(error) => return Err(error).context("Inspect path hiding working directory"),
    }
    Ok(())
}

fn acquire_lock() -> Result<ConfigLock> {
    ensure_working_dir()?;
    let file = OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .mode(0o600)
        .custom_flags(libc::O_NOFOLLOW)
        .open(LOCK_PATH)
        .context("Open path hiding lock")?;
    let metadata = file.metadata().context("Inspect path hiding lock")?;
    if !metadata.is_file() || metadata.uid() != 0 || metadata.mode() & 0o077 != 0 {
        bail!("Unsafe path hiding lock");
    }
    if unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } != 0 {
        bail!("Path hiding is busy; retry later");
    }
    Ok(ConfigLock(file))
}

fn kernel_unsupported(error: &Error) -> bool {
    matches!(
        kernel_errno(error),
        Some(libc::EOPNOTSUPP | libc::ENOTTY | libc::ENOSYS)
    )
}

fn kernel_errno(error: &Error) -> Option<i32> {
    error.downcast_ref::<std::io::Error>()?.raw_os_error()
}

fn susfs_active() -> bool {
    Path::new("/sys/module/susfs_guard_lkm").is_dir()
        || crate::susfs::detect().status != "not_detected"
}

fn read_secure(path: &str, limit: usize, label: &str) -> Result<Option<Vec<u8>>> {
    let file = match OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK)
        .open(path)
    {
        Ok(file) => file,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(error).with_context(|| format!("Open {label}")),
    };
    let metadata = file
        .metadata()
        .with_context(|| format!("Inspect {label}"))?;
    if !metadata.is_file() || metadata.uid() != 0 || metadata.mode() & 0o077 != 0 {
        bail!("Unsafe {label} permissions");
    }
    let mut bytes = Vec::new();
    file.take((limit + 1) as u64)
        .read_to_end(&mut bytes)
        .with_context(|| format!("Read {label}"))?;
    if bytes.len() > limit {
        bail!("{label} is too large");
    }
    Ok(Some(bytes))
}

fn write_secure_atomic(path: &str, payload: &[u8], mode: u32, label: &str) -> Result<()> {
    ensure_working_dir()?;
    let target = Path::new(path);
    let temporary = PathBuf::from(format!("{}.tmp.{}", path, std::process::id()));
    let result = (|| -> Result<()> {
        let mut file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(mode)
            .custom_flags(libc::O_NOFOLLOW)
            .open(&temporary)
            .with_context(|| format!("Create {label}"))?;
        file.write_all(payload)
            .with_context(|| format!("Write {label}"))?;
        file.sync_all().with_context(|| format!("Sync {label}"))?;
        fs::rename(&temporary, target).with_context(|| format!("Replace {label}"))?;
        File::open(WORKING_DIR)
            .context("Open path hiding directory")?
            .sync_all()
            .context("Sync path hiding directory")?;
        Ok(())
    })();
    if result.is_err() {
        let _ = fs::remove_file(&temporary);
    }
    result
}

fn read_config() -> Result<Option<ConfigFile>> {
    let Some(bytes) = read_secure(CONFIG_PATH, MAX_CONFIG_BYTES, "path hiding config")? else {
        return Ok(None);
    };
    let config =
        serde_json::from_slice::<ConfigFile>(&bytes).context("Parse path hiding config")?;
    Ok(Some(normalize(config)?))
}

fn write_config(config: &ConfigFile) -> Result<()> {
    let payload = serde_json::to_vec_pretty(config).context("Serialize path hiding config")?;
    write_secure_atomic(CONFIG_PATH, &payload, 0o600, "path hiding config")
}

fn remove_config() -> Result<()> {
    match fs::remove_file(CONFIG_PATH) {
        Ok(()) => {}
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(error).context("Remove path hiding config"),
    }
    File::open(WORKING_DIR)
        .context("Open path hiding directory")?
        .sync_all()
        .context("Sync path hiding directory")?;
    Ok(())
}

fn current_boot_id() -> String {
    fs::read_to_string(BOOT_ID_PATH)
        .map(|value| value.trim().to_owned())
        .unwrap_or_default()
}

fn read_runtime() -> Result<Option<RuntimeState>> {
    let Some(bytes) = read_secure(RUNTIME_PATH, MAX_RUNTIME_BYTES, "path hiding runtime state")?
    else {
        return Ok(None);
    };
    Ok(Some(
        serde_json::from_slice::<RuntimeState>(&bytes)
            .context("Parse path hiding runtime state")?,
    ))
}

fn write_runtime(state: &RuntimeState) -> Result<()> {
    let payload =
        serde_json::to_vec_pretty(state).context("Serialize path hiding runtime state")?;
    write_secure_atomic(RUNTIME_PATH, &payload, 0o600, "path hiding runtime state")
}

fn clear_runtime() -> Result<()> {
    match fs::remove_file(RUNTIME_PATH) {
        Ok(()) => {}
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(error).context("Remove path hiding runtime state"),
    }
    File::open(WORKING_DIR)
        .context("Open path hiding directory")?
        .sync_all()
        .context("Sync path hiding directory")?;
    Ok(())
}

fn query_kernel_status() -> Result<Option<KernelStatus>> {
    match ksucalls::path_hide_status() {
        Ok(cmd) => {
            if cmd.supported == 0 {
                Ok(None)
            } else {
                Ok(Some(KernelStatus {
                    enabled: cmd.enabled != 0,
                    compat_supported: cmd.compat_supported != 0,
                    rule_count: cmd.rule_count,
                    max_rules: cmd.max_rules,
                }))
            }
        }
        Err(error) if kernel_unsupported(&error) => Ok(None),
        Err(error) => Err(error.context("Read path hiding kernel status")),
    }
}

fn runtime_error(path: &str, message: &str) -> PathHideError {
    PathHideError {
        path: path.to_owned(),
        message: message.to_owned(),
    }
}

fn apply_config(config: &ConfigFile, previous: Option<&ConfigFile>) -> (RuntimeState, bool) {
    let mut runtime = RuntimeState {
        boot_id: current_boot_id(),
        enabled: config.enabled,
        ..Default::default()
    };
    if !config.enabled || susfs_active() {
        match ksucalls::path_hide_set_enabled(false) {
            Ok(_) => {}
            Err(error) if kernel_unsupported(&error) => {}
            Err(error) => {
                runtime
                    .errors
                    .push(runtime_error("", &format!("{error:#}")));
                runtime.pending_reboot = previous.is_some_and(|old| old.enabled)
                    || query_kernel_status()
                        .ok()
                        .flatten()
                        .is_some_and(|kernel| kernel.enabled);
            }
        }
        return (runtime, false);
    }
    let kernel = match query_kernel_status() {
        Ok(Some(kernel)) => kernel,
        Ok(None) => {
            runtime.errors.push(runtime_error(
                "",
                "Path hiding is not supported by the current kernel",
            ));
            return (runtime, false);
        }
        Err(error) => {
            runtime
                .errors
                .push(runtime_error("", &format!("Read kernel status: {error:#}")));
            return (runtime, false);
        }
    };
    if let Err(error) = ksucalls::path_hide_begin() {
        runtime
            .errors
            .push(runtime_error("", &format!("Begin rule update: {error:#}")));
        return (runtime, false);
    }
    let mut all_missing = true;
    for path in &config.paths {
        if let Err(error) = ksucalls::path_hide_add(path) {
            all_missing &= kernel_errno(&error) == Some(libc::ENOENT);
            runtime
                .errors
                .push(runtime_error(path, &format!("{error:#}")));
        }
    }
    if !runtime.errors.is_empty() {
        let _ = ksucalls::path_hide_abort();
        return (runtime, all_missing);
    }
    let enabled_here = if kernel.enabled {
        false
    } else {
        if let Err(error) = ksucalls::path_hide_set_enabled(true) {
            let _ = ksucalls::path_hide_abort();
            runtime
                .errors
                .push(runtime_error("", &format!("Enable path hiding: {error:#}")));
            runtime.pending_reboot = previous.is_some_and(|old| old.enabled);
            return (runtime, false);
        }
        true
    };
    if let Err(error) = ksucalls::path_hide_commit() {
        let _ = ksucalls::path_hide_abort();
        if enabled_here {
            let _ = ksucalls::path_hide_set_enabled(false);
        }
        runtime.errors.push(runtime_error(
            "",
            &format!("Publish path hiding rules: {error:#}"),
        ));
        runtime.pending_reboot = previous.is_some_and(|old| old.enabled);
        return (runtime, false);
    }
    runtime.applied.clone_from(&config.paths);
    runtime.applied_digest = config_digest(config);
    (runtime, false)
}

fn print_status() -> Result<()> {
    let _lock = acquire_lock()?;
    let (config, config_error) = match read_config() {
        Ok(config) => (config, None),
        Err(error) => (None, Some(format!("{error:#}"))),
    };
    let saved = config.clone().unwrap_or_default();
    let configured = config.is_some();
    let susfs_blocked = susfs_active();
    let kernel_result = query_kernel_status();
    let (kernel, kernel_error) = match kernel_result {
        Ok(kernel) => (kernel, None),
        Err(error) => (None, Some(format!("{error:#}"))),
    };
    let supported = kernel.is_some();
    let (runtime, runtime_read_error) = if supported && config_error.is_none() {
        match read_runtime() {
            Ok(Some(state)) if state.boot_id == current_boot_id() => (Some(state), None),
            Ok(_) => (None, None),
            Err(error) => (None, Some(format!("{error:#}"))),
        }
    } else {
        (None, None)
    };
    let mut errors = runtime
        .as_ref()
        .map_or_else(Vec::new, |state| state.errors.clone());
    if let Some(error) = runtime_read_error.as_deref() {
        errors.push(runtime_error("", &format!("Read runtime state: {error}")));
    }
    let pending_reboot = runtime.as_ref().is_some_and(|state| state.pending_reboot);
    let state = if susfs_blocked {
        "blocked"
    } else if runtime_read_error.is_some() {
        "failed"
    } else {
        derive_state(
            config.as_ref(),
            config_error.as_deref(),
            kernel,
            kernel_error.as_deref(),
            runtime.as_ref(),
        )
    };
    println!(
        "{}",
        serde_json::json!({
            "supported": supported,
            "susfs_blocked": susfs_blocked,
            "compat_supported": kernel.is_some_and(|value| value.compat_supported),
            "configured": configured,
            "state": state,
            "pending_reboot": pending_reboot,
            "saved": {
                "enabled": saved.enabled,
                "paths": saved.paths,
            },
            "kernel": {
                "enabled": kernel.is_some_and(|value| value.enabled),
                "rule_count": kernel.map_or(0, |value| value.rule_count),
                "max_rules": kernel.map_or(0, |value| value.max_rules),
            },
            "errors": errors,
            "config_error": config_error,
            "kernel_error": kernel_error,
        })
    );
    Ok(())
}

fn status() -> Result<()> {
    print_status()
}

fn read_limited_stdin() -> Result<Vec<u8>> {
    let mut bytes = Vec::new();
    std::io::stdin()
        .take((MAX_INPUT_BYTES + 1) as u64)
        .read_to_end(&mut bytes)
        .context("Read path hiding config from stdin")?;
    if bytes.len() > MAX_INPUT_BYTES {
        bail!("Path hiding config input is too large");
    }
    Ok(bytes)
}

fn parse_stdin_json<T: DeserializeOwned>() -> Result<T> {
    let bytes = read_limited_stdin()?;
    serde_json::from_slice::<T>(&bytes).context("Parse path hiding input")
}

fn parse_input() -> Result<ConfigFile> {
    let config: ConfigFile = parse_stdin_json()?;
    normalize(config)
}

fn persist_and_apply(config: &ConfigFile, previous: Option<&ConfigFile>) -> Result<()> {
    write_config(config)?;
    let (runtime, _) = apply_config(config, previous);
    if config.enabled || !runtime.errors.is_empty() || runtime.pending_reboot {
        write_runtime(&runtime)?;
    } else {
        clear_runtime()?;
    }
    Ok(())
}

fn set_command() -> Result<()> {
    let config = parse_input()?;
    let _lock = acquire_lock()?;
    if config.enabled && susfs_active() {
        bail!(SUSFS_BLOCKED);
    }
    let previous = read_config().ok().flatten();
    persist_and_apply(&config, previous.as_ref())?;
    info!(
        "path-hide: event=set enabled={} paths={}",
        config.enabled,
        config.paths.len()
    );
    Ok(())
}

fn add_command() -> Result<()> {
    let input: AddInput = parse_stdin_json()?;
    if input.paths.is_empty() {
        bail!("Enter at least one path");
    }
    let _lock = acquire_lock()?;
    let previous = read_config()?;
    let mut config = previous.clone().unwrap_or_default();
    for raw in input.paths {
        let path = normalize_path(&raw)?;
        if config.paths.contains(&path) {
            bail!("Path already exists: {path}");
        }
        config.paths.push(path);
    }
    if config.paths.len() > PATH_HIDE_MAX_RULES {
        bail!("Path hiding supports at most {PATH_HIDE_MAX_RULES} rules");
    }
    let config = normalize(config)?;
    persist_and_apply(&config, previous.as_ref())?;
    info!(
        "path-hide: event=add enabled={} paths={}",
        config.enabled,
        config.paths.len()
    );
    Ok(())
}

fn remove_command() -> Result<()> {
    let input: RemoveInput = parse_stdin_json()?;
    let path = normalize_path(&input.path)?;
    let _lock = acquire_lock()?;
    let previous = read_config()?;
    let mut config = previous
        .clone()
        .context("No saved path hiding configuration")?;
    let index = config
        .paths
        .iter()
        .position(|saved| saved == &path)
        .context("Path is no longer in the list")?;
    config.paths.remove(index);
    let config = normalize(config)?;
    persist_and_apply(&config, previous.as_ref())?;
    info!(
        "path-hide: event=remove enabled={} paths={}",
        config.enabled,
        config.paths.len()
    );
    Ok(())
}

fn replace_command() -> Result<()> {
    let input: ReplaceInput = parse_stdin_json()?;
    let old = normalize_path(&input.old)?;
    let new = normalize_path(&input.new)?;
    let _lock = acquire_lock()?;
    let previous = read_config()?;
    let mut config = previous
        .clone()
        .context("No saved path hiding configuration")?;
    let index = config
        .paths
        .iter()
        .position(|saved| saved == &old)
        .context("Path is no longer in the list")?;
    if new != old && config.paths.contains(&new) {
        bail!("Path already exists");
    }
    config.paths[index] = new;
    let config = normalize(config)?;
    persist_and_apply(&config, previous.as_ref())?;
    info!(
        "path-hide: event=replace enabled={} paths={}",
        config.enabled,
        config.paths.len()
    );
    Ok(())
}

fn enable_command() -> Result<()> {
    let _lock = acquire_lock()?;
    if susfs_active() {
        bail!(SUSFS_BLOCKED);
    }
    let previous = read_config()?;
    let mut config = previous.clone().unwrap_or_default();
    config.enabled = true;
    persist_and_apply(&config, previous.as_ref())?;
    info!("path-hide: event=enable paths={}", config.paths.len());
    Ok(())
}

fn disable_command() -> Result<()> {
    let _lock = acquire_lock()?;
    let previous = read_config()?;
    let mut config = previous.clone().unwrap_or_default();
    config.enabled = false;
    persist_and_apply(&config, previous.as_ref())?;
    info!("path-hide: event=disable");
    Ok(())
}

fn clear_command() -> Result<()> {
    let _lock = acquire_lock()?;
    let disable_error = match ksucalls::path_hide_set_enabled(false) {
        Ok(_) => None,
        Err(error) if kernel_unsupported(&error) => None,
        Err(error) => Some(format!("{error:#}")),
    };
    remove_config()?;
    if let Some(error) = disable_error {
        warn!("path-hide: kernel disable failed: {error}");
        let runtime = RuntimeState {
            boot_id: current_boot_id(),
            enabled: false,
            errors: vec![runtime_error(
                "",
                &format!("Disable path hiding kernel state: {error}"),
            )],
            pending_reboot: true,
            ..Default::default()
        };
        write_runtime(&runtime)?;
    } else {
        clear_runtime()?;
    }
    info!("path-hide: event=clear");
    Ok(())
}

fn apply_command() -> Result<()> {
    let _lock = acquire_lock()?;
    if susfs_active() {
        bail!(SUSFS_BLOCKED);
    }
    let config = read_config()?;
    if let Some(config) = config {
        let (runtime, _) = apply_config(&config, Some(&config));
        if runtime.errors.is_empty() && !config.enabled {
            clear_runtime()?;
        } else {
            write_runtime(&runtime)?;
        }
        info!(
            "path-hide: event=apply enabled={} applied={} errors={}",
            config.enabled,
            runtime.applied.len(),
            runtime.errors.len()
        );
    } else {
        if let Err(error) = ksucalls::path_hide_set_enabled(false)
            && !kernel_unsupported(&error)
        {
            return Err(error).context("Disable path hiding kernel state");
        }
        clear_runtime()?;
    }
    Ok(())
}

pub fn run(command: &Command) -> Result<()> {
    ensure_root()?;
    match command {
        Command::Status => status(),
        Command::Set => {
            set_command()?;
            status()
        }
        Command::Add => {
            add_command()?;
            status()
        }
        Command::Remove => {
            remove_command()?;
            status()
        }
        Command::Replace => {
            replace_command()?;
            status()
        }
        Command::Enable => {
            enable_command()?;
            status()
        }
        Command::Disable => {
            disable_command()?;
            status()
        }
        Command::Clear => {
            clear_command()?;
            status()
        }
        Command::Apply => {
            apply_command()?;
            status()
        }
    }
}

fn boot_apply_inner() -> Result<bool> {
    let _lock = acquire_lock()?;
    let Some(config) = read_config()? else {
        match ksucalls::path_hide_set_enabled(false) {
            Ok(_) => clear_runtime()?,
            Err(error) if kernel_unsupported(&error) => clear_runtime()?,
            Err(error) => {
                let runtime = RuntimeState {
                    boot_id: current_boot_id(),
                    enabled: false,
                    errors: vec![runtime_error("", &format!("{error:#}"))],
                    pending_reboot: true,
                    ..Default::default()
                };
                write_runtime(&runtime)?;
            }
        }
        return Ok(false);
    };
    if !config.enabled {
        match ksucalls::path_hide_set_enabled(false) {
            Ok(_) => clear_runtime()?,
            Err(error) if kernel_unsupported(&error) => clear_runtime()?,
            Err(error) => {
                let runtime = RuntimeState {
                    boot_id: current_boot_id(),
                    enabled: false,
                    errors: vec![runtime_error("", &format!("{error:#}"))],
                    pending_reboot: true,
                    ..Default::default()
                };
                write_runtime(&runtime)?;
            }
        }
        return Ok(false);
    }
    let (runtime, retry_missing) = apply_config(&config, Some(&config));
    write_runtime(&runtime)?;
    if !runtime.errors.is_empty() {
        warn!(
            "path-hide: event=boot-apply errors={} applied={}",
            runtime.errors.len(),
            runtime.applied.len()
        );
    }
    Ok(retry_missing)
}

pub fn boot_apply(retry_missing: bool) {
    if utils::is_safe_mode() {
        info!("path-hide: event=boot-apply skipped=safe-mode");
        return;
    }
    let retries = if retry_missing { 10 } else { 0 };
    for attempt in 0..=retries {
        match boot_apply_inner() {
            Ok(true) if attempt < retries => std::thread::sleep(std::time::Duration::from_secs(1)),
            Ok(_) => break,
            Err(error) => {
                warn!("path-hide: event=boot-apply error={error:#}");
                break;
            }
        }
    }
}
