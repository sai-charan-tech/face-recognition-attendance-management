// ╔══════════════════════════════════════════════════════════╗
// ║   AI Face Attendance System — Root build.gradle.kts      ║
// ║   Project: AttendanceFrontend                            ║
// ╚══════════════════════════════════════════════════════════╝

plugins {
    id("com.android.application")    version "8.2.2" apply false
    id("com.android.library")        version "8.2.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
}

// ── Clean task ────────────────────────────────────────────────
tasks.register("clean", Delete::class) {
    delete(rootProject.buildDir)
}