// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RomaDesktopTest {
    @Test fun ctrlDigitsFollowTheRailOrder() {
        assertEquals(RomaSection.CHATS, RomaSection.forShortcut(1))
        assertEquals(RomaSection.SETTINGS, RomaSection.forShortcut(5))
        assertNull(RomaSection.forShortcut(0))
        assertNull(RomaSection.forShortcut(6))
    }

    @Test fun everyStringExistsInBothLanguages() {
        assertEquals(RomaStrings.english.keys, RomaStrings.portuguese.keys)
        RomaSection.entries.forEach { assertTrue(it.titleKey, it.titleKey in RomaStrings.portuguese) }
        assertEquals("Ajustes", RomaStrings.portuguese["roma_tab_settings"])
    }
}
