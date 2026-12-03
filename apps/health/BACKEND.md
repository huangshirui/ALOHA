# ALOHA Health · LifeSpace 对接（实施中）

## 目前边界

- `apps/health/src/worker.ts` 是**同源可信 BFF**。LifeSpace 是业务事实及授权权威；Health Worker 另外管理 ALOHA 专属的展示偏好。
- 浏览器只请求 `/health/api/v1/...`；请求必须携带 Cloudflare Access 原始断言，BFF 用服务端 `lsa_*` 与 LifeSpace Identity 交换当前用户的限权短期 token；再由 Core 对每个 Space/Model 操作进行现时授权。
- `GET /health/api/v1/spaces` 返回当前用户已有授权的 Space 清单。它**不能自动判断哪个是 Personal Space**：LifeSpace 已移除 Space.kind。Space 首次选择须由用户明确确认，不允许从名称/排序猜测；健康主体 Person 不提供切换入口，而是由 BFF 使用 Core 当前用户 Principal 与当前 Space 成员关系里的 personId 确定。
- `GET /health/api/v1/spaces/:spaceId/models/:modelKey/records` 与同一路径的 `POST`、子路径的 `GET/PATCH/DELETE`，暂只允许 Health 第一批七个模型。BFF 不接受用户自填的 Principal/User token。
- `HealthObservation` 写入要按实际的 Metric 类型校验唯一值，且查询 Metric 和写入受同一次当前用户授权约束。模型字段语义仍以 LifeSpace 已发布 Registry 版本为权威。
- Vue 已提供显式的 Live 模式（编译变量 `VITE_HEALTH_DATA_MODE=live`）：由用户明确选择 Space、再由受信 BFF 解析本人 Person 后读取七个已发布模型的记录，并将普通记录的创建、修改、删除写回 Core。没有完成 Staging 模型发布与应用授权前，Live 模式会显示明确的错误或空状态，绝不自动回退到虚构演示记录。默认未配置该变量时仍为原型 Demo 模式；两种模式不能混用。

## 部署配置（不提交真实值）

在**同一个 Health Worker 项目**的 Production 与命名 `staging` Preview 中分别设置；Preview 与 Production 不共享运行时 Secrets 或 DO 数据：

- `LIFESPACE_IDENTITY_BASE_URL` — 对应环境 HTTPS Identity origin
- `LIFESPACE_CORE_BASE_URL` — 对应环境 HTTPS Core origin
- `LIFESPACE_APPLICATION_CREDENTIAL` — 对应 LifeSpace 环境中 ALOHA Application 颁发的 Health BFF 专用 `lsa_*` Secret。Staging 与 Production 的 Application 和 Credential 不同；同环境内多个 PWA 可共用 Application，但应各自使用可撤销的 Credential。
- Staging 使用 Cloudflare 提供的命名 Worker Preview URL，并通过 Worker 级 Cloudflare Access 保护。Health Preview 的 Access Audience 必须注册到 LifeSpace Staging 中共享的 ALOHA Application；BFF 只读取并交给 LifeSpace Identity 验证 `Cf-Access-Jwt-Assertion`。Production 以后仍以统一产品域名、独立 Path 路由各 PWA。

LifeSpace Console 分别在对应环境的 ALOHA Application 配置七模型 read/write Access；用户须具备 Space Membership/Grant 和 `profile:read/spaces:read/resources:read/resources:write` Scope。应用侧仅声明这批预期 Scope，不会越过 Identity/ Core 当前授权。

## Cloudflare Worker-to-Worker Staging 网络路由

当 Health Native Preview 的 BFF 通过 HTTPS 调用 LifeSpace Staging Identity/Core 的 Worker Custom Domain 时，使用 Cloudflare 官方 `global_fetch_strictly_public` compatibility flag 让 `fetch()` 经过公网入口路由，而不是同 Zone 内部 Origin 路由。Flag 位于 Health Worker Wrangler 配置顶层（Cloudflare Preview 与 Production 共享代码兼容设置）；不能因此改为生产 Identity/Core，两个 Staging HTTPS Origin 仍由 Cloudflare Preview Secret 独立提供。BFF 固定拼装 API 路由、拒绝重定向，不接受浏览器控制任意上游 URL。

此前 Staging 真实浏览器只读 Spaces API 返回 `identity_transport_unavailable`，表明调用 Identity 的子请求抛出网络异常、没有得到有效上游 HTTP 响应。该 Flag 是当前首选的最小路由修复；实际能否恢复通信必须在重新部署命名 Staging Preview 后通过登录态下的 Spaces GET 验证，不能仅凭 CI 或配置声明视为已修复。不得在排查时输出 Access JWT、`lsa_*` 或用户数据。

## Identity 交换失败的安全诊断

Health BFF 遇到来自 Identity 的未知 5xx、边缘错误或网络异常时，只返回固定错误代号，不在浏览器、CI 或公开日志中传递 LifeSpace 原始响应体、访问断言、`lsa_*` 或用户数据。

- `identity_transport_unavailable`：BFF 发起 HTTPS 子请求失败，需检查跨 Worker 连接/域名路由。
- `identity_upstream_http_<status>`：Identity/Cloudflare 入口返回非预期 HTTP 状态，需进一步核对公开端点与 Worker 运行状态。
- `identity_access_verifier_unavailable`：Identity 无法获取 Cloudflare Access 验签密钥。
- `identity_access_not_configured` / `identity_not_configured` / `identity_internal_error`：上游身份服务配置或运行时异常。
- `identity_route_not_found`：Identity 目标 endpoint 不存在。
- `not_authenticated`、`access_not_linked_or_forbidden`：继续保留现有 401/403 授权语义。

配置正确并不自动意味着连接成功；只有用户通过 Access 登录后成功读取只读 Spaces API，才能宣称首个在线端到端验收通过。

## 验收

1. 缺少任一服务端配置或 Access Assertion → 503/401，且不发 Core 请求。
2. Cross-origin 写入、白名单外模型、缺失 version → 403/404/400。
3. Staging 用户调用 `/health/api/v1/spaces`，仅显示自己有权访问的 Space；不得猜选家庭 Space 为个人空间。
4. 依赖模型发布后，合成 Metric/Observation 测量 CRUD，更新版本冲突 409、跨用户/跨 Space 禁止 403，观测类型不符 422。
5. 第一批资料上传/复杂语义关联/Task 完成需进一步接 LifeSpace 专用 API，不允许把虚构文件名作为稳定 `fil_*` 写入。

当前实现状态：仅在独立 ALOHA 功能分支，未部署或通过在线端到端验收。真实文件上传/File 引用的创建、Semantic Relation 关系维护、Task 完成尚未接入；人体位置及关注度已在 DO 代码中实现，但尚未完成 Staging 在线验收；Live 模式不能把这些演示操作当作真实数据写入。HealthEvent 有时刻记录使用浏览器当前时区将本地时间转换为绝对 Instant，读取时反向转为当前浏览器本地时间，不再直接截取 UTC 时分。需在 Staging 验证 Space 时区、跨日事件和夏令时歧义；本轮暂不宣称具备独立事件时区输入。

## 开启 Staging Live 模式

1. 在 LifeSpace **Staging** 确认七个普通模型已发布，为该环境统一的 ALOHA Preview Application 单独授权 read/write，不修改 LifeSpace 仓库。
2. Staging Health Worker 配置 Identity/Core HTTPS Origin、专用 `LIFESPACE_APPLICATION_CREDENTIAL` Secret；确认受 Cloudflare Access 保护且 audience 归属同一个 ALOHA Application。
3. 构建 Health 前端时设置 `VITE_HEALTH_DATA_MODE=live`；这个变量是公开的功能开关，不是权限或安全边界。
4. 登录后明确选择个人 Space；本人 Person 由 BFF 从已认证 user 及该 Space 成员关系解析，不允许切换他人。空间选择只影响 UI 请求范围，权限仍由 Identity/Core 每次判定。
5. 用虚构合成记录验证七模型列表、普通 CRUD、版本冲突和拒绝路径；文件、关系和任务不通过前不宣布完整 Health 业务验收。

## ALOHA-owned Health 展示偏好：SQLite-backed Durable Object（本分支）

人体图定位属于 ALOHA 的 Presentation Projection，不是 LifeSpace 的第八个健康模型，也不写入 `health_concern`。一条记录包括正/背面、人体素材 `assetId`、归一化坐标 `x/y ∈ [0,1]`，以及四档主观关注度（**不是**医学严重程度）。清除点位不删除 HealthConcern，也不清除关注度。

- `apps/health/src/health-presentation-do.ts` 导出 `HealthPresentationState` Durable Object 类；`apps/health/wrangler.jsonc` 包含 `HEALTH_PRESENTATION` Binding 和 `health-presentation-v1` 的 `new_sqlite_classes` Migration。首次部署时 Cloudflare 为该 Worker 自动创建 SQLite-backed DO Namespace，**无需新建 D1，也无需 D1 数据库 ID Secret**。
- Health BFF 以 LifeSpace Identity/Core 验证的 `usr_*` 计算 `idFromName('user:'+userId)`，每个用户是独立 DO 实例。DO 内 SQLite 表主键 `(space_id, person_id, concern_id)`；不能从浏览器自报的 User ID 派发对象。DO 不拥有公开的独立 HTTP 路由。
- 浏览器 API 保持：`GET /health/api/v1/spaces/:spaceId/presentation/concerns`、`PATCH /health/api/v1/spaces/:spaceId/presentation/concerns/:concernId` 和相同详情地址的 `DELETE`。BFF 先校验 Core `health_concern` 读取权限；修改时再校验目标 Concern 的 `subjectPersonId` 为当前 Space 用户的 Person。
- DO 使用单条 SQLite `ON CONFLICT ... DO UPDATE` 实现部分字段原子更新。`placement:null` 只删除点位，不清除关注度；成功删除 Concern 后 UI 通过 `DELETE` 清理展示数据。
- 读取七个 Health 模型时并行读取 DO，按当前实际 Concern ID 交集显示；切换 Space 清除旧坐标；存储失败就报错，不回退 Demo 假数据。
- 与 Assistant 的 Conversation/Run DO 互不依赖。Finance/Things 出现真实共享需求之前，不提前建立统一 ALOHA State Worker。

### Production / named staging Preview：同一个 Worker 项目

Health 使用一个 Cloudflare Worker 项目 `aloha-app-health`：Production 接 LifeSpace Production / 正式 ALOHA Application；命名 `staging` 的真正 **Worker Preview** 接 LifeSpace Staging / ALOHA Preview Application。两者不是两个 Worker 项目，也不是根据请求 URL/查询参数动态切换后端。

- Staging **只通过** `wrangler preview --name staging` 更新命名 Preview，生产版本只能通过单独审批后的 `wrangler deploy` 更新。现有 GitHub 手工 Workflow 强制构建 `VITE_HEALTH_DATA_MODE=live`；它是公开的 UI 功能模式，不承担环境边界。
- `wrangler.jsonc` 的顶层 Durable Object Class / SQLite Migration 保持不变；`previews.durable_objects.bindings` 声明 Preview 的 `HEALTH_PRESENTATION`。Cloudflare 每个 Preview 自动获得**独立的 SQLite-backed Durable Object Namespace**。不能把 Preview DO 重新绑定到生产 DO。
- Preview Worker Secrets **不继承** Production。使用 Cloudflare Preview 的独立 Secret 配置：`LIFESPACE_APPLICATION_CREDENTIAL`、`LIFESPACE_IDENTITY_BASE_URL`、`LIFESPACE_CORE_BASE_URL`。这两个 URL 虽不是机密，也可作为 Secret 由 Cloudflare Web 配置：Secret 在后续 Preview 部署时会保留，而未写入 Wrangler Preview 配置的 Dashboard Text Variable 可能被下次部署覆盖。源代码不提交实际环境地址或私有配置。部署工作流会核对必需 Binding 名称（不读取其值）；缺少配置时不应进行在线联调。
- **认证入口与路由**：Staging 直接使用当前 Worker 的命名 Preview URL (`staging-<worker>.<account>.workers.dev/health/`)，不设置额外共享 Staging 入口；仅在需要真实跨 Preview 读取 Settings 时使用独立的 Access Service Token。必须验证 Preview 直连地址的 Cloudflare Access 拦截未授权用户，并确认当前 Audience 已注册至 LifeSpace Staging。
- 首次 Preview 上传后用安全终端或 Cloudflare Preview 设置页面添加独立 Preview Secrets。示例命令（仅传名称，实际值应在安全终端交互输入，不进入 GitHub 日志）：`npx wrangler@4.135.0 preview secret put LIFESPACE_APPLICATION_CREDENTIAL --name staging`。其它敏感配置同理。
- Staging Model Registry 七模型的存在不等于 Application Model Access 已授予；需单独配置 read/write，并核对用户的 Space/Data Grant。DO、BFF、Access 均完成后用**完全合成记录**验证刷新/跨设备恢复、User/Space/Person 隔离、非法坐标 422、权限拒绝、清除点位、删除后无孤点、后端失效明确报错，不修改 Production。
- Production 按生产优先迭代规则发布：自动化检查通过、显式批准并配置自己的 Access Audience、`lsa_*`、DO 和发布路由后，可直接发布，真实使用中验收；不要求先通过 Staging 验收。高风险授权或数据变更保留专项验证和恢复方案。不要把已有 Worker 的 Production 版本或 Workers.dev 端点当作 Staging Preview。

**当前状态**：Health BFF 已部署至命名 `staging` Preview，LifeSpace Staging 七个 Health 模型和 Application Model Access 已配置；Cloudflare Access、Identity/Core URL 及独立 Application Credential 已配置，在线用户登录与数据 E2E 验收仍待完成。功能代码仍在 Draft PR，未开放正式产品路由。真实文件上传、Semantic Relations 与 Task 完成尚未接入。

## Workers Runtime 本地集成测试（PR #37）

`npm run test -w @aloha/health` 依次运行纯 Vitest 单元测试及 `@cloudflare/vitest-plugin` 的 workerd SQLite DO 测试。后者通过 `apps/health/wrangler.test.jsonc` 装载与正式 Worker 相同的 DO 类，验证建表、写入、实例隔离和驱逐后重启读取；全部使用合成值，不调用 Staging。该通过不等于 Staging 已经配置 Access、发布模型或真实 CRUD。涉及模型发布或授权的变更仍须走对应环境的 LifeSpace Console 流程；常规 ALOHA 功能无需先部署 Preview。

## Workspace onboarding correction (candidate)

This candidate supersedes earlier browser-local Space-selection instructions above. Health startup reads `GET /health/api/v1/workspace` through its authenticated BFF, validates the per-user cloud pointer against current Core memberships, and redirects to shared Settings only for unbound/reselect/uncertain state. Explicit create/bind lives in Settings; transient backend failures do not trigger selection or creation. Existing health record authorization and Person resolution remain Core-owned. No browser-local Space preference is used or migrated. Deploy Settings first in the corresponding environment. Production Health uses its read-only named Service Binding; the existing named Health Preview uses authenticated HTTPS to the existing Settings Preview, with the original user assertion reverified and the returned user matched. No standalone Workspace or staging Worker.


## 附件直接预览 / Attachment preview

Health 文件详情使用现有同源授权 download 路径读取临时 Blob；不新增平台接口、存储、公开链接或权限。图片本地缩放，PDF 使用按需加载的本地 PDF.js Worker 渲染单页，支持翻页与缩放；独立下载按钮复用本次读取的文件。限制 15 MB 与四种 MIME，关闭时取消请求、撤销对象 URL、销毁 PDF Worker；不将文件写入 PWA 缓存。当前候选需要 CI、手机及桌面验证，特别是中文字体与扫描件。

- 中文 CMap、标准字体、WASM 解码器和 ICC 资源随构建从固定版本依赖复制到本地静态目录，使用兼容性更好的 legacy Worker；不依赖 CDN。PWA 不预缓存该静态资源目录；用户文件仍仅临时保留。


## Bounded Health view queries / 有界页面查询（候选，待真实环境核验）

- `GET /health/api/v1/spaces/:spaceId/models/:modelKey/page` returns exactly one authorized Core Canonical Query page. Allowlisted metric/document/regimen/event/assessment/observation models, limit 1–50, opaque cursor, fixed supported search/sort. Observation requires either metricId with an optional inclusive date range, or explicit timeline/picker view; event uses an explicit valid viewing timezone for TemporalRange sorting. BFF derives the own-Person predicate; no browser Person or arbitrary filter. Response `{data:{personId,items,nextCursor}}`, private/no-store. Projection mismatch fails closed.
- `GET .../models/:modelKey/selected-records?ids=...` hydrates at most 12 known IDs in groups of four Core GETs. Current Core authorization and own-Person boundary apply to each target; missing/denied rows are errors. No whole-model read or claim that the client is authorized based on a relationship.
- Default metric list: 20 records per page; `GET .../metric-summaries?metricIds=...` uses at most 20 metric relation predicates plus verified Person within the current binding budget. Each Core query returns up to 50 rows ordered observedDate/updatedAt descending, first row per metric. Exclude resolved metrics in the next query instead of traversing their older history. Each nonterminal round resolves at least one metric, maximum 20 rounds. This is scoped query composition, not an indexed groupwise-latest primitive; measure actual rows read. Reference filters use paged metric catalog and these latest summaries, no global observation snapshot; counts are hidden until the whole matching catalog completes. A bounded 2,000-metric statistical safety limit returns explicit error if exceeded. No partial totals.
- Metric detail: selected metric GET, independent history pages of 30, and complete trend interval (default three years ending on the latest observation date; one/five/all optional). Trend uses date-filtered cursor pages, at most 2,000 observations per interval; if over budget, ask to narrow range instead of computing an incomplete mean. History can continue independently. Mutation validation checks names by server query and the existence of any observations before a type change or metric delete.
- Concern: query own concern/relations first, then independently hydrate five groups of linked targets; resolve referenced metric names and linked metric latest dates. Each group has loading/error/ready and retry. The existing three-row card pager is a presentation pager over the current linked group, not a server page ordered by target business date. Opening the association picker triggers a 30-row cursor query; observation picker uses date order, other searchable models support server search. Form metric/document/event selectors similarly load 30 options on opening, with search, and hydrate only already-selected references initially.
- Timeline: independent 30-row date-descending streams of observation/event/assessment, merged by viewer-local date without losing unconsumed cursor-buffer rows. Display 30 matches per action; search scans up to 120 chronological candidates per action (also bounds upstream fetch rounds), offers continuation until exhaustion; no whole-history total or premature empty message. Current Core cursor semantics do not guarantee a snapshot under concurrent writes.
- Documents/regimens lists use 40-row cursor pages. Individual event/document/observation/regimen/assessment details read selected records and known references rather than entire collections. Document inverse observations are loaded only by explicit action, with the existing bounded observation snapshot: candidate model definition does not declare sourceDocumentId filterable. Deletion preflights for document/event still use complete relevant snapshots and fail on incomplete reads. These compatibility reads retain the 2,000-record ceiling; do not bypass it, silently truncate or claim all inverse queries are paginated.
- Browser query/view state follows [LOADING.md](LOADING.md): session-memory only, scoped by verified Space/Person and query inputs; 120s freshness, 15min inactive query retention, bounded query entries/weights, shared request cancellation/deduplication and dependency invalidation. Navigation restores cached cursor chains, filters and position; stale views preserve successful results during background revalidation. Refresh rebuilds up to six previously loaded pages; larger windows require explicit first-page rebuild. Scope/authorization failure clears private state. No persistent health/API cache. File preview behavior unchanged. The underlying session entity pool is distinct from the bounded query cache.
- Remaining limitations / 验收：verify the actual published field query capabilities and TemporalRange semantics in target environment; sourceDocumentId inverse query needs a filterable model field or existing platform generic capability, not Health-specific Core logic. Large linked groups still hydrate all linked targets to preserve date ordering and counts; real browser responsive journeys, synthetic high-volume measurement, exact-candidate Health production build/dry-run and authorized smoke tests remain release gates. No Core/Identity/schema/configuration changes, no actual health data in fixtures, no claims of measured production speedup.

- HealthRegimen v2 consumer contract (#70): encode only fields common to v1/v2; do not send recurrence or firstDueDate, even as null. Decode legacy recurrence presence only to warn and block legacy record editing during transition. Do not imply TaskPlan execution is connected until the trusted scoped integration and platform migration have been verified. No schedule is silently cleared or recreated by this client change.

### Health Content (#70)

- Allowlisted parent models: health_event, health_regimen, health_assessment. Every child request resolves current Person and checks parent ownership before Core calls; Core remains authority for capability/access/policy/version/file references. List discovers the published Content binding on activation; disabled is explicitly distinguished from empty and denied. Fixed JSON mutation routes and bounded 15 MB same-origin file transfer use Core parent-bound upload/complete and download routes, never client-supplied URLs. Files are downloaded as attachments; no active HTML rendering. No persistent browser health data or logging of signed URLs. Unreferenced files after an ambiguous create must follow platform retention, not unsafe automatic deletion.

- Regimen related-document reads use a complete source endpoint pair and `relates_to` with target hydration. Core rejects incomplete endpoint pairs, so never send a target model key without a target record ID. The BFF validates the returned source, projects only HealthDocument targets owned by the current Person, and preserves the upstream cursor even when a page has no matching documents. No empty state before the cursor is exhausted.
