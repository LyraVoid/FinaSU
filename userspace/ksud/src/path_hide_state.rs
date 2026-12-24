use anyhow::{Result, bail};
use serde::{Deserialize, Serialize};

pub const PATH_HIDE_PATH_MAX: usize = 1024;
pub const PATH_HIDE_MAX_RULES: usize = 256;

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ConfigFile {
    pub enabled: bool,
    #[serde(default)]
    pub paths: Vec<String>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct PathHideError {
    pub path: String,
    pub message: String,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct RuntimeState {
    pub boot_id: String,
    pub enabled: bool,
    pub applied: Vec<String>,
    pub applied_digest: String,
    pub errors: Vec<PathHideError>,
    pub pending_reboot: bool,
}

#[derive(Clone, Copy, Debug, Default)]
pub struct KernelStatus {
    pub enabled: bool,
    pub compat_supported: bool,
    pub rule_count: u32,
    pub max_rules: u32,
}

pub fn normalize_path(raw: &str) -> Result<String> {
    if raw.is_empty() || raw.len() >= PATH_HIDE_PATH_MAX || raw.contains('\0') {
        bail!("Path is empty or too long");
    }
    if !raw.starts_with('/') || raw.len() < 2 || raw.ends_with('/') {
        bail!("Path must be an absolute path without a trailing slash");
    }
    for component in raw[1..].split('/') {
        if component.is_empty() || component == "." || component == ".." {
            bail!("Path must not contain empty, '.' or '..' components");
        }
        if component.len() > 255 {
            bail!("Path component is too long");
        }
    }
    Ok(raw.to_owned())
}

pub fn normalize(mut config: ConfigFile) -> Result<ConfigFile> {
    let mut paths = Vec::with_capacity(config.paths.len());
    for path in config.paths {
        paths.push(normalize_path(&path)?);
    }
    paths.sort();
    paths.dedup();
    if paths.len() > PATH_HIDE_MAX_RULES {
        bail!("Path hiding supports at most {PATH_HIDE_MAX_RULES} rules");
    }
    config.paths = paths;
    Ok(config)
}

pub fn config_digest(config: &ConfigFile) -> String {
    let payload = serde_json::to_vec(config).unwrap_or_default();
    sha256::digest(&payload)
}

pub fn derive_state(
    config: Option<&ConfigFile>,
    config_error: Option<&str>,
    kernel: Option<KernelStatus>,
    kernel_error: Option<&str>,
    runtime: Option<&RuntimeState>,
) -> &'static str {
    if config_error.is_some() || kernel_error.is_some() {
        return "failed";
    }
    let Some(kernel) = kernel else {
        return "unavailable";
    };
    let errors_empty = runtime.is_none_or(|state| state.errors.is_empty());
    let pending_reboot = runtime.is_some_and(|state| state.pending_reboot);
    let Some(saved) = config else {
        return if kernel.enabled || pending_reboot || !errors_empty {
            "failed"
        } else {
            "saved"
        };
    };
    if !saved.enabled {
        if kernel.enabled || pending_reboot || !errors_empty {
            return "failed";
        }
        return "saved";
    }
    let digest = config_digest(saved);
    let applied_matches = runtime.is_some_and(|state| {
        state.enabled
            && state.applied_digest == digest
            && state.errors.is_empty()
            && !state.pending_reboot
    });
    if kernel.enabled && applied_matches && kernel.rule_count as usize == saved.paths.len() {
        "applied"
    } else if !kernel.enabled && errors_empty && !pending_reboot && runtime.is_none() {
        "saved"
    } else {
        "failed"
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_and_sorts_paths() {
        let config = normalize(ConfigFile {
            enabled: true,
            paths: vec!["/z".to_owned(), "/a/b".to_owned(), "/a/b".to_owned()],
        })
        .unwrap();
        assert_eq!(config.paths, vec!["/a/b".to_owned(), "/z".to_owned()]);
    }

    #[test]
    fn rejects_invalid_paths() {
        for path in [
            "",
            "/",
            "relative",
            "/trailing/",
            "//double",
            "/a/./b",
            "/a/../b",
            "/a\0b",
            &format!("/{}", "a".repeat(1024)),
        ] {
            assert!(normalize_path(path).is_err(), "accepted {path:?}");
        }
        assert!(
            normalize(ConfigFile {
                enabled: false,
                paths: (0..=PATH_HIDE_MAX_RULES)
                    .map(|index| format!("/p{index}"))
                    .collect(),
            })
            .is_err()
        );
    }

    fn config(enabled: bool, paths: &[&str]) -> ConfigFile {
        ConfigFile {
            enabled,
            paths: paths.iter().map(|path| (*path).to_owned()).collect(),
        }
    }

    fn runtime(config: &ConfigFile) -> RuntimeState {
        RuntimeState {
            boot_id: "boot".to_owned(),
            enabled: config.enabled,
            applied: config.paths.clone(),
            applied_digest: config_digest(config),
            errors: Vec::new(),
            pending_reboot: false,
        }
    }

    fn kernel(enabled: bool, rule_count: u32) -> KernelStatus {
        KernelStatus {
            enabled,
            compat_supported: true,
            rule_count,
            max_rules: PATH_HIDE_MAX_RULES as u32,
        }
    }

    #[test]
    fn applied_state_requires_the_saved_config_digest() {
        let saved = config(true, &["/a", "/b"]);
        let state = runtime(&saved);
        assert_eq!(
            derive_state(
                Some(&saved),
                None,
                Some(kernel(true, 2)),
                None,
                Some(&state)
            ),
            "applied"
        );

        let new_saved = config(true, &["/a", "/c"]);
        assert_eq!(
            derive_state(
                Some(&new_saved),
                None,
                Some(kernel(true, 2)),
                None,
                Some(&state)
            ),
            "failed"
        );
        assert_eq!(
            derive_state(
                Some(&saved),
                None,
                Some(kernel(true, 1)),
                None,
                Some(&state)
            ),
            "failed"
        );
    }

    #[test]
    fn disabled_saved_config_is_not_saved_when_kernel_is_still_enabled() {
        let saved = config(false, &[]);
        assert_eq!(
            derive_state(Some(&saved), None, Some(kernel(true, 1)), None, None),
            "failed"
        );
        assert_eq!(
            derive_state(Some(&saved), None, Some(kernel(false, 0)), None, None),
            "saved"
        );
    }

    #[test]
    fn cleared_config_still_reports_kernel_cleanup_failure() {
        let state = RuntimeState {
            pending_reboot: true,
            ..Default::default()
        };
        assert_eq!(
            derive_state(None, None, Some(kernel(false, 0)), None, Some(&state)),
            "failed"
        );
    }

    #[test]
    fn failures_and_unavailable_states_are_distinct() {
        let saved = config(true, &["/a"]);
        assert_eq!(
            derive_state(None, Some("bad config"), None, None, None),
            "failed"
        );
        assert_eq!(
            derive_state(Some(&saved), None, None, Some("ENOTTY"), None),
            "failed"
        );
        assert_eq!(
            derive_state(Some(&saved), None, None, None, None),
            "unavailable"
        );
        let mut failed = runtime(&saved);
        failed.errors.push(PathHideError {
            path: "/a".to_owned(),
            message: "ENOENT".to_owned(),
        });
        assert_eq!(
            derive_state(
                Some(&saved),
                None,
                Some(kernel(true, 1)),
                None,
                Some(&failed)
            ),
            "failed"
        );
        assert_eq!(
            derive_state(
                Some(&saved),
                None,
                Some(kernel(false, 0)),
                None,
                Some(&failed)
            ),
            "failed"
        );
    }
}
