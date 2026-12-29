import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "com.gabi.gabnote"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.gabi.gabnote"
        minSdk = 33
        targetSdk = 37
        versionCode = 37
        versionName = "0.49.0-etapa49"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Etapa 16: direcciones del proyecto Neon, desde local.properties (fuera del repo).
        // Si faltan, la app funciona en modo local y no ofrece iniciar sesión.
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        fun neon(key: String) = "\"" + (local.getProperty("gabnote.$key") ?: "") + "\""
        buildConfigField("String", "NEON_AUTH_URL", neon("neonAuthUrl"))
        buildConfigField("String", "NEON_DATA_API_URL", neon("neonDataApiUrl"))
        buildConfigField("String", "NEON_FILES_URL", neon("neonFilesUrl"))
    }

    buildTypes {
        release {
            // Etapa 49: R8 achica y optimiza el release (sin ofuscar: ver proguard-rules.pro).
            // Junto con el perfil de src/main/baseline-prof.txt, el arranque no espera al JIT.
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // App personal: el release se firma con la llave de debug para instalarlo por adb.
            signingConfig = signingConfigs.getByName("debug")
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        // Las plumas usan la API de pinceles personalizados de androidx.ink, marcada como experimental.
        optIn.add("androidx.ink.brush.ExperimentalInkCustomBrushApi")
    }
}

room {
    // Guarda el esquema de cada versión de la base: hace falta para escribir migraciones.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.motionprediction)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.ink.authoring)
    implementation(libs.ink.brush)
    implementation(libs.ink.geometry)
    implementation(libs.ink.rendering)
    implementation(libs.ink.strokes)
    implementation(libs.ink.storage)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.mlkit.digital.ink)

    // Sincronización (Etapa 16): Ktor + kotlinx.serialization, WorkManager y ciclo de vida de la app.
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.lifecycle.process)

    // room-testing (pruebas de migración) necesita kotlinx-serialization 1.8; la app traía 1.7.3
    // y Gradle obliga a las pruebas a usar la misma versión que la app.
    constraints {
        implementation(libs.kotlinx.serialization.core)
    }

    testImplementation(libs.junit)
    // Pruebas en la tablet (se corren con "am instrument", sin desinstalar la app).
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    // Etapa 15: MigrationTestHelper para probar la migración 4→5.
    androidTestImplementation(libs.room.testing)
}
