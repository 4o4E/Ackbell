import org.gradle.api.tasks.bundling.Zip

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

group = "chronos.reminders"
val productVersion = providers.gradleProperty("ackbellVersion").get()
version = productVersion

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":reminder-core"))
    testImplementation(kotlin("test"))
    implementation(project(":reminder-client"))
    implementation(project(":reminder-ui"))
    implementation(compose.desktop.currentOs)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
}

val nativeProject = layout.projectDirectory.dir("native")
val nativePublishDir = layout.buildDirectory.dir("native-bridge/publish")
val publishWindowsBridge by tasks.registering(Exec::class) {
    inputs.files(fileTree(nativeProject) {
        exclude("bin/**", "obj/**", "**/bin/**", "**/obj/**")
        include("**/*")
    })
    outputs.dir(nativePublishDir)
    workingDir(rootProject.projectDir)
    commandLine(
        "dotnet", "publish", nativeProject.file("ChronosToastBridge.csproj").asFile.absolutePath,
        "--configuration", "Release", "--runtime", "win-x64", "--self-contained", "true",
        "--output", nativePublishDir.get().asFile.absolutePath
    )
}

val nativeBridgeArchive by tasks.registering(Zip::class) {
    dependsOn(publishWindowsBridge)
    from(nativePublishDir)
    archiveFileName.set("ChronosToastBridge.zip")
    destinationDirectory.set(layout.buildDirectory.dir("native-bridge/archive"))
}

tasks.processResources {
    inputs.property("ackbellVersion", productVersion)
    filesMatching("ackbell-version.txt") { expand("ackbellVersion" to productVersion) }
    dependsOn(nativeBridgeArchive)
    from(nativeBridgeArchive.flatMap { it.archiveFile }) { into("native") }
}

compose.desktop {
    application {
        mainClass = "chronos.reminders.desktop.MainKt"
        nativeDistributions {
            modules("java.sql", "jdk.unsupported", "jdk.crypto.ec")
            packageName = "Ackbell"
            packageVersion = project.version.toString()
            description = "Ackbell multi-device reminders"
        }
    }
}
