pluginManagement {
    repositories {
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
        mavenCentral()
        gradlePluginPortal()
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
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "GPTMobile"
include(":app")
