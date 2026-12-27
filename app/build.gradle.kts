import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.odiousapps.btremote"
    ndkVersion = "30.0.16248370"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.odiousapps.btremote"
        minSdk = 34
        targetSdk = 37
        versionCode = 9
        versionName = "0.0.9"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
    buildFeatures {
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

// Typed tasks with Property inputs, so the configuration cache only stores file paths
// and never the AGP variant (which holds Project and Task references it can't serialise)
abstract class CopyBundleTask : DefaultTask() {
    @get:InputFile
    abstract val bundleFile: RegularFileProperty

    @get:OutputFile
    abstract val destinationFile: RegularFileProperty

    @TaskAction
    fun copy() {
        val destination = destinationFile.get().asFile
        // Copied rather than moved: signReleaseBundle fails on the next build if its output is gone
        bundleFile.get().asFile.copyTo(destination, overwrite = true)
        logger.lifecycle("copied bundle to $destination")
    }
}

// SingleArtifact.APK is a directory, since a variant can produce several APKs (ABI splits)
abstract class CopyApkTask : DefaultTask() {
    @get:InputFiles
    abstract val apkDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val destinationDirectory: DirectoryProperty

    @TaskAction
    fun copy() {
        val destDir = destinationDirectory.get().asFile
        apkDirectory.get().asFile.listFiles { f -> f.extension == "apk" }?.forEach { apk ->
            val destination = File(destDir, apk.name)
            apk.copyTo(destination, overwrite = true)
            logger.lifecycle("copied apk to $destination")
        }
    }
}

// Release builds also land in app/dist/ as r1btremote-<versionName>.apk/.aab, like the sibling projects
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val appName = "r1btremote"
        val versionName = variant.outputs.first().versionName
        val name = variant.name.replaceFirstChar { it.uppercase() }

        variant.outputs.forEach { it.outputFileName.set("$appName-${versionName.get()}.apk") }

        val copyBundle = tasks.register<CopyBundleTask>("copyBundle$name") {
            group = "build"
            description = "Copies the $name .aab to dist/$appName-<versionName>.aab"
            mustRunAfter("produce${name}BundleIdeListingFile")
            bundleFile.set(variant.artifacts.get(SingleArtifact.BUNDLE))
            destinationFile.set(layout.projectDirectory.file(versionName.map { "dist/$appName-$it.aab" }))
        }
        val copyApk = tasks.register<CopyApkTask>("copyApk$name") {
            group = "build"
            description = "Copies the $name apk(s) to dist/"
            apkDirectory.set(variant.artifacts.get(SingleArtifact.APK))
            destinationDirectory.set(layout.projectDirectory.dir("dist"))
        }

        // Hooked onto the standard tasks so Android Studio's build and signing flows run them too
        afterEvaluate {
            tasks.named("bundle$name") { finalizedBy(copyBundle) }
            tasks.named("assemble$name") { finalizedBy(copyApk) }
        }
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
}