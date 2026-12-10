plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}
val structuralLab = rootProject.file("tools/pdf-structural-evaluation")
val structuralTools = providers.gradleProperty("structuralTools").map { it == "true" }.orElse(false)
val engineAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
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
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.named("main") {
        kotlin.directories.add(structuralLab.resolve("android/src/main/java").absolutePath)
        aidl.directories.add(structuralLab.resolve("android/src/main/aidl").absolutePath)
        if (structuralTools.get()) {
            jniLibs.directories.add(structuralLab.resolve("work/jniLibs").absolutePath)
            assets.directories.add(structuralLab.resolve("work/notices").absolutePath)
        }
    }
    sourceSets.named("androidTest") {
        kotlin.directories.add(structuralLab.resolve("fixtures").absolutePath)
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
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.coroutines.android)
    implementation(libs.splashscreen)
    testImplementation(libs.junit)
}
