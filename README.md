# 区块产量总览（Sector Production Overview）

一个 Mindustry Kotlin Mod：在同一个窗口里查看**当前星球**所有已占领区块的资源产量。

## 使用

在战役中按 `N`（默认键位）打开星球地图，选择要查看的星球，然后点击屏幕顶部的「产量总览」按钮。窗口会显示：

- 该星球所有已占领区块的**总产量、总发射、总接收**（按资源分类，单位为每分钟）；
- 每个已占领区块的**产量**、**发射**（出口）和**接收**（进口）速率；没有发射/接收的区块会自动隐藏对应行；
- 区块发射到哪个目的地（`→ 目的地`），以及有哪些区块向它发射资源（`← 来源`）；
- 遭到攻击的区块带红色警告图标；
- 排序栏：**名称 / 产量 / 发射 / 接收**，其中「名称」后面的资源按钮用于选择按**哪一种资源**排序。再次点击当前排序项、或点击箭头按钮，可切换升序/降序。默认自动选择该星球产量最高的资源，资源列表只列出该星球实际出现的资源；
- 点击区块名称（或图标）即可关闭窗口，并跳转到星球地图上对应的区块。

在游戏「设置」中新增了本模组的设置页，可以：

- 切换产量单位：默认按**每分钟**显示，也可改为按**每秒**显示；
- 开关资源列对齐：默认关闭；开启时每个资源数值占更宽的固定列，各区块对应列竖向对齐；关闭时按内容自然排列、更紧凑；
- **自定义资源顺序**：打开后可**按住把手拖动**排序的列表，调整各资源在总览窗口中的显示顺序；即使以后新增了资源，也会自动追加到列表末尾，可随时「恢复默认顺序」；
- **自定义显示选项**：可逐项开关星球标题、排序栏、星球总计、产量/发射/接收行、目的地与来源、遭到攻击提示、底部说明，并可隐藏没有产量记录的区块；支持「全部显示」与「恢复默认」；
- **更新检查**：启动约 3 秒后自动检查发布仓库的新版本，发现更新会弹窗，可直接下载 jar 或跳过该版本；默认通过 GitHub 镜像（gh-proxy）访问，也可在设置中关闭镜像、直连 GitHub，或点「立即检查更新」手动检查（会提示正在检查、发现新版本、已是最新或检查失败）。

数据与游戏自带的区块统计面板同口径（每秒刷新一次的平均值，默认显示为每分钟），因此闲置基地会显示「暂无产量记录」。
界面已做中英文本地化（`assets/bundles/bundle.properties`、`bundle_zh_CN.properties`）。

## 安装

把构建出的 jar 放进 Mindustry 的 `mods` 目录（桌面端通常为 `%APPDATA%\Mindustry\mods`），启动游戏，在战役里按 `N` 打开星球地图即可看到「产量总览」按钮。

## 项目结构

- `src/main/` — Kotlin 源码：`SectorProductionMod`（Mod 入口）、`SectorProductionOverview`（总览窗口与排序）、`SectorProductionUi`（星球地图上的入口按钮）、`SectorProductionSettings`（设置页与偏好读写）、`SectorProductionResourceOrder`（自定义资源顺序的保存与排序窗口）、`SectorProductionDisplay`（自定义显示选项）、`SectorProductionUpdateChecker`（更新检查与更新弹窗）
- `assets/bundles/` — 中英文案
- `mod.hjson` — Mod 清单（最小游戏版本 160）

## 构建

本项目基于 Mindustry Kotlin Mod Template，下面的说明都适用。

### 桌面测试构建

1. 安装 JDK 17。
2. 运行 `gradlew jar`（Linux/macOS 下为 `./gradlew jar`）。
3. 生成的 jar 位于 `build/libs` 目录。**这个版本只用于桌面测试，不能用于 Android。**

### 通过 GitHub Actions 构建（全平台）

仓库已配置 GitHub Actions，每次提交都会自动构建 Mod。这需要把项目放到 GitHub 仓库里：

1. 在 GitHub 上创建仓库，上传本仓库内容，按需修改后提交并推送。
2. 打开仓库页面的「Actions」标签，选择列表中最近的一次提交。如果构建成功，「Artifacts」区域会出现下载链接。
3. 下载该 artifact（名称通常为仓库名），解压后把里面的 jar 导入 Mindustry。这个版本在 Android 和桌面上都能用。

### 本地全平台构建

本地构建的配置步骤稍多，做过 Android 开发的话应该不难：

1. 下载 Android SDK，解压后把 `ANDROID_HOME` 环境变量指向它的位置。
2. 安装一个平台（如 `android-34`）以及任意较新的 build-tools（如 `34.0.0`）。
3. 把 build-tools 目录加入 `PATH`，例如 `%ANDROID_HOME%\build-tools\34.0.0`（Linux/macOS 为 `$ANDROID_HOME/build-tools/34.0.0`）。
4. 运行 `gradlew deploy`。一切正常的话，`build/libs` 下会生成同时适用于 Android 和桌面的 jar。
