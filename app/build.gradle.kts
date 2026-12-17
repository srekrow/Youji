plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.mailhub.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mailhub.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "1.8.1"
        resourceConfigurations += listOf("zh", "en")
    }

    // Signing material is never committed. CI and fresh clones still have to compile, so the
    // config is only attached when the keystore file actually exists — otherwise `assembleRelease`
    // produces an unsigned APK instead of failing on a missing keystore.
    val releaseKeystore = rootProject.file(
        (project.findProperty("MAILHUB_STORE_FILE") as String?) ?: "keystore/mailhub-release.jks"
    )
    val releaseStorePassword = (project.findProperty("MAILHUB_STORE_PASSWORD") as String?).orEmpty()
    val releaseKeyAlias = (project.findProperty("MAILHUB_KEY_ALIAS") as String?)
        ?.takeIf { it.isNotBlank() } ?: "mailhub"
    val releaseKeyPassword = (project.findProperty("MAILHUB_KEY_PASSWORD") as String?).orEmpty()
    // This repository is public, so no credential defaults live here. Signing is attached only
    // when the keystore exists AND the build machine supplies both passwords via
    // ~/.gradle/gradle.properties, -P flags or CI secrets; otherwise release stays unsigned.
    val signingReady = releaseKeystore.exists() &&
        releaseStorePassword.isNotBlank() && releaseKeyPassword.isNotBlank()

    signingConfigs {
        create("release") {
            if (signingReady) {
                storeFile = releaseKeystore
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (signingReady) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = false
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.RequiresOptIn")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/NOTICE.md",
                "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module"
            )
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.2")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.documentfile:documentfile:1.0.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // JavaMail port for Android (IMAP / SMTP / MIME parsing, XOAUTH2 support)
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")
}
