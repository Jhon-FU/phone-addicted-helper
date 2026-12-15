# 第三方组件

版本入口为 `gradle/libs.versions.toml` 与 `gradle/wrapper/gradle-wrapper.properties`。执行 `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` 可获得本版运行时依赖树。

| 来源 | 用途 | 许可信息 |
| --- | --- | --- |
| AndroidX Activity、Core、Compose、Material 3、Lifecycle、DataStore 及 Jetpack 配套组件 | 界面、生命周期与本地状态 | [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Kotlin 标准库、kotlinx.coroutines、kotlinx.serialization、JetBrains Annotations | 语言运行时、并发与序列化 | Apache 2.0 |
| Square Okio、Guava ListenableFuture、JSpecify | 间接运行时依赖 | Apache 2.0 |
| Gradle Wrapper、Android Gradle Plugin、Kotlin 编译插件 | 构建工具 | 按各项目发行条款，Gradle Wrapper 为 Apache 2.0 |
| JUnit 4 | 测试 | [EPL 1.0](https://www.eclipse.org/legal/epl-v10.html) |
| Robolectric、AndroidX Test、Compose UI Test | 本地 Android 和设备测试 | Robolectric 为 MIT，AndroidX Test 为 Apache 2.0 |

Android SDK 和模拟器由开发者自行安装，不随源码或 APK 分发。应用图标为项目内矢量图。选择器在运行时展示设备安装的图标，不内置其他客户端资源。第三方声明不构成本项目自身的许可授权。正式公开分发前须按实际依赖版本复核各组件的许可与 NOTICE 要求。
