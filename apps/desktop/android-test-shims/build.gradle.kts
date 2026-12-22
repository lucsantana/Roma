// Test-only stand-ins so upstream Bitchat unit tests written for Robolectric run unchanged on the desktop JVM:
// the runner becomes plain JUnit 4 and the "application" is a desktop android.content.Context.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(project(":android-shims"))
    api(libs.junit)
}
