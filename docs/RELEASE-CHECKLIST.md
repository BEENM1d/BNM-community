# 公开仓库发布清单

本仓库只包含 BNM Community Edition。发布前确认：

1. `app/src/official`、`app/src/officialDebug`、`app/src/officialRelease`、`app/src/officialProtectedRelease`、`app/src/testOfficial` 不存在。
2. `app/src/community/assets/plugins/composition.json` 不包含 BCT、AI、在线音乐、反馈、统计、更新、插件市场、远程库、悬浮窗整壳插件。
3. `app/src/community/AndroidManifest.xml` 与 `app/src/main/AndroidManifest.xml` 不包含 `INTERNET`、`ACCESS_NETWORK_STATE`，也不引用官方组件。
4. 源码、资源、文档中没有真实域名、服务器 IP、后台路径、Token、密码、私钥。
5. `bnm-update-server/`、`tmp_cf_backend/`、`bnm-desktop/`、运维脚本与备份文件未进入公开仓库历史。
6. 公开构建通过：

```bash
./gradlew :app:testDebugUnitTest -PbnmEdition=community
./gradlew :app:assembleRelease -PbnmEdition=community
```

7. 用 `aapt dump permissions` 检查 APK 无网络权限，并扫描 APK 确认无 BCT 插件 ID、真实域名/API。
