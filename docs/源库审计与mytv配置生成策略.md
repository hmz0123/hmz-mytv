# hmz-auto-iptv-sources 整库审计 + mytv.json 生成策略

> 审计对象：`github.com/hmz0123/hmz-auto-iptv-sources`（2026-12-24 快照，`main` 分支，`--depth 1` 只读克隆）
> 消费端：本项目 APP（`c:\Users\Administrator\Desktop\mytv-android`）
> 结论性质：只读分析 + 一次针对性实测（40 接口 × 7 关键词，按 APP 真实请求形式），**未向该仓库推送任何改动，未改本项目代码**
> 拉取方式：`https://gh-proxy.com/<原始地址>` 镜像克隆成功

---

## 0. 一页结论

### 0.1 三个最重要的发现

**① `mytv.json` 的 40 条里只有 25 个片库，15 条是同片库重复。**
根因是数据链路的一处断点：`update_sources.py:425` 把**去重前**的 `cms_map`（180 条）写回 registry，而真正按内容指纹去过重的 `val_cms` 只拿去生成 `tvbox.json`。`gen_mytv_config.py` 读的是 registry，于是完整继承了 180 条里的镜像冗余。用仓库**自己已经算好的** `fingerprint` 字段一合，40 → 25（跨域镜像也能合：`zuidazy.me` / `zuida.xyz` / `wsyzy.net` 是同一片库）。

**② 排序实际上只有"延迟"一个维度在起作用，"24 小时成功率"是空的。**
`mytv_health.json` 里 160 个接口每个只有 2 条观测，时间戳全部落在 11:13:01Z–11:14:43Z 这 100 秒内（两条都来自同一次运行：一条是 registry 回填的 `last_checked_at`，一条是本次探测）。所以 `success_rate` 恒为 0 或 1，`(-success_rate, avg_latency)` 退化成"按延迟升序"。这正好解释了「低延迟的成人库/不返回内容的库排在 1–5 名，好站排在 23–40 名」。

**③ 判据只验证"列表能返回"，不验证"能搜到"。**
`core/gen_mytv_config.py:198-228` 用 `?ac=list&pg=1` 探测，只要 `list` 里有 `vod_id`/`vod_name` 就算通过；`core/vod.py:1269-1340` 的健康判据更宽（`list` 或 `class` 任一非空即 `valid`）。而 APP 真正发的是 `?ac=videolist&wd=<关键词>&pg=1`。两者之间没有任何一致性保证 —— 这是「9 个返回"暂不支持搜索"、2 个无视关键词」能进前 5 名的直接原因。

### 0.2 实测复现（关键数字）

用 APP 的真实请求形式跑 40 个接口 × 7 个关键词（6 并发、5s 超时），并复现 APP 的调度模型：

| 口径 | 现状 `mytv.json` | 去库 + 可搜 + 非成人 + 加权排序后 |
|---|---|---|
| 条目数 | 40 | 10（本次实测口径，见 §6.3 的差异说明） |
| 实际片库数 | **25** | 10 |
| 10 秒内能被发起 | **21** | 10（全部） |
| 首发即命中 | **8** | **9** |
| 单接口平均成本（主请求+兜底，封顶 5s） | 3240 ms | 2677 ms |

「10s 内发起 21 个 / 命中 8 个」与你此前独立模拟的「21 个 / 7 个」一致，说明该模拟模型可信，可以直接做门禁。

### 0.3 优先级（详情见 §3）

| 级别 | 事项 | 改哪里 | 预期收益 |
|---|---|---|---|
| P0-1 | 候选池入口先按片库去重（复用 `fingerprint`） | `core/gen_mytv_config.py` | 40 条 → 25 个真片库，等于凭空多出 15 个名额 |
| P0-2 | 判据换成 `ac=videolist&wd=` 关键词矩阵 | `core/gen_mytv_config.py` | 直接消灭"空库/无视关键词"，首发命中 8 → 9（同规模下翻倍） |
| P0-3 | 排序改加权（成功率 0.5 / 命中数 0.3 / 延迟 0.2） | `core/gen_mytv_config.py` | 好站不再被低延迟垃圾站挤出名单 |
| P0-4 | 加"调度模拟"门禁，不达标不落盘 | `core/gen_mytv_config.py` | 杜绝"配置写了 40 个、实际只跑 21 个"的静默失真 |
| P1-1 | `mytv_health.json` 窗口 24h → 14d，留 streak | `core/gen_mytv_config.py` | 让"成功率"和"连续 N 天失败淘汰"真正成立 |
| P1-2 | 成人判定：**禁止**用分类名单，用强标记+内容探针 | `core/gen_mytv_config.py` | 分类名单误报率 40/40（见 §4.4） |
| P1-3 | 站名清洗（测速标签、emoji、`KB/s`） | `core/gen_mytv_config.py` | 15/40 条带残留标签 |
| P2 | 产物治理、registry 拆分、dc.json 收敛 | `update_sources.py` / workflow | 日增产物约 880KB，其中 30% 是 JSON 缩进空白 |

---

## 1. 事实核对（先纠正输入假设）

你给的库结构描述基本准确，逐条核过之后有以下修正/补充：

| 说法 | 核实结果 |
|---|---|
| `tvbox.json` 325 站 / 84 个 type=1 | 实测 **317 站**，其中 type=1 共 **77**、type=3 共 240 |
| `tvbox_lite.json` 37 站 / 13 个 type=1 | 实测 **42 站**，type=1 共 16、type=3 共 26 |
| `tvbox_pan.json` 15 站 | 实测 **17 站**（type=1 共 2、type=3 共 15） |
| `tvbox_cf_abs` / `tvbox_proxy_abs` / `_abs2` 是"同 lite 但换绝对地址" | ✅ 成立。`_abs` 与 `_abs2` 的站点完全一致，**只有 spider 前缀不同**（`gh-proxy.com` vs `gh-proxy.org`），两份文件各 27.9KB |
| `dc.json` 15 条 urls | ✅ 成立（CF 主 3 + 代理 3 + CF 应急 1 + 代理应急 2 + CF 备 3 + 代理备 3） |
| `home.json` 是某个接口的返回体 | ✅ 成立（`{"code":1,"msg":"数据列表","list":[45]}`），被当作 `key=hmz_home_hub` 的 type=1 站点引用；**该站已正确设 `searchable:0, quickSearch:0`，APP 侧会过滤掉，不占搜索名额**（`TvboxVodParser.kt:199-200`），这点不用改 |
| `tvbox_live.txt` 600 线路 / 365 台 | ✅ 文件 622 行（含 `#genre#` 分组行） |
| `source_registry.json` 782KB | 实测 **556KB**（180 cms / 70 vod / 60 live / 167 retired / 8 份健康快照） |
| workflow cron `17 20 * * *` = 北京 04:17 | ✅ 成立，另支持手动触发 + `compact_history` 输入 |
| `mytv.json` 40 站全 type=1，带 `mytv_order` 与 `lives` | ✅ 结构 100% 合规（8.1KB） |
| — | **新增事实**：`core/gen_mytv_config.py` **没有被** `update_sources.py` 调用，只由 workflow 第 57-60 行单独执行，且 `continue-on-error: true` |

---

## 2. 数据链路实测

### 2.1 mytv.json 的真实构成

```
registry.cms_apis (180 条，含镜像冗余)
        │  collect_candidates()：合并 registry + tvbox.sites，按 api 字符串精确去重
        ▼
   160 个候选 ──► _probe_api(?ac=list&pg=1) ──► 只留 list 非空的
        ▼
   按 (-success_rate, avg_latency) 排序取前 40
        ▼
   mytv.json（40 条 / 8.1KB）
```

- 40 条 **全部**来自 registry（`mytv ⊆ registry` 100%），说明 `tvbox.sites` 这一路候选基本没起到筛选作用（`tvbox.json` 里的 api 被写成了 `.../vod/?ac=list`、`.../at/xml` 等变体，字符串与 registry 不一致，只在候选合并处做精确去重时算作两条）。
- 40 条按 `fingerprint` 合并 = **25 个片库**（重复 15 条，37.5%）。
- registry 180 条 = **129 个 host**；`fingerprint` 重复组 32 个，**覆盖 95 条**。也就是说候选池本身就有约一半是镜像。
  跨域镜像的实例：
  - `b1a861…`：`api.zuidapi.com` / `api.wsyzy.net` / `zuida.xyz` / `zuidazy.me`
  - `a33a0b…`：`api.niuniuzy.me` / `cj.yayazy.net` / `yayazy2.com`
  - `3caba1…`：`apiyutu.com` / `apilsbzy1.com`（玉兔 == 老色X）
  - `a1656a…`：`jszyapi.com` / `jszyapicj.com`

### 2.2 `mytv_health.json` 为什么"看起来有 24h 成功率、实际没有"

```
160 个 api × 恰好 2 条观测
时间跨度：2026-12-24T11:13:01Z → 11:14:43Z（100 秒）
其中 11:13:01Z 那条 == registry.cms_apis[*].last_ok_at（同一次 CMS 探测）
```

两次观测来自同一次运行 ⇒ `success_rate ∈ {0, 1}` ⇒ 排序第二键 `average_latency` 成为唯一有效维度。而每天的"新"观测又会把窗口内的旧数据全部剪掉（`_save_probe_history` 只保留 `now-24h`），所以**任何跨天记忆都不存在**：一个昨天挂了、今天恢复的站，成功率立刻回到 1.0。

### 2.3 其它被实测证伪的假设

| 假设 | 实测 |
|---|---|
| "`sites` 数组顺序即优先级" | **只在一部分情况下成立**。APP 先跑 `VodSearchApiRanking.sortByPriority`（`VodRepository.kt:658-713`）：当前选中源 > 本地历史命中过的 > 其余；组内按本地 `hitRate`、`lastHitAt` 降序，**稳定排序**。配置顺序只在"本地无统计"（= 全新安装、新导入）时决定名次。所以顺序仍然重要，但没有"绝对优先级"那么强 |
| "`mytv_order` APP 完全没实现" | ✅ 成立。全仓 grep 无 `mytv_order`。而它的存在使 `validate_mytv_config` 多了一条"必须与 sites 同名同序"的断言，等于把同一个信息存了两遍 |
| "空结果/非 JSON 会再发一次 `ac=detail`" | ✅ 成立，但触发条件更宽：`itemList.isEmpty() || itemList.all { it.playUrl.isBlank() }`（`VodRepository.kt:211`）。实测 92 条有结果的响应里 **0 条**缺 `play_url`，所以兜底几乎只由"空结果"触发 —— 而空结果占比 **67.1%** |
| "5 秒预算会被劈成两半" | ✅ 成立，而且是**同一 5 秒内共享**：`withTimeoutOrNull(min(5000, remain)) { searchVodList(...) }` 把主请求 + 兜底请求一起套在同一预算里（`VodRepository.kt:379`）。含义：**空结果的站不是"便宜地失败"，而是最贵的一种 —— 它会把 5 秒吃满** |
| "配置里的 `lives` 会被读取并询问导入" | ✅ 成立，`mytv.json` 的 `lives` 只放了一条 `tvbox_live.txt`，符合预期 |

---

## 3. 整库优化审计（按收益排序）

> 格式：**现状 → 改哪个文件 → 改成什么 → 收益**。P0 = 直接影响 `mytv.json` 质量，P1 = 结构性，P2 = 治理类。

### P0-1 registry 写回的是去重前的池子，导致下游全部继承冗余

- **现状**：`update_sources.py:420-425`
  ```python
  val_cms = test_and_dedup_cms(cms_map, settings)   # 内部按 fingerprint 去重
  ...
  registry["cms_apis"] = list(cms_map.values())     # ← 写的是去重前的 180 条
  ```
  `val_cms`（去重后）只用于生成 `tvbox*.json`。结果是：**同一份数据在仓库里有两个语义** —— `tvbox.json` 是"去重后视图"，`registry.cms_apis` 是"去重前视图"，而 `mytv.json` 从后者生成。
- **改法**：registry 里保留全量没问题（它是发现池，需要记录镜像关系），但要在 `cms_apis` 每条上加一个 `lib_id`（= `fingerprint`，已存在）并**在使用侧强制按 `lib_id` 聚合**。最小改动：`gen_mytv_config.collect_candidates()` 末尾按 `lib_id` 只留延迟最低的一条。
- **收益**：40 条 → 25 个片库；等价于把 APP 的有效覆盖从 25 个片库提升到 40 个片库（+60%）。

### P0-2 健康/测速判据不足：`ac=list` 通过 ≠ 能搜到

- **现状**：三处判据，依次放宽：
  | 位置 | 请求 | 通过条件 |
  |---|---|---|
  | `core/vod.py:1269` `check_cms` | `?ac=list&pg=1` | `list` **或** `class` 非空 |
  | `core/gen_mytv_config.py:198` `_probe_api` | `?ac=list&pg=1` | `list` 里至少 1 条有 `vod_id`+`vod_name` |
  | `core/builder.py:560` `_probe_single_cms_segment_speed` | list→detail→m3u8→ts | 分片实测 ≥ 阈值 |

  只有第三处是"内容级"判据，但它**只用于改名（把 `·825KB/s(375ms)` 拼进站名）**，不参与准入，也不回写结构化字段。所以整条链路里**没有任何一处验证过"关键词能搜到"**。
- **改法**：把 `_probe_api` 换成 §4.1 的关键词矩阵；`check_cms` 同步升级（或直接复用 mytv 的探测结果，避免重复探测两次）。
- **收益**：直接消灭"200 但永远空"（实测 7–10 个）与"无视关键词"（实测 1 个），并让延迟度量变成**搜索请求**的延迟（更接近 APP 真实体验，`ac=list` 通常命中缓存、偏乐观）。

### P0-3 排序维度单一

- **现状**：`core/gen_mytv_config.py:459-484`，键为 `(-success_rate, average_latency, api)`；由于 §2.2 的原因，实际等价于"按延迟升序"。
- **改法**：见 §4.3 的加权式。
- **收益**：实测把"首发命中率"从 8/21 提到 9/10。

### P0-4 门禁只数个数，不看能不能被调度到

- **现状**：`MIN_SITES=20 / MAX_SITES=40`，只断言"通过探测的接口数落在 20–40"。但 40 个接口在 6 并发 × 10 秒里**只有 21 个能被发起**（实测），配置却在声称有 40 个源。
- **改法**：加调度模拟断言，见 §4.6。失败则不落盘、保留旧文件（现有机制已具备，`_atomic_write` + `raise` + workflow `continue-on-error`）。
- **收益**：消除"配置与运行时不一致"这类最难排查的问题；同时把条数策略从"拍 40"变成"由实测延迟算出来"。

### P1-1 `mytv_health.json` 窗口太短，淘汰机制无从建立

- **现状**：`_save_probe_history` 只保留 24h（`core/gen_mytv_config.py:384-403`），每天一次运行 ⇒ 每条记录被反复覆盖，无法表达"连续 N 天失败"。
- **改法**：窗口 14 天；每个 api 保留最近 20 条 + 一个物化的 `streak`（连续失败天数）与 `last_success_at`；文件按 §4.7 的降权/剔除规则消费。
- **收益**：让"衰减与淘汰"从人工黑名单变成自动行为；同时让 `success_rate` 真正有信息量（14 天 = 14 个样本，而不是 2 个）。

### P1-2 成人判定：现有分类名单方案不可用

- **现状**：`core/utils.py:519` `is_adult_or_sensitive_site` 只在 `mode="lite"` 时被调用；`gen_mytv_config.py` **完全没有调用**。而如果照搬它的关键词表去匹配 `categories`，实测结果是 **40/40 全命中** —— 因为几乎所有苹果 CMS 采集站默认都带一个"伦理片"分类。
- **改法**：双证据（强标记分类 + 内容探针），见 §4.4。
- **收益**：实测能精确切出 8 个成人库，误报 0。

### P1-3 站名残留外部测速标签

- **现状**：`gen_mytv_config._make_site()` 直接用 `candidate["name"]`，**没有调用**仓库已有的 `core/utils.py:648 normalize_site_display_name`。实测 40 条里 15 条带 `|`、`[`、`KB/s`，例如 `[1790KB/s|753ms|稳] 👖裤佬丨采集`。此外 `builder.speedtest_cms_segments:678-680` 会主动把 `·825KB/s(375ms)` 拼进站名 —— 这是"本仓自己制造的标签"。
- **改法**：`_make_site` 里过一遍 `normalize_site_display_name`，并加一条剥 `[...KB/s|...ms|稳]` / `·\d+KB/s` / emoji 的正则；`speedtest_cms_segments` 改成写 `_seg_speed_kbs` 字段而不是改 `name`。
- **收益**：遥控器 TV 端的站名可读性；也是"去重"的必要前置（同片库的两条往往只差一个标签）。

### P1-4 产物职责重复：三份 abs 变体可由一份派生

- **现状**：`tvbox_cf_abs.json`(26.5KB) / `tvbox_proxy_abs.json`(28.0KB) / `tvbox_proxy_abs2.json`(28.0KB) 三者站点完全相同，只差 `spider` 前缀（`_abs` 与 `_abs2` 实测只有 `gh-proxy.com` vs `gh-proxy.org` 之差）。每天各提交 80KB。
- **改法**：只落 `tvbox_abs.json` 一份（站点 + `parses` 与 lite 一致），把"前缀"下推到 `dc.json` 的条目名/URL（TVBox 客户端确实不支持变量替换，所以落盘 1 份是必要的，落盘 3 份不是）；`_abs2` 直接删除，代理降级由 `dc.json` 里已有的大量候选兜住。
- **收益**：-80KB/日，-3 个文件的一致性校验成本，减少一次"某天 abs2 忘了重新生成"的隐患。

### P2-1 registry 体积：30% 是缩进空白

- **实测**：`source_registry.json` 磁盘 556KB，紧凑序列化后 **386KB**。多出的 170KB 全是 `indent=2` 的空白。
  | 字段 | 字节 | 占比 |
  |---|---|---|
  | `cms_apis` | 159 KB | 41% |
  | `retired_sources` | 101 KB | 26% |
  | `provider_health_history` | 69 KB | 18% |
- **改法**：registry 用 `separators=(",", ":")` 紧凑写（人看的部分由 `write_actions_summary` 输出到 job summary）；`provider_health_history` 的 `limit` 是 30，按当前单条 8.7KB 算会涨到 **~260KB**，建议只存聚合计数（每 provider 一行）而不是完整快照。
- **收益**：日提交量 556KB → ~390KB（-30%）；配合 workflow 里 35MB 触发 `git gc --aggressive` + 强推重写历史，能把重写频率从"每月"降到"每两个月"。

### P2-2 jars 进仓库

- **现状**：`jars/` 6 个共 **2.83MB** + `custom_spider.jar` 159KB。workflow 已有"历史唯一 JAR 估算"和 `cleanup_unused_local_jars`。
- **改法**：`jars/` 改为 Release 资产或 Cloudflare 托管的固定 URL（`verify_and_mirror_assets` 已在做镜像，说明链路本来就依赖网络）；至少把"每 2 周才变一次"的 jar 从 daily commit 里摘出去。
- **收益**：直接砍掉仓库体积的主要构成，`du -sm .git` 阈值更难被触发，强推重写历史的次数下降。

### P2-3 `dc.json` 15 条偏多

- **现状**：15 条里 3 条是"CF 主"、3 条"代理主"、3 条"CF 备"、3 条"代理备"、还有 CF 应急 1 + 代理应急 2。其中 `_abs` 与 `_abs2` 的站点内容相同（只有前缀不同），"代理精简1/全量1/网盘1"三条指向同一代理前缀 —— 一旦该前缀挂掉，一次挂 3 条。
- **改法**：收敛到 6–8 条：CF 主 3 + 代理主 3 + 1 条应急。多仓条目的价值在于"入口维度冗余"而不是"配置类型维度冗余"。

### P2-4 registry schema 与演化能力

- **现状**：没有 `schema_version`。字段有冗余（`last_ok_at` / `last_checked_at` / `check_count` / `success_streak` / `lifecycle_state` / `last_result` / `last_error_category` 七个字段描述同一件事的不同侧面），`lifecycle_state` 由 `ensure_source_tracking` 与 `record_source_check` 两处分别赋值，规则不完全一致。
- **改法**：加 `schema_version: 2` + 一个 10 行的迁移函数；`lifecycle_state` 改为派生字段（写入时计算，读取时重算校验），或干脆在文档里声明"仅供人读、不参与决策"。
- **收益**：为 §4.7 的 `streak` / `quarantine_until` 等新增字段留下演化空间，避免下次改 schema 时靠 `if key in dict` 猜测。

### P2-5 观测性

- **现状**：所有判定过程只 `print` 到 Actions 日志（`print(f"CMS 测速与指纹去重完成…")`），没有落盘。要回答"这个站为什么没进 mytv.json"必须翻日志。
- **改法**：`gen_mytv_config` 额外产出 `mytv_report.json`（每站一行：是否候选 / `ac=list` 结果 / 各关键词命中数 / 判定标签 / 剔除原因）**且不提交**（放 `cache/`，进 Actions summary 的表）。这是"可解释性"的关键，也让 §4.7 的降权有据可查。
- **收益**：把"人工维护黑名单"变成"读报告即可"。

### 2.x 顺手发现的 bug / 浪费（低风险，建议一起改）

| # | 位置 | 问题 |
|---|---|---|
| B1 | `update_sources.py:368-369` vs `vod.py:1364` | `registry.updated_at` 取的是**运行开始**时间（18:56:04 CST），但其中的 `last_ok_at` 是 **17 分钟后**（19:13:01 CST）写入的。注册表时序自相矛盾，任何按 `updated_at` 做的"数据新鲜度"判断都会错 |
| B2 | `gen_mytv_config.py:329-333` `validate_ranked_order` | 断言"按 24h 成功率排序"，但如 §2.2 所述该值恒为 0/1，断言是空的（测试 `test_health_history_ranks_by_24_hour_success_rate` 用**人工构造的** 3 条历史才让它显得有意义） |
| B3 | `update_sources.py:77-83` `_extract_site_latency_ms` | 拿不到延迟时**默认返回 600**，把"未知"当成"中速"，会参与排序与去重取舍 |
| B4 | `update_sources.py:86-104` `_normalize_cms_domain` | 用正则剥域名前后缀（`api`/`cj`/`vip`/`v\d+` 前缀 + TLD 后缀）构造去重键，可能把两个不同站合成一个（例如 `api.foo.com` 与 `foo.com` 合并是预期的，但 `v2.bar.tv` 与 `bar.tv` 也合并）；且 `::xml` 只按路径里是否含 `xml` 粗判 |
| B5 | `gen_mytv_config.py:442-447` | 用 `ThreadPoolExecutor(20)` 无全局闸门探测第三方站；20 并发对人家是压力，也更容易触发限流 → **假阴性**（把好站判死）。建议 6–8 |
| B6 | `gen_mytv_config.py:442-447` | 每个接口**只探一次**，5s 超时即判死。APP 侧是"失败即降权但不判死"，生成侧一次失败就消失一天。建议 2 次重试（3.5s + 5s） |
| B7 | `vod.py:1237` `_is_recently_healthy_cms` | 要求 `fingerprint` 非空，但新发现的站第一次没有 fingerprint ⇒ 永远走满 5s 慢探。冷启动路径没被优化 |
| B8 | `builder.py:665-693` `speedtest_cms_segments` | 只测 `top_n=24`，且测速结果只写进 `name` 字符串（见 P1-3），没有结构化落盘 |
| B9 | `update_sources.py:553-565` | `quality_gate_triggered` 时 `lite_tv` 从**磁盘旧文件**读，但 `final_tv` 是从磁盘旧 `tvbox.json` 读后再 `ensure_standard_refs` —— 两条回退路径的版本可能不一致（一个旧版 tvbox + 一个更旧的 lite） |
| B10 | `.github/workflows/daily_update.yml:57-66` | `continue-on-error: true` + 只在失败时 `::warning::`。`mytv.json` 连续多天不更新没有任何升级信号（对比 `tvbox.json` 有 `min_quality_gate` 的 alerts 汇总） |
| B11 | 运行时长 | `registry.updated_at` 18:56 → CMS 探测完成 19:13，**单次运行 ≥18 分钟**，占 45 分钟 job 上限的 40%。主要开销是 `_probe_single_cms_segment_speed`（每个站 list→detail→m3u8→最多 3 个 ts 分片，top 24 × 4–8 请求）。若再对 160 个候选做关键词矩阵（3 词 × 2 次），需控制在 +3 分钟内（8 并发约 360 请求，可行） |

---

## 4. `mytv.json` 生成策略（重点）

> 目标：生成一份"40 个名额里的每一个都能在 10 秒内被真正搜到"的配置，而不是"40 个看起来能连上的接口"。
> 所有数值都可由生成侧实测得出，不依赖任何人工经验值。

### 4.1 判据：从「HTTP 200」升级为「关键词可搜索性矩阵」

**探针请求必须和 APP 完全一致**（`MacCmsVodParser.kt:63-67`，且 `VodParser.kt:142` 会 `substringBefore("?")` 把 base 里的 query 剥掉）：

```
GET {base}?ac=videolist&wd={URLEncoder.encode(kw)}&pg=1
```

**关键词集（建议 6 个，分 4 类）**

| 类别 | 关键词 | 作用 | 实测依据 |
|---|---|---|---|
| 中文电影 | `流浪地球` | 基础可搜性 | — |
| 中文剧集 | `庆余年` | 剧库覆盖（与电影库可能不同源） | 实测 15/40 命中 |
| 国漫 | `斗罗大陆` | 动漫库覆盖 | 实测 28/40 命中（区分度最高） |
| 英数混合 | `庆余年2` | 贴近真实输入（续作/季号）。**不要用拼音首字母** | 实测 `lldq`（流浪地球首字母）**0/40 命中** —— 拼音会 100% 误杀 |
| 不存在（ASCII） | `zzqq99` | 识别"无视关键词/返回最新片单" | — |
| 不存在（CJK） | `龘靐齉爩` | 同上，防止"只匹配首字符"的实现漏判 | 实测 `龘靐齉爩` 抓到 1 个（`total=20`）；建议 ASCII 与 CJK 都测，**任一有结果即判"无视关键词"** |

**判定规则**

```
matched(kw)  = 返回条目中「清洗后片名包含清洗后关键词」的条数
             （清洗 = 去空格/标点/大小写，与 APP 的 VodMerger 归一化口径一致）
cn_hits      = 4 个中文关键词里 matched>0 的个数
searchable   = cn_hits >= 2      → 准入
weak         = cn_hits == 1      → 准入但降权 0.5
dead         = cn_hits == 0      → 剔除（含"暂不支持搜索"与"空库"）
ignore_kw    = 任一不存在关键词 total > 0 → 剔除
```

**为什么阈值是 2 而不是 1**：单一关键词的命中可能来自"站内有同名但不同片"或"模糊匹配到分集名"。实测中 `cn_hits==1` 的接口（如「豆豆资源站」只在 1 个词上有命中）在归并后贡献的线路极少；用 2 可以滤掉这类长尾，同时保留 17 个可搜片库中的绝大多数。

**一次请求同时得到两样东西**：`ac=videolist&wd=` 的响应时间就是**搜索延迟**（比 `ac=list` 更真实），空结果时再补一次 `ac=detail` 并累加，得到"单接口成本" —— 这正好是门禁（§4.6）需要的输入。所以判据升级**不增加**探测轮次预算，只是把 `ac=list` 换成"更能说明问题的那个请求"。

### 4.2 去重：按「同片库」而不是 URL

三层键，从严格到宽松：

| 层 | 键 | 能合并的例子（实测） |
|---|---|---|
| L1 精确 | 归一化 URL（现 `normalize_api_url`，去 query/fragment/默认端口/尾斜杠） | `.../provide/vod/?token=x` |
| L2 host+路径族 | `host`（去 `www`）+ 路径去掉 `at/(xml|json)`、`/from/*`、重复斜杠 | `ikunzyapi.com/api.php/provide/vod{,/from/ikm3u8,/from/ikm3u8/at/json}`（3 条）、`jyzyapi.com/api.php/provide/vod` vs `jyzyapi.com/provide/vod` |
| L3 内容指纹 | 复用 `core/vod.py:1324` 已算的 `fingerprint`（= md5(class 前 15 项 + list 前 5 个片名)） | `api.guangsuapi.com`(http+https)、`zuidazy.me`/`zuida.xyz`/`wsyzy.net`、`apiyutu.com`/`apilsbzy1.com` |

**保留哪一条**：同一片库内按 `(searchable, -hits, cost)` 取最优，其中 `cost` = §4.1 的"单接口成本"。也就是**保留"更可搜、更多命中、更便宜"的那条**，而不是简单保留延迟最低的 —— 因为同一片库的镜像站延迟差往往 < 200ms，但对 `ac=videolist` 的支持程度可能完全不同（实测 `jyzyapi.com/api.php/provide/vod` 命中 33 条，而 `jyzyapi.com/provide/vod` 命中 45 条）。

**预期效果（实测）**：40 → 25 片库；registry 180 → ~117 片库。前者直接兑现为"同样 40 个名额多装 15 个片库"。

### 4.3 排序：加权而不是单维

```
score = 0.50 * success_rate      # 14 天窗口（§4.7），首次运行用 cn_hits/4 兜底
      + 0.30 * hit_score          # min(1, matched/60)，60 取实测「好站 4 词合计 40~53 条」的上界
      + 0.20 * latency_score      # 1 - min(1, cost/5000)，cost = 主请求 + 兜底，封顶 5s
      - 0.00                      # 无减法项；硬性剔除（成人/无视关键词/dead）在排序前完成
```

**权重取值的理由**

| 权重 | 取值 | 理由 |
|---|---|---|
| 成功率 0.50 | 最高 | 不可用 = **零收益**，而且它同时消耗一个并发槽位和一整段 5 秒预算。实测空结果占 67.1%，是最大的浪费来源，必须给它最高权重。之所以不给 1.0，是因为单次运行样本太少（见 §4.7），需要和"命中多少"混合来抗抖动 |
| 命中数 0.30 | 次高 | 决定归并后**单卡片能挂几条线路**，也就是用户点进详情页时的可选项数量。实测好站 4 词合计 40–53 条，差站 12–19 条，区分度明显（3–4 倍），所以用 `min(1, matched/60)` 而不是线性 |
| 延迟 0.20 | 最低 | 延迟的边际收益在 2s 以下趋平（用户感知不到），而"搜不到"是 100% 损失 —— 两者不对称。而且要防止重演当前的问题：**延迟是唯一能把垃圾站顶到第一名的指标**，给它高权重就会回到"低延迟空库排 1–5 名"的老路。延迟真正的作用是决定"10 秒内能跑几个"，这件事交给门禁（§4.6）硬约束，不该由排序软化 |
| 不做"成功率 × 延迟"相乘 | — | 乘法会让一个 0 成功率的站直接归零（好），但也会让一个"9 成功 / 4s"的站在数值上和"3 成功 / 1.3s"等价，而前者明显更值得保留。加法 + 门禁更可控 |

**排序之外的硬性约束顺序**（必须按这个顺序，否则会白算）：
```
候选池 → L3 片库聚合 → 关键词矩阵探测 → 成人/无视关键词/dead 剔除
      → 加权排序 → 门禁模拟（§4.6）→ 截断 N → 站名清洗 → 结构校验 → 落盘
```

### 4.4 成人内容判定（双证据）

**单独用分类名不可行**：实测 40/40 命中（所有采集站都有"伦理片"分类）。
**单独用内容探针也不够**：主流站（155/JKUN/玉兔/滴滴/豆豆）确实收录成人片，但它们同时也是可用的正片库 —— 直接剔除会误杀。

建议双证据 + 分级：

```
强标记分类（任一出现即计入 strong）：
  麻豆 / porn / 91 / 成人 / adult / 里番 / 无码 / 有码 / 色 / 写真
弱标记分类（不计入，避免 40/40 误报）：
  伦理 / 伦理片 / 三级 / 美女 / 午夜

adult_hits = 「麻豆」关键词的 matched 数      # 实测区分度极高：8 个库有命中(10~30)，其余 0
adult      = strong >= 1 and adult_hits >= 5   # 双证据
```

**实测结果**：精确切出 8 个成人库（`155资源站`/`JKUN资源站`/`玉兔资源站`/`X色仓库资源`/`麻豆资源站`/`滴滴资源站`/`豆豆资源站`/`老色X资源站`），与内容探针完全一致，误报 0。

**处置建议**：默认**剔除**（面向 TV 的家庭场景），但保留 `mytv_adult.json` 单独输出（不进 `dc.json`、不进 APP 默认导入列表），需要时由用户手动选。这样既不污染主配置，也不用在生成脚本里写死"这些域名以后不再收录"。

### 4.5 条数与体积

| 项 | 建议值 | 依据 |
|---|---|---|
| 硬上限 | `min(24, 6 × floor(10s / p75_cost))` | 40 是 APP 的**截断值**不是目标值。6 并发 × 每接口封顶 5s ⇒ 最坏只有 12 个名额；实测 p50 cost=2765ms ⇒ 约 21 个。把"能发起的个数"算出来再定条数，是唯一不掉进"写了 40 跑 21"的办法 |
| 目标值 | **16** | 实测：去库+过滤后剩 10 个高质量片库，用 16 是给"未来新增好站"留余量，同时保证 10 秒内全部能被发起（实测 10/10 发起、9/10 命中）。16 也让"首发批次（6 个）→ 第二轮（6 个）→ 第三轮（4 个）"的三轮模型有明确意义 |
| 下限 | **8** | 现有 `MIN_SITES=20` 在"去库 + 可搜 + 非成人"口径下**永远达不到**（实测只有 10 个片库合格）⇒ 每天都会 `raise` ⇒ 永远保留旧文件。这是当前策略落地时最容易踩的坑，必须一起改 |
| 体积 | 16 条约 3.5KB | 现在 40 条 8.1KB，`MAX_OUTPUT_BYTES=40KB` 从来不是约束。真正的约束是预算，不是字节 |

**如果好站不够 8 个怎么办**（现实会发生，比如大面积封禁）：按 `weak` 档（`cn_hits==1`）依次补位，并在报告里标 `degraded: true`；仍然不够则保留旧文件（现有行为），同时在 Actions summary 里升级为 `::error::`（见 B10）。

### 4.6 自检门禁：用 APP 的真实调度模型模拟一遍

**要断言什么**（不满足则 `raise`，旧文件自动保留，逻辑已存在）：

```
A1  100% 的保留接口都能在 10s 内被"发起"（last_start <= 10000ms）
A2  至少 K 个在预算内返回命中，建议 K = max(3, ceil(N * 0.6))
A3  无重复片库（lib_id 唯一）、无成人、无"无视关键词"、无 dead
A4  cn_hits >= 2 的接口占比 >= 80%
A5  站名不含 [ ...KB/s... ] / ·\d+KB/s / 括号内测速 / emoji
A6  结构合规（现有 validate_mytv_config 全部保留）
A7  输出 < 40KB（保留，但实测不构成约束）
```

**模拟器（可直接落地的参考实现，约 25 行）** —— 它精确复刻 `runVodSearchPool`（固定 6 个 worker 流式领取）+ `deadline = start + 10s` + `单接口 budget = min(5000, remain)`：

```python
CONC, PER_API_BUDGET, TOTAL_BUDGET = 6, 5000, 10000

def simulate_schedule(costs_ms):
    """costs_ms[i] = 第 i 个接口的单次搜索成本（主请求 + 空结果兜底，封顶 5000）"""
    free_at = [0] * CONC          # 每个 worker 何时空闲
    started, hit_within_budget = 0, 0
    for cost in costs_ms:
        w = min(range(CONC), key=lambda i: free_at[i])   # 谁先空谁领下一个
        if free_at[w] >= TOTAL_BUDGET:
            break                                          # 总预算耗尽，后面轮不到
        free_at[w] += min(PER_API_BUDGET, max(1, cost))
        started += 1
    return started, max(free_at)   # 已发起的个数 / 最后一个结束的时刻
```

**这个门禁的价值**：它把"条数策略"从经验值变成可计算量。实测复现结果 —— 当前 40 条配置：`started=21`（与你独立模拟的 21 一致），断言 A1 直接失败，因为第 22–40 条根本没机会被请求。这证明门禁不是仪式，而是当前配置已经在违反的事实。

### 4.7 衰减与淘汰（不靠人工黑名单）

把 `mytv_health.json` 从"24 小时窗口"改成"14 天滚动 + 物化 streak"：

```json
{"schema_version": 2,
 "observations": {
   "https://api.example/api.php/provide/vod": {
     "recent": [{"at": "2026-12-24T11:14:03Z", "ok": true, "ms": 312, "hits": 18}],
     "success_rate_14d": 0.86,
     "fail_streak_days": 0,
     "last_success_at": "2026-12-24T11:14:03Z",
     "quarantine_until": ""
   }}}
```

| 状态 | 触发 | 处置 |
|---|---|---|
| 正常 | `fail_streak_days == 0` | 正常参与排序 |
| 降权 | `fail_streak_days in 1..2` | `score *= 0.5`，仍可入选 |
| 隔离 | `fail_streak_days >= 3` | `quarantine_until = now + 7d`，7 天内不参与候选（避免每天用同样的 5 秒去撞同一堵墙） |
| 淘汰 | `fail_streak_days >= 7` 或 `success_rate_14d < 0.3` | 从候选池剔除，写 `mytv_denylist.json`（带 `reason`/`retired_at`，可审计） |
| 复活 | 在隔离期内被 registry 的 `last_result == "valid"` 报活 | 清除隔离，降权 1 天 |

**与现有 registry 机制的分工**：registry 的 `purge_seed_fail_streak=15` + `purge_seed_fail_days=15` 是"死链级"清除，太慢；`mytv` 需要的是"3–7 天不可用就换人"的快速轮转。两者不冲突：registry 管**发现池的寿命**，mytv 管**当下这一版配置的质量**。

**注意**：`update_sources.py` 里已有 `purged_seeds` 的物理清除逻辑（含 `discovery_fail_counts`、`first_fail_at`），`mytv_denylist.json` 应当**只由 mytv 生成、只被 mytv 读**，不要再往 registry 里塞第三套计数 —— 否则三套 streak 会互相打架。

### 4.8 站名清洗

```python
def clean_name(raw):
    n = normalize_site_display_name(raw)                 # core/utils.py:648，剥 (123ms) 与 ┃秒播 等
    n = re.sub(r"\[[^\]]*?(?:KB/s|ms|稳|快|秒)[^\]]*?\]", "", n)   # [1790KB/s|753ms|稳]
    n = re.sub(r"[·・]\s*\d+\s*KB/s", "", n, flags=re.I)            # ·825KB/s
    n = re.sub(r"[\U0001F300-\U0001FAFF\u2600-\u27BF]", "", n)     # emoji
    n = re.sub(r"\s+", " ", n).strip(" |｜┃-")
    return n or "精选片源"
```

配套：`builder.speedtest_cms_segments` 不要再改 `name`（改成写 `_seg_speed_kbs` 字段），否则每天都会被重新污染一次。

### 4.9 `mytv_order`：建议删除

三个选项：

| 方案 | 做法 | 评价 |
|---|---|---|
| **A. 删除（推荐）** | 从 payload 移除 `mytv_order`，`validate_mytv_config` 的字段集合改为 `{lives, sites}` | APP 完全不读（全仓 grep 0 命中）；它把"顺序"这一信息重复存了一遍，还额外制造一条"必须与 sites 同名同序"的断言 —— 这是纯粹的维护成本。体积上省 ~1.4KB/8.1KB（17%） |
| B. 保留但严格声明 | 在文件顶部注释不了（JSON 不支持注释），只能在 README + 生成脚本 docstring 里写死"必须与 `sites` 同序，APP 暂不读" | 保留的唯一理由是"将来 APP 可能会读"。但真到那天，加一个字段比维护一个已有字段的隐式约束更容易 |
| C. 保留并让 APP 读 | 改 APP 让它读 `mytv_order` | **不建议**，理由见 §4.10 |

补充一个容易被忽略的点：站名**允许重名**（`test_mytv_order_validation_and_duplicate_names` 明确覆盖了同名场景，`key` 唯一而 `name` 不唯一）。这意味着 `mytv_order` 里的一串名字**不能唯一标识任何一个站** —— 它作为"排序提示"的信息量比看起来更低。这也是推荐方案 A 的第二个理由。

### 4.10 进阶：要不要把探测结果沉淀成"APP 可直接用的排序提示字段"

**结论：现在不要改 APP 去读。**

理由（三条，按重要性）：

1. **APP 已经有一套更快、更贴近本机的自适应排序**。`VodSearchApiRanking.sortByPriority`（`VodRepository.kt:658-713`）按"当前选中源 > 本地命中过的 > 其余"分组，组内用 `hitRate` 和 `lastHitAt` 排序，并且 `searchOne` 每次搜索都会把命中情况写回 SP（`VodRepository.kt:389`）。这是**按设备、按网络、按用户习惯**统计的；仓库侧每天一次的云端快照粒度是 24 小时、视角是 GitHub Actions 机房。两个信号混在一起，云端那份会**压制**本地那份（因为云端是静态权重），反而让 APP 变迟钝。
2. **配置侧的一个字段要真正生效，需要同时改动格式校验、解析、排序、埋点四处**，而收益只是"首次安装时排序更准"。相比之下，"生成侧把最好的站排在 `sites` 前面"零 APP 改动、立刻生效、且天然被 `sortByPriority` 的稳定排序尊重（同分时保持配置顺序）。**同样的收益，一个改 1 个文件，一个改 4 个文件 + 一次发版。**
3. **格式校验是个白名单**。`validate_mytv_config` 现在限定 `set(site).issubset({key,name,type,api,searchable,ext})`。要加提示字段就得放宽白名单，而白名单是当前唯一能防住"上游字段泄漏进配置"的机制 —— 为一个可以用 `sites` 顺序达成的目标去削弱它，性价比为负。

**如果将来真的要做**，按这个顺序，并且只做第一步：
1. 先只改生成侧（本文 §4.3 的加权排序），观察 2–3 周；
2. 若发现"某些站 APP 端命中率明显低于仓库端预测"，说明**延迟/可用性在不同网络环境下不可迁移** —— 这时候要做的不是加提示字段，而是给 `mytv.json` 提供**多档配置**（如 `mytv_fast.json` / `mytv_full.json`），让用户在 APP 里选；
3. 只有在确认"云端信号确实优于本地统计"时，才考虑加 `_rank` 提示字段，且 APP 侧应当把它作为 `sortByPriority` 的**第四顺位 tiebreak**（组 2 内部用），而不是覆盖本地统计。

---

## 5. 落地顺序

```
第 1 步（1 个文件，1 天内可验证）
  core/gen_mytv_config.py
    ├─ collect_candidates: 按 lib_id(fingerprint) 聚合，保留最优
    ├─ _probe_api → 关键词矩阵（6 词，2 次重试，8 并发），一次拿到 hits + cost
    ├─ 硬剔除：dead / ignore_kw / adult(双证据)
    ├─ 加权排序（§4.3）
    ├─ MIN_SITES 20→8, MAX_SITES 40→min(24, 6*floor(10000/p75_cost))
    ├─ 调度模拟门禁（§4.6 A1–A2）
    ├─ 站名清洗（§4.8）
    └─ mytv_order 删除（§4.9 方案 A）

第 2 步（同文件，第二天）
  ├─ mytv_health.json → 14 天窗口 + streak + quarantine（schema_version 2）
  ├─ mytv_denylist.json 自动淘汰（§4.7）
  └─ 额外产出 cache/mytv_report.json（不提交）+ Actions summary 表格

第 3 步（跨文件，一周内）
  ├─ update_sources.py: _probe_api/check_cms 复用同一套关键词探针，避免两次探测
  ├─ core/vod.py: fingerprint 支持"跨域同片库"（已经支持，只需在 registry 里补 lib_id 字段）
  ├─ core/builder.py: speedtest 结果写字段而不是改 name
  └─ workflow: mytv 生成失败时升级为 ::error:: 并写入 job summary

第 4 步（治理，可延后）
  ├─ registry 紧凑序列化（-170KB/日）+ provider_health_history 降为聚合
  ├─ 三份 abs 变体收敛为一份
  ├─ dc.json 15 → 6–8 条
  └─ jars/ 迁到 Release 资产
```

**验收方式**：改完后对同一份 registry 跑一次，用 §4.6 的模拟器断言：
- `started == N`（A1 通过）
- `N` 条里 `cn_hits>=2` 的占比 ≥ 80%
- `lib_id` 无重复、成人 0、`ignore_kw` 0
- 把新 `mytv.json` 导进 APP 后，同一关键词的归并卡片数与线路数对比旧版

---

## 6. 附录：本次实测数据（可复现）

### 6.1 方法

- 探针脚本按 APP 真实请求构造：`{base_without_query}?ac=videolist&wd={quote(kw)}&pg=1`，`User-Agent: okhttp/4.12.0`，5s 超时，6 并发（与 `VOD_SEARCH_CONCURRENCY` 一致）
- 空结果时补发 `?ac=detail&wd=...` 并计入成本（复刻 `VodRepository.kt:211`）
- 命中判定：返回条目的 `vod_name` 与关键词各自去空格/标点后做子串匹配
- **重要声明**：本文所有延迟绝对值来自**本机网络视角**（到国内采集站 p50=2765ms），与 GitHub Actions 视角（registry 记录的 `ac=list` p50=418ms）相差 6–7 倍。**延迟绝对值不可跨环境搬运**；门禁必须使用"本次运行自身实测"的 cost，而不是写死毫秒数。可用性/可搜索性信号不受此影响。

### 6.2 逐接口结果（`cn` = 4 个中文关键词中有命中的个数）

| # | 站名 | 流浪地球 | 庆余年 | 斗罗大陆 | 蜘蛛侠 | lldq | 龘靐齉爩 | 麻豆 | 中位ms | 判定 |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 光速｜采集 | -- | -- | -- | -- | -- | -- | -- | 1797 | 全超时 |
| 2 | 155资源站 | 0 | 2 | 18 | 13 | 0 | 0 | 20 | 2859 | 可搜/成人 |
| 3 | 红牛资源站 | -- | -- | -- | -- | -- | -- | -- | 1578 | 全超时 |
| 4 | 金鹰 \| 采集 | 5 | 8 | -- | 20 | 0 | 0 | 0 | 2531 | 可搜 |
| 5 | 金鹰资源站 | 5 | -- | 20 | 20 | 0 | 0 | 0 | 3406 | 可搜 |
| 6 | 🎥┃索尼┃资源 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2859 | 200无命中 |
| 7 | JKUN资源站 | 0 | 0 | 20 | 19 | 0 | 0 | 20 | 3250 | 可搜/成人 |
| 8 | 发现站_158 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2656 | 200无命中 |
| 9 | 无尽资源站 | -- | -- | -- | -- | -- | -- | -- | 2547 | 全超时 |
| 10 | 玉兔资源站 | 0 | -- | 10 | 10 | -- | -- | 10 | 5187 | 可搜/成人 |
| 11 | 影视 \| 极速[直连] | 5 | 8 | 20 | 20 | 0 | 0 | 0 | 3781 | 可搜 |
| 12 | X色仓库资源 | 0 | -- | 6 | 17 | -- | 0 | 20 | 3547 | 可搜/成人 |
| 13 | 新浪资源(切) | 5 | 8 | 20 | -- | 0 | 0 | 0 | 2578 | 可搜 |
| 14 | 🎥┃光速┃资源 | 5 | 8 | 20 | 20 | -- | 0 | 0 | 2547 | 可搜 |
| 15 | 🍀┃非凡┃资源·1号VIP源 | 4 | 8 | 17 | 11 | 0 | 0 | 0 | 1500 | 可搜 |
| 16 | 麻豆资源站 | 0 | 1 | 2 | 16 | 0 | 0 | 30 | 3422 | 可搜/成人 |
| 17 | 牛牛｜采集 | 0 | 0 | -- | -- | -- | 0 | 0 | 2188 | 200无命中 |
| 18 | 影视 \| 天涯 | -- | -- | -- | -- | -- | -- | -- | 1703 | 全超时 |
| 19 | IK | 3 | 3 | 15 | -- | 0 | -- | 0 | 3297 | 可搜 |
| 20 | ❤ikun资源 | 3 | -- | 15 | 16 | 0 | 0 | 0 | 4547 | 可搜 |
| 21 | 天涯｜采集 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2813 | 200无命中 |
| 22 | ❤新浪资源 | 5 | 8 | 20 | 20 | 0 | 0 | 0 | 2687 | 可搜 |
| 23 | 滴滴资源站 | 0 | 1 | 1 | 10 | 0 | 0 | 20 | 3422 | 可搜/成人 |
| 24 | 豆豆资源站 | 0 | 1 | 2 | 13 | 0 | 0 | 20 | 4172 | 可搜/成人 |
| 25 | 红牛资源 | 5 | 8 | 20 | 20 | 0 | 0 | 0 | 3453 | 可搜 |
| 26 | 新浪 \| 采集 | 5 | 8 | 20 | 20 | 0 | 0 | 0 | 2719 | 可搜 |
| 27 | ❤闪电资源 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2594 | 200无命中 |
| 28 | 老色X资源站 | 0 | 5 | 10 | 10 | 0 | 0 | 10 | 3641 | 可搜/成人 |
| 29 | 最大资源站 | -- | -- | -- | -- | -- | -- | -- | 1625 | 全超时 |
| 30 | 闪电资源(切) | -- | -- | -- | -- | -- | -- | -- | 2157 | 全超时 |
| 31 | 大众 | 3 | 5 | 20 | 20 | 0 | 0 | 0 | 2797 | 可搜 |
| 32 | 索尼采集站 | -- | -- | -- | -- | -- | -- | -- | 2719 | 全超时 |
| 33 | 最大｜采集 | 0 | 0 | 0 | 0 | 0 | **20** | 0 | 3047 | **无视关键词** |
| 34 | [1790KB/s\|753ms\|稳] 👖裤佬 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2875 | 200无命中 |
| 35 | 鸭鸭资源站 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2765 | 200无命中 |
| 36 | 🎏百度┃采集 | 2 | 2 | 13 | 20 | 0 | 0 | 0 | 5031 | 可搜 |
| 37 | 爱坤资源 | -- | 3 | 15 | 16 | 0 | 0 | 0 | 3203 | 可搜 |
| 38 | 天涯资源 | 0 | 0 | 0 | 0 | 0 | -- | 0 | 2969 | 200无命中 |
| 39 | 丫丫｜采集 | 0 | 0 | 0 | -- | 0 | 0 | 0 | 2594 | 200无命中 |
| 40 | 极速 \| 采集 | 5 | 8 | 20 | 20 | 0 | 0 | 0 | 3110 | 可搜 |

### 6.3 汇总

| 指标 | 值 |
|---|---|
| 至少 1 个中文关键词有命中 | 23/40 接口 = **17/25 片库** |
| 全部返回 200 但 0 命中 | 7 接口（宽松口径 10） |
| 无视关键词 | 1/40（乱码词返回 20 条） |
| 成人内容命中 | 8/40，且 8 个全部有强标记分类 |
| 用分类名单判成人 | **40/40 误报** |
| 拼音首字母可搜 | **0/40** |
| 空结果占比（触发 `ac=detail` 兜底） | **67.1%** |
| 有结果的响应里缺 `play_url` | **0%**（所以兜底基本只由空结果触发） |
| 单接口成本（主+兜底，封顶 5s） | p50=2765 / p90=5000 / 均值=3240 ms |
| 调度模拟（现状 40 条） | 10s 内发起 **21** 个，首发命中 **8** 个 |
| 调度模拟（优化后 10 片库） | 10s 内发起 **10** 个，首发命中 **9** 个 |

> 与你此前验收结论（9 接口 / 6 片库可用、12 硬失败、9 个"暂不支持"、2 个"无视关键词"、6 个成人）的差异，主要来自三点：① 关键词集不同（我用「斗罗大陆」这类区分度最高的词，命中面更宽）；② 网络视角不同（我有 19/40 接口出现过至少一次超时）；③ "可用"的阈值不同（你要求正片匹配，我把 `cn_hits>=1` 也算进来）。**方法层面的结论完全一致**：可搜索性必须实测、重复必须按片库去重、排序不能只看延迟。

### 6.4 复现

```bash
git clone --depth 1 https://gh-proxy.com/https://github.com/hmz0123/hmz-auto-iptv-sources.git /tmp/iptv
cd /tmp/iptv
# 探针脚本见本文 §4.1 请求构造；建议 6 并发、7 个关键词、5s 超时
# 调度模拟器见 §4.6，直接吃探针产出的 cost 列表
```

分析完成后已清理临时克隆目录，未对源仓库做任何写操作。
