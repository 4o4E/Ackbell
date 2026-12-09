plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}
kotlin {
    androidLibrary { namespace = "chronos.reminders.client"; compileSdk = 36; minSdk = 26 }
    jvm(); jvmToolchain(17)
    sourceSets.commonMain.dependencies {
        api(project(":reminder-core")); api("androidx.room:room-runtime:2.8.4"); api("androidx.sqlite:sqlite-bundled:2.6.2")
    }
    sourceSets.getByName("androidMain").kotlin.srcDir("src/androidJvm/kotlin")
    sourceSets.getByName("jvmMain").kotlin.srcDir("src/androidJvm/kotlin")
    sourceSets.jvmTest.dependencies { implementation(kotlin("test")) }
}
dependencies {
    add("kspAndroid", "androidx.room:room-compiler:2.8.4")
    add("kspJvm", "androidx.room:room-compiler:2.8.4")
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
