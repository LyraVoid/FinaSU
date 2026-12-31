ksu-task-header := $(srctree)/include/linux/task_work.h
ksu-notify-header := $(srctree)/include/linux/fsnotify_backend.h
ksu-uaccess-header := $(srctree)/include/linux/uaccess.h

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
