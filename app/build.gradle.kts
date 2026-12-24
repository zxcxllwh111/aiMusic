import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.aimusic.player"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aimusic.player"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        // 网关签名密钥不入库：从 local.properties（已 gitignore）或环境变量读取
        val qingtingSignSecret = Properties().apply {
            val file = rootProject.file("local.properties")
            if (file.exists()) file.inputStream().use { load(it) }
        }.getProperty("QINGTING_SIGN_SECRET")
            ?: System.getenv("QINGTING_SIGN_SECRET")
            ?: ""
        buildConfigField("String", "QINGTING_SIGN_SECRET", "\"${qingtingSignSecret.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }

    val keystoreProps = Properties().apply {
        val file = rootProject.file("local.properties")
        if (file.exists()) file.inputStream().use { load(it) }
    }
    fun keystoreProp(key: String, env: String): String? =
        keystoreProps.getProperty(key) ?: System.getenv(env)

    signingConfigs {
        create("release") {
            storeFile = keystoreProp("RELEASE_STORE_FILE", "RELEASE_STORE_FILE")?.let { file(it) }
            storePassword = keystoreProp("RELEASE_STORE_PASSWORD", "RELEASE_STORE_PASSWORD")
            keyAlias = keystoreProp("RELEASE_KEY_ALIAS", "RELEASE_KEY_ALIAS")
            keyPassword = keystoreProp("RELEASE_KEY_PASSWORD", "RELEASE_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // 迁移自测要读 app/schemas 里导出的旧版本 JSON，把路径传给测试进程
                test.systemProperty("room.schemaLocation", "$projectDir/schemas")
                // Robolectric 首次运行要下载 android-all（默认走 Maven Central，这台机器到不了），
                // 指到和 Gradle 相同的阿里云镜像
                test.systemProperty("robolectric.dependency.repo.id", "aliyun")
                test.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven.aliyun.com/repository/public",
                )
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// 纯 Kotlin 工程：app/src 下没有任何 .java 源码，javac 任务只会是 NO-SOURCE，
// 直接关掉，省一次无意义的任务调度（KSP、打包、测试只依赖 Kotlin 产物）
tasks.withType<JavaCompile>().configureEach { enabled = false }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    // 迁移自测：Robolectric 让 Room 能在这个 JVM 里跑起来（不用真机/模拟器）
    testImplementation(libs.robolectric)
}
