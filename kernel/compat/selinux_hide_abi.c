#include <linux/errno.h>
#include <linux/cache.h>
#include <linux/jump_label.h>
#include <linux/types.h>
#include "feature/selinux_hide.h"

bool ksu_selinux_hide_enabled __read_mostly;
bool ksu_selinux_hide_running __read_mostly;
struct page *fake_status;
DEFINE_STATIC_KEY_FALSE(fake_status_initialize_key);

void initialize_fake_status(void);
int my_setprocattr(const char *name, void *value, size_t size);

void initialize_fake_status(void)
{
}

ssize_t my_write_context(struct file *file, char *buf, size_t size)
{
    return -EOPNOTSUPP;
}

ssize_t my_write_access(struct file *file, char *buf, size_t size)
{
    return -EOPNOTSUPP;
}

int my_setprocattr(const char *name, void *value, size_t size)
{
    return -EOPNOTSUPP;
}
