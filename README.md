# 牛来股市社区 安卓客户端

[牛来股市社区](https://www.gushi.in)（gushi.in）的非官方安卓原生客户端，用 Kotlin + Jetpack Compose 写成，不是网页套壳。应用包名 `com.gushiin.app`，当前版本 2.2.5（versionCode 33）。

主要功能：

- 帖子、版块、楼层回复与引用、帖子页点链接再返回停在原来的楼层、帖子列表标未读并直达第一条未读、发帖时间与最后回复时间、精华 / 需 TL 查看 / 红包结束等标记
- 帖子里直接画分时 / 日 K 行情小图；附件卡片（大小、在应用内下载到「下载/牛来股市」）；下载资源积分购买（先确认金额）
- 回复框工具栏（和网页一样的 18 个按钮，含实时预览、全屏、上传附件；上传后可复制链接）、点赞积分、看大图双击放大
- 发帖（图片、查看等级、红包、插入股票行情）、编辑、点赞打赏、支付积分查看隐藏内容
- 聊天室（定位到第一条未读、股票代码识别与行情卡片）、私信、系统通知（点通知跳到对应楼层）
- 行情页（仓位控制、涨跌统计、市场量能、涨停表现）、i.gushi.in 量化选股、个股日线 / 分时图
- 登录（含网站人机验证）、记住密码、自动签到

## 编译

需要 JDK 17 和 Android SDK（compileSdk 34）。可以直接用 Android Studio 打开本目录，也可以用命令行：

```bash
# 指定 SDK 位置（或者在 local.properties 里写 sdk.dir=...）
export ANDROID_HOME=/path/to/android-sdk

./gradlew assembleDebug      # 输出 app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest  # 单元测试（Robolectric）
```

## 签名证书不在仓库里

发布用的签名证书（`keystore/gushi.jks`）和密码文件（`keystore/keystore.properties`）**没有包含在本仓库中**，也已写进 `.gitignore`。

- 没有这两个文件时，`assembleDebug` 照常编译，用的是 Android 自带的 debug 证书；`assembleRelease` 会生成未签名的安装包。
- 用自己的证书打 release 包：新建 `keystore/keystore.properties`：

```properties
storeFile=keystore/your.jks
storePassword=...
keyAlias=...
keyPassword=...
```

注意：用其他证书签名的安装包，不能覆盖安装作者发布的版本，需要先卸载。

## 其他说明

- 单元测试用的网页样本在 `app/src/test/resources/`，其中登录后保存的页面已去掉 CSRF 令牌、API Key 和 IP 地址；私信页面样本和依赖它们的测试没有公开。
- `notes/` 是开发时记录的网站协议和问题分析。
- 本项目与 gushi.in 官方无关。

## 许可证

本项目以 MIT 许可证开源，全文见 [LICENSE](LICENSE)。
