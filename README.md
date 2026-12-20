# Cockpit Pocket

Cockpit Tools 的 Android 独立移植版：把 Codex 账号转成本机 OpenAI 兼容接口，供手机上的其他应用直接使用。

- 固定本机地址 `http://127.0.0.1:34203/v1`，密钥跨账号、跨重启固定
- 只对外提供 `POST /v1/chat/completions` 与 `GET /v1/models`
- 支持流式与非流式、工具调用、思考摘要、多账号按会话轮询
- 默认**不**注入推理强度，完全跟随客户端（DSH / LineAI 等）的设置
- 推理摘要以 `reasoning_content` 返回，兼容 OpenAI Chat Completions 客户端

> 这是非官方移植版，与 OpenAI、上游 Cockpit Tools 作者无隶属关系。

## 安装

下载 Release 里的 `CockpitPocket-<版本>.apk` 直接安装（Android 8.0+）。

覆盖安装不会清除已登录账号与本机 API 密钥。

## 使用

1. 打开 App → 登录 ChatGPT 账号，或导入 Codex JSON。
2. 服务页 → 选择账号 → 启动本机 API → 复制地址和密钥。
3. 在客户端填 Base URL `http://127.0.0.1:34203/v1`，模型选账号实际拥有的（如 `gpt-6.3-astra`）。
4. 客户端协议选 **OpenAI Chat Completions**，不要选 Responses。

服务页的「最近请求」会显示每轮阶段、推理档位、工具数量、摘要与保活次数，用于定位慢响应。

## 已知限制

- 上游内容策略拦截（如生物风险判定）由服务端决定，本机代理只能如实转达并自动重试一次。
- 长任务耗时取决于上游模型本身，保活只防止空闲连接被中断。
- 仅支持 Codex 账号；其他平台依赖上游主项目。

## 从源码构建

需要任意一台装了 `aapt`、`d8`、`zipalign`、`apksigner` 与 JDK 17+ 的机器（无需 Gradle）：

```sh
cd android
SDK=/path/to/android.jar D8=/path/to/d8.jar bash build.sh
# 产物：out/CockpitPocket.apk
```

首次构建会生成 `out/local.jks` 自签名密钥，请自行备份；**不要把它提交到仓库**。

## 测试

```sh
cd android
cp=out/classes:/path/to/json.jar:/path/to/android.jar
javac --release 8 -cp "$cp" -d out/test test/*.java
for t in PolicySmoke DshSmoke SlowSmoke AccountSmoke RouteSmoke TurnSmoke \
         ChatSmoke LatencySmoke ErrorSmoke RelayKeySmoke ModelsSmoke Smoke AuthSmoke; do
  java -cp "out/test:$cp" io.cockpit.pocket.$t
done
```

`DshSmoke` 需要本机安装 DSH 的 `@earendil-works/pi-ai`，通过 `PI_AI_DIST` 指定其 `dist` 目录。

所有测试只连本机回环与模拟 HTTPS 上游，不发送真实聊天内容或账号凭据。

## 许可

本移植版的 Java 源码随本仓库发布。上游 Cockpit Tools 的全部权利归其作者，详见 <https://github.com/jlcodes99/cockpit-tools>。
