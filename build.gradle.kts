plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Keep Gradle build outputs outside OneDrive to prevent Windows file-lock errors
val localBuildRoot = File(System.getProperty("java.io.tmpdir"), "projectbiz-gradle-build")
allprojects {
    layout.buildDirectory.set(File(localBuildRoot, project.name))
}
