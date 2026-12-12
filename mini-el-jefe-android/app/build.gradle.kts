plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Gemeinsamer Signatur-Schlüssel: Liegt er im Repo (nur in einem privaten Repo!), signiert jede Build-Maschine
// gleich. Dann lässt sich jede neue Version über die alte installieren, und der SHA-1 bei Google bleibt gültig.
val sharedKey = rootProject.file("signing/eljefe.keystore")

android {
    namespace = "com.eljefe.mini"

    signingConfigs {
        getByName("debug") {
            if (sharedKey.exists()) {
                storeFile = sharedKey
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.eljefe.mini"
        minSdk = 33
        targetSdk = 36
        versionCode = 4
        versionName = "1.2.1"
        // The S26 Ultra is arm64; the other ABIs would only make the APK bigger.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the APK can be installed directly (sideload).
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.systemProperty("shots.dir", rootProject.layout.projectDirectory.dir("screenshots").asFile.absolutePath) }
        }
    }
    packaging {
        jniLibs { useLegacyPackaging = false }
        resources { excludes += listOf("META-INF/LICENSE.md", "META-INF/NOTICE.md", "META-INF/mimetypes.default", "META-INF/mailcap.default", "META-INF/javamail.*") }
    }
}

dependencies {
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Googles neue Laufzeit für Sprachmodelle auf dem Handy (Nachfolger von MediaPipe LLM Inference).
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    implementation("com.google.android.gms:play-services-auth:21.6.0")
    implementation("com.sun.mail:android-mail:1.6.8")
    implementation("com.sun.mail:android-activation:1.6.8")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("org.json:json:20250517")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
