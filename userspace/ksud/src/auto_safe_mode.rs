use anyhow::{Result, ensure};
use serde::{Deserialize, Serialize};
use std::{fs, io::ErrorKind, path::Path};

#[cfg(target_os = "android")]
const STATE: &str = const_format::concatcp!(crate::defs::WORKING_DIR, "auto_safe_mode.json");

#[derive(Clone, Copy, Debug, Default, Deserialize, PartialEq, Eq, Serialize)]
enum Phase {
    #[default]
    Complete,
    First,
    Second,
    Rescue,
    Rescued,
}

#[derive(Default, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
struct State {
    enabled: bool,
    boot_id: String,
    phase: Phase,
}

impl State {
    fn read(path: &Path) -> Result<Self> {
        match fs::read(path) {
            Ok(bytes) => Ok(serde_json::from_slice(&bytes)?),
            Err(e) if e.kind() == ErrorKind::NotFound => Ok(Self::default()),
            Err(e) => Err(e.into()),
        }
    }

    fn active(&self, id: &str) -> bool {
        !id.is_empty() && self.boot_id == id && matches!(self.phase, Phase::Rescue | Phase::Rescued)
    }
}

#[cfg(target_os = "android")]
#[derive(Debug, Clone, Copy, clap::Subcommand)]
pub enum Command {
    Status,
    Enable,
    Disable,
}

#[derive(Clone, Copy)]
enum Event {
    Set(bool),
    Start,
    Complete,
}

fn update(path: &Path, id: &str, event: Event) -> Result<bool> {
    if !matches!(event, Event::Set(_)) && !path.try_exists()? {
        return Ok(false);
    }
    ensure!(!id.is_empty(), "Missing boot ID");
    let _lock = crate::startup_epoch::try_lock(&path.with_extension("lock"), "Boot guard busy")?;
    let mut state = State::read(path)?;
    match event {
        Event::Set(enabled) if state.enabled != enabled => {
            state.enabled = enabled;
            state.phase = if state.active(id) {
                Phase::Rescued
            } else {
                Phase::Complete
            };
        }
        Event::Start if state.enabled && state.boot_id != id => {
            state.phase = match state.phase {
                Phase::Complete | Phase::Rescued => Phase::First,
                Phase::First => Phase::Second,
                Phase::Second | Phase::Rescue => Phase::Rescue,
            };
        }
        Event::Complete if state.boot_id == id => {
            state.phase = match state.phase {
                Phase::First | Phase::Second => Phase::Complete,
                Phase::Rescue => Phase::Rescued,
                _ => return Ok(state.active(id)),
            };
        }
        _ => return Ok(state.active(id)),
    }
    id.clone_into(&mut state.boot_id);
    crate::startup_epoch::write_state(path, &state)?;
    Ok(state.active(id))
}

#[cfg(target_os = "android")]
pub fn run(command: Command) -> Result<()> {
    let path = Path::new(STATE);
    if !matches!(command, Command::Status) {
        update(
            path,
            &crate::mount_guard::current_boot_id(),
            Event::Set(matches!(command, Command::Enable)),
        )?;
    }
    println!("{}", State::read(path)?.enabled);
    Ok(())
}

#[cfg(target_os = "android")]
pub fn active() -> bool {
    State::read(Path::new(STATE)).is_ok_and(|state| {
        !state.boot_id.is_empty() && state.active(&crate::mount_guard::current_boot_id())
    })
}

#[cfg(target_os = "android")]
pub fn start() -> Result<bool> {
    update(
        Path::new(STATE),
        &crate::mount_guard::current_boot_id(),
        Event::Start,
    )
}

#[cfg(target_os = "android")]
pub fn complete() -> Result<()> {
    update(
        Path::new(STATE),
        &crate::mount_guard::current_boot_id(),
        Event::Complete,
    )?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn disabled_by_default_and_disabling_breaks_the_streak() -> Result<()> {
        let dir = tempfile::tempdir()?;
        let path = &dir.path().join("state.json");
        for id in ["a", "b", "c"] {
            assert!(!update(path, id, Event::Start)?);
        }
        assert!(!path.exists());
        update(path, "c", Event::Set(true))?;
        update(path, "d", Event::Start)?;
        update(path, "e", Event::Start)?;
        update(path, "e", Event::Set(false))?;
        assert!(!update(path, "f", Event::Start)?);
        update(path, "f", Event::Set(true))?;
        assert!(!update(path, "g", Event::Start)?);
        Ok(())
    }

    #[test]
    fn two_distinct_unfinished_boots_trigger_rescue_for_the_whole_third_boot() -> Result<()> {
        let dir = tempfile::tempdir()?;
        let path = &dir.path().join("state.json");
        update(path, "setup", Event::Set(true))?;
        for id in ["a", "a", "b", "b"] {
            assert!(!update(path, id, Event::Start)?);
        }
        update(path, "a", Event::Complete)?;
        assert!(update(path, "c", Event::Start)?);
        assert!(update(path, "c", Event::Complete)?);
        assert!(update(path, "c", Event::Start)?);
        assert!(!State::read(path)?.active("d"));
        assert!(!update(path, "d", Event::Start)?);
        assert!(!update(path, "e", Event::Start)?);
        update(path, "e", Event::Complete)?;
        assert!(!update(path, "f", Event::Start)?);
        Ok(())
    }

    #[test]
    fn failed_rescue_retries_and_switching_off_keeps_current_boot_safe() -> Result<()> {
        let dir = tempfile::tempdir()?;
        let path = &dir.path().join("state.json");
        update(path, "setup", Event::Set(true))?;
        update(path, "a", Event::Start)?;
        update(path, "b", Event::Start)?;
        assert!(update(path, "c", Event::Start)?);
        assert!(update(path, "d", Event::Start)?);
        assert!(update(path, "d", Event::Set(false))?);
        assert!(update(path, "d", Event::Complete)?);
        assert!(!update(path, "e", Event::Start)?);
        assert!(!State::read(path)?.enabled);
        Ok(())
    }

    #[test]
    fn missing_boot_id_and_invalid_records_never_trigger_rescue() -> Result<()> {
        let dir = tempfile::tempdir()?;
        let path = &dir.path().join("state.json");
        update(path, "setup", Event::Set(true))?;
        update(path, "a", Event::Start)?;
        assert!(update(path, "", Event::Start).is_err());
        assert!(!update(path, "b", Event::Start)?);
        fs::write(path, "broken")?;
        assert!(update(path, "c", Event::Start).is_err());
        assert_eq!(fs::read_to_string(path)?, "broken");
        Ok(())
    }
}
