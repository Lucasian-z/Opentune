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
 * starts, so one slow or refused download fails the whole class. CI fetches those runtimes ahead of
 * the tests with retries and points ROBOLECTRIC_DEPENDENCY_DIR at them (see .github/workflows/ci.yml);
 * the tests then read them from there and never touch the network. Unset locally, where downloading
 * as the tests need it is fine.
 */
providers.environmentVariable("ROBOLECTRIC_DEPENDENCY_DIR").orNull?.let { dir ->
    subprojects {
        tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
            systemProperty("robolectric.offline", "true")
            systemProperty("robolectric.dependency.dir", dir)
        }
    }
}
