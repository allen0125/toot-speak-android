package com.allen0125.tootspeak.speech

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/** Phone makers whose speech stacks behave differently enough to need their own advice. */
enum class DeviceVendor(val display: String) {
    GOOGLE("Google Pixel"),
    SAMSUNG("三星"),
    XIAOMI("小米 / Redmi / POCO"),
    HUAWEI("华为"),
    HONOR("荣耀"),
    OPPO("OPPO / 一加 / realme"),
    VIVO("vivo / iQOO"),
    MOTOROLA("摩托罗拉 / 联想"),
    OTHER("其他品牌"),
    ;

    companion object {
        fun fromBuild(manufacturer: String = Build.MANUFACTURER, brand: String = Build.BRAND): DeviceVendor {
            val m = "${manufacturer.lowercase()} ${brand.lowercase()}"
            return when {
                "google" in m -> GOOGLE
                "samsung" in m -> SAMSUNG
                "xiaomi" in m || "redmi" in m || "poco" in m -> XIAOMI
                "honor" in m -> HONOR
                "huawei" in m -> HUAWEI
                "oppo" in m || "oneplus" in m || "realme" in m -> OPPO
                "vivo" in m || "iqoo" in m -> VIVO
                "motorola" in m || "lenovo" in m -> MOTOROLA
                else -> OTHER
            }
        }

        /** Which company publishes a recognition service, from its package name. */
        fun ofPackage(packageName: String): DeviceVendor? {
            val p = packageName.lowercase()
            return when {
                p.startsWith("com.google.") -> GOOGLE
                p.startsWith("com.samsung.") || p.startsWith("com.sec.") -> SAMSUNG
                p.startsWith("com.miui.") || p.startsWith("com.xiaomi.") -> XIAOMI
                p.startsWith("com.hihonor.") || p.startsWith("com.honor.") -> HONOR
                p.startsWith("com.huawei.") -> HUAWEI
                p.startsWith("com.heytap.") || p.startsWith("com.coloros.") || p.startsWith("com.oppo.") ||
                    p.startsWith("com.oplus.") || p.startsWith("com.oneplus.") || p.startsWith("com.realme.") -> OPPO
                p.startsWith("com.vivo.") || p.startsWith("com.bbk.") || p.startsWith("com.iqoo.") -> VIVO
                p.startsWith("com.motorola.") || p.startsWith("com.lenovo.") -> MOTOROLA
                else -> null
            }
        }
    }
}

/** A recognition service installed on this device. */
data class RecognitionServiceInfo(
    val component: ComponentName,
    val label: String,
    val vendor: DeviceVendor?,
    val isDefault: Boolean,
) {
    val flattened: String get() = component.flattenToString()

    /** "Google · 默认" */
    val vendorLabel: String
        get() = when {
            component.packageName.startsWith("com.iflytek.") -> "讯飞"
            component.packageName.startsWith("com.sohu.") || component.packageName.startsWith("com.sogou.") -> "搜狗"
            component.packageName.startsWith("com.baidu.") -> "百度"
            else -> vendor?.display?.substringBefore(" /") ?: "第三方"
        }
}

/** What this phone offers for speech recognition, probed at runtime rather than assumed per brand. */
data class DeviceSpeechProfile(
    val vendor: DeviceVendor,
    val model: String,
    val sdkInt: Int,
    val services: List<RecognitionServiceInfo>,
    /** `SpeechRecognizer.isOnDeviceRecognitionAvailable` (Android 12+) */
    val onDeviceAvailable: Boolean,
    /** Android 13+ accepts audio from a file descriptor (EXTRA_AUDIO_SOURCE) */
    val fileInputSupported: Boolean,
    /** Android 14+ can return word-level timestamps (RecognitionPart) */
    val wordTimingSupported: Boolean,
) {
    val defaultService: RecognitionServiceInfo? get() = services.firstOrNull { it.isDefault }
}

object RecognitionServiceCatalog {

    fun profile(context: Context): DeviceSpeechProfile {
        val sdk = Build.VERSION.SDK_INT
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        return DeviceSpeechProfile(
            vendor = DeviceVendor.fromBuild(),
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            sdkInt = sdk,
            services = services(context),
            onDeviceAvailable = onDevice,
            fileInputSupported = sdk >= Build.VERSION_CODES.TIRAMISU,
            wordTimingSupported = sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
        )
    }

    /** Every app that implements `android.speech.RecognitionService` (needs the <queries> entry). */
    fun services(context: Context): List<RecognitionServiceInfo> {
        val pm = context.packageManager
        val defaultComponent = defaultService(context)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            }
        }.getOrDefault(emptyList())
        return resolved.mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            val component = ComponentName(service.packageName, service.name)
            val appLabel = runCatching { service.applicationInfo.loadLabel(pm).toString() }.getOrDefault(service.packageName)
            val serviceLabel = runCatching { service.loadLabel(pm).toString() }.getOrDefault(appLabel)
            RecognitionServiceInfo(
                component = component,
                label = if (serviceLabel.isBlank() || serviceLabel == service.name) appLabel else serviceLabel,
                vendor = DeviceVendor.ofPackage(service.packageName),
                isDefault = component == defaultComponent,
            )
        }.sortedWith(compareBy({ !it.isDefault }, { it.label }))
    }

    /** The service the user picked under Settings › Voice input; not readable on every ROM. */
    fun defaultService(context: Context): ComponentName? = runCatching {
        Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
            ?.takeIf { it.isNotBlank() }
            ?.let(ComponentName::unflattenFromString)
    }.getOrNull()

    /** Plain-language guidance per vendor, shown in Settings › Speech recognition. */
    fun advice(vendor: DeviceVendor): String = when (vendor) {
        DeviceVendor.GOOGLE ->
            "Pixel 自带 Google 端侧语音识别。Android 13 及以上可以直接用「系统端侧识别」，首次使用可能需要下载英语离线语音包；内置离线模型同样可用。"
        DeviceVendor.SAMSUNG ->
            "三星手机通常同时有三星语音服务和 Google 语音服务。系统端侧识别取决于是否安装了 Google 的英语离线语音包；三星自家服务不接受音频文件输入，建议使用内置离线模型。"
        DeviceVendor.XIAOMI, DeviceVendor.HUAWEI, DeviceVendor.HONOR, DeviceVendor.OPPO, DeviceVendor.VIVO ->
            "国行机型一般不预装 Google 语音服务，系统自带的语音助手（小爱、小艺、小布、Jovi 等）多为联网识别，且大多只接受麦克风实时输入，不能处理音频文件。请使用内置离线模型（Vosk），它不依赖任何厂商服务。另外，这些系统会积极清理后台任务，批量导入时建议在电池设置中允许 Toot Speak 后台运行。"
        DeviceVendor.MOTOROLA ->
            "摩托罗拉 / 联想海外机型一般带有 Google 语音服务，可用系统端侧识别；国行机型请使用内置离线模型。"
        DeviceVendor.OTHER ->
            "不同品牌的语音识别服务差异很大。内置离线模型（Vosk）在所有 Android 手机上表现一致，推荐优先使用。"
    }
}
