# 构建与签名

## 可复现环境

| 组件 | 固定配置 |
| --- | --- |
| JDK | 21，本地构建用 21.0.12，字节码目标 17 |
| Gradle / AGP | 9.6.0 / 9.5.3，Wrapper 配置了分发包 SHA-256 |
| Kotlin / Compose 编译插件 | AGP 内置 Kotlin 与 2.2.10 插件 |
| Compose BOM | 2025.10.01 |
| Android | minSdk 26，compileSdk 与 targetSdk 37，Build Tools 36.0.0 |
| 应用 ID | `io.github.jhonfu.daodian`，Debug 另加 `.debug` |

通过 Android Studio SDK Manager 或 `sdkmanager` 安装 `platforms;android-37.0`、`build-tools;36.0.0` 和 `platform-tools`。配置 `JAVA_HOME`、`ANDROID_HOME`。也可在本机 `local.properties` 设置 `sdk.dir`，此文件由 Git 忽略。首次解析依赖与 Robolectric 系统镜像需要网络。设备端核心功能离线运行。

Windows 的 Android 插件会拦截含中文的工程路径。建议将项目克隆到纯英文目录，例如 `D:\src\Daodian`。已在中文目录工作时可在 PowerShell 中创建指向原目录的联接，确认目标后始终从联接打开工程。不要让 IDE 和命令行同时从两个路径写入同一个构建目录。仅关闭路径检查仍可能使单元测试无法加载类。

```powershell
New-Item -ItemType Junction -Path 'D:\DaodianSource' -Target (Get-Location).Path
Set-Location -LiteralPath 'D:\DaodianSource'
.\gradlew.bat clean :app:testDebugUnitTest lintDebug :app:lintRelease assembleDebug :app:assembleDebugAndroidTest
```

Linux 与 macOS 使用 `./gradlew`。通过 `gradle/libs.versions.toml` 管理插件和库，升级时连同 AGP 内置 Kotlin、Compose 插件、最低系统版本和 Lint 检查一起验证。

## 测试和构建产物

- `:app:testDebugUnitTest` 运行纯 Kotlin 与 Robolectric 测试。渲染图写入 `app/build/reports/screens/`，测试报告在 `app/build/reports/tests/`。
- `lintDebug :app:lintRelease` 检查两个模块与产品 Release。`assembleDebug` 构建应用和测试播放器。一般仅需 `app/build/outputs/apk/debug/app-debug.apk`。
- 有可用测试设备时，执行 `:app:connectedDebugAndroidTest`。默认只跑只读界面检查。安装测试播放器可用 `:player:installDebug`。请只在专用测试机运行，避免在主力机同时给 Debug 和 Release 两份应用授权。
- `ListenerRecoveryTest` 仅用于一次性模拟器，默认跳过。先在模拟器中为 Debug 包开启通知使用权，再运行 `:app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.exerciseListener=true`。测试对本应用已连接的 Debug 监听实例请求一次解绑，要求实际观察到授权保留、连接断开和重新连接。测试不修改系统开关。完成后撤销测试权限或丢弃模拟器。
- `RecentsTest` 默认跳过，在未开启隐藏的专用 Debug 测试环境中追加 `-Pandroid.testInstrumentationRunnerArguments.exerciseRecents=true`。测试通过界面切换隐藏偏好，验证系统任务标记、界面重建和恢复可见。另需从桌面实际打开最近任务确认视觉效果。
- `:app:assembleRelease` 启用 R8 优化和资源压缩。未配置签名时输出 `app-release-unsigned.apk`，仅供 CI 检查，不能安装。配置齐全后输出 `app-release.apk`。两者都在 `app/build/outputs/apk/release/`。

## 签名与核验

将独立签名密钥存放在仓库以外，通过受保护的环境传入 `DAODIAN_KEYSTORE`、`DAODIAN_STORE_PASSWORD`、`DAODIAN_KEY_ALIAS`、`DAODIAN_KEY_PASSWORD`。不要把实际值写进构建脚本、命令历史或工作流。已有安装必须保持应用 ID 和签名一致，升级前递增 `versionCode`。备份密钥和解密所需材料，并在隔离环境做恢复演练。保留每版 `mapping.txt` 用于本地还原堆栈。

```sh
./gradlew :app:assembleRelease
apk=app/build/outputs/apk/release/app-release.apk
python3 tools/check_apk.py "$apk"
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --verbose --print-certs "$apk"
"$ANDROID_HOME/build-tools/36.0.0/zipalign" -c -P 16 4 "$apk"
sha256sum "$apk"
```

CI 只使用无签名材料的构建，不会上传 APK 或发布 Release。工作流会检查打包后的权限集合、入口、SDK 范围及意外私密文件。Windows 可使用 `Get-FileHash -Algorithm SHA256` 对照交付校验文件。
