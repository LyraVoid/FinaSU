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

ifeq ($(shell grep -qw policy_mutex $(ksu-selinux-dir)/include/security.h && echo y),)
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
ifneq ($(shell grep -Eq 'unsigned char[[:space:]]*\*[[:space:]]*file_name' $(ksu-notify-header) && echo y),)
ccflags-y += -DKSU_FSNOTIFY_RAW_NAME
endif
endif
