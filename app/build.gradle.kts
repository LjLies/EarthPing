plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing (guide: LjLies/Android-Development). The keystore and its password never go
// in the repository: Gradle takes them from ~/.gradle/gradle.properties (releaseStoreFile,
// releaseStorePassword, optional releaseKeyAlias) or, on CI, from environment variables
// (RELEASE_STORE_FILE, RELEASE_STORE_PASSWORD, RELEASE_KEY_ALIAS). Without them, release builds
// come out unsigned.
fun signingSetting(property: String, variable: String): String? =
    (providers.gradleProperty(property).orNull ?: providers.environmentVariable(variable).orNull)
        ?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingSetting("releaseStoreFile", "RELEASE_STORE_FILE")
    ?.let { if (it.startsWith("~/")) System.getProperty("user.home") + it.substring(1) else it }

android {
    namespace = "io.github.ljlies.earthping"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.ljlies.earthping"
        minSdk = 26
        targetSdk = 35
        versionCode = 70004
        versionName = "0.7.0-beta4"
        // Only the app's own languages, so library texts match the rest of the app
        resourceConfigurations += listOf("en", "it", "es", "tr", "el", "in", "b+zh+Hant")
    }

    signingConfigs {
        // Debug builds are signed with the key in the repository, so debug APKs built anywhere (here,
        // on CI, on another machine) update each other. It's the standard throwaway debug key
        // (password "android"), not a secret.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = signingSetting("releaseStorePassword", "RELEASE_STORE_PASSWORD")
                keyAlias = signingSetting("releaseKeyAlias", "RELEASE_KEY_ALIAS") ?: "release"
                // PKCS12 keystores (keytool's default) use one password for the store and the key
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // The offline map is read in place with byte ranges, so it must be stored uncompressed (its
    // tiles are gzipped already). MapLibre's native libraries are kept compressed instead: they
    // would otherwise be stored uncompressed too, adding ~58 MB to the APK for all four ABIs.
    androidResources {
        noCompress += "pmtiles"
    }
    packaging {
        jniLibs.useLegacyPackaging = true
    }

    // F-Droid: no Google-encrypted dependency metadata blob in the APK signing block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
    }
    lint {
        abortOnError = false
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "1g" // The rendered screens fill the default 512 MB
                // -Pscreenshots=DIR renders the screens to PNGs (ScreenshotTest)
                providers.gradleProperty("screenshots").orNull?.let { test.systemProperty("screenshots", it) }
                providers.gradleProperty("robolectricRepoUrl").orNull?.let {
                    test.systemProperty("robolectric.dependency.repo.url", it)
                }
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Apache-2.0, except MapLibre (BSD-2-Clause). No Google Play Services anywhere.
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("com.google.android.material:material:1.12.0")
    // Offline vector map. 13.7.1 or later: reads byte ranges from APK assets
    // (earlier versions loaded the whole map for every tile and ran out of memory).
    // The OpenGL ES build: the default one draws with Vulkan and requires it, which older devices
    // (e.g. the Nexus 7) don't have.
    implementation("org.maplibre.gl:android-sdk-opengl:13.7.1")
    // WebSocket client for earthquake feeds (ShakePing, seismicportal.eu); MIT, with slf4j-api (MIT).
    // Plain JVM, so a desktop EarthPing could share the feed code. Chosen over OkHttp because it can
    // send a ping on demand, which the alarm-driven keepalive needs (FeedClient).
    implementation("org.java-websocket:Java-WebSocket:1.6.0")
    // UnifiedPush, so an earthquake server can wake the app through any distributor; Apache-2.0.
    // It decrypts the messages (RFC 8291) with Tink (Apache-2.0).
    implementation("org.unifiedpush.android:connector:3.3.6")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
// Each *Provider.kt declares a Kotlin object of the same name. Generate direct references
// so R8 can follow them without classpath scanning or reflection on the phone.
val providerFiles = fileTree("src/main/java/io/github/ljlies/earthping/provider") {
    include("*Provider.kt")
    exclude("Provider.kt")
}
val registryDir = layout.buildDirectory.dir("generated/earthping/providers")
val generateProviderRegistry by tasks.registering {
    inputs.files(providerFiles).withPathSensitivity(PathSensitivity.NAME_ONLY)
    outputs.dir(registryDir)
    doLast {
        val names = providerFiles.files.map { it.nameWithoutExtension }.sorted()
        val file = registryDir.get().file("ProviderRegistry.kt").asFile
        file.parentFile.mkdirs()
        file.writeText("""
            package io.github.ljlies.earthping.provider

            internal val bundledProviders = listOf<Provider>(${names.joinToString()})
        """.trimIndent())
    }
}
android.sourceSets["main"].java.srcDir(registryDir)
tasks.named("preBuild") { dependsOn(generateProviderRegistry) }
