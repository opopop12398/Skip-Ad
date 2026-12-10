import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.ApplicationVariant
import com.android.build.api.variant.impl.VariantOutputImpl
import li.gkd.gradle.BuildAssetAdapter
import li.gkd.gradle.BuildAssetVariant
import li.gkd.gradle.GenerateSourcePathsTask
import li.gkd.gradle.buildProperty
import li.gkd.gradle.configureBuildAssets
import li.gkd.gradle.getOrCreateSigningConfigs
import li.gkd.gradle.gitInfo
import li.gkd.gradle.releaseBuildKey

val gitInfo = project.gitInfo

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.codeorigin)
}

android {
    namespace = "li.gkd.android"
    defaultConfig {
        applicationId = "com.zai.adshield"
        versionCode = rootProject.extra["gkdVersionCode"] as Int
        versionName = rootProject.extra["gkdVersionName"] as String

        androidResources {
            localeFilters += listOf("zh", "en")
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        manifestPlaceholders["buildKey"] = ""
        manifestPlaceholders["commitId"] = gitInfo.commitId
        manifestPlaceholders["commitTime"] = gitInfo.commitTime
        manifestPlaceholders["tagName"] = gitInfo.tagName.orEmpty()
    }

    val signing = project.getOrCreateSigningConfigs(signingConfigs)

    buildTypes {
        all {
            vcsInfo.include = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            signingConfig = signing.gkd
            applicationIdSuffix = ".debug"
        }
    }

    /* ═══ v2.1.32 签名铁闸（v2.1.31 召回事故根治 · 用户指令「永久记录
     * 此问题，不要再出现」）═══
     * 事故：GKD_STORE_FILE 构建属性缺失时 GkdSigning.resolveSigningConfig
     * 静默回退 debug keystore → v2.1.31 以 CN=Android Debug 签名发布 →
     * 全体用户覆盖安装 INSTALL_FAILED_UPDATE_INCOMPATIBLE(-7) 被迫召回。
     * v8.1.8 同型事故后仅靠发布流程人工注入属性（纪律未硬化），本次升级
     * 为构建期硬闸：**任何 release 变体构建，gkd 签名 storeFile 必须指向
     * android-app/keystore/adshield.keystore（官方证书
     * 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79），
     * 否则配置阶段直接失败**——不允许任何路径产出非官方签名的 release。
     * 正确构建入口：scripts/release-build.sh（GKD_* 四属性注入 + 构建后
     * 证书/versionName 无后缀/versionCode 递增三验证，唯一发布通道）。
     * debug buildType 不受影响（开发调试照常）。 */
    afterEvaluate {
        val officialStore = rootProject.file("../android-app/keystore/adshield.keystore")
        if (!officialStore.isFile) {
            throw GradleException(
                "签名铁闸：官方 keystore 缺失（$officialStore）——" +
                    "请确认仓库完整克隆（android-app/keystore 不进 git 但随发布环境在位）",
            )
        }
        val gkdStore = signing.gkd.storeFile
        val isDebugFallback = gkdStore == null ||
            gkdStore == signingConfigs.getByName("debug").storeFile ||
            gkdStore.absolutePath.contains(".android/debug.keystore")
        if (isDebugFallback || gkdStore?.canonicalFile != officialStore.canonicalFile) {
            throw GradleException(
                "签名铁闸（v2.1.31 事故根治）：release 变体签名不是官方 keystore。\n" +
                    "  当前 gkd.storeFile = ${gkdStore}\n" +
                    "  要求 = $officialStore\n" +
                    "  根因：GKD_STORE_FILE 构建属性未注入时 GkdSigning 静默回退 debug 签名。\n" +
                    "  修复：用 scripts/release-build.sh 构建（自动注入 GKD_* 四属性），或手动：\n" +
                    "  -PGKD_STORE_FILE=../../android-app/keystore/adshield.keystore " +
                    "-PGKD_STORE_PASSWORD=adshield2026 -PGKD_KEY_ALIAS=adshield -PGKD_KEY_PASSWORD=adshield2026",
            )
        }
    }
    productFlavors {
        flavorDimensions += "channel"
        create("gkd") {
            isDefault = true
            signingConfig = signing.gkd
        }
        create("play") {
            signingConfig = signing.play
        }
        all {
            dimension = flavorDimensions.first()
            manifestPlaceholders["channel"] = name
        }
    }

    // https://github.com/LSPosed/AndroidHiddenApiBypass
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    // https://priv-kit.pages.dev/zh/guide/getting-started#native-library-packaging
    packaging.jniLibs.useLegacyPackaging = true
    packaging.resources.excludes +=
        setOf(
            "META-INF/**",
            "DebugProbesKt.bin",
        )
}

val androidBuildAssetAdapter =
    BuildAssetAdapter<ApplicationAndroidComponentsExtension, ApplicationVariant>(
        onVariants = { components, buildType, action ->
            val selector =
                if (buildType == null) {
                    components.selector().all()
                } else {
                    components.selector().withBuildType(buildType)
                }
            components.onVariants(selector, action)
        },
        addGeneratedSourceDirectory = { variant, task ->
            variant.sources.assets?.addGeneratedSourceDirectory(
                task,
                GenerateSourcePathsTask::outputDirectory,
            )
        },
        describe = { variant ->
            val flavorName = variant.productFlavors.single { it.first == "channel" }.second
            val mainOutput = variant.outputs.single()
            BuildAssetVariant(
                name = variant.name,
                flavor = flavorName,
                buildType = requireNotNull(variant.buildType),
                mappingFile =
                    variant.artifacts.get(
                        SingleArtifact.OBFUSCATION_MAPPING_FILE,
                    ),
                versionCode = mainOutput.versionCode,
                versionName = mainOutput.versionName,
            )
        },
        computeTaskName = { variant, action, subject ->
            variant.computeTaskName(action, subject)
        },
    )

configureBuildAssets(
    androidComponents = androidComponents,
    adapter = androidBuildAssetAdapter,
)

androidComponents.onVariants(
    androidComponents.selector().withBuildType("release"),
) { variant ->
    val flavorName = variant.productFlavors.single { it.first == "channel" }.second
    variant.manifestPlaceholders.put(
        "buildKey",
        project.releaseBuildKey(flavorName, gitInfo.commitId),
    )
}

if (buildProperty("GKD_RENAME_PACKAGE_FLAG").isPresent) {
    androidComponents.onVariants { variant ->
        variant.outputs.onEach { output ->
            output as VariantOutputImpl
            output.outputFileName = "gkd-v${output.versionName.get()}.apk"
        }
    }
}

dependencies {
    implementation(project(":gkd-app"))
}
