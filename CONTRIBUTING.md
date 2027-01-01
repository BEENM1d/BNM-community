# 贡献指南

欢迎为 BNM Community Edition 提交 Issue 和 Pull Request。

## 提交前

1. 先读 [README](README.md)、[项目地图](AGENTS.md) 和 [发布检查清单](RELEASE-CHECKLIST.md)。
2. 社区版不包含 BCT、联网功能、真实 API/后台信息、密钥或运营脚本；不要把这些内容带入 PR。
3. 保持改动聚焦，说明变更目的、影响范围和验证方式。

## 构建与测试

```bash
./gradlew :app:testDebugUnitTest -PbnmEdition=community
./gradlew :app:assembleDebug -PbnmEdition=community
```

## 许可

提交贡献即表示你同意项目以 **AGPL-3.0-only** 许可发布，并同意根目录 `CLA.md` 中的贡献者许可条款。
