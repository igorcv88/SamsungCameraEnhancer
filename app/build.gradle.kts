plugins { id("com.android.application") }
val snapExperiment = providers.gradleProperty("SNAP_EXPERIMENT").map(String::toBoolean).orElse(false)
android {
    namespace = "com.igorcv88.samsungcameraenhancer"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = if (snapExperiment.get()) "com.igorcv88.snapchatcapture" else "com.igorcv88.samsungcameraenhancer"
        minSdk = 30
        targetSdk = 35
        versionCode = providers.gradleProperty("VERSION_CODE").orElse("5").get().toInt()
        versionName = providers.gradleProperty("VERSION_NAME").orElse("0.5.0-cadence-phase").get()
    }
    if (snapExperiment.get()) {
        sourceSets.getByName("main") {
            manifest.srcFile("src/snapExperiment/AndroidManifest.xml")
            assets.setSrcDirs(listOf("src/snapExperiment/assets"))
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        getByName("debug") { isMinifyEnabled = false }
        getByName("release") { isMinifyEnabled = false }
    }
}
dependencies {
    compileOnly("de.robv.android.xposed:api:82")
    testImplementation("junit:junit:4.13.2")
}
