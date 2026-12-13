plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.babelong.asistentechino"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.babelong.asistentechino"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.1.0-offline"

        // sherpa-onnx traye 4 ABIs (47 MB de AAR): en producción solo arm64
        ndk {
            abiFilters += "arm64-v8a"
        }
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
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    androidResources {
        // El modelo transducer (161 MB) no debe comprimirse dentro de la APK
        noCompress += "onnx"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// El AAR de sherpa-onnx (48 MB) no está en el repo: sin él no compila nada.
val sherpaAar = file("libs/sherpa-onnx-1.13.8.aar")
if (!sherpaAar.exists()) {
    throw GradleException(
        "Falta app/libs/${sherpaAar.name}: ejecuta ./scripts/descargar_sherpa.sh y vuelve a compilar.",
    )
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.4")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Pinyin con marcas tonales, calculado en el propio móvil (sin conexión)
    implementation("com.belerweb:pinyin4j:2.5.1")

    // Motor offline de voz (sherpa-onnx, AAR oficial de GitHub Releases v1.13.8;
    // se descarga con scripts/descargar_sherpa.sh)
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))

    testImplementation("junit:junit:4.13.2")
}
