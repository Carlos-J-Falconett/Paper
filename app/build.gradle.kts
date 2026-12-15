import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

// Optional gitignored defaults so local reinstalls/wipes keep your server URL and token.
// Prefer `paper.local.properties` (Android Studio never overwrites it), falling back to
// `local.properties` and PAPER_SERVER_URL / PAPER_SERVER_TOKEN environment variables.
val paperLocalProps = Properties().apply {
    for (name in listOf("local.properties", "paper.local.properties")) {
        val file = rootProject.file(name)
        if (file.isFile) {
            file.inputStream().use { load(it) }
        }
    }
}

fun buildConfigString(propKey: String, envKey: String, fallback: String): String {
    val raw = paperLocalProps.getProperty(propKey)?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }
        ?: fallback
    val escaped = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "")
        .replace("\r", "")
    return "\"$escaped\""
}

android {
    namespace = "com.paper.reader"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.paper.reader"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField(
            "String",
            "DEFAULT_SERVER_URL",
            buildConfigString(
                propKey = "paper.serverUrl",
                envKey = "PAPER_SERVER_URL",
                fallback = ""
            )
        )
        buildConfigField(
            "String",
            "DEFAULT_SERVER_TOKEN",
            buildConfigString(
                propKey = "paper.serverToken",
                envKey = "PAPER_SERVER_TOKEN",
                fallback = ""
            )
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

// Cap unit-test JVMs at 4 cores so test runs stay within the charger's power budget
tasks.withType<Test>().configureEach {
    jvmArgs("-XX:ActiveProcessorCount=4")
    maxParallelForks = 1
}

configurations.all {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.window)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    // 3D shelf objects (GLB): drawn only in the divider inspector, snapshotted once on import.
    implementation(libs.filament.android)
    implementation(libs.filament.gltfio)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences.core)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // PDF → EPUB conversion: text/outline/image extraction and on-device OCR for scanned pages.
    implementation(libs.pdfbox.android)
    implementation(libs.mlkit.text.recognition)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.room.testing)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.core)
    // Espresso < 3.6 crashes on Android 15+ (InputManager.getInstance removed); Compose tests idle through it.
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.androidx.room.testing)
}
