// Minimal stand-ins for the few Android types the shared Bitchat protocol code names.
// They keep upstream files byte-for-byte unchanged; anything needing a real Android service is not extracted.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }
