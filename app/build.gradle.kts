import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 빌드 번호는 app/version.properties 에서 읽는다
val buildNumber = Properties()
    .apply { file("version.properties").inputStream().use { load(it) } }
    .getProperty("build").toInt()

// 서명 키는 저장소에 넣지 않는다. 파일 위치: 환경변수 MBT_SIGNING, 없으면 ~/.mbt-keys/signing.properties
val signingFile = File(System.getenv("MBT_SIGNING") ?: "${System.getProperty("user.home")}/.mbt-keys/signing.properties")
val signing = Properties().apply { if (signingFile.isFile) signingFile.inputStream().use { load(it) } }

android {
    namespace = "com.mbt.keyboard"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mbt.keyboard"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }

    signingConfigs {
        getByName("debug") {
            if (signingFile.isFile) {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            isDebuggable = false
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // 로컬 환경에서 Maven Central 직접 다운로드가 제한될 때를 대비한 미러
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/")
            it.systemProperty("robolectric.dependency.repo.id", "gcs-mirror")
        }
    }
}

// 키가 없으면 임시 디버그 키로 조용히 서명하지 않고 APK 생성을 멈춘다 (단위 테스트는 가능)
tasks.matching { it.name == "packageDebug" || it.name == "packageRelease" }.configureEach {
    val hasKey = signingFile.isFile
    doFirst { check(hasKey) { "서명 설정 파일이 없습니다 (MBT_SIGNING 또는 ~/.mbt-keys/signing.properties)" } }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
