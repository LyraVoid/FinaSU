#pragma once

#include <linux/mm.h>
#include <linux/slab.h>

#ifdef KSU_LEGACY_KVMALLOC
#include <linux/overflow.h>
#include <linux/vmalloc.h>

static inline void *kvmalloc(size_t size, gfp_t flags)
{
    gfp_t kmalloc_flags = flags;
    void *ptr;

    if (size > PAGE_SIZE)
        kmalloc_flags |= __GFP_NOWARN | __GFP_NORETRY;
    ptr = kmalloc(size, kmalloc_flags);
    if (ptr || size <= PAGE_SIZE || (flags & GFP_KERNEL) != GFP_KERNEL)
        return ptr;

    return __vmalloc(size, flags, PAGE_KERNEL);
}

static inline void *kvmalloc_array(size_t count, size_t size, gfp_t flags)
{
    size_t bytes;

    if (check_mul_overflow(count, size, &bytes))
        return NULL;
    return kvmalloc(bytes, flags);
}

static inline void *kvzalloc(size_t size, gfp_t flags)
{
    return kvmalloc(size, flags | __GFP_ZERO);
}
#endif
