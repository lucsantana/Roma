// Roma's desktop Nostr client: relay connections, geohash identities, location channels and geohash DMs,
// ported from Bitchat Android's Android-bound classes on top of the unchanged protocol code in :bitchat-core.
// No Compose here, so the whole client is tested on a plain JVM against a local fake relay.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(project(":bitchat-core"))
    implementation(libs.okhttp)
    implementation(libs.gson)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.test {
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
