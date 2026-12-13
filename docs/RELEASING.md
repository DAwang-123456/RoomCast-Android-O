# 维护者发布检查清单

## 社区版签名

- 社区版从本仓库源码构建。请勿上传原版 APK、其他签名历史包或包含私有历史的仓库备份。
- 社区版应用 ID 为 `cn.roomcast.mirror.community`，调试版为 `cn.roomcast.mirror.recovered`。首次正式发布前确认 ID 可用，后续遵循同一 ID、同一签名体系和递增的 versionCode。保留原版应用数据时请并行安装。
- 在仓库以外的受控环境保管长期发布密钥。通过 Android Studio 的 Generate Signed Bundle / APK 创建或选择专用密钥库，使用唯一强密码。私钥与恢复材料加密离线备份，单独管理密码，实际验证可恢复。不要把它们提交到 Git、聊天或 CI 产物。

## 版本检查

1. 复核变更、依赖许可证、NOTICE 与内置归属。运行 `./scripts/verify.sh`，查看 Lint 警告及 CI 结果。
2. 按[实测指南](TESTING.md)检查授权、声音、横竖屏、延迟和退出。保留未验证项，未完成验证的版本标明预发布状态。
3. 在受控环境签名社区版。核对包名、版本、安装升级和证书，使用 `apksigner verify --verbose --print-certs` 及 `sha256sum` 生成核验信息。切勿将 Debug 或 unsigned 产物标为正式版。
4. 用对应提交准备版本标签、更新记录、签名 APK、校验文件和 Release 草稿。在发布前重新下载核对并检查仓库可见性。
5. 发布前复核提交身份、附件、Issues 和 Actions 日志，确认没有隐私信息，并检查新代码及素材的授权。不要在定位问题时公开原始日志或媒体地址。
