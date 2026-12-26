# vendor/ 目录说明（FongMi/TV 解析内核快照）

本目录不是本项目的原创代码，而是 FongMi/TV 的源码模块快照，按 GPL-3.0 引入。

| 项目 | 内容 |
| --- | --- |
| 上游 | https://github.com/FongMi/TV |
| 许可证 | GPL-3.0 |
| 快照 commit | `230763ca99d8f99d25f7674d6845210d01cbd397`（2026-12-24） |
| 对应模块 | `catvod`、`quickjs` |

## 目录结构

```
vendor/catvod/   上游 catvod 模块：com.github.catvod.*（crawler/net/utils/runtime/bean）+ com.fongmi.quickjs.host.Host
vendor/quickjs/  上游 quickjs 模块：com.fongmi.quickjs.*（源码）、libs/wrapper-java.jar（Java 绑定）、
                 src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libquickjs-wrapper.so、src/main/assets/js/**
```

- `libquickjs-wrapper.so` 由上游 `quickjs/libs/runtime-release.aar` 中的 `jni/<abi>/` 直接抽出，
  上游只提供 `arm64-v8a` 与 `armeabi-v7a` 两个 ABI（无 x86/x86_64）。
- `assets/js/**` 为 drpy2 等 js 站点运行所需的内置脚本与 vendor 库（cheerio / crypto-js / gbk）。

## 本项目的适配改动（按文件）

### 工程化

| 文件 | 改动 |
| --- | --- |
| `catvod/build.gradle.kts`、`quickjs/build.gradle.kts` | 新增模块构建脚本：namespace 保持上游、minSdk 26、Java 17（上游为 Java 21）、依赖改为本仓库版本目录 |
| `settings.gradle.kts`、`app/build.gradle.kts` | 以 Gradle 子模块方式接入，未改动任何既有依赖版本号；新增 gson/guava/jsoup/logger/okhttp-dnsoverhttps 等上游所需依赖 |

### okhttp 4.12 兼容（本仓库锁定的 okhttp 版本为 4.12.0，上游使用 5.x）

| 文件 | 改动 |
| --- | --- |
| `catvod/.../net/Net.java` | 去掉 `webSocketCloseTimeout`（okhttp 5 专有）；WebSocket 超时由 `pingInterval` 控制 |
| `catvod/.../net/OkHttp.java` | 不再注册 `ProxyRedirectInterceptor`（依赖 okhttp 5 的 `Chain` 扩展 API） |
| `catvod/.../net/ProxyRedirectInterceptor.java` | 删除：仅服务于上述按请求切换代理的能力 |
| `catvod/.../utils/Prefers.java` | 用同名 SharedPreferences（`包名 + "_preferences"`）替代 `androidx.preference`，避免连带 appcompat/fragment |

### Java 21 → Java 17（本仓库 JDK 17，AGP 8.5 无法在库 dex 阶段反糖 record）

| 文件 | 改动 |
| --- | --- |
| `catvod/.../utils/Prefers.java` | switch 类型模式改为 if/else |
| `catvod/.../utils/RuntimeModule.java` | 两个 record（Payload / Metadata）改为等价嵌套 final 类 |
| `catvod/.../utils/Decoder.java` | `Content` record 改为等价 final 类（保留同名访问器） |
| `quickjs/.../crawler/Spider.java` | record 模式解构（`instanceof QuickJS.Json(String text)`）改为 Java 17 写法 |
| `quickjs/.../method/Invocation.java` | `Metrics` record 改为等价 final 类 |
| `quickjs/.../utils/HtmlQuery.java` | `Field` / `Query` record 改为等价 final 类 |
| `catvod/.../runtime/{NewPipe,Node,Ocr,Python,Silero,Thunder}*.java` | 删除：外部运行时插件适配（本应用不安装这些插件） |

### 进程内运行适配（本应用新增）

| 文件 | 说明 |
| --- | --- |
| `quickjs/.../InProcess.java`（新增） | 替代上游 `RuntimeModule.QUICKJS`（外部插件 APK）：`System.loadLibrary("quickjs-wrapper")`、从宿主 assets 读取 `js/**`、提供字节码缓存命名空间 |
| `quickjs/.../QuickJSLoader.java` | `RuntimeModule.QUICKJS.load` 改为进程内加载 |
| `quickjs/.../utils/Module.java`、`quickjs/.../crawler/Spider.java` | 资源读取/缓存命名空间改为 `InProcess` |
| `catvod/.../runtime/QuickJsProvider.java`（新增） | 进程内 QuickJS 运行时注册点 |
| `catvod/.../utils/Js.java` | 优先使用上游外部插件；未安装时使用 `QuickJsProvider` 提供的进程内实现 |

## 与上游行为差异（已知）

- okhttp 版本差异导致「按请求切换代理」能力缺失（普通 HTTP/WebSocket 请求不受影响）。
- `RuntimeModule` 的外部插件加载路径保留但不再启用；Python / Node / Thunder 等运行时不可用，
  对应类型站点由应用层明确提示「暂不支持」。
- 未引入上游 `app` 模块的 `JarLoader`/`JsLoader`/`JsHost` 实现，改由本仓库
  `app/.../data/repositories/vod/spider/` 下的 `SpiderJarLoader` / `CatVodKernel` / `CatVodHost` 承担，
  以复用现有的下载缓存、超时、并发与「站点不可用」提示机制。
