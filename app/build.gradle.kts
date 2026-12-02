plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// This QA identity is intentionally separate from any future production signing key.
// A QA build must not silently fall back to the runner's debug certificate.
val qaStorePath = System.getenv("OPEN_MUSIC_QA_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val qaPassword = System.getenv("OPEN_MUSIC_QA_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val qaSigningReady = qaStorePath != null && qaPassword != null
if (gradle.startParameter.taskNames.any {
        it.endsWith("assembleQa", ignoreCase = true) ||
            it.endsWith("assembleQaOptimized", ignoreCase = true)
    } && !qaSigningReady) {
    throw GradleException("QA signing is not configured; refusing an unsigned QA APK")
}
// Play upload key (docs/RELEASE_SIGNING.md). Only the release build type uses it.
// Without it the release AAB stays unsigned, and CI refuses to publish it.
val uploadStorePath = System.getenv("OPEN_MUSIC_UPLOAD_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val uploadPassword = System.getenv("OPEN_MUSIC_UPLOAD_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val uploadSigningReady = uploadStorePath != null && uploadPassword != null

// Version rule (docs/RELEASE_SIGNING.md): versionName has one source, gradle.properties;
// versionCode = committer time of HEAD in seconds since 2025-01-01T00:00:00Z.
// Same commit -> same code; every later commit -> a higher code.
val openMusicVersionName = providers.gradleProperty("openMusicVersionName").get()
val versionCodeEpochSeconds = 1_735_689_600L
fun versionCodeFor(commitEpochSeconds: Long): Int {
    val code = commitEpochSeconds - versionCodeEpochSeconds
    require(code in 1L..2_100_000_000L) { "versionCode $code is outside Play's 1..2100000000" }
    return code.toInt()
}
val headCommitEpochSeconds: Long? = runCatching {
    providers.exec { commandLine("git", "log", "-1", "--format=%ct") }
        .standardOutput.asText.get().trim().toLong()
}.getOrNull()
if (headCommitEpochSeconds == null && gradle.startParameter.taskNames.any {
        it.contains("Release", ignoreCase = true)
    }) {
    throw GradleException("No git commit time; refusing a release build without its versionCode")
}
val openMusicVersionCode = headCommitEpochSeconds?.let(::versionCodeFor) ?: 1
tasks.register("verifyVersionCodeRule") {
    group = "verification"
    description = "Checks the documented versionCode rule on fixed vectors."
    doLast {
        check(versionCodeFor(versionCodeEpochSeconds + 1) == 1)
        check(versionCodeFor(1_795_910_400L) == 60_220_800) // 2026-11-29T00:00:00Z
        check(versionCodeFor(1_795_910_401L) > versionCodeFor(1_795_910_400L))
        check(runCatching { versionCodeFor(versionCodeEpochSeconds) }.isFailure)
        check(runCatching { versionCodeFor(versionCodeEpochSeconds + 2_100_000_001L) }.isFailure)
        check(headCommitEpochSeconds == null || openMusicVersionCode == versionCodeFor(headCommitEpochSeconds))
        println("versionCode=$openMusicVersionCode versionName=$openMusicVersionName")
    }
}
android {
    namespace = "app.openmusic"
    compileSdk = 36

    defaultConfig {
        // Store identity (DECISIONS.md 2026-11-29); the Kotlin namespace stays app.openmusic.
        applicationId = "io.github.falker47.openmusic"
        minSdk = 26
        targetSdk = 36
        versionCode = openMusicVersionCode
        versionName = openMusicVersionName
        manifestPlaceholders["appLabel"] = "Open Music"
    }
    signingConfigs {
        if (qaSigningReady) {
            create("qa") {
                storeFile = file(qaStorePath!!)
                storePassword = qaPassword!!
                keyAlias = "openmusic-qa"
                keyPassword = qaPassword
            }
        }
        if (uploadSigningReady) {
            create("upload") {
                storeFile = file(uploadStorePath!!)
                storePassword = uploadPassword!!
                keyAlias = "openmusic-upload"
                keyPassword = uploadPassword
            }
        }
    }
    buildTypes {
        // Suffixes keep debug and QA installable next to the Play build.
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["appLabel"] = "Open Music Debug"
        }
        getByName("release") {
            signingConfig = if (uploadSigningReady) signingConfigs.getByName("upload") else null
            // Keep test builds unminified; optimize only the Play-targeted binary.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        create("qa") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".qa"
            versionNameSuffix = "-qa"
            manifestPlaceholders["appLabel"] = "Open Music QA"
            signingConfig = if (qaSigningReady) signingConfigs.getByName("qa") else null
            matchingFallbacks += listOf("debug")
        }
        // R8 test binary: same QA identity and certificate, release-like code.
        // Never sign this variant with a production key or upload it to Play.
        create("qaOptimized") {
            initWith(getByName("release"))
            applicationIdSuffix = ".qa"
            versionNameSuffix = "-qa"
            manifestPlaceholders["appLabel"] = "Open Music QA"
            signingConfig = if (qaSigningReady) signingConfigs.getByName("qa") else null
            matchingFallbacks += listOf("release")
        }
    }
    buildFeatures { compose = true }
    // Same languages as res/xml/locales_config.xml: libraries (Media3 notification,
    // Material) must not show a third language next to the app's English fallback.
    androidResources { localeFilters += listOf("en", "it") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
// bundletool from Google Maven (same version AGP 8.11.1 uses), pinned here so
// CI can inspect the exact AAB it built. Usage:
//   gradle -q :app:bundletool -PbundletoolOut=/abs/manifest.xml \
//       --args="dump manifest --bundle=/abs/app-release.aab"
val bundletoolCli by configurations.creating
tasks.register<JavaExec>("bundletool") {
    group = "verification"
    description = "Runs the pinned bundletool CLI; -PbundletoolOut redirects stdout to a file."
    classpath = bundletoolCli
    mainClass.set("com.android.tools.build.bundletool.BundleToolMain")
    val out = providers.gradleProperty("bundletoolOut")
    doFirst { out.orNull?.let { standardOutput = File(it).outputStream() } }
}
dependencies {
    bundletoolCli("com.android.tools.build:bundletool:1.18.1")
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
