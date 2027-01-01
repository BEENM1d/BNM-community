# 社区版项目地图

- `app/src/main/java/com/beenm/bnm/core/`：插件内核、宿主、注册表、扩展点、安全基础。
- `app/src/main/java/com/beenm/bnm/plugins/`：社区版保留的插件实现（数据/主题/安全、命令库、工具、授权、无障碍、文件管理）。
- `app/src/community/java/`：社区版专用入口（主界面壳、首页、设置）。
- `app/src/community/assets/plugins/composition.json`：社区版组合表，仅包含非 BCT、非联网插件。
- `app/src/community/AndroidManifest.xml`：社区版清单，移除网络权限和官方组件。
- `app/src/main/java/com/beenm/bnm/ui/`：共享 Compose 主题与组件。
- `docs/`：公开文档。

## 约定

- 不向公开仓库提交 BCT、联网功能、真实 API 地址、后台路径、服务器凭据、签名私钥或运营脚本。
- 构建社区版请显式使用 `-PbnmEdition=community`（公开仓库默认即社区版）。
- 新增插件必须注册到社区版组合表，并确保不依赖私有官方源集。
