plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ktfmt)
    alias(libs.plugins.kotlinx.serialization)
}

fun parseVersion(versionName: String): List<Int> {
    val parts = versionName.split(".").map { it.toIntOrNull() ?: error("Invalid version part in $versionName") }
    require(parts.size == 4) { "Version name must have exactly 4 parts: MAJ.MIN.REV.BUILD" }
    val (maj, min, rev, build) = parts
    require(maj in 0..99 && min in 0..99 && rev in 0..9 && build in 0..9999) {
        "Version parts out of range: MAJ[0-99], MIN[0-99], REV[0-9], BUILD[0-9999]"
    }
    return parts
}

val versionNameValue: String by lazy {
    val value = project.findProperty("versionName")?.toString() ?: "10.9.0.0000"
    println("versionName: $value")
    value
}

val versionCodeValue: Int by lazy {
    val (maj, min, rev, build) = parseVersion(versionNameValue)
    val value = (maj * 10000000) + (min * 100000) + (rev * 10000) + build
    println("versionCode: $value")
    value
}

val versionFilename: String by lazy {
    val (maj, min, rev, build) = parseVersion(versionNameValue)
    val shaShort = project.findProperty("sha_short")?.toString()
    val value = if (shaShort != null) "$maj.$min.$rev-$build-$shaShort" else "$maj.$min.$rev-$build"
    println("versionFilename: $value")
    value
}

val repoDir: File = rootProject.projectDir.parentFile.parentFile

val portableBundleDir: String? = project.providers.gradleProperty("portableBundle").orNull?.takeIf { it.isNotBlank() }

tasks {
    val copyLibs by
        registering(Copy::class) {
            val destinationDir = file("$projectDir/src/main/jniLibs/arm64-v8a")
            doFirst { destinationDir.listFiles()?.forEach { it.deleteRecursively() } }
            from(repoDir.resolve("build/android-arm64-v8a")) { include("**.so") }
            into(destinationDir)
        }

    // Built-in template/example tables (~40 MB). Only shipped in the mobile flavor: the Quest build ships with
    // no tables and reads them from /sdcard/vpx instead.
    val tableTemplates = listOf("blankTable.vpz/**", "exampleTable.vpz/**", "lightSeqTable.vpz/**", "strippedTable.vpz/**")

    val copyAssets by
        registering(Copy::class) {
            val destinationDir = file("$projectDir/src/main/assets")
            doFirst { destinationDir.listFiles()?.forEach { it.deleteRecursively() } }
            from(repoDir.resolve("src/assets")) {
                into("assets")
                exclude(tableTemplates)
            }
            from(repoDir.resolve("src/scripts")) { into("scripts") }
            from(repoDir.resolve("plugins/nixie/layouts")) { into("plugins/nixie/layouts") }
            from(repoDir.resolve("plugins/flexdmd/assets")) { into("plugins/flexdmd/assets") }
            from(repoDir.resolve("plugins/inspector/assets")) { into("plugins/inspector/assets") }
            into(destinationDir)
        }

    val copyMobileTableTemplates by
        registering(Copy::class) {
            val destinationDir = file("$projectDir/src/mobile/assets")
            doFirst { destinationDir.listFiles()?.forEach { it.deleteRecursively() } }
            from(repoDir.resolve("src/assets")) {
                into("assets")
                include(tableTemplates)
            }
            into(destinationDir)
        }

    preBuild { dependsOn(copyLibs, copyAssets, copyMobileTableTemplates) }
}

android {
    namespace = "org.vpinball.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "org.vpinball.vpinball_bgfx"
        minSdk = 33
        targetSdk = 36
        versionCode = versionCodeValue
        versionName = versionNameValue

        vectorDrawables { useSupportLibrary = true }

        ndk { abiFilters += "arm64-v8a" }
    }

    flavorDimensions += "platform"
    productFlavors {
        create("quest") {
            dimension = "platform"
            buildConfigField("boolean", "IS_QUEST", "true")
            if (project.providers.gradleProperty("questGlesTest").orNull == "true") {
                applicationIdSuffix = ".gles"
                resValue("string", "app_name", "Visual Pinball X GLES Test")
            }
        }
        create("mobile") {
            dimension = "platform"
            buildConfigField("boolean", "IS_QUEST", "false")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file("$projectDir/vpinball.jks")
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ANDROID_KEY_ALIAS")
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig =
                if (System.getenv("ANDROID_KEYSTORE_PASSWORD") != null && file("$projectDir/vpinball.jks").exists())
                    signingConfigs.getByName("release")
                else signingConfigs.getByName("debug") // local fallback when no release keystore
        }
    }

    sourceSets { named("main") { jniLibs.srcDir("src/main/jniLibs") } }

    // Portable Quest build: -PportableBundle=<dir> where <dir>/bundle/{tables,roms,nvram} holds the content
    // unpacked into /sdcard/vpx on first launch (see BundleInstaller.kt)
    portableBundleDir?.let { dir -> sourceSets { named("quest") { assets.srcDir(dir) } } }
    androidResources { noCompress += listOf("zip", "vpx") }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
        compose = true
        resValues = project.providers.gradleProperty("questGlesTest").orNull == "true"
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

base { archivesName.set("VPinballX_BGFX-$versionFilename" + if (portableBundleDir != null) "-portable" else "") }

ktfmt {
    kotlinLangStyle()
    maxWidth.set(150)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.material3)
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.ui.tooling.preview)
    debugImplementation(libs.ui.tooling)

    implementation(libs.androidx.browser)
    implementation(libs.haze)
    implementation(libs.haze.blur)

    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.koin.compose)
    implementation(libs.koin.compose.navigation)
}
