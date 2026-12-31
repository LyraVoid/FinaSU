import os
from pathlib import Path
import subprocess
import tempfile
import unittest


KERNEL = Path(__file__).resolve().parents[2] / 'kernel'

STUBS = r'''
#include <assert.h>
#include <limits.h>
#include <string.h>
typedef unsigned int u32;
struct qstr { const unsigned char *name; u32 len; };
struct fsnotify_group;
struct fsnotify_iter_info;
struct fsnotify_mark;
struct inode;
#define FS_ISDIR 0x40000000
#define pr_info(...) ((void)0)
static int scans;
static void ksu_defer_track_throne(void) { scans++; }
#include "compat/fsnotify.h"
'''

CASES = r'''
static void notify(u32 mask, const char *name)
{
#ifdef KSU_FSNOTIFY_RAW_NAME
    ksu_handle_event(NULL, NULL, mask, NULL, 0, (const unsigned char *)name, 0, NULL);
#else
    struct qstr q = { (const unsigned char *)name, name ? strlen(name) : 0 };
#ifdef KSU_FSNOTIFY_GROUP_EVENT
    ksu_handle_event(NULL, NULL, mask, NULL, 0, name ? &q : NULL, 0, NULL);
#else
    ksu_handle_inode_event(NULL, mask, NULL, NULL, name ? &q : NULL, 0);
#endif
#endif
}
int main(void)
{
    notify(0, NULL);
    notify(0, "packages.lis");
    notify(0, "packages.list.tmp");
    notify(FS_ISDIR, "packages.list");
    assert(scans == 0);
    notify(0, "packages.list");
    assert(scans == 1);
}
'''


class PackageEventsTest(unittest.TestCase):
    def test_event_signatures(self):
        source = (KERNEL / 'manager/pkg_observer.c').read_text()
        handler = source[source.index('static int ksu_handle_package_event('):source.index('static void ksu_free_mark(')]
        group = '-DKSU_FSNOTIFY_GROUP_EVENT'
        for flags in ([], [group], [group, '-DKSU_FSNOTIFY_RAW_NAME']):
            with self.subTest(flags=flags), tempfile.TemporaryDirectory() as tmp:
                binary = Path(tmp) / 'events'
                subprocess.run([os.environ.get('CC', 'cc'), '-Wall', '-Werror', '-I', KERNEL,
                                *flags, '-x', 'c', '-', '-o', binary],
                               input=STUBS + handler + CASES, text=True, check=True)
                subprocess.run([binary], check=True)
