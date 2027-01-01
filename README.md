# BNM Community Edition

BNM 命令助手的**社区版**：开源、离线优先、可独立编译。

## 社区版包含

- 插件内核、组合表、插件加载器与扩展点
- 首页、设置、主题、安全、Shizuku/无障碍授权、工具、命令库、文件管理、本地诊断等基础能力
- 插件签名与公开的插件开发/签名脚本

## 社区版不包含

- **BCT**：BCT 编辑器、执行器、预设、图片转 BCT、BCT 悬浮窗/命令方块功能均在私有官方版中提供。
- **联网功能**：AI Agent、在线音乐、反馈、统计、自动更新、插件市场、远程命令库/BCT 库、远程账号与上传。
- **真实 API/后台信息**：公开仓库不包含服务器地址、后台路径、接口凭据、更新服务端或运营脚本。

社区版 APK 不声明 `INTERNET` 或 `ACCESS_NETWORK_STATE` 权限，构建产物中不包含 BCT 插件/实现、联网插件或真实 API 地址。

## 构建

需要 JDK 17、Android SDK（compileSdk 36）以及项目根目录的 Gradle wrapper。

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

如果仓库中同时存在私有 `app/src/official` 源集，构建脚本默认使用官方版；公开仓库没有该目录，默认即社区版。也可以显式指定：

```bash
./gradlew :app:assembleRelease -PbnmEdition=community
```

## 许可

社区版以 **GNU Affero General Public License v3.0 only (AGPL-3.0-only)** 开源，详见根目录 `LICENSE`。
