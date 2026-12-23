import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release key lives outside the repository; see README ("Build").
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "tv.lume.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "tv.lume.launcher"
        minSdk = 26
        // -Plume.targetSdk=29 builds for a TV whose own system overlays are badly packed: Android then
        // refuses every newer app with "resources.arsc ... uncompressed and aligned". See README.
        targetSdk = (findProperty("lume.targetSdk") as String?)?.toInt() ?: 35
        versionCode = 6
        versionName = "2.1.0"
        resourceConfigurations += listOf("en", "ru")
    }

    signingConfigs {
        local.getProperty("lume.storeFile")?.let { path ->
            create("release") {
                storeFile = rootProject.file(path)
                storePassword = local.getProperty("lume.storePassword")
                keyAlias = local.getProperty("lume.keyAlias")
                keyPassword = local.getProperty("lume.keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // The dependency list is encrypted for Google Play and unreadable to anyone else; leave it out.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    lint { disable += setOf("ProtectedPermissions", "ExpiredTargetSdkVersion") }
}

dependencies {
    // Rows and grids made for remotes: they pin the focused item themselves. Brings only RecyclerView.
    implementation("androidx.leanback:leanback-grid:1.0.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")

    // Draws the QR code of a title's IMDb page. One small class, no network.
    implementation("io.nayuki:qrcodegen:1.8.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.google.code.gson:gson:2.11.0")
}
