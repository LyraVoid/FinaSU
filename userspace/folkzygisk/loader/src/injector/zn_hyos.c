#include <link.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>

#include "logging.h"
#include "plti.h"
#include "zn_hyos.h"

#define MAX_HYOS_MODULES 32

typedef int (*selinux_setcontext_fn)(uid_t uid, bool is_system_server,
                                     const char *seinfo, const char *pkgname);
typedef int (*pthread_setname_fn)(pthread_t thread, const char *name);

static bool g_hyos_active = false;
static bool g_hooks_installed = false;

static struct ZygiskNextHyosModule g_hyos_modules[MAX_HYOS_MODULES];
static size_t g_hyos_module_count = 0;

static struct plti g_hyos_plti;
static bool g_hyos_plti_ready = false;

static selinux_setcontext_fn g_orig_setcontext = NULL;
static pthread_setname_fn g_orig_setname = NULL;

static bool g_pending_specialize = false;
static char g_package_name[256];
static char g_se_info[256];

static int hyos_register_module(const void *module) {
  if (!g_hyos_active || !module) return ZN_FAILED;
  if (g_hyos_module_count >= MAX_HYOS_MODULES) return ZN_FAILED;

  const struct ZygiskNextHyosModule *mod = (const struct ZygiskNextHyosModule *)module;
  if (mod->target_api_version < 1 || mod->target_api_version > ZYGISK_NEXT_HYOS_API_VERSION) {
    return ZN_FAILED;
  }
  if (!mod->onAppSpecialized) return ZN_FAILED;

  g_hyos_modules[g_hyos_module_count++] = *mod;
  return ZN_SUCCESS;
}

static const struct ZygiskNextRuntime g_hyos_runtime = {
  .type = ZN_RUNTIME_HYOS,
  .api_version = ZYGISK_NEXT_HYOS_API_VERSION,
  .registerModule = hyos_register_module,
};

static int hook_selinux_android_setcontext(uid_t uid, bool is_system_server,
                                           const char *seinfo, const char *pkgname) {
  g_se_info[0] = '\0';
  g_package_name[0] = '\0';

  if (seinfo) {
    snprintf(g_se_info, sizeof(g_se_info), "%s", seinfo);
  }
  if (pkgname) {
    snprintf(g_package_name, sizeof(g_package_name), "%s", pkgname);
  }
  g_pending_specialize = true;

  if (g_orig_setcontext) {
    return g_orig_setcontext(uid, is_system_server, seinfo, pkgname);
  }
  return 0;
}

static int hook_pthread_setname_np(pthread_t thread, const char *name) {
  int rc = 0;
  if (g_orig_setname) {
    rc = g_orig_setname(thread, name);
  }

  if (g_pending_specialize && name && name[0] != '\0') {
    g_pending_specialize = false;

    if (g_hooks_installed && g_hyos_plti_ready) {
      g_hooks_installed = false;
      plti_deinit(&g_hyos_plti);
      g_hyos_plti_ready = false;
    }

    struct ZnHyosAppSpecializeArgs args = {
      .process_name = name,
      .package_name = g_package_name,
      .se_info = g_se_info,
    };

    for (size_t i = 0; i < g_hyos_module_count; i++) {
      if (g_hyos_modules[i].onAppSpecialized) {
        g_hyos_modules[i].onAppSpecialized(&args);
      }
    }
  }

  return rc;
}

struct phdr_hook_ctx {
  bool setcontext_hooked;
  bool setname_hooked;
};

static int phdr_install_cb(struct dl_phdr_info *info, size_t size, void *data) {
  (void)size;
  struct phdr_hook_ctx *ctx = (struct phdr_hook_ctx *)data;
  if (!info || !info->dlpi_name || info->dlpi_addr == 0) return 0;

  const char *name = info->dlpi_name;
  if (name[0] == '\0') {
    name = "/system_ext/bin/hyos_spawner";
  }

  if (strstr(name, "libzygisk.so") != NULL) return 0;

  if (!plti_add_manual_lib(&g_hyos_plti, name, (uintptr_t)info->dlpi_addr)) {
    return 0;
  }

  void *orig = NULL;
  if (plti_add_hook(&g_hyos_plti, name, "selinux_android_setcontext",
                    (void *)hook_selinux_android_setcontext, &orig)) {
    if (orig && !g_orig_setcontext) g_orig_setcontext = (selinux_setcontext_fn)orig;
    ctx->setcontext_hooked = true;
  }

  orig = NULL;
  if (plti_add_hook(&g_hyos_plti, name, "pthread_setname_np",
                    (void *)hook_pthread_setname_np, &orig)) {
    if (orig && !g_orig_setname) g_orig_setname = (pthread_setname_fn)orig;
    ctx->setname_hooked = true;
  }

  return 0;
}

void zn_hyos_init(void) {
  g_hyos_active = true;
}

bool zn_hyos_is_active(void) {
  return g_hyos_active;
}

const struct ZygiskNextRuntime *zn_hyos_get_runtime(void) {
  if (!g_hyos_active) return NULL;
  return &g_hyos_runtime;
}

void zn_hyos_install_hooks(void) {
  if (!g_hyos_active || g_hyos_module_count == 0 || g_hooks_installed) return;

  if (!plti_init(&g_hyos_plti)) {
    LOGE("hyos: plti_init failed");
    return;
  }
  g_hyos_plti_ready = true;

  struct phdr_hook_ctx ctx = { 0 };
  dl_iterate_phdr(phdr_install_cb, &ctx);

  if (!ctx.setcontext_hooked || !ctx.setname_hooked) {
    LOGW("hyos: incomplete hooks (setcontext=%d, setname=%d)",
         ctx.setcontext_hooked, ctx.setname_hooked);
  }
  g_hooks_installed = true;
}
