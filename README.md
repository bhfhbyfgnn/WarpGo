# WarpGo-CN（非官方中文修改版）

基于 [iknalos/WarpGo](https://github.com/iknalos/WarpGo) 修改，免费 Cloudflare WARP 客户端（WireGuard / MASQUE）。

## 本修改版的内容

- 界面中文化（连接/断开、连接方式、日志、提示、检查更新、错误信息）
- 新增 **WireGuard · 端口 1701**
- 新增 **8 个 WARP 入口 IP 节点**：
  - 162.159.192.1 / 162.159.193.1 / 162.159.195.1 / 162.159.204.1
  - 188.114.96.1 / 188.114.97.1 / 188.114.98.1 / 188.114.99.1
- 共 14 个连接方式 +「自动」（依次测速选可用的）
- 应用显示名改为 **WarpGo-CN**

## 下载安装

从本仓库 **Releases** 下载 `WarpGo.apk`。由于签名与官方原版不同，安装前请先卸载旧版 WarpGo。

> 构建时临时生成签名密钥（每个 run 独立），仅用于测试和个人使用；如要长期更新请固定自己的 keystore。

## 自行构建

Fork 后在 GitHub 仓库的 Actions 页面运行 `Build and release` 工作流即可自动编译并发布 Release。

## 声明

- 本仓库是**非官方修改版**，与原作者 iknalos 无关。
- 原项目仓库未附带明确的开源许可证（默认保留所有权利）；如原作者认为本仓库不妥，请联系我删除。
- 第三方组件：`wireguard-go`、`usque`（MIT）等，版权归各自作者所有，详见 `THIRD_PARTY_NOTICES.md`。
