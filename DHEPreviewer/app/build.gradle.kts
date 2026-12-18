plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.dhepreviewer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.dhepreviewer"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildFeatures {
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.10"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
}

tasks.register<JavaExec>("generate-dhe-testfiles") {
    group = "dhe"
    description = "Generates DHE spike test files into ../generated/"
    dependsOn("compileDebugUnitTestKotlin")
    mainClass.set("com.example.dhepreviewer.encoder.GenerateDheTestFilesKt")
    classpath = tasks.named<Test>("testDebugUnitTest").get().classpath
    args("--samples=../../samples", "--out=../../generated")
}
