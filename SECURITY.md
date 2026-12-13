# 安全说明与问题报告

## 范围

维护重点是 main 分支的社区版。本仓库不分发原版 1.4 APK，不提供原版的覆盖更新。请勿把重建源码的审查结果直接套用到历史二进制文件。

## 信任边界

1. **目标设备**。测试彩条时，TLS 控制通道检查接收端证书有效期，未通过受信 CA 或 Google 设备认证核实其身份。用户确认后，应用在本次连接中核对证书指纹。彩条是人工核对手段，无法排除首次连接被中间人转发。
2. **媒体**。镜像使用明文 HTTP、随机会话路径和读取来源地址限制。如检测到原 Wi-Fi 网络消失或本地地址改变，应用会停止当前会话。检测并非瞬时，且共享网关、代理或网络监听仍可能泄露内容。请只在能接受该风险的网络和已获授权的电视上使用。
3. **敏感内容**。请先隐藏通知，处理密码、支付和私人消息前停止镜像。Android 对受保护内容的限制不能保证所有敏感画面都会自动隐藏。
4. **下载与更新**。安装前核对 APK 哈希和证书。不要安装来自陌生评论、网盘或未经确认的自动构建产物。调试签名不可用作长期发布签名。

## 如何报告

若 GitHub 仓库的 Security 页面提供 “Report a vulnerability”，请通过该入口私下报告。未启用时，可在 Issues 仅请求维护者提供私密联系渠道。不要在公开 Issue、PR、日志或截图中贴出利用细节、真实房号、IP、配对码、媒体链接、录屏内容或密钥。

请私下提供受影响版本、设备和系统版本、复现前提、影响及脱敏后的最小复现步骤。只在自有或获授权设备上验证。普通兼容性反馈可使用[测试模板](docs/TESTING.md)。

## Reporting in English

Use GitHub private vulnerability reporting if available. Otherwise, request a private contact channel without posting sensitive details. Share the affected version, environment, impact and sanitized reproduction steps privately. Treat local HTTP streams as unencrypted. The initial certificate is pinned after a visual test and has no independent identity verification.
