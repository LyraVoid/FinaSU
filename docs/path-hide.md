# Path hiding

Path hiding is off by default. In the manager, you can add up to 256 rules by
entering absolute paths to files or directories. For a non-root app, turn on
**Umount modules** in its app profile for the rules to take effect.

## Behavior

For affected apps, a hidden path appears not to exist and is omitted from its
parent directory listing. Hiding a directory also hides its contents. If a file
or directory is deleted and recreated at the same path, reapply the rule.

## SUSFS priority

When a kernel is built with `CONFIG_KSU_SUSFS_SUS_PATH=y`, the independent path
hiding backend is not compiled and SUSFS handles path hiding. On other kernels,
while SUSFS is running, independent path hiding cannot be enabled or reapplied,
and saved rules are not applied at boot. You can still edit or clear saved rules.
