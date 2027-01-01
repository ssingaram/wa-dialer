plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// VERSION holds major.minor; the build server adds the release number.
val release = (System.getenv("RELEASE_NUMBER") ?: "0").toInt()
val baseVersion = rootProject.file("VERSION").readText().trim()
val keyFile: String? = System.getenv("SIGNING_KEY_FILE")

android {
    namespace = "com.ssingaram.wadialer"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.ssingaram.wadialer"
        minSdk = 29
        targetSdk = 36
        versionCode = 1000 + release
        versionName = "$baseVersion.$release"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Android Auto shows apps from outside the Play Store only if they are media apps, so that is the default.
        // -PcarMode=template builds the calling-app screens instead, which work only when installed from Google Play.
        val template = findProperty("carMode") == "template"
        manifestPlaceholders["carDesc"] = if (template) "car_template" else "car_media"
        manifestPlaceholders["templateOn"] = "$template"
        manifestPlaceholders["mediaOn"] = "${!template}"
    }
    signingConfigs {
        if (keyFile != null) create("personal") {
            storeFile = file(keyFile)
            storePassword = System.getenv("SIGNING_PASSWORD")
            keyAlias = "wadialer"
            keyPassword = System.getenv("SIGNING_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("personal") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    // -Phelper builds the separate APK with the accessibility helper. Play Protect may block that one, so it is never the default.
    if (hasProperty("helper")) sourceSets.getByName("release").manifest.srcFile("src/helper/AndroidManifest.xml")
    lint { abortOnError = false }
}

dependencies {
    implementation(libs.media)
    implementation(libs.car.app)
    implementation(libs.car.projected)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    androidTestImplementation(libs.car.testing)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.rules)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.test.uiautomator)
}
