import com.android.build.api.dsl.ApplicationExtension

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// A chave fica fora do repositório, que é público. Sem ela, o APK sai com a chave de depuração.
val signingFile = providers.environmentVariable("SYNAND_KEYSTORE").orNull?.let(::file)
val signingPassword = providers.environmentVariable("SYNAND_KEYSTORE_PASSWORD").orNull

val appVersion = providers.fileContents(rootProject.layout.projectDirectory.file("release/versao.txt")).asText.get().trim()

extensions.configure<ApplicationExtension> {
    namespace = "io.github.nabikendo.synand"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.nabikendo.synand"
        minSdk = 33
        // Com alvo 37, o app teria que pedir a permissão de rede local; com 36 ela já vem concedida.
        targetSdk = 36
        // 1.2.3 vira 10203: cresce junto com a versão, como o Android exige para atualizar.
        versionCode = appVersion.split(".").fold(0) { code, part -> code * 100 + part.toInt() }
        versionName = appVersion
        // O leitor de texto traz uma biblioteca grande por processador. Celulares, tablets e TVs são ARM.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        testInstrumentationRunner = "io.github.nabikendo.synand.TestRunner"
    }

    signingConfigs {
        if (signingFile != null) {
            create("synand") {
                storeFile = signingFile
                storePassword = signingPassword
                keyAlias = "synand"
                keyPassword = signingPassword
            }
        }
    }

    buildTypes {
        debug {
            // O emulador do CI.
            ndk { abiFilters += "x86_64" }
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("synand") ?: signingConfigs.getByName("debug")
        }
    }

    // O Android passa a oferecer o idioma do app nas configurações dele.
    androidResources { generateLocaleConfig = true }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += listOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/{LICENSE,NOTICE}*")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.coroutines.android)
    implementation(libs.zxing.core)
    implementation(libs.mlkit.text)
    // Piloto isolado numa tela de comparação (LiquidGlassPilot.kt): Apache 2.0.
    implementation(libs.liquidglass)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
