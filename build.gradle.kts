// Top-level build file where you can add configuration options common to all sub-projects/modules.

/*
 * Outro's version, for every module that reports one. It starts at 0.5.0, and each packaging
 * build moves the patch and the version code up by one so no two APKs are the same build: CI's
 * packaging job passes its run number in OUTRO_BUILD_NUMBER for that step, and nothing is ever
 * written back to the repo, so a build can't set off another one. Building locally gives the
 * base as it stands. Passing -PversionName=0.5.7 -PversionCode=107, or APP_VERSION_NAME /
 * APP_VERSION_CODE, sets both by hand.
 */
val outroBaseVersionName = "0.5.0"
val outroBaseVersionCode = 100
val outroBuildStep = providers.environmentVariable("OUTRO_BUILD_NUMBER").orNull?.toIntOrNull() ?: 0
val outroNameOverride = providers.gradleProperty("versionName").orNull
    ?: providers.environmentVariable("APP_VERSION_NAME").orNull
val outroCodeOverride = (providers.gradleProperty("versionCode").orNull
    ?: providers.environmentVariable("APP_VERSION_CODE").orNull)?.toIntOrNull()
extra["outroVersionName"] = outroNameOverride
    ?: outroBaseVersionName.substringBeforeLast('.') + "." +
        ((outroBaseVersionName.substringAfterLast('.').toIntOrNull() ?: 0) + outroBuildStep)
extra["outroVersionCode"] = outroCodeOverride ?: (outroBaseVersionCode + outroBuildStep)

plugins {
    id("com.android.application") version "8.10.1" apply false
    id("com.android.library") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.10" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.10" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.10" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.4.10" apply false
    id("org.jetbrains.compose") version "1.12.2" apply false
}

/*
 * Robolectric downloads the Android runtime it runs a test class against the first time that class
 * starts, so one slow or refused download fails that whole class. `copyRobolectricRuntimes` puts the
 * three versions the tests ask for (API 35 for almost all of them, API 30 for a handful, API 26 for
 * the library module's own floor) where CI can point the tests at with ROBOLECTRIC_DEPENDENCY_DIR;
 * the tests then read them from there and never touch the network. It goes through Gradle, so the
 * runtimes come out of Gradle's cache once they are there. Unset locally, where downloading them as
 * the tests need them is fine.
 */
val robolectricRuntimes = listOf(
    "15-robolectric-13954326-i7", // API 35, which almost every test asks for
    "11-robolectric-6757853-i7", // API 30, which a handful do
    "8.0.0_r4-robolectric-r1-i7", // API 26, the library module's own floor
).map { version ->
    // One configuration each: Gradle would pick the newest of the three and drop the others, as
    // they are one module under three versions.
    configurations.detachedConfiguration(
        dependencies.create("org.robolectric:android-all-instrumented:$version"),
    ).apply { isTransitive = false }
}
tasks.register<Copy>("copyRobolectricRuntimes") {
    description = "Puts the Android runtimes Robolectric's tests need where CI can read them offline."
    into(layout.buildDirectory.dir("robolectric"))
    from(robolectricRuntimes)
}

providers.environmentVariable("ROBOLECTRIC_DEPENDENCY_DIR").orNull?.let { dir ->
    subprojects {
        tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
            systemProperty("robolectric.offline", "true")
            systemProperty("robolectric.dependency.dir", dir)
        }
    }
}
