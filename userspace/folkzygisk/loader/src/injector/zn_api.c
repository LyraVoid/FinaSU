#include <dlfcn.h>
#include <link.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#include "daemon.h"
#include "elf_util.h"
#include "logging.h"
#include "plti.h"
#include "zn_api.h"
#include "zn_hyos.h"
#include "zygisk_next_api.h"

#define MAX_LOADED_ZN_MODULES 64
#define MAX_INLINE_HOOKS 128

struct loaded_zn_module {
  void *dl_handle;
  size_t daemon_index;
  int preconnected_fd;
};

static struct loaded_zn_module g_loaded_modules[MAX_LOADED_ZN_MODULES];
static size_t g_loaded_count = 0;

static pthread_mutex_t g_plt_lock = PTHREAD_MUTEX_INITIALIZER;
static struct plti g_zn_plti;
static bool g_zn_plti_ready = false;

struct phdr_find_ctx {
  uintptr_t base;
  const char *name;
};

static int phdr_find_by_base(struct dl_phdr_info *info, size_t size, void *data) {
  (void)size;
  struct phdr_find_ctx *ctx = (struct phdr_find_ctx *)data;
  if (info && (uintptr_t)info->dlpi_addr == ctx->base) {
    ctx->name = info->dlpi_name;
    return 1;
  }
  return 0;
}

static int zn_plt_hook(void *base_addr, const char *symbol, void *hook_handler, void **original) {
  if (!base_addr || !symbol || !hook_handler) return ZN_FAILED;

  pthread_mutex_lock(&g_plt_lock);
  if (!g_zn_plti_ready) {
    if (!plti_init(&g_zn_plti)) {
      pthread_mutex_unlock(&g_plt_lock);
      return ZN_FAILED;
    }
    g_zn_plti_ready = true;
  }

  struct phdr_find_ctx find = { .base = (uintptr_t)base_addr, .name = NULL };
  dl_iterate_phdr(phdr_find_by_base, &find);

  const char *lib_name = find.name;
  char fallback_name[64];
  if (!lib_name || lib_name[0] == '\0') {
    snprintf(fallback_name, sizeof(fallback_name), "base_%p", base_addr);
    lib_name = fallback_name;
  }

  plti_add_manual_lib(&g_zn_plti, lib_name, (uintptr_t)base_addr);

  void *backup = NULL;
  bool ok = plti_add_hook(&g_zn_plti, lib_name, symbol, hook_handler, &backup);
  if (ok && original) {
    *original = backup;
  }

  pthread_mutex_unlock(&g_plt_lock);
  return ok ? ZN_SUCCESS : ZN_FAILED;
}

#if defined(__aarch64__)

#define AARCH64_PATCH_SIZE 16
#define TRAMPOLINE_SLOT_SIZE 32

struct inline_hook_rec {
  void *target;
  uint8_t saved[AARCH64_PATCH_SIZE];
  void *trampoline;
  bool active;
};

static pthread_mutex_t g_inline_lock = PTHREAD_MUTEX_INITIALIZER;
static struct inline_hook_rec g_inline_hooks[MAX_INLINE_HOOKS];
static uint8_t *g_tramp_pool = NULL;
static size_t g_tramp_used = 0;

static void write_aarch64_jump(void *dst, uintptr_t target_addr) {
  uint32_t *insns = (uint32_t *)dst;
  insns[0] = 0x58000050u; /* ldr x16, #8 */
  insns[1] = 0xd61f0200u; /* br x16 */
  uint64_t addr64 = (uint64_t)target_addr;
  memcpy(insns + 2, &addr64, sizeof(addr64));
}

static bool patch_code_bytes(void *target, const void *src, size_t len) {
  long page_size = sysconf(_SC_PAGESIZE);
  if (page_size <= 0) page_size = 4096;

  uintptr_t start = (uintptr_t)target & ~((uintptr_t)page_size - 1);
  uintptr_t end = ((uintptr_t)target + len + (uintptr_t)page_size - 1) & ~((uintptr_t)page_size - 1);
  size_t span = end - start;

  if (mprotect((void *)start, span, PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
    return false;
  }

  memcpy(target, src, len);
  __builtin___clear_cache((char *)target, (char *)target + len);

  mprotect((void *)start, span, PROT_READ | PROT_EXEC);
  return true;
}

static int zn_inline_hook(void *target, void *addr, void **original) {
  if (!target || !addr) return ZN_FAILED;

  pthread_mutex_lock(&g_inline_lock);

  int free_slot = -1;
  for (int i = 0; i < MAX_INLINE_HOOKS; i++) {
    if (g_inline_hooks[i].active && g_inline_hooks[i].target == target) {
      pthread_mutex_unlock(&g_inline_lock);
      return ZN_FAILED;
    }
    if (!g_inline_hooks[i].active && free_slot == -1) {
      free_slot = i;
    }
  }

  if (free_slot == -1) {
    pthread_mutex_unlock(&g_inline_lock);
    return ZN_FAILED;
  }

  if (!g_tramp_pool) {
    size_t pool_size = MAX_INLINE_HOOKS * TRAMPOLINE_SLOT_SIZE;
    g_tramp_pool = mmap(NULL, pool_size, PROT_READ | PROT_WRITE | PROT_EXEC,
                        MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (g_tramp_pool == MAP_FAILED) {
      g_tramp_pool = NULL;
      pthread_mutex_unlock(&g_inline_lock);
      return ZN_FAILED;
    }
  }

  if (g_tramp_used >= MAX_INLINE_HOOKS) {
    pthread_mutex_unlock(&g_inline_lock);
    return ZN_FAILED;
  }

  uint8_t *tramp = g_tramp_pool + (g_tramp_used * TRAMPOLINE_SLOT_SIZE);
  memcpy(tramp, target, AARCH64_PATCH_SIZE);
  write_aarch64_jump(tramp + AARCH64_PATCH_SIZE, (uintptr_t)target + AARCH64_PATCH_SIZE);
  __builtin___clear_cache((char *)tramp, (char *)tramp + TRAMPOLINE_SLOT_SIZE);

  uint8_t patch[AARCH64_PATCH_SIZE];
  write_aarch64_jump(patch, (uintptr_t)addr);

  struct inline_hook_rec *rec = &g_inline_hooks[free_slot];
  memcpy(rec->saved, target, AARCH64_PATCH_SIZE);

  if (!patch_code_bytes(target, patch, AARCH64_PATCH_SIZE)) {
    pthread_mutex_unlock(&g_inline_lock);
    return ZN_FAILED;
  }

  rec->target = target;
  rec->trampoline = tramp;
  rec->active = true;
  g_tramp_used++;

  if (original) *original = tramp;

  pthread_mutex_unlock(&g_inline_lock);
  return ZN_SUCCESS;
}

static int zn_inline_unhook(void *target) {
  if (!target) return ZN_FAILED;

  pthread_mutex_lock(&g_inline_lock);
  for (int i = 0; i < MAX_INLINE_HOOKS; i++) {
    if (g_inline_hooks[i].active && g_inline_hooks[i].target == target) {
      bool ok = patch_code_bytes(target, g_inline_hooks[i].saved, AARCH64_PATCH_SIZE);
      if (ok) {
        g_inline_hooks[i].active = false;
      }
      pthread_mutex_unlock(&g_inline_lock);
      return ok ? ZN_SUCCESS : ZN_FAILED;
    }
  }
  pthread_mutex_unlock(&g_inline_lock);
  return ZN_FAILED;
}

#else

static int zn_inline_hook(void *target, void *addr, void **original) {
  (void)target;
  (void)addr;
  (void)original;
  return ZN_FAILED;
}

static int zn_inline_unhook(void *target) {
  (void)target;
  return ZN_FAILED;
}

#endif /* __aarch64__ */

struct ZnSymbolResolver {
  ElfImg *img;
};

static struct ZnSymbolResolver *zn_new_symbol_resolver(const char *path, void *base_addr) {
  if (!path || path[0] == '\0') return NULL;

  ElfImg *img = ElfImg_create(path, base_addr);
  if (!img) return NULL;

  struct ZnSymbolResolver *resolver = calloc(1, sizeof(struct ZnSymbolResolver));
  if (!resolver) {
    ElfImg_destroy(img);
    return NULL;
  }
  resolver->img = img;
  return resolver;
}

static void zn_free_symbol_resolver(struct ZnSymbolResolver *resolver) {
  if (!resolver) return;
  if (resolver->img) ElfImg_destroy(resolver->img);
  free(resolver);
}

static void *zn_get_base_address(struct ZnSymbolResolver *resolver) {
  if (!resolver || !resolver->img) return NULL;
  return resolver->img->base;
}

static void *zn_symbol_lookup(struct ZnSymbolResolver *resolver, const char *name,
                              bool prefix, size_t *size) {
  if (!resolver || !resolver->img || !name) return NULL;

  ElfImg *img = resolver->img;
  size_t name_len = strlen(name);

  if (!prefix) {
    ElfW(Addr) addr = getSymbAddress(img, name);
    if (addr != 0) {
      if (size) *size = 0;
      return (void *)addr;
    }
  } else {
    ElfW(Addr) addr = getSymbAddressByPrefix(img, name);
    if (addr != 0) {
      if (size) *size = 0;
      return (void *)addr;
    }
  }

  if (img->symtab_start && img->strtab_start && img->symtab_count > 0) {
    const char *strtab = (const char *)((uintptr_t)img->header + img->symstr_offset_for_symtab);
    for (size_t i = 0; i < img->symtab_count; i++) {
      ElfW(Sym) *sym = &img->symtab_start[i];
      if (sym->st_name == 0 || sym->st_value == 0) continue;
      const char *sym_name = strtab + sym->st_name;
      bool match = prefix ? (strncmp(sym_name, name, name_len) == 0)
                          : (strcmp(sym_name, name) == 0);
      if (match) {
        if (size) *size = (size_t)sym->st_size;
        return (void *)((uintptr_t)img->base + sym->st_value + img->bias);
      }
    }
  }

  return NULL;
}

static void zn_for_each_symbols(struct ZnSymbolResolver *resolver,
                                bool (*callback)(const char *name, void *addr, size_t size, void *data),
                                void *data) {
  if (!resolver || !resolver->img || !callback) return;
  ElfImg *img = resolver->img;

  if (img->dynsym && img->dynsym_start && img->strtab_start) {
    size_t count = img->dynsym->sh_size / sizeof(ElfW(Sym));
    const char *strtab = (const char *)img->strtab_start;
    for (size_t i = 0; i < count; i++) {
      ElfW(Sym) *sym = &img->dynsym_start[i];
      if (sym->st_name == 0 || sym->st_value == 0) continue;
      const char *sym_name = strtab + sym->st_name;
      void *addr = (void *)((uintptr_t)img->base + sym->st_value + img->bias);
      if (!callback(sym_name, addr, (size_t)sym->st_size, data)) return;
    }
  }

  if (img->symtab_start && img->symtab_count > 0 && img->symstr_offset_for_symtab != 0) {
    const char *strtab = (const char *)((uintptr_t)img->header + img->symstr_offset_for_symtab);
    for (size_t i = 0; i < img->symtab_count; i++) {
      ElfW(Sym) *sym = &img->symtab_start[i];
      if (sym->st_name == 0 || sym->st_value == 0) continue;
      const char *sym_name = strtab + sym->st_name;
      void *addr = (void *)((uintptr_t)img->base + sym->st_value + img->bias);
      if (!callback(sym_name, addr, (size_t)sym->st_size, data)) return;
    }
  }
}

void zn_prepare_child_companions(void) {
  for (size_t i = 0; i < g_loaded_count; i++) {
    if (g_loaded_modules[i].preconnected_fd >= 0) {
      close(g_loaded_modules[i].preconnected_fd);
      g_loaded_modules[i].preconnected_fd = -1;
    }
    g_loaded_modules[i].preconnected_fd =
        rezygiskd_connect_zn_companion(g_loaded_modules[i].daemon_index);
  }
}

void zn_close_unused_child_companions(void) {
  for (size_t i = 0; i < g_loaded_count; i++) {
    if (g_loaded_modules[i].preconnected_fd >= 0) {
      close(g_loaded_modules[i].preconnected_fd);
      g_loaded_modules[i].preconnected_fd = -1;
    }
  }
}

static int zn_connect_companion(void *handle) {
  if (!handle) return -1;
  for (size_t i = 0; i < g_loaded_count; i++) {
    if (g_loaded_modules[i].dl_handle == handle) {
      if (g_loaded_modules[i].preconnected_fd >= 0) {
        int fd = g_loaded_modules[i].preconnected_fd;
        g_loaded_modules[i].preconnected_fd = -1;
        return fd;
      }
      return rezygiskd_connect_zn_companion(g_loaded_modules[i].daemon_index);
    }
  }
  return -1;
}

static const struct ZygiskNextAPI g_zn_api = {
  .pltHook = zn_plt_hook,
  .inlineHook = zn_inline_hook,
  .inlineUnhook = zn_inline_unhook,
  .newSymbolResolver = zn_new_symbol_resolver,
  .freeSymbolResolver = zn_free_symbol_resolver,
  .getBaseAddress = zn_get_base_address,
  .symbolLookup = zn_symbol_lookup,
  .forEachSymbols = zn_for_each_symbols,
  .connectCompanion = zn_connect_companion,
  .getRuntime = zn_hyos_get_runtime,
};

void zn_entry(void) {
  char program[PATH_MAX];
  ssize_t n = readlink("/proc/self/exe", program, sizeof(program) - 1);
  if (n <= 0) {
    LOGE("zn: readlink /proc/self/exe failed");
    return;
  }
  program[n] = '\0';

  if (strcmp(program, "/system_ext/bin/hyos_spawner") == 0) {
    zn_hyos_init();
  }

  struct zn_modules_list list = { 0 };
  if (!rezygiskd_read_zn_modules(program, &list)) {
    LOGE("zn: failed to query modules for %s", program);
    return;
  }

  LOGI("zn: %s matched %zu module(s)", program, list.count);

  for (size_t i = 0; i < list.count; i++) {
    const char *lib_path = list.entries[i].lib_path;
    void *handle = dlopen(lib_path, RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
      LOGE("zn: dlopen %s failed: %s", lib_path, dlerror());
      continue;
    }

    struct ZygiskNextModule *mod = (struct ZygiskNextModule *)dlsym(handle, "zn_module");
    if (!mod) {
      LOGE("zn: missing zn_module in %s", lib_path);
      dlclose(handle);
      continue;
    }

    if (mod->target_api_version < 1 || mod->target_api_version > ZYGISK_NEXT_API_VERSION) {
      LOGE("zn: unsupported api version %d in %s", mod->target_api_version, lib_path);
      dlclose(handle);
      continue;
    }

    if (g_loaded_count < MAX_LOADED_ZN_MODULES) {
      g_loaded_modules[g_loaded_count].dl_handle = handle;
      g_loaded_modules[g_loaded_count].daemon_index = list.entries[i].index;
      g_loaded_modules[g_loaded_count].preconnected_fd = -1;
      g_loaded_count++;
    }

    if (mod->onModuleLoaded) {
      LOGI("zn: calling onModuleLoaded for %s", lib_path);
      mod->onModuleLoaded(handle, &g_zn_api);
    }
  }

  free_zn_modules(&list);

  if (zn_hyos_is_active()) {
    zn_hyos_install_hooks();
  }
}
