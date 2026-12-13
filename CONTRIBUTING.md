# 参与 RoomCast

欢迎改进国产 Android 手机与 Chromecast 的互通性、音画同步、稳定性、无障碍和文档。项目保持免费、无广告、无需注册，避免引入统计 SDK、麦克风采集和云端中继。

## 提交前

1. 先阅读 [README](README.md)、[隐私说明](PRIVACY.md)和[安全说明](SECURITY.md)。在 GitHub 邮箱设置中确认自己的隐私邮箱。需要时使用仓库级 `git config user.email` 设置自己的 GitHub noreply 地址。用 `git log -1 --format='%an <%ae> %cn <%ce>'` 检查作者和提交者。
2. 从 main 创建主题分支，限制每次提交的范围。请勿提交签名文件、密码、设备日志、个人截图和构建目录。请勿提交历史 APK 或私人 Git 备份。
3. 使用 JDK 17、Android SDK 36、Build Tools 35.0.0，设置 ANDROID_HOME。Linux 或 WSL 另需 Python 3、sha256sum、FFmpeg（含 libx264 和 AAC）。运行以下命令。

```sh
./scripts/verify.sh
git diff --check
```

脚本会执行构建、Lint、JVM 测试、调试签名及归属文件检查。未安装 FFmpeg 时单独运行 Gradle 可能跳过媒体测试，完整检查会失败。CI 在 main 推送和 PR 上运行，使用只读仓库权限，不接触发布私钥。

4. 在 PR 里说明问题、修改、已运行的测试及尚未实测的部分。涉及网络、采集或播放策略时，附上[脱敏的实机观察](docs/TESTING.md)。安全问题请遵循 [SECURITY.md](SECURITY.md)。
5. 贡献者应有权按本项目 [Apache-2.0](LICENSE) 条款提交对应代码。引入第三方材料需说明项目、版本或提交、源文件路径、许可证、修改内容和版权归属。同步更新 [docs/SOURCES.md](docs/SOURCES.md)、[NOTICE](NOTICE)、许可副本和必要的应用内声明。不要移除原作者署名。

维护者可参阅[发布检查清单](docs/RELEASING.md)。

## English summary

Please work on a branch, verify both Git identities, and run `./scripts/verify.sh`. Explain what changed and which tests ran. Preserve upstream credits and exclude APKs from version control. Keep personal information, credentials and screen captures out of commits. Report security issues privately.
