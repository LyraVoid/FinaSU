#ifndef __KSU_LEGACY_SELINUX_POLICY_H
#define __KSU_LEGACY_SELINUX_POLICY_H

#include <linux/mount.h>
#include <linux/fs.h>

#ifdef KSU_SELINUX_GLOBAL_STATE
#include "infra/symbol_resolver.h"

extern int ss_initialized;
extern struct policydb policydb;
#else
extern struct vfsmount *selinuxfs_mount;

/* Prefix of the legacy selinuxfs private state through the policy writer mutex. */
struct ksu_selinux_fs_info {
    struct dentry *bool_dir;
    unsigned int bool_num;
    char **bool_pending_names;
    unsigned int *bool_pending_values;
    struct dentry *class_dir;
    unsigned long last_class_ino;
    bool policy_opened;
    struct dentry *policycap_dir;
    struct mutex mutex;
};
#endif

struct ksu_legacy_policy {
    struct policydb db;
    struct policydb *old_db;
    struct mutex *mutex;
#ifdef KSU_SELINUX_GLOBAL_STATE
    rwlock_t *rwlock;
    u32 *latest_granting;
#endif
};

static int ksu_legacy_policy_begin(struct ksu_legacy_policy *transaction)
{
#ifndef KSU_SELINUX_GLOBAL_STATE
    struct ksu_selinux_fs_info *info;
#endif
    struct policydb *db;
    int ret;

#ifdef KSU_SELINUX_GLOBAL_STATE
    if (!READ_ONCE(ss_initialized))
        return -ENODEV;
    transaction->mutex = (void *)find_kernel_symbol_exact("sel_mutex");
    transaction->rwlock = (void *)find_kernel_symbol_exact("policy_rwlock");
    transaction->latest_granting = (void *)find_kernel_symbol_exact("latest_granting");
    if (!transaction->mutex || !transaction->rwlock || !transaction->latest_granting)
        return -ENOENT;
    db = &policydb;
#else
    if (!selinuxfs_mount || !selinux_state.initialized)
        return -ENODEV;
    info = selinuxfs_mount->mnt_sb->s_fs_info;
    transaction->mutex = &info->mutex;
    db = &selinux_state.ss->policydb;
#endif
    mutex_lock(transaction->mutex);
    transaction->old_db = db;
    memset(&transaction->db, 0, sizeof(transaction->db));
    ret = ksu_copy_policydb(&transaction->db, db);
    if (ret)
        mutex_unlock(transaction->mutex);
    return ret;
}

static u32 ksu_legacy_policy_install(struct ksu_legacy_policy *transaction)
{
#ifdef KSU_SELINUX_GLOBAL_STATE
    rwlock_t *rwlock = transaction->rwlock;
    u32 *latest_granting = transaction->latest_granting;
#else
    struct selinux_ss *ss = selinux_state.ss;
    rwlock_t *rwlock = &ss->policy_rwlock;
    u32 *latest_granting = &ss->latest_granting;
#endif
    struct policydb *db = transaction->old_db;
    struct policydb old_db;
    u32 seqno;

    write_lock_irq(rwlock);
    old_db = *db;
    *db = transaction->db;
    transaction->db = old_db;
    seqno = ++*latest_granting;
    write_unlock_irq(rwlock);
    return seqno;
}

static void ksu_legacy_policy_end(struct ksu_legacy_policy *transaction)
{
    policydb_destroy(&transaction->db);
    mutex_unlock(transaction->mutex);
}

#endif
