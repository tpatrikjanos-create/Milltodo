plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "hu.milltodo"
    compileSdk = 34

    defaultConfig {
        applicationId = "hu.milltodo"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0"
    }

    // Saját aláíró kulcs csak akkor, ha a GitHub-titokból megkapta (a repóba nem kerül kulcs).
    val ks = file("../milltodo.jks")
    val ksPass = System.getenv("MILLTODO_KEY_PASS")
    signingConfigs {
        if (ks.exists() && ksPass != null) create("mill") {
            storeFile = ks
            storePassword = ksPass
            keyAlias = "milltodo"
            keyPassword = ksPass
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("mill") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
