static long __nocfi ph_openat_native(const struct pt_regs *regs)
{
    return ph_open_common(regs, ph_sys_hooks[PH_SYS_OPENAT].original, false, PH_OPEN_VARIANT_OPENAT);
}

static long __nocfi ph_openat2_native(const struct pt_regs *regs)
{
    return ph_open_common(regs, ph_sys_hooks[PH_SYS_OPENAT2].original, false, PH_OPEN_VARIANT_OPENAT2);
}

static long __nocfi ph_getdents64_native(const struct pt_regs *regs)
{
    return ph_getdents_common(regs, ph_sys_hooks[PH_SYS_GETDENTS64].original, false, PH_DIRENT64);
}

#ifdef PH_COMPAT_TABLE_NAME
static long __nocfi ph_open_compat(const struct pt_regs *regs)
{
    return ph_open_common(regs, ph_sys_hooks[PH_SYS_COMPAT_OPEN].original, true, PH_OPEN_VARIANT_OPEN);
}

static long __nocfi ph_openat_compat(const struct pt_regs *regs)
{
    return ph_open_common(regs, ph_sys_hooks[PH_SYS_COMPAT_OPENAT].original, true, PH_OPEN_VARIANT_OPENAT);
}

static long __nocfi ph_openat2_compat(const struct pt_regs *regs)
{
    return ph_open_common(regs, ph_sys_hooks[PH_SYS_COMPAT_OPENAT2].original, true, PH_OPEN_VARIANT_OPENAT2);
}

static long __nocfi ph_getdents_compat(const struct pt_regs *regs)
{
    return ph_getdents_common(regs, ph_sys_hooks[PH_SYS_COMPAT_GETDENTS].original, true, PH_DIRENT_COMPAT);
}

static long __nocfi ph_getdents64_compat(const struct pt_regs *regs)
{
    return ph_getdents_common(regs, ph_sys_hooks[PH_SYS_COMPAT_GETDENTS64].original, true, PH_DIRENT64);
}
#endif
