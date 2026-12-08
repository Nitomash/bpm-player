package com.nitomash.bpmplayer.data.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SidecarReplacementTest {
    @Test
    fun `old sidecar is restored when publication fails`() {
        val steps = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            replaceSidecar(
                create = { steps += "create"; "tmp" },
                write = { steps += "write" },
                backup = { steps += "backup"; "old" },
                publish = { steps += "publish"; error("failed") },
                restore = { steps += "restore $it" },
                delete = { steps += "delete $it" },
            )
        }
        assertEquals(listOf("create", "write", "backup", "publish", "restore old", "delete tmp"), steps)
    }

    @Test
    fun `write failure leaves the old sidecar untouched`() {
        val steps = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            replaceSidecar(
                create = { "tmp" },
                write = { error("failed") },
                backup = { steps += "backup"; "old" },
                publish = { steps += "publish" },
                restore = { steps += "restore" },
                delete = { steps += "delete $it" },
            )
        }
        assertEquals(listOf("delete tmp"), steps)
    }

    @Test
    fun `successful publication removes backup only afterwards`() {
        val steps = mutableListOf<String>()
        replaceSidecar(
            create = { "tmp" }, write = { steps += "write" }, backup = { steps += "backup"; "old" },
            publish = { steps += "publish" }, restore = { steps += "restore" }, delete = { steps += "delete $it" },
        )
        assertEquals(listOf("write", "backup", "publish", "delete old"), steps)
    }
}
