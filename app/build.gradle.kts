import java.net.URL
import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "ir.emamreza.records"
    compileSdk = 36

    defaultConfig {
        applicationId = "ir.emamreza.records"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 3
        versionName = "1.1.0"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("user") {
            dimension = "edition"
            buildConfigField("boolean", "ADMIN_EDITION", "false")
        }
        create("admin") {
            dimension = "edition"
            applicationIdSuffix = ".admin"
            buildConfigField("boolean", "ADMIN_EDITION", "true")
        }
    }


    // A single, persistent release key is required for install-over-existing-app updates.
    // Configure the ANDROID_* environment variables in CI; never commit the keystore.
    val releaseStorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    val releaseStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")

    if (!releaseStorePath.isNullOrBlank() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()
    ) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
        buildTypes {
            getByName("release") {
                signingConfig = signingConfigs.getByName("release")
                isMinifyEnabled = false
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    implementation("net.zetetic:sqlcipher-android:4.22.0")
    implementation("androidx.sqlite:sqlite:2.7.0")
    ksp("androidx.room:room-compiler:2.8.4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}


// Bundle the shrine photograph and Nastaliq font at build time so the installed app works offline.
val shrineImageAsset = layout.projectDirectory.file("src/main/res/drawable-nodpi/imam_reza_shrine.jpg")
val nastaliqFontAsset = layout.projectDirectory.file("src/main/res/font/noto_nastaliq_urdu.ttf")
val nastaliqLicenseAsset = layout.projectDirectory.file("src/main/assets/licenses/NotoNastaliqUrdu-OFL.txt")
val prepareAppBrandAssets by tasks.registering {
    outputs.files(shrineImageAsset, nastaliqFontAsset, nastaliqLicenseAsset)
    doLast {
        fun downloadAsset(url: String, target: File) {
            if (target.isFile && target.length() > 500L) return
            target.parentFile.mkdirs()
            val connection = URL(url).openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "EmamRezaAndroidBuild/1.0")
            }
            connection.getInputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            check(target.isFile && target.length() > 500L) { "Brand asset download was incomplete: $target" }
        }
        downloadAsset(
            "https://commons.wikimedia.org/wiki/Special:FilePath/The_Golden_Dome_of_Imam_Reza_shrine_-_21_March_2018_(13970101_0339269).jpg",
            shrineImageAsset.asFile
        )
        downloadAsset(
            "https://raw.githubusercontent.com/google/fonts/main/ofl/notonastaliqurdu/NotoNastaliqUrdu%5Bwght%5D.ttf",
            nastaliqFontAsset.asFile
        )
        downloadAsset(
            "https://raw.githubusercontent.com/google/fonts/main/ofl/notonastaliqurdu/OFL.txt",
            nastaliqLicenseAsset.asFile
        )
    }
}
tasks.named("preBuild").configure { dependsOn(prepareAppBrandAssets) }
