import org.spotube.PluginAbility
import org.spotube.PluginCapability
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnPlugin
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootExtension
import java.util.Properties

/**
 * Turns src/loginPage/login.html into a Kotlin constant and embeds the optional Last.fm API
 * account (LASTFM_API_KEY / LASTFM_API_SECRET from local.properties or the environment).
 */
abstract class GenerateTwinSources : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val htmlFile: RegularFileProperty

    @get:Input
    abstract val lastfmApiKey: Property<String>

    @get:Input
    abstract val lastfmApiSecret: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val pkg = "io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.core"
        val dir = outputDir.get().asFile.resolve(pkg.replace('.', '/'))
        dir.mkdirs()
        val page = htmlFile.get().asFile.readText().replace("\r\n", "\n")
        dir.resolve("LoginPage.kt").writeText(
            "package $pkg\n\ninternal object LoginPage {\n    const val HTML = \"${page.kotlinEscape()}\"\n}\n",
        )
        dir.resolve("LastfmBuildCredentials.kt").writeText(
            """package $pkg

internal object LastfmBuildCredentials {
    private const val SEED = 0x5477
    private val keyData = intArrayOf(${lastfmApiKey.get().obfuscated()})
    private val secretData = intArrayOf(${lastfmApiSecret.get().obfuscated()})

    fun apiKey(): String = decode(keyData)

    fun apiSecret(): String = decode(secretData)

    private fun decode(data: IntArray): String = buildString(data.size) {
        data.forEachIndexed { index, value -> append((value xor ((SEED + index * 37) and 0xffff)).toChar()) }
    }
}
""",
        )
    }

    private fun String.kotlinEscape() = buildString {
        this@kotlinEscape.forEach { c ->
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '$' -> append("\\$")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    private fun String.obfuscated() =
        mapIndexed { index, c -> (c.code xor ((0x5477 + index * 37) and 0xffff)).toString() }.joinToString(", ")
}

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.zipline.gradle.plugin)
    alias(libs.plugins.spotubeGradle)
}

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun secretValue(name: String): String =
    (localProperties.getProperty(name) ?: System.getenv(name)).orEmpty().trim()

val generateTwinSources = tasks.register<GenerateTwinSources>("generateTwinSources") {
    htmlFile.set(layout.projectDirectory.file("src/loginPage/login.html"))
    lastfmApiKey.set(secretValue("LASTFM_API_KEY"))
    lastfmApiSecret.set(secretValue("LASTFM_API_SECRET"))
    outputDir.set(layout.buildDirectory.dir("generated/twinscrobble/commonMain"))
}

spotubePlugin {
    name = "TwinScrobble (ListenBrainz + Last.fm)"
    version = "0.2.0"
    apiVersion = "0.3.0"
    // Shows the gear button in Spotube 6.3+, which calls CoreAPI.configure().
    configurable = true
    description = "Scrobble your Spotube plays to ListenBrainz and/or Last.fm at the same time"
    author = "io.github.joaosnet.spotube.twinscrobble"
    contact = "https://github.com/joaosnet"
    repository = "https://github.com/joaosnet/spotube-twinscrobble"
    bugs = "https://github.com/joaosnet/spotube-twinscrobble/issues"
    capabilities = listOf(
        PluginCapability.NETWORK_REQUESTS,
        PluginCapability.PERSISTENT_STORAGE,
        PluginCapability.WEBVIEW,
    )
    abilities = listOf(
        PluginAbility.SCROBBLE,
    )
    // The WebView shows the plugin's own page (navigateToHTML); its "My twin" tab embeds the public
    // Audio Twin site (joaosnet.github.io) with the ListenBrainz user name after "#". The plugin
    // never reads cookies, so no site's cookies need access.
    cookieDomains = emptyList()
    license = "AGPL-3.0-or-later"
}

kotlin {
    applyDefaultHierarchyTemplate()

    js {
        browser {
            testTask {
                useKarma {
                    useChromeHeadless()
                }
            }
        }
        binaries.executable()
    }

    jvm()

    sourceSets {
        commonMain {
            kotlin.srcDir(generateTwinSources.flatMap { it.outputDir })
        }

        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            api(libs.zipline.core)
            implementation(libs.spotube.plugin.interfaces)
            implementation(libs.semver)
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.zipline.loader)
        }

        jvmMain.dependencies {
            implementation(libs.kotlinx.coroutines.swing)
        }
    }
}

zipline {
    mainFunction.set("io.github.joaosnet.spotube.twinscrobble.spotube_plugin_twinscrobble.main")
}

// The runtime test loads the compiled production plugin into QuickJS, like Spotube does.
tasks.named<Test>("jvmTest") {
    dependsOn("compileProductionExecutableKotlinJsZipline")
    val ziplineDir = layout.buildDirectory.dir("zipline/Production")
    inputs.dir(ziplineDir)
    systemProperty("twinscrobble.ziplineDir", ziplineDir.get().asFile.absolutePath)
}

plugins.withType<YarnPlugin> {
    the<YarnRootExtension>().yarnLockAutoReplace = true
}
