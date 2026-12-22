import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.audun.solar"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.audun.solar"
        // Galaxy Tab 4 runs Android 5.0 (API 21). No AndroidX on purpose.
        minSdk = 21
        targetSdk = 36
        versionCode = 4
        versionName = "1.3"
    }
    // Release signing comes from ~/.gradle/gradle.properties, never from the repo.
    val releaseStore = providers.gradleProperty("AUDUN_RELEASE_STORE_FILE").orNull
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = providers.gradleProperty("AUDUN_RELEASE_STORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("AUDUN_RELEASE_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("AUDUN_RELEASE_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        release {
            if (releaseStore != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = false }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
