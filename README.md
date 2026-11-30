# Toot Speak for Android

一款用自己的英语听力材料做「精听精学」的 Android 应用。导入音频（可带 LRC / 文本字幕），在手机上按五个阶段把一篇材料练透：盲听 → 听写 → 精析 → 背诵 → 转述。

An Android app for deep English listening practice on material you bring yourself: import audio (with or without a transcript), let the phone re-time every sentence on device, have your own AI provider write study notes, and work through a five-stage loop — blind listening, dictation, close reading, recitation and retelling.

这是 [Toot Speak（iOS）](https://github.com/allen0125/toot-speak) 的 Android 版本：功能、数据格式和课程包与 iOS 版一致，界面按 Material Design 3 重新设计。应用不内置任何课程内容，你导入的音频和文本需要你有权使用。

## 下载安装

在 [Releases](https://github.com/allen0125/toot-speak-android/releases/latest) 下载最新的 `TootSpeak-<版本>-<构建号>.apk`，在手机上打开即可安装（首次安装需要允许浏览器或文件管理器安装应用）。需要 Android 8.0 或更高版本。每个构建都用同一把密钥签名，新版本可以直接覆盖安装，课程和学习记录会保留。发布说明里附有 APK 和签名证书的 SHA-256，可以用来核对文件。

## 功能

- **五阶学习**
  1. 盲听：隐藏字幕完整听，带着引导问题抓主线，自评理解程度；支持后台播放和通知栏控制。
  2. 听写：单句播放 / 循环 / 连播，逐词比对，标出漏听的弱读与连读；打字时自动推迟下一遍循环。
  3. 精析：逐句译文、句子结构、用法要点、英式朗读提示和核心词搭；轻触单词离线查词（音标、释义、词形），可加入词本，也可交给已安装的翻译或词典 App。
  4. 背诵：四档遮罩提词，按原速节拍推进，本地录音与原音对比。
  5. 转述：按复述线索用自己的话复述，检测是否照抄原句。
- **导入**：选一个文件夹（系统文件选择器，支持 SD 卡和云盘提供方），其中每个装有音频的文件夹成为一个合集；音频与同名或同编号的 LRC / TXT 自动配对，支持 `mp3/` + `lrc/` 分开存放、一课一个文件夹等结构。导入、对齐和 AI 解析在后台排队，离开 App 也会继续。
- **本机对齐**：用语音识别逐句重新校准时间轴，修正 LRC 的时间偏差；没有字幕的音频会自动生成文本。
- **AI 解析（自带服务）**：Claude、OpenAI、Gemini、Grok、DeepSeek、Kimi、GLM / Z.ai、通义千问、豆包 / BytePlus、OpenRouter、硅基流动、Ollama / LM Studio，或任何 OpenAI / Anthropic 兼容地址。只发送课文文本，首次发送前征得同意；API Key 用 Android Keystore 加密保存。
- **课程包（`.tootpack`）**：与 iOS 版互通。导出一个合集后可以分享或保存到文件，在另一台 Android 或 iPhone 上直接导入。
- **学习记录**：每日专注时长、连续天数、16 周热力图、五阶投入分布和词本（含听写盲区）。

## 不同品牌手机的语音识别

Android 没有一个在所有手机上表现一致的语音识别接口：系统的 `SpeechRecognizer` 只是把请求转给手机厂商预装的识别服务，而这些服务在语言、离线能力、是否接受音频文件上差别很大。Toot Speak 因此把识别拆成几种引擎，按设备实际能力选择：

| 引擎 | 适用机型 | 说明 |
| --- | --- | --- |
| 内置离线模型（[Vosk](https://alphacephei.com/vosk/)） | 所有 Android 8.0+ 手机 | 默认首选。首次下载约 40 MB 英语模型（也可从 zip 导入，或填写镜像地址），之后完全离线，逐词时间戳，不依赖 Google 服务或厂商服务。 |
| 系统端侧识别 | Android 13+ 且带端侧识别的手机（Pixel，以及装有 Google 语音服务的三星、摩托罗拉等海外机型） | 通过 `EXTRA_AUDIO_SOURCE` 把解码后的音频交给 `createOnDeviceSpeechRecognizer`；Android 14+ 返回逐词时间戳，之前的版本按静音分段估算。需要已安装英语离线语音包，设置页可一键触发下载。 |
| 指定的语音服务 | Android 13+，用户手动选择 | 列出本机所有实现了 `RecognitionService` 的服务（小米、华为 / 荣耀、OPPO / 一加、vivo、三星、讯飞等），由用户选择。这类服务可能联网、可能忽略音频文件，因此默认不用，结果与字幕差异太大时自动退回。 |

- 「自动」模式依次尝试内置离线模型和系统端侧识别；都不可用时保留 LRC 时间轴（或按句长估算），并在课程里注明原因。
- 设置 › 语音识别与对齐 会显示本机品牌、系统版本、检测到的识别服务和各项能力，并给出对应品牌的建议；「用示例课测试识别」会在内置示例课上跑一遍所选引擎，报告识别出的词数和与原文的匹配率。
- 单词朗读同样考虑了厂商差异：如果默认的文字转语音引擎不支持英语（部分国行机型只带中文引擎），会自动改用已安装的其他引擎（优先 Google 文字转语音）。
- 小米、华为、荣耀、OPPO、vivo 等系统会积极清理后台任务。导入队列作为前台服务运行，被系统暂停的任务会在下次打开 App 时继续；设置页提供电池优化入口。

## 构建

需要 JDK 17 和 Android SDK（compileSdk 36）。用 Android Studio 打开项目即可，或在命令行：

```bash
./gradlew testDebugUnitTest     # 单元测试（解析、配对、课程包、对齐、AI 客户端）
./gradlew assembleDebug         # 生成调试版 APK
```

发布版签名放在被 git 忽略的 `keystore.properties`，模板见 `keystore.properties.example`。

### 自动发布

推送到 `main`（只改文档时除外）会触发 [Release APK](.github/workflows/release.yml)：跑单元测试，构建签名的 release APK（`versionCode` 取工作流的运行序号），校验签名后发布为 GitHub Release，标签形如 `v1.0.0-build.12`，附带 APK 和 SHA-256。在 Actions 页手动运行时，只生成工作流产物，不发布。

签名密钥存在仓库的 Actions secrets 中：`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。所有版本必须用同一把密钥签名，否则已安装的应用无法升级；密钥文件不进仓库，请另行备份。版本号改 `app/build.gradle.kts` 里的 `versionName`。

调试版可以用 adb 直接跳到指定界面，方便截图和检查：

```bash
adb shell am start -n com.allen0125.tootspeak.debug/com.allen0125.tootspeak.MainActivity \
  --ez import_sample true --es open_lesson first --es stage analysis
# 其他参数：--es tab activity|vault，--es open settings|ai|speech|import|privacy，--ez demo_heatmap true
```

## 课程包格式

`.tootpack` 是一个未压缩的 tar（ustar）归档，与 iOS 版完全相同：

```
manifest.json                   {"format": "tootspeak-coursepack", "version": 1, "collection": {...}, "lessons": [...]}
lessons/<lessonID>/lesson.json  一课的全部数据（与应用内存储的 Lesson 结构相同）
lessons/<lessonID>/audio.<ext>  音频
```

日期按 Swift `JSONEncoder` 的默认方式保存为「自 2001-01-01 起的秒数」，所有非可选字段都会写出，所以 iOS 可以直接读取 Android 导出的课程包。导入时保留课程 ID：再次导入同一个课程包会就地更新这些课，学习进度不丢。实现见 `app/src/main/java/com/allen0125/tootspeak/importing/CoursePack.kt`。

## 目录

```
app/src/main/java/com/allen0125/tootspeak/
  model/       课程、句子、笔记、学习进度，听写比对引擎
  data/        课程库、学习记录、偏好设置
  importing/   文件夹扫描与配对（SAF）、字幕解析、课程包、导入队列（WorkManager）
  speech/      音频解码、静音检测、对齐算法、Vosk / 系统识别引擎、厂商识别服务目录
  ai/          服务商配置、HTTP 客户端、解析提示词、两轮解析
  audio/       播放引擎（Media3 + 媒体会话）、录音、单词朗读
  ui/          Compose 界面：课程库、导入、五阶工作台、足迹、词本、设置
app/src/main/assets/  离线词典（ECDICT）和示例课
scripts/              离线词典和应用图标的生成脚本（图标由 iOS 版的 AppIcon.png 生成）
```

## 许可

本项目以 [MIT 许可证](LICENSE) 发布。

- 离线词典 `app/src/main/assets/lexicon.json` 由 [ECDICT](https://github.com/skywind3000/ECDICT) 生成，MIT 许可证，原始声明见 [`scripts/licenses/ECDICT-LICENSE.txt`](scripts/licenses/ECDICT-LICENSE.txt)。
- 离线语音识别使用 [Vosk](https://github.com/alphacep/vosk-api)（Apache 2.0）；英语模型 vosk-model-small-en-us 按需下载，不随应用分发，同为 Apache 2.0。
- 示例课《A Rainy Morning》为原创内容，朗读由 CMU Flite 2.2 合成，详见 iOS 仓库的 [示例说明](https://github.com/allen0125/toot-speak/blob/main/examples/README.md)。
