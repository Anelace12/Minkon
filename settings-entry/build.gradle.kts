plugins { alias(libs.plugins.android.application) }

android {
    namespace = "app.minkon.settingsshortcut"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.minkon.settingsshortcut"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "1.2"
    }
    signingConfigs {
        create("minkon") {
            val password = providers.environmentVariable("MINKON_STORE_PASSWORD").orNull
                ?: rootProject.file("keystore/release.password").takeIf { it.isFile }?.readText()?.trim()
            val key = rootProject.file("keystore/minkon-release.p12")
            if (key.isFile && !password.isNullOrEmpty()) {
                storeFile = key
                storeType = "PKCS12"
                storePassword = password
                keyAlias = "minkon"
                keyPassword = password
            }
        }
    }
    buildTypes {
        named("release") { signingConfig = signingConfigs.getByName("minkon").takeIf { it.storeFile?.isFile == true } }
        named("debug") { applicationIdSuffix = ".debug" }
    }
}
