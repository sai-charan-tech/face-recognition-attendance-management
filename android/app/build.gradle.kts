// ╔══════════════════════════════════════════════════════════╗
// ║   AI Face Attendance System — app/build.gradle.kts       ║
// ║   FIX: Removed implementation(project(":opencv"))        ║
// ║   OpenCV is bundled via AAR / native libs instead        ║
// ╚══════════════════════════════════════════════════════════╝

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {

    namespace   = "com.example.attendancefrontend"
    compileSdk  = 34

    defaultConfig {
        applicationId = "com.example.attendancefrontend"
        minSdk     = 24
        targetSdk  = 34
        versionCode = 1
        versionName = "2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        multiDexEnabled = true
        vectorDrawables.useSupportLibrary = true
    }

    buildTypes {
        debug {
            isDebuggable   = true
            isMinifyEnabled = false
        }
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

    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/NOTICE.md",
                "META-INF/LICENSE.md",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/NOTICE",
                "META-INF/INDEX.LIST",
                "META-INF/MANIFEST.MF",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.forkOptions.memoryMaximumSize = "2g"
}

dependencies {

    // AndroidX Core
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.activity:activity:1.8.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.cardview:cardview:1.0.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.multidex:multidex:2.0.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // Material Design
    implementation("com.google.android.material:material:1.11.0")

    // CameraX
    val cameraxVersion = "1.3.1"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // Networking
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // JSON
    implementation("org.json:json:20231013")
    implementation("com.google.code.gson:gson:2.10.1")

    // Glide
    implementation("com.github.bumptech.glide:glide:4.16.0")
    annotationProcessor("com.github.bumptech.glide:compiler:4.16.0")

    // GPS
    implementation("com.google.android.gms:play-services-location:21.2.0")

    // Charts (requires jitpack.io in settings.gradle.kts)
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")

    // Circular ImageView
    implementation("de.hdodenhof:circleimageview:3.1.0")

    // JavaMail for Android
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")

    // ─────────────────────────────────────────────────────────
    // OpenCV:  DO NOT use implementation(project(":opencv"))
    //          unless you have physically imported the OpenCV
    //          SDK as a module. Instead, the OpenCV AAR should
    //          be placed in app/libs/ and referenced like this:
    //   implementation(files("libs/opencv-4.8.0-android-sdk.aar"))
    //
    // Until you add the AAR, comment out the line above.
    // Face detection / recognition calls are sent to the Flask
    // backend via ApiClient — the Android side only captures
    // frames and sends JPEG bytes over HTTP.
    // ─────────────────────────────────────────────────────────
    // implementation(files("libs/opencv-4.8.0-android-sdk.aar"))

    // Guava (ListenableFuture for CameraX)
    implementation("com.google.guava:guava:32.1.3-android")

    // Testing
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}