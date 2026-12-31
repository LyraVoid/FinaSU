#!/bin/sh
set -eu

tree=${1:?expected a clean ARM64 build directory after make -k fs/namespace.o drivers/kernelsu/}
grep -qx 'CONFIG_KSU=y' "$tree/.config"
grep -qx 'CONFIG_KSU_HOOK_TRACEPOINT=y' "$tree/.config"
grep -qx 'CONFIG_TRACEPOINTS=y' "$tree/.config"
if grep -qx 'CONFIG_KSU_DISABLE_MANAGER=y' "$tree/.config"; then
    echo 'Manager support is required' >&2
    exit 1
fi

for obj in core/init feature/netisolate feature/uts_view infra/symbol_resolver \
    hook/arm64/syscall_hook hook/syscall_event_bridge feature/mount_view_filter \
    manager/pkg_observer manager/dynamic_manager policy/allowlist policy/app_profile supercall/supercall \
    feature/sucompat runtime/ksud_integration sulog/event supercall/dispatch infra/su_mount_ns \
    infra/seccomp_cache hook/arm64/patch_memory selinux/rules selinux/sepolicy feature/path_hide; do
    file="$tree/drivers/kernelsu/$obj.o"
    if ! test -s "$file"; then
        echo "Missing $file" >&2
        exit 1
    fi
    readelf -h "$file" | grep -q AArch64
done

if grep -q -- '-DKSU_NO_FILE_WRAPPER' "$tree/drivers/kernelsu/supercall/.dispatch.o.cmd"; then
    symbols=$(readelf -Ws "$tree/drivers/kernelsu/supercall/dispatch.o")
    if echo "$symbols" | grep -qw ksu_install_file_wrapper; then
        echo 'Unsupported file wrapper still referenced' >&2
        exit 1
    fi
fi

if grep -q -- '-DKSU_LEGACY_SELINUX' "$tree/drivers/kernelsu/selinux/.rules.o.cmd"; then
    rules_symbols=$(readelf -Ws "$tree/drivers/kernelsu/selinux/rules.o")
    if grep -q -- '-DKSU_SELINUX_GLOBAL_STATE' "$tree/drivers/kernelsu/selinux/.rules.o.cmd"; then
        policy_symbol=policydb
    else
        policy_symbol=selinuxfs_mount
    fi
    echo "$rules_symbols" | awk -v symbol="$policy_symbol" '$7 == "UND" && $8 == symbol {ok=1} END {exit !ok}'
    if echo "$rules_symbols" | grep -qw ksu_dup_sepolicy; then
        echo 'Modern policy copy referenced from legacy SELinux rules' >&2
        exit 1
    fi
fi

if test -e "$tree/usr/include/linux/unistd.h"; then
    readelf -h "$tree/drivers/kernelsu/preinit/runner.elf" | grep -q AArch64
    readelf -Ws "$tree/drivers/kernelsu/preinit/blob.o" | grep -qw ksu_preinit_runner_start
fi

mount_symbols=$(readelf -Ws "$tree/drivers/kernelsu/infra/su_mount_ns.o")
required=$(echo "$mount_symbols" | awk '$7 == "UND" && $8 ~ /^(path_mount|do_mount)$/ {print $8}')
case "$required" in
    path_mount|do_mount) ;;
    *) echo 'Expected exactly one root mount helper' >&2; exit 1 ;;
esac
host_symbols=$(readelf -Ws "$tree/fs/namespace.o")
if ! echo "$host_symbols" | awk -v fn="$required" '$5 == "GLOBAL" && $7 != "UND" && $8 == fn {ok=1} END {exit !ok}'; then
    echo "su_mount_ns.o requires $required but fs/namespace.o does not define it" >&2
    exit 1
fi
