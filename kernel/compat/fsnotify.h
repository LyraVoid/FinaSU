#pragma once

static int ksu_handle_package_event(u32 mask, const struct qstr *file_name);

#ifdef KSU_FSNOTIFY_GROUP_EVENT
#ifdef KSU_FSNOTIFY_EVENT_MARKS
#define KSU_FSNOTIFY_MARK_ARGS struct fsnotify_mark *inode_mark, struct fsnotify_mark *vfsmount_mark,
#else
#define KSU_FSNOTIFY_MARK_ARGS
#endif
#ifdef KSU_FSNOTIFY_RAW_NAME
static int ksu_handle_event(struct fsnotify_group *group, struct inode *inode, KSU_FSNOTIFY_MARK_ARGS u32 mask,
                            const void *data, int data_type, const unsigned char *name, u32 cookie,
                            struct fsnotify_iter_info *iter)
{
    struct qstr file_name;

    if (!name)
        return 0;
    file_name.name = name;
    file_name.len = strnlen((const char *)name, NAME_MAX + 1);
    return ksu_handle_package_event(mask, &file_name);
}
#else
static int ksu_handle_event(struct fsnotify_group *group, struct inode *inode, KSU_FSNOTIFY_MARK_ARGS u32 mask,
                            const void *data, int data_type, const struct qstr *name, u32 cookie,
                            struct fsnotify_iter_info *iter)
{
    return ksu_handle_package_event(mask, name);
}
#endif
#else
static int ksu_handle_inode_event(struct fsnotify_mark *mark, u32 mask, struct inode *inode, struct inode *dir,
                                  const struct qstr *file_name, u32 cookie)
{
    return ksu_handle_package_event(mask, file_name);
}
#endif
