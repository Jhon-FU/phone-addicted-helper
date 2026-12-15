# 参与维护

请先查阅[架构](docs/ARCHITECTURE.md)和[构建说明](docs/BUILD.md)。从最新 `main` 建立短期分支，如 `fix/session-reconnect`。一项提交聚焦一个可独立解释的改动，使用 `feat`、`fix`、`test`、`docs`、`build` 或 `ci` 前缀。不要把工程缓存、个人配置、签名、原始日志或可识别个人的截图加入提交。

修改时间规则要补充精确边界与晚到事件用例。修改窗口或媒体动作要验证非目标应用、远端会话、服务断开和到期取消。涉及权限时同步更新清单检查、隐私说明与运行检查界面。新增依赖要固定版本并记录第三方条款。

提交前执行 `./gradlew :app:testDebugUnitTest lintDebug :app:lintRelease assembleDebug :app:assembleDebugAndroidTest` 和 `git diff --check`。有专用测试机时运行仪器测试。PR 说明用户可见变化、真实结果和未覆盖项。CI 通过不代表特定播放器兼容。公开发布和项目许可证由权利人决定。
