#!/bin/sh
set -eu

tree=${1:?expected a clean ARM64 build directory after make -k drivers/kernelsu/}
grep -qx 'CONFIG_KSU=y' "$tree/.config"
if grep -qx 'CONFIG_KSU_DISABLE_MANAGER=y' "$tree/.config"; then
    echo 'Manager support is required' >&2
    exit 1
fi

for obj in core/init feature/netisolate feature/uts_view infra/symbol_resolver \
    hook/arm64/syscall_hook hook/syscall_event_bridge feature/mount_view_filter \
    manager/pkg_observer manager/dynamic_manager policy/allowlist supercall/supercall \
    feature/sucompat runtime/ksud_integration sulog/event supercall/dispatch; do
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
