// Top-level build file where you can add configuration options common to all sub-projects/modules.
import org.gradle.api.artifacts.DependencyResolveDetails

// The buildscript block is compiled before the rest of this file, so the floor
// logic is repeated here. Keep it in sync with raiseSecurityFloor() below.
buildscript {
    fun versionBelow(requested: String, floor: String): Boolean {
        fun parts(version: String): List<Int> = version.substringBefore('-').split('.').map { token ->
            token.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
        val left = parts(requested)
        val right = parts(floor)
        val size = maxOf(left.size, right.size)
        for (index in 0 until size) {
            val difference = left.getOrElse(index) { 0 } - right.getOrElse(index) { 0 }
            if (difference != 0) {
                return difference < 0
            }
        }
        return false
    }

    fun DependencyResolveDetails.raiseToFloor(floor: String, reason: String) {
        val requestedVersion = requested.version ?: return
        if (versionBelow(requestedVersion, floor)) {
            useVersion(floor)
            because(reason)
        }
    }

    configurations.classpath {
        resolutionStrategy.eachDependency {
            val module = "${requested.group}:${requested.name}"
            val floor = when (module) {
                "org.apache.commons:commons-lang3" -> "3.20.0"
                "org.apache.httpcomponents:httpclient" -> "4.5.14"
                "org.bitbucket.b_c:jose4j" -> "0.9.6"
                "org.bouncycastle:bcpkix-jdk18on" -> "1.85"
                "org.bouncycastle:bcprov-jdk18on" -> "1.85.2"
                "org.bouncycastle:bcutil-jdk18on" -> "1.85"
                "org.jdom:jdom2" -> "2.0.6.1"
                else -> null
            }
            if (floor != null) {
                raiseToFloor(floor, "$module security floor")
            }
            val version = requested.version
            if (requested.group == "io.netty" && version != null && version.startsWith("4.1.")) {
                raiseToFloor(
                    "4.1.137.Final",
                    "Netty 4.1 versions before 4.1.137.Final contain multiple security vulnerabilities"
                )
            }
            if (requested.group == "io.netty" && version != null && version.startsWith("4.2.")) {
                raiseToFloor(
                    "4.2.17.Final",
                    "Netty 4.2 versions before 4.2.17.Final contain multiple security vulnerabilities"
                )
            }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.hilt) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.ksp) apply false
    alias(libs.plugins.kotlin.parcelize) apply false
    alias(libs.plugins.auto.license).version(libs.versions.autoLicense) apply false
    kotlin(libs.plugins.kotlin.serialization.get().pluginId).version(libs.versions.kotlin).apply(false)
}

allprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            raiseSecurityFloor(this)
        }
    }
}

/**
 * Raises a requested module to its patched release when the request is older.
 * A newer release is left alone, so the floor does not downgrade a later patch.
 */
private fun raiseSecurityFloor(details: DependencyResolveDetails) {
    val requested = details.requested
    val module = "${requested.group}:${requested.name}"
    val floor = when (module) {
        "org.apache.commons:commons-lang3" -> "3.20.0"
        "org.apache.httpcomponents:httpclient" -> "4.5.14"
        "org.bitbucket.b_c:jose4j" -> "0.9.6"
        "org.bouncycastle:bcpkix-jdk18on" -> "1.85"
        "org.bouncycastle:bcprov-jdk18on" -> "1.85.2"
        "org.bouncycastle:bcutil-jdk18on" -> "1.85"
        "org.jdom:jdom2" -> "2.0.6.1"
        else -> null
    }
    if (floor != null) {
        details.raiseToFloor(floor, "$module security floor")
    }
    val version = requested.version
    if (requested.group == "io.netty" && version != null && version.startsWith("4.1.")) {
        details.raiseToFloor(
            "4.1.137.Final",
            "Netty 4.1 versions before 4.1.137.Final contain multiple security vulnerabilities"
        )
    }
    if (requested.group == "io.netty" && version != null && version.startsWith("4.2.")) {
        details.raiseToFloor(
            "4.2.17.Final",
            "Netty 4.2 versions before 4.2.17.Final contain multiple security vulnerabilities"
        )
    }
}

private fun DependencyResolveDetails.raiseToFloor(floor: String, reason: String) {
    val requestedVersion = requested.version ?: return
    if (mavenVersionBelow(requestedVersion, floor)) {
        useVersion(floor)
        because(reason)
    }
}

private fun mavenVersionBelow(requested: String, floor: String): Boolean {
    fun parts(version: String): List<Int> = version.substringBefore('-').split('.').map { token ->
        token.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }

    val left = parts(requested)
    val right = parts(floor)
    val size = maxOf(left.size, right.size)
    for (index in 0 until size) {
        val difference = left.getOrElse(index) { 0 } - right.getOrElse(index) { 0 }
        if (difference != 0) {
            return difference < 0
        }
    }
    return false
}
