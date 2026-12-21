plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "co.freno.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "co.freno.app"
        // Galaxy S25 Ultra trae Android 15 (API 35); minSdk 26 cubre java.time sin desugaring.
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.9.0"
    }

    // Dos apps desde el mismo código: "principal" (el Freno de Nilton, mismo id de siempre para que se
    // actualice sin perder datos) y "satelite" (Freno Satélite, para el celular de una persona a cargo).
    flavorDimensions += "modo"
    productFlavors {
        create("principal") {
            dimension = "modo"
            buildConfigField("boolean", "SATELLITE", "false")
        }
        create("satelite") {
            dimension = "modo"
            applicationIdSuffix = ".satelite"
            versionNameSuffix = "-satelite"
            buildConfigField("boolean", "SATELLITE", "true")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Freno Satélite: sincronización en segundo plano, QR de emparejamiento y lector de QR.
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)

    testImplementation(libs.junit)
}
