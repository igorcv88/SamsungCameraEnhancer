plugins { id("com.android.application") }
android {
    namespace = "com.igorcv88.samsungcameraenhancer"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.igorcv88.samsungcameraenhancer"
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0-front-video"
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
