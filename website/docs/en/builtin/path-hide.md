---
title: Path Hiding
description: Entry, requirements, states, SUSFS priority and boundaries of FinaSU's independent kernel path hiding
createTime: 2026/12/25 00:00:00
permalink: /en/builtin/path-hide/
copyright:
  creation: original
  license: CC-BY-4.0
  author:
    name: LyraVoid
---

# Path Hiding

<Badge text="Kernel feature" type="info" /> <Badge text="Up to 256 rules" type="tip" /> <Badge text="SUSFS takes priority" type="warning" />

==Path hiding makes selected paths appear not to exist to target apps through FinaSU's kernel backend==. It does not depend on SUSFS and does not change real mounts or file contents; it is a different mechanism from SUSFS path hiding and [Custom Unmount Mountpoints](/en/setting/umount-paths/).

## Entry and Page

The entry is **Settings → Features → Path hiding**. From top to bottom, the page shows:

1. The enable switch, the backend type and how many rules the kernel currently accepts.
2. The saved hidden paths, with add, batch add, edit and remove actions.
3. "Reapply saved configuration" and "Clear path hiding configuration".

When the page says a reboot is required, the kernel keeps the previous rules until the saved configuration is applied after boot.

## Requirements

All of the following must hold:

| Check | Where to verify it |
| --- | --- |
| The current kernel provides the path hiding backend and is not built with `CONFIG_KSU_SUSFS_SUS_PATH` | The page does not say path hiding is unsupported; with that build option, [SUSFS](/en/builtin/susfs/) handles path hiding |
| The target non-root app has "Unmount modules" enabled in its App Profile | [App Profile](/en/manager/app-profile/); "Unmount modules by default" decides when no override exists |
| SUSFS is not running | A **Blocked** state means SUSFS takes priority |
| The target process is 64-bit, or the kernel provides 32-bit compatibility hooks | A page note says 32-bit compatibility hooks are unavailable, hiding applies to 64-bit processes only |

Root UIDs and the Manager itself are not affected by these rules. The kernel evaluates rules against the current process and UID, so already-running apps are also affected on their next access; if an app cached directory results, close it completely and reopen it before verifying.

## Adding Paths

You can enter absolute paths one at a time or in a batch, saving up to 256 rules. A path must:

- start with `/` and not be the root `/`;
- not end with `/`, and contain no empty segment, `.` or `..`;
- have each component at most 255 bytes and the whole path less than 1024 bytes.

For example:

```text
/data/local/tmp/example
```

After a file or directory is hidden, a matching app sees it as non-existent when accessing it, and parent directory listings omit it. Hiding a directory also hides its contents. If a file or directory is deleted and recreated at the same path, reapply the rule.

## Applying and States

Enabling, adding, editing or removing a path first saves the configuration and then tries to sync it to the running kernel. The page shows how many rules the kernel accepted:

::: table Page states

| State | Meaning | Next step |
| --- | --- | --- |
| **Saved** | Configuration is saved but not yet applied to the kernel | Reapply saved configuration, or let the next boot apply it |
| **Applied in kernel** | The kernel accepted every saved rule | Verify access and directory listing from the target app |
| **Saved; waiting for reboot** | The kernel cannot replace or turn off the old rules right now | Reboot the device fully and check again |
| **Blocked** | SUSFS is running and takes priority over independent path hiding | Stop SUSFS, or use SUSFS path rules |
| **Failed** | A configuration or kernel operation returned an error | Read the per-path error; fix the path and retry |
| **Unavailable** | The current kernel does not provide the path hiding interface, or was built with `CONFIG_KSU_SUSFS_SUS_PATH` | Use SUSFS path rules, or a kernel or package that includes the independent backend |

:::

::: warning Kernel acceptance does not prove hiding is effective

Verify access and directory listing in the target app process. Root apps, apps without "Unmount modules" and 32-bit processes are not affected.

:::

Changing or removing rules that are already applied usually requires a reboot; if the kernel cannot disable immediately, the page reports that a reboot is needed. **Reapply saved configuration** only syncs what is already saved; **Clear path hiding configuration** turns the feature off and deletes all saved paths, which may also require a full reboot.

At boot, `ksud` applies the saved configuration after the module mount stage; if a path does not exist yet, it is retried after boot completes.

## SUSFS Priority

A kernel built with `CONFIG_KSU_SUSFS_SUS_PATH=y` does not compile the independent path hiding backend. The page reports it as blocked or unavailable, and independent path hiding stays unavailable even after stopping SUSFS; SUSFS handles path hiding. On other kernels, while SUSFS is running, independent path hiding cannot be enabled or reapplied, and saved rules are not applied at boot. You can still edit or clear the saved paths.

When both provide path hiding, SUSFS handles it to keep two sets of kernel hooks from rewriting the same paths. On kernels that include the independent backend, stop SUSFS and reboot first to use independent path hiding; see [SUSFS](/en/builtin/susfs/).

## Boundaries

- Only manual absolute paths are supported; presets, mount view changes and `/proc/*/maps` hiding are out of scope.
- When 32-bit compatibility hooks are unavailable, hiding applies to 64-bit processes only.
- Kernel acceptance does not prove every target process sees the change, and it does not replace [module unmounting](/en/setting/root-policy/) or App Profile policy.
- This is not full hiding; apps may still detect the environment through other paths, mappings, properties or behavioral differences.

## Data and Diagnostics

```file-tree title="Path hiding locations"
/data/adb/ksu
├── path_hide.json            # saved switch and paths
└── path_hide.runtime.json    # this boot's apply result, errors and pending-reboot state
```

The Manager is the entry point for daily operations. For scripted diagnostics you can read the state read-only:

```sh
/data/adb/ksud path-hide status
```

The output is JSON and includes kernel support, compatibility hooks, accepted rule count, SUSFS blocking state and saved paths. Do not edit the configuration by hand or call the kernel interface directly.

## Related Pages

- [Feature Settings](/en/setting/function/)
- [Hiding & Kernel Security](/en/setting/hiding/)
- [Custom Unmount Mountpoints](/en/setting/umount-paths/)
- [SUSFS](/en/builtin/susfs/)
- [Built-In Capabilities Overview](/en/builtin/)
