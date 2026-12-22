package com.revbackup.core

import com.revbackup.core.privilege.RootShell
import org.junit.Assert.assertEquals
import org.junit.Test

class RootManagerVersionTest {

    @Test
    fun parseRootManagerVersion_handlesKernelSuMagiskApatchAndBlank() {
        assertEquals("3.4.2", RootShell.parseRootManagerVersion("3.4.2:KernelSU"))
        assertEquals("3.4.2", RootShell.parseRootManagerVersion("ksud 3.4.2"))
        assertEquals("28.1", RootShell.parseRootManagerVersion("28.1:MAGISKSU"))
        assertEquals("28.1", RootShell.parseRootManagerVersion("28.1 (28100)"))
        assertEquals("10922", RootShell.parseRootManagerVersion("apd 10922"))
        assertEquals("1.0.5-next", RootShell.parseRootManagerVersion("v1.0.5-next"))
        assertEquals("1.0.5", RootShell.parseRootManagerVersion("v1.0.5"))
        assertEquals("", RootShell.parseRootManagerVersion(""))
        assertEquals("", RootShell.parseRootManagerVersion("   "))
        assertEquals("", RootShell.parseRootManagerVersion("KernelSU"))
    }
}
