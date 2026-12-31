#ifndef __KSU_H_INIT_MODULE_FILTER
#define __KSU_H_INIT_MODULE_FILTER

#ifdef KSU_ARM64_RAW_SYSCALL
static inline void ksu_init_module_filter_init(void)
{
}
static inline void ksu_init_module_filter_exit(void)
{
}
#else
void ksu_init_module_filter_init(void);
void ksu_init_module_filter_exit(void);
#endif

#endif
