# 更新日志

本项目遵循[语义化版本](https://semver.org/lang/zh-CN/)：`主版本.次版本.修订号`。
- 主版本：不兼容的 API 变更
- 次版本：向后兼容的功能新增
- 修订号：向后兼容的问题修复

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)。

## [4.6.0] - 2026-12-22

> 次版本升级（`4.5.0` → `4.6.0`），向后兼容：新增 data/crud、cache/tools、messaging/gateway
> 与 web/core 的增强能力，并修复 #263 的常量时间比较、AI 属性绑定与 XXL-JOB 测试边界。

### 修复

- `FeignHeaderInterceptor` / `AiVectorStoreAutoConfiguration` / XXL-JOB 测试（#263，P2 安全/装配）：
  网关可信来源标记改为 `MessageDigest.isEqual` 常量时间比较；`AiVectorStoreAutoConfiguration` 补绑
  `AiProperties`（单独引入时伞开关属性可用）；补 `AiToolAutoConfiguration` 伞开关与
  `XxlJobAutoConfiguration` 显式 `glue-enabled=true` 正向绑定用例。

### 新增

**数据访问与 CRUD（#255）**

- `ypbin-starter-data`：`BlockAttackInnerInterceptor`（防全表更新/删除，默认开启）、
  `OptimisticLockerInnerInterceptor`（`@Version` 乐观锁，默认开启）、慢 SQL 审计（阈值
  `ypbin.data.slow-sql.threshold-ms`，可选上报 `ypbin.data.sql.slow` 指标）与 `TransactionAfterCommit`
  （事务提交后执行，无事务立即执行）。
- `ypbin-starter-extension-crud`：`BaseService#checkUnique(...)` 判重模板；`CrudController` 新增
  `DELETE /batch`（单批最多 200）与 `PATCH /{id}/status`（仅更新 status，复用 `delete`/`edit`
  权限与归属校验）。

**缓存与工具（#257）**

- `CacheService` / `RedisCacheService`：新增基于 `SCAN` 游标的 `deleteByPrefix`（不阻塞 Redis）、
  `batchGet` / `batchSet` pipeline 批量契约（`ypbin.cache.batch-delete.scan-count` 默认 200）。
- `ypbin-starter-tools`：新增轻量 `StateMachine<S,E>` 建造者原语（转换/守卫/动作，非法转换显式抛错）。

**消息与网关（#258）**

- `ypbin-starter-messaging`：`MessageTemplateRenderer`（`{key}` 占位符 + HTML 转义，未命中保留原样）；
  SSE `Last-Event-ID` 断线补推与内存循环缓冲 `SseEventStore`（`ypbin.sse.event-store.*`）。
- `ypbin-starter-cloud-gateway`：`AccessLogGlobalFilter` 记录 method/path/status/耗时/请求 ID
  （`ypbin.gateway.access-log.*`，正常 INFO、4xx WARN、5xx ERROR）。

**Web 层（#256）**

- **请求链路 ID 与 MDC 关联**（web）：新增 `RequestIdMdcFilter`，默认开启（`ypbin.web.request-id.enabled`）。
  从 `X-Request-Id`（可配 `header-name`）读取链路 ID，经 `RequestIdUtils` 校验长度与字符集后写入
  `MDC`（可配 `mdc-key`，默认 `requestId`）并回写响应头；请求结束在 `finally` 中清理（进入前已有同键值则恢复原值），
  避免线程池复用串号。与 `cloud-observability` 的同名能力按 Bean 名互斥（`@ConditionalOnMissingBean`），
  两者同时在场时由 L3 模块接管，不重复注册。
- **HTTP 安全响应头**（web）：新增 `SecurityHeadersFilter`，默认开启（`ypbin.web.security-headers.enabled`），
  默认注入 `X-Content-Type-Options: nosniff`、`X-Frame-Options: SAMEORIGIN`、
  `Referrer-Policy: strict-origin-when-cross-origin`；各头值经 `headers` 映射覆盖，**空字符串表示不注入该头**。
  顺序低于安全过滤器与 XSS 清洗，仍早于 MVC，错误响应同样带安全头。

**核心（#256）**

- **`BeanDiffUtils`**（core，`cn.ypbin.starter.core.util`）：`diff(old, new)` / `diff(old, new, ignoreFields)`
  返回变化的顶层字段清单（`FieldDiff` record：`fieldName`/`oldValue`/`newValue`），只比顶层字段不递归、
  含父类字段、数组按内容比较、结果不可变。字段标注 `@Sensitive`（json）或字段名命中
  `SensitiveFieldNames`（log）时值替换为 `***`；两个判据均按可选依赖处理，模块缺席时不参与判定。

## [4.5.0] - 2026-12-22

> 次版本升级（`4.4.0` → `4.5.0`），向后兼容：收口 #181–#251 的审查修复与安全加固，
> 补齐缓存/定时任务/存储/消息/网关/加解密等边界防护、架构门禁与 AI 流式资源生命周期，
> 并同步一批 dependabot 依赖升级。

### 修复

**数据层**

- `StrictTenantLineInnerInterceptor`（#181，P0）：`TenantLineInnerInterceptor#beforePrepare` 以
  `parserMulti(sql, null)` 改写，`processInsert` 的 `obj` 形参运行时恒为 `null`，导致「实体显式
  `tenant_id` 与上下文一致」的合法写入被 fail-closed 误杀（核心写入路径崩溃）。改为在 `beforePrepare`
  捕获 `BoundSql#getParameterObject` 到线程作用域（`finally` 清理），`processInsert` 优先用形参、
  回退作用域值；`mybatis-plus` 3.5.19 上游已补齐 WHERE 子查询过滤，删除本类重复补丁。
- `StrictDataPermissionInterceptor`（#182，P0）：上游只对 UPDATE/DELETE 调 `parserMulti`，
  `INSERT ... SELECT` 的读取来源完全绕过数据权限。新增补全拦截器：`INSERT ... SELECT` 与
  `VALUES((SELECT ...))` 交给父类追加数据范围；`UPDATE` 带 `getStartJoins()/getJoins()`、`DELETE`
  带 JOIN / USING / 多目标删除时 fail-closed 拒绝（JOIN 的 ON 可关联无权表）。
- `RefTextResolver`（#183，P1）：泛型响应体 `R<T>` 的 `@RefText` 永不预加载——`genericContainsRefText`
  未处理 `TypeVariable`，`collect` 按字段声明类型（擦除为 `Object`）判叶子。改为取类型变量上界并对
  无上界情形回退「可能含」，叶子判定改用运行时类型。
- `StrictTenantLineInnerInterceptor`（P1 安全）：租户列可经 `INSERT ... ON DUPLICATE KEY UPDATE` 改写。
  「禁止通过 UPDATE 修改租户列」只在 `processUpdate` 校验，而 upsert 与 `INSERT ... SET` 语法上属于 INSERT、
  走的是 `processInsert`——`VALUES` 里的租户值等于上下文可通过校验，冲突时
  `ON DUPLICATE KEY UPDATE tenant_id = ?` 却把已有行整体迁到另一租户（实测：租户 1 的行执行后
  `tenant_id` 变为 2）。两条赋值子句现与 UPDATE 同口径 fail-closed；`ignoreTable`（`@TenantIgnore` /
  `TenantContext.executeIgnore`）仍放行。

**网关与负载均衡**

- `GatewayAuthGlobalFilter`（#187，P1 安全）：白名单用未规范化路径匹配，`/api/%2E%2E/admin/secret`、
  `..%2F`、`//`、`;x=1` 均可绕过前缀判定。改为逐段解码 + 折叠点段 + 丢弃矩阵参数；解码后出现段边界的
  路径判为不可信（fail-closed）；认证器返回空 Mono 时按未认证拒绝而不是悬挂。
- `NacosRouteInitializer`（#186，P1）：删除「非本存储管理」的路由时收到 `NotFoundException`，中止整条
  Flux 链（剩余 id 与刷新事件一起丢失）。改为按「目标状态已达成」处理。
- `RFeignFallbackFactory`（P1）：降级只识别 `FeignFallbackException`，而默认解码器
  `RResponseErrorDecoder` 抛的是 `FeignRemoteException`——两个类不同，分支永不命中。结果是下游的
  「库存不足」「无权限」等业务提示到调用方全部变成 `code=500` +「远程服务暂不可用」，且每个业务拒绝
  都打一条 WARN 完整堆栈，把真实故障淹没。改为识别 `FeignRemoteException` 并透传其业务码与文案
  （只记 debug）；「调用失败」路径保持原样。
- `LoadBalancerAutoConfiguration`（#184，P1）：根 context 也注册 `reactorServiceInstanceLoadBalancer`，
  `PROPERTY_NAME` 取到 `null` ⇒ 所有经负载均衡的调用在取实例时崩溃。抽出
  `LoadBalancerClientScopedConfiguration`（只由 `LoadBalancerClientSpecification` 引用，在客户端子
  context 生效）；原公开方法保留签名但不再是 `@Bean`。

**存储与导出**

- `LocalStorageStrategy`（#190，P1 安全）：无扩展名白名单、`objectKey` 未校验真实子路径、`Files.move`
  跨卷退化为 copy+delete。新增 `FileExtensionPolicy`（默认拒绝可执行/脚本后缀，`allowed-extensions`
  非空时切白名单模式）、真实路径前缀校验、`ATOMIC_MOVE` 失败回退「写临时文件 + 落盘校验后替换」。
- `ExcelUtils`（#191，P1）：sheetName 超 31 字符或含非法字符时 POI 抛 `IllegalArgumentException`
  （对外 500）；`= + - @` 开头的文本单元格存在公式注入。新增 `SheetNameAllocator` 与
  `FormulaInjectionCellWriteHandler`（只转义文本类型，数值/日期/公式不误伤）。
- `DefaultAiChatService` / `LazySimpleVectorStore` / `PersistCoordinator`（#248，P1）：流式接口在
  返回 `Flux` 前就构建 `DynamicChatClient`，未订阅时泄漏 OkHttp 客户端、重复订阅会在首次终止后被关闭；
  改为 `Flux.using` 把客户端生命周期绑定到订阅。向量库 `delete` 未触发落盘（重启后文档复活）、
  `destroy()` 未关闭内部 embedding HTTP 客户端；落盘协调器 `flush()` 不等待进行中的写盘、`close()` 用
  `shutdownNow()` 中断写盘导致停机丢数据。补齐落盘与优雅关停（`shutdown` + `awaitTermination` 兜底）。
- 资源与边界防御（#250，P2）：`StorageRouter` 实现 `DisposableBean` 关闭全部策略连接池，`FileSizeValidator`
  对声明大小已知的流也包 `BoundedInputStream`（防伪造 Content-Length 绕过）；MQTT 延迟到回调挂好后连接、
  设置 `timeToWait`（新增 `ypbin.mqtt.time-to-wait`，默认 30s）并在连接失败时关闭客户端释放 `.lck`；
  `SseEmitterManager.connectAll` 初始帧失败时取消心跳；`NacosRouteInitializer` 保存监听器并在销毁时移除、
  `applyRoutes` 失败不覆写 `lastValidConfig`；限流 QPS 超限时不再递增日配额；`ApiDecryptRequestAdvice`
  空白体返回新空流，`AesApiCryptoProvider` 校验最短密文长度并将非法请求密文转为 400 业务异常；
  `TrackFlusher.writeRemaining` 先清除停机中断标志再刷盘。

**安全与登录**

- `SocialStateStore` / `SocialService`（#193，P1 安全）：OAuth state 未与发起平台绑定，为 GitHub 签发的
  state 可在 GitLab 回调重放。新增 `save(source, state)` / `consume(source, state)` 默认重载，键编码为
  `<平台标识长度>:<归一化平台>:<state>`（单射，不依赖 state 字符集）；裸原语保留并加警告。
- 四个切面（#198，P2）：`DistributedLockAspect` / `RateLimitAspect` / `IdempotentAspect` /
  `TenantIgnoreAspect` 使用 AspectJ 注解表达式，注解挂在接口方法/接口类上且调用方持 JDK 代理时
  **完全不织入**（锁/限流/幂等/租户忽略静默失效）。改为 `StaticMethodMatcherPointcut` +
  `MethodInterceptor` + `DefaultPointcutAdvisor`，保留原公开方法签名。
- `IdentityAutoConfiguration`（#188，P1）：缺 `ContextPropagator<LoginUser>`，`@Async` / 线程池 /
  虚拟线程拿不到当前用户。新增 `IdentityContext#snapshot/restore` 与 `IdentityContextPropagator`
  （快照 record 区分「未登录」与「未抓取」）。
- `DistributedLockAspect`（#199，P2）：`ttl <= 0` 时锁「获取即过期」，此前只在 `autoRenew` 分支校验。
  改为抢锁前统一 fail-fast。
- `AccessLogAspect`（#201，P2 安全）：Map/POJO 参数原样进日志、`X-Gateway-Signed` 内部令牌被完整记录。
  改为按键名递归脱敏（脱敏失败则丢弃该段参数而非输出原文），`mask-headers` 默认清单追加
  `x-gateway-signed`。
- `SaTokenExceptionHandler`（P1 安全）：`SaTokenException` / `NotSafeException` 两个兜底分支把
  `e.getMessage()` 原样写日志，而 Sa-Token 会在消息里拼接请求 token（如「Token-Session 获取失败，
  token 无效: <token>」）——任何走到这些分支的请求都会把令牌留在日志里。改为只记异常类型，
  与同文件已脱敏的 `NotLoginException` 分支同口径。
- `DataPermissionAspect` / `LicenseCheckAspect` / `PlatformAccessAspect`（#246，P1 安全）：
  三处 `resolveAnnotation` 遍历接口时先查接口类级注解、再查接口方法级注解，接口类上的默认配置会
  遮蔽接口方法的覆盖（如 `@DataPermission(ignore = true)`、`@LicenseCheck(module/online)`）。
  改为两轮遍历：先查完所有接口方法，再查接口类。`DataPermissionAspect` 与 `LicenseCheckAspect`
  在切点命中却解析不到注解时由静默放行改为 fail-closed（分别抛 `BusinessException(FORBIDDEN)`
  与 `LicenseException(LICENSE_MISSING)`）；`@DataPermission(ignore = true)` 执行期间暂停外层
  数据权限上下文并在退出后恢复，嵌套忽略不再失效。
- 路径归一化（#247，P1 安全）：新增 `PathNormalizer` 统一解码、剥离矩阵参数、反斜杠折叠与点段消解；
  `ManagementEndpointGuard` 用严格归一化判定管理端点（`/%61ctuator/env`、`/actuator;x=1/heapdump` 不再绕过），
  `SignInterceptor` 的 GLOBAL `skip-path` 与 `XssFilter` 的排除规则同样基于归一化路径匹配，不可信路径
  （编码分隔符/非法百分号编码）按 fail-closed 不命中白名单/排除规则；`BlocklistMatcher` 复用同一实现并
  补上矩阵参数剥离。网关入口清洗默认追加 `X-Gateway-Signed` / `X-Internal-Token`，并包含自定义
  `trustedSourceHeader`（认证后由网关重写，客户端伪造头不再透传）。
- `DefaultLoginClientService` / `IdentityHeaderFilter`（P2 安全）：客户端密钥与网关来源标记比较改用
  `MessageDigest#isEqual` 常量时间比较（与 `InternalTokenVerifier` 同口径），消除基于 `String#equals`
  首字节早退的计时探测面。

**Web 与国际化**

- `RepeatableReadRequestWrapper`（P1）：开启 `ypbin.web.repeatable-read.enabled=true` 后，
  `application/x-www-form-urlencoded` 请求的 `getParameter*` 全部读不到值（表单参数与同一请求的
  query string 参数一起丢失），且无任何报错。成因是 Servlet 允许容器在 `getInputStream()` 被读过后
  放弃解析参数（Tomcat 检测到 `usingInputStream` 直接返回），而本包装器构造期必须读完 body。现由包装器
  从已缓存 body 与 `getQueryString()` 自行解析并以内存视图接管 `getParameter/getParameterValues/
  getParameterMap/getParameterNames`：表单请求一律取「query + body」自解析结果（同名参数 query 在前、
  body 在后），非表单请求沿用容器解析出的 query；仅当表单请求读到空 body 而容器已有参数（上游在包装前
  就解析过、body 已被消费）时退回容器结果。**不使用「容器参数表是否为空/是否等于 query」这类启发式**：
  Tomcat 会先解析 query、再因已读流跳过 body，只要两边解码有细微差异，启发式就会误判成「容器已解析」
  而把 body 整批丢掉。非法转义保留原文并 WARN。
- `I18nAutoConfiguration`（P1）：`?lang=` 参数在标准 Spring Boot 应用里完全失效——starter 的
  `localeResolver` 按**类型**让位，Boot 自带的同名（`localeResolver`）`AcceptHeaderLocaleResolver`
  按**名字**让位，两边互相谦让的结果是 starter 退让；而 `DispatcherServlet` 本来就是按名字取解析器的。
  改为按名字 `localeResolver` 让位，并声明 `@AutoConfiguration(beforeName = WebMvcAutoConfiguration)`
  保证先注册（用 `beforeName` 而非 `before`，避免给 spring-webmvc 可选依赖引入编译期类引用）。

**定时任务、埋点与缓存**

- `JobManager`（#203，P2）：锁键已带时间片，真实窗口是**同一时间片内执行超过锁 TTL**——锁过期后另一节点
  可抢到同一 key 造成双执行。`JobLock` 新增可选能力 `supportsRenewal()` / `renew()`，执行期间按
  `TTL/3` 周期续期（下限 1s），续期失败或异常立即停止并 WARN。
- `TrackIngestService`（#200，P2）：`::ffff:a.b.c.d` 未归一，双栈接入的同一客户端被计成两个来源。
  改为按内嵌 IPv4 的 `/24` 口径掩码（大小写、完全展开前缀、`%zone` 均识别）。
- `RedisCacheService`（P1）：`getOrLoad` 没抢到回源锁时只等 1 秒（50ms × 20），慢回源（慢 SQL、远程
  调用）会在这 1 秒内等到全部等待方集体超时、各自回源——防击穿退化成「并发回源」，而这恰恰是最需要它的
  场景。改为按 deadline 等待，上限由新增配置 `ypbin.cache.load-wait-timeout` 控制（默认 5 秒，即回源锁
  TTL 的一半）；超时兜底回源时记 WARN（同一实例最多每 60 秒一条，持续刷屏说明该调大配置）。
- `LogEventListener`（P1）：`onLogEvent` 标 `@Async`，但 log 模块不含 `@EnableAsync`——只引 log 模块的
  宿主会静默变成「在请求线程里同步落库」，日志落库耗时直接计入接口响应时间。改为提交到 log 模块自管的
  有界执行器（固定大小 + 有界队列 + CallerRuns，队列满时不丢日志；执行器已关闭时退化为同步），
  并新增 `ypbin.log.async` / `async-pool-size` / `async-queue-capacity`。执行器以
  `LogExecutorHolder`（不实现 `Executor`）暴露——直接注册 `ExecutorService` 会让 Boot 的
  `TaskExecutionAutoConfiguration`（`@ConditionalOnMissingBean(Executor.class)`）不再创建
  `applicationTaskExecutor`，宿主的 `@Async` 会失去默认执行器。
- `RedisCacheService`（P2）：空值哨兵固定 60 秒，无视调用方传入的 ttl——短 ttl 的键（如「创建后
  立即可读」的 2 秒窗口、防抖窗口）在首次查询为空后，接下来 60 秒都读不到新写入的数据
  （`get` / `getOrLoad` / `exists` 都会命中哨兵）。改为取 `min(60s, 调用方 ttl)`；ttl 为
  `null`（永久缓存）或非正（`0` 写进 Redis 表示永不过期、负数不是合法 TTL）时仍用 60 秒上限防穿透。
- `MultiLevelCacheAutoConfiguration`（P2，缓存一致性）：宿主一旦自带 `RedisMessageListenerContainer`，
  自建的订阅容器因 `@ConditionalOnMissingBean(RedisMessageListenerContainer.class)` 不装配，而失效订阅者
  原先内联在该自建容器里——于是跨实例失效订阅完全缺席且不报错，各实例 L1 只能等 `local-expire-seconds`
  过期（脏读窗口等于 L1 TTL）。现在订阅者独立成 Bean：无宿主容器时用自建容器挂载，宿主已有容器时由
  `CacheInvalidationListenerRegistrar` 在单例初始化完成后挂到宿主容器上（按类型跳过自建容器，幂等不重复挂载）。
- `JobManager`（#249，P2）：cron 任务原按注册时刻维护独立游标，与 `CronTrigger` 的实际排期/时区可能漂移，
  使多实例锁键时间片不一致。改为记录 `CronTrigger` 实际计算出的计划触发时刻，并显式使用 `clock.getZone()`
  与调度时区对齐。
- `MultiLevelCacheService` / `RedisCacheService` / `ImmutableCollectionNormalizer`（#249，P2）：
  `setIfAbsent` 仅在写入成功时广播失效（未抢占也广播会造成全集群风暴）；`exists()` 合并为单次 `get`
  （消除两次 RTT 间过期导致的错误结果）；非 List 集合归一化由 `LinkedHashSet` 改为 `ArrayList` 并补
  seen 环检测（保留重复元素且防自引用）。
- `TreeUtils` / `ArgumentFingerprint` / `SpelKeyResolver`（#249，P2）：`flatten`/`findNode`/`prune` 与
  数组指纹补环/深度防护（成环数据不再 OOM/栈溢出）；`SpelKeyResolver` 支持混合 SpEL 表达式
  （如 `'order:' + #id`）与 `#p0`/`#a0` 位置别名，静态键 `order#create` 仍按静态值返回。
- `XxlJobProperties`（P1 安全）：`glueEnabled` 默认值由 `true` 改为 `false`（GLUE 模式允许调度中心
  下发源码到执行器进程执行）；平台统一使用 `@XxlJob` 注册 BEAN 任务，确需 GLUE 模式的宿主显式配置
  `ypbin.xxl-job.glue-enabled=true`。

**Web 与国际化**

- `GlobalExceptionHandler`（P1）：`ResponseStatusException` 族异常没有对应处理器，会落到
  `Exception` 兜底被打成 `code=500` 并记 ERROR——4xx 客户端错误被报成系统故障，既不符合
  `CONTRACT.md` 的码表，也让客户端可以用一个错误请求反复刷服务端错误日志（开启 API 版本管理后，
  任何带错版本头的请求都会触发）。新增 `ResponseStatusException` / `ErrorResponseException`
  处理器：4xx 映射为对应业务码（400/401/403/404/405/409/413/415/429，未单列的 4xx 归 400）并记
  warn，5xx 仍记 error 且对外只给通用文案、不泄漏内部原因。
- `XssHttpServletRequestWrapper`（P1 安全）：只重写了 `getHeader(String)`，用
  `getHeaders(name)` 读取的全部同名头值**未经清洗**——同一个头两种读法结果不同，防护是否生效
  取决于调用方用了哪个 API。补上 `getHeaders` 的逐值清洗，并保证头不存在时返回空枚举而非
  `null`。

**自动配置与启动**

- 三个自动配置（#194 / #195 / #196，P2）：`@ConditionalOnClass` / `@ConditionalOnWebApplication` 放在
  `@Bean` 方法上，缺可选依赖的宿主在方法签名内省阶段抛 `NoClassDefFoundError`。移入**类级条件**的嵌套
  配置并由外层 `@Import`（`InternalTokenGuardAutoConfiguration`、`I18nAutoConfiguration`、
  `TenantAutoConfiguration`）。
- `NacosEnvironmentPostProcessor`（#185，P1）：本类注入的默认值必须早于 ConfigData，那时 yml 尚未加载
  ⇒ 宿主在 yml 中的同名配置被默认值抢先。拆为「早期（只注入 `spring.profiles.default` 与
  `spring.config.import`）」+ 新增「晚期 `NacosLateEnvironmentPostProcessor`（其余默认值与 profile
  校验）」，后者在 ConfigData 之后执行，`addIfAbsent` 才能真正让 yml 生效。
- `SentinelReactiveAutoConfiguration`（#225，P2）：WebFlux（网关）环境从未注册 `BlockRequestHandler`，
  熔断响应为 `429 text/plain`，违反 `CONTRACT.md §2.1`。新增 `RBlockRequestHandler`（HTTP 200 +
  `application/json` + `R.fail(429, ...)`），与 Servlet 侧 `RBlockExceptionHandler` 同口径。
- 架构门禁与诊断 / 脚手架（#251，P2）：`LayeringRulesTest` 的 L3 包补全 `gateway/loadbalancer/nacos/
  observability/sentinel`；`architecture-tests` 新增 `ypbin-starter-iot`（与 `ypbin-starter-test`）依赖，
  新增「根 pom 顶层 modules 必须被架构测试依赖覆盖」门禁；Windows 下 `/target/` 过滤先统一分隔符。
  `StarterDiagnosticEndpoint` 区分 `declaredAutoConfigurations` 与基于 `ConditionEvaluationReport` 的
  `activeAutoConfigurations`，扫描异常记录完整堆栈。worker 模板 `glue-enabled` 默认注释改为 `false`；
  `ypbin-init.mjs` 校验 CHANGELOG 版本已在 Maven Central 发布（或用 `--starter-version` 显式覆盖）。
- `AiAutoConfiguration` 族（P1）：`ypbin.ai.enabled` 伞开关此前只约束 memory/tool，chat、rag、
  vector-store 与流式用量告警配置各自独立判断且未统一绑定 `AiProperties`。现 chat / rag / vector-store /
  stream-options 均叠加 `ypbin.ai.enabled=true`（`matchIfMissing = true`），并在 chat / rag /
  memory / tool 自动装配统一纳入 `@EnableConfigurationProperties(AiProperties.class)`。

### 变更（可见行为）

- 多预置 profile（dev/test/prod）同时激活的 fail-fast 校验从环境后处理**早期**阶段移到**晚期**（仍发生
  在启动期），如此 yml 里的 `spring.profiles.active` 也能被校验（#185）。
- 开启 `ypbin.security.identity` 时新增 `IdentityContextPropagator` Bean（宿主可覆盖）（#188）。
- `ypbin.log.mask-headers` 默认值追加 `x-gateway-signed`（#201）。
- `LocalStorageStrategy` 新增 `allowed-extensions` / `blocked-extensions` 配置；后者为**追加**语义，
  不能通过配置减掉内置拒绝项（要放行内置项请改用白名单模式）（#190）。
- **i18n 的 Locale 解析器现在真正生效**：此前 Boot 的 `AcceptHeaderLocaleResolver` 占着
  `localeResolver` 这个名字，`?lang=` 与 `ypbin.i18n.param-name` 配置都不起作用；修复后 starter 的
  `ParamHeaderLocaleResolver` 生效。宿主若依赖「仅按 `Accept-Language` 判语言」的旧行为，需显式配置
  `ypbin.i18n.header-name`（默认已读同名请求头）或自定义名为 `localeResolver` 的 Bean 覆盖。
- `RepeatableReadRequestWrapper#getParameterMap()` 返回不可变视图（此前是容器返回的可变 Map），
  且 `getParameterValues` 返回副本；下游若曾就地修改该 Map，需改为自行复制。
- 开启可重复读后，表单请求的 `getParameter*` 语义与未开启时一致（此前会丢参数）——依赖「读不到表单
  参数」这一缺陷行为的调用方需重新验证。
- **`ypbin.xxl-job.glue-enabled` 默认改为 `false`**：升级后不再默认接收 GLUE 源码下发任务，仅执行
  `@XxlJob` 注册的 BEAN 任务；确需 GLUE 模式的宿主需显式配置 `ypbin.xxl-job.glue-enabled=true`。
- **`ypbin.ai.enabled=false` 现生效于全部 AI 子模块**：关闭该伞开关后 chat / rag / vector-store /
  memory / tool 及流式用量告警自动装配全部停用；启用时宿主可直接注入 `AiProperties`。

### 依赖

- `mybatis-plus` 3.5.18.1 → 3.5.19（上游补齐租户/数据权限拦截器在子查询等场景的过滤，本仓同步调整拦截器适配）
- `software.amazon.awssdk:bom` 2.59.0 → 2.59.16
- `spring-boot` 4.1.2 → 4.2.0、`spring-cloud` 2025.1.4 → 2026.0.0、`spring-ai` 2.0.2 → 2.1.0
  （Spring Framework 7.1 起 SSE 帧为 `data: `（冒号后一个空格），SSE 规范允许、客户端行为不变；
  本仓 `SseStreamBridge` 的逐字节测试断言已同步适配）
- `spotless-maven-plugin` 3.11.0 → 3.12.0、`springdoc.version` 3.2.0 → 3.2.1、
  `sms4j` 3.3.5 → 3.3.6、`flatten-maven-plugin` 1.9.0 → 1.10.1、analysis group（Error Prone / NullAway）2 项

### 兼容性提示

- 四个切面不再标注 `@Aspect`：宿主若**完全排除** `ToolsAutoConfiguration` / `TenantAutoConfiguration`
  并自行 `new` 切面 Bean 指望 `@Aspect` 自动织入，织入会停止（需自行注册 `Advisor`）。公开方法签名均已
  保留为 `@Deprecated` 兼容壳，`公开 API 向后兼容` 门禁通过。
- `JobLock` 的 `supportsRenewal()` / `renew()` 为 `default` 方法，自定义 `JobLock` 实现不覆写时保持原有
  「不续期」行为（二进制与源码兼容）。

## [4.4.1] - 2026-11-07

> 修订版（`4.4.0` → `4.4.1`）：修复 4.4.0 引入的租户 INSERT 兼容性问题，其余行为不变。

### 修复

- **显式 `tenant_id` 的 INSERT 在 4.4.0 全部失败**：`DefaultTenantLineHandler#ignoreInsert` 恒返回
  `false` 后，宿主实体若在 INSERT 前 `setTenantId(当前租户)`（admin/iot 有大量此类写法），插件会再追加
  一次同名列，数据库报 `Column 'tenant_id' specified twice`，正常写入被误伤。
  `StrictTenantLineInnerInterceptor` 新增 INSERT 校验：显式值与当前上下文租户**相等**时保持原 SQL
  （不追加，行为回到 4.3.x）；不等或无法判定（多行 VALUES、`INSERT..SELECT`、读不到实体租户）时抛
  `BusinessException` 并给出跨租户写入的正确做法；`@TenantIgnore` / `TenantContext.executeIgnore`
  通道不受影响，显式值与上下文不一致的越权写入仍被拒绝。

## [4.4.0] - 2026-11-06

> 次版本升级（`4.3.0` → `4.4.0`），向后兼容：收口 #140–#162 的审查修复，补齐测试与门禁，
> 并完善客户端 IP 解析、访问黑名单、对外错误码与 AI 超时等能力。

### 新增

- `ClientIpResolver` 自动配置与黑名单总开关解耦：未启用 `ypbin.security.blocklist` 的服务
  也能注入该 Bean（用于登录失败计数、审计、限流 key 等安全场景），不再因开关关闭而启动失败。
- `WebRequestUtils.clientIp(ClientIpResolver)`：按可信代理规则解析客户端 IP，与
  `AccessBlocklistFilter` 同口径。`WebRequestUtils.ip()` 无条件信任 `X-Forwarded-For` 首段，
  已标记 `@Deprecated`，仅保留给非安全场景——安全计数/限流/黑名单应使用新方法，避免入口
  追加转发头时客户端伪造来源导致计数嫁祸（issue #140）。
- `ypbin.tools.trusted-proxies`：tools 侧可信代理网段。配置后 `RequestUtils.getClientIp(true)`
  改走 `ClientIpResolver` 的多级解析（从右往左跳过可信代理），与 core/sign/log 同口径；
  未配置时保持「最右一跳」旧语义（issue #149）。
- `ypbin.sign.trusted-proxies`：可信代理网段，配合 `trust-forwarded-header` 支持多级代理链的
  来源 IP 解析（与 `ClientIpResolver` 同口径）。

### 修复

- `BlocklistAutoBanRecorder` 计数前检查 `exclude-ips`：与 `AccessBlocklistFilter` 同口径，
  被宿主排除的网关/内网地址不会因登录失败旁路写入封禁表（issue #142）。
- 操作日志与访问日志的客户端 IP 解析改用 `ClientIpResolver`，与黑名单过滤器同口径：仅当直连
  地址命中 `ypbin.security.blocklist.trusted-proxies` 时才采信 `X-Forwarded-For` / `X-Real-IP`，
  避免入口未清洗转发头时日志记录客户端伪造的来源 IP。未配置可信代理时只记录直连地址；
  原 `LogPayloadSupport.resolveIp(HttpServletRequest)` 已标记 `@Deprecated`。
- **多级缓存开启即启动失败**：`CacheAutoConfiguration#cacheService` 与
  `MultiLevelCacheAutoConfiguration#cacheService` 同名冲突（`BeanDefinitionOverrideException`）。
  单级实现改为「多级启用时让位」，容器中始终只有一个 `CacheService`（issue #145）。
- **签名校验静默失效**：`signWebMvcConfigurer` 的裸 `@ConditionalOnMissingBean` 会被宿主任意
  `WebMvcConfigurer` Bean 挤掉，导致签名拦截器从不生效；改为按 Bean 名让位（issue #148）。
- **签名 IP 白名单可被伪造 XFF 绕过**：`trust-forwarded-header=true` 时改为「只信任一跳取最右值」，
  配置 `trusted-proxies` 后走 `ClientIpResolver` 右起解析；不再取客户端可控的最左段（issue #148）。
- **`@LicenseCheck` 注解在接口上时静默放行**：改为自定义切点同时检查实现类、目标类、接口方法与
  接口类，并用 `AopUtils.getMostSpecificMethod` 解析注解；注解在接口 + CGLIB、实现类 + JDK 代理
  等四种组合均在非法授权时抛异常（issue #146）。
- **租户隔离可被显式 `tenant_id` 绕过**：`ignoreInsert` 恒返回 `false`，显式租户列的
  INSERT / INSERT..SELECT 由插件追加重复列后失败；新增 `StrictTenantLineInnerInterceptor` 拒绝
  `UPDATE ... SET tenant_id`；`TenantBaseEntity` 的租户字段标记 `updateStrategy = NEVER`
  （issue #147）。
- **`RequestUtils.getClientIp()` 默认信任 XFF 且取最左段**：无参重载改为只取直连地址；
  显式 `trustForwarded=true` 时取最右一跳，不再采用客户端可伪造的最左段（issue #149）。
- **429 计数路径未跳过非公网地址**：`0f60cad` 的守卫只加在登录失败旁路，servlet
  `AccessBlocklistFilter` 与网关 `AccessBlocklistGlobalFilter` 仍直接计数——反代未配
  `trusted-proxies` 时刷 429 即可把代理自身写进封禁表（全站 403 的自伤式 DoS）。两处补同款守卫，
  三个入口共用 `AutoBanIpGuard`，WARN 单次去重（issue #151）。
- **`CrudController#checkOwnership` 的 fail-open 默认值只写在 Javadoc 里**：`docs/MODULES.md` 与
  README 对接表补「必读 + 最小实现」，说明 `permissionPrefix()` 不校验数据归属（issue #156）。
- **管理端点守卫装配崩溃**：`ypbin.security.enabled=false` + `management.guard-enabled=true` 时
  `PermissionProvider` 缺失导致启动失败；改为弱依赖 + 空权限数据源（fail-closed）并 WARN（issue #150）。
- **`@Sensitive` 用在非 String 字段打挂整个响应**：序列化器回退不再写死 `String.class`，
  非字符串字段按 `String.valueOf` 掩码输出（issue #158）。
- **`TreeUtils.buildAndFilter` 丢失祖先链**：改为先建树再自底向上裁剪，命中节点保留其祖先链
  （issue #162）。
- `LogSanitizer` 控制字符覆盖补齐 C1 区间（`\u0080-\u009f`，含 NEL），与注释声称一致。
- `ypbin-starter-test` 的 `ContainerSupport`：修正 Nacos 端口常量上方的悬空 Javadoc。
- **操作日志默认不脱敏**：`LogMaskModule` 除 `@LogMask` 外，按字段名/请求参数名/请求头名识别
  口令、令牌、密钥类字段并掩码，业务漏标注解也不会把密码写进日志（issue #152）。
- **自动封禁会封掉反向代理与内网地址**：新增 `ypbin.security.blocklist.auto-ban.allow-non-public-ip`
  （默认 `false`），非公网地址不计数；Redis 自动封禁索引按到期时间排序并定期清理，
  内存与 Redis 实现的 `window/ban<=0` 统一按 1 秒处理（issue #151）。
- **网关限流计数非原子且 429 响应不是 `R` 信封**：`INCR` 与 `EXPIRE` 合并为单个 Lua 脚本并带 TTL
  自愈；429 响应体改为标准 `R`；`window-seconds` 修正为按 epoch 对齐的固定窗口；Redis 故障与
  超限拒绝的 WARN 按 5 秒降频（issue #157）。
- **定时任务集群防重锁键取执行时刻导致多节点各跑一次**：cron 任务按 `CronExpression` 顺序推算
  计划时刻、固定频率按 epoch/周期分桶，锁键时间片改为 epoch 秒；执行线程池由无界
  `SimpleAsyncTaskExecutor` 改为有界线程池（虚拟线程工厂，可配 `ypbin.job.executor.*`），
  拒绝时定时触发回调 `onSkip`、手动触发抛异常，且异常不再逃逸到调度线程（issue #153）。
- **OAuth 回调不校验 state（login CSRF）**：`authorizeUrl` 登记 state、`login` 一次性消费校验；
  新增可覆盖的 `SocialStateStore`（默认进程内、5 分钟、容量有界）（issue #154）。
- **WebSocket 默认放开任意来源**：`ypbin.websocket.allowed-origin-patterns` 默认改为空（仅同源），
  避免任意站点携带 Cookie 建立连接（CSWSH）（issue #154）。
- **短信群发把变量 Map 的 toString 当正文发送**：默认模板群发改为逐号按模板渲染，新增
  `sendBatch(templateId, phones, variables)` 走厂商批量接口（issue #154）。
- **宿主机覆盖 `DictCache`/`RefTextManager` 后 `@DictText`/`@RefText` 静默失效**：绑定动作移到独立
  初始化 Bean，取容器内实际生效的实例（issue #158）。
- **静态键含 `#` 被误判为 SpEL**：`@RateLimit`/`@Idempotent`/`@DistributedLock` 只认 `#` 或 `T(`
  前缀为 SpEL；`@Idempotent.interval<=0` 首次调用即抛异常（issue #158）。
- **CORS 默认 `*` + 携带凭证**：默认改为仅同源、不带凭证；两者与 `*` 同时配置时启动即失败
  （issue #159）。
- **`/actuator/ypbin` 版本恒为硬编码 `1.4.0`**：改为读取打包填充的 `META-INF/ypbin-starter.properties`，
  读不到返回 `unknown`（issue #159）。
- **AES 接口加解密密钥不校验长度**：构造期校验 UTF-8 字节长度为 16/24/32，配错启动即失败
  （issue #159）。
- **XSS 清洗误伤合法值且 context-path 下排除规则失效**：事件属性正则加词边界（`config=true`、
  `connection=keep-alive` 不再被改写）；排除规则统一按剥离 context-path 的路径匹配（issue #159）。
- **S3 客户端无超时且策略替换后不释放**：`OssStorageStrategy` 配置 `apiCallTimeout` /
  `apiCallAttemptTimeout`（默认 30s / 10s，可配），`StorageRouter` 关闭被替换的旧策略
  （issue #155）。
- **Excel 同步读取全量入堆**：`read*` 改为流式收集并默认限制 10 万行，超限抛 `BusinessException`；
  新增 `readLimited(...)` 显式限额重载（issue #155）。
- **CRUD 写接口缺校验与结果检查**：`save`/`update` 补 `@Valid`；影响行数为 0 时抛业务异常而不是
  返回成功；Sa-Token 权限方法解析加缓存，类存在但方法缺失时 `log.error` + 抛异常，不再静默放行
  （issue #156）。
- **数据权限作用域不跨线程传播**：新增 `DataPermissionContextPropagator` 并注册，`@Async` 内
  不再静默失去数据范围（issue #156）。
- **数据范围片段在 JOIN 查询中落错表**：`DataScopeMultiHandler` 解析后按当前表别名（无别名时用表名）
  补齐未限定的列，已显式限定的列保持原样；表名与别名都推导不出时直接拒绝执行，不再生成裸列条件
  导致 `ambiguous column` 或条件被数据库解析到 JOIN 的另一张表（issue #156）。
- **CRUD 按 id 操作缺归属校验扩展点**：新增 `checkOwnership(id, action)`，`get`/`update`/`delete`
  在权限校验后调用；默认空实现保持兼容，Javadoc 明确「只校验权限、不校验数据归属」时的越权风险
  （issue #156）。
- **对外契约漂移（#160）**：新增 `GlobalErrorCode.UNSUPPORTED_MEDIA_TYPE`（415）并补进 `CONTRACT.md` §3
  码表；`GlobalExceptionHandler` 显式映射 `HttpMediaTypeNotSupportedException`，不再落 500 兜底；
  验签失败按类型返回 401/403/400（`SignResult` 新增 `SignFailure`，保留三参构造与原访问器，
  旧的 `fail(message)` 按 403 呈现），不再一律 `code=500`；新增契约测试把 §3 码表与
  `GlobalErrorCode` 逐条绑定，文档与实现从此由测试守住。
- **租户隔离在 `UPDATE`/`DELETE` 的 WHERE 子查询中失效**：MyBatis-Plus 只在 SELECT 中处理 WHERE
  子查询，`... WHERE id IN (SELECT ...)` 的子查询不追加租户条件；`StrictTenantLineInnerInterceptor`
  在父类改写前补处理（覆盖 `IN`/`EXISTS` 等），避免按其它租户的数据决定改/删范围（issue #156）。
- **`@PlatformAccess` 注解在接口上时 JDK 代理下静默放行**：`@within` 表达式只认目标类，注解挂在接口类
  或接口方法上、宿主使用 JDK 动态代理时切面完全不织入（平台资源对所有用户开放）。改为
  `PlatformAccessPointcut` + `MethodInterceptor`，按「实现方法 → 目标类 → 接口方法 → 接口类」解析注解，
  两种代理模式一致；切点命中却解析不到注解时记 WARN 并拒绝（fail-closed）（issue #161）。
- **引用翻译自动预加载增强从未装配**：`RefTextResponseAdvice` 的 `@ConditionalOnBean(RefTextResolver.class)`
  位于自动配置成员类，条件在解析阶段求值、此时解析器定义尚未注册 ⇒ 恒假，列表翻译退回逐行回源（N+1）
  且无任何日志。改为弱依赖构造（`ObjectProvider`）在实例化阶段取解析器，缺席时空操作（issue #161）。
- **XSS / 可重复读 / 请求链路 ID 过滤器可被宿主挤掉**：三者以 `FilterRegistrationBean` 为返回类型却用了
  类型级 `@ConditionalOnMissingBean`，宿主只要定义任意一个 `FilterRegistrationBean` 就会把它们静默移除；
  改为按 Bean 名让位（issue #161）。
- **Nacos 测试容器端口竞态导致偶发启动失败**：`ContainerSupport` 先探测空闲端口再交给 Docker 绑定，
  两步之间可能被抢占；启动失败时改为换一对新端口重试（最多 3 次），仍失败才抛出（issue #162）。
- **AI 动态模型客户端泄漏线程且流式回答被截断**：动态构建的 `SpringAiOpenAiHttpClient` 持有非守护
  OkHttp 调度线程池（core=0 / max=∞），此前按请求创建却从不关闭；改为同步调用结束、流式终止
  （完成/异常/取消）时显式关闭。传输层超时拆分为连接（新增 `ypbin.ai.chat.connect-timeout`，默认 10s）
  与读写（`client-timeout`，默认 60s），不再设置整次调用硬截止——长回答的总时长由
  `ypbin.ai.chat.stream-timeout-ms` 约束（issue #155）。

### 测试与门禁

- **装配冒烟补齐缓存与黑名单组合**：`AssemblySmokeTest` 新增单级缓存、多级缓存（与单级配置共存）、
  servlet 黑名单、网关黑名单四组真实 Boot 自动配置组合，直接守住「单模块用例全绿、多配置共存才崩」
  的失败形态（issue #161）。
- **新增 `@Bean` 名全局唯一规则**（`AutoConfigurationBeanNamesTest`）：自动配置及其嵌套配置的 Bean 名
  重复即在构建期失败（白名单须写明运行期互斥依据），拦住 `cacheService` 同名的同类问题（issue #161）。
- **新增集合贡献者条件规则**（`CodingRulesTest`）：返回 `WebMvcConfigurer`/`Filter`/`Converter`/
  `FilterRegistrationBean` 等的 `@Bean` 不得使用类型级 `@ConditionalOnMissingBean`（issue #161）。
- **`json` 模块补条件装配用例**：`ApplicationContextRunner` + `FilteredClassLoader` 覆盖
  Dict/RefText 可选 Provider、缺失 spring-webmvc、缺失 Jackson 3、开关关闭四种形态（issue #161）。
- **`@PlatformAccess` 补真实 AOP 织入矩阵**：CGLIB 与 JDK 代理各一组用例，断言注解命中与未命中行为
  （issue #161）。
- **`ypbin-starter-test` 补单元测试**：端口对探测的偏移、可绑定性与占用端口判定；该模块的主体是
  容器基座，覆盖率门槛按 `architecture-tests` 同款显式跳过并注明理由（issue #162）。

## [4.3.0] - 2026-11-05

> 次版本升级（`4.2.1` → `4.3.0`），向后兼容：新增访问黑名单与自动封禁，补齐存储零配置本地源，
> 并收口 #128–#139、#113 共 13 项修复与规范项。

### 新增

- **访问黑名单（`ypbin.security.blocklist`）**：按 IP/CIDR、User-Agent 关键字、路径前缀拦截恶意扫描、爬虫与
  暴力破解，并在窗口内累计违规达到阈值后自动封禁 IP。
  - 核心模型与匹配器在 `ypbin-starter-core`，Servlet 过滤器在 `ypbin-starter-web`，网关过滤器在
    `ypbin-starter-cloud-gateway`；Servlet 侧优先使用 Redis 共享规则与封禁状态，无 Redis 时退回进程内存储。
  - **登录失败由业务失败点计数**：本仓业务响应恒 HTTP 200，`PasswordAttemptLimiter` 已调用
    `BlocklistAutoBanRecorder#recordLoginFailure`；过滤器默认只认真 429，401/403 需宿主显式配置且只按
    `auto-ban.path-prefixes` 限定路径，避免把过期 token 误当攻击。
  - 默认关闭，宿主显式 `ypbin.security.blocklist.enabled=true` 才装配；规则 Hash、封禁键与违规计数键在
    Servlet 与网关两侧共用同一契约，管理端只需维护数据库并调用 `BlocklistStore#replaceRules` 下发。
  - **Servlet 侧也启用 `rules-cache-seconds` 本地缓存**（此前只有网关生效）；匹配层路径归一化最多连续解码
    3 次、消解 `.`/`..` 段，`/**` 任意层级、`/*` 仅一层、`*` 全部，规则 pattern 有界缓存；内存存储的
    违规计数有容量上限并清理过期项。
  - **Redis Cluster 兼容**：规则/临时键/封禁索引共用 `{rules}` hash tag，单 IP 的计数键与封禁键共用
    `{ip:<ip>}` hash tag，`RENAME` 与 Lua 脚本不会 CROSSSLOT；自动封禁索引为单个 Hash，列表读取不再
    逐节点 `SCAN`/N+1。Lua 用 `SET NX` 保留更长的人工封禁，自动封禁不会把人工封禁改短或反复续期。
  - **IP 解析只接受字面量**：IPv4 手工解析、IPv6 严格校验组数与 `::`，域名/主机名一律非法且不触发 DNS；
    `X-Forwarded-For` 从右往左跳过可信代理取第一个不可信地址，并支持 `X-Real-IP`。
  - 默认 **不放行回环地址**，`trusted-proxies` 为空但检测到转发头时打印一次 WARN；健康检查等路径仍由
    `exclude-paths` 放行。Redis 读取失败沿用最近一次规则快照、封禁查询失败按未封禁处理，避免黑名单故障
    放大为全站不可用。

- **`ypbin-starter-security`：identity 模式的两道「本地登录冲突」兜底**（issue #112，2026-10-20 事故收口）。
  背景：某宿主（auth）漏写 `ypbin.security.identity.enabled=false` 而继承了 `true`，identity 模式下
  `StpUtil` 的 token 取自**网关身份头**，`/auth/login` 请求没有身份头 ⇒ 建会话失败 ⇒
  **正确口令登录也返回 401**（错误口令反而 409，故障形态极迷惑）；而当时 CI 不红、启动无任何提示。
  - **启动告警** `IdentityLoginConflictWarner`：identity 生效且容器里存在路径含 `/login` 的请求映射时，
    启动期打印 WARN 并给出修法；检测自身异常**只降级为一条带堆栈的 WARN，绝不打断启动**
    （避免重演「诊断把服务搞挂」，见 4.2.1 的 BaseEnum 事故）。
    装配放在带类级 `@ConditionalOnClass` 的嵌套配置里——`RequestMappingHandlerMapping` 是 optional 依赖，
    方法级条件不足以防 `NoClassDefFoundError`（同一教训在宿主仓已实测）。
  - **登录 fail-fast**：identity 模式下 `StpUtil.login(...)` 的 5 个重载一律抛 `IllegalStateException`
    并给出修法。刻意**不**用 `SaTokenException`：这是部署配置错误，必须 500 暴露，
    不能被全局异常处理器转成 401/403 而重回「看不出原因」的形态。
  - 文档：`docs/MODULES.md` 补 identity 适用边界判据（只给「不自己签发会话」的下游服务）。

### 修复

- **`ypbin-starter-storage`：零配置时未兑现「自动启用一个本地源」的 javadoc 承诺**，首次引入模块不做任何配置，
  第一次上传就抛「未指定存储平台且未配置默认平台」。现零配置时自动注册 platform 为 `default` 的本地源，
  根目录取 `${java.io.tmpdir}/ypbin-storage`（不写工作目录），并打印 INFO；新增
  `ypbin.storage.auto-local-enabled`（默认 true）可关闭，关闭后回到显式失败语义。`docs/MODULES.md` 已同步。
- **访问黑名单 Redis 故障日志降频**：`isBanned`/`rules`/`recordViolation` 失败时同一原因 5 秒内只打一条
  WARN，其余降为 DEBUG，避免 Redis 抖动时每请求一条带栈日志打爆磁盘；fail-open 语义不变。
- **网关黑名单拒绝响应兜底**：序列化失败不再手拼可配置文案（可能产出非法 JSON），改为固定合法 `R` 信封
  并记录 ERROR；`response-message` 含引号/反斜杠时由序列化器正确转义。
- **可信代理配置错误告警**：`trusted-proxies` 非空但直连地址未命中时，一次性 WARN 并给出直连地址，
  避免「配了但没覆盖」导致转发链被静默忽略。
- **IPv4-mapped IPv6 折叠**：`::ffff:a.b.c.d` 折叠为 4 字节，与 IPv4 精确/CIDR 匹配及 `normalize`
  语义一致；IPv4-compatible（`::a.b.c.d`）不折叠，行为有测试锁定。

- **`ypbin-starter-messaging`：SSE 多维度订阅会泄漏，且一半维度的事件收不到**。`connectAll` 原为每个
  audience 各建一条 `SseEmitter`，只有第一条交给 Spring MVC；其余 emitter 的 `handler` 恒为 `null`，
  发送只堆进无上限的 early-send 缓冲、完成/超时/异常回调永不触发，注册表条目无法摘除（`isOnline` 永真）。
  现改为「一条连接注册到所有维度」，断连从全部键摘除，广播按连接身份去重。
- **`ypbin-starter-messaging`：MQTT 消费回调抛异常会拖垮整个连接**。Paho 把 listener 抛出的任何异常当作
  连接故障并 `shutdownConnection`，一条畸形报文即可让所有主题停止消费，且 QoS≥1 时同一条消息重投后再次抛出、
  形成重连风暴。现记录 WARN 后继续消费，单条消息失败只影响该条。
- **`ypbin-starter-messaging`：宿主自定义 `SseFanoutBridge` 时跨实例推送静默失效**。桥的回填原先只写在带
  `@ConditionalOnMissingBean(SseFanoutBridge.class)` 的工厂方法里，宿主自建桥后该方法不执行、管理器永远拿不到桥
  （订阅侧正常，故障形态极隐蔽）。现由独立的回填 Bean 经 `ObjectProvider` 取值，谁定义桥都会接线。
- **`ypbin-starter-cache`：`CacheService.get()` 把防穿透哨兵当成业务值返回**。`getOrLoad` 查无数据时写入
  `"__YPBIN_NULL__"`，`exists()` 已翻译而 `get()` 漏了：调用方会在自己的强转处抛 `ClassCastException`，
  多级缓存还会把该字符串当真实值写进 L1。现 `get()` 与 `getOrLoad`/`exists` 同口径返回 `null`。
- **`ypbin-starter-json`：引用翻译回源失败被当作「查无此项」缓存**（默认 300s）——一次 DB/Feign 抖动会让整批
  引用列在故障恢复后仍显示原始 ID。现失败时跳过缓存回填。另修复 `containsRefText` 在**双向引用**下把经回边
  得到的 `false` 永久缓存，导致该类型从此被 preload 剪枝、退回 N+1。
- **`ypbin-starter-tools`：幂等占位释放无属主校验**。业务耗时超过 `interval` 后占位会被下一个请求重新占用，
  失败路径的无条件 `DEL` 可能删掉他人的占位，让第三个请求并发执行。`IdempotentStore` 新增带属主的
  `tryAcquire/release` 默认方法（对历史实现二进制兼容），内置内存/Redis 实现改为 compare-and-delete。
- **`ypbin-starter-tools`：租约锁续期任务安排失败时已获取的锁不释放**（容器关闭期 `schedule` 抛
  `RejectedExecutionException`，锁要占满 TTL）。现把 `schedule` 纳入 `try/finally`。
- **`ypbin-starter-security`：管理员解锁会误清同前缀账号**（解锁 `bob` 连带清掉 `bobby` 的失败计数，暴力破解者的
  锁定被静默解除）。现按「账号键 + 冒号」精确匹配 scoped 键，并对 SCAN 前缀做 glob 转义；空标识直接拒绝。
- **`ypbin-starter-security`：未认证日志会打印会话 token**。Sa-Token 的 `NotLoginException` 会把请求 token
  拼在 message 末尾（`TOKEN_FREEZE` 场景 token 仍有效）。现未认证异常只记录 `type` 与固定的用户文案，
  登录回验回收会话失败的日志也不再带 token——**连截断片段都不记**（静态扫描会把由 token 派生的值
  判为敏感信息，且落库后难以回收）。
- **`ypbin-starter-security`：`UserContext.getAttribute` 未校验类型**。会话反序列化退化成 `Map` 时，
  泛型擦除让 `ClassCastException` 延迟到调用方抛出（绕过本方法的兜底），现显式判型并留 WARN。

### 优化

- **在线用户计数不再逐条解析会话**：`count()` 原为 `list(null).size()`，每个 token 触发 4~6 次 Redis 往返；
  现只统计 token 键数量（计数包含已冻结但未过期的 token，精确明细仍用 `list()`）。
- **SSE 心跳与发送解耦**：心跳实际发送改到发送执行器（虚拟线程），并对每条连接限制「最多一个在途心跳」，
  避免一个不读数据的客户端占住单线程调度器、让全实例心跳停摆。
- **操作日志与访问日志收敛到同一份实现**：IP 解析（原访问日志只认 2 个代理头、操作日志认 4 个）与
  「可记录参数」判定（原 8 类 vs 11 类）此前各写一份且已分叉，同一请求在两种日志里可能得到不同 IP、
  同一参数类型在一边记录在另一边丢弃。现统一由新增的 `LogPayloadSupport` 提供（不改动既有 `LogCollector` 的成员修饰符，避免破坏二进制兼容）。

### 废弃

- `SseEmitterManager#onlineUsers()`：与 `onlineAudiences()` 完全等价，且「users」在 audience 语义下会误导。
- `LoginClientHolder#isReady()`：仓库内无调用方。
- `DefaultAiChatService#retrieveDocuments(...)`：无调用方，且返回值暴露 Spring AI 的 `Document` 类型，
  违背「业务代码不触碰 `org.springframework.ai.*`」的契约；标记 `forRemoval`，下个主版本移除。

### 清理

- 移除 `RequestContextHolder` 外不可达的 `try/catch`（无请求上下文时它返回 `null`，不抛异常），
  以及 `SensitiveType` 私有方法中重复的空值判断。
- 分布式锁释放与幂等占位释放共用同一份 `compare_and_delete.lua`（原为两份等价实现）。

### 构建与文档

- **配置元数据门禁在 Windows 上恒失败**：`tools/export-config-metadata.mjs` 用 `path.join` 产出 `\` 分隔路径，
  与 CI（Linux）生成的 `/` 基线永远不等，本地 `preflight.sh` 第 5 步形同虚设。现统一输出 POSIX 分隔符。
- README 快速开始的 BOM 版本从 `4.0.0` 更新到当前 Release `4.2.1`；模块总览补齐 `license`/`iot`/`xxljob`/`test`，
  架构测试项数更正为 43；ROADMAP 的发布状态与 CI 状态行据实更正，模块蓝图补齐新增模块；
  `docs/MODULES.md` 补 `xxljob` 与 `test` 两节。

## [4.2.1] - 2026-10-20

> 补丁版（`4.2.0` → `4.2.1`）：**修一个启动期 OOM**，无新增能力、无破坏性变更
> （japicmp 对 4.2.0：`ypbin-starter-data` 仅新增方法/字段，exit=0）。

### 修复

- **`ypbin-starter-data`：`BaseEnum` 零命中诊断会 OOM 打挂低内存宿主（2026-10-20 dev 事故）**。
  宿主零个 `BaseEnum` 实现时，诊断会以空前缀做**全 classpath** 扫描（`BaseEnumScanner#scanAll()`）；
  实测在 `-Xmx384m` 下读到 groovy 巨类直接 `OutOfMemoryError`，服务起不来——「诊断信息」不该有这个代价。
  现：① `scanAll()` 增加**硬上界**（默认 20000 个资源，超出即中止并按部分结果返回，日志 WARN 留痕）；
  ② 跳过三方/平台类名前缀（groovy/Spring/Apache/Netty 等，不可能定义本框架 `BaseEnum`）；
  ③ 新增开关 `ypbin.data.base-enum.empty-scan-diagnostic`（默认 true），极端环境可彻底关闭诊断。
  上界中止信号由 Spring 包装成 `BeanDefinitionStoreException`，实现里沿 cause 链识别，**绝不外抛**。

## [4.2.0] - 2026-10-20

> 次版本升级（`4.1.0` → `4.2.0`），**全部向后兼容，无破坏性变更**（japicmp 对 4.1.0 复核：
> cache/core/sign/tracking/tools/log 六个改动模块 `--error-on-binary-incompatibility
> --error-on-source-incompatibility` **全部 exit=0**）。
> 本版是**纯反哺版**：把业务仓（`ypbin-admin`/`ypbin-iot`）里重复实现或更安全的通用能力上收，
> 业务仓随后删除各自副本（全局规范 1.6「底层能力反哺优先」）。

### 新增

- **`ypbin-starter-cache`：`getOrLoad` 增加「无需 Class 参数」的重载**（`CacheService` 接口默认方法 + `CacheUtils` 静态便捷方法）。
  四参版本的 `type` 在现有两个实现里**只用于 `(T)` 强转、从不参与反序列化**（真正的类型还原由
  `GenericJacksonJsonRedisSerializer` 按 JSON 内的类型信息完成）⇒ 业务要缓存泛型集合（如 `List<String>`）时
  拿不到正确 `Class`，只能写 `(Class<List<T>>) (Class<?>) List.class` 双重强转
  （`ypbin-admin` / `ypbin-iot` 的 `SysCache` 各 4 处、共 8 处，且带 unchecked 警告）。
  新重载省掉该参数，行为与四参版本**完全一致**（同一套防击穿/穿透/雪崩）。
  **向后兼容**：japicmp 0.23.1 对 4.1.0 复核 —— 只有 `+++ NEW METHOD`，**零不兼容项**。
- **`ypbin-starter-tools`：`KeyedWarnThrottled` 按键分桶 WARN 节流 + `WarnThrottled` 时钟构造器公开**（反哺）。
  `WarnThrottled` 是「整条告警一个窗口」，适合单一告警源；但业务侧存在「每个点位/设备各一个窗口」的场景
  （如 `ypbin-iot` 的 `SeriesValueWarnThrottle`）——共用一个窗口会让一台设备刷屏**抑制掉其它设备的告警**，
  等于静默丢失其余故障。业务仓因此各自手写了约 30 行「按 key 分桶 + 可注入时钟」的节流器，
  属「通用能力焊在业务仓」。本次上收：
  - 新增 `KeyedWarnThrottled`：按 key 独立计时/计数；`tryWarn(key, format, args)` 返回是否真输出；
    `acquire(key)` 返回「本次放行前被抑制条数」（被抑制返回 -1，与业务仓既有语义一致）；
    `suppressedCount(key)` 累计值供指标；`windowCount()` 供基数监控（Map 不淘汰，key 必须有界）。
  - `WarnThrottled(long, Logger, Clock)` 构造器由包内可见改为 **public**：此前宿主无法为自己的节流逻辑
    写确定性测试，只能自建可注入时钟的实现。
  - 7 条测试，核心是**分桶隔离**（dev-1 刷屏 100 次后 dev-2 仍必须输出）+ 并发安全 + 计数语义。

- **`ypbin-starter-core`：`UserAgentFormatter`（UA 解析与格式化上收）**（反哺自 admin/iot）。
  「把 UA 格式化成『浏览器 版本』、版本缺失只留名称」这段逻辑此前有**三份**：
  `LogCollector` 里一份私有实现 + admin/iot 的 `LoginSupport` 各抄一份，且后者注释写着
  「与 starter 操作日志的写法保持一致」——靠注释维持一致性正是要消除的形态。
  现上收为 `UserAgentFormatter`（`parse` / `formatBrowser` / `formatBrowserHeader`），
  `LogCollector` 已改用它；口径与原实现逐条一致（`Unknown`/空白/null 都只留名称，浏览器缺失返回 null）。
- **`ypbin-starter-tracking`：`@Tracked` 事件补上 userId/tenantId 身份维度**（反哺自 admin/iot）。
  切面没有 HTTP 请求上下文，此前把 `TrackRequestContext` 传 `EMPTY` ⇒ **事件 `userId` 恒为空**。
  后果是「登录事件没有 userId 就无法按人做漏斗，等于白采」，于是每个宿主都手写一遍
  `LoginEventTracker` 绕过注解直接调 `TrackRecorder`（admin/iot 各一份）。
  现复用**已有的** `TrackIdentityProvider` SPI（`TrackRequestContextResolver` 用的是同一个）：
  `TrackedAspect` 新增三参构造器注入该 SPI，装配点同步接线。宿主只要提供该 Bean，
  注解事件即自动带身份维度；未提供时走 `NONE`，行为与改动前**逐字一致**（向后兼容）。
  身份取值失败只 WARN 并留 null，**事件不丢**（埋点是旁路能力）。

### 修复

- **`ypbin-starter-sign`：`RedisNonceStore` 补 fail-closed 语义**（反哺自 `ypbin-iot` 的同名实现）。
  nonce 防重放是**安全校验**，但原实现在 Redis 异常时直接上抛 ⇒ `SignChecker#check` 整体异常退出——
  那既不是「放行」也不是「拒绝」，而是**未定义失败形态**，且把中间件故障放大成业务不可用。
  现按 fail-closed 处理：捕获 `RuntimeException`、记 ERROR（key 经 `LogSanitizer` 脱敏，防 Log Injection）、
  **返回 `false`（拒绝本次请求）**。Lua 返回 `null`（连接层面不确定）同样按拒绝处理。
  语义取向：**宁可拒绝合法请求（可重试、可告警），也绝不在「无法判断是否重放」时放行**（那是安全漏洞）。

- **`ypbin-starter-data`：`BaseEnum` 扫描 0 命中时不再静默降级（技术债清零）**：`scan-packages`
  默认 `cn.ypbin`，业务包名不同或写错时此前**无任何告警**，所有 `BaseEnum` 静默按 `name()` 落库——
  与「按 value 存储」的契约不符，也与其它服务/前端按 value 约定的数据不一致。现在区分两种成因：
  classpath 上没有实现 ⇒ **INFO**（宿主没用这能力，不制造噪音）；**有实现但都不在扫描范围 ⇒ WARN**，
  文案含实际 `scan-packages`、实现数量与示例、以及可直接照做的修正项。全 classpath 兜底扫描
  **只在 0 命中分支触发一次**（成本上限见注释），正常宿主不付这份启动成本。
- **`ypbin-starter-security`：单体模式操作日志的会话读取 2 次 → 1 次（性能）**：
  `SessionLogClientProvider` 此前在单体模式下先 `getUserIdSafely()`（内部读会话）再
  `getSessionByLoginId(userId)`（又读一次账号会话）；而单体模式的 `LoginUser` 就在**当前 token 会话**里，
  第二次读纯属多余。改为按模式分支：单体 ⇒ `UserContext#getLoginUser()`（1 次）；
  身份头模式 ⇒ **保持**按 loginId 读账号会话（身份头只含 userId，三元组必须从会话取）。
  失败语义未变（读会话异常/类型不可识别 ⇒ `log.error` 带完整堆栈并返回空；未回填 ⇒ 返回空不记错误）。
- **`tools/export-config-metadata.mjs`：补齐「缩小守卫」（工具链保护此前只是注释）**：
  文件头一直声称「禁止模块集合静默缩小；用 `--allow-shrink` 显式声明」，但**代码里从未实现**，
  连该参数都没解析。生成器只读各模块 `target/classes`，先跑过 `clean` 或只构建部分模块时
  模块/条目会静默缩小，此后 `--check` 永远通过（假绿）——本轮已实际误删 9000 行（`ypbin.ai.*`）。
  现在写文件前与已提交基线比较，**模块集合或配置项减少即失败**并报出丢失项，
  给出「先全量 `package`」与「确属删除则加 `--allow-shrink`」两条处置。

- **`ypbin-starter-security`：`SecurityLogClientAutoConfiguration` 两个默认 provider 在微服务身份头模式下失效（#100）**：
  - `securityLogUserProvider()` 从 `LoginHelper::getUserIdSafely`（只读 Sa-Token 会话）改为自适应入口
    `UserContext::getUserIdSafely`——身份头模式（下游服务无会话）由「userId 恒空」变为能取到真实操作人。
    ⚠️ **这是行为变更，不是等价替换**：身份头与会话**同时存在**时新实现返回**身份头** userId（旧实现返回会话
    userId）。该优先级已作为契约用三条用例钉死（仅身份头 / 仅会话 / 两者共存取身份头）。
  - `securityLogClientProvider()` 从「读当前登录用户」改为 `SessionLogClientProvider`：网关签发的身份头
    只有 id/username/tenantId/deptId/roles 五项，**不含** clientId/clientType/authType，故这三个字段改为按
    userId 读账号会话中的 `LoginUser`（`StpUtil.getSessionByLoginId`，与在线用户读会话同一套机制）；
    身份头与单体两种形态共用同一实现。读会话异常/类型不可识别记 error 并带完整堆栈后返回空
    （为 3 个附加字段丢掉整条审计记录得不偿失，但不静默）；会话中本就没回填则返回空、不臆造取值。
    新 Bean **留在既有 `@ConditionalOnClass(LogClientProvider.class)` 类级条件内**，未新起无该条件的配置类
    （starter-log 对本模块是 optional 依赖，另起配置类会在未引 log 的宿主上 `NoClassDefFoundError`）。

## [4.1.0] - 2026-10-19

> 本版本为**次版本升级（`4.0.0` → `4.1.0`）**：全部为向后兼容的新增与修复，无破坏性变更。
> 对应业务代码审查（2026-10-18）落地的 6 个 issue（#100/#101/#102/#103/#106/#107）+ 3 项技术债清零。
> 合入前经**独立子代理两轮对抗性验收**（不同上下文、不继承作者结论），抓出并修复 2 个阻塞项
> （NullAway 门禁 7 处失败、安全默认值会关闭 auth 登录拦截）与 1 处工具链假保护。

### 新增

- **`ypbin-starter-log` / `ypbin-starter-tracking`：跨服务日志/埋点上报下沉（#100）**——新增窄 SPI
  `RemoteLogIngestClient`（`R<Void> ingestLog(LogRecord)`）与 `RemoteTrackIngestClient`
  （`R<Void> ingestTrackEvents(List<TrackEvent>)`），端口放在各自能力模块内（**不放 cloud-core**：
  L1 依赖 L3 会被 `LayeringRulesTest` 判违规，且会让只用日志的宿主被迫拖入 Spring Cloud；返回值用
  starter 自己的 `R`，不依赖任何业务仓结果类型）。宿主只需把自家远程客户端适配成一个 Bean
  （通常一行方法引用），starter 自动装配 `RemoteLogDao` / `RemoteTrackEventSink`：
  - `RemoteLogAutoConfiguration` 用 `@AutoConfigureBefore(LogAutoConfiguration.class)`、
    `RemoteTrackAutoConfiguration` 用 `@AutoConfigureBefore(TrackingAutoConfiguration.class)`，
    保证先于各自的 `@ConditionalOnMissingBean` 默认实现求值——**宿主不再需要写
    `@AutoConfiguration(beforeName = "...starter 内部类")`**（该知识原先指向 starter 内部类全限定名，
    拼错即静默退回「只打印」默认实现，日志看似记录实则全丢）。
  - 失败语义保持业务仓已生产验证的口径：传输异常记完整堆栈后**原样重抛**；业务失败（失败 `R` 或
    `null` 响应）显式构造 `IllegalStateException` 后记录并抛出，绝不静默丢日志。
  - 新增用例覆盖：有/无 Ingest 客户端 Bean 时装配的是远端实现还是默认实现（含端到端接线断言）、
    宿主自定义实现优先、开关关闭不生效，以及**反向对照**（去掉 `@AutoConfigureBefore` 的孪生自动配置
    必须让默认实现抢先注册，证明顺序注解真的必要而非类名字典序侥幸）。
- **`ypbin-starter-security`：`AbstractPermissionProvider` 抽象基类（#101）**——把「Sa-Token loginId →
  业务 userId」的解析口径与 fail-closed 骨架收敛到框架侧，宿主只需实现 `permissionsOf(long)` /
  `rolesOf(long)` 两个数据源方法（原先这段解析在 4 个业务模块逐字节重复，口径变更要改 4 处，
  漏一处即「该服务权限恒空、403」的静默失效）。`userIdOf(loginId, loginType)` 统一
  `null` / 非数字 / **带空白数字**（trim 后合法）三种输入；解析失败记 WARN 并返回空集合且**不发起数据源调用**；
  数据源返回 `null` 记 ERROR 并返回空集合；数据源自身抛异常原样上抛（不伪装成「空权限」）。
  **非破坏性新增**：`PermissionProvider` 签名未改、既有 API 未删，直接实现接口仍然合法。
  新增 `AbstractPermissionProviderTest` 覆盖上述四类输入与日志级别。
- **`ypbin-starter-tools`：CSV 解析侧 `CsvReader` / `CsvLimits` / `CsvRowError`**（#102）。
  此前 `CsvUtils` 只有写出半边（BOM + RFC 4180 转义 + 公式注入中和），读取侧完全缺失，导致每个需要
  「导入 CSV」的宿主都要自建解析器，而 CSV 的引号/跨行/BOM 语义是对外契约的一部分。本次补齐：
  - **RFC 4180 读取**：引号内逗号、引号内换行（单元格可放多行备注）、连续引号表示字面引号、
    CRLF/LF/裸 CR 混用、UTF-8 BOM 自动剥离；**严格 UTF-8 解码**（非法字节报 `FILE_NOT_UTF8`，
    不用 U+FFFD 静默替换掩盖「文件编码不对」这一真实病因）。
  - **资源上限 `CsvLimits`**（默认 2 MiB / 1 万记录 / 256 列）：字节、记录数、列数任一超限
    立即抛 `CsvLimitExceededException`，**绝不截断后返回部分结果**（禁静默截断）。记录数上限按
    「扫描到的全部记录」计（含语法错误行），否则「一万行全错」仍会打满内存。
    `CsvUtils` 的业务配额口径不变：`CsvLimits` 只是机制兜底，业务配额仍由业务层用更小值覆盖。
  - **逐行错误 `CsvRowError` + `CsvErrorCode`**：行号（物理行号，跨行字段后仍指向真实起始行）+ 稳定错误码
    可聚合为导入报告；非法引号形态（未闭合 / 字段中部出现引号 / 引号段后有多余字符）**显式报错**，
    不按字面量静默吞掉。列数以首条合法记录（通常表头）为基准，不齐记 `COLUMN_COUNT_MISMATCH`。
  - **两个入口**：`parse` 返回「成功记录 + 逐行错误」（能导入的先导入），`read` 要求全对（否则抛
    `CsvParseException` 并带全部行级明细）。`CsvUtils` 增加 `parse`/`parseText` 委托，实现只有一份。
  - **写读对拍（round-trip）**：`CsvUtils.toCsv` / `write` 写出的内容能被 `CsvReader` 原样读回；
    唯一单向变换是公式注入中和（危险首字符加 `'` 前缀，安全优先、有意为之），测试逐单元格钉住。
- **`BaseEnum` 三处集成：JSON / MyBatis / Web**（#102）。
  `cn.ypbin.starter.core.enums.BaseEnum` 此前全仓**零引用**——接口注释写着「`value` 用于存储/传输」，
  但没有任何机制兑现它，业务只能各自写 `@JsonValue`、`typeHandler`、手工转换。本次三处落地，
  **均默认开启、可用配置关闭、均不影响未实现该接口的枚举**（各配回归用例）：
  - **`ypbin-starter-json`：`BaseEnumModule`**。自定义 `JacksonModule` 实现枚举序列化/反序列化钩子
    （`SimpleModule#addSerializer(Class,…)` 对枚举子类不生效，故不用它）。序列化输出 `getValue()`；
    反序列化接受数字/字符串/布尔并按 `value` 匹配，未知值**显式失败并列出可选值**（不返回 null、
    不取第一个常量）。**三条让位原则**：不碰非 `BaseEnum` 枚举、跳过 `@JsonValue` 标注的枚举、
    跳过 `@JsonFormat(shape=POJO/OBJECT)` 的枚举——保证既有枚举的对外 JSON 一个字节不变。
    开关 `ypbin.json.base-enum.enabled`（默认 true）。
  - **`ypbin-starter-data`：`BaseEnumTypeHandler`**。按 `value` 落库、按 `value` 回填，取代默认
    `EnumTypeHandler`（存 `name()`）与 `EnumOrdinalTypeHandler`（存序号，改枚举顺序即数据错位）。
    注册走 **MyBatis-Plus `ConfigurationCustomizer` + 按具体枚举类型逐个注册**：接口级注册
    （`register(BaseEnum.class, handlerClass)`）对实体字段声明的具体枚举**不命中**，
    而改默认枚举处理器会连带影响未实现 `BaseEnum` 的既有枚举（静态全局语义），故都不采用。
    候选枚举由 `BaseEnumScanner` 扫描（默认 `cn.ypbin`，可配 `ypbin.data.base-enum.scan-packages`）——
    MyBatis 的注册表无法按接口自动匹配。库中值与枚举定义不一致时**显式抛异常**，不静默返回 null。
    开关 `ypbin.data.base-enum.enabled`（默认 true）。H2 端到端验证 value → 库 → 枚举往返。
  - **`ypbin-starter-web`：`BaseEnumConverterFactory`**。让 `?status=1` 直接绑定到枚举（Spring 默认
    `StringToEnumConverterFactory` 只认常量名，前端按契约传 value 会 400）。实现
    `ConditionalConverter` 是**必需而非优化**：`ConvertersForPair` 用 `addFirst` 插入并按逆序匹配，
    本工厂晚于内置工厂注册，若不限定目标类型就会抢走**所有**枚举（含非 `BaseEnum`）的绑定、破坏既有行为。
    空串/纯空白绑定为 null（前端「清空筛选」），未知值抛 `IllegalArgumentException` → 400。
    开关 `ypbin.web.base-enum.enabled`（默认 true）。
  - **宿主侧迁移不在本次范围**：admin/iot 仓库的 `@Value` → `@ConfigurationProperties` 改造、
    既有业务枚举改为实现 `BaseEnum`、以及 iot `deviceimport` 迁移到 starter 能力，均属业务仓变更，
    由各自任务跟进；本仓只保证 starter 侧 API 足以覆盖该能力。
- **`ypbin-starter-cloud-core`：下游服务默认属性注入 `DownstreamDefaultsEnvironmentPostProcessor`**（#103）。
  微服务下游服务（无 Sa-Token 会话、身份来自网关注入头）需要在每个宿主重复抄同一段配置，漏抄的后果
  不显眼但都很严重。本后处理器以**最低优先级**注入默认值，且**只默认注入方向安全（fail-closed）的项**：
  - **`ypbin.tenant.fail-on-missing-tenant=true`（默认注入）**：它把「无租户上下文」从「可能放行查询」
    收紧为「明确失败」，避免跨租户数据泄露，方向安全，故默认注入。
  - **`ypbin.security.interceptor=false`（默认不注入，需显式 opt-in）**：该项是**关闭**全局登录拦截
    （不再执行 `StpUtil.checkLogin()`），默认注入等于默认放宽安全面，违反 fail-closed。
    更关键的是**「下游服务」没有可靠自动判据**：`ypbin-auth` 这类既有服务依赖 `cloud-core`，
    但有真实用户会话，且 admin/iot 两仓的 `deploy/nacos/ypbin-auth.yaml` **都没有配**该项——
    若默认注入 `false`，升级后 auth 的 `/user/info`、`/codes`、`/menu/all`、`/check`、`/social/*`
    等未标注 `@SaCheckLogin` 的端点会**静默失去全局登录校验**，属升级即引入的越权风险
    （#103 验收标准 4「不得改变既有部署行为」）。故改为**显式 opt-in**：宿主声明
    `ypbin.downstream.security-interceptor-disabled=true`（默认 false）后才注入
    `ypbin.security.interceptor=false`；即便启用，注解鉴权 `annotation-check` 仍默认开启。
  - 业务显式配置**逐项优先**（逐 key 判断 `containsProperty`，只覆盖一项时另一项仍取默认）。
  - **`ypbin.cloud.feign.trusted-source-token` 刻意不提供任何默认值**：那是真实凭据，默认值意味着所有宿主
    共享同一把密钥且密钥进入仓库，等同没有校验（测试显式断言该键不出现在注入的属性源中）。
  - 配置键字面量全部抽为 `public static final` 常量（`ENABLED_PROPERTY` /
    `SECURITY_INTERCEPTOR_DISABLED_OPT_IN` / `SECURITY_INTERCEPTOR_PROPERTY` /
    `TENANT_FAIL_ON_MISSING_PROPERTY`），避免魔法值与测试硬编码漂移。
  - 总开关 `ypbin.downstream.defaults-enabled`（默认 true）。
  **注册方式说明**：`EnvironmentPostProcessor` 在自动配置阶段之前就要参与 `@ConditionalOnProperty` /
  配置绑定判断，只能用 `EnvironmentPostProcessor`；而它**没有** `AutoConfiguration.imports` 之外的
  注册途径，因此本类按 Boot 官方要求注册在 `META-INF/spring.factories` 的
  `org.springframework.boot.EnvironmentPostProcessor` 键下。这**不违反**本仓「禁止用 `spring.factories`
  注册自动配置」的约定——该约定针对 `@AutoConfiguration` 类，`EnvironmentPostProcessor` 是唯一的例外，
  且有 `SourceConventionTest`（源码级注册校验）复核。
- **`ypbin-starter-extension-datapermission`：数据范围算法上收（#107，纯新增、不改既有 SPI 签名）**。
  模块此前「只有机制、没有算法」（只负责把 SQL 片段并进 `WHERE`，片段怎么算完全交给宿主）。现新增：
  - `DataScopeCalculator`：纯逻辑（零 IO、零 Spring）的数据范围算法。`ScopeType` 枚举（与
    `sys_role.data_scope` 的 1/2/3/4/5 对应，`fromCode` 解析，脏值 → `UNKNOWN`）、`RoleScope` 输入值对象、
    `ResolvedScope` 输出值对象（不可变，`denyAll()` / `isEmpty()`）、`resolve`（**多角色取并集/最大范围**，
    `DEPT_AND_CHILD`/`CUSTOM` 含部门树后代，未知 code 不贡献，无角色 ⇒ 拒绝全部，
    部门范围角色 + 用户无部门 ⇒ 拒绝全部）、`collectDescendants`（**迭代 + 已访问集合**，部门成环不栈溢出）、
    `toSql`（片段拼装；不可见时 `null` 表示不限，空范围返回 `id = -1`）。
  - `AbstractDataScopeHandler`：`DataScopeHandler` 的抽象骨架，把重入防护（`ThreadLocal`）、超管短路、
    拒绝全部、写路径 `isDeptWithinScope`、读路径编排全部收进基类，业务只实现 5 个抽象方法
    （`currentUserId` / `currentUserDeptId` / `isSuperAdmin` / `loadRoleScopes` / `loadDeptChildren`）。
  - `DataScopeHandler#getDataScopeSql` 补 `@Nullable` 标注（**仅空值语义注解，签名与行为不变**，
    与接口 Javadoc 早已声明的「无限制时返回 null」对齐）。
- **`ypbin-starter-core`：`TreeUtils` 函数式建树重载（#106①）**：
  `build(flat, idFn, parentIdFn, childrenSetter[, rootParentId])` 让字段名与 `TreeNode` 不一致的宿主
  （如实体用 `pid`）无需适配方法即可 O(n) 建树；内部**复用同一份实现**，不存在第二套算法。
- **`ypbin-starter-core`：`TreeUtils.getDescendantIds` 补环防护（#107 验收 3）**：改为迭代 + 已访问集合，
  对合法树行为不变；成环数据（A→B→A，业务校验只拒绝「父是自己」时仍可能造出）从 `StackOverflowError`
  变成返回已访问子集。
- **`ypbin-starter-tools`：`WarnThrottled`（#106②，`cn.ypbin.starter.tools.warn`）**：按最小间隔节流的 WARN
  输出器（线程安全、无 Spring 依赖），`tryWarn` 返回是否真的打了日志，`suppressedCount()` 返回被抑制条数；
  可注入 `Clock` 使「跨间隔」可确定性测试。收敛宿主机里「同一 key 告警按间隔打」的同构复制。
- **`ypbin-starter-core`：指标命名约定 `MetricNames` / `MetricsSupport`（#106③）**：统一前缀 `ypbin`、
  统一标签键 `type`/`result`/`level`/`module`，`MetricsSupport` 自动补 `module` 标签并按 key 排序保证
  标签顺序稳定；非法名称段/标签一律**拒绝**而不是静默清洗。`docs/MODULES.md` 新增「指标命名约定」一节
  （含「改名必须同步看板」纪律）。**不强制存量指标改名**（改名属对外契约破坏，需单独评估）。


## [4.0.0] - 2026-10-17

> 本版本为**主版本升级（`3.9.1` → `4.0.0`）**：新能力向后兼容，但包含三处经授权的公开 API
> 不兼容变更（见下方「破坏性变更」，升级前请逐条核对迁移动作）。合入前已由独立子代理逐项验收；
> 两处顺序缺陷均经变异证伪。

### ⚠️ 破坏性变更

> 下列不兼容变更是 **`3.9.1` → `4.0.0` 主版本升级的原因**（经用户明确授权「任何修改不需要考虑兼容旧的，
> 以完美为准」）。升级前请按各条「迁移」核对。已用 japicmp 0.23.1 对已发布基线 `3.9.1` 复核：37 个可发布
> 模块中 **3 个存在不兼容项**（cache / messaging / tools），其余 34 个 API 向后兼容。

- **`ypbin-starter-tools`：`DistributedLockAspect` 构造器 1 参 → 2 参**（新增自动续期能力，#93 遗留诉求）。
  旧 `DistributedLockAspect(LockService)` 与 `ToolsAutoConfiguration#distributedLockAspect(LockService)`
  Bean 方法一并移除，改为 `(LockService, LockRenewalScheduler)`；自动装配已提供
  `ScheduledLockRenewalScheduler`，且 `autoRenew` 默认关闭 ⇒ **不开启续期的宿主运行行为不变**。
  - **迁移**：勿手工 `new DistributedLockAspect(lockService)`；自定义该 Bean 时额外注入
    `LockRenewalScheduler`（或直接使用自动装配的默认 Bean）。
- **`ypbin-starter-tools`：`LockService` 新增抽象方法 `renew(String key, String owner, Duration ttl)`**
  （原子续期：仅 owner 匹配才延长 TTL，绝不重建已失效锁）。
  - **迁移**：第三方 `LockService` 实现须补实现 `renew`。内置 `InMemoryLockService`/`RedisLockService`
    已实现；自定义实现若不支持续期可返回 `false`（开启 `autoRenew` 时会按「续期失败」记 WARN 并停止
    续期，不会假装仍持锁），仅在存储不可用时才应抛异常。
- **`ypbin-starter-messaging`：`SseFanoutSubscriber` 3 参构造器 → 2 参**（订阅侧不再持有独立 codec）。
  旧 `SseFanoutSubscriber(manager, instanceId, codec)` 移除；codec 统一取 `SseEmitterManager#getCodec()`，
  从结构上保证发布侧/订阅侧 codecId 一致（宿主自定义管理器时也不会整批丢帧）。
  - **迁移**：改为 `new SseFanoutSubscriber(manager, instanceId)`；自定义 codec 请注册
    `SseFanoutCodec` Bean，或在构造 `SseEmitterManager` 时注入。
- **`ypbin-starter-messaging`：`SseEmitterManager#getCodec()` 改为 `final`**。
  - **迁移**：若此前覆写该方法，请改为构造期注入 codec（4 参构造器）——「发布与订阅同源」是必须由单一
    终态字段承载的不变量，覆写会重新引入 codecId 不一致的静默失效。
- **`ypbin-starter-cache`：`MultiLevelCacheAutoConfiguration#cacheService(...)` 签名变更**
  （新增 `ObjectProvider<CacheMetricsRecorder>` 参数，用于多级缓存指标埋点）。
  - **迁移**：宿主若覆盖该 `@Bean`，签名需同步（多一个 `ObjectProvider<CacheMetricsRecorder>`）；
    更推荐直接自定义 `MultiLevelCacheService` Bean（`@ConditionalOnMissingBean` 会让默认实现退让）。
    未引入 micrometer、未注册 `MeterRegistry` 时埋点为零开销 `NOOP`，行为与旧版一致。

### 新增

- **`ypbin-starter-messaging`：`Flux<String>` → `SseEmitter` 流式桥接 `SseStreamBridge`**（含 `SseStreamOptions`）。
  把「大模型逐 token 回调」一类 Reactor 流转成浏览器可直接消费的 SSE 响应：每 token 立即发送不缓冲、
  完成即 `complete()`、**出错先发 `error` 事件帧再 complete** 且 `log.error` 带完整堆栈、
  **客户端断开/超时/完成三条路径都 dispose 上游订阅**（防 Reactor 流泄漏）、错误文案与事件名可定制，
  并附 `errorEmitter(String)` / `rootMessage(Throwable)` 两个等价工具。
  上下文传播经 micrometer `ContextRegistry` 通用快照实现（**不引用 tenant 类型**，L1 不依赖 L2）；
  缺 `context-propagation` 时静默退化为「不传播且不报错」。默认发裸 `data:` 帧以**逐字节兼容**既有线上协议。
  `reactor-core`、`context-propagation` 均为 `<optional>`，不向宿主强推。
- **`ypbin-starter-excel`：CSV 导出工具 `CsvUtils`**（UTF-8 BOM + RFC 4180 转义 + 公式注入中和）。
  与 IoT 既有实现逐条行为等价（含「负数 `-1` 也被中和」这一安全优先口径），并新增导出到 `HttpServletResponse`。
  同时抽出**包私有** `DownloadResponses` 作为下载响应头（`Content-Type`/charset/RFC 5987 文件名）的模块内唯一实现，
  由 `ExcelUtils`（改为委派，**零行为漂移**，独立验收逐字节比对 22 项全等）与 `CsvUtils` 共用，消除两处漂移风险。
  **业务配额（如单次导出行数上限）有意不上收**，仍由业务层定义。
- **`ypbin-starter-security`：内部调用凭证守卫 `cn.ypbin.starter.security.internal`**（消除 system/iot 两份逐字重复实现）。
  单一定义点 `InternalTokenVerifier` 承载安全不变量：**fail-closed**（凭证未配置即拒绝）、
  **常量时间比较 `MessageDigest.isEqual`**、日志不含呈递凭证值、响应体不含任何输入值。
  **两种拒绝语义并存且按路径配置**：`envelope-path-patterns`（默认 `/internal/**`）→ 抛业务异常走全局处理器
  （HTTP 200 + `R.code=401`，浏览器/网关口径）；`raw401-path-patterns`（默认空）→ 写**原始 401**
  （EMQX 等只看状态码的对端口径，避免 200 被判投递成功而**静默丢数据**）。
  **默认关闭**（`guard-enabled=false`），升级不改变既有宿主行为。
  ⚠️ 业务侧切换时若漏配 `raw401-path-patterns`，该路径会**退化为 ENVELOPE（HTTP 200）** ⇒ EMQX 侧静默丢数据
  （独立验收实测：漏配 ≠ 无校验，而是形态变化）；若两条路径清单都为空则放行并打 WARN，非静默失效。

#### 2026-10-17 issue 批量修复（#82 ~ #95）：新增能力

- **`ypbin-starter-core`：Starter 启动自省清单 `StarterStartupSummary`**（开关 `ypbin.core.diagnostics.startup-summary-enabled`，
  默认开启）。应用就绪时从 Boot `ConditionEvaluationReport` 取「条件全匹配」的 ypbin 自动配置并按模块聚合成**一行** INFO
  （如 `Activated: cache(2), core(1), security(6)`）；取条件报告而非扫描 classpath，能直接暴露「引了但没装配」这类静默失效。
  任何异常只记 WARN 且不阻断启动。
- **`ypbin-starter-license`：授权健康指示器 + 启动失败诊断器**。`LicenseHealthIndicator` 暴露授权状态与**证书剩余自然日数**
  （`remainingDays` / `graceRemainingDays`，宽限期对外 UP 但 details 标 `GRACE`，`licenseLoaded=false` 表示无授权启动），
  不输出任何密钥/指纹；`LicenseStartupFailureAnalyzer` 把启动期 `LicenseException` 转成官方风格 Description + Action
  （按错误码给出具体配置项），经 `META-INF/spring.factories` 注册。Health API 依赖为 optional（Boot 4 起位于 `spring-boot-health`）。
- **`ypbin-starter-cache`：多级缓存运行时指标（Micrometer，可选依赖）**。指标名属对外契约：
  `ypbin.cache.requests{cache,level=l1|l2,result=hit|miss}`、`ypbin.cache.null.sentinel.hits{cache}`（防穿透阻断）、
  `ypbin.cache.loads{cache}`；未引入 micrometer 或宿主未注册 `MeterRegistry` 时装配零开销空实现（`CacheMetricsRecorder.NOOP`）。
  Micrometer 字节码隔离在 `MicrometerCacheMetrics`，自动配置用 `ObjectProvider` 弱依赖取值（避免 `@ConditionalOnBean` 顺序陷阱）。
- **`ypbin-starter-excel`：CSV 流式导出**。新增 `write(OutputStream, headers, Iterable rows)` 与
  `export(HttpServletResponse, fileName, headers, Iterable rows)`：逐行写出并 flush，堆内存不随行数增长；
  与 `toCsv` **逐字节一致**（BOM / CRLF / 公式注入中和 / RFC 4180）。
- **`ypbin-starter-tools`：`@DistributedLock` 支持同线程同 key 重入**。`ThreadLocal` 记录 owner 与重入深度，内层直接进入
  临界区、仅最外层 `unlock` 并清理 ThreadLocal（防线程池复用残留），重入键 = 解析后的锁键（含 SpEL）。**TTL 语义不变**
  ——续期仍由 `LeaseLockGuard` 租约锁承担；经核实，把看门狗接到该切面会与租约续期共用单线程调度器并改写既定契约，故不实施。
- **`ypbin-starter-async`：虚拟线程模式优雅停机**。`await-termination=true` 时接
  `SimpleAsyncTaskExecutor#setTaskTerminationTimeout(awaitTerminationSeconds × 1000)`（该方法单位为毫秒且仅 >0 生效），
  `false` 时 `setCancelRemainingTasksOnClose(true)` 对齐平台线程池的 `shutdownNow()`。
- **`ypbin-starter-ai`：向量库顺序覆盖面补齐（同类第 7 例防护）**。`AiRagAutoConfiguration` 的 `@AutoConfigureAfter(name=...)`
  由 2 个扩到 **20 个** Spring AI 官方向量库自动配置（azure/bedrock-knowledgebase/cassandra/chroma/couchbase/elasticsearch/
  gemfire/mariadb/milvus/mongodb-atlas/neo4j/opensearch/oracle/pgvector/pinecone/qdrant/redis/s3/typesense/weaviate），
  每个 FQCN 均由 Maven Central 构件（`spring-ai-autoconfigure-vector-store-*:2.0.1`）的 `AutoConfiguration.imports` + `javap`
  一手取证；顺序门禁 `AutoConfigurationOrderingTest` 同步登记同一份清单（变异证伪：删一行即精确指名缺失）。

#### 2026-10-17 issue 批量处理（#96 ~ #98）：微服务内部调用闭环 / SSE 结构化载荷 / 租户来源下沉

- **`ypbin-starter-cloud-gateway`：内部端点路径阻断 `InternalPathBlockGlobalFilter`**（#96）。
  默认拦截「任意层级前缀 + `/internal/` 分段」的网关入站请求并**直接返回 404**（不转发、不回显路径、不暴露内网端点
  存在性）。配置 `ypbin.gateway.internal-path-block.enabled`（默认 **true**，可关）、`path-patterns`（默认
  `["/**/internal/**"]`：以 `/**` + 斜杠开头表示任意层级前缀且含顶层；PathPattern 只允许一个 `**`，其余含两个 `**`
  的写法启动即失败）、`not-found-status`（默认 404，允许 100–599）。**内部调用应直连、不经网关**；若有经网关访问
  内部端点的调用链，需显式关闭或收窄模式。
  **独立验收补漏（两个真实绕过，已被变异证伪钉住）**：① 编码分隔符——`PathContainer` 只在真实 `/` 处分段，
  `/iot/internal%5Ckeys` 不会被命中而被直接转发，而 Tomcat 默认把 `\` 当分隔符解码 ⇒ 下游直达 `/internal/keys`；
  现用原始路径把 `%2F`/`%5C` 归一化后再判一次（只用于判定，不命中仍按原路径转发）。② 大小写——`/iot/INTERNAL/x`
  换个大小写即可绕过（PathPattern 字面量默认大小写敏感），现置 `PathPatternParser#setCaseSensitive(false)`。
- **`ypbin-starter-cloud-core`：Feign 自动携带内部调用凭证**（#96，与 security 的内部端点守卫配套）。
  新增 `ypbin.cloud.feign.internal-token`（空=不注入）与 `internal-token-header`（默认 `X-Internal-Token`，与守卫侧
  逐字一致）。此前下游开启守卫后，Feign 调 `/internal/**` 会 401（头既不在透传白名单、入站也未必有）。该值是**真实
  凭据**：代码侧不进日志/异常/`toString`、不覆盖模板已设同名头；但 Feign 自身 `logger-level=headers/full` 会打印全部
  请求头，建议保持 `none`/`basic`。⚠️ **actuator 暴露面**：`/actuator/configprops` 会列出该项的值；Boot 4.1.1 的
  `management.endpoint.configprops.show-values` 默认 `never`（不显示任何配置值），只有宿主显式改为 `always`/
  `when-authorized` 且未注册相应的 `SanitizingFunction` 时才可见——仍建议限制 actuator 端点暴露范围或用配置中心密文。
  **装配条件**：拦截器只要求 classpath 存在 Servlet API（`@ConditionalOnClass(HttpServletRequest.class)`），
  `web-application-type=none` 的纯后台应用同样携带该凭证（此限制已在下方「完美化收尾」中移除，无需自行注册拦截器）。
- **`ypbin-starter-messaging`：`JacksonSseFanoutCodec`（结构化载荷跨实例扇出）**（#97）。
  协议 id `json-v1`：标量（null/布尔/数字/字符串/字符/枚举）**完全委托** `TextSseFanoutCodec` 的文本协议（保证投递
  形态不变），结构化对象走 `j<JSON 文本>`，对端还原为规范 JSON 文本投递；不可序列化载荷仍返回 empty（发布方 WARN +
  只投本实例，不 toString 成垃圾帧）。classpath 有 Jackson 且容器有 `ObjectMapper` 时自动装配并替代 Text 兜底
  （`spring-boot-jackson` 为 optional）；宿主自定义 `SseFanoutCodec` 始终优先。
  **独立验收补漏（两道防线）**：`encode` 原只捕获 `JacksonException`，而载荷自身抛出的运行时异常（典型：懒加载集合在
  session 关闭后 `iterator()`/`entrySet()` 抛 `LazyInitializationException`）会原样逃逸 ⇒ 已改为捕获 `Exception`
  并收敛为「不支持」。同时 `SseEmitterManager.publishFanout` 把 `codec.encode(...)` 也移入 try/catch（自定义 codec
  抛异常时记 WARN + 完整堆栈、只投本实例），任何编码器缺陷都不会反向抛回业务发布线程。
  ⚠️ **滚动升级**：混版本窗口内 codecId 不一致会导致跨实例扇出**双向全部失效**（含标量）——建议整批升级，或滚动期
  显式注册 `TextSseFanoutCodec` Bean 钉住 `text-v1`。载荷以 JSON 明文进 Redis Pub/Sub，敏感字段需业务侧先脱敏。
- **`ypbin-starter-extension-tenant`：`IdentityTenantProvider`（微服务租户来源下沉）**（#98）。
  下游服务直接从网关/身份层注入的 `IdentityContext.getTenantId()` 取租户，业务工程无需再写 100% 重复的胶水
  Provider（更不该违规注册进业务工程的 `AutoConfiguration.imports`）。生效条件：`ypbin.tenant.enabled=true`
  （与租户功能同一总开关，默认关闭；关闭时**零** `TenantProvider` Bean）+ classpath 存在 security（optional）；
  经 `@AutoConfigureBefore(TenantAutoConfiguration.class)` 让默认空租户 provider 正确退让；业务自定义
  `TenantProvider` 始终优先，`TenantContext` 已写入的租户优先于本 provider。
- 与既有能力的边界（**不重复实现**）：#96 的「服务侧内部端点自动守卫」已由 `ypbin-starter-security` 的
  `InternalTokenGuardAutoConfiguration`（`ypbin.security.internal-token.*`）提供，本次只补网关侧与调用侧携带；
  #98 的「CSV 防公式注入导出」在后续完美化收尾中已**下沉到 tools**（见下段），成为唯一实现。

#### 2026-10-17 完美化收尾（按用户授权：不考虑向后兼容，以最佳工程形态为准）

- **`ypbin-starter-tools`：`@DistributedLock` 自动续期**（此前 #93 遗留诉求的干净形态）。新增
  `autoRenew`（默认关）与 `renewIntervalSeconds`（0 = `max(1, ttl/3)`；显式值必须**严格小于** `ttl`，
  `ttl<=0`/负间隔/不小于 ttl 均在首次调用时 fail-fast）；续期由**独立单线程守护调度器**
  `ScheduledLockRenewalScheduler` 承担（不复用租约看门狗，避免互相挤占；应用关闭时 `DisposableBean`
  停止）；存储层新增原子续期 `LockService#renew` + `lock_renew.lua`（`GET==owner` 才 `PEXPIRE`，
  绝不续他人的锁、不重建已失效锁）；只有最外层持锁注册续期，方法正常/异常退出均注销；若调度器在返回
  注册句柄**之前**就已跑到点且续期失败，切面在拿到句柄后会补一次注销（不残留重复任务）；**续期失败不假装
  持锁**（WARN + 完整堆栈 + 停止续期）。`DistributedLockAspect` 构造器改为
  `(LockService, LockRenewalScheduler)`。
- **`ypbin-starter-tools`：CSV 导出与下载响应工具下沉**（#98 第 2 点的最终形态）。`CsvUtils`（含流式）
  与 `DownloadResponses` 移入 `cn.ypbin.starter.tools.csv` / `...tools.web`，成为**唯一实现**；
  `ypbin-starter-excel` 删除本地 `CsvUtils` 并复用 tools 的下载响应头实现（`ExcelUtils` 同步）。
- **`ypbin-starter-tools`：Lua 脚本真实 Redis 集成测试**（此前 #92 的验证强度缺口）。新增
  `RateLimiterLuaRedisIT`（5 项）与 `LockLuaRedisIT`（6 项），复用 `ypbin-starter-test` 的
  `RedisIntegrationTestSupport` + Testcontainers（redis:7-alpine；Docker 不可用时显式跳过）；覆盖
  TTL==-1 兜底自愈、并发计数原子性、释放/续期的 owner 归属校验。
- **`ypbin-starter-messaging`：SSE 扇出健壮性闭环**。① 编码端对 `NaN`/`±Infinity` 等无法用十进制表达的
  数字**返回不支持**（判据是「产出的帧一定能被 decode 还原」，结构性保证），不再产出无法解码的帧；
  ② 解码端对无法解析的 `d<文本>` **不抛异常**（保留原文，与未知标签同策略）；③ 订阅端对单帧处理
  `catch (Exception)`（保留中断语义）——坏帧只记 WARN 并丢弃，不影响后续帧与订阅线程；WARN 里的频道名与
  body 均按空安全取值（`getChannel()`/`getBody()` 为 null 时退化为占位符），坏帧的「记录」本身不会变成
  从 catch 块逃逸的 NPE；④ `SseFanoutSubscriber` 的 codec 改为**结构上取自同一管理者**（自定义
  `SseEmitterManager` 也不会出现发布/订阅 codecId 不一致）；⑤ 双实例 E2E 改为经容器装配，端到端钉住
  「订阅者跟随管理器 codec」这条接线（生产 `sseEmitterManager` 自身的 codec 选择由装配单测覆盖，不把
  E2E 的保护面说过头）。
- **`ypbin-starter-messaging`：SSE 跨实例扇出真实 Redis 集成测试**（此前只有内存频道模拟传输）。
  新增 `SseFanoutRedisIT`：两个「实例」均经 `SseAutoConfiguration` 真实装配（各自的
  `RedisMessageListenerContainer` + `RedisSseFanoutPublisher` + 同一真实 Redis），验证「A 实例推送 →
  B 实例连接收到」与「自广播回环被丢弃（A 的本地连接恰好 1 条，出现 2 条即回环去重失效）」；并断言
  发布器为 Redis 实现、频道名取配置值、两实例的扇出标识互不相同，排除「静默退化为单实例」的假通过。
  复用 `ypbin-starter-test` 的 Testcontainers 基座（redis:7-alpine；Docker 不可用时显式跳过）。
- **`ypbin-starter-cache`：指标标签可区分实例 + 埋点不影响主流程**。新增
  `ypbin.cache.multi-level.metrics-cache-name`（默认 `multi-level`；多实例建议配 `${HOSTNAME}`；空白值
  启动失败）；新增 `SafeCacheMetricsRecorder` 包装——宿主自定义 recorder 抛 `RuntimeException` 时记
  ERROR（含完整堆栈）并吞掉该异常，**缓存调用语义不变**（`Error` 仍原样抛出）。
- **`ypbin-starter-async`：批量 API 补超时语义**。新增 `supplyAll` / `mapAll` / `runAll` / `joinAll` 的
  `Duration` 重载：超时即抛出并取消未完成 future（Javadoc 如实说明 `CompletableFuture.cancel`
  **不中断**在途线程）；既有「无超时」方法保留并补 Javadoc 警示（永久阻塞风险）。
- **`ypbin-starter-cloud-gateway`：404 响应彻底统一**。抽出 `GatewayResponseSupport.NOT_FOUND_MESSAGE`
  （`接口不存在`）与统一信封工厂，`GatewayExceptionHandler` 的未知路由（沿用既有 **HTTP 200 + `code=404`**
  约定）与 `InternalPathBlockGlobalFilter` 的内部路径拒绝（**HTTP 404**，为 issue #96 的明确要求）**响应体
  逐字段一致**，仅动态 `timestamp` 各自取本次请求时刻；补 `enabled` 默认值的行为断言。⚠️ 状态码差异是
  刻意的：不要把未知路由也改成 404（会破坏既有契约），也不要把内部阻断改成 200（会违背 #96 要求）。
- **`ypbin-starter-cloud-core`：Feign 内部凭证在非 Web 应用也可用**。装配条件由
  `@ConditionalOnWebApplication(SERVLET)` 放宽为 `@ConditionalOnClass(HttpServletRequest.class)`
  ⇒ 纯后台/定时任务应用（`web-application-type=none`）的 Feign 调用同样携带内部凭证；无请求上下文时
  身份头透传自然跳过，需要 SERVLET 语义的其它配置类保持不变。
- **全仓治理（不改变任何配置值/行为）**：61 处 `@ConditionalOnProperty` 裸写前缀统一为 `PREFIX` 常量
  （新增 15 个常量，挂最贴近的属性类或自动配置类；全仓字面量前缀归零）；日志堆栈治理——4 处非预期异常
  补 Throwable（`CaptchaService`、`GatewayExceptionHandler` 的 401/403/400 分支、`HttpRemoteVerifyProvider`
  的 2 个分支）、5 处刻意降噪点补「为何不记堆栈」的注释，并新增 7 个日志断言用例（`ThrowableProxy` 级），
  确立「客户端/预期异常只记 message、服务端/未预期异常记全堆栈」的口径。
- **工具链**：`export-config-metadata.mjs` 支持解析 `PREFIX` 常量引用（否则纯开关类配置键会从配置参考
  静默消失）与**文档锚点**（`docs/MODULES.md` 的 32 处引用由固定行号改为锚点实时解析，文档编辑不再导致
  行号漂移；锚点无法唯一解析时 `--check` 直接失败）。新增配置键后元数据已重新生成。

### 修复

- 🔴 **`AiRagAutoConfiguration` 的 `@ConditionalOnBean(VectorStore.class)` 恒假**（2026-10-15 v3.9.1 同类**第 5 例**，静默失效）。
  第三方向量库自动配置（`RedisVectorStoreAutoConfiguration` / `PgVectorStoreAutoConfiguration`）提供 `VectorStore`
  但**无**与本类的顺序声明，而 `cn.ypbin.starter.ai.*` 在 Boot 排序中早于 `org.springframework.ai.*`
  ⇒ 条件恒假 ⇒ **`AiRagService` 整块静默不装配、RAG/知识库检索静默不可用且无任何报错**。
  修复：补 `@AutoConfigureAfter(name = {...})`（用 `name` 因两个 starter 均为 `optional`，不触发类加载）。
  已由运行时用例（真实 `AutoConfigurations`）+ 变异证伪钉住。仓内 `AiVectorStoreAutoConfiguration` 的
  `@AutoConfigureBefore` 未被削弱，两条提供路径分别验证。
- 🔴 **`AiChatAutoConfiguration` 的 `@ConditionalOnBean(ChatModel/ChatMemory)` 恒假**（同类**第 6 例**）。
  第三方模型/记忆自动配置（`OpenAiChatAutoConfiguration` / `DeepSeekChatAutoConfiguration` /
  `OllamaChatAutoConfiguration` / `ChatMemoryAutoConfiguration`，四者类级 `@AutoConfigure{After,Before}` 出现次数均为 0）
  提供 `ChatModel`/`ChatMemory`，而 `cn.ypbin.starter.ai.*` 排序在前 ⇒ **`ChatClient` 静默不装配；
  第三方 chat-memory 在场时 `AiChatService` 亦整块消失**（无任何报错）。
  修复：`@AutoConfigureAfter` 追加四个第三方提供者 FQCN 的 `name={...}`，既有 `value=AiMemoryAutoConfiguration.class` 原样保留。
  下游 `ypbin-iot` 因走 `AiModelConfigResolver` 动态构建路径而长期未暴露（`ObjectProvider` 弱依赖掩盖）。
- 🔴 **`NacosRouteAutoConfiguration` 的 `@ConditionalOnBean({RouteDefinitionLocator, RouteDefinitionWriter})` 恒假**（同类缺陷）。
  这两个类型的 Bean 由 Spring Cloud Gateway 的 `org.springframework.cloud.gateway.config.GatewayAutoConfiguration`
  注册（`inMemoryRouteDefinitionRepository()` 返回的 `InMemoryRouteDefinitionRepository` 实现
  `RouteDefinitionRepository extends RouteDefinitionLocator, RouteDefinitionWriter`），而本类原本**无任何顺序声明**
  ⇒ 宿主设了 `ypbin.gateway.route.nacos.enabled=true` 时 **`NacosRouteInitializer` 整块不装配、Nacos 动态路由静默不生效**。
  修复：补 `@AutoConfigureAfter(GatewayAutoConfiguration)`；并做变异证伪（删注解 ⇒ 门禁转红并指名修法）。

#### 2026-10-17 issue 批量修复（#82 ~ #95）

- 🔴 **`ypbin-starter-sign`：JSON 请求体解析异常未 fail-closed ⇒ 签名降级绕过**（#82）。`SignChecker#mergeJsonBody`
  在 `Content-Type: application/json` 且请求体非空但解析失败时只记 WARN 后**继续按 Query 参数验签**，而下游容错解析
  仍可能读出字段 ⇒ 「签名覆盖的字段集合」与「业务实际读取的内容」脱钩。修复：解析失败即判验签失败
  （`JSON 请求体格式非法`，且在占用 nonce 之前返回）；空请求体保持放行（两侧都读不到 body，无降级空间）。
  **JSON 判定口径与 Spring MVC 默认 Jackson 转换器一致**：`application/json` **与 `application/*+json`**
  （如 `application/vnd.api+json`、`application/merge-patch+json`）都参与签名——只认字面量 `application/json`
  时，攻击者改一个 Content-Type 头即可让 body 里的未签名字段绕过签名（业务侧 `@RequestBody` 仍读得到）；
  大小写判定显式用 `Locale.ROOT`（防 tr-TR 下 `I→ı` 使判定失效）。
  新增 4 条回归用例（畸形体拒绝 / 未签名字段拒绝 / 合法体通过 / 空体通过）。
- 🔴 **`ypbin-starter-security`：`raw401-path-patterns` 按 Spring 习惯配 `/**` 导致 RAW_401 过滤器静默失效**（#89，EMQX 静默丢数据）。
  Servlet 规范（12.2）只承认 `/*` 与 `*.ext` 两种通配映射，`/internal/mqtt/**` 会被容器当作**精确字面量**匹配
  ⇒ 请求完全跳过过滤器、退化为 HTTP 200 ⇒ EMQX 判为投递成功，报文既不重试也不落 `dropped.*`。
  修复：新增 `InternalTokenGuardPatterns`——尾部 `/**` 自动归一化为 `/*`（并打 INFO），其余含通配却无法被 Servlet
  规则解释的写法**启动即失败**（不再静默退化）；过滤器注册与 Sa-Token 放行清单共用同一归一化结果。
  **独立验收补漏（已被变异证伪钉住）**：漏写前导斜杠（`internal/*`）与混合形态（`/*/*`、`*.json/*`、`http://host/*`、
  通配符出现在路径中间）此前仍被接受，而容器对它们按字面量匹配 ⇒ 过滤器永不触发；现统一拒绝（路径须以 `/` 开头、
  路径映射只允许末尾一个 `*`、扩展名映射不得再含 `/`），合法形态（`/internal/*`、`/exact/path`、`*.json`、`/`）不误拒。
- 🔴 **`ypbin-starter-security`：内部凭证守卫被 Sa-Token 登录拦截抢先生效 ⇒ 服务间 Feign 直连必抛 `NotLoginException`**（#91）。
  守卫的 ENVELOPE 语义是 MVC 拦截器，而 `SaTokenWebConfigurer` 默认拦截 `/**` 并要求登录态；Feign 直连只带
  `X-Internal-Token`、没有用户会话 ⇒ 内部凭证校验永远拿不到控制权。修复：新增 `InternalTokenGuardExcludePathProvider`
  把守卫接管路径贡献给 `SecurityExcludePathProvider` 放行清单（**按 Bean 名判定**，避免被 SSE 等其它同类型贡献者挤掉），
  放行范围为守卫覆盖范围的**子集**（不放大、不做 Ant 扩宽，避免留下「既无登录校验、又无凭证校验」的裸路径）。
  另：`guard-enabled=true` 但未配置 token 时在启动日志显式告警；provider 自身在 `guard-enabled=false` 时
  一律返回空集（纵深防御，不依赖外层条件）；envelope 清单在守卫注册 / 放行贡献 / 启动日志三处统一 `trim()`
  （口径不一致会留下「Sa-Token 已豁免、守卫却匹配不上」的裸路径）。
- 🟠 **`ypbin-starter-cache`：`MultiLevelCacheService#get` 漏填空值哨兵 ⇒ L1 防穿透失效**（#84）。L2 未命中时只有非空值
  才回填 L1，不存在的热点 key 每次请求都穿透本地缓存打到 Redis。修复：与 `getOrLoad` 同口径回填 `NULL_SENTINEL`，
  并在 Javadoc 写明空值哨兵的**陈旧窗口边界**（L1 `expireAfterWrite` 内绕过本类直写 L2 时本机仍返回 null）。
- 🟠 **`ypbin-starter-tools`：`rate_limiter.lua` 仅在 `current==1` 设置过期 ⇒ key 永不过期导致永久限流**（#92）。
  键若因异常原因已存在且无 TTL（历史残留/人工 SET/主从切换丢 TTL），`INCR` 永不等于 1 ⇒ `EXPIRE` 永不执行、计数只增
  ⇒ 该接口/用户被永久限流。修复：`TTL == -1` 时补 `EXPIRE` 自愈（脚本结构断言 + 变异证伪钉住）。并修 issue 未提的同类边界：
  `@RateLimit(window <= 0)` 会让计数键立即过期、限流形同虚设 ⇒ 切面入口 fail-fast 抛 `IllegalArgumentException`。
- 🟠 **`ypbin-starter-messaging`：`SseStreamBridge` 错误信号无人消费 + 客户端正常断开日志风暴**（#90）。`pipeline.subscribe()`
  未传 errorConsumer ⇒ Reactor 报 `onErrorDropped`；客户端关标签页时连续输出 WARN/ERROR/WARN 三条带堆栈日志。
  修复：订阅端消费错误信号；客户端断开类异常降级 DEBUG 且**跳过向已断开连接补发错误帧**；服务端真实故障仍保持
  ERROR + 完整堆栈 + 错误帧（对外报文契约不变）。**判定口径按来源区分**：上游错误只按**类型 / 类名**
  （`AsyncRequestNotUsableException`、Tomcat `ClientAbortException`），**不看消息片段**——上游服务端重置连接同样抛
  `IOException("Connection reset")`，按消息降级会把真实故障静默成客户端断开（客户端只看到截断流、无错误帧）；
  只有**发送路径**失败才额外用消息启发式（`broken pipe` / `connection reset` / `connection aborted`）。
- 🟠 **`ypbin-starter-cloud-gateway`：`NacosRouteInitializer` 先删后加 ⇒ 路由刷新出现 404 空窗与全量丢失风险**（#83）。
  修复：改为**原子增量**——先 `save` 全部新路由（同 id 覆盖），成功后再 `delete`「旧有新无」，最后发 `RefreshRoutesEvent`；
  save 失败时旧路由完好（用例断言 0 次 delete）；解析失败 / 空列表仍保留旧路由，`synchronized` 串行化与 10s 超时不变。
- 🟠 **`ypbin-starter-web`：4 类常见客户端异常跌入 `Exception` 兜底 ⇒ ERROR 堆栈 + 500 误报**（#86）。补充
  `HttpMessageNotReadableException` / `MethodArgumentTypeMismatchException` / `MissingServletRequestParameterException`
  为业务码 400、`MaxUploadSizeExceededException` 为 **413**（与 Spring 7 自身 `getStatusCode()` 口径一致，仓内已有
  `PAYLOAD_TOO_LARGE`；issue 原文写 400，此处按框架事实取 413），日志保持 `warn` 且外部可控值经 `LogSanitizer`。
- `ypbin-starter-job`：`JobManager` 任务失败日志丢失异常堆栈（NPE 时只输出 `err=null`，无法定位调用点）⇒ 改为把异常
  对象作为最后一个参数传入以记录完整堆栈；同文件同类日志一并核查。
- 规范治理：`RateLimitProperties`（gateway）与 `XxlJobProperties` 的 `@ConfigurationProperties` 前缀抽为 `PREFIX` 常量
  并被同模块 `@ConditionalOnProperty` 引用；`poi-ooxml` / `jsoup` 版本纳入 `ypbin-starter-dependencies` 统一管理
  （POI 与 fesod-sheet 期望的 5.5.1 对齐，消除宿主同时引入 ai/excel 时 poi 与 poi-ooxml 的版本分裂）并在 ai 模块声明
  `<optional>true</optional>`；相应地 `DocumentLoader` 把 POI/jsoup 字节码隔离到 `PoiDocumentParser` / `HtmlDocumentParser`，
  依赖缺席时抛明确 `IllegalStateException` 而非静默降级或类校验失败。
- 🟠 **`ypbin-starter-messaging`：`SseEmitterManager` 内部 codec 恒为 `new TextSseFanoutCodec()`**（#97 实现过程中发现的真缺陷）。
  发布侧用 Text、订阅侧用容器里的 `SseFanoutCodec` Bean，二者不一致时帧里的 codecId 对不上，对端会把
  <strong>全部</strong>跨实例帧丢弃（宿主自定义或新增 Jackson codec 后比修复前更糟）。修复：管理器从容器取同一个
  codec Bean 回填（无该 Bean 时退回 Text），发布与订阅两侧始终一致；Bean 名保持 `sseFanoutCodec` 不变。

### 门禁增强

- 架构门禁 `AutoConfigurationOrderingTest`：新增**第三方提供类型表** `THIRD_PARTY_PROVIDED_TYPES`
  （支持「一个类型多个提供者」），登记 `VectorStore`（redis/pgvector）、`ChatModel`（openai/deepseek/ollama）、
  `ChatMemory`（chat-memory）；`RouteDefinitionLocator`/`RouteDefinitionWriter` 补登 Boot 表。例外清单仍为空。
- ⚠️ **同轮变异测试发现并修掉该门禁自身的「假保护」（共五处，均有永久回归用例 + 变异证伪）**：
  1. **「见注解即放行」**：原规则只要源码中出现任意 `@AutoConfigureAfter/Before` 即放行，因此「已有一个无关顺序注解」的类
     （如 `AiChatAutoConfiguration` 原本已有 `@AutoConfigureAfter(AiMemoryAutoConfiguration.class)`）删掉真正关键的那条后**门禁仍全绿**。
     现改为**校验声明的顺序是否真的点名了该类型的全部已知提供者**（缺哪个报哪个）。
  2. **「注释提及即算声明」**：改为读源码原文后，Javadoc 里写
     `{@code @AutoConfigureAfter(某提供者)}` 也会被当成真实声明（单提供者类型返回 0 违规）。
     现改为「**剥注释但保留字符串字面量**」后再取注解块（`stripCommentsKeepLiterals`）。
  3. **「简单名 / 方向反转也算声明」**（独立验收 R1/R2）：`name="简单名"` 在 Boot `AutoConfigurationSorter` 中
     按全限定名比对 ⇒ 「写了等于没写」；`@AutoConfigureBefore(提供者)` 方向相反 ⇒ 本类会排到提供者**之前**，条件依旧恒假。
     现**只认 `name="FQCN"` 或 `value=X.class`，且必须是 `@AutoConfigureAfter`**；写反方向时在报错中点明「方向相反」。
  4. **「方向诊断只认 FQCN」**（终验 P1）：`@AutoConfigureBefore(X.class)` 虽正确转红，却缺少「方向相反」提示 ⇒
     现复用 `mentionsProvider`，两种等价写法给同样诊断。
  5. **「`value=X.class` 子串匹配」**（终验 P2）：`@AutoConfigureAfter(MyChatMemoryAutoConfiguration.class)` 这类
     「前缀 + 同名后缀」会被误判为已覆盖（**假绿**）⇒ 现改为**词边界**正则，与类型匹配口径一致。
  五处各经变异证伪（删关键声明 / 改简单名 / After 改 Before / 退回子串匹配 / 退回仅 FQCN 均实测转红）。
- **已知边界（有意不修，已登记）**：门禁用文本匹配而非 AST 解析，故存在两处「只会放宽、不会误报」的残余口径：
  ① **字面量内注解样式**：字符串/文本块里若写出完整「注解样式」文本，会被当成真实声明（P3）；
  ② **FQCN 前缀后缀**：`name="<真提供者FQCN>Foo"` 这类「真 FQCN + 任意后缀」会被判合规（P4）。
  定性与理由：两者触发均需人为构造非自然写法；本仓 8 处 `name=` 全为精确 FQCN 或 `value=X.class`（已逐条核对），
  扫描全部自动配置类**当前零活体误判**；且该边界**只会放宽、不会误报**，不产生新的生产风险。
  修正需引入轻量词法分析（P3）或对 FQCN 分支也改用词边界（P4），与「架构门禁保持简单可读」相比收益不抵复杂度。
  **后续若统一改为词边界，须同步补对应回归用例。**

## [3.9.1] - 2026-10-16

### 修复

- 🔴 **自动配置顺序缺陷：`@ConditionalOnBean` 判定 Boot 自动配置提供的类型时条件恒假，导致 Redis 分支静默退化**（下游实测事故）。
  `cn.ypbin.*` 的自动配置在 Spring Boot 排序中排在 `org.springframework.*` **之前**（无显式顺序时按类名字典序），
  因此用 `@ConditionalOnBean(StringRedisTemplate/ReactiveStringRedisTemplate/MeterRegistry)` 判定时，Boot 尚未注册这些 Bean ⇒ 条件恒假。
  后果（均为**静默**、无任何报错）：
  - `ypbin-starter-tools`：限流/幂等/分布式锁的 **Redis 实现全部落到内存实现**（多副本互斥失效）；
  - `ypbin-starter-tools` 租约锁：`LeaseLockGuard` **整个 Bean 消失** ⇒ 下游注入直接**启动失败**（ypbin-iot 部署时实测）；
  - `ypbin-starter-messaging`：SSE 票据落内存、**跨实例扇出桥不装配**（多实例事件不可达）；
  - `ypbin-starter-sign` / `-security`：`NonceStore` / `PasswordAttemptStore` 落内存；
  - `ypbin-starter-cloud-gateway`：`ReactiveStringRedisTemplate` 判定恒假 ⇒ **宿主开了限流开关，网关静默不限流**。
  修复：5 个模块的自动配置补 `@AutoConfigureAfter(DataRedisAutoConfiguration / DataRedisReactiveAutoConfiguration)`；
  租约锁守卫改为 `ObjectProvider<MeterRegistry>` + 无指标降级（可选依赖不再成为**必要**装配条件），原 4 参构造器保留。

### 新增（防复发门禁与冒烟）

- **架构门禁 `AutoConfigurationOrderingTest`**：自动配置中 `@ConditionalOnBean` 若判定 Boot 自动配置提供的类型
  （`StringRedisTemplate`/`ReactiveStringRedisTemplate`/`StringReactiveRedisTemplate`/`RedisConnectionFactory`/`MeterRegistry`），
  必须显式声明 `@AutoConfigureAfter`/`@AutoConfigureBefore`。**例外清单为空**（宽泛白名单比没有门禁更危险）；
  已做变异证伪（删一处顺序注解 → 门禁转红并指名修法；还原 → 转绿）。此门禁落地当时即抓出上述 gateway 缺陷。
- **装配冒烟 `AssemblySmokeTest`**：在**真实 Boot 自动配置组合**下断言「有 Redis 时选 Redis 实现、无 MeterRegistry 时守卫仍在且可执行、
  无 Redis 时全退内存且不报错」。补的正是「模块单测/编译全绿但运行期起不来」的盲区——
  既有用例把模板作为用户配置塞进上下文，**测不出**顺序问题。

## [3.9.0] - 2026-10-16

### 新增

- **租约锁上收（`ypbin-starter-tools`）**：把 ypbin-iot 业务仓验证过的「租约 + 续期看门狗」分布式锁上收为通用能力。
  既有 `LockService` / `@DistributedLock`（加锁+释放两步、固定 TTL）**一行未改**，新能力并存：
  - `LockLease`（到期时刻随值携带 + `renew`/`isHeld`/`release`，`AutoCloseable`）；
  - `LeaseLockStore` 抽象 + Redis 实现（抢锁/续期/释放三条 Lua，token 比对不误删，**已过期锁可被接管**）+ 内存兜底；
  - `LeaseLockGuard`：抢不到 ⇒ **跳过**（不报错）、存储异常按 `fail-open`/`fail-closed`、`finally` 必释放、按 `task` tag 计数；
  - 配置 `ypbin.lock.enabled`（true）/`key-prefix`（`ypbin:lease-lock:`）/`ttl`（60s）/`renew-interval`（20s，启动自检强制 < ttl）/`fail-open`（true）/`metric-prefix`（`ypbin.lock`）；
  - 分工：短临界区用 `LockService`，分钟级长任务用租约锁（否则 TTL 到期后多副本会并发执行）。

- **SSE 多实例扇出 + 可配置订阅维度（`ypbin-starter-messaging`）**：补上此前明确登记的缺口「多实例扇出需上层配合 Redis Pub/Sub」。
  - `sendToUser` / 新增 `sendToAudience` / `broadcast` 同时直投本实例并经 Redis 频道广播；订阅方按 `instanceId` 丢弃自己发的帧（不回环），
    `codecId` 不一致（滚动升级窗口）丢弃并 WARN；
  - 新增 `SseAudienceResolver` 扩展点：默认回落 `userId`（**对既有调用方透明**），业务可实现「租户/分组/任意 audience」维度；
  - 帧协议为**纯文本全字段长度前缀**（零依赖，不引入 jackson）；载荷经 `SseFanoutCodec` SPI 编解码，默认 `TextSseFanoutCodec` 覆盖标量，结构化对象由业务注册 codec；
  - 配置 `ypbin.sse.fanout-enabled`（true）、`ypbin.sse.fanout-channel`（`ypbin:sse:fanout`；多应用共用 Redis 时应改为应用专属频道）；
  - **既有公开签名零改动**（japicmp vs Central 3.8.1 零 REMOVED）；无 Redis 时行为与接入前完全一致。
- **XXL-JOB 执行器升级并适配 xxl-job-core 3.5.0（issue #79）**：`xxl-job.version` 由 `3.4.2` 提升到 `3.5.0`，
  `ypbin-starter-xxljob` 据此适配（官方 release：
  <https://github.com/xuxueli/xxl-job/releases/tag/3.5.0>，2026-10-14 访问）：
  - 新增配置 `ypbin.xxl-job.glue-enabled`（默认 `true`），对应 3.5.0 新增的执行器维度 GLUE（非 BEAN）模式开关；
  - `ypbin.xxl-job.access-token` 由「可空、空则不校验」调整为**必填**：装配期对空 token 直接失败并给出可操作提示
    （3.5.0 的 `XxlJobExecutor#start()` 对空 token 抛 `RuntimeException`）；
  - `ypbin.xxl-job.log-path` 改为**仅在非空时**回填执行器：3.5.0 的 `XxlJobFileAppender#initLogPath` 对空路径抛错，
    留空时沿用 core 默认值 `/data/applogs/xxl-job/jobhandler`。

- **JaCoCo 分支覆盖率下限（issue #70）**：此前各模块 `jacoco-check` 只有 `INSTRUCTION COVEREDRATIO`
  下限，只测「直线路径」也能过门禁。现为**每个有覆盖率的模块**补 `BRANCH COVEREDRATIO` 下限，
  与指令下限并列，任一不达即按 `haltOnFailure` 失败。阈值统一走 `jacoco.branch.minimum` 属性
  （与 `nullaway.packages` 同一约定）：`ypbin-starter-dependencies` 给默认 `0.45`，
  各模块在自身 `<properties>` 覆盖为「基线实测值略低」的阈值（如 core `0.68`、security `0.55`、iot `0.90`）；
  `architecture-tests` / `benchmarks` 维持 `jacoco.skip` 不参与。
  `ypbin-starter-excel` 分支总数仅 2 且均未覆盖，阈值暂记 `0.00` 并登记补测计划（见 issue #70）；
  `cloud-observability` / `cloud-sentinel` 无分支，JaCoCo 对总数为 0 的计数器不作判定（不失败）。
- **公开 API 向后兼容门禁（issue #69）**：新增独立 workflow `.github/workflows/api-compat.yml`，
  用 **japicmp CLI** 把当前构建制品与 **Maven Central 上「小于当前版本」的最近正式版**（默认 3.8.0）
  逐模块比对 public/protected API；删除/收窄类型或方法等 binary/source 不兼容会**直接失败**，
  不使用 `--ignore-missing-classes` 放行真实破坏（依赖缺类会以 `E:` 明确失败）。
  失败信息给出具体类/成员，若为有意的破坏性变更：需在本文件 `[未发布]` 的破坏性变更段登记，
  并给 PR 打 `api-breaking-approved` 标签（或 `workflow_dispatch` 勾选 `allow_breaking`）作为显式例外。
  Central metadata 不可达时回退「检出最近 tag 构建基线」。基线取 Central 制品，不依赖 git tag/历史。

### 修复

- **文档事实漂移更正（`ROADMAP.md` / `README.md`）**：`ROADMAP.md` 的「当前状态总览」长期停留在 v1.4.0 时代，
  与 git tag 和 `pom.xml` 事实不符 —— 模块数 35 → **39 个 Reactor 模块 + 2 个 dev-only 非发布模块**、
  技术基线 Spring Boot 4.1.0 → **4.1.1**、Spring Cloud 2025.1.2 → **2025.1.3**、
  发布状态 1.4.0-SNAPSHOT → **v3.8.0 已发布 / 3.8.1-SNAPSHOT 开发中**；
  「CI 接入 `-Pit`」从「后续可选」改为事实（已是独立 CI 作业）。
  `README.md` 同步更正模块数（35 → 41）与三处技术栈版本（Spring AI 2.0.1、SpringDoc OpenAPI 3.1.1、
  BouncyCastle 1.86），并给空值语义检查的覆盖模块数补上可复算口径。
  同时在 `ROADMAP.md` 该节补「改动这三行时必须核对什么」的清单，避免同一处再次漂移。
- **发布流程补齐下游通知：`ypbin-iot`**（`.github/workflows/release.yml`）。此前 `starter-release`
  的 `repository_dispatch` 只通知 `ypbin-admin` 与 `ypbin-site`，`ypbin-iot` 不在列表内 ⇒
  该仓的 `ypbin-starter.version` 只能手工同步（审计已观测到 `ypbin-site` 的 `releases.json`
  因此停在 3.7.0 而最新发布为 3.8.0）。现改为 `admin + iot + site`，并同步更新脚本内提示文案。

### 变更（不兼容）

- **`ypbin.xxl-job.access-token` 变为必填**：xxl-job 3.5.0 起 AccessToken 为执行器（AppName）维度且不可为空。
  既有部署若沿用空 token（如 `access-token: ""`）升级本版后会**启动即失败**，须先按下方升级说明配置 token。

### 升级说明

- **XXL-JOB 调度中心与执行器必须成对升级到 3.5.0**：官方 3.5.0 将 AccessToken 从全局维度改为
  **执行器（AppName）维度**并调整了通讯协议（执行器注册/回调新增 `XXL-JOB-APPNAME` 头；admin→执行器触发路径
  `/run` 改为 `/trigger`；执行器本地 `access-token` 不可为空）。**只升一侧会在运行期断调度**，CI 无法覆盖跨进程协议，
  必须成对发布：
  1. admin 先执行官方 3.5.0 [数据库升级脚本](https://github.com/xuxueli/xxl-job/releases/tag/3.5.0)
     （`xxl_job_group` 增 `access_token` 列与 `app_name` 唯一索引、`title`→`name`、`job_desc`→`name`、
     `xxl_job_log.alarm_status` 索引与历史数据回填），并为每个 AppName 设置 token；
  2. 业务侧把 `ypbin.xxl-job.access-token` 显式配成与 admin 中该 AppName 的 `access_token` 相同的值（否则启动即失败）；
  3. 调度中心镜像 `xuxueli/xxl-job-admin` 与执行器 starter 同版本切换。
- **回滚必须成对**：admin 与所有执行器一起回退到 3.4.2，并回滚上述数据库结构变更（先备份）；
  不存在只回退一侧的安全姿势。
- **直接引用 `com.xxl.job.core.openapi.*` 的业务代码升级后会编译失败**（3.5.0 把该包重构为
  `openapi.admin.*` / `openapi.executor.*`，`AdminBiz.callback(List)` → `callback(CallbackRequest)`、
  `ExecutorBiz.run` → `trigger`、`LogResult` → `LogData`）；`ypbin-starter-xxljob` 只用 `XxlJobSpringExecutor`，自身不受影响。

## [3.8.0] - 2026-10-07

### 新增

- **新模块 `ypbin-starter-iot`**：IoT 域通用原语（下沉自 ypbin-iot 业务仓）：`RequestIdRules`（请求 ID 形态口径）、`PropertyIdRules`（点位标识口径，字符集 + 128 上限 + 统一非法文案）与 `AvailabilityRules`（可用率固定口径：GOOD 判定、0.995 目标、断档上限公式、东八区墙上时间），均为纯函数零 IO。

## [3.7.0] - 2026-10-02

### 新增

- **接口签名多维度校验（`ypbin-starter-sign`，反哺 iot 开放 API 签名合并）**：`SignApp` 新增 `tenantId`/`scopes`/`rateLimitQps`/`dailyQuota`/`ipWhitelist`/`secretHash` 六个**可选**字段（缺省即保持旧行为，既有接入方不受影响）；`SignChecker` 在**原有验签流程之后**依次追加 IP 白名单、作用域、配额三个校验点，并新增 `SignAppVerifier` 扩展点承载"语义属业务"的三件事（密钥哈希比对、作用域白名单、配额计数）。
  - **新增 `SignMode`（`REQUIRED` 默认 / `OPTIONAL` 灰度）**：OPTIONAL 下**四件套全无**才放行（兼容"仅 Key"的既有接入），**只要出现任一签名参数即按 REQUIRED 严格校验**——防"部分携带"降级绕过。
  - **新增 `IpWhitelist`（纯函数）**：支持精确 IP 与 CIDR（IPv4/IPv6、IPv4-mapped 归一、非 8 位对齐掩码）；**白名单条目非法时不匹配任何地址**（fail-closed），并提供 `invalidEntries` 让"配了却不生效"可查；`X-Forwarded-For` **默认不信任**（`ypbin.sign.trust-forwarded-header` 显式开启）。
  - **fail-closed 纪律**：密钥校验失败不再让 HMAC 抛 `Empty key`（500 级），而是按验签失败（401 语义）返回；`SignAppVerifier` 各实现抛异常一律**按拒绝处理并记完整堆栈**，不静默放行；配额判定在**验签通过之后**才调用（否则未认证请求可消耗配额 = 免费的拒绝服务面）。

- **网关属性驱动限流/配额过滤器**（`ypbin-starter-cloud-gateway`，`AttributeRateLimitGlobalFilter` + `RateLimitProperties` + `FixedWindowRateLimit`）：固定窗口 QPS + 自然日配额（Redis `INCR + EXPIRE`），维度键与配额由上游鉴权过滤器经 attributes 供给；Redis 异常 fail-open；默认关闭（`ypbin.gateway.rate-limit.enabled=true` 显式开），无 Redis 时不装配。
- **API Key 凭证原语**（`ypbin-starter-sign`，`ApiKeyCredentials`）：安全随机串生成、HMAC-SHA256 存哈希（pepper 注入）、常量时间比对、前缀回显。校验失败统一 false（不区分不存在/密钥错/pepper 缺失，防枚举）。租户归属、作用域白名单、配额等业务语义由调用方承担，不在本类范围。

### 修复

- **签名链路的 2 处日志注入（`java/log-injection`，CWE-117）**：`SignChecker` 的 IP 白名单拒绝日志打印源自 `X-Forwarded-For`（`trust-forwarded-header=true` 时**完全由客户端控制**）的 `clientIp`，JSON 解析失败日志打印可能内嵌请求体原文的异常消息——均可被换行/控制字符**跨行伪造日志**。均已改为 `LogSanitizer.sanitize`；并对本模块全部含外部可控值的日志输出做了一次排查（共 6 处，全部 sanitize）。
- **nonce TTL 整数下溢（`java/tainted-arithmetic`）**：`SignChecker` 以请求方提供的时间戳参与 `TTL = timeout + delta + 1` 运算，极值时间戳（`Long.MIN/MAX`）下相减会**回绕**，回绕结果可能落进"看似正常"的区间而得到一个**过早过期**的 nonce TTL ⇒ 留下重放真空期。已改为先用**差值比较**夹取合法窗口再运算（与本仓时间戳校验同口径）。
- **空值语义（NullAway）**：`SignChecker` 三个新增校验方法（`checkIpWhitelist`/`checkScopes`/`checkQuota`）以 `return null` 表示"该维度未配置 ⇒ 放行"，属有意的三态语义，但未标注可空返回；已补 `@Nullable`，与既有 Javadoc 表述一致。
- **配置元数据回写**：新增配置项（`SignMode`、`trustForwardedHeader`、限流过滤器的 9 项）未同步生成物，`node tools/export-config-metadata.mjs --check` 会失败；已重新生成（357 个 ypbin 配置项）。

### 升级说明

- **无破坏性变更**：`SignApp` 仅新增**可选**字段，缺省即保持旧行为；新增的 IP/作用域/配额三个校验点位于验签**通过之后**，且 `SignAppVerifier` 默认实现对三者一律放行 ⇒ 既有接入方升级后行为不变。
- **需要业务实现才能生效的两维**：`scopes` 与 `rateLimitQps`/`dailyQuota` 的校验由 `SignAppVerifier` 扩展点承载，**starter 不提供生产实现**；只配置字段而不提供实现时这两维**不会生效**（IP 白名单由 starter 自实现，配了即生效）。详见 `SignAppVerifier` 类注释的逐维表格。
- `SignApp.tenantId` 为**租户归属透传字段**，starter **不做**租户一致性校验（跨租户防护需调用方自行实现）。

## [3.6.0] - 2026-09-29

### 新增

- **管理端点权限守卫**（`ypbin-starter-security`，反馈 UP-5）：`/actuator/**` 此前是权限模型的"无主面"——网关只校登录、下游把 actuator 排除在 Sa-Token 拦截之外，任何已登录用户都能读平台级指标。新增 `ManagementEndpointGuard`（servlet 层过滤器，显式开启 `ypbin.security.management.guard-enabled=true`）：对 `management.endpoints.web.base-path`（默认 `/actuator`）下的端点做权限码收口（**fail-closed**——`required-permission` 未配置、未登录、权限不足一律拒绝，业务码 403），`health`/`info`（可配 `public-paths`）始终放行不误伤可用性；权限数据复用 `PermissionProvider` 扩展点，平台超管 `*:*:*` 自动放行。
- **文档：404 包 HTTP 200 的陷阱警示与鉴别判据**（`README.md` / `docs/MODULES.md`，反馈 UP-10）：明确「HTTP 200 ≠ 健康」——未知路径/未暴露端点返回包在 200 里的业务 404（`"success":false` / `"code":404`），并给出可复制的 curl 判据（既看状态码、也看 body，判 `"status":"UP"`），探针只打真实暴露的端点。

### 变更（不兼容）

- **身份模式强制身份头来源签名（SF-5，`ypbin-starter-security`）**：`ypbin.security.identity.enabled=true` 的服务此前**完全不校验**网关身份头来源——只要能直连下游端口，构造 `X-User-Id` 等五个头即可绕过网关伪造任意身份。本次修复后：
  - 开启身份模式**必须**配置 `ypbin.security.identity.trusted-source-token`（与网关 `ypbin.gateway.auth.trusted-source-token` 一致），未配置**启动失败**（不再允许"配了 token 才校验、不配就裸奔"的 fail-open）；
  - `IdentityHeaderFilter` 对每个携带身份头的请求校验来源标记，缺失或不匹配一律拒绝（业务码 403，fail-closed）。
  ⚠️ **升级前必须**在网关与各下游服务统一配置同一随机串（同时确认 `ypbin.gateway.auth.trusted-source-token` 已配置，网关才签发标记）。

### 修复

- **identity 模式登录结构性失败（SF-4，`ypbin-starter-security`）**：`IdentityStpLogic#getLoginIdNotHandle` 在"无当前身份/入参不等于当前身份"时返回空串而非 `null`，而 Sa-Token 建 token 的唯一性判据是 `getLoginIdNotHandle(候选) == null`（见 `StpLogic.lambda$distUsableToken$2`）⇒ 判据恒不成立 ⇒ 12 次重试全败 ⇒ 建 token 恒抛 `SaTokenException`，`identity.enabled=true` 的服务登录/短信登录/社交登录全部结构性不可用（业务 403「当前鉴权模式下该操作不可用」）。改为无身份返回 `null`（保留"绝不忽略入参"语义），并新增针对 `createLoginSession` 的回归测试（修复前必红）。
- **文档/注释订正（UP-10）**：`docs/MODULES.md` 与 `GlobalExceptionHandler` Javadoc 中原先断言「本模块默认已开启 `spring.mvc.throw-exception-if-no-handler-found`」，实际**从未设置**该属性（404 由 Framework 默认抛 `NoResourceFoundException` + 本模块注入 `spring.web.resources.add-mappings=false` 兜底）——表述已订正，避免读者依赖一个不存在的配置。

## [3.5.0] - 2026-09-24

### 新增

- **`tools/export-tracking-events.mjs` 支持读两份目录并输出联合结果**（分层方案第 4 步；运行时合并能力已于 3.4.0 发布）。
  新增 `--host <宿主资源目录或文件>`（目录按约定取 `META-INF/ypbin/tracking-events.json`）与
  `--merged-out <文件|->`（`-` 即 stdout，此时人类可读日志自动改走 stderr 以免污染管道消费方）。
  合并口径与运行时 `TrackingCatalogMerger` **完全一致**（同一事件码以 project 为准；属性 `maxLength` 按
  「未声明即 0＝不限制」归一后比较），覆盖差异逐字段打印；联合结果顶层新增 `overriddenCodes` 字段标注
  「被覆盖且确有字段变化」的事件码——放顶层而非事件对象里，使 `events` 数组仍能被运行时目录解析器直接读取。
  **向后兼容**：不传 `--host` 时逻辑与产物与原先**逐字节一致**，`--check` 漂移门禁照旧；
  宿主不存在、`--merged-out` 缺 `--host` 等误用一律 exit 1（不静默降级为「没有宿主目录」）。
- **启动期自检：自定义了 `stream-options` 却没开 `include-usage` ⇒ 启动期 WARN**（`ypbin-starter-ai`）。
  新增 `AiStreamOptionsMissingIncludeUsageAutoConfiguration`：宿主配置了
  `spring.ai.openai.chat.options.stream-options.*` 下**任意一项**（含 `additional-properties.*`）却没把
  `include-usage` 显式设为 `true` 时，启动期打一条 WARN 说清三件事——① 现象：AI 用量将无法统计，用量回调里的
  三个 token 会被如实记为 `null`（未知）而不是 0；② 原因：Spring AI 2.0.1 仅在宿主**未配置**该组时才默认请求
  `stream_options.include_usage=true`，配置了任意一项后是否请求用量就只由组内的 `include-usage` 决定（不写＝
  不回传）；③ 动作：显式补上 `spring.ai.openai.chat.options.stream-options.include-usage: true`。
  **宿主完全没配该组时保持安静**（框架会替其默认请求用量，属正常情形，打日志只会变成噪音）；**只告警、不替宿主
  自动补配置**（自动补会把「我配了却没生效」变成隐形行为）。该组属性仅作用于 yml 装配的 OpenAI 模型，
  模型配置表驱动的主路径不受影响。含 7 项单测（6 项告警行为，含 relaxed 驼峰写法不误报、
  `additional-properties` 也算「配了」；1 项「只设模型名时 stream-options 为空」的框架契约哨兵，
  框架升级若改变该默认即转红）。

### 变更（不兼容）

- **`system.user.export` 从 base 目录迁出**（`docs/tracking-events.json`，事件数 10 → 9）。它是**业务示例事件**：
  目录里登记着、但全仓（starter / admin / admin-ui）**没有任何发送方**，属死事件。按分层方案，这类事件应登记在
  **宿主自己的 project 目录**（admin 已新增 `ypbin-common/src/main/resources/META-INF/ypbin/tracking-events.json` 承接它）。
  不兼容点：**目录里 `TrackingEventCodes.SYSTEM_USER_EXPORT` 常量随之删除**；只依赖 starter 而没在自己的 project
  目录里登记该码的宿主，其采集端会按「未登记」拒收该事件码（这正是分层的语义：事件码归生产者维护）。
  ⚠️ **升级顺序**：新增 project 目录的宿主需与升级本版本**同批**上线，否则中间态会短暂拒收该码。
  `auth.user.login` / `auth.user.logout` **保留在 base**（登录/登出是所有宿主都有的通用事件，admin 的
  `LoginEventTracker` 已是它们的真实发送方）。
- **下游服务「静默失效的注解鉴权」开始真正生效**（`ypbin-starter-security`；技术细节见下方「修复」第一条）。
  此前 `ypbin.security.interceptor=false` 的服务（微服务下游的常见配置）其 `@SaCheckPermission` / `@SaCheckRole` /
  `@SaCheckLogin` **一律不执行**；本版本把它们与登录校验拆开后，这些注解会开始生效。
  ⚠️ **升级前必须确认两件事**：① 服务有可用身份来源（`ypbin.security.identity.enabled=true`，且确实位于可信网关
  之后、网关负责清洗并签发身份头），否则注解鉴权会因解析不到账号返回 **401**；② 权限数据（宿主
  `PermissionProvider` 与角色/菜单数据）已配齐，否则原本「看起来能调用」的端点会开始返回 **403**。
  已知本工作区的宿主均满足 ①（`ypbin-admin` 与 `ypbin-iot` 的 Nacos 公共配置都显式 `identity.enabled: true`，
  其下游服务均为 `interceptor: false`），② 需按服务逐项回归。
  确需暂时保留旧行为时显式配 `ypbin.security.annotation-check=false`（不推荐，会重新打开该安全缺口）。
  按语义化版本口径，本变更建议按 **MINOR** 发布。

### 修复

- **微服务下游的 `@SaCheckPermission` 实际不生效：注解鉴权与登录拦截此前被同一个开关绑死**（`ypbin-starter-security`）。
  下游服务没有 Sa-Token 会话（身份来自网关注入的身份头），`SaInterceptor` 默认的 `StpUtil.checkLogin()` 必然失败，
  宿主于是只能在配置里把 `ypbin.security.interceptor` 关掉——而 Sa-Token 的**注解鉴权正是由这个拦截器执行**的，
  关掉它等于让下游所有 `@SaCheckPermission` 变成装饰性的：任何已登录用户都能调用带权限码的写端点。
  现在两件事由相互独立的开关承载：`ypbin.security.interceptor`（登录态校验，默认开）与
  `ypbin.security.annotation-check`（方法级注解鉴权，默认开），下游只关前者即可保留后者。
  配套新增身份头账号体系桥 `IdentityStpLogic`（仅在 `ypbin.security.identity.enabled=true` 时装配）：把身份头
  接进 Sa-Token 的账号解析（`getTokenValue*` / `getLoginIdNotHandle`），使注解鉴权无需会话即可工作。
  装配条件只看「Servlet Web + 类路径有 `SaInterceptor`」，**不再用 `@ConditionalOnExpression` 做装配条件**——
  SpEL 遇到 `yes`/`on`/`1` 这类非布尔字面量会抛异常并让应用**启动失败**，而 `@ConditionalOnProperty` 的语义是
  「值不匹配即不装配」；注册内容仍由两个开关在 `SaTokenWebConfigurer` 内决定。
  身份模式的能力边界已在 `IdentityStpLogic` Javadoc 写明：按 token 反查的 API（`isValidToken` /
  `getLoginIdByToken`）只认与当前请求身份一致的 token（不再把调用者身份冒充成任意 token 的主人）；
  `renewTimeout` 在「有身份头但无会话」时明确抛异常；无身份头时按基类语义静默返回（该方法是 `void`，
  调用方无法据此判断是否真的续期，因此不要依赖它）；
  `@SaCheckSafe` fail-closed 拒绝。`SaTokenExceptionHandler` 同时补了
  `NotSafeException` 与 `SaTokenException` 兜底，避免这类「当前模式不支持」落到 web 兜底被误报成 500。
  ⚠️ 行为变更见上方「变更（不兼容）」。
- **平台超管 `*:*:*` 命不中短权限码**（`ypbin-starter-security`）。本仓与下游用 `*:*:*` 约定平台超管，
  但 Sa-Token 的「全权限」通配符是单个 `*`：`*:*:*` 只作为普通权限码参与模糊匹配，实测**只能命中含两个及以上
  冒号的权限码**（`system:user:add`、`a:b:c:d` 能过；`user:add`、`single` 不能）——超管反而被挡在短权限码之外。
  `StpPermissionAdapter` 现在会在返回前为含 `*:*:*` 的权限码/角色码集合补上 `*`（原始码原样保留，不删除不改写），
  超管语义得以保留。
- **`@Idempotent` 的默认幂等键对没有 `equals/hashCode` 的 Req DTO 形同虚设**（`ypbin-starter-tools`）。
  默认键原为 `Arrays.deepHashCode(参数)`，而本仓规范禁止给 Req/Resp 加 `@Data`（避免污染 equals/hashCode），
  于是两次**内容完全相同**的请求会得到不同的键、幂等注解不生效。现改为按字段值展开后取**摘要**（新增包私有
  `ArgumentFingerprint`）：字符串/数字/时间等叶子类型用其 `toString`；数组/集合/`Map`/`Optional` 递归展开并带
  容器语义前缀（`list[...]` 保序，`set[...]` / `collection[...]` / `map{...}` 排序，`opt(...)`），业务对象用
  **全限定类名**加按字段名排序的字段列表（含父类字段，跳过 `static`/`transient`/合成字段）。展开结果做 SHA-256
  并截取前 32 个十六进制字符作为键——**键里不含入参明文**（键会进存储与失败路径日志，而参数可能含口令、身份证号），
  键长也因此有界。循环引用、超过 4 层的对象图与无法反射读取的字段都在展开结果里留下**可见**标记
  （`!cycle` / `!truncated` / `!inaccessible`）而不是被当成正常值。边界：本类只保证「内容相同 ⇒ 键相同」，
  **不保证「内容不同 ⇒ 键不同」**（深度截断、`transient`/不可读字段、叶子类型 `toString` 的局限），
  需要精确控制幂等维度时仍用 `@Idempotent(key = "...")` 的 SpEL。
- **`LoginUser` 缺少 `getUserId()/setUserId()` 别名，且与 `IdentityContext` 同名易 import 错**（`ypbin-starter-security`，DX）。
  新增等价别名（读写同一个 `id` 字段，无双份状态），并在两个类的 Javadoc 中互相指明职责差异。

### 文档

- `docs/MODULES.md` 的 tracking 一节补「两层目录 + 覆盖规则 + 已知边界」；README 模块表同步标注分层。
- `docs/MODULES.md` 的 security 一节补「登录校验与注解鉴权是两个独立开关 + 下游身份头模式」的配置与边界说明。

## [3.4.0] - 2026-09-17

### 修复

- **AI 用量回调在三条路径上均未触发 / 用量恒为 0**（`ypbin-starter-ai`）。根因三处：
  ① `DefaultAiChatService` 只在非流式 `chat()` 触发 `AiUsageListener`，流式三方法
  （`chatStream` / `chatWithKnowledge` / `chatWithSystemPrompt`）完全不触发；
  ② 唯一触发点把 token 硬编码为 `0`（`AiUsageInfo.of(model, conversationId, 0, 0, 0, duration)`），
  宿主即便实现监听器也只能拿到假数据；③ 失败与取消（SSE 断开）无任何事件，形成「有请求、无记录」黑洞。
  修复：四个对话方法共用一条埋点链路 `trackUsage`，对**原始** `ChatResponse` 分片（含无文本的用量分片）
  采集上游 `ChatResponseMetadata#getUsage()`，完成/异常/取消分别以
  `AiUsageOutcome.SUCCESS/FAILURE/CANCELLED` **各恰好上报一次**（`doOnComplete`/`doOnError`/`doOnCancel`
  + `AtomicBoolean` 去重；取消事件通过 `doOnCancel` 发出）；埋点异常全部隔离在回调内并
  `log.error(..., ex)` 记录完整堆栈，不影响主流式输出。
  **超时语义**：超时由埋点链路内的 `Flux.timeout` 产生（位于三个终局回调的上游），故一律按
  **失败**（`TimeoutException`）上报，不是取消；实现上同步 `chat()` 必须让 `block` 的截止时间比
  `Flux.timeout` 多留 1s 传播余量，否则两者同时到点、`block` 自己的取消会先把超时记成 `CANCELLED`
  （独立复核实测 20/20 复现，并已补 `chat_timeout_isReportedAsFailure_andEventArrivesBeforeException`
  用例与反向验证）。同步路径始终启用硬截止（`stream-timeout-ms<=0` 时兜底 60s），流式路径尊重
  `ypbin.ai.chat.stream-timeout-ms` 的「0＝不超时」语义。
  **注意四个方法底层都走 `ChatClient#stream()`**（同步 `chat()` 是流式结果聚合后阻塞返回），
  故用量只能来自流式分片。
  **Token 语义修正**：`AiUsageInfo` 的三个 token 字段由 `long` 改为可空 `Long`——Spring AI 2.0.1 在
  「上游未返回 usage」时给的是 `0`（`EmptyUsage#getPromptTokens()` 返回 0；框架自带判据
  `UsageCalculator.isEmpty(usage)` 判的也是 `totalTokens == 0`；累计后的 `DefaultUsage` 同样是 0 且已
  不是 `EmptyUsage`），0 与真实 0 token 用任何判据都不可区分，故一律把 0 视为「未回报」并上报 `null`
  （**绝不填 0 冒充**），并新增 `outcome`/`errorMessage` 字段与 `usageReported()` 判定。
  **契约变更**：`AiUsageInfo` 记录组件类型/个数变更（宿主侧实现需同步调整；当前宿主尚未实现该 SPI）。
  新增 `AiUsageOutcome` 枚举与 13 项单测（成功/失败/取消/超时各恰好一次、上游无用量时不伪造 0、
  回调抛异常时主流程不受影响且 ERROR 带完整堆栈）。验证依据取自依赖版本字节码（Spring AI 2.0.1：
  `ChatResponse#getMetadata()` 可空、`#getUsage()`、`OpenAiChatModel` 仅当 `streamOptions == null` 时才
  默认 `includeUsage(true)`、`UsageCalculator#getCumulativeUsage`/`isEmpty` 语义、
  `MessageAggregator` 只做观测聚合而原样透传分片）。
  **已知限制（本轮未改）**：① 宿主若自行配置 `spring.ai.openai.chat.options.stream-options.*` 且未把
  `include-usage` 显式设为 `true`，上游不再回传用量，此时如实上报 `null`（不会静默变 0，但宿主会失去
  用量数据，建议显式开启）；② RAG 检索与文档入库的 **embedding** token 仍无埋点
  （`SimpleVectorStore.doAdd`→`EmbeddingModel.embed(Document)`、`doSimilaritySearch`→
  `EmbeddingModel.embed(String)`），需给 SPI 增加「调用类型」维度并包装 `LazySimpleVectorStore` 内构建的
  `OpenAiEmbeddingModel` 才可覆盖，另行立项。
- **`PersistCoordinatorTest` 并发合并断言依赖调度时序（偶发假红，已改为确定性构造）**（`ypbin-starter-ai`）。
  原用例把「16 个线程是否真正重叠」交给调度器，一旦各自串行进入临界区，写透模式下落盘次数就是 16 次
  （正常语义），断言 `writes <= 16` 便随机报 `17 > 16`（本机实测在新增上述用例、同 JVM 内 JIT/调度状态
  改变后约 50% 概率复现）。现由用例内闩锁显式构造重叠（胜出线程在 write 回调内等待其余 15 个线程完成
  `markDirty`），断言收紧为确定性的 `writes <= 3`；已用变异验证（去掉 `drain()` 的单飞 CAS）确认用例
  仍会变红。

- **在线用户 IP/浏览器/操作系统/登录时间恒为空（Sa-Token 会话多态反序列化白名单漏登记，读取侧静默降级）**
  （`ypbin-starter-security`）。根因：Sa-Token 1.46 的会话 JSON 由 `sa-token-jackson3` 的
  `SaJsonTemplateForJackson3` 处理，它开启默认类型信息（`@class`）并用 `BasicPolymorphicTypeValidator`
  做白名单校验，白名单来自 `META-INF/satoken/sa-json-type.list`；`OnlineUserHelper$Terminal` 从未登记，
  于是**写侧完全正常**（Redis 里数据完好）、**读侧**在还原 Token-Session 时被类型校验拒绝抛异常，而异常被
  `DefaultOnlineUserService` 的 `catch` 吞成 `log.debug`，对外表现为「四个字段全为空且无从排查」。
  三处修复：① 登记 `OnlineUserHelper$Terminal` 到白名单（根因）；② `DefaultOnlineUserService` 的终端
  信息/设备类型/会话/创建时间四处读取失败由 debug 升为 **WARN + 完整堆栈**，并写明「该用户哪些字段会为空」；
  ③ `OnlineUserHelper$Terminal` 的登录时间改为与 Jackson/时间类型配置无关的存储形态
  （`loginTimeMillis` + `loginTimeText`），同时保留历史形态字段 `loginTime` 的读写：旧 Redis 数据（ISO
  字符串）由 `Terminal#resolveLoginTime()` 解析，不因形态变化而变空；新数据额外写出历史形态字段，让按旧
  `LocalDateTime` 形态读取的**旧版本服务**在滚动升级期间仍能读到登录时间。⚠️ **对 Java 调用方属源码不
  兼容**：`Terminal#getLoginTime()` 返回类型由 `LocalDateTime` 变为 `String`（该 getter 现为历史形态
  字段的访问器，改为 `setLoginTime(String)`），取 `LocalDateTime` 请改用 `Terminal#resolveLoginTime()`；
  读取还把「退化为 `Map`/未知类型」的形态按「能取多少取多少」还原（WARN 给出实际类名），不再因形态异常
  丢掉整条在线记录。新增 `OnlineUserHelperTest`（含线上实测旧形态会话 JSON 的读回用例与真写→真读往返
  用例，同时是白名单的防回归门禁）与 `DefaultOnlineUserServiceTest`（断言失败 WARN 且带堆栈、记录不丢）。
- **同类静默降级/静默不生效排查与处置**（多模块）：日志`message`-only 且失败影响正确性/可观测性的升级为
  带完整堆栈（`RefTextManager` 引用翻译回源、`SignChecker` 验签参数解析、`PersistCoordinator` 向量持久化、
  `JobLockFactory` 分布式锁 tryLock/unlock、`RedisPasswordAttemptStore` 错误计数键值非法、`DefaultSmsService`
  配置读取失败）；会话中的登录用户退化为非 `LoginUser` 形态时补 WARN（原先静默返回 null，与终端信息同一
  族失败模态）；启动期告警补齐「已开启但能力未生效」：敏感词词库为空、AI `rag-enabled` 无 `VectorStore`、
  `ypbin.gateway.auth.enabled=true` 无 `GatewayAuthProvider`、数据权限 `enabled=true` 无 `DataScopeHandler`、
  接口加解密无 `ApiCryptoProvider`、SSE 端点无 `SseUserIdResolver`。属预期降级而保留低级别的（SSE 心跳失败、
  可选依赖探测等）已在代码注释写明理由。

- **架构门禁「`@Transactional` 必须显式 `rollbackFor`」长期假绿，已改为按取值判定并补规则自检**
  （`ypbin-starter-architecture-tests`）。原判定用 `annotation.getProperties().containsKey("rollbackFor")`
  来判断「是否显式声明」，而 ArchUnit 会把注解**默认值**一并填入 `getProperties()`
  （`@Transactional.rollbackFor` 默认是空数组），该 `containsKey` 对任何 `@Transactional` **恒为真**——
  规则永远放行。合成违规实测：普通 `@Transactional` 方法逐字跑原判定逻辑得到 **0 违规**。
  现改为按取值判定（必须显式声明 `rollbackFor = Exception.class`；空数组、仅含 `RuntimeException`
  等更窄类型均判违规），并把检查由「只查方法级」扩展为**类级 + 方法级**（原实现完全未检查类级）；
  判定逻辑抽到 `TransactionalRules`，由真实规则与 `ArchRuleSelfCheckTest` **共用同一份实现**
  （自检不再复刻副本，否则规则改错自检仍会绿），自检覆盖「缺 rollbackFor / 类级缺 /
  取值过窄 / 只显式声明了其它属性 → 必须转红」与「写对 → 必须转绿」。
  另：本仓主源码当前 **0 处 `@Transactional`**，该规则此前既是假绿、也无实际覆盖对象，修严后无存量违规。
  同源写法排查：`grep -rn "getProperties()" ypbin-starter-architecture-tests/` 仅此一处
  （其余注解判定用 `isAnnotatedWith`/`tryGetAnnotationOfType`，读的是注解**是否出现**，不受默认值影响）。

- **字典缓存补 TTL 与容量上限，多实例陈旧不再只能靠重启**（`ypbin-starter-json`）。
  `DictCache` 原先是各实例本地 `ConcurrentHashMap` 且**无过期**，而 `DictUtils.refresh*()` 只清
  **当前 JVM**——多实例部署下，字典维护后其它实例的文案会一直陈旧到重启（调用点注释写的「即时生效」
  只在单实例成立）。现与同模块引用翻译缓存 `RefTextCache` 对齐：条目带到期时间戳（读取时惰性判定，
  `now >= expireAt` 即过期）、带容量上限（达上限先清理过期项，仍满则淘汰最早到期的一条）。
  - 新增配置项 `ypbin.json.dict.ttl-seconds`（默认 **300 秒**）与 `ypbin.json.dict.max-size`（默认 **10000**，
    即不同字典类型数），并明确写入配置元数据与文档。
  - 默认 TTL 5 分钟 = **多实例下单实例字典文案的最长陈旧时间**；`ttl-seconds <= 0` 或
    `max-size <= 0` 表示**关闭字典缓存**（每次读取回源），与 `ypbin.json.ref-text.*` 的 0 值语义保持一致
    （本模块不提供「永不过期」开关，需要长缓存请给一个很大的 TTL——否则会把「多实例陈旧」重新引回来）。
  - `refresh` 语义（**只作用于当前 JVM**）写进 `DictCache` / `DictUtils` Javadoc 与 `docs/MODULES.md`，
    不再暗示「全实例即时生效」；未引入 Redis / 消息广播等外部依赖。
  - 新增 `DictCacheTest`（14 例）：未过期命中、正好到期与差一毫秒的 TTL 边界、过期后重新装载、
    容量淘汰与过期优先清理、0 值关闭缓存、巨大 TTL 的溢出钳位、同类型并发只回源一次、
    `refresh` 只影响本实例/本绑定——时钟可注入（`Clock`），全程无 sleep。

### 变更（不兼容）

- **埋点事件目录移除 2 个 IoT 事件**（`iot.collector.read`、`iot.collector.error`，共 12 → **10** 个事件）。
  本仓定位是 Web/后端平台的埋点内核，IoT 采集由独立项目承载；动手前已核实 `ypbin-iot-starter`
  对这两个事件**零引用**（`grep -rn "iot.collector" ypbin-iot-starter` = 0 处），删除不影响该仓。
  - **属不兼容变更**：随下一个小版本发布后，采集端上报这两个事件码会被目录校验拒绝；
    由于它们仅存在于 3.2.0 起的目录中且无引用方，按 MINOR 发布并在本文件显式标注。
  - 同步改动：事实源 `docs/tracking-events.json`、Java 常量 `TrackingEventCodes`、
    运行时资源 `META-INF/ypbin/tracking-events.json`、以及显式断言事件码的单测。

## [3.3.0] - 2026-09-16

### 新增

- **网关：白名单路径携带令牌时仍识别身份**（`ypbin-starter-cloud-gateway`）。
  白名单路径（`ypbin.gateway.auth.exclude-paths`）过去命中后直接放行，**既不鉴权也不注入身份头**，
  导致「匿名可写、但同样需要用户维度」的端点拿不到身份——典型场景是埋点采集端点：匿名事件必须放行，
  但已登录用户的事件同样需要 `userId`/`tenantId`，否则落库后用户维度恒为空。
  - 现在的行为：**携带令牌**时尝试识别身份并写入可信身份头与来源标记；**无令牌**则原样放行
    （不调用鉴权器，匿名流量零额外开销）；令牌无效或鉴权器异常同样**按匿名放行**——只多识别一步，
    **绝不收紧鉴权**。
  - 安全前提（已逐条核实）：客户端伪造的身份头由 `HeaderSanitizeGlobalFilter` 清理，其顺序先于本过滤器；
    **未认证时不签发来源标记**，下游不会把客户端自带的身份头当作可信来源。
  - 新增 5 项用例（白名单+有效令牌 / 无令牌不触碰鉴权器 / 令牌被拒不签发标记 / 鉴权器异常按匿名放行 /
    非白名单未认证仍返回 401）。

## [3.2.0] - 2026-09-16

### 新增

- **埋点模块 `ypbin-starter-tracking`**：面向「用户怎么用、卡在哪一步、哪个页面慢」的行为事件采集内核，
  与审计日志（`log`）、监控指标是三套不同语义的能力——埋点**允许丢弃**、主体**可匿名**、用途是理解用户而非追责或报警。
  - **事件目录是唯一事实源**（`docs/tracking-events.json`）：由 `tools/export-tracking-events.mjs` 生成 Java 常量
    `TrackingEventCodes` 与运行时资源 `META-INF/ypbin/tracking-events.json`；CI 与 `tools/preflight.sh`
    均增设「埋点事件目录未漂移」门禁（事实源改了而生成物未更新即失败）。
  - **采集时刻捕获请求上下文**：`clientIp` / `userAgent` / `traceId` 在请求线程上取值并随事件带下去
    ——IP 与 UA 只能从 HTTP 请求上取，而落库发生在消费者线程上，事后再补是补不到的。
    三项均由服务端取值（不采信客户端），客户端 IP 默认脱敏（IPv4 保留 /24、IPv6 保留 /64），
    新增 `ypbin.tracking.trust-forwarded`（默认 `false`）控制是否信任转发头。
  - **发布前硬化（由一次独立审计驱动，均为发布前最后的契约调整）**：
    - 采集上下文集中为 `TrackRequestContext`（IP / UA / 链路 ID / 用户 / 租户），`TrackEvent` 只带一个 `context` 分量；
      新增 `TrackIdentityProvider` 扩展点——用户与租户只能在**请求线程**取到，宿主不提供时事件照常采集、只是缺这两个维度。
    - **事件级拒绝与属性级问题分开统计**：`rejected` 只统计未被接收的事件，属性名/类型问题进 `attributeIssues`，
      从而保证 `received = accepted + rejected + dropped` 成立（此前会出现 `accepted=1` 同时 `rejected=2`）。
    - **修正 IPv6 脱敏**：压缩形态（`fe80::1`）此前整串放过等于没脱敏、`2001:db8::1` 又会被拼成非法地址；现按 8 段展开后掩码。
    - **体积闸门改为读流限长**：此前只看 `Content-Length`，分块传输可直接绕过；现实际读取并强制上限，并以缓存包装回放请求体。
    - **消费者参数 fail-fast**：`flush-interval-ms<=0` 会让消费者空转烧 CPU、`batch-size<0` 会让埋点**静默永久失效**，现构造期抛错。
    - **两个 `trust-forwarded` 错配告警**：限流侧与埋点侧各有一个开关，只开一个会静默劣化（限流退化为全局单桶 / 记录到网关地址），装配期显式告警。
    - 移除两个**未实现**的配置项 `sample-rate` 与 `allowed-origins`（避免"配了不生效"）；`ypbin-starter-tracking` 的配置项为 12 项。
    - 日志降噪：默认落点由每批 INFO 改为 DEBUG，未登记事件码与队列满的告警改为**按原因只报一次**（计数始终准确）。
  - **默认关闭**：`ypbin.tracking.enabled` 与 `ypbin.tracking.ingest-enabled` 默认均为 `false`
    ——采集端点是一个匿名可写入口，不作为默认值；微服务下多服务共用本模块时也不会把端点散布到每个服务。
  - **采集链路与背压**：采集门面 → 有界队列 → 独立平台线程消费者 → `TrackEventSink`。
    业务线程只做入队（永不阻塞、永不抛异常），队列满按「丢新」处理并计数；落点写入失败退避重试一次、
    仍失败则整批丢弃并计数，不无限重试。**刻意不复用 `ypbin.async`**：其 `CALLER_RUNS` 拒绝策略会把反压
    打回业务请求线程，与埋点「可丢」的语义相反。
  - **采集端点**（`POST {ypbin.tracking.path}`，默认 `/tracking/ingest`）：逐项返回
    `received/accepted/rejected/dropped/reasons`；按事件目录做属性白名单裁剪与长度截断、按字节估算限制单事件体积、
    限制单请求事件数与请求体大小；`@RateLimit` 按 IP 限流。
  - **后端埋点**：`@Tracked("event.code")` 采集方法耗时与成功/失败，异常原样透传；
    未登记的事件码在**唯一写入口**（`TrackRecorder`）被统一拒绝并计数，拼错的事件码不会静默入库。
  - **可观测**：`TrackCounters` 按拒绝原因分桶计数并暴露快照，丢弃在埋点语义下必须可见。
  - **不静默降级**：宿主未覆盖 `TrackEventSink` 时装配期打印一次 WARN 并仅打印到应用日志，
    而不是让「配了埋点却没有数据」悄悄发生；事件目录资源缺失或损坏时直接启动失败，不做「空目录照常运行」。

## [3.1.0] - 2026-09-14

### ⚠️ 破坏性变更

- **`SpringUtils` 上下文未就绪时的失败方式变更**（core）：`getEventPublisher()` 原先在应用上下文尚未就绪时
  **返回 `null`**（调用方需自查），`getBean(...)`/`getEnvironment()` 则直接抛无信息的 `NullPointerException`；
  现统一改为 `requireApplicationContext()` 断言——仍然失败（不放行、不返回 null），但抛
  `IllegalStateException` 并说明原因与替代做法（改用构造器注入）。
  - **迁移**：若此前依赖 `getEventPublisher() == null` 判空，请改为在容器就绪后调用，或直接注入
    `ApplicationEventPublisher`。
- **`R` 的可空契约显式化**（core）：`R#getData()`/`R#getMessage()` 标注 `@Nullable`（`R.ok()` 等工厂本就传
  `null`，无参构造也允许为空）。对启用 JSpecify 静态检查的宿主是编译期契约变化，运行期无影响。
- **`TreeUtils`/`RequestIdUtils` 参数容忍 `null` 的语义显式化**（core）：`build`/`buildAndFilter`/`flatten`/`findNode`
  的列表参数与 `RequestIdUtils#sanitize` 的候选值标注 `@Nullable`（实现本就按空/null 处理），使注解与实现一致。

### 新增

- **性能基线模块 `ypbin-starter-benchmarks`**（不发布）：JMH 微基准覆盖三类热路径——树组装
  （`TreeUtils.build`）、链路 ID 校验与生成（`RequestIdUtils`）、缓存值序列化
  （`RedisJsonSerializerFactory` 写路径含不可变集合规范化、读路径多态还原）。
  刻意**不做 CI 挂钟门禁**（共享 runner 必然抖动、只会带来假失败）：基准只量化，可精确断言的复杂度与
  正确性由单元测试兜底。树组装基准同时测「父在前」「父在后」两种形态——**只测一种形态会掩盖退化**。
  配套：分层规则把 `cn.ypbin.starter.benchmarks..` 列入「可横跨各层」的开发工具。
- **空值语义静态检查（NullAway，试点 core 模块）**：新增可选 `nullaway` profile，
  `mvn -Pnullaway -pl ypbin-starter-core compile` 把「未标注即非空」（`@NullMarked`）变成编译期错误；
  `ypbin-starter-core` 根包加 `package-info.java` 标注 `@NullMarked`，CI 增加对应门禁步骤。
  试点上线即报出 15 处「代码确实可空但未标注」，其中 **4 处为真实潜在 NPE**。
  逐模块推广步骤与工具链坑（必须 `fork`、必须 `--should-stop=ifError=FLOW`、`-Xplugin` 需单行、
  `annotationProcessorPaths` 是覆盖而非追加、本工具链下 `JSpecifyMode` 不可用）见站点「项目脚手架 → 空值语义」。
  说明：**只加注解不加校验是危险的**——注解一旦与实际可空性不符就是「注解说谎」，比不标注更容易误导
  IDE 与静态分析，故注解与检查器必须同时落地。

### 变更

- **依赖与工具链升级（含两处大版本迁移）**：
  - **Testcontainers 1.20.4 → 2.0.5**：2.0 是有 API 变更的大版本，迁移点为三处——
    模块改名（`org.testcontainers:mysql` → `testcontainers-mysql`、
    `junit-jupiter` → `testcontainers-junit-jupiter`）、包迁移
    （`org.testcontainers.containers.MySQLContainer` → `org.testcontainers.mysql.MySQLContainer`）、
    以及 `MySQLContainer` **不再是泛型**（`MySQLContainer<?> x = new MySQLContainer<>(...)` 需去掉类型参数）。
    已在真机容器下跑通全部集成测试（MySQL/Redis/Nacos/Sentinel 均由 2.0 正常拉起）。
  - **NullAway 0.11.3 → 0.14.1**：新版收紧两类检查，全仓仅多出 4 处并已修复——
    ① **数组类型的 JSpecify 注解位置**（`@Nullable byte[]` 注解的是**元素类型**，数组本身可空须写
    `byte @Nullable []`，方法返回同理 `String @Nullable []`）；② 可空实参传入非空形参
    （`cancel(registry.remove(jobId))`，方法体本就判空，形参改为可空即可）。
  - **ArchUnit 1.4.1 → 1.5.0**（测试期依赖，35 项架构约束测试全绿）。
  - 其余：Bouncy Castle、commons-io 2.22.0、maven-shade、maven-enforcer、
    `actions/setup-node` v7、`github/codeql-action` v4、`actions/setup-java` v5。
  - ⚠️ **`error_prone_core` 暂不升级**：2.50.0 在本项目的编译参数下**插件初始化即抛异常**
    （`ErrorProneJavacPlugin.init` → `BaseErrorProneJavaCompiler.checkAddTypeAnnotationsToSymbol`），
    此时日志中的「0 违规」只是分析未运行的假象，需单独调研新版 Error Prone 的调用方式后再升级。
- **Dependabot 分组补强**（防「同族依赖版本错配」）：新增 `analysis` 组（Error Prone + NullAway + JSpecify
  必须同批升级，二者存在版本耦合）；前端仓库补齐运行时生态分组（`@tiptap/*`、Vue 运行时与编译器）——
  此前这类包不在任何分组内会各开一个 PR，曾出现「只升 `@tiptap/starter-kit` 而 core 停留在旧版本，
  导致类型增强失效」的问题。
- **发布前置门禁脚本 `tools/preflight.sh`**：`-Prelease` 会让承载非发布模块的 `dev-only` profile 失效，
  架构约束测试因此不进入发布反应堆（这是为了让未签名产物不混进 Central 上传包），副作用是
  **发布构建本身不再跑铁律门禁**。新增脚本一次跑全**五道**门禁（全量构建含 35 项架构测试、
  NullAway 空值语义、依赖版本收敛、集成测试、配置元数据漂移），且 Docker 不可用时**显式失败**而非静默跳过 IT，`RELEASING.md` 第 3 步已改为调用它。
- **测试基座新增 Nacos 容器支持**（`ypbin-starter-test`）：`ContainerSupport.nacosServerAddress()`
  统一「外部地址优先 → 容器回退 → 条件跳过」，新增 `@EnabledIfNacosAvailable`。
  容器模式细节全部收敛进基座：与部署对齐的镜像版本、**8848/9848 必须绑定到相隔 1000 的连续宿主端口**
  （客户端固定按「服务端口 + 1000」连 gRPC，随机端口会导致 `Client not connected, current status:STARTING`）、
  Nacos 3 镜像强制的鉴权三件套、以及用「监听端口」而非 Nacos 3 已移除的 v2 健康路径做就绪探测。
- **跨服务 Feign 调用在 CI 真正被覆盖**（cloud-core）：`FeignCrossServiceIT` 由「必须显式提供
  `-Dypbin.it.nacos-addr` 否则跳过」改为容器化（`@EnabledIfNacosAvailable` + `@DynamicPropertySource`），
  本机与 CI 均真跑；顺带清理其内联全限定名。
- **NacosDiscoveryIT 去重**（cloud-nacos）：删除内联的容器/端口/鉴权逻辑，改用共享基座。
- **Controller 极薄落地**（extension-crud）：`CrudController` 的 4 个私有反射方法下沉至新增的
  `crud.support.CrudReflectSupport`，主类 364 → 289 行且不再含私有方法。
- **架构门禁 20 → 35 项**（`ypbin-starter-architecture-tests`）：
  - 新增 5 条：`@Transactional` 只能标注在 public 成员；每个 `@ConfigurationProperties` 前缀必须有配置元数据；
    禁裸 `java.util.Date`；Controller 单文件 ≤400 行且不得含私有方法；实体 `equals/hashCode` 必须且仅基于主键 id；
    集合返回类型的方法不得返回 `null`；
  - 新增 3 项一致性/健壮性门禁：模块发布清单一致性（见修复）、源码剥离后大括号必须平衡、文本块剥离正确性。
- **集合返回 null 消除**（cloud-gateway）：`NacosRouteInitializer#parseRoutes` 原以 `null` 表达
  「配置解析失败 → 保留现有路由」，与「集合不得返回 null」冲突；改用 `Optional<List<RouteDefinition>>`
  表达同一语义（调用方仍为「空即保留现有路由」，防止误清全量路由的安全性语义不变）。
- **恢复「发布后推进开发版本」的版本卫生**（构建配置 / 工具链）：按 `RELEASING.md` 第 6 步，正式版发布后应把根 pom
  的 `<revision>` 推进到下一迭代快照。3.0.0 发布时漏了这一步，master 便在**已发布坐标**下继续累积行为改动——
  本机 `~/.m2` 的 `3.0.0` 与中央仓库的 `3.0.0` 同名不同内容，宿主（ypbin-admin）在自己机器上编译时解析到的
  是「从未发布」的代码。现 `<revision>` 为 `3.1.0-SNAPSHOT`；同时把**项目生成器与 `revision` 解耦**：
  写入生成项目的是 CHANGELOG 里的「最新已发布版本」（解析不到才回退 `revision` 并告警），保证生成的骨架
  依赖已发布坐标。本地旧的 `3.0.0` 产物已删除并改从中央仓库解析（已核验重新解析到的 `3.0.0` 与 tag 内容一致）。
  `RELEASING.md` 第 6 步补上了「这一步不能省」的原因说明。

### 修复

- **空值语义静态检查（NullAway）覆盖全部 33 个含主源码模块**：本轮补齐最后 3 个模块
  `storage`(31) / `log`(40) / `security`(53)，至此所有模块均在 CI 门禁下做空值检查，
  累计修复 300+ 处。三类典型修法：框架/构建器填充的字段（配置绑定、模型 setter、Jackson 反射实例化）
  按类标注 `@SuppressWarnings("NullAway.Init")` 并写明原因；真实可空契约补 `@Nullable`
  （接口/实现/getter 同步，避免只改一处）；懒初始化静态持有器统一改「可空字段 + 局部变量双重检查」。
  另有若干**契约修正**：`JobDefinition` 触发方式缺失时显式抛错、`LicenseCheckAspect` 拿不到授权内容
  时显式失败（不静默跳过联机回验）、`SensitiveType` 策略缺失时显式抛错、
  联机校验签名字段缺失时回落空串上报（服务端验签必然失败，fail-closed）。
  踩坑记录：Java 类型注解不能写在限定类型前——`@Nullable A.B` 会被判为注解外侧限定符而编译报错，
  须写成 `A.@Nullable B`。

### 修复

- **日志注入（log injection）加固**：新增 `cn.ypbin.starter.core.util.LogSanitizer`——把用户可控值
  （URL、请求头、查询参数、文件名、AccessKey 等）写入日志前统一替换换行/制表/控制字符并限制长度，
  避免攻击者用换行在日志里**伪造日志行**（污染审计与告警，例如伪造一条「登录成功」）。
  已应用到 16 处上报点（`GlobalExceptionHandler`、`AccessLogAspect`、`IdentityHeaderFilter`、
  `RepeatableReadRequestWrapper`、`SignChecker`），并附单元测试覆盖 CRLF/控制字符/null/超长截断。
  admin 侧因仍依赖已发布的 starter 3.0.0（不含本类），在 `ypbin-common` 放置同语义实现并注明
  「升级到 starter 3.1.0 后删除本类、改用 starter 版本」，避免两处实现漂移。
- **空值语义静态检查再推广 16 个模块**（累计 **21 个模块**）：api-crypto / api-doc / async / captcha /
  cloud-loadbalancer / cloud-nacos / cloud-observability / cloud-sentinel / excel / extension-crud /
  extension-datapermission / i18n / sensitive-words / social / test / xxljob。本轮修出 **59 处**
  （累计 113 处）。推广已工具化：`node tools/rollout-nullaway.mjs <模块…> | --all-pending`
  自动完成「推导包根 → 生成 `@NullMarked` package-info → 声明 `nullaway.packages` 与 jspecify 依赖」
  （幂等），CI 按属性自动发现参与模块，**新增模块无需改 CI**。
  其中值得单列的三处**契约修正**（不只是补注解）：
  - `R.ok(T data)` → `R.ok(@Nullable T data)`：同类工厂 `R.ok()` 本就直接把 `null` 传给构造器，
    参数声明为非空与实现不符；
  - `BaseService#page(PageQuery, Wrapper)` 与 `SocialRequestRegistry#remove`：null 分别是
    「无条件查询」与「此前未注册」的既有语义，接口同步标注 `@Nullable`；
  - `CrudController#toEntity`：原「入参为 null 就静默返回 null」改为**显式抛错**（入参由
    `@RequestBody` 保证非空，为空即编程错误）——静默返回 null 正是铁律禁止的静默降级；
    `toResp` 保留「查无记录透传 null」的语义并显式标注。
  另有三类框架语义按类标注 `@SuppressWarnings("NullAway.Init")`（`@ConfigurationProperties`
  构造后绑定字段），以及 Spring Cloud `ServiceInstance#getMetadata` 可空 → 收敛为「空即空表」。
- **依赖版本收敛缺陷（2 处真实分叉，由新增的 enforcer `dependencyConvergence` 门禁发现）**：
  Maven 对「同深度、不同版本」的传递依赖按**声明顺序**择一，既不确定也无提示，宿主可能拿到与库
  构建时不同的版本。实测发现并修复：
  - `commons-io`：POI 5.5.1 / poi-ooxml 5.5.1 要 **2.21.0**，而 commons-csv 1.14.1 与
    commons-compress 1.28.0 要 **2.20.0** → 统一钉到 2.21.0（POI 构建时所用版本）；
  - victools `jsonschema-generator`/`-module-jackson`/`-module-swagger-2`：Spring AI 2.0
    （spring-ai-model）要 **5.0.0**，而 spring-ai-openai → openai-java-core 4.39.1 要 **4.38.0**
    → 统一钉到 5.0.0（Spring AI 自身期望的版本）。
  两处均钉在 `ypbin-starter-dependencies` 的 `dependencyManagement`，并新增可执行门禁
  `mvn -Pdep-convergence validate`（CI 与 `tools/preflight.sh` 均已接入）。
  变异验证：撤掉任一钉版本 → 门禁立即红并打印冲突路径；还原 → 全 40 模块通过。
- **CI 的 NullAway 门禁此前是「假绿」（空转）**：Error Prone 只在 javac 真正执行时生效，而 CI 在该步骤
  之前已把全部类编译好（`clean test` → `install -DskipTests`），于是 `compile` 直接输出
  「Nothing to compile - all classes are up to date」并成功返回——检查一次都没跑。已改为 `clean compile`
  强制重编译，并加**空转自检**：输出里一旦出现「Nothing to compile」就以失败退出，避免今后有人误删
  `clean` 又悄悄变回假绿。已用变异验证：注入一个必然违规的探针 → 门禁红并打印 NullAway 错误；
  撤掉探针 → 门禁绿且日志显示确实编译了 71 个源文件。`tools/preflight.sh` 同步修复。
- **空值语义静态检查推广到 4 个模块**（cache / data / web / cloud-core，共 39 处）：
  配置收敛为父 pom 的一个可复用 `nullaway` profile——参与模块只需在自己的 `<properties>` 里覆盖
  `nullaway.packages` 并放一个 `@NullMarked` 的 `package-info.java`，CI 步骤按此自动发现参与模块。
  修出的问题分三类：①**真实可空却标注非空**（`CacheService#get`/`getOrLoad` 未命中返回 null、
  `XssCleaner#clean`/`FieldEncryptor#encrypt` 的「null 进 null 出」、MyBatis 的 `getNullableResult`、
  Spring Data `RedisSerializer` 的可空契约等，统一补 `@Nullable` 让注解与实现一致）；
  ②**框架填充字段**（`BaseEntity` 的 `id`/审计字段、`DataProperties.Encrypt#key`）由 MyBatis-Plus 填充或
  Spring Boot 构造后绑定，不经构造器初始化，按字段/类标注 `@SuppressWarnings("NullAway.Init")` 并写明原因；
  ③**静态持有器**（`CacheUtils`/`RedisUtils`/`FieldEncryptorHolder`）改为「可空字段 + 局部变量双重检查」，
  既通过检查，又让原有的判空逻辑被静态校验。
- **`TreeUtils.build` 实际是 O(n²)**（core，由独立代码审查发现——此前用基准得出的「线性」结论是错的）：
  根判定 `nodes.stream().noneMatch(...)` 在逐节点循环里线性扫描父节点，最坏形态（父节点排在列表末尾）
  `getId()` 调用量达 ≈1.0·n²（n=4000 时约 1600 万次，已用调用计数独立复现）。改为预建 ID 集合一次，
  实测降到约 2n（n=16000 亦 <6n），Javadoc 的 O(n) 声明这才成立。
  **教训**：当时基准用 `rootId * 1_000_000 + child` 造节点 ID，子 ID 与根 ID 撞号导致扫描提前命中，
  把最坏形态掩盖成了线性——**用来自证复杂度的手段本身也会骗人**。现基准覆盖两种形态，并新增
  **确定性调用计数守卫**（`TreeUtilsTest#buildShouldBeLinearInNodeCount`，按调用次数而非挂钟断言）。
- **架构门禁自身的边界缺陷**（architecture-tests，同样由审查发现）：
  - 源码剥离器不支持文本块：内容含奇数个引号会把**文本块之后的代码整段吞掉**，使所有消费剥离文本的规则
    静默失明（现正确跳过文本块，并新增「剥离后大括号必须平衡」断言把静默失明变成显式失败）；
  - 「集合返回 null」规则：漏判「注解与签名同行」「参数含注解数组 `@Foo({1,2})`」「raw 集合类型」
    （均已修，`Optional<集合>` 的口径也已写进文案）；**已知边界**：方法体内嵌套类型（匿名类/局部类）里的
    `return null` 仍会被计入外层方法——源码扫描不区分嵌套类型归属，已在规则文案中显式声明；
  - Controller 私有方法规则同样漏判「注解与签名同行」（已修）；
  - 实体等值规则把合法的 `@EqualsAndHashCode(of = "id")` 误判为违规（已放行）；
  - 禁裸 `Date` 规则被 `import java.util.*;` 绕过（已覆盖通配导入下的裸 `Date` 记号）；
  - 以上边界均已加入规则有效性自检样例。
- **非发布模块缺一致性门禁**（architecture-tests 新增 `ModulePublishingTest`）：此前只靠约定「非发布模块放进
  `dev-only` profile」，新增模块若写进顶层 `<modules>` 仍会静默混进 Central 上传包。现由测试强制：
  凡 `pom` 声明 `maven.deploy.skip`/`gpg.skip` 的模块，不得出现在顶层 `<modules>`，且必须由 `dev-only`
  profile 承载（已用变异验证：把模块挪回顶层即构建失败）。
- **发布包混入非发布模块**（构建配置）：`ypbin-starter-architecture-tests` 仅设 `maven.deploy.skip=true`，
  但 Central 发布插件以 `extensions=true` 接管 deploy 生命周期、不读取该属性，导致其空 jar 被一并打进上传包；
  而该模块 `gpg.skip=true`（无 `.asc` 签名）且无 sources/javadoc，会让整个 deployment 校验失败。
  修复：release profile 的 `excludeArtifacts` 修正为**只用 artifactId**（插件实现是
  `excludeArtifacts.contains(artifact.getArtifactId())`），并把非发布模块统一改由根 pom 的
  `activeByDefault` profile（`dev-only`）承载——`-Prelease` 会使其失效，模块不进入发布反应堆
  （`-Psbom` 显式带回以保证 SBOM 完整；注意 `-Prelease`/`-Prelease,it` 因此不会执行架构门禁，
  发布前的铁律检查由 CI 与 tag 流程保证）。
- **CRUD 反射辅助跨包访问失效**（extension-crud）：4 个私有反射方法下沉到 `crud.support.CrudReflectSupport` 后，
  与原实现同包时可访问的**包级私有** DTO/实体变为 `IllegalAccessException`；已在 `instantiate` 与 `writeId`
  中对不可访问的构造器/setter 调用 `setAccessible(true)`，行为既恢复兼容又比原来更宽。
- **上下文未就绪时的无信息 NPE**（core，由 NullAway 发现）：`SpringUtils` 的 `getBean(Class)`、
  `getBean(String, Class)`、`getEventPublisher()`、`getEnvironment()` 原先直接解引用尚未赋值的
  `applicationContext`；改为统一的 `requireApplicationContext()` 断言（见上方破坏性变更）。
- **空值契约显式化**（core）：`SpringUtils#getApplicationContext`/`getProperty`、`TreeUtils#findNode`
  （未找到为 null）、`RequestIdUtils#sanitize`（不合法为 null）、`R#message`/`R#data`（允许为空）等
  原本只在 Javadoc 写明的可空语义，补上 `@Nullable` 变成机器可校验的契约。

## [3.0.0] - 2026-09-13

**重大版本：Jackson 3 全面对齐、Spring Boot 4.1 / Spring Framework 7 新特性落地、脚手架工程化能力，
以及租户 fail-closed 等安全加固。升级前请先读下方「破坏性变更与迁移」，并参考站点
`guide/starter/migration-2x-to-3x`。**

### ⚠️ 破坏性变更与迁移

- **租户隔离改为 fail-closed**（extension-tenant）：新增 `ypbin.tenant.fail-on-missing-tenant`，**默认 `true`**。既无显式绑定也无 `TenantProvider` 返回值时，查询不再静默查空（旧实现返回 `NullValue` 会拼出 `tenant_id = NULL`，查询恒空、写入 NULL 租户后无法再查出），而是抛业务异常（业务码 409）并提示改用 `@TenantIgnore`。
  - **迁移**：登录、匿名分享、定时任务等本无租户上下文的路径需显式 `@TenantIgnore` 或 `TenantContext.executeIgnore`；出现「缺少租户上下文」说明该路径漏声明，应补声明而非把开关关掉。确实需要「无租户即跨全租户查询」的场景可显式置为 `false`（不推荐）。
- **网关鉴权放行范围收窄**（cloud-gateway）：默认 `exclude-paths` 不再包含 `/actuator/**`，改为仅 `/actuator/health`、`/actuator/health/**`、`/actuator/info` 与 API 文档路径。
  - **迁移**：依赖经网关访问其它 actuator 端点的宿主需显式声明（建议仅放行 health/info）。
- **Feign fallback 不再回传底层异常文案**（cloud-core）：`RFeignFallbackFactory` 改为返回稳定文案（默认「远程服务暂不可用，请稍后重试」）或调用方显式传入的文案，避免泄露目标主机/端口/类名等内部细节；完整堆栈仅落服务端日志。
  - **迁移**：需要特定提示的调用方改用 `fail(cause, "自定义文案")`。
- **Sa-Token 会话序列化切至 Jackson 3**（dependencies）：`sa-token-redis-jackson`（绑定 Jackson 2）替换为 `sa-token-redis-template` + `sa-token-jackson3`。auth 与 gateway 必须同时升级；Redis 存量会话可能无法反序列化，升级后用户需重新登录。

### 变更
- **Jackson 2 运行时全面移除**（json/cache/cloud-core/cloud-sentinel/log/license）：缓存值序列化改用 Spring Data Redis 4 的 `GenericJacksonJsonRedisSerializer`（Jackson 3），Feign 错误解码、限流拒绝响应统一改用 `tools.jackson`；`ypbin-starter-json` 移除 Jackson 2 定制器与 `spring-boot-jackson2`/`jackson-databind:2`/`jackson-datatype-jsr310` 依赖，合并为单一 Jackson 3 `JsonMapperBuilderCustomizer`。
  - 说明：Jackson 3 官方**保留** `com.fasterxml.jackson.annotation` 注解包（依赖注释 *Annotations remain at Jackson 2.x group id*），`@JsonIgnore`/`@JsonInclude`/`@JacksonAnnotationsInside` 等 import 无需改动。注意 Jackson 3 的 `JacksonException` 继承 `RuntimeException`（Jackson 2 为受检 `IOException`），自定义序列化代码的 catch 子句需调整。
- **Feign 超时默认注入**（cloud-core）：无条件注入 `connect-timeout=5s`、`read-timeout=10s`（即使关闭熔断也生效），并把 resilience4j TimeLimiter 由 10s 调整为 15s，确保读取超时先于熔断取消触发、不再留下悬挂连接。
- **联机校验改为声明式外部 API 客户端**（license）：`HttpRemoteVerifyProvider` 由手写 JDK `HttpClient` 迁移为 `@HttpExchange` 接口 + `RestClient` + `HttpServiceProxyFactory`；签名参数、超时（连接/读取）与三桶裁决语义完全不变，原有 17 项用例全绿并新增 3 项请求参数断言（签名四件套齐全、空 `fingerprint` 必须省略）。**选型约定**：服务间调用用 Feign，外部第三方 API 用 `@HttpExchange`。
- **集合字面量统一**：20 处 `Collections.emptyXxx/singletonXxx` 改为 `List.of/Map.of/Set.of`；架构约束测试新增防回归规则（含正则有效性自检）。
- **废弃 API 全量清零**（全仓，`-Xlint:deprecation` 主源码零告警）：
  - **`EnvironmentPostProcessor` 包迁移**：Spring Boot 4.1 起 `org.springframework.boot.env.EnvironmentPostProcessor` 废弃待移除，迁移至 `org.springframework.boot.EnvironmentPostProcessor`（方法签名不变）。⚠️ **接口与 `META-INF/spring.factories` 注册键必须同时改**——Boot 4.1 仍能兼容旧键，只改接口不改键会「编译通过但默认值静默失效」。已加双重门禁：源码级注册校验（`SourceConventionTest`）+ 用 `SpringFactoriesLoader` 直接加载的运行时可见性测试（`RegistrationDiscoveryTest`）。
  - **空值注解迁移到 JSpecify**：Spring Framework 7 废弃 `org.springframework.lang.NonNull`/`Nullable`（包级已改用 `@NullMarked`），自研 API 的语义注解改用 `org.jspecify.annotations.*`（`jspecify` 版本由 `spring-boot-dependencies` 管理）；继承框架接口的冗余 `@NonNull` 直接删除。
  - **`ThreadLocalAccessor.reset()`**（context-propagation 1.1 废弃）改为覆写无参 `setValue()`——默认实现即委托 `reset()`，语义等价且不再触发废弃告警。
  - **`RestClient.Builder.messageConverters(Consumer<List>)`** 改为 `configureMessageConverters(Consumer<ClientBuilder>)`。注意**不能**顺手换成 `withJsonConverter()`：它用 `MediaType#equalsTypeAndSubtype` 校验，宽容媒体类型（`*/*`）会被直接判为非法参数，故仍需走列表配置。
  - **测试基座**：`LettuceConnectionFactory#setPassword(String)`（Spring Data Redis 4.1 废弃）改为经 `RedisStandaloneConfiguration` + `RedisPassword` 注入；JSON 相关测试统一改用 Jackson 3 的 `JacksonJsonHttpMessageConverter`；MD5 旧算法的兼容性覆盖用例显式 `@SuppressWarnings("deprecation")` 并注明意图。
  - **消费方示范**（admin）：MyBatis-Plus 3.5.17 起 `BaseMapper.selectBatchIds` 废弃（退化为委托 `selectByIds` 的 default 方法），3 处调用统一改为 `selectByIds`。
- **集成测试统一按容器模式验证**（全仓）：`mvn -Pit verify` 现可在一台有 Docker 的机器上真跑全部 IT（Redis/Nacos 容器 + Sentinel 真启动 Web），无需外部中间件；`FeignCrossServiceIT` 仍要求显式提供 `-Dypbin.it.nacos-addr`，未提供则跳过。

### 安全
- **身份头透传来源校验**（cloud-core）：新增 `ypbin.cloud.feign.trusted-source-token`（默认空=不校验，启动告警）与 `identity-headers`；启用后不可信来源的身份头不再二次透传，防止直连服务伪造身份后经 Feign 放大越权。
- **链路 ID 防日志注入**（core/gateway/observability）：新增 `RequestIdUtils`，对客户端 `X-Request-Id` 校验长度（≤128）与可见 ASCII，含 CRLF/控制字符/ANSI 转义或超长时丢弃并重新生成。
- **灰度版本白名单**（cloud-loadbalancer）：新增 `ypbin.cloud.loadbalancer.allowed-versions`，未在白名单内的请求头版本值一律忽略，防止把流量导向未加固实例。
- **License 快查时钟回拨检测**（license）：断言路径 5s 节流快查补上时钟回拨检测，回拨超容差即锁定不可用（原实现仅全量 `evaluate()` 检测）。

### 新增
- **项目生成器与四档预设**（`tools/ypbin-init.mjs`）：`api-only`（纯 REST API）/ `monolith`（单体：Web+数据+缓存+安全）/ `microservice`（契约 + 实现双模块）/ `worker`（非 Web 任务进程）。生成即含可运行启动类、示例接口/任务、单元测试、README、`.gitignore`，版本取自 starter 根 pom 与 Spring Boot 基线；四个预设均实测「生成后 `mvn test` 通过」。
- **供应链合规**：新增 `-Psbom` profile 生成 CycloneDX SBOM（聚合 483 组件，specVersion 1.6），CI 归档为构建产物；四仓统一加入 `.github/dependabot.yml`（Maven/npm + GitHub Actions，按 Spring 族与测试族分组）。
- **网关身份头签名显式化**：`ypbin.gateway.auth.trusted-source-token/trusted-source-header` 由网关在签发身份头时同时写出标记；cloud-core 新增 `ypbin.cloud.feign.require-trusted-source`（默认 false 仅告警；置 true 时未配置密钥直接拒绝启动），标记头已加入默认透传白名单以保证二次 RPC 不丢身份。admin 的 gateway/system/ai Nacos 配置与 `install.sh`（自动生成 `GATEWAY_SIGN_TOKEN`）已接入并默认启用。
- **测试基座 `ypbin-starter-test`**：提供 `ContainerSupport`（外部实例优先 → Docker 容器回退 → 条件跳过）、`RedisIntegrationTestSupport`、`MySqlIntegrationTestSupport`，以及 `@EnabledIfRedisAvailable` / `@EnabledIfMySqlAvailable` 条件注解。同一套集成测试在「本机已有中间件」「本机有 Docker」「两者都没有」三种环境下都能合理工作（跳过而非假失败）；宿主以 `test` 作用域引入。
- **集成测试统一门禁**：surefire 默认排除 `**/*IT.java`，新增全局 `-Pit` profile 由 failsafe 执行 IT；CI 增加独立的「集成测试（Testcontainers）」job（GitHub runner 自带 Docker，真实拉起 Redis/MySQL）。
- **架构约束测试模块 `ypbin-starter-architecture-tests`**（不发布）：用 ArchUnit 把编码铁律变为构建失败——分层依赖（L1 不得依赖 L2/L3、L2 不得依赖 L3）、`@Bean` 覆盖语义（白名单外必须有 `@ConditionalOnMissingBean`）、`@Transactional` 显式 rollbackFor、禁字段注入、禁 `printStackTrace`/`System.out`；字节码不可见的三条（禁内联全限定类名、Lombok `@Data` 边界、`@AutoConfiguration` 注册）改由源码扫描校验。含**规则有效性自检**（合成违规类反向验证），避免规则写错却永远通过。
- **方法级弹性能力**（core）：新增 `ypbin.resilience.enabled`（默认 true）启用 Spring Framework 7 内建的 `@Retryable` / `@ConcurrencyLimit`（`org.springframework.resilience.annotation`），**无需再引入 Spring Retry 或 Resilience4j** 即可对任意 Bean 方法声明重试与并发限制；注解驱动，未使用注解则零开销。
- **API 版本管理**（web）：新增 `ypbin.web.api-version.*`（默认关闭），支持 `@GetMapping(value = "/user", version = "1.0")` 与请求头/查询参数/路径段三种解析方式、缺省版本与支持版本清单。
- **`InetAddressFilter` SSRF 防护**：starter 侧无用户 URL 抓取路径（`DocumentLoader` 只处理字节流），存量手写地址校验由消费方（ypbin-admin AI 知识库导入）改用 Spring Boot 4.1 的 `InetAddressFilter.externalAddresses()`，覆盖含 CGNAT 在内的特殊用途网段。**注意不可对出站客户端全局套用**，否则会切断 `lb://` 内网服务调用。

### 修复
- **`BaseEnum` 落库「扫描 0 命中」静默降级**（data）：`BaseEnumScanner` 默认只扫 `cn.ypbin`，宿主业务包名不同（或拼错）时**扫描 0 个枚举、无任何告警**，所有 `BaseEnum` 静默按 `name()` 落库——与本能力「按 value 存储」的契约不符，且与其它服务/前端按 value 约定的数据不一致（违反「禁静默降级」）。
  - 启动期显式区分两种「0 命中」：classpath 上**没有任何** `BaseEnum` 实现 ⇒ `INFO`（宿主未用该能力，正常，不制造噪音）；classpath 上**有实现但都不在** `scan-packages` 内 ⇒ **`WARN`**（真正的配置错误），文案含实际生效的 `scan-packages`、实现数量与示例类名、以及要修改的配置项 `ypbin.data.base-enum.scan-packages`——可据此直接修正。
  - `BaseEnumScanner` 新增 `scanAll()`（不带包过滤的全 classpath 扫描）用于上述判别；**成本上限保护**：全量扫描只在「按配置扫描 0 命中」这一分支触发一次，正常宿主（能命中）不付这份启动成本。
  - 新增 `BaseEnumScanWarningTest` 5 用例：命中⇒注册数正确且无 WARN、有实现但包名错⇒WARN 且注册 0 个、WARN 含可操作配置项名、示例列表限量不刷屏、完全无实现⇒只 INFO 不 WARN（防噪音回归）。
  - `docs/MODULES.md` 的 data 一节补充该配置陷阱与 WARN 语义表。

### 性能
- **单体模式操作日志的会话读取 2 次 → 1 次**（security）：`SessionLogClientProvider#getCurrentClient` 原先无条件「先 `getUserIdSafely()`（内部读会话取 loginId）→ 再 `StpUtil.getSessionByLoginId(userId, false)`（又读一次账号会话）」，单体模式下同一次日志采集读了 **2 次**会话——而单体模式的 `LoginUser` 本来就在当前 token 会话里，第二次读纯属多余。改为按模式分支：**单体模式**直接 `UserContext.getLoginUser()`（1 次会话读，不再跨 loginId 查账号会话）；**身份头模式保持不变**仍按 loginId 读账号会话（身份头只有 id/username/tenantId/deptId/roles，不含 client 三元组，且下游服务无 token 会话可读——这一次不能省）。失败语义完全保持（读会话异常/类型不可识别 ⇒ `log.error` 带完整堆栈并返回空；三元组未回填 ⇒ 返回空不记错误）。类注释以表格写明两种模式各读几次会话，作为该性能约定的依据。新增 `SessionLogClientProviderSessionReadCountTest` 7 用例，用 `mockStatic(StpUtil.class)` **计数**断言：单体模式 `getSessionByLoginId` 调用次数为 `never()`、`getSession()` 恰为 1 次；身份头模式仍 `times(1)` 读账号会话。**已用变异测试证伪**：把实现改回旧的二次读取逻辑后，两条计数用例立即变红（`Wanted but not invoked`），说明断言确有拦截力、非遗漏通过。

- **向量库落盘消除 O(N²)**（ai）：抽出 `PersistCoordinator` 统一落盘——并发合并（单飞 + 脏标记循环复查，保证最后一次变更必落盘）+ 原子替换（先写 `.tmp` 再 `ATOMIC_MOVE`，避免半个 JSON 导致下次启动加载失败）+ 可选防抖 `ypbin.ai.rag.persist-debounce-ms`（默认 0 写透，设为正值可把顺序 N 次变更合并为约 1 次；正常关闭强制 flush）。新增 `PersistCoordinatorTest`（并发不丢数据、防抖合并、原子替换无残留、失败清理）。

### 修复
- **缓存值序列化不可变集合失败**（cache）：JDK 不可变集合（`List.of()`/`Map.of()`/`Set.of()`/`Stream.toList()`）为 final 类型，`As.PROPERTY` 形态无法写入多态类型标识，序列化器会静默丢弃类型信息，读回时抛 `SerializationException`（缺少类型 id）；可变集合（`ArrayList`/`HashMap`）不受影响。新增 `ImmutableCollectionNormalizer` 在写入前把集合规范化为 `ArrayList`/`LinkedHashMap`/`LinkedHashSet`（语义等价）。本项目自身大量使用 `List.of()`/`toList()`，该问题会在读缓存时必现，属必修项。
  - 该缺陷由真实 Redis 往返集成测试发现（`RedisJacksonJsonRoundTripIT`，默认跳过、设 `YPBIN_TEST_REDIS_PASSWORD` 后运行）；同时锁定了 POJO、不可变 List/Set/Map、`toList()`、空集合与嵌套集合各形态。
- **AI 可选依赖装配**（ai）：`JdbcMemoryConfiguration` 补类级 `@ConditionalOnClass(JdbcChatMemoryRepository.class)`，避免开启 `type=jdbc` 但未引依赖时以 `NoClassDefFoundError` 崩溃；`simpleVectorStore` 的 `AiEmbeddingConfigResolver` 改 `ObjectProvider` 并在缺失时给出可操作错误。
- **CRUD 主键写入快速失败**（extension-crud）：`CrudController.setEntityId` 原先在找不到 `setId` 时静默跳过，可能导致无主键或以请求体中被篡改的主键执行 `updateById`；改为 fail-fast，并按参数类型兼容匹配（`setId(Long)` 也可接收 `Serializable` 主键）。
- **网关 Swagger 聚合阻塞上限**（cloud-gateway）：`block()` 加 10s 上限，路由表未就绪时不再无限阻塞启动。
- **业务异常解包**（web）：全局异常处理器沿 cause 链解包（上限 10 层），修复 MyBatis 等框架包装 `BusinessException` 后（如租户 fail-closed 异常）被降级为泛化「系统内部错误」500、丢失可操作提示的问题。
- **内联全限定类名**（async）：`AsyncUtils.schedule` 内联 `java.time.Instant` 改为顶部 import（由新增的源码规范测试发现，全仓仅此一处）。
- **模块依赖管理缺口**（dependencies）：`ypbin-starter-xxljob` 未登记在父 pom 的 dependencyManagement 中，导致内部模块引用时缺版本；已补齐。
- **License 指纹缓存**（license）：`MachineFingerprint.current()` 增加进程内缓存，避免每次 `@LicenseCheck(online=true)` 都枚举网卡与解析主机名。
- **集成测试门禁失效与两处 IT 陈旧**（cloud-nacos/cloud-sentinel）：
  - `cloud-nacos`、`cloud-sentinel` 残留模块级 `it` profile，把 `*IT.java` 交给 **surefire** 执行（还顺带重跑 `*Test.java`），绕过了根 pom 统一的「surefire 排除 IT / `-Pit` 交 failsafe」门禁。已删除模块级 profile 与重复的 compiler/surefire 覆盖，所需测试依赖改为常驻 `test` 作用域。
  - `NacosDiscoveryIT` 容器模式必然失败：镜像硬编码 `nacos-server:v2.4.3` 与客户端 3.1.1 大版本不符，就绪探测路径在 Nacos 3 已不存在，且 Nacos 客户端固定按「服务端口 + 1000」连 gRPC，而 Testcontainers 默认把 8848/9848 映射成互不相干的随机端口（表现为 `Client not connected, current status:STARTING`）。改为取 `ContainerSupport.NACOS_IMAGE`（与部署同为 v3.2.4）、按 `forListeningPorts` 等待、把 8848/9848 绑定到一对相隔 1000 的连续空闲宿主端口，并补齐 Nacos 3 镜像强制的鉴权三件套（`NACOS_AUTH_TOKEN`/`NACOS_AUTH_IDENTITY_KEY`/`VALUE`，随机生成、`NACOS_AUTH_ENABLE=false` 故无需口令）。
  - `SentinelFlowIT` 无法编译：`TestRestTemplate` 已随 Spring Boot 4 移除。改用 `@LocalServerPort` + `RestClient`，并关闭默认状态码错误映射，使被限流返回 200 或 429 都能取到响应体断言；同时修掉 `@org.springframework.context.annotation.Bean` 内联全限定名。

## [2.2.3] - 2026-09-09

**独立复审整改**（2.2.2 发布后由三仓交叉复审产出，详见提交记录）。

### 修复
- **可重复读超限响应契约化**（web）：请求体超过缓存上限（413 语义）在 Filter 层直接写回统一 `R` 结构（HTTP 200 + `code=413`）——此前抛异常发生在进入 MVC 层前、`@RestControllerAdvice` 捕获不到，宿主会退化成容器 500。
- **`max-body-bytes` 装配期校验**（web）：取值限定 `(0, 64MB]`，非法配置启动即失败，杜绝 `Long` 边界溢出导致请求体被静默读空的退化路径。
- **`@PlatformAccess` 双形态取用户**（security）：改经 `UserContext`（微服务身份头优先、Sa-Token 会话回退），修复身份头默认关闭后单体形态平台资源被误拒的问题；配套装配回归测试锁定身份头默认不装配的安全语义。
- **Nacos 路由应用超时**（gateway）：路由 delete-all→save-all 应用带 10s 超时上限，防路由存储挂起时无限阻塞；失败日志如实描述"可能部分应用/清空"，不再误导性声明仍在生效。
- **多级缓存过期语义**（cache）：`expire()` 在 L2 无该键时不广播仅清理本地残留，避免无效广播与 L1 抖动。

## [2.2.2] - 2026-09-09

**全仓体检安全加固与健壮性修复**（基于 ypbin 四仓 2026-09-08 审计结论，详见 ypbin 母仓 `AUDIT-2026-09-08.md`）。

### 安全
- **身份头信任默认关闭**（security）：`ypbin.security.identity.enabled` 由默认开启改显式开启（`matchIfMissing=false`），未位于可信网关之后的宿主默认不信任外部 `X-User-Id/X-Roles` 头；装配状态有启动日志。⚠️ 微服务宿主需显式配置开启。
- **审计人双形态**（security）：`SecurityAuditorAutoConfiguration` 委托 `UserContext`（身份头优先、Sa-Token 会话回退），修复微服务形态下审计字段恒空的缺陷。
- **`@PlatformAccess` 默认拒绝**（security）：`PlatformUserChecker` 默认实现改为拒绝（fail-closed），未登录直接拒绝，杜绝"看似受保护实则放行"。
- **密码错误锁定升级**（security）：失败计数叠加账号全局维度（防轮换 IP 绕过），账号维锁定时长更长；`getLockStatus` 账号维优先反映。
- **登录回验失败回收会话**（security）：回验异常时先注销刚建立的 token 再抛，杜绝幽灵登录态。
- **身份头解析容错**（security）：畸形 `Long` 头按无有效身份处理，不中断请求。

### 健壮性
- **可重复读请求体上限**（web）：新增 `ypbin.web.repeatable-read.max-body-bytes`（默认 10MB），超限拒绝读取（413 语义），防无界内存占用；补覆盖率测试。
- **方法级参数校验异常**（web）：补齐 `ConstraintViolationException`/`HandlerMethodValidationException` 处理，参数错误不再误报系统异常。
- **网关路由保护**（gateway）：Nacos 路由配置为合法空列表 `[]` 时保留现网不清空；`applyRoutes` 串行化防并发交错。
- **任务防双跑**（job）：任务级内存互斥，慢执行跨触发间隔不再单节点双跑（多节点防重仍由分布式 per-slice 锁承担）。
- **Feign 默认超时/熔断**（cloud-core）：注入 resilience4j 默认配置（TimeLimiter 10s、滑动窗口 20、失败率 50% 等），替换库内建 1s 硬超时，业务可逐项覆盖。
- **License 过期即时性**（license）：断言路径 5s 节流本地时钟过期快查，不依赖业务手工调度定期任务。
- **多级缓存过期语义**（cache）：`expire()` 与 set/delete 一致失效本地 L1 并广播；失效广播改长度前缀定界（key 可含任意字符）。
- **幂等失败即释放**（tools）：业务方法异常路径删除占位键允许立即重试；`IdempotentStore` 增默认 `release()` 扩展点。
- **IP 限流防伪造**（tools）：新增 `ypbin.tools.rate-limit.trust-forwarded`（默认 false 取真实对端地址），反代部署需显式开启。
- **AES 密钥校验前移**（tools/data）：字符串密钥长度 16/24/32 字节入口/装配期校验（fail-fast）。
- **XSS 过滤边界说明**（web）：明确黑名单删除式清洗局限与 JSON 请求体不在本过滤器范围，防注释误导。

### 其它
- 签名算法 MD5 标废弃（引导 HMAC-SHA256）；`@ApiEncrypt` 失败路径响应格式契约化说明；SSE 配置元数据默认值与代码一致；`JobDefinition.timeoutSeconds` 语义注释修正。

## [2.2.1] - 2026-09-07

**微服务 SSE 修复**：SSE 订阅/换票端点用户解析兼容网关身份头形态——此前仅认 Sa-Token 会话，微服务下游（关闭本地会话、身份在 `X-User-Id` 头）调用换票端点误报"登录状态已过期"。

### 修复
- **SSE 用户解析双形态**（security）：`SecuritySseUserIdResolver` 改为 `IdentityContext`（网关身份头，微服务下游）优先、`LoginHelper.getUserIdSafely()`（Sa-Token 会话，单体/网关侧）兜底——ypbin-admin 微服务版的站内信实时推送可正常取票订阅。

## [2.2.0] - 2026-09-05

**任务调度中心化**：新增 XXL-JOB 执行器接入壳（ypbin-starter-xxljob），业务侧定时任务由自研轻量调度迁移至 XXL-JOB 分布式调度中心统一管理（admin 的 main/boot 已随迁）。

### 新增
- **`ypbin-starter-xxljob`**：XXL-JOB v3.4.2 执行器自动装配——`XxlJobSpringExecutor` + `ypbin.xxl-job.*` 配置绑定（admin-addresses/appname/port/accessToken/logPath 等），业务方法标注 `@XxlJob("handler")` 即注册为可调度任务。默认 `enabled=false`，业务侧显式开启；配置缺失（admin 地址/执行器名）启动即抛错暴露，禁静默降级。xxl-job-core 3.4.2 无 javax 依赖，兼容 Boot 4.1 / JDK 21。

## [2.1.1] - 2026-09-04

**微服务修复版本**：网关/云模块时间序列化对齐 Jackson 3、Feign 统一响应解析、WebFlux 网关装配修复，并修复 Release 自动发布流水线（tag 触发时 detached HEAD 无法 push）。

### 新增
- **`FeignResponses`**（cloud-core）：Feign 调用统一解析 `R<T>` 响应——`dataOrThrow(resp, msg)` 校验远程业务成功、失败抛 `BusinessException`（禁止静默降级），`dataOrDefault` 兜底可选值。

### 修复
- **网关错误响应时间戳序列化错误**（cloud-gateway）：Jackson 2 → Jackson 3（`tools.jackson` ObjectMapper），修复错误响应 `timestamp` 序列化为数组/ISO 而非 `yyyy-MM-dd HH:mm:ss`。
- **Sa-Token 共享会话 JSON 反序列化失败**（security）：注册 `LoginUser` 到 Sa-Token JSON 反序列化白名单（`META-INF/satoken/sa-json-type.list`）。
- **WebFlux 网关装配误载**（security）：`SecurityAutoConfiguration`/`IdentityAutoConfiguration`/`PlatformAccessAutoConfiguration` 增加 Servlet Web 条件，WebFlux（Spring Cloud Gateway）环境下不再错误装配。
- **Spring Cloud 兼容性检查误报**（cloud）：禁用 compatibility-verifier 对官方支持 Boot 4.1.x 的误报（显式断言跳过）。

### 工程
- Release 流水线修复：tag 触发的 checkout 处于 detached HEAD，`git push` 改用显式 refspec `git push origin HEAD:master`（此前 v2.1.0 因该缺陷 Release 未建成，latest 卡在 v2.0.0）。
- CHANGELOG 模块数口径修正 36 → 35（v1.4.0 起实为 35 个模块）。

## [2.1.0] - 2026-09-01

**微服务增强版本**：新增微服务身份头上下文、平台访问控制、声明式缓存失效与永久缓存支持（配合 ypbin-admin 微服务版使用）。

### 新增
- **`IdentityContext`/`IdentityHeaderFilter`/`IdentityHeaders`**（security）：微服务身份头模式——网关校验 token 后签发 `X-User-Id` 等可信头，下游服务经过滤器构建当前用户；开关 `ypbin.security.identity.enabled`。
- **`@PlatformAccess`/`PlatformUserChecker`/`PlatformAccessAspect`**（security）：平台用户访问守卫（注解 + SPI 判定 + AOP 切面）；开关 `ypbin.security.platform.enabled`。
- **`@CacheEvict`**（cache）：声明式缓存失效注解 + AOP 切面——写操作方法标注后成功后自动删缓存键（SpEL 表达式，支持事务提交后执行）。
- **`CacheService.getOrLoad` 支持 `ttl=null` 永久缓存**：配合主动失效（`@CacheEvict`/手动 delete）实现「数据未变更永远命中缓存」。
- **`UserContext` 门面化**：自适应 IdentityContext（微服务身份头）优先、Sa-Token 会话回退（单体），业务代码无需感知部署形态。
- **`FeignProperties` 默认透传身份头**：二次 RPC 自动透传 `X-User-Id`/`X-Tenant-Id`/`X-Roles` 等，下游识别调用者身份。

### 修复
- 微服务身份头模式下 `UserContext.getTenantId()` 必崩/租户击穿（门面化根治）。
- `@CacheEvict` 事务提交前删缓存的并发脏读竞态（改 `afterCommit` 执行）。

## [2.0.0] - 2026-08-31

**破坏性变更版本**：删除控制器基类 `BaseController`，公开 API 与继承结构发生不兼容调整，详见下方「迁移指南」。共 35 个模块。

### 破坏性变更（迁移指南）
- **`BaseController` 已删除**：原 38 个 protected 辅助方法按职责迁移至静态工具/既有 API，业务控制器一律改为普通 `@RestController`：
  - 请求上下文（`request()/path()/method()/header()/param()/ip()/file()/files()`）→ `cn.ypbin.starter.web.util.WebRequestUtils`（静态方法同名调用）
  - 当前用户（`isLogin()/userId()/username()/tenantId()`）→ `cn.ypbin.starter.security.core.UserContext`（静态方法）
  - 响应包装（`ok()/data()/success()/fail()/status()`）→ `cn.ypbin.starter.core.model.R` 静态工厂（`R.ok()/R.fail()`）
- **`CrudController` 不再继承 `BaseController`**：继承 `CrudController` 的标准 CRUD 控制器不受影响（其内部已改直接用 `R.ok()`）；但若子类曾直接调用基类辅助方法，需按上表迁移
- **`GlobalExceptionHandler` 参数校验入口合并**：`MethodArgumentNotValidException` 与 `BindException` 两 handler 合并为 `BindException` 单入口（前者是其子类），行为不变
- **`GlobalErrorCode` 新增 `METHOD_NOT_ALLOWED(405)`**：405 由裸数字改为枚举常量

### 新增
- **`EntityStatus` 枚举**（`ypbin-starter-data`）：`ENABLED(1)/DISABLED(0)`，`BaseEntity.status` 默认值改引枚举，业务侧禁止裸写 `0/1`
- **`WebRequestUtils` 静态工具**（`ypbin-starter-web`）：HTTP 请求上下文读取的统一入口，替代原基类辅助方法
- **deploy 环境变量化**：`deploy/docker-compose.yml` 弱口令改为 `${VAR:?}` 强制从 `.env` 注入（新增 `deploy/.env.example`），sentinel Dockerfile 移除内嵌默认密码

### 修复与优化
- 双参数校验 handler 冗余消除；405 魔法数字清零
- 控制器层彻底组合优于继承，业务代码不再被迫继承"工具箱"基类

## [1.4.1] - 2026-08-29

修复与微调，共 35 个模块。

### 修复
- **构建兼容**：显式指定 `maven-compiler-plugin 3.13.0`，修复老 Maven（3.8.x）默认 3.1 不支持 `release` 属性导致的编译失败
- **README 与文档**：快速开始 BOM 版本同步至 1.4.1，README 升级为专业大厂风格排版

## [1.4.0] - 2026-08-28

全线升级至 Spring Boot 4.1.0 + JDK 21 基线，新增企业级 AI 对话与 RAG 模块，全面迁移至 Apache Fesod 2.0.2 孵化器新架构并加固多项组件。共 35 个模块。

### 核心升级
- **基线升级**：全面升级至 **Spring Boot 4.1.0** + **JDK 21**，引入虚拟线程与现代 Java 语言特性
- **AI 对话与 RAG 模块**（`ypbin-starter-ai`）：基于 Spring AI 2.0 的配置驱动动态多模型运行时。支持多模型动态切换（`AiModelConfigResolver`）、多轮会话记忆（内存 / JDBC 持久化）、流式 SSE（`Flux<String>`）与 RAG 检索增强（`AiRagService`、`DocumentLoader`、`LazySimpleVectorStore`）
- **Excel 引擎全面升级**（`ypbin-starter-excel`）：FastExcel 迁移至官方新坐标 **Apache Fesod 2.0.2-incubating**（`org.apache.fesod:fesod-sheet`），修复底层 SSRF 漏洞（CVE-2026-49328），写操作默认装配 `LongestMatchColumnWidthStyleStrategy` 自适应列宽，新增 `exportTemplate()` 纯表头模板导出
- **`@SensitiveWordFilter` 注解驱动过滤**（`ypbin-starter-sensitive-words`）：新增 `@SensitiveWordFilter` 双目标注解（FIELD + METHOD）与 AOP 切面，自动遍历入参替换命中敏感词
- **`@Idempotent` 幂等防重提交组件**（`ypbin-starter-tools`）：支持分布式 Redis 与本地内存双引擎，支持参数表达式与 Token 防重
- **依赖与安全升级**：Sa-Token 升级至 `1.46.0`，Bouncy Castle 升级至 `1.85.2`

### 修复与优化
- **登录拦截器误伤异步错误分发**（`ypbin-starter-security`）：非 REQUEST 分发直接放行，避免 SSE 错误分发时上下文缺失引发异常
- **代码规范治理**：全量消除所有内联 FQCN 引用，移除子模块冗余依赖声明，统一由根 POM / BOM 治理
- **单元测试与 CI**：覆盖 AI、Excel、SensitiveWords 等核心模块，35 模块全量构建通过

## [1.3.0] - 2026-08-14

增强定时任务、验证码、第三方登录与 License 联机校验稳定性，并补充多个模块的单测覆盖。共 34 个模块。

### 增强
- **定时任务 Cron 前置校验**（`ypbin-starter-job`）：新增 `CronService` 接口与 `SpringCronService` 实现（基于 Spring `CronExpression`），`JobManager.register()` 时对 cron 触发的任务先校验表达式语法，非法即拒绝并给出明确错误，不再等到真正触发才暴露；并提供 `nextExecutionTimes` 预览后续触发时间点
- **License 联机授权失败策略**（`ypbin-starter-license`）：新增 `RemoteFailurePolicy`（`FAIL_CLOSED` / `FAIL_OPEN_WITH_WARNING`），`HttpRemoteVerifyProvider` 依据策略裁决网络异常/超时/非 200 与明确拒绝三类结果，可配置下更从容应对被调方短暂不可用
- **第三方登录动态注册**（`ypbin-starter-social`）：新增 `SocialRequestRegistry` + `DefaultSocialRequestRegistry`（线程安全），宿主可在运行时动态注册/停用平台请求，不再需要重启服务调整第三方登录配置
- **验证码资源自愈**（`ypbin-starter-captcha`）：新增 `CaptchaResourceReloader` 接口，`CaptchaService.generate` 捕获资源数据丢失异常后自动 reload 默认资源并重试，解决远程 Redis 重启未持久化导致的验证码 500
- **缓存多级/Redis 完善**（`ypbin-starter-cache`）：多级缓存与 Redis 缓存实现完善（含超时等待兜底）并补测试

### 工程
- 补充 cache / job / tenant / crud（分页参数校验）/ datapermission / sign / license / social 等模块单元测试
- README 补充官网文档链接；补充 Apache-2.0 LICENSE 与许可证文件；`.claude` 开发目录移出版本管理

## [1.2.0] - 2026-08-07

新增日志字段掩码与 License 联机校验加固，修复访问日志切面失效、SSE 长连接超时刷屏、多个可选 Redis 依赖装配隐患。共 34 个模块。

### 新增能力
- **`@LogMask` 字段掩码**（`ypbin-starter-log`）：`LogMaskModule` 注册进 Jackson，标注字段序列化进访问日志/操作日志时自动替换为掩码，避免明文密码等敏感字段落盘
- **访问日志切面改造**：`AccessLogInterceptor` 改为 `AccessLogAspect`（AOP 环绕通知），Request/Response 分块打印，新增 `===Handler===` 打印当前处理方法所属类名与方法名，便于按调用定位日志
- **License 联机校验加固**：`HttpRemoteVerifyProvider` 引入缓存窗口（避免高并发下每次方法调用同步发起 HTTP 校验）、single-flight（同一 licenseId 并发校验合并为一次请求）、失败退避重试，网络异常/超时/非 200 与服务端明确拒绝三种结果分桶裁决，仅明确拒绝阻断，其余放行并告警
- **验证码多背景图**：`ypbin.captcha.background-resources` 支持配置多张自定义背景，随机取用，默认回退加载内置背景
- **SSE 心跳保活**：长连接默认不超时（`timeout=0`），新增 `heartbeat-interval-seconds`（默认 30s）定期发送保活帧，中间代理不再误判空闲断连

### 修复
- **访问日志切面完全不生效**：切入点 `@within(RestController) || @within(Controller)` 组合触发 AspectJ 「Type referred to is not an annotation type」异常，导致整个切入点匹配失败、controller 未被 AOP 代理；改为只保留 `@within(RestController)` 分支
- **SSE 长连接约 5 分钟必断且刷屏噪音**：Tomcat 异步超时从建连起总计时，默认 300s 到点即掐；全局异常处理器把 `AsyncRequestTimeoutException` 当未知系统异常记 ERROR 全栈，并试图向已中断的 event-stream 响应写入 JSON 体二次报错；补充专属异常处理与心跳保活
- **可选 Redis 依赖类级 `@ConditionalOnClass` 挡不住 Bean 缺失**：security/sign/tools/messaging 四个模块的 Redis 存储嵌套配置类只判断 `StringRedisTemplate` 是否在 classpath，未判断容器内是否真有该 Bean；消费端传递引入 spring-data-redis 却未配置连接时，嵌套配置仍展开、`UnsatisfiedDependencyException` 崩溃，统一补充 `@ConditionalOnBean(StringRedisTemplate.class)`
- **验证码默认资源不自动加载**：`init-default-resource` 关闭或仅加载模板字体时背景图仍为空，访问 `/captcha` 500；新增 `CaptchaResourceInitializer` 幂等补齐

### 工程
- 移除 License v1 授权串校验遗留代码（v2 压缩格式已稳定，不再需要兼容分支）
- 启动横幅收敛：data/messaging 模块默认关闭第三方组件启动横幅打印，业务方仍可覆盖开启
- `docs/MODULES.md` 补充联机校验缓存窗口语义、验证码多背景配置说明

## [1.1.0] - 2026-08-06

新增 License 商业授权能力与 SSE 安全加固，并修复多个由真实消费端实测暴露的地基级问题。共 34 个模块。

### 新增能力
- **License 商业授权模块**（`ypbin-starter-license`）：机器指纹绑定 + 使用期限 + SM2 签发验签 + `@LicenseCheck` 注解式模块/参数级授权 + 登录回验（`LoginVerifyProvider` 扩展点）+ 联机校验（`RemoteVerifyProvider`），覆盖离线授权到在线鉴权的商业授权防护链路
- **SSE 一次性订阅票据**：`EventSource` 原生不能带 `Authorization` 头，新增「先换票再订阅」——带令牌换短时一次性票据（`SseTicketStore` 内存/Redis 双实现，原子消费防重放），再凭票据订阅；订阅端点 `ticket` 参数与登录态两种鉴权方式共存
- **安全扩展点**：`SseUserIdResolver`（SSE 订阅用户解析）、`SecurityExcludePathProvider`（全局登录拦截放行路径贡献）

### 安全修复
- **SSE 内置订阅端点越权**（严重）：原来仅凭 URL 上的 `userId` 建立长连接、无任何鉴权，任何人拿到他人 userId 即可订阅其推送；现改为由服务端登录态解析当前用户，前端传参不再被信任
- **SSE 端点未注册**：自动配置顺序缺陷导致订阅/换票端点静默不生成（No mapping），修复排序约束
- **SSE 订阅被全局登录拦截拦死**：订阅端点靠 ticket 自证身份却撞上自身登录拦截，现自动放行订阅路径（换票路径仍保留拦截）

### 修复
- **tools 无 Redis 环境启动崩溃**：`@Bean` 方法签名直接引用可选依赖类型 `StringRedisTemplate`，方法级 `@ConditionalOnClass` 拦不住配置类内省，无 Redis 时 `NoClassDefFoundError` 启动即崩；Redis 存储收拢到类级条件嵌套配置
- **MultiLevelCache 同类隐患**：有 Caffeine 无 Redis 时内省崩溃，类级 `@ConditionalOnClass` 并入 `StringRedisTemplate`
- 补充 api-crypto / data-permission / i18n / sensitive-words 等模块测试覆盖

### 工程
- 新增 GitHub Actions CI（push/PR 自动编译、代码风格校验与测试）
- README 首页重写（徽章、设计取舍章、发布坐标修正），模块文档拆至 `docs/MODULES.md`

[1.4.0]: https://github.com/wenbin-wb/ypbin-starter/releases/tag/v1.4.0
[1.3.0]: https://github.com/wenbin-wb/ypbin-starter/releases/tag/v1.3.0
[1.2.0]: https://github.com/wenbin-wb/ypbin-starter/releases/tag/v1.2.0
[1.1.0]: https://github.com/wenbin-wb/ypbin-starter/releases/tag/v1.1.0

> 已发布至 Maven Central（`cn.ypbin`）。发布过程中修复了无 parent 的三个聚合 POM
> （根聚合、`dependencies`、`bom`）缺少 `url/licenses/scm/developers` 元数据与 GPG 签名的问题，
> 元数据统一下沉到 `dependencies`（供子模块继承）与 `bom`（自带）。

首个正式版本。基于 Spring Boot 3.5 的开箱即用基础能力 starter 集合，覆盖单体与微服务，共 33 个模块。

### 基础能力
- 统一响应 `R`、异常体系、树形工具、上下文透传（core）
- Jackson 统一序列化、`@Sensitive` 脱敏、`@DictText` 字典翻译、`@RefText` 引用翻译（json）
- 全局异常、CORS、XSS、可重复读请求（web）
- MyBatis-Plus 增强、`BaseEntity`、字段加密、雪花 ID（data）
- Redis 缓存 + 三重防护 + 多级缓存（cache）
- Sa-Token 封装、登录客户端策略、密码策略（复杂度/错误锁定/有效期）、在线用户（security）
- 文件存储（本地/S3，配置可动态化）、操作日志（IP 归属地/UA 解析扩展点）、常用工具（限流/幂等/锁）

### 扩展能力
- 多租户、通用 CRUD（含权限前缀自动鉴权）、数据权限
- Excel、行为验证码、邮件（配置可动态化）、短信（sms4j）、WebSocket/SSE/MQTT、敏感词、国际化、接口加解密、接口签名、第三方登录、异步线程池、定时任务

### 微服务
- Feign 增强、Nacos、版本灰度负载均衡、网关、可观测性、流量防护

[1.0.0]: https://github.com/wenbin-wb/ypbin-starter/releases/tag/v1.0.0
