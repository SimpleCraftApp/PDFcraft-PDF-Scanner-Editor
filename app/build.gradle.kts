import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}
val structuralLab = rootProject.file("tools/pdf-structural-evaluation")
val structuralTools = providers.gradleProperty("structuralTools").map { it == "true" }.orElse(false)
val ocrTools = providers.gradleProperty("ocrTools").map { it == "true" }.orElse(false).get()
val ocrWork = rootProject.file("tools/ocr-qualification/work")
require(!ocrTools || structuralTools.get()) { "OCR qualification requires structural tools." }
val engineAbis = if (ocrTools) listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val structuralAbi = providers.gradleProperty("structuralAbi").orNull
require(structuralAbi == null || (structuralTools.get() && structuralAbi in engineAbis))

android {
    namespace = "com.simplecraft.pdfcraft"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.simplecraft.pdfcraft"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-alpha.1"
        testInstrumentationRunner = "com.simplecraft.pdfcraft.documents.DocumentAccessInstrumentation"
        buildConfigField("boolean", "STRUCTURAL_TOOLS", structuralTools.get().toString())
        manifestPlaceholders["structuralTools"] = structuralTools.get().toString()
        manifestPlaceholders["ocrTools"] = ocrTools.toString()
        buildConfigField("boolean", "OCR_TOOLS", ocrTools.toString())
        if (structuralTools.get()) ndk.abiFilters.addAll(structuralAbi?.let(::listOf) ?: engineAbis)
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        if (structuralTools.get()) configureEach {
            proguardFiles(structuralLab.resolve("android/rules.pro"))
        }
        if (ocrTools) configureEach {
            proguardFiles("ocr-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.named("main") {
        kotlin.directories.add(if (ocrTools) "src/ocrRuntime/kotlin" else "src/noOcrRuntime/kotlin")
        if (ocrTools) assets.directories.add(ocrWork.resolve("assets").absolutePath)
        kotlin.directories.add(structuralLab.resolve("android/src/main/java").absolutePath)
        aidl.directories.add(structuralLab.resolve("android/src/main/aidl").absolutePath)
        if (structuralTools.get()) {
            jniLibs.directories.add(structuralLab.resolve("work/jniLibs").absolutePath)
            assets.directories.add(structuralLab.resolve("work/notices").absolutePath)
        }
    }
    sourceSets.named("androidTest") {
        kotlin.directories.add(structuralLab.resolve("fixtures").absolutePath)
        if (ocrTools) assets.directories.add(ocrWork.resolve("test-assets").absolutePath)
    }
    if (structuralTools.get()) ndkVersion = "28.2.13676358"
}

if (structuralTools.get()) {
    val checkStructuralArtifacts = tasks.register("checkStructuralArtifacts") {
        doLast {
            for (abi in structuralAbi?.let(::listOf) ?: engineAbis) {
                val dir = structuralLab.resolve("work/jniLibs/$abi")
                check(dir.resolve("libpdfcraft_structural.so").isFile &&
                    dir.resolve("qpdf-version.txt").takeIf { it.isFile }?.readText()?.trim() == "12.4.3") {
                    "Build the pinned QPDF 12.4.3 library for $abi first."
                }
            }
            check(structuralLab.resolve("work/notices/QPDF-NOTICE.txt").isFile) { "Prepare the structural lab notices first." }
        }
    }
    tasks.named("preBuild") { dependsOn(checkStructuralArtifacts) }
}

dependencies {
    if (ocrTools) implementation(files(ocrWork.resolve("tesseract4android-4.9.0.aar")))
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.coroutines.android)
    implementation(libs.splashscreen)
    testImplementation(libs.junit)
}

if (ocrTools) {
    val verifyOcrInputs = tasks.register("verifyOcrInputs") {
        val pinned = mapOf(
            "tesseract4android-4.9.0.aar" to "bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a",
            "assets/tessdata/eng.traineddata" to "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2",
        )
        inputs.files(pinned.keys.map(ocrWork::resolve))
        doLast {
            for ((relative, expected) in pinned) {
                val file = ocrWork.resolve(relative)
                check(file.isFile) { "Prepare the pinned OCR inputs with tools/ocr-qualification/prepare.ps1." }
                val actual = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { stream ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val size = stream.read(buffer)
                        if (size < 0) break
                        actual.update(buffer, 0, size)
                    }
                }
                check(actual.digest().joinToString("") { "%02x".format(it) } == expected) { "OCR input hash mismatch for $relative" }
            }
            check(ocrWork.resolve("assets/licenses").listFiles()?.size == 6) { "Prepare the OCR redistribution notices." }
        }
    }
    tasks.named("preBuild") { dependsOn(verifyOcrInputs) }
}
