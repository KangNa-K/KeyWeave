# KeyWeave（键织）

独立 Android 应用，包名 `com.knj.keyweave`。适用于 Android 11 及以上的手机和平板。使用主显示器的键盘焦点选择应用规则。目标应用收到键盘事件后，由应用自己的快捷键设置决定具体行为。

## CSPDeck 源码复用

从 CSPDeck 的 `ab5c6bdd` 源码副本裁出 TourBox USB／BLE 驱动、设备示意图、实体输入识别和 Shizuku 键盘事件网关。保留独立版的焦点和规则路由、方案配置、触屏录制及旧配置迁移。旧版测试应用导出的 JSON 备份可手动导入 KeyWeave。

TourBox 工作台默认展示键位总览。键帽显示快捷键，「＋」表示未绑定，「+N」表示还有其他触发手势。点击设备图或标注查看按下、双击、长按的绑定。宽屏在右侧展开详情，窄屏在下方展开。点「全部绑定」可浏览单键、筛选空键或配置组合键。普通 HID 键盘通过「录入按钮」配置。界面跟随 Android 系统切换浅色和深色。

「所有设备」和普通外设的「映射总览」按设备展示现有键位，支持搜索设备、触发键和动作。点击键位展开绑定详情，再点具体手势添加或编辑绑定。旋钮的两个转动方向共用一行，在详情里分别配置。

每次打开应用或从后台切回时，都会播放一次约 1.3 秒的 TourBox 装配动画，未连接设备也能看到。轻触屏幕或按返回键可跳过。切回 TourBox 工作台时回到键位总览，并在设备图原位播放动画。未保存的编辑内容继续保留。系统关闭动画时直接显示页面。

## 连接和配置

1. 在顶部工具栏点「开启无障碍」，开启「KeyWeave」无障碍服务。若侧载后系统显示「受限设置」，在 Android 的应用信息中选择「允许受限设置」，再返回无障碍设置。
2. 发送单键、组合键、按住键、连发或键盘宏时，先启动 [Shizuku](https://shizuku.rikka.app/guide/setup/)，然后在应用里授权。「返回」「主页」「最近任务」和触屏动作使用无障碍服务。
3. 连接外设。TourBox 使用「连接 USB」或「连接蓝牙」，并按照设备列表和系统授权提示操作。进入 TourBox 工作台后，点击键位图或右侧绑定列表中的实体控件直接配置。旋钮和滚轮的按压、转动方向分别设定。有相同标识的设备时，在设备下拉菜单打开「设备检查」。普通 HID 键盘使用「映射总览」右上角的「录入按钮」识别触发键。
4. 在顶部工具栏的「编辑范围」选择全局或指定应用。动作旁显示「继承全局」或「应用专属」，可为应用自定义继承动作，也可恢复全局映射。选择「原键透传」时，通用 HID 事件按原样交给系统。专用协议 TourBox 的原始消息由应用读取，透传会跳过映射。实体组合键先按住同一设备上的前缀，再按第二键，前缀本身会被占用。
5. 在目标应用试按，点「设置与更新」并展开「连接与诊断」，查看最近一次输入、命中范围和执行结果。点顶部工具栏的「映射运行中」可暂停映射，点「映射已暂停」重新启用。

触屏动作绑定应用和窗口布局。应用覆盖里选「触屏录制」，选定竖屏、横屏或对应的分屏布局，进入目标窗口后逐段录下点按或单指滑动。录制层提供预览、重录、试运行和步骤间隔。分屏以实际键盘焦点为准。窗口尺寸变化超出录制范围时，系统要求为当前布局重录。

与 CSPDeck 并装时，先在 CSPDeck 停用同一设备的映射并释放 TourBox。切回 CSPDeck 前，先暂停本应用并断开 TourBox。系统授权、锁屏或焦点无法确认时，通用外设保持原键行为。

## 自定义菜单和环形工具轮

打开工作台的「自定义菜单」，在当前方案创建列表或工具轮。点列表条目或外圈格子编辑动作，点内圈切换三个分组。回到映射编辑器，选择「环形工具轮」或「自定义菜单」并指定名称。菜单沿用映射的应用范围与触发手势。

在目标应用按呼出键，点选工具或从圆心滑到外圈松开。滑回中心、点外部或再次呼出可关闭。列表标题可以拖动。列表可在快捷键执行后保持打开，宏、系统动作和触屏回放会先关闭菜单。触屏条目只在录制应用和匹配的布局中可用。

开启「优先在笔尖位置弹出」后，连接了有生效菜单映射的设备时，应用通过已授权的 Shizuku 桥接只读监听手写笔。落笔期间等抬笔再弹出。无法定位时使用上次位置，首次居中。配置格式已升至 v2，可读取 v1 备份。

## 清理后台后映射失效

- 在「设置与更新 → 后台运行 → 电池设置」允许后台运行。若打开的是应用信息页，请进入「电池」选择「不受限制」。这可能增加耗电。三星设备若有「智能管理器」，还可检查自启动和休眠应用列表。
- 若显示「等待系统连接」，先等几秒。开关仍开启时，系统重新连接后即可继续使用。若长时间未连接，先检查后台限制，再到无障碍设置检查服务。
- 「强行停止」可能让系统移除已启用的无障碍服务。此时需重新打开应用，并在系统无障碍设置中手动开启「KeyWeave」。应用不会自行修改系统开关。
- TourBox 通过 USB 或蓝牙连接成功后，应用会尝试启动外设连接前台服务，断开时停止。普通 HID 键盘不启动此服务。前台服务无法阻止系统强停。

## 备份与迁移

- 在「设置与更新」导出 `keyweave-config.json`。确认「恢复备份」后，整份替换当前配置并还原活动方案和暂停状态。覆盖前可先导出当前配置。
- 选择 CSPDeck 导出的 `cspdeck-config.json` 可预览版本 30–51 的方案、菜单和待处理条目。双列网格与六向菜单转为列表，不兼容的动作保留在原槽位等待配置。兼容规则默认保留 CSP 应用范围，也可在预览中改为全局。确认后在方案列表手动启用。
- 配置保存在本机。导入和导出使用 Android 系统文件选择器。诊断只显示最近一次与映射有关的输入。

## 应用内更新

在「设置与更新」查看当前版本、手动检查更新、下载并安装。应用进入前台时自动检查，成功检查后六小时内不重复请求；更新提示可延后一天。下载需要用户主动点击，完成后校验大小、SHA-256、包名、版本与当前签名，再打开 Android 系统安装确认页。首次安装更新时，系统可能要求允许 KeyWeave 安装未知应用，授权返回后继续安装。

发布仓库 `KangNa-K/KeyWeave-updates` 同时提供签名 APK、发布说明、应用内更新清单及对应源码。应用通过 GitHub Contents API 匿名读取 `main` 分支的 `update/version.json` 并解码 Base64 内容，安装包通过同一仓库的 GitHub Release asset API 下载，无需登录 GitHub。网络异常时可手动重试检查。

后续发布必须提高 `versionCode` 并沿用签名，先上传并验证公开 APK，再更新清单。清单字段为 `versionCode`、`versionName`、`apkUrl`（`https://api.github.com/repos/KangNa-K/KeyWeave-updates/releases/assets/<asset-id>`）、`sha256`、`size`（字节）、`notes`。不得把签名密钥或混淆映射上传到该公共仓库。首次迁移请从旧版导出配置，再在 KeyWeave 中手动导入。

## 开源许可与参与

KeyWeave 主程序按 GNU GPL v3 或更新版本许可，完整条款见仓库根目录的 [LICENSE](LICENSE)。代码中另有按其原许可证提供的第三方组件，详见 [第三方许可](app/src/main/assets/third-party/README.txt) 及相邻许可文件。

[`source-v1.9.5` 完整源码快照](https://github.com/KangNa-K/KeyWeave-updates/tree/source-v1.9.5) 对应 versionCode 68 的签名 APK。以后各版本也会在相应 GitHub Release 中关联完整源码快照，再发布沿用原签名的 APK。

欢迎通过 GitHub Issues 报告问题或提交改进。

## 构建与签名

使用 JDK 21、Android SDK 36 和项目的 Gradle wrapper。
Debug 包使用独立包名 `com.knj.keyweave.debug`，可与正式版并存。`assembleDebug` 只生成安装包，不会将应用安装到设备。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

ASCII 路径下，APK 位于 `app/build/outputs/apk/debug/`。项目路径含非 ASCII 字符时，项目将构建输出隔离到 Gradle 用户目录的 `keyweave-build/<项目路径标识>/app/outputs/apk/`。以本次构建的 `output-metadata.json` 为准。

本机验证正式版界面改动时，使用下面的构建并安装命令。`installRelease` 会先构建当前源码，再安装同一次构建的签名正式包。`ANDROID_SERIAL` 填写 `adb devices` 中的目标设备标识。

```sh
ANDROID_SERIAL='设备标识' ./gradlew :app:installRelease \
  -Pkeyweave.signingPropertiesFile=/private/path/signing.properties
```

Debug 与 Release 各自生成安装包。界面改动完成后，需重新执行对应变体的构建安装任务，并核对设备中的包名、版本和 APK 的 SHA-256。

使用隔离工作树打包时，先核对主工作区与隔离目录的完整差异，将本次交付涉及的入口、组件及未跟踪文件一并带入，再执行构建。跨目录复制 APK 时，同时保留该次构建的元数据和源码对应关系。

发行构建需要独立签名。将 `storeFile`、`storePassword`、`keyAlias`、`keyPassword` 写入项目外的私有 properties 文件，`storeFile` 相对于该文件所在目录。后续升级沿用同一签名并提高 `versionCode`。

Release 已开启 R8 代码优化与混淆、未使用资源裁剪，并压缩 APK 中的 DEX 和原生库，保留所有现有 CPU 架构。Shizuku 动态加载的键盘服务入口通过 `app/proguard-rules.pro` 保留。压缩减少安装包文件体积，安装时系统会解压相应内容；安装占用不等于 APK 文件大小。排查混淆后的崩溃时，请保留对应构建输出中的 `outputs/mapping/release/`。

```sh
./gradlew :app:assembleRelease \
  -Pkeyweave.signingPropertiesFile=/private/path/signing.properties \
  -Pkeyweave.versionCode=5
apksigner verify --print-certs /path/to/app-release.apk
shasum -a 256 /path/to/app-release.apk
```

参见 [设备兼容与验收](./设备兼容与验收.md) 和 [第三方许可](./app/src/main/assets/third-party/)。
