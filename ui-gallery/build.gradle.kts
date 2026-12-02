plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":reminder-ui"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.components.resources)
    implementation(compose.foundation)
    testImplementation(kotlin("test"))
}
compose.resources { packageOfResClass = "gallery.resources" }
compose.desktop { application { mainClass = "gallery.GalleryKt" } }
