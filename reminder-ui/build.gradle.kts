plugins {
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    androidLibrary {
        namespace = "chronos.reminders.ui"
        compileSdk = 36
        minSdk = 26
    }

    jvm()

    sourceSets {
        androidMain { kotlin.srcDir("src/androidJvm/kotlin") }
        jvmMain { kotlin.srcDir("src/androidJvm/kotlin") }
        commonMain.dependencies {
            api(project(":reminder-core"))
            implementation(compose.runtime)
            implementation(compose.animation)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
        }
        androidMain.dependencies { implementation("androidx.activity:activity-compose:1.13.0") }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies { implementation(compose.desktop.currentOs) }
    }
}
