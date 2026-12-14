import java.time.Duration

import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// Versión: en GitHub Actions se toma del número de ejecución; en local, valores de desarrollo.
val appVersionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
val appVersionName = System.getenv("VERSION_NAME") ?: "1.0.0-dev"

// Firma estable para que las actualizaciones se instalen encima de la versión anterior.
val keystorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")

android {
    namespace = "com.mangamanhwa.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.mangamanhwa.app"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "UPDATE_REPO", "\"ragnarok1771/manga-manhwa\"")
        // Client ID de la app registrada en MyAnimeList (secreto de GitHub MAL_CLIENT_ID). Vacío: no se ofrece.
        val malClientId = (System.getenv("MAL_CLIENT_ID") ?: "").filter { it.isLetterOrDigit() }
        buildConfigField("String", "MAL_CLIENT_ID", "\"$malClientId\"")
        // Solo móviles reales (ARM): las librerías para emuladores x86 ocupaban ~3,5 MB del APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    androidResources {
        localeFilters += listOf("es")
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (keystorePath != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    // Lo que reciben las extensiones de Mihon (extensions-lib 1.6): deben estar en la app.
    implementation("io.reactivex:rxjava:1.3.8")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("uy.kohesive.injekt:injekt-core:1.16.1")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("app.cash.quickjs:quickjs-android:0.9.2")
    implementation("com.squareup.logcat:logcat:0.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-okio:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.13.0")
    implementation("com.squareup.okhttp3:okhttp-brotli:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-zstd:5.5.1")

    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    implementation("me.saket.telephoto:zoomable-image-coil3:0.19.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

tasks.withType<Test>().configureEach {
    systemProperty("liveTests", System.getProperty("liveTests") ?: "false")
    // Capturas de pantalla de la app (solo bajo demanda: -Dscreenshots=<carpeta>).
    val shots = System.getProperty("screenshots")
    if (shots != null) systemProperty("screenshots", shots) else exclude("**/ScreenshotTour*", "**/DemoTour*")
    System.getProperty("quick")?.let { systemProperty("quick", it) }
    // Medición de la velocidad de las descargas (solo bajo demanda: -Dperf=<archivo.md>).
    val perf = System.getProperty("perf")
    if (perf != null) systemProperty("perf", perf) else exclude("**/DownloadBenchmark*")
    maxHeapSize = "3g"
    // Cada prueba deja constancia de su inicio: si una se queda bloqueada, el registro de la compilación
    // dice cuál (la del 13/12/2026 se quedó 33 minutos sin salida y sin saber dónde).
    testLogging {
        showStandardStreams = true
        events("started", "failed", "skipped")
    }
    // Un bloqueo no puede tener la compilación horas esperando: falla a los 30 minutos.
    timeout.set(Duration.ofMinutes(30))
}

// ---- API compartida con las extensiones ----
// Compara el APK release (después de R8) con las bibliotecas originales: si R8 quitara o sellara
// algo que una extensión hereda o llama, la extensión fallaría al cargarse en el móvil (LinkageError).
// Se ejecuta en cada compilación release y la hace fallar si encuentra diferencias.
val abiLibs = provider {
    configurations.getByName("releaseRuntimeClasspath").incoming.artifactView {
        attributes { attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar") }
    }.files
}
val abiCheck = tasks.register<Exec>("comprobarApiExtensiones") {
    group = "verification"
    description = "Comprueba que R8 no cambió la API que usan las extensiones."
    notCompatibleWithConfigurationCache("Lee el classpath de release al ejecutarse.")
    val apk = layout.buildDirectory.file("outputs/apk/release/app-release.apk")
    val classes = layout.buildDirectory.dir("intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes")
    val list = layout.buildDirectory.file("reports/api-extensiones/bibliotecas.txt")
    val report = layout.buildDirectory.file("reports/api-extensiones/informe.txt")
    val script = rootProject.file("scripts/abi_extensiones.py")
    inputs.files(abiLibs)
    inputs.file(apk)
    inputs.file(script)
    outputs.file(report)
    doFirst {
        list.get().asFile.apply { parentFile.mkdirs() }.writeText(abiLibs.get().files.joinToString("\n"))
    }
    commandLine(
        "python3", script.absolutePath,
        "--apk", apk.get().asFile.absolutePath,
        "--classes", classes.get().asFile.absolutePath,
        "--libs", list.get().asFile.absolutePath,
        "--report", report.get().asFile.absolutePath,
    )
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(abiCheck) }

// ---- Sonda: extensión de prueba controlada ----
// Código Java en src/sonda que hereda y usa la API compartida igual que una extensión. Se compila contra
// las bibliotecas originales, se convierte a DEX con d8 y va en los assets (sonda/sonda.jar). La app la
// carga con el cargador de las extensiones desde Ajustes > Extensiones > «Comprobar el motor» (y la CI,
// en un emulador, con el APK release). src/sonda/ausente se compila pero no entra en la sonda, para
// provocar un NoClassDefFoundError controlado.
val sondaBoot = androidComponents.sdkComponents.bootClasspath
// d8 de las build-tools de la compilación; si esa versión no está instalada, la más nueva que haya.
val sondaD8 = androidComponents.sdkComponents.sdkDirectory.map { sdk ->
    val exact = sdk.dir("build-tools/${android.buildToolsVersion}").file("d8").asFile
    if (exact.exists()) {
        exact.absolutePath
    } else {
        sdk.dir("build-tools").asFile.listFiles().orEmpty().map { File(it, "d8") }.filter { it.exists() }
            .maxWithOrNull(compareBy<File> { f -> f.parentFile.name.split('.', '-').map { it.toIntOrNull() ?: 0 }.let { it + List(4) { 0 } }.take(4).fold(0L) { acc, n -> acc * 1000 + n } })?.absolutePath ?: exact.absolutePath
    }
}
val compilarSonda = tasks.register<JavaCompile>("compilarSonda") {
    source = fileTree("src/sonda/java") + fileTree("src/sonda/ausente")
    classpath = files(sondaBoot) + files(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")) + files(abiLibs)
    destinationDirectory.set(layout.buildDirectory.dir("sonda/clases"))
    sourceCompatibility = "17"
    targetCompatibility = "17"
    options.encoding = "UTF-8"
    dependsOn("compileDebugKotlin")
    notCompatibleWithConfigurationCache("Usa el classpath de release al ejecutarse.")
}

abstract class DexSonda : DefaultTask() {
    @get:InputFiles abstract val clases: ConfigurableFileCollection
    @get:InputFiles abstract val bibliotecas: ConfigurableFileCollection
    @get:InputFiles abstract val android: ConfigurableFileCollection
    @get:Input abstract val d8: Property<String>
    @get:OutputDirectory abstract val salida: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun dex() {
        val dir = salida.get().asFile.resolve("sonda").apply { deleteRecursively(); mkdirs() }
        val classFiles = clases.asFileTree.matching { exclude("shiori/sonda/ausente/**") }.files.map { it.absolutePath }
        val args = mutableListOf(d8.get(), "--release", "--min-api", "26", "--output", dir.resolve("sonda.jar").absolutePath)
        android.files.forEach { args += listOf("--lib", it.absolutePath) }
        bibliotecas.files.forEach { args += listOf("--classpath", it.absolutePath) }
        args += classFiles
        exec.exec { commandLine(args) }
    }
}

val dexSonda = tasks.register<DexSonda>("dexSonda") {
    clases.from(compilarSonda.flatMap { it.destinationDirectory })
    bibliotecas.from(abiLibs)
    android.from(sondaBoot)
    d8.set(sondaD8)
    salida.set(layout.buildDirectory.dir("generated/sonda"))
    notCompatibleWithConfigurationCache("Usa el classpath de release al ejecutarse.")
}

// Las pruebas en el ordenador ejecutan también la sonda (contra las bibliotecas sin reducir).
android.sourceSets.getByName("test").java.srcDirs("src/sonda/java", "src/sonda/ausente")

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(dexSonda, DexSonda::salida)
    }
}
