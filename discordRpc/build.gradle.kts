plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.discord.socialsdk.rpc"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.android.compileSdkMinor.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }

    buildFeatures {
        aidl = true
    }
}
