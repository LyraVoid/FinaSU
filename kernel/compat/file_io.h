#pragma once

#include <linux/fs.h>

#if defined(KSU_KERNEL_READ_OFFSET_VALUE) || defined(KSU_KERNEL_WRITE_OFFSET_VALUE)
#include <linux/uaccess.h>
#endif

#ifdef KSU_KERNEL_READ_OFFSET_VALUE
static inline ssize_t ksu_kernel_read(struct file *file, void *buf, size_t size, loff_t *pos)
{
    mm_segment_t old_fs = get_fs();
    ssize_t ret;

    set_fs(get_ds());
    ret = vfs_read(file, (void __force __user *)buf, size, pos);
    set_fs(old_fs);
    return ret;
}
#else
#define ksu_kernel_read kernel_read
#endif

#ifdef KSU_KERNEL_WRITE_OFFSET_VALUE
static inline ssize_t ksu_kernel_write(struct file *file, const void *buf, size_t size, loff_t *pos)
{
    mm_segment_t old_fs = get_fs();
    ssize_t ret;

    set_fs(get_ds());
    ret = vfs_write(file, (const void __force __user *)buf, size, pos);
    set_fs(old_fs);
    return ret;
}
#else
#define ksu_kernel_write kernel_write
#endif
