pluginManagement {
    repositories {
        // Prefer Google's Maven Central mirror. GitHub-hosted runners share egress
        // IPs that Sonatype rate-limits (HTTP 429). Gradle's plugin resolver turns
        // those transport failures into "Plugin was not found", so resolution must
        // not depend on repo.maven.apache.org for artifacts that the mirror has.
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
        mavenCentral {
            // Gradle 9.3+: if Central is disabled after 403/429, keep resolving from
            // earlier repos (mirror / Portal) instead of failing the whole build.
            allowInsecureContinueWhenDisabled.set(true)
        }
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
        mavenCentral {
            allowInsecureContinueWhenDisabled.set(true)
        }
    }
}

rootProject.name = "GPTMobile"
include(":app")
