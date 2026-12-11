# Maven Deploy Plugin

IntelliJ IDEA 插件 — 监听 Maven **打包**完成，自动通过 SSH 将 jar 上传到远程服务器。

## 功能

- 🔍 **只在 Maven `package` / `install` / `deploy` 成功后才自动上传**（`clean`、`compile`、`test` 等目标不会触发）
- 🔐 SSH 密码认证 + 密钥认证（支持 ed25519 / rsa-sha2，适配新版 OpenSSH 服务端）
- 📦 自动部署使用本次 Maven 构建明确报告的唯一可部署 JAR
- ⚡ 打包成功后并发 SFTP 上传到多台服务器，带进度与结果通知
- 🔧 上传后可执行远程命令（如 `systemctl restart xxx`）
- 💬 上传**开始**时就弹通知（jar 名/大小/目标服务器），结束后收起并给结果，不会“静默一阵子”
- ♻️ 先校验上传的临时文件，再将已有 JAR 按日期和时分秒备份到服务器同目录，最后替换并执行上传后命令

## 开发环境要求

- JDK 17+
- IntelliJ IDEA 2023.3+ (Community 或 Ultimate)
- Gradle 8.7 (自动通过 wrapper 下载)

## 快速开始

### 1. 在 IDEA 中打开项目

```
File → Open → 选择 D:\mc\maven-deploy-plugin 目录
```

Gradle 默认下载并缓存用于编译和调试插件的 IDEA Community 2023.3.8。若要复用已安装的 IDE，在项目根目录创建仅本机生效的 `local.properties`。例如：

```properties
idea.localPath=D:/software/idea/IntelliJ IDEA 2023.1
```

填写包含 `product-info.json` 的安装目录，保存后重新加载 Gradle 项目。

### 2. 运行 / 调试插件

在 Gradle 工具窗口中执行：

```
Tasks → intellij → runIde
```

这会启动一个新的 IDEA 沙盒实例，其中已经加载了该插件。

### 3. 构建发布包

```
gradle buildPlugin
```

发布包位于 `build/distributions/maven-deploy-plugin-<版本号>.zip`，文件名和包内插件版本都取自 `build.gradle.kts` 的项目版本。

### 4. 跑单元测试

```
gradle test
```

`MavenGoalParserTest` / `JarResolverTest` / `RemotePathTest` 覆盖了「哪个目标算打包」「多模块找哪个 jar」
「`~` 与相对路径的远端目录如何解析」三块最容易出问题的逻辑。

## 项目结构

```
maven-deploy-plugin/
├── build.gradle.kts              # 构建配置 (gradle-intellij-plugin)
├── settings.gradle.kts
├── gradle.properties
├── src/main/
│   ├── java/com/mcp/deploy/
│   │   ├── settings/
│   │   │   ├── MavenDeploySettings.java    # 配置持久化存储
│   │   │   ├── MavenDeployToolWindowFactory.java
│   │   │   └── MavenDeployToolWindowPanel.java  # 右侧面板（列表 / 编辑表单）
│   │   ├── listener/
│   │   │   └── MavenDeployExecutionListener.java  # Maven 事件监听（判断是否打包）
│   │   ├── ssh/
│   │   │   └── SshUploader.java            # SSH/SFTP 上传（重试 / 校验 / 原子替换）
│   │   ├── notify/
│   │   │   └── DeployNotification.java     # 通知弹窗
│   │   └── util/
│   │       ├── MavenGoalParser.java        # Maven goal 解析（是否打包）
│   │       ├── JarResolver.java            # 本地 jar 定位
│   │       └── RemotePath.java             # 远端路径归一化
│   └── resources/META-INF/
│       ├── plugin.xml                      # 插件描述与注册
│       ├── pluginIcon.svg                  # 插件图标（亮色，40×40）
│       └── pluginIcon_dark.svg             # 插件图标（暗色，40×40）
├── src/test/java/com/mcp/deploy/util/      # 纯 Java 单元测试
└── gradle/wrapper/                         # Gradle Wrapper
```

## 使用方式

1. 安装插件后，打开右侧边栏 `Maven Deploy` 工具窗口
2. 点击「新建」配置 SSH 连接信息：
   - 主机地址 / 端口 / 用户名
   - 密码 或 私钥路径（二选一，都填则优先私钥）
3. 点击「测试连接」，与服务器管理员核对显示的 SHA-256 主机指纹，然后保存配置。升级后已有服务器也需要确认一次。密码和私钥口令由 IDEA PasswordSafe 保存。
4. 配置上传目录、**上传后的文件名**，勾选「自动」列表示该服务器参与自动部署
5. 顶部勾选「全局启用」
6. 正常执行 Maven 打包（`package` / `install` / `deploy`），成功后自动上传

从 **1.2.0** 起，同一套 IDEA 用户配置下的所有项目共享服务器列表、认证信息、上传目录、远端文件名、上传后命令、连接超时和开关。在一个项目里新增、编辑或删除服务器，其他已打开的项目也会更新。

升级时，先在**希望沿用配置的旧项目**打开 Maven Deploy 面板。全局配置尚未建立时，插件会自动导入这个项目的服务器和开关；在旧项目中成功执行 Maven 打包也会触发首次导入。空项目可以先打开。全局配置建立后，其他项目的旧配置会保留在原项目中。

勾选某台服务器的「自动」后，**任一项目**在 IDEA 中成功执行 Maven `package`、`install` 或 `deploy`，都会把该项目的 JAR 上传到这台服务器，并执行该服务器配置的上传后命令。多个项目共用固定远端文件名（例如 `app.jar`）时，每次更新都会先备份该位置已有的 JAR。

> 「上传选中」按钮是**手动**触发一次上传，与自动上传互不影响。

### 自动部署和手动上传如何选包

自动部署读取本次 Maven 进程的打包输出，例如 `Building jar: …` 或 Spring Boot 的 `Replacing main artifact … with repackaged archive`。只有输出能确定项目内唯一可部署 JAR 时才上传。多个模块都产出 JAR、静默构建或增量构建没有报告产物时，通知会说明跳过原因。可以单独打包要部署的模块。

「上传选中」沿用手动查找规则，先查项目根 `target`，再查模块 `target`，选择最新的可部署 JAR。两种方式都会排除源码包、测试包、Javadoc、`original-*.jar` 和 `*-plain.jar`。

### 自定义远端文件名（重命名）

编辑服务器配置 →「上传配置」→「远端文件名」：

| 填法 | 本地 `demo-1.0.0.jar` 上传后 | 说明 |
|------|------------------------------|------|
| 留空 | `demo-1.0.0.jar` | 默认：沿用本地文件名 |
| `app.jar` | `app.jar` | 固定名，适合配合 `systemctl restart app` |
| `${jar}` | `demo-1.0.0.jar` | 本地完整文件名 |
| `${name}.jar` | `demo.jar` | 去掉版本号的名字 |
| `${name}-${version}.jar` | `demo-1.0.0.jar` | 名字 + 版本号 |
| `app-${version}.jar` | `app-1.0.0.jar` | 自定义前缀 + 版本号 |

文件名不能包含路径分隔符（要换目录就改「远程目录」），保存时就会校验，填错会直接在表单里报红。
### 服务器上的旧版备份

手动上传和自动部署都按最终远端路径备份。以 `/opt/app/app.jar` 为例，首次部署直接安装；以后每次更新，旧版先保存为同目录的 `app.jar.20261211-153045.bak`，新版继续使用 `app.jar`。日期和时分秒取自发起部署的 IDEA 所在机器。同秒重名时依次追加 `-1.bak`、`-2.bak`。

备份完成后，`idea.log` 会记录完整远端路径。备份失败时，旧 JAR 保持在原位置，部署会在替换和重启前停止。历史备份由用户按需清理。

### 触发范围（重要）

插件监听的是 **IDEA 内的 Maven 运行配置**，也就是 Maven 工具窗口、`Run/Debug Configurations`、
`Execute Maven Goal` 对话框背后创建并执行的那类运行配置：

| 打包方式 | 自动上传 |
|----------|----------|
| Maven 工具窗口双击 `package` / `install` / `deploy` | ✅ 触发 |
| 右键模块 → `Run Maven Build`，或用已有 Maven 运行配置 | ✅ 触发 |
| Terminal / 命令行里直接 `mvn package` | ❌ 不触发（没有运行配置事件） |

在命令行打包、又需要部署时，用面板上的「上传选中」手动上传一次。

## 配置项说明

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| SSH 主机 | 服务器地址 | - |
| SSH 端口 | SSH 端口 | 22 |
| SSH 用户 | 登录用户名 | root |
| 密码 / 私钥 | 认证方式（私钥支持 OpenSSH/PEM，含 ed25519） | - |
| 远程目录 | 上传目标路径，支持 `~/app`、`app`（相对 home） | /opt/app/ |
| 远端文件名 | 上传后的文件名；留空=本地 jar 名，支持 `${jar}` `${name}` `${version}` | 空（用本地名） |
| 连接超时 | SSH 连接/握手的超时（秒）；文件传输本身不设读超时 | 10 |
| 上传后执行 | 远程命令（如重启） | - |
| 自动上传 | 每台服务器独立开关 | 开启 |

## 工作原理

```
Maven 打包执行（package / install / deploy）
     ↓
ExecutionListener.processTerminated()
     ↓ 从 Maven 运行配置读取真实 goals（读不到则解析配置名）
     ↓ 目标里没有 package/install/deploy → 直接跳过，不上传
     ↓ exitCode == 0?
     ↓
从本次构建输出确认唯一可部署 JAR
     ↓
SSH 校验已确认的主机指纹并连接（超时只作用于连接阶段）
     ↓
远端目录归一化：~ 展开为 home，相对路径按 home 解析
     ↓
按「远端文件名」模板生成文件名（留空=本地名，支持 ${jar}/${name}/${version}）
     ↓
上传到同目录的独立临时文件 → 校验大小 → 在服务器同目录备份旧 JAR → 安全替换目标文件
     ↓
可选远程命令
     ↓
弹通知：开始上传（含 jar 名/大小/目标服务器）→ 结束收起 → 成功/失败结果
     ↓
传输失败最多尝试 3 次。替换结果未知、上传后命令失败或结果未知时停止。
```

## 排查：上传不生效 / 上传失败

先看日志：`Help → Show Log in Explorer` 打开 `idea.log`，搜索 `MavenDeployExecutionListener` 或 `SshUploader`。

| 现象 | 日志线索 | 原因与处理 |
|------|----------|------------|
| 打包成功但完全没上传 | `跳过自动上传：本次 Maven 运行不是打包` | 本次运行的目标里没有 `package/install/deploy`（例如只跑了 `clean`）；或运行配置是「Application/Spring Boot」等其他类型，插件只监听 Maven 运行配置 |
| 打包成功但没上传 | `Maven 部署未执行` | 查看通知中的原因。多个模块都有产物时，单独打包目标模块；输出没有产物路径时，可手动上传。 |
| 上传失败：认证失败 | `Auth fail` | 用户名/密码或私钥错误；私钥填了但服务端只接受密码时，密码需一并填写 |
| 上传失败：算法协商 | `Algorithm negotiation fail` | 服务端禁用旧算法（OpenSSH 8.8+ 默认禁用 `ssh-rsa`）；v1.1.0 起换用 mwiede JSch，支持 `rsa-sha2-256/512` 与 ed25519 |
| 上传失败：私钥无法识别 | `invalid privatekey` | 私钥格式不受支持或私钥有 passphrase 未填；建议使用 OpenSSH 格式的 `id_ed25519` / `id_rsa` |
| 上传失败：目录不存在 / 权限不足 | `No such file` / `Permission denied` | 检查远程目录属主与权限；`~/app` 与 `app` 会按登录用户 home 解析 |
| 替换失败 | `未能确认安全替换` | 检查远端目录权限及重命名支持。插件只清理自己的临时文件。 |
| 上传失败：远端文件名非法 | `远端文件名配置有误` / `文件名不能包含路径分隔符` | 「远端文件名」填了带 `/` 的名字或未识别的占位符（如 `${nmae}`）；保存表单时也会拦截 |
| 大 jar 上传超时 | `SocketTimeoutException: Read timed out` | 旧版本把 SSH 读超时设成 10 秒，传输慢时被打断；v1.1.0 起传输阶段不设读超时 |
| 服务重启失败 | `JAR 已更新` | 检查命令退出码和服务状态。命令结果未知时，确认服务状态后再决定是否重试。 |

如果日志里没有任何 `MavenDeployExecutionListener` 记录，请检查面板顶部的「全局启用」和服务器的「自动」开关，并确认本次打包使用了 IDEA 内的 Maven 工具窗口或运行配置。

## 技术栈

- IntelliJ Platform SDK
- JSch（mwiede 维护版 0.2.26）：SSH/SFTP，支持 ed25519 / rsa-sha2
- gradle-intellij-plugin

## 开源协议

Maven Deploy 的项目代码采用 MIT 许可证。随插件分发的第三方依赖适用各自的许可证。[查看 MIT 许可证全文](LICENSE)
