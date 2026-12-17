// SPDX-License-Identifier: GPL-3.0-or-later
package kotlinx.parcelize

/** No-op on desktop; the Android build uses the real Parcelize compiler plugin. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class Parcelize

@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.SOURCE)
annotation class IgnoredOnParcel
