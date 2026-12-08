plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization")
}
kotlin {
    androidLibrary { namespace = "chronos.reminders.core"; compileSdk = 36; minSdk = 26 }
    jvm()
    jvmToolchain(17)
    sourceSets.getByName("androidMain").kotlin.srcDir("src/androidJvm/kotlin")
    sourceSets.getByName("jvmMain").kotlin.srcDir("src/androidJvm/kotlin")
    sourceSets.getByName("jvmMain").resources.srcDir(rootProject.file("app/src/main/assets"))
    sourceSets.commonMain.dependencies {
        api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
        api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
