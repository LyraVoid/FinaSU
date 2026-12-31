#pragma once

#ifdef KSU_LEGACY_ROOT_MOUNT
#include <linux/uaccess.h>

static inline int ksu_make_root_private(void)
{
    mm_segment_t saved = get_fs();
    int ret;

    set_fs(KERNEL_DS);
    ret = do_mount(NULL, (const char __user *)"/", NULL, MS_PRIVATE | MS_REC, NULL);
    set_fs(saved);
    return ret;
}
#else
extern int path_mount(const char *dev_name, struct path *path, const char *type_page, unsigned long flags,
                      void *data_page);

static inline int ksu_make_root_private(void)
{
    struct path root;
    int ret;

    get_fs_root(current->fs, &root);
    ret = path_mount(NULL, &root, NULL, MS_PRIVATE | MS_REC, NULL);
    path_put(&root);
    return ret;
}
#endif
