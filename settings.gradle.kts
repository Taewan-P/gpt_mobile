pluginManagement {
    repositories {
        // Prefer Google's Maven Central mirror. GitHub-hosted runners share egress
        // IPs that Sonatype rate-limits (HTTP 429). Gradle's plugin resolver turns
        // those transport failures into "Plugin was not found", so resolution must
        // not depend on repo.maven.apache.org for artifacts that the mirror has.
        //
        // fdroidserver master allowlists this host (MR !1880, merged 2026-12-09).
        // The pinned CI release 2.4.6 does not; CI patches that install. Production
        // F-Droid that still runs 2.4.6 unmodified would reject this URL until it
        // upgrades — there is no other allowlisted Central mirror in 2.4.6.
        maven {
            name = "GoogleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
                // Google Maven does not publish the Hilt Gradle plugin.
                excludeGroup("com.google.dagger")
                excludeGroup("com.google.dagger.hilt.android")
            }
        }
        // Portal-only plugins (e.g. aboutlibraries) are not on the Central mirror.
        // Keep this before the Maven Central fallback: an HTTP 429 from Central is a
        // fatal transport error that would otherwise stop resolution before Portal.
        gradlePluginPortal()
        mavenCentral()
    }
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "com.google.dagger.hilt.android") {
                // The marker POM only points at this jar. Resolve the jar directly.
                val pluginVersion = requested.version ?: return@eachPlugin
                useModule("com.google.dagger:hilt-android-gradle-plugin:$pluginVersion")
            }
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven {
            name = "GoogleMavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        maven { url = uri("https://jitpack.io") }
        mavenCentral()
    }
}

rootProject.name = "GPTMobile"
include(":app")
