// SPDX-License-Identifier: GPL-3.0-or-later
package org.robolectric.annotation

/** Robolectric's SDK and manifest selection; meaningless on the desktop JVM. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Config(val sdk: IntArray = [], val manifest: String = "") {
    companion object {
        const val NONE = "--none"
    }
}
