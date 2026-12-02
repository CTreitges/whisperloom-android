plugins {
    id("com.android.application")
    // Compose-Compiler-Plugin (Kotlin selbst kommt built-in mit AGP 9).
    id("org.jetbrains.kotlin.plugin.compose")
}

// Native-Build (whisper.cpp via CMake/NDK) nur, wenn whisperloom.skipNative NICHT gesetzt ist.
// Der aarch64-Dev-VPS hat kein NDK (gibt es nur fuer x86_64-Hosts) und setzt die Property in
// ~/.gradle/gradle.properties: Kotlin, Tests und ein APK ohne .so bauen trotzdem. CI (x86_64) baut komplett.
val skipNative = providers.gradleProperty("whisperloom.skipNative").isPresent

// Paket-ID: GitHub-/F-Droid-Builds bleiben com.chris.whisperloom (installierte Apps updaten weiter).
// Nur das Play-AAB heisst com.whisperloom — die CI setzt dafuer -Pwhisperloom.applicationId=com.whisperloom
// beim bundleRelease. namespace (R-/BuildConfig-Paket, Kotlin-Pakete) bleibt unveraendert.
val appId = providers.gradleProperty("whisperloom.applicationId").orNull ?: "com.chris.whisperloom"

// Flavor "simple" (WhisperLoom Simple, Konzept §11.1/§11.6): eigener Keystore, NIE der Release-Schluessel der
// Haupt-App. Fehlt er, bleibt das Simple-Release unsigniert — auch in der CI, solange das Secret fehlt.
val simpleKeystore: File = file(System.getenv("SIMPLE_KEYSTORE") ?: "keystore/whisperloom-simple.p12")
// Prototyp-Builds neben der installierten App (z. B. -Pwhisperloom.applicationId=com.chris.whisperloom.proto):
// eigener Launcher-Name (-Pwhisperloom.appLabel="WhisperLoom Proto") und Versions-Zusatz
// (-Pwhisperloom.versionSuffix=-proto). Ohne die Properties bleibt alles wie bisher.
// Nur fuer assembleDebug/assembleRelease gedacht: die Patchnotes-Tests vergleichen BuildConfig.VERSION_NAME
// exakt mit CHANGELOG-Kopf und Highlights, mit Suffix waeren sie rot (Review 3.9.5).
val appLabel = providers.gradleProperty("whisperloom.appLabel").orNull ?: "@string/app_name"
val versionSuffix = providers.gradleProperty("whisperloom.versionSuffix").orNull ?: ""

android {
    namespace = "com.chris.whisperloom"
    // Compose 1.12 (BOM 2026.08.00) verlangt compileSdk 37 + AGP >= 9.2.0:
    // https://developer.android.com/jetpack/androidx/releases/compose-ui#1.12.0-alpha01
    compileSdk = 37
    if (!skipNative) {
        // NDK r28c: 16-KB-Page-Alignment per Default, stable, AGP-9.x-Default (research/whisper-cpp.md §3.1)
        ndkVersion = "28.2.13676358"
    }

    defaultConfig {
        applicationId = appId
        minSdk = 26
        // targetSdk 36 (Android 16): Pflicht fuer NEUE Play-Store-Apps/-Updates seit 31.08.2026
        // (developer.android.com/google/play/requirements/target-sdk). API 35 wird fuer Neu-Uploads
        // nicht mehr akzeptiert. compileSdk 37 deckt das ab. Laufzeit-Verhalten von Android 16
        // (erzwungenes edge-to-edge — App nutzt enableEdgeToEdge — u.a.) am Geraet gegenpruefen.
        targetSdk = 36
        versionCode = 21
        versionName = "3.9.5$versionSuffix"
        manifestPlaceholders["appLabel"] = appLabel

        if (!skipNative) {
            externalNativeBuild {
                cmake {
                    cppFlags += "-std=c++17"
                    arguments += listOf(
                        "-DANDROID_STL=c++_static", // eine .so, kein libc++_shared.so
                        "-DANDROID_PLATFORM=android-26",
                    )
                    targets += "whisperloom"
                }
            }
            // Nur arm64: reale Zielgeraete. x86_64 nur fuer Emulator-Tests (CMake laesst dann GGML_CPU_ARM_ARCH weg).
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    if (!skipNative) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
        packaging {
            // unkomprimiert + zip-aligned (AGP >= 8.5.1) -> 16-KB-Page-Size-Geraete
            jniLibs {
                useLegacyPackaging = false
            }
        }
    }

    buildFeatures {
        compose = true
        // BuildConfig.VERSION_NAME fuer Home-Fusszeile und Ueber-Sheet (AGP 9: Default aus).
        buildConfig = true
    }

    // Lint-ERRORS brechen den Build (CI-Schritt "Unit-Tests + Lint" ist sonst nur scheinbar gruen);
    // Warnungen scheitern nie (Default), die Reports bleiben erhalten.
    lint {
        abortOnError = true
    }

    signingConfigs {
        create("release") {
            // Keystore + Passwort kommen aus Umgebungsvariablen (CI: aus GitHub-Secrets).
            // Kein Secret im Repo. Fehlt der Keystore lokal, bleibt release unsigniert.
            val ksPath = System.getenv("WHISPERLOOM_KEYSTORE") ?: "keystore/whisperloom-release.p12"
            val ks = file(ksPath)
            if (ks.exists()) {
                storeFile = ks
                storeType = "PKCS12"
                storePassword = System.getenv("WHISPERLOOM_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("WHISPERLOOM_KEY_ALIAS") ?: "whisperloom"
                keyPassword = System.getenv("WHISPERLOOM_KEY_PASSWORD")
                    ?: System.getenv("WHISPERLOOM_KEYSTORE_PASSWORD") ?: ""
            }
        }
        create("simple") {
            if (simpleKeystore.exists()) {
                storeFile = simpleKeystore
                storeType = "PKCS12"
                storePassword = System.getenv("SIMPLE_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("SIMPLE_KEY_ALIAS") ?: "simple"
                keyPassword = System.getenv("SIMPLE_KEY_PASSWORD")
                    ?: System.getenv("SIMPLE_KEYSTORE_PASSWORD") ?: ""
            }
        }
    }

    // Zwei Editionen (Konzept §11.1): "voll" = die bisherige App, unveraendert (Paket-ID aus der Property);
    // "simple" = WhisperLoom Simple mit FESTER Paket-ID, unabhaengig von whisperloom.applicationId, denn der
    // Paketname wird registriert und ist nach der ersten Installation nicht mehr aenderbar. Eigene
    // versionCode-Folge (eigenes Paket, eigene Signatur). Der Schnitt passiert in src/simple/AndroidManifest.xml.
    // Context7: Android Gradle Plugin (developer.android.com/build) — Product Flavors, Manifest-Merge.
    // Signatur je Flavor statt am Release-buildType: der buildType wuerde fuer beide Flavors gelten, simple braucht
    // aber einen eigenen Schluessel (E4) und bleibt ohne ihn unsigniert. Debug ist davon unberuehrt — der
    // debug-buildType hat seinen eigenen Debug-Schluessel, und der buildType geht vor dem Flavor.
    flavorDimensions += "edition"
    productFlavors {
        create("voll") {
            dimension = "edition"
            if (file(System.getenv("WHISPERLOOM_KEYSTORE") ?: "keystore/whisperloom-release.p12").exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("simple") {
            dimension = "edition"
            applicationId = "com.chris.whisperloom.simple"
            versionCode = 1
            versionName = "0.1.0"
            if (simpleKeystore.exists()) signingConfig = signingConfigs.getByName("simple")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            if (!skipNative) {
                // whisper.cpp PR #3913: AGP-Debug laesst den Native-Build unoptimiert -> Erkennung unbrauchbar langsam.
                externalNativeBuild {
                    cmake {
                        arguments += "-DCMAKE_BUILD_TYPE=Release"
                    }
                }
            }
        }
        release {
            // R8 (Full Mode = AGP-Default) + Resource-Shrinking: Compose/M3 ohne Shrinker = mehrere MB DEX.
            // Stacktraces entschluesseln: app/build/outputs/mapping/release/mapping.txt
            // https://developer.android.com/build/shrink-code
            isMinifyEnabled = true
            isShrinkResources = true
            // signingConfig steht am Flavor (siehe productFlavors), nicht hier.
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (!skipNative) {
                // .so bleibt gestrippt; Symboltabelle separat unter app/build/outputs/native-debug-symbols
                ndk {
                    debugSymbolLevel = "SYMBOL_TABLE"
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // kotlinOptions {} entfaellt: Built-in-Kotlin nimmt jvmTarget = targetCompatibility (17).
    // https://developer.android.com/build/migrate-to-built-in-kotlin

    testOptions {
        unitTests {
            // Pflicht fuer Robolectric (Themes, Strings, ui-test-manifest-Activity).
            isIncludeAndroidResources = true
        }
    }
}

// src/test sind die Tests der Haupt-App (voll): sie setzen deren Manifest, Application, Versionsnummer und
// Patchnotes voraus und laufen unter testVollDebugUnitTest. Unter simple laufen die Tests der Simple-APK
// (Paket com.chris.whisperloom.simple, src/testSimple) und der Paket-ID-Test. Der geteilte Code in src/main ist
// fuer beide Flavors derselbe Bytecode — seine Tests einmal (voll) zu fahren reicht.
tasks.withType<Test>().configureEach {
    if (name.startsWith("testSimple")) {
        filter {
            includeTestsMatching("com.chris.whisperloom.simple.*")
            includeTestsMatching("com.chris.whisperloom.ApplicationIdTest")
        }
    }
}

// ---- Patchnotes: CHANGELOG.md + Fastlane-Highlights als App-Assets ----
// Quellen bleiben im Repo-Root bzw. unter fastlane/; die Kopie landet unter
// app/build/generated/assets/copy<Variant>PatchnotesAssets/, nicht in src/main/assets.
// Fehlt eine Quelle, scheitert der Build (@InputFile/@InputDirectory) — gewollt.
// AGP-Variant-API: https://github.com/android/gradle-recipes/tree/agp-9.0/addGeneratedSourceFolder
abstract class CopyPatchnotesAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val changelog: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val highlightsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun copy() {
        // sync statt copy: geloeschte Highlight-Dateien verschwinden auch aus dem Output.
        fs.sync {
            into(outputDir)
            from(changelog) { into("patchnotes") }
            from(highlightsDir) {
                include("*.txt")
                into("patchnotes/highlights")
            }
        }
    }
}

// ---- Einzel-Build mit vorbelegten Einstellungen (PresetSeed) ----
// -Pwhisperloom.presetFile=/pfad/preset.json legt die Datei als Asset preset.json ins APK. Sie enthaelt
// API-Keys und liegt deshalb AUSSERHALB des Repos; ohne Property hat kein Build ein preset.json.
val presetFile: File? = providers.gradleProperty("whisperloom.presetFile").orNull?.let { file(it) }

abstract class CopyPresetAsset : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val preset: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun copy() {
        fs.sync {
            into(outputDir)
            from(preset) { rename { "preset.json" } }
        }
    }
}

androidComponents {
    onVariants { variant ->
        if (variant.flavorName == "simple") {
            // Keine Native-Bibliotheken in der Simple-APK (Konzept §11.1): weder whisper.cpp noch die .so aus
            // LiteRT-LM/Compose-Graphics — die Simple-Oberflaeche nutzt beides nicht. Der CMake-Build laeuft in der
            // CI zwar mit (AGP kennt kein Abschalten je Flavor), das Ergebnis landet aber nicht im Paket.
            variant.packaging.jniLibs.excludes.add("**/*.so")
        }
        if (presetFile != null) {
            val copyPreset = tasks.register<CopyPresetAsset>(
                "copy${variant.name.replaceFirstChar { it.uppercase() }}PresetAsset",
            ) {
                preset.set(presetFile)
            }
            variant.sources.assets?.addGeneratedSourceDirectory(copyPreset, CopyPresetAsset::outputDir)
        }
        val copyPatchnotes = tasks.register<CopyPatchnotesAssets>(
            "copy${variant.name.replaceFirstChar { it.uppercase() }}PatchnotesAssets",
        ) {
            // isolated-View statt rootProject: Configuration-Cache- und Isolated-Projects-tauglich.
            val root = isolated.rootProject.projectDirectory
            changelog.set(root.file("CHANGELOG.md"))
            // Nur de-DE: die App ist nur deutsch.
            highlightsDir.set(root.dir("fastlane/metadata/android/de-DE/changelogs"))
        }
        // Setzt outputDir und haengt die Task vor mergeAssets (auch fuer Robolectric-Unit-Tests).
        variant.sources.assets?.addGeneratedSourceDirectory(copyPatchnotes, CopyPatchnotesAssets::outputDir)
    }
}

dependencies {
    // Compose BOM 2026.08.00 -> ui 1.12.0, material3 1.4.0
    // https://developer.android.com/develop/ui/compose/bom/bom-mapping
    val composeBom = platform("androidx.compose:compose-bom:2026.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // setContent, BackHandler, enableEdgeToEdge — https://developer.android.com/jetpack/androidx/releases/activity
    implementation("androidx.activity:activity-compose:1.13.0")
    // collectAsStateWithLifecycle etc. — https://developer.android.com/jetpack/androidx/releases/lifecycle
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.work:work-runtime-ktx:2.11.2")

    // LiteRT-LM: lokales Textmodell (Gemma 4) fuer die Textverbesserung bei Offline-Erkennung.
    // Context7 (/google-ai-edge/litert-lm, getting_started.md) empfiehlt litertlm-android:latest.release
    // — hier bewusst fest gepinnt (reproduzierbar, F-Droid). 0.16.1 statt 0.17.x: 0.17 traegt Kotlin-Metadaten
    // 2.4 und zieht kotlin-stdlib 2.4, AGP 9.4 baut mit Kotlin 2.2.10. Gemma 4 laeuft seit <= 0.11; JVM-Smoketest
    // mit 0.16.1 und der gepinnten E2B-Datei bestanden. Transitiv: gson 2.13.2, kotlin-reflect 2.2.21, coroutines 1.9.0.
    // Keine Consumer-ProGuard-Regeln im AAR -> Keep-Regel in proguard-rules.pro (Issue #3739).
    // https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")

    // kotlinx-coroutines (StateFlow fuer ModelDownloads) kommt transitiv ueber Compose (core 1.9.0) —
    // bewusst nicht doppelt deklariert.
    // Bewusst NICHT: material-icons-core/-extended (35,7 MB AAR, von Google nicht mehr empfohlen),
    // navigation-compose (State-Navigation reicht fuer ~6 Screens). Icons als eigene res/drawable/ic_*.xml.

    // Nur Simple: WebSocket fuer die Echtzeit-Erkennung (Konzept §6, §7.1). Die Haupt-App bleibt ohne
    // HTTP-Bibliothek (api/Http.kt). Context7: OkHttp (square.github.io/okhttp) — newWebSocket/WebSocketListener,
    // MockWebServer mit WebSocket-Upgrade fuer die Tests. 4.12.0 = letzte 4.x (stabile API, minSdk 21).
    "simpleImplementation"("com.squareup.okhttp3:okhttp:4.12.0")
    "testSimpleImplementation"("com.squareup.okhttp3:mockwebserver:4.12.0")

    // Tests
    testImplementation("junit:junit:4.13.2")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // ComponentActivity fuer createComposeRule(): https://developer.android.com/develop/ui/compose/testing
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Robolectric 4.16.1: SDK 23–36; SDK 35 laeuft mit JDK 17 — https://github.com/robolectric/robolectric/releases
    testImplementation("org.robolectric:robolectric:4.16.1")
    // https://developer.android.com/jetpack/androidx/releases/test
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("androidx.work:work-testing:2.11.2")
}
