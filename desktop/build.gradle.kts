plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// A mesma versão do Android, para os dois lados se reconhecerem na tela.
val synandVersion = rootProject.file("release/versao.txt").readText().trim()

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.coroutines.core)
    implementation(libs.zxing.core)
    implementation(libs.jmdns)
    // Só decodificar: o build padrão do FFmpeg do Bytedeco é LGPL v3 (o GPL
    // fica no classificador "-gpl", que não usamos). Nada de x264 aqui.
    implementation(libs.ffmpeg)
    implementation(libs.javacpp)
    runtimeOnly(variantOf(libs.ffmpeg) { classifier("linux-x86_64") })
    runtimeOnly(variantOf(libs.ffmpeg) { classifier("windows-x86_64") })
    runtimeOnly(variantOf(libs.javacpp) { classifier("linux-x86_64") })
    runtimeOnly(variantOf(libs.javacpp) { classifier("windows-x86_64") })
    testImplementation(libs.junit)
}

compose.desktop {
    application {
        mainClass = "synand.desktop.MainKt"
        jvmArgs += "-Dsynand.version=$synandVersion"
        nativeDistributions {
            // Sem assinatura paga por enquanto: no Windows o SmartScreen mostra
            // "editor desconhecido", mas instala. AppImage entra na rodada de
            // lançamento (o jpackage não gera AppImage; o .deb cobre o Linux).
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
            )
            packageName = "Synand"
            packageVersion = synandVersion
            // Avisos e textos de licença do FFmpeg (LGPL v3) e do JavaCPP
            // (Apache 2.0) dentro do instalador: tudo em resources/common
            // entra no .exe e no .deb, na pasta de recursos do aplicativo
            // instalado (licencas/AVISOS.txt e os textos completos).
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            description = "Veja e controle seu celular ou tablet Android pelo computador, na rede de casa."
            vendor = "Nabikendo"
            windows {
                menuGroup = "Synand"
                perUserInstall = true
            }
            linux {
                menuGroup = "Synand"
                appCategory = "Network"
            }
        }
    }
}

tasks.withType<Test> {
    // Os testes puros não abrem janela nem socket.
    systemProperty("java.awt.headless", "true")
}
