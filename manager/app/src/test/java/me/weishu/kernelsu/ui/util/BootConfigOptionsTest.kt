package me.weishu.kernelsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BootConfigOptionsTest {
    @Test
    fun emptyOptionsProduceNoFlags() {
        assertEquals("", BootConfigOptions().commandOptions())
        assertEquals("", bootPatchFlags(false, false, false, "", BootConfigOptions()))
    }

    @Test
    fun individualOptionsProduceTheirFlags() {
        assertEquals(" --no-install", BootConfigOptions(noInstall = true).commandOptions())
        assertEquals(" --no-preinit", BootConfigOptions(noPreinit = true).commandOptions())
        assertEquals(" --no-custom-rc", BootConfigOptions(noCustomRc = true).commandOptions())
        assertEquals(" --allow-shell", bootPatchFlags(true, false, false, "", BootConfigOptions()))
        assertEquals(" --enable-adbd", bootPatchFlags(false, true, false, "", BootConfigOptions()))
        assertEquals(" --backup", bootPatchFlags(false, false, true, "", BootConfigOptions()))
    }

    @Test
    fun flagsKeepTheirOrderAndConfigOnlySuppressesStockBackup() {
        val options = BootConfigOptions(
            noPreinit = true,
            noCustomRc = true,
            forcedFeatures = listOf("sulog=1", "kernel_umount=0"),
        )
        val flags = " --no-preinit --no-custom-rc --force-feature sulog=1 --force-feature kernel_umount=0" +
            " --block-module vr,mkp --allow-shell --enable-adbd"
        assertEquals(
            "$flags --backup",
            bootPatchFlags(true, true, true, "vr mkp,vr", options),
        )
        assertEquals(
            " --no-install$flags",
            bootPatchFlags(true, true, true, "vr mkp,vr", options.copy(noInstall = true)),
        )
    }

    @Test
    fun validatesForceFeatureNamesAndValues() {
        for (name in listOf(
            "su_compat", "kernel_umount", "sulog", "adb_root", "selinux_hide",
            "avc_spoof", "shell_su_adb_only", "uts_view", "mount_view_filter",
        )) {
            for (value in listOf(0, 1)) {
                val entry = "$name=$value"
                assertEquals(
                    " --force-feature $entry",
                    BootConfigOptions(forcedFeatures = listOf(entry)).commandOptions(),
                )
            }
        }
        for (invalid in listOf("sulog", "sulog=2", "sulog=01", "sulog=0=1", "sulog=1 ", "SULOG=0", "2=1", "unknown=0")) {
            assertNull(invalid, BootConfigOptions(forcedFeatures = listOf(invalid)).commandOptions())
        }
        val duplicate = BootConfigOptions(forcedFeatures = listOf("sulog=1", "sulog=0"))
        assertNull(duplicate.commandOptions())
        assertNull(bootPatchFlags(false, false, false, "", duplicate))
    }

    @Test
    fun splitsAndDeduplicatesBlockModules() {
        assertEquals("", normalizeBlockModules(" \t, \n,"))
        assertEquals("vr,mkp,oplus_secure_guard", normalizeBlockModules(" vr, mkp\tvr  oplus_secure_guard "))
    }

    @Test
    fun validatesBlockModuleNamesAndLengths() {
        assertEquals("a".repeat(64), normalizeBlockModules("a".repeat(64)))
        assertNull(normalizeBlockModules("a".repeat(65)))
        val maxLength = listOf("a".repeat(64), "b".repeat(64), "c".repeat(64), "d".repeat(60)).joinToString(",")
        assertEquals(255, maxLength.length)
        assertEquals(maxLength, normalizeBlockModules(maxLength))
        assertNull(normalizeBlockModules(maxLength + "d"))
        for (invalid in listOf("foo-bar", "foo.bar", "模块", "vr;mkp", "$(whoami)", "--backup")) {
            assertNull(invalid, normalizeBlockModules(invalid))
            assertNull(invalid, bootPatchFlags(false, false, false, invalid, BootConfigOptions()))
        }
    }
}
