// Roma desktop (Windows and Linux). Run scripts/prepare.py desktop and build from .build/desktop:
// the :bitchat-core sources are extracted there from the pinned Bitchat Android revision.
pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Compose Desktop needs a few AndroidX JVM artifacts that are only published on Google Maven.
        google {
            content {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.google\\..*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "roma-desktop"
include(":android-shims", ":android-test-shims", ":bitchat-core", ":nostr", ":app")
