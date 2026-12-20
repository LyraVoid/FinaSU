# PanxCZ fork of FinaSU

Every change here is about installing root as a loadable module on a GKI device
with SUSFS in the same ramdisk, and about making BRENE's hardening work without
installing BRENE. The tree is rebased on `LyraVoid/FinaSU@v2.1.0` (the upstream
release this fork tracks), and the diff is deliberately small:

1. **`boot_patch` writes the SUSFS guard into the ramdisk.** The stock
   `boot-patch` already adds `init` (ksuinit) and the `<kmi>_kernelsu.ko` that
   matches the device. This fork also adds `susfs_guard_lkm.ko` from the
   embedded `<kmi>_susfs_guard.ko`, and removes it again in `restore`.
2. **`ksuinit` loads that guard.** `panxcz/ksuinit-load-susfs-guard.patch` makes
   the shim load `/susfs_guard_lkm.ko` with `expose_proc=1` right after
   `kernelsu.ko`, so the `/proc/susfs_*` control surface exists before Android's
   init starts. The patch is applied in CI, not committed, so the diff against
   upstream stays readable.
3. **BRENE's profile lives in `ksud`.** `userspace/ksud/src/susfs/brene.rs` ports
   BRENE v0.0.72's `post-fs-data.sh` and `boot-completed.sh` to native ABI calls
   and runs them from the existing SUSFS boot stages. It hides
   `/data/local/tmp`, non-standard `/sdcard/Android` folders, KSU app folders and
   recovery traces; spoofs properties, uname, cmdline/bootconfig and hosts;
   sets the KSU feature toggles; shrinks logd; and watches `/storage` for the
   `..5.u.S` leftovers. The profile is enabled by default and is independent of
   the user's `automatic` rule replay, just like having the module installed.
   No module, no shell scripts, and no second `susfs` binary are installed.
   `set_priority_uid_filter` needs command `0x60030`, which the shipped 2.4.0
   guard implements; on an older 2.3.0 guard it is reported as skipped instead
   of pretending it worked.
4. **The workflow builds every KMI.** `.github/workflows/panxcz-lkm.yml` compiles
   `kernelsu.ko` for `android12-5.10`, `android13-5.10`, `android13-5.15`,
   `android14-5.15`, `android14-6.1`, `android15-6.6`, `android16-6.12` and
   `android17-6.18`, fetches the matching guard from
   `inforcqb/susfs4ksu-lkm@v2.4.0-r6`, and stages one pair per KMI. A single
   APK therefore serves every supported device: `boot-patch` picks the pair that
   matches the KMI it detected.

5. **Kernels older than GKI 5.10 get upstream's patch set.** A 4.14, 4.19 or
   5.4 kernel has no `kernelsu.ko` to load and no guard to embed, so SUSFS has
   to be built in. `panxcz/fetch-legacy-susfs.sh` copies
   `gitlab.com/simonpunk/susfs4ksu`'s own trees for `kernel-4.14`,
   `kernel-4.19` and `kernel-5.4` — patches, `fs/`, headers, the module with
   its prebuilt `ksu_susfs` — verbatim, pinned to one commit each, and CI ships
   them as `susfs-legacy-kernel-*.zip` next to the APK. See
   `panxcz/legacy-kernels.md` for what applies and what cannot.

6. **KPM works without the KPatch-Next module.** The APK embeds KPatch-Next
   0.13.5-2's `kpatch`, `kptools` and `kpimg`. `boot-patch --kpm` runs `kptools`
   on the kernel block before repacking, which is what gives the kernel the
   KernelPatch syscall; afterwards `ksud kpm install|load|unload|remove|status`
   drives it, and `/data/adb/kp-next/kpm/*.kpm` is loaded at the service stage
   the same way the module's `service.sh` did. A kernel with only
   `CONFIG_KALLSYMS=y` is no longer refused: KPatch-Next's reduced-symbol patch
   is attempted, and `kptools`' own error is reported if it cannot patch. No module, no WebUI, and the
   existing `/data/adb/kp-next` layout keeps working. The manager's Settings →
   KernelPatch modules page installs, loads, unloads and removes KPMs, and the
   Install screen's advanced options carry a **KernelPatch (KPM)** switch that
   adds `--kpm` to `boot-patch`. The tools are pinned by sha256 in CI because
   these bytes end up inside a kernel image.

7. **A spoofed manager APK ships next to the standard one.** CI picks three
   random words per run and builds a second manager with `com.<word>.<word>.<word>`
   as its package name and a neutral two-word label (`KSU_PACKAGE_NAME` and
   `KSU_NAME` in Gradle). It uses the same signing key, so the kernel trusts it,
   and `ksud` learns that package at build time (`KSU_SPOOF_PACKAGE_NAME`) so
   Sui registers it and BRENE cleans the right app folders. Package-name checks
   no longer see `me.yuki.fina` when only this APK is installed.

The result is that a manager built from this fork patches a boot image with
root **and** SUSFS 2.4.0 in one step: no separate ReSuSFS module, no BRENE
module, no AnyKernel3 zip, no kernel rebuild.

## SUSFS versions

Upstream `simonpunk/susfs4ksu` reports **v2.4.0** on its GKI branches (the `-dev`
branches report the same), and a **v2.5.0** beta is in flight. This fork ships
the matching **v2.4.0-r6 guard** from `inforcqb/susfs4ksu-lkm` for every KMI, so
the LKM pair and the kernel feature set are on the same version. In particular
the priority UID filter (`0x60030`) that BRENE's `set_priority_uid_filter` needs
is present instead of skipped, and r6 carries the create-gate NULL-mount fix
(#241), the pre-5.12 `selinux_hide` kCFI fix (#243) and the `susfs_prio` argument
fix (#240).

`ksud` treats v2.3.0 and v2.4.0 as audited (`susfs/mod.rs`); v2.5.0 is reported
as compatible but unaudited, which is what the beta deserves. Controls are
gated on the kernel's own detection flags rather than assumed from the version
string, so a 2.3.0 guard still works — it simply reports the priority filter as
skipped.

## Checking that the APK really carries the modules

`ksud` embeds `userspace/ksud/bin/aarch64/*` through rust-embed's `compression`
feature, which stores each file as a bare DEFLATE stream inside `libksud.so`,
with no index. Neither file names nor sizes can be trusted to prove the payloads
are there, so `panxcz/deflate-find.c` inflates every stream and
`panxcz/verify-embedded-assets.py` compares the SHA-256 with the staged files:

```sh
python3 panxcz/verify-embedded-assets.py dist/*.apk userspace/ksud/bin/aarch64 \
    --require _kernelsu.ko --require _susfs_guard.ko
```

CI runs exactly that against the repacked APK, after checking that the APK's
signing certificate is the one baked into the modules as the second trusted slot
(`KEYSTORE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` secrets).

## Notes

- Only `arm64-v8a` is built: the guards are arm64 modules, and so is the target
  device family. Other ABIs still use the upstream workflows and carry no guard.
- The guard is prebuilt upstream, not compiled here; the workflow verifies its
  `vermagic` family and that it exposes `expose_proc` before embedding it.
- Modules are built in `ghcr.io/ylarod/ddk-min:<kmi>-20260828` with the release
  signature in the second trusted slot, same as upstream.
- The legacy patch sets are not patched, rewritten or backported here. If
  upstream moves a legacy branch, `fetch-legacy-susfs.sh` fails instead of
  publishing a different commit, and the new one has to be reviewed on purpose.
