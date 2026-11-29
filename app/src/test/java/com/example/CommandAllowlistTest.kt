package com.example

import com.example.core.model.StandbyBucket
import com.example.core.shizuku.CommandAllowlist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandAllowlistTest {

    @Test
    fun `valid package names pass validation`() {
        assertTrue(CommandAllowlist.isValidPackageName("com.whatsapp"))
        assertTrue(CommandAllowlist.isValidPackageName("org.mozilla.firefox_beta"))
        assertTrue(CommandAllowlist.isValidPackageName("moe.shizuku.privileged.api"))
    }

    @Test
    fun `malicious or malformed package names are rejected`() {
        assertFalse(CommandAllowlist.isValidPackageName("com.foo; rm -rf /"))
        assertFalse(CommandAllowlist.isValidPackageName("com.foo && id"))
        assertFalse(CommandAllowlist.isValidPackageName("singleword"))
        assertFalse(CommandAllowlist.isValidPackageName("123.invalid.pkg"))
        assertFalse(CommandAllowlist.isValidPackageName("com.foo\nid"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `art compile rejects injection in package name`() {
        CommandAllowlist.ShellOperation.ArtCompile("com.evil;id", "speed-profile").buildArgv()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `art compile rejects arbitrary compiler filter`() {
        CommandAllowlist.ShellOperation.ArtCompile("com.example.app", "malicious-mode").buildArgv()
    }

    @Test
    fun `defense in depth rejects arbitrary binaries and newlines`() {
        assertFalse(CommandAllowlist.validateArgvDefenseInDepth(arrayOf("sh", "-c", "id")))
        assertFalse(CommandAllowlist.validateArgvDefenseInDepth(arrayOf("su", "-c", "id")))
        assertFalse(CommandAllowlist.validateArgvDefenseInDepth(arrayOf("pm", "list\npackages")))
        assertTrue(CommandAllowlist.validateArgvDefenseInDepth(arrayOf("pm", "art", "cleanup")))
    }

    @Test
    fun `typed operations produce exact expected argv arrays`() {
        assertEquals(
            listOf("cmd", "package", "compile", "-m", "speed-profile", "-f", "com.example.app"),
            CommandAllowlist.ShellOperation.ArtCompile("com.example.app", "speed-profile", true).buildArgv()
        )
        assertEquals(
            listOf("pm", "suspend", "--user", "0", "com.example.app"),
            CommandAllowlist.ShellOperation.SuspendPackage("com.example.app", 0).buildArgv()
        )
        assertEquals(
            listOf("pm", "disable-user", "--user", "0", "com.example.app"),
            CommandAllowlist.ShellOperation.DisableUser("com.example.app", 0).buildArgv()
        )
        assertEquals(
            listOf("am", "set-standby-bucket", "--user", "0", "com.example.app", "rare"),
            CommandAllowlist.ShellOperation.SetStandbyBucket("com.example.app", StandbyBucket.RARE, 0).buildArgv()
        )
        assertEquals(
            listOf("dumpsys", "deviceidle", "force-idle"),
            CommandAllowlist.ShellOperation.DozeForceIdle(null).buildArgv()
        )
        assertEquals(
            listOf("dumpsys", "deviceidle", "unforce"),
            CommandAllowlist.ShellOperation.DozeUnforce.buildArgv()
        )
        assertEquals(
            listOf("dumpsys", "deviceidle", "whitelist", "+com.example.app"),
            CommandAllowlist.ShellOperation.DozeWhitelist("com.example.app", true).buildArgv()
        )
    }
}
