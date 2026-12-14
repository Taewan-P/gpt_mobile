@file:Suppress("UnstableApiUsage")

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import java.io.File
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import org.gradle.kotlin.dsl.aboutLibraries
import org.gradle.kotlin.dsl.configure

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.android.hilt)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.auto.license)
    kotlin(libs.plugins.kotlin.serialization.get().pluginId).version(libs.versions.kotlin)
}

val npuExpectedNames = setOf("libnpu_dispatch_google_tensor.so")
val npuRoot = rootProject.file("third_party/npu")
val localDebugNdkVersion = providers.fileContents(rootProject.layout.projectDirectory.file("local-debug-ndk-version.txt"))
    .asText.orNull?.trim()?.takeIf { it.isNotEmpty() }
val hasStagedNpuLibraries = npuExpectedNames.all { npuRoot.resolve("jni/arm64-v8a/$it").isFile }
val debugJniRoot = npuRoot.resolve("cache/debug-jni")
val useDebugDispatch = !hasStagedNpuLibraries && debugJniRoot.isDirectory

extensions.configure<ApplicationExtension> {
    namespace = "dev.chungjungsoo.gptmobile"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    ndkVersion = localDebugNdkVersion ?: "28.2.13676358"

    defaultConfig {
        applicationId = "dev.chungjungsoo.gptmobile"
        minSdk = 31
        targetSdk = 37
        versionCode = 26
        versionName = "0.10.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        // Hugging Face OAuth. Replace these after registering an HF OAuth app;
        // the gallery credentials cannot be reused.
        manifestPlaceholders["appAuthRedirectScheme"] =
            "REPLACE_WITH_YOUR_REDIRECT_SCHEME_IN_HUGGINGFACE_APP"
        buildConfigField(
            "String",
            "HF_OAUTH_CLIENT_ID",
            "\"REPLACE_WITH_YOUR_CLIENT_ID_IN_HUGGINGFACE_APP\""
        )
        buildConfigField(
            "String",
            "HF_OAUTH_REDIRECT_URI",
            "\"REPLACE_WITH_YOUR_REDIRECT_URI_IN_HUGGINGFACE_APP\""
        )
    }

    androidResources {
        generateLocaleConfig = true
    }

    lint {
        disable += "MissingTranslation"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo.include = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
        }
    }
    testOptions {
        unitTests.all {
            // A runTest hang fails that test. Any other hang hits the task timeout, and the last
            // "STARTED" line in the log names the test that never finished.
            it.systemProperty("kotlinx.coroutines.test.default_timeout", "30s")
            it.timeout.set(Duration.ofMinutes(6))
            it.testLogging {
                events("started", "failed", "skipped")
            }
        }
    }
    sourceSets.getByName("release").jniLibs.srcDir(npuRoot.resolve("jni"))
    sourceSets.getByName("debug").jniLibs.srcDir(if (useDebugDispatch) debugJniRoot else npuRoot.resolve("jni"))
    sourceSets.getByName("main").assets.srcDir(npuRoot.resolve("notices"))
}

extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        variant.androidTest?.sources?.assets?.addStaticSourceDirectory("$projectDir/schemas")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.viewmodel)
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    // SplashScreen
    implementation(libs.splashscreen)

    // DataStore
    implementation(libs.androidx.datastore)

    // Dependency Injection
    implementation(libs.hilt)
    implementation(libs.androidx.lifecycle.runtime.compose.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)

    // Ktor
    implementation(libs.ktor.content.negotiation)
    implementation(libs.ktor.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.logging)
    implementation(libs.ktor.serialization)
    implementation(libs.mcp.kotlin.sdk.client) {
        // The SDK bytecode targets Kotlin 2.1, but its 2.4 stdlib confuses Hilt's 2.3 metadata reader.
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
    }

    // OAuth browser flow
    implementation(libs.androidx.browser)
    implementation(libs.openid.appauth)

    // On-device LiteRT-LM serving
    implementation(libs.litertlm)

    // License page UI
    implementation(libs.auto.license.core)
    implementation(libs.auto.license.ui)

    // Markdown
    implementation(libs.markdown.renderer)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.markdown.renderer.code)

    // Navigation
    implementation(libs.hilt.navigation)
    implementation(libs.androidx.navigation)

    // Room
    implementation(libs.room)
    ksp(libs.room.compiler)
    implementation(libs.room.ktx)

    // Serialization
    implementation(libs.kotlin.serialization)

    // Test
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.room.testing)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}

aboutLibraries {
    // Do not let live GitHub license/funding lookups change the APK between builders.
    offlineMode.set(true)
    collect {
        configPath.set(project.layout.projectDirectory.dir("aboutlibraries"))
    }
    // Remove the "generated" timestamp to allow for reproducible builds
    export {
        excludeFields.add("generated")
    }
}

// Compile (about 3 min) + unit tests (6) + lint (8) stays under the CI job's 20-minute limit.
tasks.configureEach {
    if (name == "lintDebug") {
        timeout.set(Duration.ofMinutes(8))
    }
}

fun registerNpuVerification(taskName: String, jniRoot: File, manifest: String) = tasks.register(taskName) {
    val npuDirectory = jniRoot.resolve("arm64-v8a")
    val checksumManifest = npuRoot.resolve(manifest)
    doLast {
        check(checksumManifest.isFile) { "NPU checksum manifest is missing." }
        val checksums = groovy.json.JsonSlurper().parse(checksumManifest) as? Map<*, *>
        check(checksums?.keys == npuExpectedNames) { "Unexpected NPU checksum manifest: only the Tensor dispatch is supported." }
        checkNotNull(checksums)
        checksums.forEach { (rawName, rawExpected) ->
            val name = rawName.toString()
            check(name == File(name).name) { "Invalid NPU library name: $name" }
            val library = npuDirectory.resolve(name)
            check(library.isFile) {
                "NPU library $name is missing. See third_party/npu/README.md for staging instructions."
            }
            val digest = MessageDigest.getInstance("SHA-256")
            library.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = HexFormat.of().formatHex(digest.digest())
            check(actual == rawExpected.toString()) { "NPU library $name failed SHA-256 verification." }
        }
        val expected = checksums.keys.map { "arm64-v8a/$it" }.toSet()
        val actual = jniRoot.walkTopDown()
            .filter { it.isFile && it.extension == "so" }
            .map { it.relativeTo(jniRoot).invariantSeparatorsPath }
            .toSet()
        check(actual == expected) {
            "Unexpected NPU libraries: ${actual - expected}. Run python3 scripts/prepare_npu_runtime.py again."
        }
    }
}
val verifyNpuLibraries = registerNpuVerification("verifyNpuLibraries", npuRoot.resolve("jni"), "native-sha256.json")
val verifyDebugDispatch = registerNpuVerification("verifyDebugDispatch", debugJniRoot, "debug-apk-sha256.json")

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("NativeLibs")) {
        dependsOn(if (name.startsWith("mergeDebug") && useDebugDispatch) verifyDebugDispatch else verifyNpuLibraries)
    }
}
