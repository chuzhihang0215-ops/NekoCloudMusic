# ZakoBox

**ZakoBox · 上游分支优化版**

基于上游 [frestoy5/NekoCloudMusic](https://github.com/frestoy5/NekoCloudMusic) v3.3.0 二次优化的音乐与番剧、小说综合客户端。

- 应用包名：`com.chuzhihang.change`
- 技术栈：Kotlin · Jetpack Compose · Material 3 · Media3

## 仓库内文档

- 更新日志（应用内「关于 → 更新日志」实时读取本文件）：[CHANGELOG.md](CHANGELOG.md)
- 各版本发布说明：`docs/release-notes-v*.md`
- 应用版本下载：[Releases](https://github.com/chuzhihang0215-ops/ZakoBox/releases)

## 本分支主要特性

- **三种界面风格**：Miuix / Material / 液态玻璃（iOS 风格珍珠玻璃高光与折射描边）。
- **精简导航与悬浮球**：底栏为 首页 / 番剧 / 小说 / 设置；右下角悬浮快捷球（长按拖动记忆位置）含 动态 / 历史 / 搜索 / 时间表 / 账号管理。
- **小说**：书名/作者搜索、分类榜单与换一批、正序完整目录与章节筛选、加入书架、阅读进度记忆、字号与日间/夜间纸色切换、封面自动补齐与缓存。
- **番剧**：番剧分类搜索（选集详情与直接播放）、首页番剧推荐、时间表（从悬浮球进入）。
- **音乐与账号**：网易云 / QQ 音乐 / 酷我 / 酷狗 / B 站 / YouTube 聚合音乐，QQ 音乐本机扫码快捷登录。
- **远程公告、用户反馈与聊天室**：公告入口在首页顶部（数据源 `api.y11.top`），用户反馈直达作者后台；聊天室支持自建群聊（每个公网 IP 限建 1 个群聊）。

## 致谢与上游说明

- 上游原版作者：[frestoy5 / NekoCloudMusic](https://github.com/frestoy5/NekoCloudMusic)
- 原版项目与原作者的更新、说明请前往上游仓库查看；本仓库为独立维护的优化分支。

## 宣传网页

`site/` 目录为上游静态宣传页；本分支版本动态请以本仓库 [Releases](https://github.com/chuzhihang0215-ops/ZakoBox/releases) 与 [CHANGELOG.md](CHANGELOG.md) 为准。
