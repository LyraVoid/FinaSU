#ifndef KSU_FILE_WRAPPER_H
#define KSU_FILE_WRAPPER_H

#include <linux/file.h>
#include <linux/fs.h>

#ifdef KSU_NO_FILE_WRAPPER
static inline int ksu_install_file_wrapper(int fd)
{
    return -EOPNOTSUPP;
}

static inline void ksu_file_wrapper_init(void) {}
#else
int ksu_install_file_wrapper(int fd);
void ksu_file_wrapper_init(void);
#endif

#endif // KSU_FILE_WRAPPER_H
