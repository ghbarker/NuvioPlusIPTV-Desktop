import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties

// Fails the build when one language defines the same text name in two files (e.g. Nuvio's strings.xml
// and our strings_livetv_*.xml). Compose resources don't catch this at build time; the app crashes when
// the screen that uses the text opens.
abstract class CheckDuplicateStringsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resourcesDir: DirectoryProperty

    @TaskAction
    fun check() {
        val namePattern = Regex("""<(?:string|plurals|string-array)\s+name="([^"]+)"""")
        val problems = mutableListOf<String>()
        resourcesDir.get().asFile.listFiles { file -> file.isDirectory && file.name.startsWith("values") }
            ?.sortedBy { it.name }
            ?.forEach { valuesDir ->
                val seen = linkedMapOf<String, MutableList<String>>()
                valuesDir.listFiles { file -> file.extension == "xml" }?.sortedBy { it.name }?.forEach { file ->
                    namePattern.findAll(file.readText()).forEach { match ->
                        seen.getOrPut(match.groupValues[1]) { mutableListOf() }.add(file.name)
                    }
                }
                seen.filterValues { it.size > 1 }.forEach { (name, files) ->
                    problems += "${valuesDir.name}: \"$name\" in ${files.joinToString(", ")}"
                }
            }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Duplicate text names (each must be in only one file per language):\n" +
                    problems.joinToString("\n")
            )
        }
    }
}

abstract class GenerateRuntimeConfigsTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Optional
    @get:InputFile
    abstract val localPropertiesFile: RegularFileProperty

    @get:Input
    abstract val appVersionName: Property<String>

    @get:Input
    abstract val appVersionCode: Property<Int>

    @get:Input
    abstract val supabaseUrl: Property<String>

    @get:Input
    abstract val supabaseAnonKey: Property<String>

    @get:Input
    abstract val supabaseFallbackUrl: Property<String>

    @get:Input
    abstract val sentryDsn: Property<String>

    @get:Input
    abstract val sentryEnvironment: Property<String>

    @get:Input
    abstract val tmdbApiKey: Property<String>

    @get:Input
    abstract val testBuild: Property<Boolean>

    @get:Input
    abstract val testerKey: Property<String>

    @get:Input
    abstract val appKey: Property<String>

    @get:Input
    abstract val googleDriveClientId: Property<String>

    @get:Input
    abstract val googleDriveClientSecret: Property<String>

    private fun escapeKotlin(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\$", "\\\$")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

    @TaskAction
    fun generate() {
        val props = Properties()
        localPropertiesFile.asFile.orNull?.takeIf { it.exists() }?.inputStream()?.use { props.load(it) }

        val outDir = outputDir.get().asFile
        outDir.resolve("com/nuvio/app/core/network").apply {
            mkdirs()
            resolve("SupabaseConfig.kt").writeText(
                """
                |package com.nuvio.app.core.network
                |
                |object SupabaseConfig {
                |    const val URL = "${supabaseUrl.get()}"
                |    const val ANON_KEY = "${supabaseAnonKey.get()}"
                |    const val FALLBACK_URL = "${supabaseFallbackUrl.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/core/diagnostics").apply {
            mkdirs()
            resolve("SentryConfig.kt").writeText(
                """
                |package com.nuvio.app.core.diagnostics
                |
                |object SentryConfig {
                |    const val DSN = "${sentryDsn.get()}"
                |    const val ENVIRONMENT = "${sentryEnvironment.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/tmdb").apply {
            mkdirs()
            resolve("TmdbConfig.kt").writeText(
                """
                |package com.nuvio.app.features.tmdb
                |
                |object TmdbConfig {
                |    const val API_KEY = "${tmdbApiKey.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/trakt").apply {
            mkdirs()
            resolve("TraktConfig.kt").writeText(
                """
                |package com.nuvio.app.features.trakt
                |
                |object TraktConfig {
                |    const val CLIENT_ID = "${props.getProperty("TRAKT_CLIENT_ID", "")}"
                |    const val CLIENT_SECRET = "${props.getProperty("TRAKT_CLIENT_SECRET", "")}"
                |    const val REDIRECT_URI = "${props.getProperty("TRAKT_REDIRECT_URI", "http://localhost:8765/trakt")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/simkl").apply {
            mkdirs()
            resolve("SimklConfig.kt").writeText(
                """
                |package com.nuvio.app.features.simkl
                |
                |object SimklConfig {
                |    const val CLIENT_ID = "${props.getProperty("SIMKL_CLIENT_ID", "")}"
                |    const val REDIRECT_URI = "${props.getProperty("SIMKL_REDIRECT_URI", "nuvio://auth/simkl")}"
                |    const val APP_NAME = "${props.getProperty("SIMKL_APP_NAME", "nuvio")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/mdblist").apply {
            mkdirs()
            resolve("MdbListConfig.kt").writeText(
                """
                |package com.nuvio.app.features.mdblist
                |
                |object MdbListConfig {
                |    const val CLIENT_ID = "${props.getProperty("MDBLIST_CLIENT_ID", "")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/player/skip").apply {
            mkdirs()
            resolve("IntroDbConfig.kt").writeText(
                """
                |package com.nuvio.app.features.player.skip
                |
                |object IntroDbConfig {
                |    const val URL = "${props.getProperty("INTRODB_API_URL", "")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/details").apply {
            mkdirs()
            resolve("ImdbEpisodeRatingsConfig.kt").writeText(
                """
                |package com.nuvio.app.features.details
                |
                |object ImdbEpisodeRatingsConfig {
                |    const val IMDB_RATINGS_API_BASE_URL = "${props.getProperty("IMDB_RATINGS_API_BASE_URL", "")}"
                |    const val IMDB_TAPFRAME_API_BASE_URL = "${props.getProperty("IMDB_TAPFRAME_API_BASE_URL", "")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/debrid").apply {
            mkdirs()
            resolve("PremiumizeConfig.kt").writeText(
                """
                |package com.nuvio.app.features.debrid
                |
                |object PremiumizeConfig {
                |    const val CLIENT_ID = "${props.getProperty("PREMIUMIZE_CLIENT_ID", "")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/livetv/sync").apply {
            mkdirs()
            resolve("LiveTvDriveConfig.kt").writeText(
                """
                |package com.nuvio.app.features.livetv.sync
                |
                |object LiveTvDriveConfig {
                |    const val CLIENT_ID = "${escapeKotlin(googleDriveClientId.get())}"
                |    const val CLIENT_SECRET = "${escapeKotlin(googleDriveClientSecret.get())}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/core/build").apply {
            mkdirs()
            resolve("AppVersionConfig.kt").writeText(
                """
                |package com.nuvio.app.core.build
                |
                |object AppVersionConfig {
                |    const val VERSION_NAME = "${appVersionName.get()}"
                |    const val VERSION_CODE = ${appVersionCode.get()}
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/updater").apply {
            mkdirs()
            resolve("UpdateConfig.kt").writeText(
                """
                |package com.nuvio.app.features.updater
                |
                |object UpdateConfig {
                |    const val IS_TEST_BUILD = ${testBuild.get()}
                |    const val TEST_UPDATES_URL = "https://livetv-cloud.nuvioplusiptv.workers.dev"
                |    const val TESTER_KEY = "${testerKey.get()}"
                |    const val APP_KEY = "${appKey.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/settings").apply {
            mkdirs()
            resolve("CommunityConfig.kt").writeText(
                """
                |package com.nuvio.app.features.settings
                |
                |object CommunityConfig {
                |    const val CONTRIBUTIONS_URL = "${props.getProperty("CONTRIBUTIONS_URL", "")}"
                |    const val SUPPORTERS_WALL_URL = "${props.getProperty("SUPPORTERS_WALL_URL", "https://nuvio.tv/api/supporters/wall")}"
                |    const val DONATIONS_BASE_URL = "${props.getProperty("DONATIONS_BASE_URL", "")}"
                |    const val DONATIONS_DONATE_URL = "${props.getProperty("DONATIONS_DONATE_URL", "")}"
                |}
                """.trimMargin()
            )
        }
    }
}

fun readXcconfigValue(file: File, key: String): String? {
    if (!file.exists()) return null
    return file.readLines()
        .asSequence()
        .map(String::trim)
        .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
        .map { line ->
            val separatorIndex = line.indexOf('=')
            line.substring(0, separatorIndex).trim() to line.substring(separatorIndex + 1).trim()
        }
        .firstOrNull { (entryKey, _) -> entryKey == key }
        ?.second
}

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
}

val supabaseProps = Properties().apply {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) propsFile.inputStream().use { load(it) }
}
// Host-specific packaging inspired by tacodong/NuvioPlusIPTV-Desktop and NuvioMedia/NuvioDesktop.
// See docs/desktop-credits.md for sources. No branch merging or publishing is part of this build.
val desktopHost = System.getProperty("os.name").lowercase()
val desktopEnabled = providers.gradleProperty("nuvio.windows").orNull == "true" ||
    providers.gradleProperty("nuvio.desktop").orNull == "true"
val windowsDesktopEnabled = desktopEnabled && desktopHost.startsWith("windows")
val windowsVersion = "1.1.25"
val appVersionConfigFile = rootProject.file("iosApp/Configuration/Version.xcconfig")
val releaseAppVersionName = providers.gradleProperty("nuvio.app.versionName").orNull
    ?: readXcconfigValue(appVersionConfigFile, "MARKETING_VERSION")
    ?: error("MARKETING_VERSION is missing from ${appVersionConfigFile.path}")
// Android version code = Nuvio's build number x 100 + this app's own release number (0 to 99), so builds
// made between Nuvio releases always count as newer and Android accepts them as updates.
// -Pnuvio.app.versionCode sets the whole number; without it the release number is 0.
val releaseAppVersionCode = providers.gradleProperty("nuvio.app.versionCode").orNull?.toIntOrNull()
    ?: readXcconfigValue(appVersionConfigFile, "CURRENT_PROJECT_VERSION")
        ?.toIntOrNull()
        ?.let { it * 100 }
    ?: error("CURRENT_PROJECT_VERSION is missing or invalid in ${appVersionConfigFile.path}")
val iosDistribution = (
    providers.gradleProperty("nuvio.ios.distribution").orNull
        ?: System.getenv("NUVIO_IOS_DISTRIBUTION")
        ?: supabaseProps.getProperty("NUVIO_IOS_DISTRIBUTION")
        ?: "appstore"
    ).trim().lowercase()
require(iosDistribution == "appstore" || iosDistribution == "full") {
    "NUVIO_IOS_DISTRIBUTION must be 'appstore' or 'full'."
}
val iosDistributionSourceDir = if (iosDistribution == "full") {
    "src/iosFull/kotlin"
} else {
    "src/iosAppStore/kotlin"
}
val iosFrameworkBundleId = "com.nuvio.media"
val nuvioEngineAppleFramework = rootProject.file("../nuvio-engine/platform/apple/NuvioEngine.xcframework")
val nuvioUsenetAppleFramework = rootProject.file("../nuvio-usenet-engine/build/ios/NuvioUsenet.xcframework")
val fullCommonSourceDir = project.file("src/fullCommonMain/kotlin")
val generatedRuntimeConfigDir = layout.buildDirectory.dir("generated/runtime-config/kotlin")
val requestedGradleTasks = gradle.startParameter.taskNames.map { taskName ->
    taskName.substringAfterLast(':').lowercase()
}
val requestedAndroidDistributions = requestedGradleTasks.mapNotNull { taskName ->
    when {
        "playstore" in taskName -> "playstore"
        "full" in taskName -> "full"
        else -> null
    }
}.toSet()
require(requestedAndroidDistributions.size <= 1) {
    "Build Android full and playstore distributions separately, or set -Pnuvio.android.distribution=full|playstore."
}
val configuredAndroidDistribution = providers.gradleProperty("nuvio.android.distribution").orNull
    ?: supabaseProps.getProperty("NUVIO_ANDROID_DISTRIBUTION")
val isAmbiguousAndroidPackageTask = requestedGradleTasks.any { taskName ->
    taskName == "build" ||
        taskName.startsWith("assemble") ||
        taskName.startsWith("bundle")
} && requestedAndroidDistributions.isEmpty()
require(configuredAndroidDistribution != null || !isAmbiguousAndroidPackageTask) {
    "Set -Pnuvio.android.distribution=full|playstore for aggregate Android assemble/bundle tasks."
}
val androidDistribution = (
    configuredAndroidDistribution
        ?: requestedAndroidDistributions.singleOrNull()
        ?: "playstore"
    ).trim().lowercase()
require(androidDistribution == "playstore" || androidDistribution == "full") {
    "nuvio.android.distribution must be 'playstore' or 'full'."
}
val androidDistributionSourceDir = if (androidDistribution == "full") {
    "src/androidFull/kotlin"
} else {
    "src/androidPlaystore/kotlin"
}
val runtimeLocalProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

fun runtimeConfigValue(key: String, fallback: String = ""): String =
    runtimeLocalProperties.getProperty(key)?.trim()?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable(key).orNull?.trim()?.takeIf { it.isNotBlank() }
        ?: fallback

fun runtimeConfigBoolean(key: String, default: Boolean): Boolean =
    when (runtimeConfigValue(key).lowercase()) {
        "1", "true", "yes", "y", "on" -> true
        "0", "false", "no", "n", "off" -> false
        else -> default
    }

val generateRuntimeConfigs = tasks.register<GenerateRuntimeConfigsTask>("generateRuntimeConfigs") {
    outputDir.set(generatedRuntimeConfigDir)
    localPropertiesFile.set(rootProject.layout.projectDirectory.file("local.properties"))
    appVersionName.set(if (desktopEnabled) windowsVersion else releaseAppVersionName)
    appVersionCode.set(releaseAppVersionCode)
    supabaseUrl.set(runtimeConfigValue("NUVIO_SUPABASE_URL"))
    supabaseAnonKey.set(runtimeConfigValue("NUVIO_SUPABASE_ANON_KEY"))
    supabaseFallbackUrl.set(runtimeConfigValue("NUVIO_SUPABASE_FALLBACK_URL"))
    sentryDsn.set(runtimeConfigValue("SENTRY_DSN"))
    tmdbApiKey.set(runtimeConfigValue("TMDB_API_KEY"))
    // Test builds (-Pnuvio.app.testBuild=true) update themselves from the private test service; the key is
    // only ever put into a test build.
    val isTestBuild = providers.gradleProperty("nuvio.app.testBuild").orNull == "true"
    testBuild.set(isTestBuild)
    testerKey.set(if (isTestBuild) runtimeConfigValue("LIVETV_TESTER_KEY") else "")
    // Our own builds carry the app key (secret LIVETV_APP_KEY) for cloud sync and the sports files.
    appKey.set(runtimeConfigValue("LIVETV_APP_KEY"))
    googleDriveClientId.set(runtimeConfigValue("GOOGLE_DRIVE_CLIENT_ID"))
    googleDriveClientSecret.set(runtimeConfigValue("GOOGLE_DRIVE_CLIENT_SECRET"))
    sentryEnvironment.set(
        when {
            requestedGradleTasks.any { "benchmark" in it } -> "benchmark"
            requestedGradleTasks.any { "debug" in it } -> "debug"
            else -> "production"
        }
    )
}

val checkDuplicateStrings = tasks.register<CheckDuplicateStringsTask>("checkDuplicateStrings") {
    resourcesDir.set(layout.projectDirectory.dir("src/commonMain/composeResources"))
}

tasks.withType<KotlinCompilationTask<*>>().configureEach {
    dependsOn(generateRuntimeConfigs)
    dependsOn(checkDuplicateStrings)
}

abstract class DownloadUsenetEngineTask : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun download() {
        val binary = outputFile.get().asFile
        binary.parentFile.mkdirs()
        val partial = File(binary.path + ".part")
        val source = URI(url.get())
        try {
            source.toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }.getInputStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(partial.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == sha256.get()) { "Checksum mismatch for $source" }
            partial.setExecutable(true, false)
            Files.move(partial.toPath(), binary.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
    }
}

abstract class DownloadAudioSyncRuntimeTask : DefaultTask() {
    @get:Input
    abstract val version: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:Input
    abstract val fileName: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun download() {
        val aar = outputFile.get().asFile
        aar.parentFile.mkdirs()
        val partial = File(aar.path + ".part")
        val url = URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v${version.get()}/${fileName.get()}")
        try {
            url.toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }.getInputStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(partial.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == sha256.get()) { "Checksum mismatch for $url" }
            Files.move(partial.toPath(), aar.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
    }
}

// Same pinned speech runtime as NuvioTV. Download only during a build, never at
// configuration time, and verify the upstream release before adding it to the classpath.
val sherpaOnnxVersion = "1.13.8"
val sherpaOnnxSha256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
val sherpaOnnxAar = layout.buildDirectory.file("audio-sync/sherpa-onnx-$sherpaOnnxVersion.aar")
val downloadAudioSyncRuntime = tasks.register<DownloadAudioSyncRuntimeTask>("downloadAudioSyncRuntime") {
    version.set(sherpaOnnxVersion)
    fileName.set("sherpa-onnx-$sherpaOnnxVersion.aar")
    sha256.set(sherpaOnnxSha256)
    outputFile.set(sherpaOnnxAar)
}

if (windowsDesktopEnabled) {
    check(System.getProperty("os.name").startsWith("Windows", ignoreCase = true) &&
        System.getProperty("os.arch") == "amd64") { "Nuvio + IPTV Windows builds require an x64 Windows host." }
}

if (desktopEnabled && !windowsDesktopEnabled) {
    require(providers.gradleProperty("nuvio.windows").orNull != "true") { "Use -Pnuvio.desktop=true on Linux and macOS" }
    require(desktopHost.startsWith("mac") || (desktopHost.startsWith("linux") && System.getProperty("os.arch") == "amd64"))
}
val desktopAudioSyncRuntime = if (desktopEnabled) {
    mapOf(
        "sherpa-onnx-jvm-$sherpaOnnxVersion.jar" to "77b7b047fade4eadada96b568eb92615049aaf1dc317c7244e46c1ea38b9a63b",
        when {
            windowsDesktopEnabled -> "sherpa-onnx-native-lib-win-x64-$sherpaOnnxVersion.jar" to "33fbdbd5410e9ba9bdda94aa164ec8f7825bb49246420d8ce9bdd88219d97039"
            desktopHost.startsWith("linux") -> "sherpa-onnx-native-lib-linux-x64-$sherpaOnnxVersion.jar" to "30c93b59381113f9c20aedbbf9fc1ad399158f6bc03dddc0f8934a6e28e069ba"
            System.getProperty("os.arch") == "aarch64" -> "sherpa-onnx-native-lib-osx-aarch64-$sherpaOnnxVersion.jar" to "42e272180c8836127f024f3335d7afcdfb30fe0164b78330d5d449034e34ce34"
            else -> "sherpa-onnx-native-lib-osx-x64-$sherpaOnnxVersion.jar" to "9190c28951d85efdbd376bae6b6dff12993311ad605945289e8459bf9c886a96"
        },
    ).map { (name, checksum) ->
        tasks.register<DownloadAudioSyncRuntimeTask>("downloadDesktopAudioSyncRuntime-${name.removeSuffix(".jar")}") {
            version.set(sherpaOnnxVersion)
            sha256.set(checksum)
            fileName.set(name)
            outputFile.set(layout.buildDirectory.file("audio-sync/desktop/$name"))
        }
    }
} else emptyList()

kotlin {
    if (desktopEnabled) {
        jvm("desktop") {
            compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
        }
    }
    android {
        namespace = "com.nuvio.app"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        androidResources.enable = true
        withHostTest { isIncludeAndroidResources = true }

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    val iosTargets = listOf(
        iosArm64(),
        iosSimulatorArm64()
    )

    iosTargets.forEach { iosTarget ->
        val nuvioEngineSlice = if (iosTarget.name == "iosArm64") {
            "ios-arm64"
        } else {
            "ios-arm64_x86_64-simulator"
        }
        val nuvioEngineSliceDirectory = nuvioEngineAppleFramework.resolve(nuvioEngineSlice)
        val nuvioUsenetSliceDirectory = nuvioUsenetAppleFramework.resolve(nuvioEngineSlice)
        iosTarget.compilations.getByName("main") {
            cinterops {
                create("commoncrypto") {
                    defFile(project.file("src/nativeInterop/cinterop/commoncrypto.def"))
                    compilerOpts("-I${project.projectDir}/src/nativeInterop/cinterop")
                }
                create("appicon") {
                    defFile(project.file("src/nativeInterop/cinterop/appicon.def"))
                    compilerOpts("-I${project.projectDir}/src/nativeInterop/cinterop")
                }
                if (iosDistribution == "full") {
                    check(nuvioEngineSliceDirectory.resolve("libCNuvioEngine.a").isFile) {
                        "Build the local Nuvio Engine Apple XCFramework before compiling iOS Full."
                    }
                    create("nuvioengine") {
                        defFile(project.file("src/nativeInterop/cinterop/nuvioengine.def"))
                        compilerOpts("-I${nuvioEngineSliceDirectory.resolve("Headers").absolutePath}")
                        extraOpts("-libraryPath", nuvioEngineSliceDirectory.absolutePath)
                    }
                    check(nuvioUsenetSliceDirectory.resolve("libnuvio_usenet.a").isFile) {
                        "Run scripts/prepare-ios-dependencies.sh for the Usenet engine XCFramework before compiling iOS Full."
                    }
                    create("nuviousenet") {
                        defFile(project.file("src/nativeInterop/cinterop/nuviousenet.def"))
                        compilerOpts("-I${nuvioUsenetSliceDirectory.resolve("Headers").absolutePath}")
                        extraOpts("-libraryPath", nuvioUsenetSliceDirectory.absolutePath)
                    }
                }
                configureEach {
                    extraOpts("-Xccall-mode", "direct")
                }
            }

            if (iosDistribution == "full") {
                defaultSourceSet.kotlin.srcDir(fullCommonSourceDir)
            }
            defaultSourceSet.kotlin.srcDir(project.file(iosDistributionSourceDir))
            defaultSourceSet.dependencies {
                implementation(libs.ktor.client.darwin)
                if (iosDistribution == "full") {
                    implementation(libs.quickjs.kt)
                    implementation(libs.ksoup)
                }
            }
        }

        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            freeCompilerArgs += listOf("-Xbinary=bundleId=$iosFrameworkBundleId")
            if (iosDistribution == "full") {
                linkerOpts(
                    "-lc++",
                    "-lresolv",
                    "-framework", "Security",
                    "-framework", "SystemConfiguration",
                    "-framework", "CoreFoundation",
                )
            }
        }

        if (iosTarget.name == "iosSimulatorArm64") {
            val testEntitlements = project.file("src/iosTest/resources/keychain-test.entitlements")
            iosTarget.binaries.withType<TestExecutable>().configureEach {
                linkerOpts("-sectcreate", "__TEXT", "__entitlements", testEntitlements.absolutePath)
                if (iosDistribution == "full") {
                    linkerOpts("-framework", "Security", "-framework", "SystemConfiguration")
                }
                linkTaskProvider.configure { inputs.file(testEntitlements) }
            }
        }
    }

    sourceSets {
        val commonMain by getting {
            kotlin.srcDir(generatedRuntimeConfigDir)
        }
        if (desktopEnabled) {
            named("desktopTest") {
                dependencies { implementation("com.squareup.okhttp3:mockwebserver:5.3.2") }
            }
            named("desktopMain") {
                kotlin.srcDir(fullCommonSourceDir)
                kotlin.srcDir("src/jvmStoresMain/kotlin")
                kotlin.srcDir("src/windowsDesktopMain/kotlin")
                dependencies {
                    implementation(compose.desktop.currentOs)
                    implementation(project(":vpn-core"))
                    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:${libs.versions.kotlinx.coroutines.get()}")
                    implementation("com.google.re2j:re2j:1.8")
                    implementation("com.google.zxing:core:3.5.3")
                    implementation("io.ktor:ktor-client-cio:${libs.versions.ktor.get()}")
                    implementation(libs.ktor.client.okhttp)
                    implementation("com.squareup.okhttp3:okhttp:4.12.0")
                    implementation("com.google.code.gson:gson:2.11.0")
                    implementation(libs.quickjs.kt)
                    implementation(libs.ksoup)
                    implementation("io.sentry:sentry:8.52.0")
                    implementation("net.java.dev.jna:jna-platform:5.19.1")
                    implementation("com.github.hypfvieh:dbus-java-core:5.2.2")
                    implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2")
                    implementation(libs.smbj)
                    implementation("org.xerial:sqlite-jdbc:3.53.2.0")
                    implementation(files("libs/nuvio-engine-jvm-0.1.9.jar"))
                    implementation(files(desktopAudioSyncRuntime.map { it.flatMap { task -> task.outputFile } }))
                }
            }
        }
        androidMain {
            kotlin.srcDir("src/jvmStoresMain/kotlin")
            kotlin.srcDir(project.file(androidDistributionSourceDir))
            if (androidDistribution == "full") {
                kotlin.srcDir(fullCommonSourceDir)
            }

            dependencies {
                implementation(project(":vpn-android"))
                implementation(project(":vpn-core"))
                // Live TV: watching the TVs' recordings on a network folder (NAS / shared folder on a computer)
                implementation(libs.smbj)
                implementation(files(sherpaOnnxAar).builtBy(downloadAudioSyncRuntime))
                implementation(libs.compose.uiToolingPreview)
                implementation(libs.androidx.appcompat)
                implementation(libs.androidx.activity.compose)
                implementation(libs.androidx.core.splashscreen)
                implementation(libs.androidx.work.runtime)
                implementation(libs.coil.gif)
                implementation("androidx.recyclerview:recyclerview:1.4.0")
                implementation("com.squareup.okhttp3:okhttp:4.12.0")
                // Bounded-time matching for the user-written rules of Usenet sorting profiles.
                implementation("com.google.re2j:re2j:1.8")
                implementation("com.google.code.gson:gson:2.11.0")
                // libass - atlas-based subtitle rendering (from NuvioMedia/nuvio-libass)
                implementation(files("libs/nuvio-libass-release.aar"))
                implementation(libs.ktor.client.okhttp)
                implementation(libs.sentry.android)
                implementation(libs.androidx.media3.exoplayer.hls)
                implementation(libs.androidx.media3.exoplayer.dash)
                implementation(libs.androidx.media3.exoplayer.smoothstreaming)
                implementation(libs.androidx.media3.exoplayer.rtsp)
                implementation(libs.androidx.media3.datasource)
                implementation(libs.androidx.media3.datasource.okhttp)
                implementation(libs.androidx.media3.decoder)
                implementation(libs.androidx.media3.session)
                implementation(libs.androidx.media3.common)
                implementation(libs.androidx.media3.container)
                implementation(libs.androidx.media3.extractor)
                implementation("com.google.guava:guava:33.3.1-android")
                implementation("androidx.media3:media3-database:1.8.0")
                implementation("androidx.media3:media3-effect:1.8.0")
                implementation("androidx.media3:media3-transformer:1.8.0")
                implementation("androidx.annotation:annotation-experimental:1.3.1")
                implementation(libs.mpv.android.lib)
                implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("lib-*.aar"))))
                if (androidDistribution == "full") {
                    implementation(project(":mobile-media"))
                    implementation(files("libs/quickjs-kt-android-1.0.5-nuvio.aar"))
                    implementation(libs.ksoup)
                }
            }
        }
        val androidHostTest by getting {
            dependencies {
                implementation("io.mockk:mockk:1.13.12")
                implementation("org.robolectric:robolectric:4.16")
                // Test-only access to Windows volume and file IDs where NIO returns a null fileKey.
                implementation("net.java.dev.jna:jna-platform:5.6.0")
                implementation("androidx.compose.ui:ui-test-junit4:${libs.versions.composeMultiplatform.get()}")
                implementation("androidx.compose.ui:ui-test-manifest:${libs.versions.composeMultiplatform.get()}")
                implementation("androidx.work:work-testing:${libs.versions.androidx.work.get()}")
                implementation("com.squareup.okhttp3:mockwebserver:5.3.2")
                implementation("io.mockk:mockk:1.13.12")
            }
            if (androidDistribution == "full") {
                kotlin.srcDir(project.file("src/androidFullHostTest/kotlin"))
            }
        }
        commonMain.dependencies {
            implementation("io.coil-kt.coil3:coil-compose:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-network-ktor3:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-network-cache-control:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-svg:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("dev.chrisbanes.haze:haze:1.7.3")
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.materialRipple)
            implementation(compose.materialIconsExtended)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compottie.lite)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.androidx.savedstate)
            implementation(libs.androidx.savedstate.compose)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.kmpalette.core)
            implementation(libs.androidx.navigation3.ui)
            implementation(libs.kermit)
            implementation(libs.supabase.postgrest)
            implementation(libs.supabase.auth)
            implementation(libs.supabase.functions)
            implementation(libs.supabase.storage)
            implementation(libs.supabase.realtime)
            implementation(libs.reorderable)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.kotlinx.coroutines.get()}")
            implementation("io.ktor:ktor-client-mock:${libs.versions.ktor.get()}")
        }
    }
}

val bootIosTestSimulator by tasks.registering(Exec::class) {
    val device = tasks.named<KotlinNativeSimulatorTest>("iosSimulatorArm64Test").flatMap { it.device }
    commandLine("xcrun", "simctl", "boot")
    argumentProviders.add(CommandLineArgumentProvider { listOf(device.get()) })
    isIgnoreExitValue = true
}

tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    standalone.set(false)
    dependsOn(bootIosTestSimulator)
}

configurations.matching { it.name == "iosMainImplementation" }.configureEach {
    project.dependencies.add(name, libs.ktor.client.darwin)
}

configurations.all {
    exclude(group = "androidx.media3", module = "media3-exoplayer")
    exclude(group = "androidx.media3", module = "media3-exoplayer-hls")
    exclude(group = "androidx.media3", module = "media3-ui")
    exclude(group = "androidx.media3", module = "media3-common")
    exclude(group = "androidx.media3", module = "media3-datasource")
    exclude(group = "androidx.media3", module = "media3-datasource-okhttp")
    exclude(group = "androidx.media3", module = "media3-extractor")
}

composeCompiler {
    stabilityConfigurationFiles.add(project.layout.projectDirectory.file("compose_stability_config.conf"))
    if (providers.gradleProperty("composeCompilerReports").orNull == "true") {
        metricsDestination = layout.buildDirectory.dir("compose_metrics")
        reportsDestination = layout.buildDirectory.dir("compose_reports")
    }
}

fun cmdQuote(value: String): String = "\"${value.replace("\"", "\"\"")}\""
fun psSingleQuote(value: String): String = "'${value.replace("'", "''")}'"

abstract class GenerateNativeRuntimeIndexTask : DefaultTask() {
    @get:InputDirectory
    abstract val runtimeDir: DirectoryProperty

    @get:OutputFile
    abstract val indexFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val dir = runtimeDir.get().asFile
        val files = dir
            .listFiles { file -> file.isFile && file.name != indexFile.get().asFile.name }
            .orEmpty()
            .map { it.name }
            .sorted()
        indexFile.get().asFile.writeText(files.joinToString(separator = "\n", postfix = "\n"))
    }
}

if (windowsDesktopEnabled) {
    // Both password and device-link sign-in use the generated public client.
    // Keep offline development and unit tests possible without shipping a broken installer.
    val verifyWindowsSignInConfig = tasks.register("verifyWindowsSignInConfig") {
        group = "verification"
        description = "Check the public Nuvio client configuration before packaging Windows."
        val missing = listOf("NUVIO_SUPABASE_URL", "NUVIO_SUPABASE_ANON_KEY")
            .filter { runtimeConfigValue(it).isBlank() }
        doLast {
            check(missing.isEmpty()) {
                "Windows sign-in requires ${missing.joinToString()} in local.properties or the build environment."
            }
        }
    }
    generateRuntimeConfigs.configure { mustRunAfter(verifyWindowsSignInConfig) }
    tasks.matching {
        it.name in setOf("createDistributableImpl", "createReleaseDistributableImpl", "packageMsi", "packageReleaseMsi")
    }.configureEach {
        dependsOn(verifyWindowsSignInConfig)
    }

    val windowsPlayerBridgeArch = when (System.getProperty("os.arch").lowercase()) {
        "aarch64", "arm64" -> "arm64"
        "x86" -> "x86"
        else -> "x64"
    }
    val windowsPlayerBridgeSource = layout.projectDirectory.file("src/desktopMain/native/windows/player_bridge.cpp")
    val windowsPlayerBridgeOutput = layout.buildDirectory.file("native/windows/player_bridge.dll")
    val windowsPlayerBridgeImportLib = layout.buildDirectory.file("native/windows/player_bridge.lib")
    val windowsPlayerBridgePdb = layout.buildDirectory.file("native/windows/player_bridge.pdb")
    val windowsPlayerBridgeObj = layout.buildDirectory.file("native/windows/player_bridge.obj")
    val windowsPlayerBridgeScript = layout.buildDirectory.file("native/windows/build-player-bridge.bat")
    val windowsPlayerRuntimeOutput = layout.buildDirectory.dir("native/windows-runtime")
    if (windowsDesktopEnabled) {
        windowsPlayerBridgeOutput.get().asFile.parentFile.mkdirs()
    }
    val windowsWebView2Root = providers.gradleProperty("nuvio.webview2.dir").orNull
        ?.takeIf { it.isNotBlank() }
        ?.let(::File)
        ?: File(System.getProperty("user.home"), ".nuget/packages/microsoft.web.webview2/1.0.4078.44").takeIf(File::isDirectory)
        ?: File("__missing_webview2__")
    val windowsWebView2IncludeDir = File(windowsWebView2Root, "build/native/include")
    val windowsWebView2NativeDir = File(windowsWebView2Root, "build/native/$windowsPlayerBridgeArch")
    val windowsWebView2LoaderLib = File(windowsWebView2NativeDir, "WebView2Loader.dll.lib")
    val windowsWebView2LoaderDll = File(windowsWebView2NativeDir, "WebView2Loader.dll")
    val bundledWindowsLibmpvRuntimeDir = layout.projectDirectory.dir("src/desktopMain/native/windows/runtime").asFile
    val windowsLibmpvRuntimeDirOverride = providers.gradleProperty("nuvio.windows.libmpv.runtimeDir").orNull
        ?.takeIf { it.isNotBlank() }
        ?.let(::File)
    val windowsLibmpvRuntimeDir = windowsLibmpvRuntimeDirOverride
        ?: bundledWindowsLibmpvRuntimeDir.takeIf { File(it, "libmpv-2.dll").exists() }
    val windowsLibmpvDllOverride = providers.gradleProperty("nuvio.windows.libmpv.dll").orNull
        ?.takeIf { it.isNotBlank() }
        ?.let(::File)
    val windowsLibmpvDll = windowsLibmpvDllOverride
        ?: windowsLibmpvRuntimeDir?.resolve("libmpv-2.dll")
        ?: listOf(
            File("C:/msys64/ucrt64/bin/libmpv-2.dll"),
            File("C:/msys64/mingw64/bin/libmpv-2.dll"),
        ).firstOrNull(File::exists)
    val windowsCppRuntimeDllNames = listOf(
        "vcruntime140.dll",
        "vcruntime140_1.dll",
        "msvcp140.dll",
        "msvcp140_1.dll",
        "msvcp140_2.dll",
        "msvcp140_atomic_wait.dll",
        "msvcp140_codecvt_ids.dll",
        "concrt140.dll",
    )
    val windowsCppRuntimeDlls = if (windowsDesktopEnabled) {
        windowsCppRuntimeDllNames
            .map { File("C:/Windows/System32", it) }
            .filter(File::exists)
    } else {
        emptyList()
    }
    val windowsVsWhere = File("C:/Program Files (x86)/Microsoft Visual Studio/Installer/vswhere.exe")
    val windowsVcvarsRelativePath = when (windowsPlayerBridgeArch) {
        "x86" -> "VC\\Auxiliary\\Build\\vcvars32.bat"
        "arm64" -> "VC\\Auxiliary\\Build\\vcvarsarm64.bat"
        else -> "VC\\Auxiliary\\Build\\vcvars64.bat"
    }
    val windowsVcvarsPath = providers.gradleProperty("nuvio.windows.vcvars.path").orNull
        ?.takeIf { it.isNotBlank() }
    fun windowsCompilerCommand(compileCommand: String, script: File): List<String> {
        val powershellCompileCommand = compileCommand.replace("\"", "__DQ__")
        val powershellCommand = """
            ${'$'}ErrorActionPreference = 'Stop'
            ${'$'}dq = [char]34
            ${'$'}vcvars = ${psSingleQuote(windowsVcvarsPath.orEmpty())}
            if ([string]::IsNullOrWhiteSpace(${'$'}vcvars)) {
              ${'$'}vswhere = ${psSingleQuote(windowsVsWhere.absolutePath)}
              if (Test-Path -LiteralPath ${'$'}vswhere) {
                ${'$'}vcvars = & ${'$'}vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -find ${psSingleQuote(windowsVcvarsRelativePath)} | Select-Object -First 1
              }
            }
            if ([string]::IsNullOrWhiteSpace(${'$'}vcvars) -or -not (Test-Path -LiteralPath ${'$'}vcvars)) {
              Write-Error 'Visual Studio C++ toolchain was not found. Install MSVC or pass -Pnuvio.windows.vcvars.path=C:\path\to\vcvars64.bat.'
              exit 1
            }
            ${'$'}vcvars = ([string]${'$'}vcvars).Trim()
            ${'$'}bat = ${psSingleQuote(script.absolutePath)}
            ${'$'}compile = ${psSingleQuote(powershellCompileCommand)}.Replace('__DQ__', ${'$'}dq)
            ${'$'}lines = @(
              '@echo off',
              ('set {0}VCVARS={1}{0}' -f ${'$'}dq, ${'$'}vcvars),
              ('call {0}%VCVARS%{0} >nul' -f ${'$'}dq),
              'if errorlevel 1 exit /b %errorlevel%',
              ${'$'}compile,
              'exit /b %ERRORLEVEL%'
            )
            Set-Content -LiteralPath ${'$'}bat -Value ${'$'}lines -Encoding ASCII
            & cmd.exe /d /c ${'$'}bat
            ${'$'}code = ${'$'}LASTEXITCODE
            if (${'$'}code -ne 0) { exit ${'$'}code }
        """.trimIndent()
        return listOf(
            "powershell",
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-Command",
            powershellCommand,
        )
    }
    val windowsPlayerBridgeJavaHome = providers.systemProperty("java.home").get()
    val missingWindowsPlayerBridgeInputs = listOfNotNull(
        "WebView2.h".takeUnless { windowsWebView2IncludeDir.resolve("WebView2.h").exists() },
        "WebView2Loader.dll.lib".takeUnless { windowsWebView2LoaderLib.exists() },
    )
    val missingWindowsPlayerBridgeMessage = """
        Windows desktop player bridge inputs are missing: ${missingWindowsPlayerBridgeInputs.joinToString()}.
        Install the Microsoft.Web.WebView2 NuGet package or pass -Pnuvio.webview2.dir=C:/path/to/microsoft.web.webview2/version.
        libmpv is loaded at runtime; pass -Pnuvio.windows.libmpv.runtimeDir=C:/path/to/mpv-dlls to bundle it.
    """.trimIndent()
    val windowsPlayerBridgeCommand = if (missingWindowsPlayerBridgeInputs.isNotEmpty()) {
        listOf(
            "cmd",
            "/c",
            "echo ${missingWindowsPlayerBridgeMessage.replace("\n", " ")} 1>&2 && exit /b 1",
        )
    } else {
        val sourceFile = windowsPlayerBridgeSource.asFile
        val outputFile = windowsPlayerBridgeOutput.get().asFile
        val importLibFile = windowsPlayerBridgeImportLib.get().asFile
        val pdbFile = windowsPlayerBridgePdb.get().asFile
        val objFile = windowsPlayerBridgeObj.get().asFile
        val javaIncludeDir = File(windowsPlayerBridgeJavaHome, "include")
        val javaWin32IncludeDir = File(javaIncludeDir, "win32")
        val compileCommand = listOf(
            "cl",
            "/nologo",
            "/EHsc",
            "/std:c++17",
            "/LD",
            "/DUNICODE",
            "/D_UNICODE",
            "/DNOMINMAX",
            "/DWIN32_LEAN_AND_MEAN",
            "/permissive-",
            cmdQuote(sourceFile.absolutePath),
            "/I${cmdQuote(javaIncludeDir.absolutePath)}",
            "/I${cmdQuote(javaWin32IncludeDir.absolutePath)}",
            "/I${cmdQuote(windowsWebView2IncludeDir.absolutePath)}",
            "/Fo${cmdQuote(objFile.absolutePath)}",
            "/Fd${cmdQuote(pdbFile.absolutePath)}",
            "/Fe${cmdQuote(outputFile.absolutePath)}",
            "/link",
            "/NOLOGO",
            "/INCREMENTAL:NO",
            "/IMPLIB:${cmdQuote(importLibFile.absolutePath)}",
            cmdQuote(windowsWebView2LoaderLib.absolutePath),
            "Ole32.lib",
            "User32.lib",
            "Gdi32.lib",
            "Dwmapi.lib",
            "Shell32.lib",
            "D3d11.lib",
        ).joinToString(" ")
        windowsCompilerCommand(compileCommand, windowsPlayerBridgeScript.get().asFile)
    }
    val buildWindowsPlayerBridge = tasks.register<Exec>("buildWindowsPlayerBridge") {
        notCompatibleWithConfigurationCache("Builds a host-local player bridge against WebView2 and libmpv for Windows.")
        enabled = windowsDesktopEnabled
        inputs.file(windowsPlayerBridgeSource)
        inputs.file(windowsPlayerBridgeSource.asFile.resolveSibling("protected_web_player.inc"))
        inputs.file(windowsPlayerBridgeSource.asFile.resolveSibling("media_room.inc"))
        inputs.file(windowsPlayerBridgeSource.asFile.resolveSibling("media_player.inc"))
        if (windowsWebView2IncludeDir.exists()) {
            inputs.dir(windowsWebView2IncludeDir)
        }
        if (windowsWebView2LoaderLib.exists()) {
            inputs.file(windowsWebView2LoaderLib)
        }
        outputs.file(windowsPlayerBridgeOutput)
        outputs.file(windowsPlayerBridgeImportLib)
        outputs.file(windowsPlayerBridgePdb)
        commandLine(windowsPlayerBridgeCommand)
    }

    val prepareWindowsPlayerRuntime = tasks.register<Sync>("prepareWindowsPlayerRuntime") {
        enabled = windowsDesktopEnabled
        into(windowsPlayerRuntimeOutput)
        if (windowsWebView2LoaderDll.exists()) {
            from(windowsWebView2LoaderDll)
        }
        windowsCppRuntimeDlls.forEach { dllFile ->
            from(dllFile)
        }
        doFirst { check(windowsLibmpvDll?.isFile == true) { "Set -Pnuvio.windows.libmpv.runtimeDir to the directory containing libmpv-2.dll." } }
        when {
            windowsLibmpvRuntimeDir?.exists() == true -> {
                from(windowsLibmpvRuntimeDir) {
                    include("*.dll")
                }
            }
            windowsLibmpvDll?.exists() == true -> {
                from(windowsLibmpvDll)
            }
        }
    }

    val generateWindowsPlayerRuntimeIndex = tasks.register<GenerateNativeRuntimeIndexTask>("generateWindowsPlayerRuntimeIndex") {
        enabled = windowsDesktopEnabled
        dependsOn(prepareWindowsPlayerRuntime)
        runtimeDir.set(windowsPlayerRuntimeOutput)
        indexFile.set(windowsPlayerRuntimeOutput.map { it.file("runtime-files.txt") })
    }

    // NuvioMedia/NuvioDesktop 841a190fb, pinned Windows x64 build and notices.
    val downloadUsenetEngine = tasks.register<DownloadUsenetEngineTask>("downloadUsenetEngine") {
        val release = "usenet-desktop-7aa1cabcf859a259"
        url.set("https://github.com/NuvioMedia/nuvio-usenet-engine/releases/download/$release/nuvio-usenet-windows-x64.exe")
        sha256.set("5e475c328efb57213430f89d19da590d105f40e0a8ad0f45dd4abb2c2c19a1f6")
        outputFile.set(layout.buildDirectory.file("usenet-engine/$release/windows-x64/nuvio-usenet.exe"))
    }

    // The Windows player advertises built-in Usenet only when the verified engine
    // resource is present. Give tests the same resource as desktopJar, without
    // requiring the C++ player toolchain or starting the engine.
    val testEngine = tasks.register<Sync>("prepareWindowsDesktopTestEngine") {
        from(downloadUsenetEngine) { into("native/windows") }
        into(layout.buildDirectory.dir("desktop-test-resources"))
    }
    tasks.withType<Test>().matching { it.name == "desktopTest" }.configureEach {
        classpath += files(testEngine)
    }

    tasks.named<Jar>("desktopJar") {
        from(downloadUsenetEngine) { into("native/windows") }
        from(rootProject.layout.projectDirectory.dir("native/usenet/licenses")) { into("licenses/usenet") }
        dependsOn(buildWindowsPlayerBridge, generateWindowsPlayerRuntimeIndex)
        from(windowsPlayerBridgeOutput) { into("native/windows") }
        from(windowsPlayerRuntimeOutput) { into("native/windows") }
        from("src/desktopMain/native/windows/engine/nuvio_engine.dll") { into("native/windows") }
    }

    val windowsRecordingToolsDir = providers.gradleProperty("nuvio.windows.recordingToolsDir")
        .map { file(it) }
    val windowsMediaToolsDir = providers.gradleProperty("nuvio.windows.mediaToolsDir").map { file(it) }
    val windowsWireGuardDir = providers.gradleProperty("nuvio.windows.wireGuardDir").map { file(it) }
    val recordingResources = layout.buildDirectory.dir("windows-recording-resources")
    val recordingToolsHashes = mapOf(
        "ffmpeg.exe" to "ed8f66cb877087a96f5bbb40a2944f0e764f2ad8870d5cb647360d912e62bc07",
        "ffprobe.exe" to "df0199f606faa88e9ad192732a7c3987acfb647663534c297772e17730611a08",
        "comskip.exe" to "a84937a169ad2e2f34d552ca5a0cd8a0c299483c37c1298c9124206fd1bc1e5a",
    )
    val prepareWindowsRecordingTools = tasks.register<Sync>("prepareWindowsRecordingTools") {
        val recordingDirectory = windowsRecordingToolsDir.orNull
        val directory = recordingDirectory ?: windowsMediaToolsDir.orNull
        val selectedTools = if (recordingDirectory != null) recordingToolsHashes.keys
            else recordingToolsHashes.keys - "comskip.exe"
        val notices = if (recordingDirectory != null) listOf("LICENSE-FFmpeg.txt", "LICENSE-Comskip.txt", "SOURCES.txt")
            else listOf("LICENSE-FFmpeg.txt", "SOURCES.txt")
        from(directory?.let(::listOf).orEmpty()) {
            into("common/recording-tools")
            include(selectedTools + notices)
        }
        val vpnTools = windowsWireGuardDir.orNull
        from(vpnTools?.let(::listOf).orEmpty()) {
            into("common/vpn-tools")
            include("nuvio-wireguard.exe", "nuvio-openvpn3-win.dll", "nuvio-openvpn2.exe", "licenses/**")
        }
        into(recordingResources)
        if (vpnTools != null) {
            doFirst {
                check(vpnTools.resolve("nuvio-wireguard.exe").isFile &&
                    vpnTools.resolve("licenses/sources.txt").isFile) {
                    "The Windows VPN executable or its license notices are missing."
                }
                if (vpnTools.resolve("nuvio-openvpn2.exe").exists()) {
                    check(listOf("COPYING", "COPYRIGHT.GPL", "source.tar.gz", "README.md").all {
                        vpnTools.resolve("licenses/openvpn2/$it").length() > 0
                    }) { "Missing OpenVPN 2 notices or corresponding source." }
                }
                if (vpnTools.resolve("nuvio-openvpn3-win.dll").exists()) {
                    check(listOf("OpenVPN-LICENSE.md", "OpenVPN-MPL-2.0.txt", "sources.txt").all {
                        vpnTools.resolve("licenses/openvpn/$it").isFile
                    }) { "The Windows OpenVPN license notices are missing." }
                }
            }
        }
        if (directory != null) {
            doFirst {
                for (name in selectedTools) {
                    val hash = recordingToolsHashes.getValue(name)
                    val tool = directory.resolve(name)
                    check(tool.isFile) { "Missing Windows recording tool $name" }
                    val digest = MessageDigest.getInstance("SHA-256")
                    tool.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                        }
                    }
                    check(digest.digest().joinToString("") { "%02x".format(it) } == hash) {
                        "Windows recording tool checksum mismatch for $name"
                    }
                }
                check(notices.all { directory.resolve(it).isFile }) {
                    "Windows recording tool notices are missing"
                }
            }
        }
    }
    tasks.matching { it.name == "prepareAppResources" }.configureEach {
        dependsOn(prepareWindowsRecordingTools)
    }
    compose.desktop {
        application {
            mainClass = "com.nuvio.app.MainKt"
            jvmArgs += listOf(
                "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.event=ALL-UNNAMED",
                "--add-opens=java.desktop/sun.awt.windows=ALL-UNNAMED",
                "--enable-native-access=ALL-UNNAMED",
                "-Xms256m", "-Xmx2g",
            )
            providers.gradleProperty("nuvio.desktop.smokePlayerUrl").orNull?.let {
                jvmArgs += "-Dnuvio.desktop.smokePlayerUrl=$it"
            }
            nativeDistributions {
                appResourcesRootDir.set(recordingResources)
                targetFormats(TargetFormat.Msi)
                packageName = "Nuvio Plus IPTV"
                packageVersion = windowsVersion
                vendor = "Nuvio Plus IPTV"
                modules("java.instrument", "java.management", "java.net.http", "java.sql", "jdk.accessibility",
                    "jdk.httpserver", "jdk.management", "jdk.net", "jdk.security.auth", "jdk.unsupported")
                windows {
                    iconFile.set(project.file("src/desktopMain/resources/icons/nuvio-app-icon-transparent.ico"))
                    menuGroup = "Nuvio Plus IPTV"
                    menu = true
                    upgradeUuid = "db40b4f2-62b7-46c2-ba73-a6d0f4efbe06"
                }
            }
        }
    }

    // Upgrades must never recursively delete the install folder (upstream 76029ebca5). The
    // identifiers in these files are this app's own, not Nuvio's.
    val windowsInstallerDir = layout.projectDirectory.dir("src/desktopMain/native/windows/installer")
    val windowsUpgradeDll = layout.buildDirectory.file("native/windows/installer/upgrade.dll")
    val buildWindowsUpgradeAction = tasks.register<Exec>("buildWindowsUpgradeAction") {
        val source = windowsInstallerDir.file("upgrade.cpp").asFile
        val dll = windowsUpgradeDll.get().asFile
        inputs.file(source)
        outputs.file(dll)
        workingDir(dll.parentFile)
        doFirst { dll.parentFile.mkdirs() }
        commandLine(
            windowsCompilerCommand(
                "cl /nologo /LD /MT /O2 /EHsc /W4 /WX /std:c++17 /DUNICODE /D_UNICODE " +
                    "${cmdQuote(source.absolutePath)} /Feupgrade.dll /link /INCREMENTAL:NO Msi.lib Advapi32.lib",
                dll.parentFile.resolve("build.bat"),
            )
        )
    }
    tasks.matching { it.name == "packageMsi" || it.name == "packageReleaseMsi" }.configureEach {
        notCompatibleWithConfigurationCache("Windows MSI safety checks use script file operations.")
        dependsOn(buildWindowsUpgradeAction)
        inputs.file(windowsInstallerDir.file("prepare-msi.ps1"))
        inputs.file(windowsUpgradeDll)
        doLast {
            val distribution = if (name == "packageReleaseMsi") "main-release" else "main"
            val msi = layout.buildDirectory.file(
                "compose/binaries/$distribution/msi/Nuvio Plus IPTV-$windowsVersion.msi"
            ).get().asFile
            check(msi.isFile) { "Missing Windows MSI: $msi" }
            var prepared = false
            try {
                val process = ProcessBuilder(
                    "powershell", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                    "-File", windowsInstallerDir.file("prepare-msi.ps1").asFile.absolutePath,
                    "-Msi", msi.absolutePath,
                    "-UpgradeDll", windowsUpgradeDll.get().asFile.absolutePath,
                ).redirectErrorStream(true).start()
                process.inputStream.bufferedReader().useLines { lines -> lines.forEach { logger.lifecycle(it) } }
                val exitCode = process.waitFor()
                check(exitCode == 0) { "Windows installer safety checks failed with exit code $exitCode" }
                prepared = true
            } finally {
                // An installer without the guard must not be left where it could be published.
                if (!prepared) Files.deleteIfExists(msi.toPath())
            }
        }
    }
}

if (desktopEnabled) {
    tasks.withType<Test>().matching { it.name == "desktopTest" }.configureEach {
        val home = layout.buildDirectory.dir("desktop-test-home").get().asFile
        environment("APPDATA", home.resolve("roaming"))
        environment("LOCALAPPDATA", home.resolve("local"))
        environment("XDG_CONFIG_HOME", home.resolve("config"))
        environment("XDG_CACHE_HOME", home.resolve("cache"))
        systemProperty("user.home", home.absolutePath)
        systemProperty("java.awt.headless", "true")
        jvmArgs("--add-opens=java.desktop/java.awt.event=ALL-UNNAMED")
        maxParallelForks = 1
    }
}

if (desktopEnabled && !windowsDesktopEnabled) {
    val mac = desktopHost.startsWith("mac")
    val platform = if (mac) "macos" else "linux"
    val bridge = layout.projectDirectory.file("src/desktopMain/native/$platform/player_bridge." + if (mac) "mm" else "cpp")
    val output = layout.buildDirectory.file("native/$platform/libplayer_bridge." + if (mac) "dylib" else "so")
    val script = rootProject.file("scripts/build-desktop-bridge.sh")
    val compileBridge = tasks.register<Exec>("compileHostDesktopBridge") {
        inputs.files(script, bridge)
        outputs.file(output)
        commandLine("bash", script, platform, System.getProperty("java.home"), bridge.asFile, output.get().asFile)
    }
    tasks.named<Jar>("desktopJar") {
        dependsOn(compileBridge)
        from(output) { into("native/$platform") }
    }
    compose.desktop {
        application {
            mainClass = "com.nuvio.app.MainKt"
            jvmArgs += listOf("--enable-native-access=ALL-UNNAMED", "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.event=ALL-UNNAMED", "-Xmx2g")
            if (mac) jvmArgs += listOf("--add-opens=java.desktop/sun.lwawt=ALL-UNNAMED",
                "--add-opens=java.desktop/sun.lwawt.macosx=ALL-UNNAMED")
            else jvmArgs += "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED"
            nativeDistributions {
                packageName = "Nuvio Plus IPTV"
                packageVersion = windowsVersion
                targetFormats(if (mac) TargetFormat.Dmg else TargetFormat.Deb)
                modules("java.instrument", "java.management", "java.net.http", "java.sql", "jdk.accessibility",
                    "jdk.httpserver", "jdk.management", "jdk.net", "jdk.security.auth", "jdk.unsupported")
                macOS { bundleID = "com.nuvio.plus.iptv.desktop" }
                linux {
                    packageName = "nuvio-plus-iptv"
                    debMaintainer = "ghbarker@users.noreply.github.com"
                }
            }
        }
    }
}
