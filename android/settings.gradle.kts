// ╔══════════════════════════════════════════════════════════╗
// ║   AI Face Attendance System — settings.gradle.kts        ║
// ║   FIX: Removed include(":opencv") — no module exists     ║
// ╚══════════════════════════════════════════════════════════╝

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Required for MPAndroidChart + CircleImageView
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "Attendancefrontend"
include(":app")

// ── OpenCV ────────────────────────────────────────────────────
// ONLY uncomment the line below after you physically import
// the OpenCV Android SDK as a module via:
//   File → New → Import Module → /path/to/OpenCV-android-sdk/sdk
// include(":opencv")