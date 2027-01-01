# Sui upstream provenance

This directory is FinaSU's built-in copy of Sui, the Shizuku API implementation
that runs as a Zygisk module. Upstream source, copyright headers and license
texts are retained.

The backend is Sui upstream; the frontend and the wiring are independently
maintained by FinaSU.

## Pinned sources

- Sui: https://github.com/XiaoTong6666/Sui
  commit `e79cb0c20832d881f16c24337cf77f8fc953758a` (v13.5.4.3).
- Shizuku-API (Sui's `api` submodule): https://github.com/XiaoTong6666/Shizuku-API
  commit `5c6977e0f8019c0491dcbfaf1ada69b4378582fa` (api 13.1.6).

## Acknowledgements

Thanks to the Sui Contributors and RikkaW for Sui and Shizuku-API. Original
authors are the Sui Contributors and RikkaW (Shizuku-API). Individual source
headers carry the upstream notices; no copyright notice has been replaced with
FinaSU attribution.

## Retained license terms

Sui is GPL-3.0; Shizuku-API is MIT. Both `LICENSE` files are preserved verbatim.
FinaSU is GPL-3.0, so the combined work is redistributable.

## Local integration changes

- Manager identity is read only by the root server. Root-authenticated UID
  snapshots carry its package, UID and certificate to system_server; package UID
  and certificate are checked again before management access is granted.
- The native bridge prefilter defers the registered UID to Java verification.
  Other hidden callers retain the existing filtering rules. Shell servers never
  publish identity or permission snapshots.
- The root server refreshes the identity snapshot and removes obsolete manager
  root grants after a UID change. Failed bridge updates keep the one-second retry.
- `SuiDiagnostics` reads the permission database without recovery or writes and
  queries a root-only bridge action for actual routing membership and binder state.
- `SUI_FOREGROUND=1` keeps the starter attached to its supervisor for child reaping.
  The upstream `--foreground` supervisor argument is also accepted; standalone
  startup retains the original daemon behavior.
- Permission confirmations are shown by the FinaSU manager's transparent prompt
  activity, started by the root server with the request in its Intent. Answers
  return over the existing management channel, and the in-process host remains
  as the fallback when the activity cannot be started.
- The repository build driver accepts `SUI_BUILD_TYPE=debug` to retain Java and
  native diagnostics; release remains the default with log stripping unchanged.
- FinaSU supervises the root and shell servers itself and does not run its
  supervisor applet, log collector or ADB root helpers. Because no installer
  writes `/data/adb/sui/packages`, both servers treat absent SystemUI/Settings
  metadata as disabled injected UI after a bounded wait, and the shell server
  copies that file only when present.
- The local package-list fallback was dropped after the upstream HiddenApi
  upgrade made `PackageManagerApis.getInstalledPackages` handle Android 17.
