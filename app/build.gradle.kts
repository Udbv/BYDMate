import com.bydmate.docs.GenerateInAppDocsTask
import java.io.File
import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.gradle.test-retry")
    id("org.jetbrains.kotlinx.kover")
    id("io.gitlab.arturbosch.detekt")
}

// Release signing is loaded from keystore.properties (gitignored, never in VCS).
// When the file is absent (CI, fresh clone), the release build is left unsigned.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) load(FileInputStream(keystorePropsFile))
}

android {
    namespace = "com.bydmate.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.bydmate.app"
        minSdk = 29
        // targetSdk 29 matches TripInfo — grants full legacy file access
        // on DiLink Android 12 (requestLegacyExternalStorage works).
        // targetSdk 30+ would break listFiles() on /storage/emulated/0/energydata/
        targetSdk = 29
        versionCode = 558
        versionName = "5.2.0-dev.2"   // development pre-release on upstream 5.1.0, above the stable 5.1.0; stable X.Y.Z only after a real-car test

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // DiLink is arm64-only; single ABI keeps sherpa-onnx native libs small. The AAOS
        // emulator testbed (dilink5-sim) is x86_64: `-Pbydmate.emulatorAbi=true` adds it to
        // debug builds (see buildTypes; never to releases, the APK grows by ~25 MB).
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Distribution flavors. `official` is the upstream app id. `waze` installs BESIDE it as a
    // separate app (own uid, data, services, helper daemon names) and self-updates from the
    // Udbv/BYDMate fork releases; the helper process name must stay under 15 characters.
    flavorDimensions += "dist"
    productFlavors {
        create("official") {
            dimension = "dist"
            isDefault = true
            buildConfigField("String", "UPDATE_REPO", "\"AndyShaman/BYDMate\"")
            buildConfigField("String", "DEFAULT_UPDATE_CHANNEL", "\"stable\"")
            buildConfigField("String", "HELPER_SERVICE", "\"bydmate_helper\"")
            buildConfigField("String", "HELPER_PROCESS", "\"bydmate_helper\"")
        }
        create("waze") {
            dimension = "dist"
            applicationIdSuffix = ".waze"
            buildConfigField("String", "UPDATE_REPO", "\"Udbv/BYDMate\"")
            // A -dev build is a test build: Development channel, and with it the dev defaults
            // (the full trip log and the trip journal sent to Telegram after every drive, ADAS
            // shadow mode). The stable build (versionName X.Y.Z, release-stable.yml) is clean:
            // Stable channel, all of those off until switched on in Settings.
            val devBuild = defaultConfig.versionName?.contains("-dev") == true
            buildConfigField("String", "DEFAULT_UPDATE_CHANNEL", if (devBuild) "\"dev\"" else "\"stable\"")
            buildConfigField("String", "HELPER_SERVICE", "\"bydmate_helper_waze\"")
            buildConfigField("String", "HELPER_PROCESS", "\"bydmate_waze\"")
        }
    }

    signingConfigs {
        // Resolve with java.io.File, never Gradle's file(): file() reads a Windows path such as
        // "D:/BYD/keys/bydmate-waze.jks" as a URL with scheme "D" and aborts the whole
        // configuration phase on Linux -- including tasks that sign nothing, so even
        // :app:testWazeDebugUnitTest cannot run under WSL or on a Linux checkout.
        val storeFileOrNull = keystoreProps.getProperty("storeFile")
            ?.let { File(it) }
            ?.takeIf { it.isFile }
        if (keystorePropsFile.exists() && storeFileOrNull == null) {
            // Loud on purpose: a release that quietly comes out unsigned will not install over
            // the copy already on the car, and the failure would only show up there.
            logger.warn(
                "keystore.properties points at ${keystoreProps.getProperty("storeFile")}, " +
                    "which is not a file here - release builds will be UNSIGNED"
            )
        }
        if (storeFileOrNull != null) {
            create("release") {
                storeFile = storeFileOrNull
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // Debug only, so scripts/preflight.sh can build the emulator APK and the release in
            // one gradle run without the release picking up the emulator ABI.
            if (project.findProperty("bydmate.emulatorAbi") == "true") ndk { abiFilters += "x86_64" }
        }
    }

    applicationVariants.all {
        val variant = this
        variant.outputs.all {
            val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            output.outputFileName = if (variant.flavorName == "waze") "BYDMate-Waze-v${variant.versionName}.apk" else "BYDMate-v${variant.versionName}.apk"
        }
    }

    lint {
        // Not targeting Google Play -- DiLink sideload only
        disable += "ExpiredTargetSdkVersion"
        // Pre-existing issues frozen at CI introduction; new issues still fail.
        baseline = file("lint-baseline.xml")
        // PR CI lints main sources only to stay within its time budget; the push run on develop
        // and main lints the tests as well.
        if (project.hasProperty("bydmate.lintMainOnly")) ignoreTestSources = true
    }

    sourceSets {
        // MigrationTestHelper (Robolectric) resolves schemas via merged variant
        // assets — not the "test" sourceSet. Both debug and release need them
        // so testDebugUnitTest AND testReleaseUnitTest can find Migration*Test
        // schemas. ~50KB extra in release APK is acceptable (sideload only).
        getByName("debug") {
            assets.srcDirs("$projectDir/schemas")
        }
        getByName("release") {
            assets.srcDirs("$projectDir/schemas")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // android.util.Log is unavailable in pure JVM unit tests without Robolectric.
            // returnDefaultValues = true makes all unmocked Android API methods return 0/null/false
            // instead of throwing RuntimeException — this keeps AutoserviceChargingDetector
            // testable without requiring Robolectric for every test class.
            isReturnDefaultValues = true
            all { test ->
                // The default 512m test-worker heap OOMs near the end of the 3.5k-test
                // Robolectric suite on RAM-constrained CI runners (TtsModelManagerTest OOM,
                // CI runs 2026-08-19/24); dev machines pass on GC luck. One worker → 2g is safe.
                test.maxHeapSize = "2g"
                // CI spreads the suite over parallel jobs: `-Pbydmate.testShard=2/3` runs every
                // test class whose name hashes to shard 2 of 3 (nested classes go with their
                // outer class), `-Pbydmate.testForks=2` runs it in two workers.
                (project.findProperty("bydmate.testForks") as String?)?.toInt()?.let { test.maxParallelForks = it }
                (project.findProperty("bydmate.testShard") as String?)?.let { spec ->
                    val (index, count) = spec.split('/').map(String::toInt)
                    test.exclude { element ->
                        val path = element.relativePath.pathString
                        !element.isDirectory && path.endsWith(".class") &&
                            Math.floorMod(path.substringBefore('$').removeSuffix(".class").hashCode(), count) != index - 1
                    }
                }
                // CI only: a failed test is rerun, but the run stays red even when the rerun
                // passes. The rerun is there to tell in the log a test that fails at random
                // (failed, then passed) from a real break (failed all 3 attempts); it no
                // longer hides the random one behind a green run.
                test.extensions.configure(org.gradle.testretry.TestRetryTaskExtension::class.java) {
                    if (System.getenv("CI") == "true") {
                        maxRetries.set(2)
                        maxFailures.set(10)
                        failOnPassedAfterRetry.set(true)
                    }
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // #65: the APK is downloaded over mobile data in the car. Stored uncompressed (the
        // default for minSdk 23+), the voice library alone was 22.4 MB of the 39 MB APK and the
        // dex 11.2 MB; deflated they are ~8 and ~5 MB. The cost is an extraction at install.
        jniLibs { useLegacyPackaging = true }
        dex { useLegacyPackaging = true }
        resources {
            // The BouncyCastle jars (and their transitive jspecify) each ship their own copy
            // of these entries; the packager refuses to merge duplicates and none of them are
            // of any use inside the APK. Everything under META-INF/versions is JPMS/OSGi
            // metadata that Android ignores outright.
            excludes += setOf(
                "META-INF/LICENSE.md",
                "META-INF/NOTICE.md",
                "META-INF/versions/**",
                // #65: BouncyCastle's post-quantum Picnic tables (1.2 MB); only the X.509
                // certificate builder is used, Picnic never.
                "org/bouncycastle/pqc/legacy/picnic/**",
            )
        }
    }
}

androidComponents {
    onVariants { variant ->
        val variantSlug = variant.name.replaceFirstChar { it.uppercase() }
        val taskProvider = tasks.register<GenerateInAppDocsTask>("generate${variantSlug}InAppDocs") {
            changelogRu.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
            changelogEn.set(rootProject.layout.projectDirectory.file("CHANGELOG.en.md"))
            guideRu.set(rootProject.layout.projectDirectory.file("README.md"))
            guideEn.set(rootProject.layout.projectDirectory.file("README.en.md"))
            failOnPrivateTerms.set(variant.buildType == "release")
            outputDir.set(layout.buildDirectory.dir("generated/assets/docs/${variant.name}"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            taskProvider,
            GenerateInAppDocsTask::outputDir,
        )
    }
}

// AC-12: a publishable release APK must be signed. Debug and CI builds are
// unaffected; explicit escape hatch for exotic cases.
gradle.taskGraph.whenReady {
    val wantsRelease = allTasks.any { it.name == "assembleRelease" || it.name == "bundleRelease" }
    if (wantsRelease && !keystorePropsFile.exists() && !project.hasProperty("allowUnsignedRelease")) {
        throw GradleException(
            "keystore.properties not found - release build would be UNSIGNED. " +
            "Add keystore.properties or pass -PallowUnsignedRelease."
        )
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Hidden BYD framework classes the push listeners subclass. compileOnly: the head unit
    // provides the real ones, and nothing from the stubs module may land in the APK.
    compileOnly(project(":bydauto-stubs"))

    // The push listener classes must load in unit tests; on the head unit the framework provides
    // them, so this is a test-runtime substitute, not a packaged dependency.
    testImplementation(project(":bydauto-stubs"))

    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Hilt
    implementation("com.google.dagger:hilt-android:2.53.1")
    ksp("com.google.dagger:hilt-compiler:2.53.1")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")

    // OkHttp
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // osmdroid (maps)
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.hilt:hilt-work:1.2.0")
    ksp("androidx.hilt:hilt-compiler:1.2.0")

    // Lifecycle
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")

    // JSON parsing
    implementation("org.json:json:20231013")

    // Sun/moon position calculation for time_of_day trigger
    implementation("org.shredzone.commons:commons-suncalc:3.7")

    // AppCompat (required for AppCompatDelegate.setApplicationLocales per-app language support)
    implementation("androidx.appcompat:appcompat:1.6.1")

    // X.509 self-signed certificate for the ADB TLS (STLS) handshake — the platform's
    // stripped com.android.org.bouncycastle has no certificate builder. The provider is
    // passed explicitly to the builders, never registered globally.
    implementation("org.bouncycastle:bcpkix-jdk18on:1.85")

    // Hidden-API bypass: allows in-process ServiceManager.getService() on Android 9+
    // to reach the helper binder without UnsatisfiedLinkError / NoSuchMethodError.
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")

    // Testing
    testImplementation("org.jetbrains.kotlin:kotlin-reflect:2.1.0")
    testImplementation("io.mockk:mockk:1.13.10")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("androidx.arch.core:core-testing:2.2.0")
    testImplementation("app.cash.turbine:turbine:1.0.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("io.kotest:kotest-property-jvm:6.2.5")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.1")
    androidTestImplementation("androidx.room:room-testing:2.6.1")

    // ADB-on-device for autoservice access (path H, read-only)
    // com.cgutman:adblib does not exist on MavenCentral (only com.tananaev:adblib does).
    // Task 4 will use a hand-rolled ADB client fallback.
    // implementation("com.cgutman:adblib:1.0.0")

    // Offline TTS: sherpa-onnx piper VITS. No Maven artifact exists — prebuilt AAR from
    // GitHub releases, onnxruntime statically linked (single libsherpa-onnx-jni.so, arm64).
    // STRICTLY >= 1.13.3: 1.13.2 crashed on int8 re-generation (k2-fsa/sherpa-onnx#3675).
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-1.13.3.aar"))
    // tar.bz2 unpack for downloaded piper voice archives
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Pure-Java QR code encoder for phone key-entry and setup links
    implementation("io.nayuki:qrcodegen:1.8.0")
}

// Coverage report only — no verification rule, nothing fails on a low number.
// Report: ./gradlew :app:koverHtmlReportDebug
kover {
    // Instrumenting every class slows the 8k-test run; coverage is a local report, so CI and a
    // `-Pbydmate.noCoverage` run skip the agent.
    if (System.getenv("CI") == "true" || project.hasProperty("bydmate.noCoverage")) {
        currentProject { instrumentation { disabledForAll.set(true) } }
    }
    reports {
        filters {
            excludes {
                classes(
                    // Hilt / Dagger generated
                    "*_Factory", "*_Factory\$*",
                    "*_HiltModules*",
                    "Hilt_*",
                    "*_MembersInjector",
                    "dagger.hilt.*",
                    "*_GeneratedInjector",
                    "*ComposableSingletons*",
                    // Room generated
                    "*_Impl",
                    "*BuildConfig*",
                )
                // Compose screens are not the coverage target
                packages("com.bydmate.app.ui")
            }
        }
    }
}

// Static analysis, report-only for existing code: everything currently flagged
// is frozen in config/detekt/baseline.xml, only NEW findings fail the build.
detekt {
    buildUponDefaultConfig = true
    config.setFrom("$rootDir/config/detekt/detekt.yml")
    baseline = file("$rootDir/config/detekt/baseline.xml")
    autoCorrect = false
}
