# FASTS 聚合搜索

FASTS 是基于 [soft-zihan/DeepLink](https://github.com/soft-zihan/DeepLink) 的安卓聚合搜索 App 分支，新增**单点搜索 / 多点搜索**切换，并使用独立包名与签名，可与原版 DeepLink 同时安装。

## 更新说明

- v2.2.0（当前）：修复重启后单点模式残留勾选框；GitHub 预设读取改走 API（解决 raw 域名解析失败）；编辑模式支持图标跨分组拖动，编辑链接弹窗可选择所属分组。
- v2.1.0：单点模式去掉勾选框误触，空关键词点击 App 直接打开首页；删除分组/备份恢复即时生效；设置中新增“创建预设链接”，可从 GitHub `presets/` 勾选导入购物、视频、音乐等常见 App。
- v2.0.0：新增顶栏模式切换按钮，默认单点搜索；单点模式下单击 App 图标直接跳转该 App 搜索；多点模式保留原勾选 + 批量搜索逻辑。
- 上游 v1.5/v1.6 的预设链接、主题、壁纸、备份恢复等功能均已保留。

> **发布提醒**：每次发布新版本时，务必同步修改本 README 的“更新说明 / 当前版本”、`app/build.gradle` 中的 `versionCode` 与 `versionName`，并创建对应的 GitHub Release（应用内检查更新指向本仓库 releases）。

## 预览

顶栏左侧为模式切换按钮，点击在“单点搜索”和“多点搜索”间切换：

| 单点搜索（默认） | 多点搜索 |
| --- | --- |
| 输入内容 → 单击任意 App 图标 → 直接跳转该 App 搜索 | 勾选 App → 点击搜索按钮 → 批量打开所有选中项 |

## 核心功能

1. **单点搜索**：输入关键词后单击某个 App 图标，仅启动该 App 并将关键词带入其站内搜索。
2. **多点搜索**：输入关键词后一键启动所有勾选的链接，支持分组批量勾选与触发。
3. **深度定制**：自由添加、编辑、删除和排序搜索链接及分组，支持网页链接和应用 `Scheme` 链接。
4. **数据管理**：本地备份与恢复全部配置。
5. **个性化**：常搜固定、浅色/深色/跟随系统主题、壁纸与顶栏颜色定制。

## 使用技巧

- **链接格式**：用 `%s` 代替搜索词，例如 `bilibili://search/%s`、`https://www.baidu.com/s?wd=%s`。
- **模式切换**：顶栏左侧白底按钮显示当前模式，点击即切换；选择会被记住，默认单点搜索。单点模式下**空关键词点击 App 图标会直接打开该 App 首页**。
- **预设链接**：设置 → 基本功能 → 创建预设链接，会读取本仓库 `presets/` 下的 JSON 分类文件，勾选后批量导入；可按需自行修改这些文件新增 App 参数。
- **排序**：主界面长按链接或分组可拖动排序。
- **编辑模式**：顶栏铅笔图标进入编辑模式，可添加/修改/删除分组与链接。

## 包名与签名

- 应用名：`FASTS`
- 包名（applicationId / namespace）：`com.yinhush.fasts`
- 签名：`app/fasts-release.p12`（PKCS12，别名 `fasts`，口令见 `keystore.properties`）
- 证书 SHA-256 指纹：`0C:F2:54:92:E1:92:D2:7E:1E:F9:08:5D:12:2A:9A:F0:AD:00:36:A5:92:34:13:F0:79:4D:CF:BE:3E:2E:D2:FE`

固定签名随仓库提交，后续版本可覆盖安装；与原作者 DeepLink 包名和证书均不同，可共存。

## 如何构建

1. 克隆本仓库，用 Android Studio 打开（compileSdk 34 / JDK 17）。
2. 本地构建：`./gradlew assembleRelease`，产物在 `app/build/outputs/apk/release/`。
3. 云端构建：GitHub Actions 工作流 `build.yml` 会在推送后构建 Release APK 并上传制品。

## 致谢

上游项目：[soft-zihan/DeepLink](https://github.com/soft-zihan/DeepLink)，遵循其原 LICENSE。
