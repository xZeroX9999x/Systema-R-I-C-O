plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val numeroEjecucion = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

val rutaKeystore: String? = System.getenv("RICO_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val claveKeystore: String? = System.getenv("RICO_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val aliasClave: String? = System.getenv("RICO_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val hayFirma = rutaKeystore != null && claveKeystore != null && aliasClave != null && file(rutaKeystore).exists()

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "cl.rico.app"
    // Compose 1.13 exige compilar contra 37.1 (minCompileMinorSdk=1).
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "cl.rico.app"
        minSdk = 26
        targetSdk = 36
        versionCode = numeroEjecucion
        versionName = "1.0.$numeroEjecucion"
        buildConfigField("String", "REPO_GITHUB", "\"xZeroX9999x/Systema-R-I-C-O\"")
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    signingConfigs {
        if (hayFirma) {
            create("release") {
                storeFile = file(rutaKeystore!!)
                storePassword = claveKeystore
                keyAlias = aliasClave
                keyPassword = claveKeystore
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hayFirma) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                logger.warn("AVISO: sin variables RICO_KEYSTORE_*; el APK release quedará sin firmar.")
            }
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    sourceSets {
        getByName("test").resources.srcDir("src/test/resources")
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.google.material)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
