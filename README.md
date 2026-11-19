# PhotoWise

旅拍参谋。打开后置相机后，按选定的拍法实时告诉拍照的人怎么调机位，告诉被拍的人怎么站。推理在手机本地完成，不申请网络权限。

当前版本 `0.2.0-plan`，包名 `com.zerone.photowise`，处于可上机试拍的 POC。完整产品需求见 [docs/PRD.md](docs/PRD.md)。

## 现在能做什么

底部先选一种拍法，没选之前不会出现「可以拍了」：

| 拍法 | 指导重点 |
|---|---|
| 人小景大 | 人约占画面三分之一，站到一侧，风景留在另一侧，手机蹲到腰附近 |
| 半身 | 拍到胸口以上，机位与眼睛齐平，允许脚出画 |
| 剪影 | 全身入镜，手机放低对着天空，天空亮、人保持暗 |

选中后画面上的黄框是人该站的位置。右侧清单分成两路：

- **你**：站位、远近、手机是否端平、机位高低、曝光
- **他**：侧身、转肩这类被拍者要做的动作

「应用参数」会套用建议的变焦和曝光补偿。「拍照」保存成片。变焦建议默认不超过 2 倍，避免数码裁切把画质拉糊。

## 现在还没有

姿势剪影对齐、场景分类、按米数测距、手动快门和感光度、拍后评分选片。这些在需求文档里，还没进当前安装包。

## 环境

- JDK 17
- Android SDK，已安装 `platforms;android-34` 与 Build-Tools 34
- 设备：Android 10 及以上，`arm64-v8a`
- 参考机：一加 Ace Pro

本机 SDK 路径写在 `local.properties` 的 `sdk.dir`，该文件不入库。

## 构建与安装

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

安装包输出在 `app\build\outputs\apk\debug\app-debug.apk`。

## 试拍记录

每次打开应用新建一个会话。快门照片会同时出现在相册 `Pictures/PhotoWise`，完整记录留在应用目录：

```text
/sdcard/Android/data/com.zerone.photowise/files/sessions/<会话时间>/
  README.txt
  events.jsonl          每秒一条状态，外加选拍法、应用参数、快门等事件
  shots/shot_001.jpg
  shots/shot_001.json   按下快门时的拍法、是否就绪、站位、脸/背景亮度、变焦和曝光建议
```

拷回电脑：

```powershell
adb pull /sdcard/Android/data/com.zerone.photowise/files/sessions
```

## 目录

```text
app/src/main/java/com/zerone/photowise/
  MainActivity.kt          预览、拍法切换、快门
  camera/                  CameraX 预览、分析帧、变焦、曝光、拍照
  guidance/                三种拍法的规则与文案
  imu/                     手机横滚、俯仰
  inference/               姿态估计、人像分割
  session/                 本地日志与成片
  ui/                      取景框、目标框、骨骼
app/src/main/assets/       端侧模型
app/src/test/              引导规则单测
docs/PRD.md                产品需求
```

姿态模型是 MediaPipe Pose Landmarker Lite，人像分割是 MediaPipe Selfie Segmenter，都打包在 APK 里。
