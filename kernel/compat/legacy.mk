ksu-task-header := $(srctree)/include/linux/task_work.h
ksu-notify-header := $(srctree)/include/linux/fsnotify_backend.h
ksu-uaccess-header := $(srctree)/include/linux/uaccess.h
ksu-selinux-dir := $(srctree)/security/selinux
ksu-selinux-objsec := $(ksu-selinux-dir)/include/objsec.h

ifeq ($(shell grep -qw selinux_cred $(ksu-selinux-objsec) && echo y),)
ccflags-y += -DKSU_LEGACY_SELINUX_CRED
endif
ifeq ($(shell grep -qw selinux_inode $(ksu-selinux-objsec) && echo y),)
ccflags-y += -DKSU_LEGACY_SELINUX_INODE
endif
ifneq ($(shell grep -Eq 'struct flex_array[[:space:]]*\*[[:space:]]*type_attr_map_array' $(ksu-selinux-dir)/ss/policydb.h && echo y),)
ccflags-y += -DKSU_SELINUX_FLEX_TYPES
endif
ifneq ($(shell grep -Eq 'struct flex_array[[:space:]]*\*[[:space:]]*htable' $(ksu-selinux-dir)/ss/avtab.h && echo y),)
ccflags-y += -DKSU_SELINUX_FLEX_AVTAB
endif

ifeq ($(shell grep -Eq '^(int|long)[[:space:]]+path_umount\b' $(srctree)/fs/namespace.c && echo y),)
kernelsu-objs := $(filter-out feature/kernel_umount.o,$(kernelsu-objs))
ccflags-y += -DKSU_NO_PATH_UMOUNT
endif

ifeq ($(shell grep -qw selinux_state $(ksu-selinux-dir)/include/security.h && echo y),)
ksu-selinux-global-layout := $(shell \
    grep -Eq '^struct[[:space:]]+policydb[[:space:]]+policydb[[:space:]]*;' $(ksu-selinux-dir)/ss/services.c && \
    grep -Eq '^(static[[:space:]]+)?DEFINE_RWLOCK[[:space:]]*\([[:space:]]*policy_rwlock[[:space:]]*\)[[:space:]]*;' $(ksu-selinux-dir)/ss/services.c && \
    grep -Eq '^(static[[:space:]]+)?u32[[:space:]]+latest_granting[[:space:]]*;' $(ksu-selinux-dir)/ss/services.c && \
    grep -Eq '^(static[[:space:]]+)?DEFINE_MUTEX[[:space:]]*\([[:space:]]*sel_mutex[[:space:]]*\)[[:space:]]*;' $(ksu-selinux-dir)/selinuxfs.c && echo y)
ifneq ($(ksu-selinux-global-layout),y)
$(error Unsupported global SELinux policy layout)
endif
kernelsu-objs := $(filter-out feature/selinux_hide.o,$(kernelsu-objs))
ccflags-y += -DKSU_LEGACY_SELINUX -DKSU_SELINUX_GLOBAL_STATE
else ifeq ($(shell grep -qw policy_mutex $(ksu-selinux-dir)/include/security.h && echo y),)
ifneq ($(shell grep -qw policy_rwlock $(ksu-selinux-dir)/ss/services.h && echo y),)
ksu-selinux-fs-prefix = $(shell sed -n '/^struct $(1) {/,/struct mutex mutex;/p' $(2) | sed '1d; s/[[:space:]]//g')
ifeq ($(call ksu-selinux-fs-prefix,selinux_fs_info,$(ksu-selinux-dir)/selinuxfs.c),)
$(error Missing legacy selinuxfs mutex)
endif
ifneq ($(call ksu-selinux-fs-prefix,selinux_fs_info,$(ksu-selinux-dir)/selinuxfs.c),$(call ksu-selinux-fs-prefix,ksu_selinux_fs_info,$(KSU_KERNEL_DIR)/compat/selinux_policy.h))
$(error Unsupported legacy selinuxfs mutex layout)
endif
kernelsu-objs := $(filter-out feature/selinux_hide.o,$(kernelsu-objs))
ccflags-y += -DKSU_LEGACY_SELINUX
endif
endif

ifeq ($(shell grep -qw filename_trans_key $(ksu-selinux-dir)/ss/policydb.h && echo y),)
ccflags-y += -DKSU_LEGACY_FILENAME_TRANS
endif

ifeq ($(shell grep -qw copy_to_kernel_nofault $(ksu-uaccess-header) && echo y),)
ccflags-y += -DKSU_LEGACY_KERNEL_WRITE
endif

ifeq ($(shell grep -Eq 'atomic_t[[:space:]]+filter_count\b' $(srctree)/include/linux/seccomp.h $(srctree)/include/linux/seccomp_types.h 2>/dev/null && echo y),)
ccflags-y += -DKSU_SECCOMP_NO_FILTER_COUNT
endif
ifeq ($(shell grep -Eq '^void seccomp_filter_release\b' $(srctree)/kernel/seccomp.c && echo y),)
ifneq ($(shell grep -Eq '^void put_seccomp_filter\b' $(srctree)/kernel/seccomp.c && echo y),)
ccflags-y += -DKSU_LEGACY_SECCOMP_RELEASE
endif
endif

ifeq ($(shell grep -Eq '^[[:space:]]*(int|long)[[:space:]]+path_mount\b' $(srctree)/fs/namespace.c; echo $$?),1)
ifneq ($(shell grep -Eq '^long do_mount.*__user' $(srctree)/fs/namespace.c && echo y),)
ccflags-y += -DKSU_LEGACY_ROOT_MOUNT
endif
endif

ksu-fs-header := $(srctree)/include/linux/fs.h
ksu-read-offset-pattern := \bkernel_read[[:space:]]*\([[:space:]]*struct file[[:space:]]*\*[[:space:]]*[[:alnum:]_]*[[:space:]]*,[[:space:]]*loff_t([[:space:]]+[[:alnum:]_]+)?[[:space:]]*,
ksu-write-offset-pattern := \bkernel_write[[:space:]]*\([^;]*,[[:space:]]*loff_t([[:space:]]+[[:alnum:]_]+)?[[:space:]]*\);
ksu-fs-declarations = tr '\n' ' ' < $(ksu-fs-header) | grep -oE '\bkernel_(read|write)[[:space:]]*[^;]*;'
ifneq ($(shell $(ksu-fs-declarations) | grep -E '$(ksu-read-offset-pattern)' >/dev/null && echo y),)
ccflags-y += -DKSU_KERNEL_READ_OFFSET_VALUE
endif
ifneq ($(shell $(ksu-fs-declarations) | grep -E '$(ksu-write-offset-pattern)' >/dev/null && echo y),)
ccflags-y += -DKSU_KERNEL_WRITE_OFFSET_VALUE
endif

$(foreach header,SIGNAL TASK TASK_STACK USER,\
    $(if $(wildcard $(srctree)/include/linux/sched/$(shell echo $(header) | tr A-Z a-z).h),,\
        $(eval ccflags-y += -DKSU_NO_SCHED_$(header)_HEADER)))

ifeq ($(shell grep -qw kvmalloc $(srctree)/include/linux/mm.h $(srctree)/include/linux/slab.h && echo y),)
ccflags-y += -DKSU_LEGACY_KVMALLOC
endif

ksu-file-wrapper := $(shell (grep -qw security_inode_init_security_anon $(srctree)/include/linux/security.h || \
    grep -Eq 'anon_inode_(getfile_secure|create_getfile)' $(srctree)/include/linux/anon_inodes.h) && \
    grep -Eq '[(][*][[:space:]]*iopoll[[:space:]]*[)]' $(ksu-fs-header) && \
    grep -Eq '[(][*][[:space:]]*remap_file_range[[:space:]]*[)]' $(ksu-fs-header) && \
    grep -Eq '^#[[:space:]]*define[[:space:]]+REMAP_FILE_DEDUP\b' $(ksu-fs-header) && echo y)
ifneq ($(ksu-file-wrapper),y)
kernelsu-objs := $(filter-out infra/file_wrapper.o,$(kernelsu-objs))
ccflags-y += -DKSU_NO_FILE_WRAPPER
$(info -- Required file wrapper interfaces unavailable; file wrapper disabled)
endif

ifeq ($(VERSION),4)
ccflags-y += -include $(KSU_KERNEL_DIR)/compat/compiler.h
endif

ifeq ($(shell grep -qw __poll_t $(srctree)/include/uapi/linux/types.h $(srctree)/include/linux/types.h && echo y),)
ccflags-y += -DKSU_LEGACY_POLL
endif

ifeq ($(CONFIG_ARM64),y)
ifeq ($(CONFIG_ARCH_HAS_SYSCALL_WRAPPER),)
ccflags-y += -DKSU_ARM64_RAW_SYSCALL
kernelsu-objs := $(filter-out hook/init_module_filter.o,$(kernelsu-objs))
endif
ifeq ($(shell grep -qw __flush_icache_range $(srctree)/arch/arm64/include/asm/cacheflush.h && echo y),)
ccflags-y += -DKSU_ARM64_LEGACY_ICACHE
endif
endif

ifneq ($(shell grep -Eq 'struct list_head[[:space:]]+list;' $(srctree)/include/linux/lsm_hooks.h && echo y),)
kernelsu-objs := $(filter-out hook/lsm_hook.o feature/selinux_hide.o,$(kernelsu-objs))
ccflags-y += -DKSU_NO_LSM_HOOKS
endif

ifeq ($(shell grep -qw strncpy_from_user_nofault $(ksu-uaccess-header) && echo y),)
ccflags-y += -DKSU_LEGACY_USER_STRING
endif
ifeq ($(shell grep -qw copy_from_user_nofault $(ksu-uaccess-header) && echo y),)
ccflags-y += -DKSU_LEGACY_USER_READ
endif
ifeq ($(shell grep -qw copy_to_user_nofault $(ksu-uaccess-header) && echo y),)
ccflags-y += -DKSU_LEGACY_USER_WRITE
endif

ifeq ($(shell grep -qw TWA_RESUME $(ksu-task-header) && echo y),)
ccflags-y += -DKSU_TASK_WORK_BOOL
endif

ifeq ($(shell grep -qw handle_inode_event $(ksu-notify-header) && echo y),)
ccflags-y += -DKSU_FSNOTIFY_GROUP_EVENT
ifneq ($(shell sed -n '/[(][*]handle_event[)]/,/;/p' $(ksu-notify-header) | grep -qw vfsmount_mark && echo y),)
ccflags-y += -DKSU_FSNOTIFY_EVENT_MARKS
endif
ifneq ($(shell grep -Eq 'unsigned char[[:space:]]*\*[[:space:]]*file_name' $(ksu-notify-header) && echo y),)
ccflags-y += -DKSU_FSNOTIFY_RAW_NAME
endif
endif
ifeq ($(shell grep -qw fsnotify_add_inode_mark $(ksu-notify-header) && echo y),)
ccflags-y += -DKSU_FSNOTIFY_LEGACY_ADD_MARK
endif
