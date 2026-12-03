plugins { id("com.android.application") }
android {
    namespace = "com.igorcv88.samsungcameraenhancer"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.igorcv88.samsungcameraenhancer"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-audit"
    }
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
