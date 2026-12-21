// SPDX-License-Identifier: GPL-3.0-or-later
package org.robolectric

import org.junit.runners.BlockJUnit4ClassRunner

/** Upstream tests ask for Robolectric only to get Android stand-ins, which :android-shims already supplies. */
class RobolectricTestRunner(testClass: Class<*>) : BlockJUnit4ClassRunner(testClass)
