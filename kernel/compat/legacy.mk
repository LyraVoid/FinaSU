ksu-task-header := $(srctree)/include/linux/task_work.h
ksu-notify-header := $(srctree)/include/linux/fsnotify_backend.h

ifeq ($(shell grep -qw TWA_RESUME $(ksu-task-header) && echo y),)
ccflags-y += -DKSU_TASK_WORK_BOOL
endif

ifeq ($(shell grep -qw handle_inode_event $(ksu-notify-header) && echo y),)
ccflags-y += -DKSU_FSNOTIFY_GROUP_EVENT
ifneq ($(shell grep -Eq 'unsigned char[[:space:]]*\*[[:space:]]*file_name' $(ksu-notify-header) && echo y),)
ccflags-y += -DKSU_FSNOTIFY_RAW_NAME
endif
endif
