import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingProp(envKey: String, localKey: String): String? =
    System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(localKey)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.appkembar.cloner"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.appkembar.cloner"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "GITHUB_OWNER", "\"deathhc\"")
        buildConfigField("String", "GITHUB_REPO", "\"appkembar\"")
    }

    signingConfigs {
        create("release") {
            val keystorePath = signingProp("ANDROID_KEYSTORE_PATH", "RELEASE_STORE_FILE")
            if (keystorePath != null) {
                storeFile = rootProject.file(keystorePath)
                storePassword = signingProp("ANDROID_KEYSTORE_PASSWORD", "RELEASE_STORE_PASSWORD")
                keyAlias = signingProp("ANDROID_KEY_ALIAS", "RELEASE_KEY_ALIAS")
                keyPassword = signingProp("ANDROID_KEY_PASSWORD", "RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Use release keystore if configured, otherwise sign with debug key so APK is installable out of the box.
            val releaseSign = signingConfigs.getByName("release")
            signingConfig = if (releaseSign.storeFile?.exists() == true) {
                releaseSign
            } else {
                signingConfigs.getByName("debug")
            }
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
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/*.kotlin_module"
            )
        }
    }

    testOptions {
        unitTests.all { test ->
            test.systemProperty("ak.testApk", System.getProperty("ak.testApk") ?: "")
            test.testLogging { showStandardStreams = true }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // APK Signature Scheme v1/v2 signer used by the cloning engine.
    implementation("com.android.tools.build:apksig:8.7.3")

    testImplementation("junit:junit:4.13.2")
}
