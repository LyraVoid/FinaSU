#ifndef __KSU_LEGACY_SELINUX_POLICY_H
#define __KSU_LEGACY_SELINUX_POLICY_H

#include <linux/mount.h>
#include <linux/fs.h>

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

struct ksu_legacy_policy {
    struct policydb db;
    struct mutex *mutex;
};

static int ksu_legacy_policy_begin(struct ksu_legacy_policy *transaction)
{
    struct ksu_selinux_fs_info *info;
    int ret;

    if (!selinuxfs_mount || !selinux_state.initialized)
        return -ENODEV;
    info = selinuxfs_mount->mnt_sb->s_fs_info;
    transaction->mutex = &info->mutex;
    mutex_lock(transaction->mutex);
    memset(&transaction->db, 0, sizeof(transaction->db));
    ret = ksu_copy_policydb(&transaction->db, &selinux_state.ss->policydb);
    if (ret)
        mutex_unlock(transaction->mutex);
    return ret;
}

static u32 ksu_legacy_policy_install(struct ksu_legacy_policy *transaction)
{
    struct selinux_ss *ss = selinux_state.ss;
    struct policydb old_db;
    u32 seqno;

    write_lock_irq(&ss->policy_rwlock);
    old_db = ss->policydb;
    ss->policydb = transaction->db;
    transaction->db = old_db;
    seqno = ++ss->latest_granting;
    write_unlock_irq(&ss->policy_rwlock);
    return seqno;
}

static void ksu_legacy_policy_end(struct ksu_legacy_policy *transaction)
{
    policydb_destroy(&transaction->db);
    mutex_unlock(transaction->mutex);
}

#endif
