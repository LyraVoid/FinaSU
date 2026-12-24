#include "feature/path_hide.h"

#include <linux/audit.h>
#include <linux/compat.h>
#include <linux/dcache.h>
#include <linux/dirent.h>
#include <linux/err.h>
#include <linux/errno.h>
#include <linux/fcntl.h>
#include <linux/fdtable.h>
#include <linux/file.h>
#include <linux/fs.h>
#include <linux/hashtable.h>
#include <linux/init.h>
#include <linux/jump_label.h>
#include <linux/kernel.h>
#include <linux/limits.h>
#include <linux/mm.h>
#include <linux/module.h>
#include <linux/mount.h>
#include <linux/mutex.h>
#include <linux/namei.h>
#include <linux/path.h>
#include <linux/pid.h>
#include <linux/rcupdate.h>
#include <linux/refcount.h>
#include <linux/sched.h>
#include <linux/signal.h>
#include <linux/slab.h>
#include <linux/string.h>
#include <linux/stringhash.h>
#include <linux/syscalls.h>
#include <linux/uaccess.h>
#include <linux/version.h>
#include <asm/unistd.h>

#ifdef CONFIG_KSU_SUSFS_SUS_PATH
extern bool susfs_is_fuse_dirent_sus_path(struct super_block *sb, u64 ino);
#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 6, 0)
extern bool susfs_is_inode_sus_path(struct mnt_idmap *idmap, struct inode *inode);
#else
extern bool susfs_is_inode_sus_path(struct inode *inode);
#endif
#endif

#include "hook/lsm_hook.h"
#include "hook/patch_memory.h"
#include "hook/syscall_hook.h"
#include "infra/symbol_resolver.h"
#include "manager/manager_identity.h"
#include "policy/allowlist.h"
#include "klog.h" // IWYU pragma: keep
#include "ksu.h"
#include "util.h"

#if defined(__aarch64__)

#ifndef fd_file
#define fd_file(fd) ((fd).file)
#endif

#define PH_SYSCALL_LIMIT 1024

#define PH_COMPAT_TABLE_NAME "compat_sys_call_table"
#define PH_NI_NATIVE "__arm64_sys_ni_syscall"
#define PH_NI_COMPAT "__arm64_sys_ni_syscall"
#define PH_NR_OPENAT __NR_openat
#define PH_NR_OPENAT2 __NR_openat2
#define PH_NR_GETDENTS64 __NR_getdents64
#define PH_COMPAT_NR_OPEN 5
#define PH_COMPAT_NR_OPENAT 322
#define PH_COMPAT_NR_OPENAT2 437
#define PH_COMPAT_NR_GETDENTS 141
#define PH_COMPAT_NR_GETDENTS64 217

struct ph_open_flags {
    int open_flag;
    umode_t mode;
    int acc_mode;
    int intent;
    int lookup_flags;
};

struct ph_rule {
    char *path;
    struct path target;
    struct inode *inode;
    struct hlist_node node;
};

struct ph_rule_set {
    refcount_t refs;
    u32 count;
    DECLARE_HASHTABLE(inodes, 7);
    struct ph_rule rules[KSU_PATH_HIDE_MAX_RULES];
};

static struct ph_rule_set __rcu *ph_active;

typedef struct open_how (*ph_build_open_how_fn)(int flags, umode_t mode);
typedef int (*ph_build_open_flags_fn)(const struct open_how *how, struct ph_open_flags *op);
typedef struct file *(*ph_do_filp_open_fn)(int dfd, struct filename *name, const struct ph_open_flags *op);
typedef struct filename *(*ph_getname_fn)(const char __user *name);
typedef int (*ph_get_unused_fd_flags_fn)(unsigned int flags);
typedef void (*ph_put_unused_fd_fn)(unsigned int fd);
typedef void (*ph_fd_install_fn)(unsigned int fd, struct file *file);

enum ph_sys_hook_id {
    PH_SYS_OPENAT,
    PH_SYS_OPENAT2,
    PH_SYS_GETDENTS64,
#ifdef PH_COMPAT_TABLE_NAME
    PH_SYS_COMPAT_OPEN,
    PH_SYS_COMPAT_OPENAT,
    PH_SYS_COMPAT_OPENAT2,
    PH_SYS_COMPAT_GETDENTS,
    PH_SYS_COMPAT_GETDENTS64,
#endif
    PH_SYS_HOOK_COUNT,
};

struct ph_sys_hook {
    syscall_fn_t *table;
    int nr;
    syscall_fn_t original;
    syscall_fn_t replacement;
    bool required;
    bool valid;
    bool installed;
};

enum ph_open_variant {
    PH_OPEN_VARIANT_OPEN,
    PH_OPEN_VARIANT_OPENAT,
    PH_OPEN_VARIANT_OPENAT2,
};

enum ph_dirent_format {
    PH_DIRENT64,
    PH_DIRENT_COMPAT,
};

typedef int (*ph_inode_permission_fn)(struct inode *, int);
typedef int (*ph_inode_getattr_fn)(const struct path *);
typedef int (*ph_file_open_fn)(struct file *);
typedef int (*ph_inode_follow_link_fn)(struct dentry *, struct inode *, bool);
typedef int (*ph_inode_readlink_fn)(struct dentry *);

static DEFINE_STATIC_KEY_FALSE(ph_key);
static DEFINE_MUTEX(ph_lock);
static struct ph_rule_set *ph_stage;
static struct pid *ph_stage_owner;
static bool ph_enabled;
static bool ph_supported;
static bool ph_compat_available;
static bool ph_lsm_installed[5];
static struct ph_sys_hook ph_sys_hooks[PH_SYS_HOOK_COUNT];
static ph_build_open_how_fn ph_open_build_how;
static ph_build_open_flags_fn ph_open_build_flags;
static ph_do_filp_open_fn ph_open_do_filp;
static ph_getname_fn ph_open_getname;
static ph_get_unused_fd_flags_fn ph_open_get_unused_fd;
static ph_put_unused_fd_fn ph_open_put_unused_fd;
static ph_fd_install_fn ph_open_fd_install;

static bool ph_should_hide_current(void)
{
    uid_t uid = current_uid().val;
    bool isolated = is_isolated_process(uid);

    if (uid == 0 || is_uid_manager(uid) || (is_compat_task() && !ph_compat_available))
        return false;
    return (is_appuid(uid) || isolated) && (isolated || ksu_uid_should_umount(uid));
}

static bool ph_set_has_inode(const struct ph_rule_set *set, const struct inode *inode)
{
    const struct ph_rule *rule;

    if (!set || !inode)
        return false;
    hash_for_each_possible (set->inodes, rule, node, (unsigned long)inode) {
        if (rule->inode == inode)
            return true;
    }
    return false;
}

static bool ph_inode_marked(struct inode *inode)
{
    bool marked;

    if (!static_branch_unlikely(&ph_key) || !rcu_access_pointer(ph_active) || !ph_should_hide_current())
        return false;
    rcu_read_lock();
    marked = ph_set_has_inode(rcu_dereference(ph_active), inode);
    rcu_read_unlock();
    return marked;
}

static int __nocfi ph_inode_permission(struct inode *inode, int mask);
static int __nocfi ph_inode_getattr(const struct path *path);
static int __nocfi ph_file_open(struct file *file);
static int __nocfi ph_inode_follow_link(struct dentry *dentry, struct inode *inode, bool rcu);
static int __nocfi ph_inode_readlink(struct dentry *dentry);

static struct ksu_lsm_hook ph_inode_permission_hook =
    KSU_LSM_HOOK_INIT(inode_permission, "selinux_inode_permission", ph_inode_permission, 0, .keep_original = true);
static struct ksu_lsm_hook ph_inode_getattr_hook =
    KSU_LSM_HOOK_INIT(inode_getattr, "selinux_inode_getattr", ph_inode_getattr, 0, .keep_original = true);
static struct ksu_lsm_hook ph_file_open_hook =
    KSU_LSM_HOOK_INIT(file_open, "selinux_file_open", ph_file_open, 0, .keep_original = true);
static struct ksu_lsm_hook ph_inode_follow_link_hook =
    KSU_LSM_HOOK_INIT(inode_follow_link, "selinux_inode_follow_link", ph_inode_follow_link, 0, .keep_original = true);
static struct ksu_lsm_hook ph_inode_readlink_hook =
    KSU_LSM_HOOK_INIT(inode_readlink, "selinux_inode_readlink", ph_inode_readlink, 0, .keep_original = true);

static struct ksu_lsm_hook *const ph_lsm_hooks[] = {
    &ph_inode_permission_hook,
    &ph_inode_getattr_hook,
    &ph_file_open_hook,
    &ph_inode_follow_link_hook,
    &ph_inode_readlink_hook,
};

static int __nocfi ph_inode_permission(struct inode *inode, int mask)
{
    ph_inode_permission_fn original = READ_ONCE(ph_inode_permission_hook.original);

    if (ph_inode_marked(inode))
        return -ENOENT;
    return original ? original(inode, mask) : -EIO;
}

static int __nocfi ph_inode_getattr(const struct path *path)
{
    ph_inode_getattr_fn original = READ_ONCE(ph_inode_getattr_hook.original);

    if (path && ph_inode_marked(d_inode(path->dentry)))
        return -ENOENT;
    return original ? original(path) : -EIO;
}

static int __nocfi ph_file_open(struct file *file)
{
    ph_file_open_fn original = READ_ONCE(ph_file_open_hook.original);

    if (ph_inode_marked(file_inode(file)))
        return -ENOENT;
    return original ? original(file) : -EIO;
}

static int __nocfi ph_inode_follow_link(struct dentry *dentry, struct inode *inode, bool rcu)
{
    ph_inode_follow_link_fn original = READ_ONCE(ph_inode_follow_link_hook.original);

    if (ph_inode_marked(inode))
        return -ENOENT;
    return original ? original(dentry, inode, rcu) : -EIO;
}

static int __nocfi ph_inode_readlink(struct dentry *dentry)
{
    ph_inode_readlink_fn original = READ_ONCE(ph_inode_readlink_hook.original);

    if (dentry && ph_inode_marked(d_inode(dentry)))
        return -ENOENT;
    return original ? original(dentry) : -EIO;
}

static int ph_uninstall_lsm_locked(void)
{
    int error = 0;
    unsigned int i;

    for (i = ARRAY_SIZE(ph_lsm_hooks); i > 0; i--) {
        int ret;

        if (!ph_lsm_installed[i - 1])
            continue;
        ret = ksu_lsm_unhook(ph_lsm_hooks[i - 1]);
        if (ret) {
            error = error ?: ret;
            continue;
        }
        ph_lsm_installed[i - 1] = false;
    }
    return error;
}

static int ph_install_lsm_locked(void)
{
    unsigned int i;

    for (i = 0; i < ARRAY_SIZE(ph_lsm_hooks); i++) {
        int ret;

        if (ph_lsm_installed[i])
            continue;
        ret = ksu_lsm_hook(ph_lsm_hooks[i]);
        if (ret == -EALREADY) {
            if (ph_lsm_hooks[i]->entry) {
                ph_lsm_installed[i] = true;
                continue;
            }
            ret = -EBUSY;
        }
        if (ret) {
            int cleanup;

            if (ph_lsm_hooks[i]->entry)
                ph_lsm_installed[i] = true;
            pr_err("path_hide: failed to install LSM hook %u: %d\n", i, ret);
            cleanup = ph_uninstall_lsm_locked();
            return ret ?: cleanup;
        }
        ph_lsm_installed[i] = true;
    }
    return 0;
}

static int ph_validate_path(const char *path, size_t len)
{
    size_t start = 1;
    size_t i;

    if (len < 2 || len >= KSU_PATH_HIDE_PATH_MAX || path[0] != '/' || path[len - 1] == '/')
        return -EINVAL;
    for (i = 1; i <= len; i++) {
        if (i != len && path[i] != '/')
            continue;
        {
            size_t clen = i - start;

            if (!clen)
                return -EINVAL;
            if ((clen == 1 && path[start] == '.') ||
                (clen == 2 && path[start] == '.' && path[start + 1] == '.'))
                return -EINVAL;
        }
        start = i + 1;
    }
    return 0;
}

static void ph_put_rule_set(struct ph_rule_set *set)
{
    unsigned int i;

    if (!set)
        return;
    if (!refcount_dec_and_test(&set->refs))
        return;
    for (i = 0; i < set->count; i++) {
        if (set->rules[i].target.dentry)
            path_put(&set->rules[i].target);
        kfree(set->rules[i].path);
    }
    kvfree(set);
}

static struct ph_rule_set *ph_get_active(void)
{
    for (;;) {
        struct ph_rule_set *set;

        rcu_read_lock();
        set = rcu_dereference(ph_active);
        if (!set) {
            rcu_read_unlock();
            return NULL;
        }
        if (refcount_inc_not_zero(&set->refs)) {
            rcu_read_unlock();
            return set;
        }
        rcu_read_unlock();
    }
}

static int ph_add_rule_to_set(struct ph_rule_set *set, const char *path)
{
    struct path target;
    struct inode *inode;
    struct ph_rule *rule;
    char *copy;
    size_t len;
    u32 i;
    int ret;

    if (!set)
        return -EINVAL;
    len = strnlen(path, KSU_PATH_HIDE_PATH_MAX);
    if (len == KSU_PATH_HIDE_PATH_MAX)
        return -ENAMETOOLONG;
    ret = ph_validate_path(path, len);
    if (ret)
        return ret;
    for (i = 0; i < set->count; i++) {
        if (!strcmp(set->rules[i].path, path))
            return 0;
    }
    if (set->count >= KSU_PATH_HIDE_MAX_RULES)
        return -ENOSPC;
    if (strlen(strrchr(path, '/') + 1) > NAME_MAX)
        return -ENAMETOOLONG;
    ret = kern_path(path, 0, &target);
    if (ret)
        return ret;
    inode = d_inode(target.dentry);
    if (!inode || !inode->i_mapping) {
        path_put(&target);
        return -ENOENT;
    }
    copy = kstrdup(path, GFP_KERNEL);
    if (!copy) {
        path_put(&target);
        return -ENOMEM;
    }
    rule = &set->rules[set->count++];
    rule->path = copy;
    rule->target = target;
    rule->inode = inode;
    hash_add(set->inodes, &rule->node, (unsigned long)inode);
    return 0;
}

static struct ph_rule_set *ph_alloc_rule_set(void)
{
    struct ph_rule_set *set = kvzalloc(sizeof(*set), GFP_KERNEL);

    if (set)
        refcount_set(&set->refs, 1);
    return set;
}

static int ph_copy_rule(struct ph_rule_set *dst, const struct ph_rule *src)
{
    struct ph_rule *rule;
    char *copy;

    copy = kstrdup(src->path, GFP_KERNEL);
    if (!copy)
        return -ENOMEM;
    rule = &dst->rules[dst->count++];
    rule->path = copy;
    rule->target = src->target;
    rule->inode = src->inode;
    path_get(&rule->target);
    hash_add(dst->inodes, &rule->node, (unsigned long)rule->inode);
    return 0;
}

static struct ph_rule_set *ph_clone_active_locked(void)
{
    struct ph_rule_set *src = ph_active;
    struct ph_rule_set *dst;
    unsigned int i;

    dst = ph_alloc_rule_set();
    if (!dst)
        return ERR_PTR(-ENOMEM);
    if (!src)
        return dst;
    for (i = 0; i < src->count; i++) {
        int ret = ph_copy_rule(dst, &src->rules[i]);

        if (ret) {
            ph_put_rule_set(dst);
            return ERR_PTR(ret);
        }
    }
    return dst;
}

static void ph_commit_set_locked(struct ph_rule_set *set)
{
    struct ph_rule_set *old = rcu_replace_pointer(ph_active, set, lockdep_is_held(&ph_lock));

    if (old) {
        synchronize_rcu();
        ph_put_rule_set(old);
    }
}

static void ph_abort_stage_locked(void)
{
    struct ph_rule_set *stage = ph_stage;

    ph_stage = NULL;
    put_pid(ph_stage_owner);
    ph_stage_owner = NULL;
    ph_put_rule_set(stage);
}

static int ph_begin_stage_locked(void)
{
    struct ph_rule_set *set;

    if (ph_stage)
        return -EBUSY;
    set = ph_alloc_rule_set();
    if (!set)
        return -ENOMEM;
    ph_stage = set;
    ph_stage_owner = get_task_pid(current, PIDTYPE_TGID);
    return 0;
}

static int ph_commit_stage_locked(void)
{
    struct ph_rule_set *set = ph_stage;

    if (!set || !ph_enabled)
        return -EINVAL;
    ph_stage = NULL;
    put_pid(ph_stage_owner);
    ph_stage_owner = NULL;
    ph_commit_set_locked(set);
    return 0;
}

static int ph_add_rule_locked(const char *path)
{
    struct ph_rule_set *set;
    int ret;

    if (ph_stage)
        return ph_add_rule_to_set(ph_stage, path);
    if (!ph_enabled)
        return -EAGAIN;
    set = ph_clone_active_locked();
    if (IS_ERR(set))
        return PTR_ERR(set);
    ret = ph_add_rule_to_set(set, path);
    if (ret) {
        ph_put_rule_set(set);
        return ret;
    }
    ph_commit_set_locked(set);
    return 0;
}

static int ph_remove_rule_locked(const char *path)
{
    struct ph_rule_set *src = ph_active;
    struct ph_rule_set *dst;
    bool found = false;
    unsigned int i;
    int ret;

    if (!src)
        return 0;
    for (i = 0; i < src->count; i++) {
        if (!strcmp(src->rules[i].path, path)) {
            found = true;
            break;
        }
    }
    if (!found)
        return 0;
    dst = ph_alloc_rule_set();
    if (!dst)
        return -ENOMEM;
    for (i = 0; i < src->count; i++) {
        if (!strcmp(src->rules[i].path, path))
            continue;
        ret = ph_copy_rule(dst, &src->rules[i]);
        if (ret) {
            ph_put_rule_set(dst);
            return ret;
        }
    }
    ph_commit_set_locked(dst);
    return 0;
}

static int ph_clear_rules_locked(void)
{
    ph_commit_set_locked(NULL);
    return 0;
}

static bool ph_rule_matches_set(struct ph_rule_set *set, struct file *dir, const char *name, int name_len,
                                u64 ino)
{
    struct inode *parent;
    struct dentry *dentry;
    struct qstr q;
    unsigned int i;

    if ((name_len == 1 && name[0] == '.') || (name_len == 2 && name[0] == '.' && name[1] == '.'))
        return false;
    if (!set || !set->count || !dir)
        return false;
    parent = file_inode(dir);
    if (!parent || !parent->i_sb)
        return false;

    q = (struct qstr)QSTR_INIT((const unsigned char *)name, name_len);
    q.hash = full_name_hash(dir->f_path.dentry, name, name_len);
    if (dir->f_path.dentry->d_flags & DCACHE_OP_HASH) {
        if (dir->f_path.dentry->d_op->d_hash(dir->f_path.dentry, &q))
            return false;
    }
    dentry = d_lookup(dir->f_path.dentry, &q);
    if (dentry) {
        struct path visible = { .mnt = mntget(dir->f_path.mnt), .dentry = dentry };
        bool hidden;

        while (d_mountpoint(visible.dentry) && follow_down_one(&visible)) {
        }
        hidden = ph_set_has_inode(set, d_inode(visible.dentry));
        path_put(&visible);
        return hidden;
    }
    for (i = 0; i < set->count; i++) {
        struct inode *rule_inode = set->rules[i].inode;

        if (rule_inode && rule_inode->i_sb == parent->i_sb && rule_inode->i_ino == ino)
            return true;
    }
    return false;
}

static unsigned long ph_arg(const struct pt_regs *regs, unsigned int index)
{
    if (index >= 6)
        return 0;
    return regs->regs[index];
}

static u32 ph_arg32(const struct pt_regs *regs, unsigned int index)
{
    return (u32)ph_arg(regs, index);
}

static int ph_arg_int(const struct pt_regs *regs, unsigned int index)
{
    return (int)(s32)ph_arg32(regs, index);
}

static void __user *ph_user_ptr(const struct pt_regs *regs, unsigned int index, bool compat)
{
    unsigned long value = ph_arg(regs, index);

    if (compat)
        return (void __user *)(unsigned long)(u32)value;
    return (void __user *)value;
}

static bool ph_resolve_open_helpers(void)
{
    unsigned long addr;

    addr = find_kernel_symbol_exact("build_open_how");
    if (!addr)
        return false;
    memcpy(&ph_open_build_how, &addr, sizeof(addr));

    addr = find_kernel_symbol_exact("build_open_flags");
    if (!addr)
        return false;
    memcpy(&ph_open_build_flags, &addr, sizeof(addr));

    addr = find_kernel_symbol_exact("do_filp_open");
    if (!addr)
        return false;
    memcpy(&ph_open_do_filp, &addr, sizeof(addr));

    addr = find_kernel_symbol_exact("getname");
    if (!addr)
        return false;
    memcpy(&ph_open_getname, &addr, sizeof(addr));

    addr = find_kernel_symbol_exact("get_unused_fd_flags");
    if (!addr)
        return false;
    memcpy(&ph_open_get_unused_fd, &addr, sizeof(addr));

    addr = find_kernel_symbol_exact("put_unused_fd");
    if (!addr)
        return false;
    memcpy(&ph_open_put_unused_fd, &addr, sizeof(addr));

    addr = find_kernel_symbol_exact("fd_install");
    if (!addr)
        return false;
    memcpy(&ph_open_fd_install, &addr, sizeof(addr));
    return true;
}

static bool ph_path_is_marked(int dfd, const char __user *filename, const struct open_how *how)
{
    struct path path;
    unsigned int lookup = 0;
    int ret;

    if (!(how->flags & O_NOFOLLOW) &&
        (how->flags & (O_CREAT | O_EXCL)) != (O_CREAT | O_EXCL))
        lookup |= LOOKUP_FOLLOW;
    if (how->flags & O_DIRECTORY)
        lookup |= LOOKUP_DIRECTORY;
    if (how->resolve & RESOLVE_NO_XDEV)
        lookup |= LOOKUP_NO_XDEV;
    if (how->resolve & RESOLVE_NO_MAGICLINKS)
        lookup |= LOOKUP_NO_MAGICLINKS;
    if (how->resolve & RESOLVE_NO_SYMLINKS)
        lookup |= LOOKUP_NO_SYMLINKS;
    if (how->resolve & RESOLVE_BENEATH)
        lookup |= LOOKUP_BENEATH;
    if (how->resolve & RESOLVE_IN_ROOT)
        lookup |= LOOKUP_IN_ROOT;
    if (how->resolve & RESOLVE_CACHED)
        lookup |= LOOKUP_CACHED;
    ret = user_path_at(dfd, filename, lookup, &path);
    if (ret)
        return false;
    if (ph_inode_marked(d_inode(path.dentry))) {
        path_put(&path);
        return true;
    }
    path_put(&path);
    return false;
}

static long __nocfi ph_open_common(const struct pt_regs *regs, syscall_fn_t original, bool compat,
                                   enum ph_open_variant variant)
{
    struct open_how how = { 0 };
    struct ph_open_flags op;
    struct filename *name;
    struct file *file;
    const char __user *filename;
    int dfd;
    int flags;
    umode_t mode;
    int fd;
    int ret;

    if (!static_branch_unlikely(&ph_key) || !rcu_access_pointer(ph_active) || !ph_should_hide_current() ||
        !ph_open_build_flags || !ph_open_do_filp || !ph_open_getname ||
        !ph_open_get_unused_fd || !ph_open_put_unused_fd || !ph_open_fd_install)
        return original(regs);

    if (variant == PH_OPEN_VARIANT_OPEN) {
        dfd = AT_FDCWD;
        filename = ph_user_ptr(regs, 0, compat);
        flags = ph_arg32(regs, 1);
        mode = ph_arg32(regs, 2);
        if (!compat && force_o_largefile())
            flags |= O_LARGEFILE;
        how = ph_open_build_how(flags, mode);
    } else if (variant == PH_OPEN_VARIANT_OPENAT) {
        dfd = ph_arg_int(regs, 0);
        filename = ph_user_ptr(regs, 1, compat);
        flags = ph_arg32(regs, 2);
        mode = ph_arg32(regs, 3);
        if (!compat && force_o_largefile())
            flags |= O_LARGEFILE;
        how = ph_open_build_how(flags, mode);
    } else {
        struct open_how __user *how_ptr;
        size_t usize;

        dfd = ph_arg_int(regs, 0);
        filename = ph_user_ptr(regs, 1, compat);
        how_ptr = ph_user_ptr(regs, 2, compat);
        usize = compat ? (u32)ph_arg(regs, 3) : ph_arg(regs, 3);
        if (usize < OPEN_HOW_SIZE_VER0)
            return -EINVAL;
        if (usize > PAGE_SIZE)
            return -E2BIG;
        ret = copy_struct_from_user(&how, sizeof(how), how_ptr, usize);
        if (ret)
            return ret;
#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 1, 0)
        audit_openat2_how(&how);
#endif
        if (!(how.flags & O_PATH) && force_o_largefile())
            how.flags |= O_LARGEFILE;
    }

    ret = ph_open_build_flags(&how, &op);
    if (ret)
        return ret;
    if (ph_path_is_marked(dfd, filename, &how))
        return -ENOENT;

    name = ph_open_getname(filename);
    if (IS_ERR(name))
        return PTR_ERR(name);
    fd = ph_open_get_unused_fd((unsigned int)how.flags);
    if (fd < 0) {
        ret = fd;
        goto put_name;
    }
    file = ph_open_do_filp(dfd, name, &op);
    if (IS_ERR(file)) {
        ph_open_put_unused_fd((unsigned int)fd);
        ret = PTR_ERR(file);
        goto put_name;
    }
    if (ph_inode_marked(file_inode(file))) {
        fput(file);
        ph_open_put_unused_fd((unsigned int)fd);
        ret = -ENOENT;
        goto put_name;
    }
    ph_open_fd_install((unsigned int)fd, file);
    ret = fd;
put_name:
    putname(name);
    return ret;
}

struct ph_dirent_ctx {
    struct dir_context ctx;
    void __user *buf;
    unsigned int capacity;
    unsigned int used;
    unsigned int prev_reclen;
    int error;
    enum ph_dirent_format format;
    struct ph_rule_set *set;
    struct file *dir;
};

static int ph_copy_to_user(void __user *dst, const void *src, size_t len)
{
    return copy_to_user(dst, src, len) ? -EFAULT : 0;
}

static int ph_put_dirent_off(struct ph_dirent_ctx *dctx, unsigned int record_off, loff_t off)
{
    if (dctx->format == PH_DIRENT_COMPAT) {
        u32 value = (u32)off;

        return ph_copy_to_user((char __user *)dctx->buf + record_off + 4, &value, sizeof(value));
    }
    {
        s64 value = (s64)off;

        return ph_copy_to_user((char __user *)dctx->buf + record_off + 8, &value, sizeof(value));
    }
}

static bool ph_dirent_valid(const char *name, int name_len)
{
    return name_len > 0 && name_len <= NAME_MAX &&
           !memchr(name, '\0', name_len) && !memchr(name, '/', name_len);
}

static bool ph_emit_dirent(struct ph_dirent_ctx *dctx, const char *name, int name_len, loff_t offset,
                           u64 ino, unsigned int d_type)
{
    unsigned int hdr_len;
    unsigned int reclen;
    unsigned int off;
    int ret;

    if (!ph_dirent_valid(name, name_len)) {
        dctx->error = -EINVAL;
        return false;
    }
    if (dctx->format == PH_DIRENT_COMPAT && ino != (u32)ino) {
        dctx->error = -EOVERFLOW;
        return false;
    }
    if (dctx->format == PH_DIRENT64) {
        hdr_len = offsetof(struct linux_dirent64, d_name);
        reclen = ALIGN(hdr_len + name_len + 1, sizeof(u64));
    } else {
        hdr_len = 10;
        reclen = ALIGN(hdr_len + name_len + 2, 4);
    }
    if (reclen > dctx->capacity - dctx->used) {
        dctx->error = -EINVAL;
        return false;
    }
    if (dctx->prev_reclen) {
        ret = ph_put_dirent_off(dctx, dctx->used - dctx->prev_reclen, offset);
        if (ret) {
            dctx->error = ret;
            return false;
        }
    }
    off = dctx->used;
    if (dctx->format == PH_DIRENT64) {
        struct {
            u64 ino;
            s64 off;
            u16 reclen;
            u8 type;
        } __packed hdr = {
            .ino = ino,
            .off = offset,
            .reclen = (u16)reclen,
            .type = (u8)d_type,
        };
        char zero = '\0';

        ret = ph_copy_to_user((char __user *)dctx->buf + off, &hdr, sizeof(hdr));
        if (!ret)
            ret = ph_copy_to_user((char __user *)dctx->buf + off + hdr_len, name, name_len);
        if (!ret)
            ret = ph_copy_to_user((char __user *)dctx->buf + off + hdr_len + name_len, &zero, 1);
    } else {
        struct {
            u32 ino;
            u32 off;
            u16 reclen;
        } __packed hdr = {
            .ino = (u32)ino,
            .off = (u32)offset,
            .reclen = (u16)reclen,
        };
        char zero = '\0';

        ret = ph_copy_to_user((char __user *)dctx->buf + off, &hdr, sizeof(hdr));
        if (!ret)
            ret = ph_copy_to_user((char __user *)dctx->buf + off + hdr_len, name, name_len);
        if (!ret)
            ret = ph_copy_to_user((char __user *)dctx->buf + off + hdr_len + name_len, &zero, 1);
        if (!ret)
            ret = ph_copy_to_user((char __user *)dctx->buf + off + reclen - 1, &d_type, 1);
    }
    if (ret) {
        dctx->error = ret;
        return false;
    }
    dctx->prev_reclen = reclen;
    dctx->used += reclen;
    return true;
}

static bool ph_preserved_dirent_filter(struct file *dir, u64 ino)
{
#ifdef CONFIG_KSU_SUSFS_SUS_PATH
    struct super_block *sb = file_inode(dir)->i_sb;
    struct inode *inode = ilookup(sb, ino);
    bool hidden;

    if (!inode)
        return susfs_is_fuse_dirent_sus_path(sb, ino);
#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 6, 0)
    hidden = susfs_is_inode_sus_path(file_mnt_idmap(dir), inode);
#else
    hidden = susfs_is_inode_sus_path(inode);
#endif
    iput(inode);
    return hidden;
#else
    (void)dir;
    (void)ino;
    return false;
#endif
}

static bool ph_filldir_continue(struct ph_dirent_ctx *dctx, const char *name, int name_len, loff_t offset,
                                u64 ino, unsigned int d_type)
{
    if (!ph_dirent_valid(name, name_len)) {
        dctx->error = -EINVAL;
        return false;
    }
    if (dctx->prev_reclen && signal_pending(current))
        return false;
    if (ph_preserved_dirent_filter(dctx->dir, ino))
        return true;
    if (ph_rule_matches_set(dctx->set, dctx->dir, name, name_len, ino))
        return true;
    return ph_emit_dirent(dctx, name, name_len, offset, ino, d_type);
}

#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 1, 0)
static bool ph_filldir(struct dir_context *ctx, const char *name, int name_len, loff_t offset, u64 ino,
                       unsigned int d_type)
{
    return ph_filldir_continue(container_of(ctx, struct ph_dirent_ctx, ctx), name, name_len, offset, ino, d_type);
}
#else
static int ph_filldir(struct dir_context *ctx, const char *name, int name_len, loff_t offset, u64 ino,
                      unsigned int d_type)
{
    struct ph_dirent_ctx *dctx = container_of(ctx, struct ph_dirent_ctx, ctx);

    if (ph_filldir_continue(dctx, name, name_len, offset, ino, d_type))
        return 0;
    return dctx->error ?: -EINTR;
}
#endif

static long __nocfi ph_getdents_common(const struct pt_regs *regs, syscall_fn_t original, bool compat,
                                       enum ph_dirent_format format)
{
    struct ph_rule_set *set;
    struct ph_dirent_ctx dctx = {
        .ctx = {
            .actor = ph_filldir,
        },
        .format = format,
    };
    struct fd f;
    unsigned int fd = ph_arg32(regs, 0);
    unsigned int count = ph_arg32(regs, 2);
    int ret;

    if (!static_branch_unlikely(&ph_key) || !ph_should_hide_current())
        return original(regs);
    set = ph_get_active();
    if (!set || !set->count) {
        ph_put_rule_set(set);
        return original(regs);
    }
    f = fdget_pos((int)fd);
    if (!fd_file(f)) {
        ph_put_rule_set(set);
        return -EBADF;
    }
    if (ph_set_has_inode(set, file_inode(fd_file(f)))) {
        fdput_pos(f);
        ph_put_rule_set(set);
        return -ENOENT;
    }
    dctx.buf = ph_user_ptr(regs, 1, compat);
    dctx.capacity = count;
    dctx.set = set;
    dctx.dir = fd_file(f);
    ret = iterate_dir(dctx.dir, &dctx.ctx);
    if (ret >= 0)
        ret = dctx.error;
    if (dctx.prev_reclen) {
        int off_ret = ph_put_dirent_off(&dctx, dctx.used - dctx.prev_reclen, dctx.ctx.pos);

        if (off_ret)
            ret = off_ret;
        else
            ret = dctx.used;
    }
    fdput_pos(f);
    ph_put_rule_set(set);
    return ret;
}

#include "feature/path_hide_syscalls.h"

static void ph_init_syscall_hooks(void)
{
    static const char *const native_ni_names[] = { PH_NI_NATIVE };
    syscall_fn_t ni_native =
        (syscall_fn_t)ksu_resolve_symbol_for_functable_hook(native_ni_names[0]);
    syscall_fn_t *native = ksu_syscall_table;

    ph_sys_hooks[PH_SYS_OPENAT] = (struct ph_sys_hook){
        .table = native,
        .nr = PH_NR_OPENAT,
        .replacement = ph_openat_native,
        .required = true,
    };
    ph_sys_hooks[PH_SYS_OPENAT2] = (struct ph_sys_hook){
        .table = native,
        .nr = PH_NR_OPENAT2,
        .replacement = ph_openat2_native,
        .required = false,
    };
    ph_sys_hooks[PH_SYS_GETDENTS64] = (struct ph_sys_hook){
        .table = native,
        .nr = PH_NR_GETDENTS64,
        .replacement = ph_getdents64_native,
        .required = true,
    };
#ifdef PH_COMPAT_TABLE_NAME
    {
        syscall_fn_t *compat =
            (syscall_fn_t *)ksu_resolve_symbol_for_functable_hook(PH_COMPAT_TABLE_NAME);
        syscall_fn_t ni_compat =
            (syscall_fn_t)ksu_resolve_symbol_for_functable_hook(PH_NI_COMPAT);

        ph_sys_hooks[PH_SYS_COMPAT_OPEN] = (struct ph_sys_hook){
            .table = compat,
            .nr = PH_COMPAT_NR_OPEN,
            .replacement = ph_open_compat,
            .required = false,
        };
        ph_sys_hooks[PH_SYS_COMPAT_OPENAT] = (struct ph_sys_hook){
            .table = compat,
            .nr = PH_COMPAT_NR_OPENAT,
            .replacement = ph_openat_compat,
            .required = true,
        };
        ph_sys_hooks[PH_SYS_COMPAT_OPENAT2] = (struct ph_sys_hook){
            .table = compat,
            .nr = PH_COMPAT_NR_OPENAT2,
            .replacement = ph_openat2_compat,
            .required = false,
        };
        ph_sys_hooks[PH_SYS_COMPAT_GETDENTS] = (struct ph_sys_hook){
            .table = compat,
            .nr = PH_COMPAT_NR_GETDENTS,
            .replacement = ph_getdents_compat,
            .required = true,
        };
        ph_sys_hooks[PH_SYS_COMPAT_GETDENTS64] = (struct ph_sys_hook){
            .table = compat,
            .nr = PH_COMPAT_NR_GETDENTS64,
            .replacement = ph_getdents64_compat,
            .required = true,
        };
        if (compat) {
            unsigned int i;
            bool ok = true;

            for (i = PH_SYS_COMPAT_OPEN; i <= PH_SYS_COMPAT_GETDENTS64; i++) {
                struct ph_sys_hook *hook = &ph_sys_hooks[i];
                syscall_fn_t slot;

                hook->valid = hook->nr >= 0 && hook->nr < PH_SYSCALL_LIMIT;
                if (!hook->valid)
                    continue;
                slot = READ_ONCE(hook->table[hook->nr]);
                hook->valid = slot && slot != ni_compat;
                if (hook->required && !hook->valid)
                    ok = false;
            }
            ph_compat_available = ok;
        }
    }
#endif
#ifdef PH_COMPAT_TABLE_NAME
#define PH_NATIVE_HOOK_COUNT PH_SYS_COMPAT_OPEN
#else
#define PH_NATIVE_HOOK_COUNT PH_SYS_HOOK_COUNT
#endif

    {
        unsigned int i;

        for (i = 0; i < PH_NATIVE_HOOK_COUNT; i++) {
            struct ph_sys_hook *hook = &ph_sys_hooks[i];
            syscall_fn_t slot;

            hook->valid = hook->table && hook->nr >= 0 && hook->nr < PH_SYSCALL_LIMIT;
            if (!hook->valid)
                continue;
            slot = READ_ONCE(hook->table[hook->nr]);
            hook->valid = slot && slot != ni_native;
        }
    }
}

static int ph_uninstall_syscalls_locked(void)
{
    int error = 0;
    unsigned int i;

    for (i = PH_SYS_HOOK_COUNT; i > 0; i--) {
        struct ph_sys_hook *hook = &ph_sys_hooks[i - 1];
        syscall_fn_t slot_current;

        if (!hook->installed)
            continue;
        slot_current = READ_ONCE(hook->table[hook->nr]);
        if (slot_current == hook->original) {
            hook->installed = false;
            continue;
        }
        if (slot_current != hook->replacement) {
            error = error ?: -EBUSY;
            continue;
        }
        if (ksu_patch_text(&hook->table[hook->nr], &hook->original, sizeof(hook->original),
                           KSU_PATCH_TEXT_FLUSH_DCACHE)) {
            pr_err("path_hide: failed to restore syscall slot %d\n", hook->nr);
            error = error ?: -EIO;
            continue;
        }
        hook->installed = false;
    }
    return error;
}

static const char *const ph_syscall_entry_names[PH_SYS_HOOK_COUNT] = {
    [PH_SYS_OPENAT] = "__arm64_sys_openat",
    [PH_SYS_OPENAT2] = "__arm64_sys_openat2",
    [PH_SYS_GETDENTS64] = "__arm64_sys_getdents64",
#ifdef PH_COMPAT_TABLE_NAME
    [PH_SYS_COMPAT_OPEN] = "__arm64_compat_sys_open",
    [PH_SYS_COMPAT_OPENAT] = "__arm64_compat_sys_openat",
    [PH_SYS_COMPAT_OPENAT2] = "__arm64_sys_openat2",
    [PH_SYS_COMPAT_GETDENTS] = "__arm64_compat_sys_getdents",
    [PH_SYS_COMPAT_GETDENTS64] = "__arm64_sys_getdents64",
#endif
};

static int ph_install_syscalls_locked(void)
{
    int error = 0;
    unsigned int i;

    for (i = 0; i < PH_SYS_HOOK_COUNT; i++) {
        struct ph_sys_hook *hook = &ph_sys_hooks[i];
        syscall_fn_t replacement;
        syscall_fn_t original;

        if (!hook->table || !hook->replacement)
            continue;
#ifdef PH_COMPAT_TABLE_NAME
        if (i >= PH_SYS_COMPAT_OPEN && !ph_compat_available)
            continue;
#endif
        if (!hook->valid) {
            if (hook->required) {
                error = -EOPNOTSUPP;
                goto fail;
            }
            continue;
        }
        if (hook->installed) {
            if (READ_ONCE(hook->table[hook->nr]) != hook->replacement) {
                error = -EIO;
                goto fail;
            }
            continue;
        }
        original = READ_ONCE(hook->table[hook->nr]);
        if (!original || original != ksu_resolve_symbol_for_functable_hook(ph_syscall_entry_names[i]) ||
            (hook->original && hook->original != original)) {
            pr_info("path_hide: syscall slot %d is not available\n", hook->nr);
            error = -EBUSY;
            goto fail;
        }
        // A task may have fetched the wrapper before the slot is restored.
        WRITE_ONCE(hook->original, original);
        smp_wmb();
        replacement = hook->replacement;
        if (ksu_patch_text(&hook->table[hook->nr], &replacement, sizeof(replacement),
                           KSU_PATCH_TEXT_FLUSH_DCACHE)) {
            pr_err("path_hide: failed to patch syscall slot %d\n", hook->nr);
            error = -EIO;
            goto fail;
        }
        hook->installed = true;
    }
    return 0;
fail:
    {
        int cleanup = ph_uninstall_syscalls_locked();

        return error ?: cleanup;
    }
}

static int ph_enable_locked(void)
{
    int ret;
    int cleanup;

    if (ph_enabled)
        return 0;
    if (!ph_supported || !ksu_syscall_table)
        return -EOPNOTSUPP;
#ifdef MODULE
    if (!ksu_syscall_redirect_pin_module())
        return -ENODEV;
#endif
    ret = ph_install_lsm_locked();
    if (ret)
        return ret;
    ret = ph_install_syscalls_locked();
    if (ret) {
        cleanup = ph_uninstall_lsm_locked();
        return ret ?: cleanup;
    }
    smp_wmb();
    ph_enabled = true;
    static_branch_enable(&ph_key);
    return 0;
}

static int ph_disable_locked(void)
{
    int error = 0;
    int ret;

    if (ph_enabled) {
        static_branch_disable(&ph_key);
        ph_enabled = false;
    }
    ph_abort_stage_locked();
    ph_clear_rules_locked();
    ret = ph_uninstall_syscalls_locked();
    if (ret)
        error = error ?: ret;
    ret = ph_uninstall_lsm_locked();
    if (ret)
        error = error ?: ret;
    return error;
}

static bool ph_resolve_lsm_targets(void)
{
    static const char *const names[] = {
        "selinux_inode_permission",
        "selinux_inode_getattr",
        "selinux_file_open",
        "selinux_inode_follow_link",
        "selinux_inode_readlink",
    };
    unsigned int i;

    for (i = 0; i < ARRAY_SIZE(names); i++) {
        if (!ksu_resolve_symbol_for_functable_hook(names[i])) {
            pr_info("path_hide: missing target %s\n", names[i]);
            return false;
        }
    }
#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 12, 0)
    if (!find_kernel_symbol_exact("static_calls_table"))
        return false;
#else
    if (!find_kernel_symbol_exact("security_hook_heads"))
        return false;
#endif
    for (i = 0; i < ARRAY_SIZE(ph_lsm_hooks); i++) {
        if (!ksu_lsm_hook_probe(ph_lsm_hooks[i])) {
            pr_info("path_hide: LSM hook slot unavailable for %s\n", ph_lsm_hooks[i]->head_name);
            return false;
        }
    }
    return true;
}

int ksu_path_hide_handle(struct ksu_path_hide_cmd *cmd)
{
    char path[KSU_PATH_HIDE_PATH_MAX];
    size_t len;
    int ret = 0;

    if (!cmd || cmd->reserved)
        return -EINVAL;
    path[0] = '\0';
    if (cmd->op == KSU_PATH_HIDE_OP_ADD || cmd->op == KSU_PATH_HIDE_OP_REMOVE) {
        len = strnlen(cmd->path, KSU_PATH_HIDE_PATH_MAX);
        if (len == KSU_PATH_HIDE_PATH_MAX)
            return -ENAMETOOLONG;
        memcpy(path, cmd->path, len);
        path[len] = '\0';
    }

    mutex_lock(&ph_lock);
    if (cmd->op == KSU_PATH_HIDE_OP_STATUS) {
        ret = 0;
    } else if (!ph_supported) {
        ret = -EOPNOTSUPP;
    } else {
        if (ph_stage_owner && ph_stage_owner != task_tgid(current)) {
            bool owner_alive;

            rcu_read_lock();
            owner_alive = pid_task(ph_stage_owner, PIDTYPE_TGID) != NULL;
            rcu_read_unlock();
            if (owner_alive) {
                ret = -EBUSY;
                goto status;
            }
            ph_abort_stage_locked();
        }
        switch (cmd->op) {
        case KSU_PATH_HIDE_OP_SET_ENABLED:
            if (cmd->enabled > 1) {
                ret = -EINVAL;
            } else if (cmd->enabled) {
                ret = ph_enable_locked();
            } else {
                ret = ph_disable_locked();
            }
            break;
        case KSU_PATH_HIDE_OP_BEGIN:
            ret = ph_begin_stage_locked();
            break;
        case KSU_PATH_HIDE_OP_ADD:
            ret = ph_add_rule_locked(path);
            break;
        case KSU_PATH_HIDE_OP_COMMIT:
            ret = ph_commit_stage_locked();
            break;
        case KSU_PATH_HIDE_OP_ABORT:
            ph_abort_stage_locked();
            ret = 0;
            break;
        case KSU_PATH_HIDE_OP_REMOVE:
            ret = ph_remove_rule_locked(path);
            break;
        case KSU_PATH_HIDE_OP_CLEAR:
            ph_abort_stage_locked();
            ret = ph_clear_rules_locked();
            break;
        default:
            ret = -EINVAL;
            break;
        }
    }
status:
    cmd->enabled = ph_enabled ? 1 : 0;
    cmd->supported = ph_supported ? 1 : 0;
    cmd->compat_supported = ph_compat_available ? 1 : 0;
    cmd->rule_count = ph_active ? ph_active->count : 0;
    cmd->max_rules = KSU_PATH_HIDE_MAX_RULES;
    mutex_unlock(&ph_lock);
    return ret;
}

int __init ksu_path_hide_init(void)
{
    ph_supported = false;
    ph_compat_available = false;
    if (!ph_resolve_open_helpers()) {
        pr_info("path_hide: unavailable open helpers\n");
        return 0;
    }
    if (!ph_resolve_lsm_targets()) {
        pr_info("path_hide: unavailable LSM hooks\n");
        return 0;
    }
    ph_init_syscall_hooks();
    if (!ph_sys_hooks[PH_SYS_OPENAT].valid || !ph_sys_hooks[PH_SYS_GETDENTS64].valid) {
        pr_info("path_hide: unavailable syscall table\n");
        return 0;
    }
    ph_supported = true;
    pr_info("path_hide: available compat=%u\n", ph_compat_available);
    return 0;
}

void __exit ksu_path_hide_exit(void)
{
    int ret;

    mutex_lock(&ph_lock);
    ret = ph_disable_locked();
    if (ret)
        pr_err("path_hide: cleanup on exit failed: %d\n", ret);
    ph_supported = false;
    mutex_unlock(&ph_lock);
}

#else

int ksu_path_hide_handle(struct ksu_path_hide_cmd *cmd)
{
    if (!cmd || cmd->reserved)
        return -EINVAL;
    if (cmd->op == KSU_PATH_HIDE_OP_STATUS) {
        cmd->enabled = 0;
        cmd->supported = 0;
        cmd->compat_supported = 0;
        cmd->rule_count = 0;
        cmd->max_rules = KSU_PATH_HIDE_MAX_RULES;
        return 0;
    }
    return -EOPNOTSUPP;
}

int __init ksu_path_hide_init(void)
{
    return 0;
}

void __exit ksu_path_hide_exit(void)
{
}

#endif
