# EdgeNewBing

基于 libxposed API 102 的 Android Xposed 模块，用于将 Microsoft Edge 的默认 Bing 搜索固定为国际版域名 `https://www.bing.com/`，并绕过 Copilot 的本地区域校验。

## 背景

在系统区域为中国大陆（`CN`）的 Android 设备上，即使在 Edge 的「搜索设置」中将国家/地区设为中国大陆以外，并清除 Bing 与 Microsoft 相关站点 Cookie，通过地址栏或新标签页发起的默认 Bing 搜索仍会被改写至 `cn.bing.com`。

该行为涉及两层机制：

1. **Chromium 层**：Bing 搜索基址与 `LocaleUtils.getDefaultCountryCode()` 的解析结果受系统区域影响，导致搜索引擎基址（含 `Chrome.Widget.SearchEngineUrl` 等）回退至 `cn.bing.com`；
2. **Edge Java 层**：在 `TabImpl.loadUrl` 导航路径中直接读取 `Locale.getDefault().getCountry()`，检测到 `CN` 时将已生成的 `www.bing.com` 搜索 URL 改写为 `cn.bing.com`。

此外，Edge 的 Copilot 入口与设置项在客户端会优先校验本地偏好键 `Edge.Codex.RegionPassed`。

## 功能与特性

- **默认 Bing 国际版域名**：使地址栏搜索、新标签页搜索及直接访问 `www.bing.com` 的导航保持使用 `https://www.bing.com/`；不修改全局 `Locale`，不干预用户手动访问 `cn.bing.com`。
- **绕过 Copilot 本地区域校验**：强制将 `Edge.Codex.RegionPassed` 读取结果视为 `true`，无需手动修改搜索地区即可显示「Copilot 和 AI」设置项与入口（服务端可用性仍取决于网络环境与账号）。
- **多渠道与 Split APK 兼容**：支持 Stable（`com.microsoft.emmx`）、Beta（`com.microsoft.emmx.beta`）、Dev（`com.microsoft.emmx.dev`）、Canary（`com.microsoft.emmx.canary`）四个官方渠道，兼容单体 APK 与启用 `isolatedSplits` 的 Split APK（如 APKM）。
- **无界面、零权限**：无 `<activity>` 与 `<uses-permission>`，采用静态作用域（`staticScope=true`）并支持热重载（`autoHotReload=true`）；默认不在系统桌面显示应用图标（除非启动器开启强制显示无入口应用图标）。
- **不依赖混淆名**：5 处 Hook 均通过未混淆类名及方法/字段结构签名动态解析。

## 环境要求与使用

### 环境要求

- Android 8.0 及以上（`minSdk = 26`）
- 支持 libxposed API 102 的框架（例如支持 API 102 的 LSPosed）
- 任一受支持的 Android 版 Microsoft Edge

### 安装与启用

1. 构建或获取 `app-release.apk` 并安装到设备。
2. 打开 LSPosed Manager，进入 **EdgeNewBing**，启用模块并确认需要生效的 Edge 渠道已勾选。
   - 本模块声明了静态作用域，设备上已安装的受支持 Edge 渠道会出现在「推荐应用」中；如后续新增安装其他渠道，需在作用域列表中手动勾选。
3. 强行停止目标 Edge 进程后重新启动；后续覆盖更新模块时支持热重载，通常无需重启 Edge。

## 实现原理

核心逻辑位于 [EdgeNewBingModule.java](app/src/main/java/io/github/gitucc/edgenewbing/EdgeNewBingModule.java) 与 [EdgePatchPolicy.java](app/src/main/java/io/github/gitucc/edgenewbing/EdgePatchPolicy.java)，仅作用于上述 4 个包名的浏览器主进程：

1. **`org.chromium.base.CommandLine`**：在初始化时（若已初始化则立即补注）注入 `--bing-base-url=https://www.bing.com/`。
2. **`org.chromium.base.LocaleUtils.getDefaultCountryCode()`**：将返回值中的 `CN` 映射为 `US`。
3. **`org.chromium.base.shared_preferences.SharedPreferencesManager.readBoolean(String, boolean)`**：查询键为 `Edge.Codex.RegionPassed` 时直接返回 `true`。
4. **`org.chromium.base.BundleUtils` + `org.chromium.chrome.browser.tab.Tab` / `TabImpl`**：单包环境下直接解析 `TabImpl` 的 `loadUrl(LoadUrlParams)`；`isolatedSplits` 环境下通过 `BundleUtils` 捕获 `"chrome"` split 的 `ClassLoader` 后延迟挂载，用 `ThreadLocal` 标记当前导航栈帧。
5. **`org.chromium.url.GURL(String)`**：仅在 `TabImpl.loadUrl` 栈帧内且已出现过 `www.bing.com` 时，将随后构造的 `cn.bing.com` URL 还原为 `www.bing.com`，并对主机名及可选端口边界（`/`、`?`、`#`、纯数字端口或结尾）做严格校验，避免误匹配 userinfo 或其他主机名。

热重载阶段，`onHotReloading` 仅保存 boot-classpath 类型（进程名与 `ClassLoader` 引用），`onHotReloaded` 通过 `HookHandle.replaceHook` 原地替换已有 Hook（替换失败时卸载并重装），并清理多余句柄。

## 已验证范围与已知边界

### 实体机实测记录

测试设备：Android 17（SDK 37，`arm64-v8a`），LSPosed API 102，系统区域 `CN`。

| Edge 渠道 | 已测版本 | 包形态 | 已验证项目 |
|---|---|---|---|
| Stable (`com.microsoft.emmx`) | `159.0.4402.72` | Split APK | 直接访问 `www.bing.com`、地址栏/新标签页搜索、重置区域标记后显示 Copilot 设置项、热重载 |
| Beta (`com.microsoft.emmx.beta`) | `160.0.4443.34` | 单体 APK / Split APK (APKM) | 直接访问 `www.bing.com`、地址栏搜索（APKM）、`Web Data` 基址、Copilot 设置项 |
| Dev (`com.microsoft.emmx.dev`) | `160.0.4443.34` | 单体 APK / Split APK (APKM) | 直接访问 `www.bing.com`、`Web Data` 基址、Copilot 设置项 |
| Canary (`com.microsoft.emmx.canary`) | `162.0.4485.0` | 单体 APK / Split APK (APKM) | 直接访问 `www.bing.com`、地址栏搜索、`Web Data` 基址、Copilot 设置项、热重载（APKM） |

### 已知边界

- 本模块不改动网络代理与 Bing 服务端策略。若请求携带 `setmkt=zh-CN` 或受出口 IP 影响，页面顶部仍可能出现 Bing 自带的「切换到国际版」提示，但访问域名保持为 `www.bing.com`。
- 视觉搜索、遥测上报等非主导航路径中硬编码的 `cn.bing.com` 链接不在改写范围内。
- 若后续 Edge 调整 `TabImpl` 导航改写路径或变更 Copilot 区域偏好键，对应功能可能失效并需重新适配。

## 从源码构建

### 构建环境

- JDK 17+
- Android SDK（`compileSdk = 36`，在 `local.properties` 中配置 `sdk.dir`）
- Gradle Wrapper `9.9.3` / AGP `9.5.3` / `io.github.libxposed:api:102.0.0`

### 常用命令

```bash
# 运行单元测试
./gradlew testDebugUnitTest

# 构建 Release APK（输出至 app/build/outputs/apk/release/app-release.apk）
./gradlew assembleRelease

# 热重载调试时临时递增 versionCode
./gradlew assembleRelease -PversionCodeOverride=2
```

Windows PowerShell 下将 `./gradlew` 替换为 `.\gradlew.bat`。

### 发布签名与 CI

- **本地签名**：在仓库根目录创建已被 `.gitignore` 忽略的 `keystore.properties`（Windows 路径使用 `/` 或 `\\`），或设置环境变量 `SIGNING_STORE_FILE`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`（环境变量优先）：

  ```properties
  storeFile=path/to/release.jks
  storePassword=your-store-password
  keyAlias=release
  keyPassword=your-key-password
  ```

  只配置部分字段或 keystore 文件不存在时构建会直接失败；未配置任何签名字段时回退到 `debug` 签名（设置 `REQUIRE_RELEASE_SIGNING=true` 可禁用回退）。
- **持续集成**：[.github/workflows/ci.yml](.github/workflows/ci.yml) 在 `push` / `pull_request` / 手动触发时执行单测、构建 Debug/Release APK、校验静态作用域与零权限/零入口 Activity，并上传 CI APK Artifact。
- **自动发布**：[.github/workflows/release.yml](.github/workflows/release.yml) 在推送 `v*` 标签时运行（版本号取自标签去掉 `v` 前缀，发版前请同步更新 [app/build.gradle.kts](app/build.gradle.kts) 中的 `versionCode`），需在仓库 Secrets 中配置：
  - `RELEASE_KEYSTORE_BASE64`（keystore 文件的 Base64 编码）
  - `RELEASE_STORE_PASSWORD`
  - `RELEASE_KEY_ALIAS`
  - `RELEASE_KEY_PASSWORD`

## 项目结构

```text
.
├── .github/workflows/
│   ├── ci.yml                                   # 单测、构建、打包校验与 Artifact 上传
│   └── release.yml                              # v* 标签签名构建、校验与 GitHub Release 发布
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/io/github/gitucc/edgenewbing/
│       │   │   ├── EdgeNewBingModule.java   # API 102 模块入口、5 个 Hook 与热重载逻辑
│       │   │   └── EdgePatchPolicy.java     # 包名/进程过滤、国家代码与 URL 边界策略
│       │   ├── res/
│       │   └── resources/META-INF/xposed/
│       │       ├── java_init.list
│       │       ├── module.prop
│       │       └── scope.list
│       └── test/java/io/github/gitucc/edgenewbing/
│           └── EdgePatchPolicyTest.java     # 策略层单元测试
├── build.gradle.kts
├── gradle.properties
└── settings.gradle.kts
```

## 开发方式说明

本项目在 AI 编程助手协助下完成，涵盖目标分析、代码实现与实体机验证。核心逻辑位于 [EdgeNewBingModule.java](app/src/main/java/io/github/gitucc/edgenewbing/EdgeNewBingModule.java) 与 [EdgePatchPolicy.java](app/src/main/java/io/github/gitucc/edgenewbing/EdgePatchPolicy.java)，安装或二次开发前可直接审阅源码。

## 许可证

本项目基于 [GNU General Public License v3.0 or later (GPL-3.0-or-later)](LICENSE) 开源。
