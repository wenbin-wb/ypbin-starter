# 模块使用文档

ypbin-starter 各模块的详细用法。返回 [项目首页](../README.md) 查看总览、快速开始与设计取舍。

> 每个模块引入即自动装配，通过 `ypbin.*` 前缀配置（各配置前缀在源码内以常量单点定义——多为 `XxxProperties.PREFIX`，个别自动配置类就近定义——**对使用者而言配置键与取值无任何变化**），能力 Bean 均 `@ConditionalOnMissingBean` 可覆盖。模块清单见首页[模块总览](../README.md#模块总览)。

---

### core — 核心

所有模块的底座，通常由其它模块传递引入，无需单独声明。提供：

- `R<T>`：统一响应体。`R.ok(data)` / `R.fail(code, msg)`。
- `BaseException` / `BusinessException` / `GlobalErrorCode`：异常体系，业务异常抛 `BusinessException`。
- `BaseEnum<V>`：通用枚举契约（value + description）。
- `SpringUtils`：静态获取 Bean / 发布事件 / 读配置。
- `ContextPropagator` + `ContextAwareTaskDecorator`：异步上下文透传（见下）。
- `BeanDiffUtils`：Bean 字段级差异（改前改后留痕），见下。

**Bean 字段差异** `BeanDiffUtils`（issue #256）：对比同类型两个实例，返回「值变了」的顶层字段清单，
适合更新接口的操作日志/审计留痕。只比顶层字段（嵌套对象按 `equals` 判整体，不递归）、包含父类字段、
数组按内容比较、结果不可变：

```java
List<BeanDiffUtils.FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);
// [FieldDiff[fieldName=phone, oldValue=138****8000, newValue=139****1111]]

// 忽略不关心的字段（如自动维护的 updateTime）
List<BeanDiffUtils.FieldDiff> meaningful = BeanDiffUtils.diff(oldObj, newObj, Set.of("updateTime"));
```

**敏感值掩码**：字段标注 `@Sensitive`（json 模块）或字段名命中 `SensitiveFieldNames`（log 模块）时，
值一律替换为 `***`，避免把明文口令/token 写进日志或审计表。两个判据都**按可选依赖处理**——
宿主只引入 core 而不引入 json/log 时，对应判据不生效（此时敏感字段会以明文出现在差异里，
需要掩码请引入对应模块或自行过滤）。

**异步上下文透传**：把主线程的租户、用户、MDC 等上下文带入 `@Async` 子线程。将 core 提供的
`TaskDecorator` 设置到你的线程池即可：

```java
@Bean
public ThreadPoolTaskExecutor taskExecutor(TaskDecorator contextAwareTaskDecorator) {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setTaskDecorator(contextAwareTaskDecorator);
    executor.initialize();
    return executor;
}
```

各模块（如 tenant）自行注册 `ContextPropagator` Bean，无需你手动列举要透传的内容。

**树形结构工具** `TreeUtils`：菜单、部门、分类等实现 `TreeNode` 接口后，一行代码把扁平列表组装成树（O(n)）：

```java
public class MenuNode implements TreeNode<MenuNode, Long> {
    private Long id;
    private Long parentId;
    private List<MenuNode> children;
    // getId / getParentId / setChildren ...
}

List<MenuNode> tree = TreeUtils.build(flatList);        // 自动识别根节点
List<MenuNode> tree2 = TreeUtils.build(flatList, 0L);   // 指定根父 ID
```

字段名与接口不一致（例如实体用 `pid` 而不是 `getParentId()`）时**不必实现接口**，用函数式重载即可，
内部与接口式 `build` 共用同一份 O(n) 实现（同一复杂度、同一根判定，不存在第二套算法）：

```java
// 宿主实体：字段是 id / pid，没有 getParentId()
List<Dept> tree = TreeUtils.build(depts, Dept::getId, Dept::getPid, Dept::setChildren);
List<Dept> tree2 = TreeUtils.build(depts, Dept::getId, Dept::getPid, Dept::setChildren, 0L); // 指定根父 ID
```

`TreeUtils.getDescendantIds(node)` 收集子孙 ID 时内置**环防护**（迭代 + 已访问集合）：部门/菜单只有单父列，
两次编辑就可能造出 A→B→A 的环，旧递归实现会 `StackOverflowError`；现在对合法树输出不变，
对成环数据返回已访问子集（不重复、不含起始节点自身）。

**启动自省清单** `StarterStartupSummary`：应用就绪（`ApplicationReadyEvent`）时打印**一行** INFO，汇总本次真正装配成功的 ypbin starter 自动配置，形如
`[ypbin-starter] Activated: cache(2), core(1), security(6) | starter auto-configurations=12 | Spring Boot … / Java …`：

```yaml
ypbin:
  core:
    diagnostics:
      startup-summary-enabled: true   # 默认开启；置 false 时不注册监听器，启动日志完全安静
```

数据取自 Boot `ConditionEvaluationReport` 的**条件全匹配**集合（不是扫 classpath）：classpath 上有 jar ≠ 实际装配成功，条件报告反映真实求值结果，因此能直接暴露「引了但没装配」这类静默失效。模块名按 `cn.ypbin.starter.<module>.*` 取包段近似（如 `cache`、`security`；`extension.*` 取 `extension`），仅供日志可读。清单生成过程任何异常只记 WARN（带完整堆栈）并继续，**不阻断启动**。

#### 指标命名约定（跨服务可观测性契约）

starter 与宿主此前各自拼指标名，同一次故障会产出两个名字（如出口丢弃既有 `iot.access.egress.dropped`
又有 `ypbin.iot.errors{type=...}`），值班不知道该看哪个。约定收敛在 core 的 `MetricNames` /
`MetricsSupport`（`cn.ypbin.starter.core.metrics`），**新埋点必须遵守**：

| 项 | 约定 | 常量 |
|---|---|---|
| 前缀 | 全部指标以 `ypbin` 开头，形如 `ypbin.<module>.<name>` | `MetricNames.PREFIX` / `MetricNames.of(module, name)` |
| 标签键 | 只用 `type` / `result` / `level` / `module`，禁止散落字面量 | `MetricNames.TAG_TYPE` / `TAG_RESULT` / `TAG_LEVEL` / `TAG_MODULE` |
| `module` 标签 | 由 `MetricsSupport` 按入参自动补齐，调用方**不要**重复传 | `MetricsSupport.counter/increment/gauge` |
| 标签顺序 | 按 key 字典序，同一组标签无论传参顺序都落到同一个 `Meter` | `MetricsSupport.tags(module, "k","v",...)` |
| 改名 | 指标名/标签值是**对外契约**（看板、告警规则、SLI 口径）：**改名必须同步更新运维看板与告警并登记变更**，不得为好看单方面改名 | — |

```java
// 推荐：走薄封装，自动带前缀与 module 标签（module 同时作为指标名的模块段）
MetricsSupport.increment(registry, "cache", "requests", MetricNames.TAG_LEVEL, "l1", MetricNames.TAG_RESULT, "hit");
// → ypbin.cache.requests{module=cache,level=l1,result=hit}

// 只需要命名、不用封装时
String name = MetricNames.of("lock", "skipped");   // "ypbin.lock.skipped"
```

- 名称段只允许字母/数字/下划线/连字符与**内部**点号（如 `null.sentinel.hits`）；空、空白、连续点号、
  首尾点号、含空格等一律抛 `IllegalArgumentException`（**拒绝而非静默清洗**——静默改写的代价就是埋点与看板各拼一份）。
- 标签必须成对传入；`key` 为空、`value` 为 `null`、`key` 重复、重复传保留键 `module` 一律拒绝。
- **不强制存量改名**：`ypbin.cache.*`、`ypbin.lock.*` 已符合前缀约定可直接沿用；改名属对外契约破坏，
  须单独评估并同步运维面板。
- `micrometer-core` 在 core 是 `optional`：不引入 micrometer 的宿主不会传递依赖，`MetricNames` 零依赖可单独使用。

### web — Web 层

引入即生效，无需注解：

- 全局异常处理：业务/校验/系统异常统一转 `R`，**所有异常返回 HTTP 200**，由 `R.code` 区分。

  > **陷阱警示（「HTTP 200 ≠ 健康」）**：既然所有异常都包在 HTTP 200 里，**未知路径 / 未暴露端点
  > 也返回业务 404（`{"code":404,"message":"接口不存在",...,"success":false}`）**——把它当健康证据
  > 会得出「不健康的服务是健康的」。判健康必须**既看状态码、也看 body**：
  > ```bash
  > # ❌ 不足以判健康：200 也可能是业务 404（端点未暴露）
  > curl -s -o /dev/null -w '%{http_code}\n' http://host:port/actuator/health
  > # ✅ 鉴别判据：业务 404 包（success=false / code=404）与真健康文档（"status":"UP"）可区分
  > curl -s -w '\nhttp=%{http_code}\n' http://host:port/actuator/health | grep -q '"status":"UP"'
  > # 或统一判 R：body 出现 '"success":false' / '"code":404' 即为「未暴露端点」，不是健康
  > ```
  > 探针只打**真实暴露**的端点，并把「业务 404 包」显式判为不健康。
- 客户端异常不再跌入兜底：`HttpMessageNotReadableException`（请求体不可读/为空）、
  `MethodArgumentTypeMismatchException`（路径变量或查询参数类型不匹配）、
  `MissingServletRequestParameterException`（缺少必填参数）→ 业务码 400；
  `MaxUploadSizeExceededException`（上传超限）→ 业务码 **413**（`PAYLOAD_TOO_LARGE`，与 Spring 7 对该异常
  `getStatusCode()` 的口径一致），不再产生 ERROR 堆栈与 500 误报。这些分支日志保持 `warn`、请求路径与框架消息
  均经 `LogSanitizer` 处理，响应文案不回显请求体/文件内容与服务端阈值配置。
  **注意是业务码（`R.code`）不是 HTTP 状态码**：本模块所有异常仍按既有契约返回 HTTP 200（见上一条）。
- 404 统一 JSON：访问不存在的接口返回 `R.fail(404, "接口不存在")`，而非默认 HTML 错误页。
  （Spring Framework 对无处理器路径默认抛 `NoResourceFoundException`；本模块另注入
  `spring.web.resources.add-mappings=false` 作为防御性配置，**不依赖**
  `spring.mvc.throw-exception-if-no-handler-found`——该属性并未被本模块设置，切勿依赖它改变 404 行为。）
- CORS：默认关闭；开启时默认**仅同源、不携带凭证**（`allowed-origin-patterns` 为空、`allow-credentials=false`），
  跨域须显式列出来源。`allowed-origin-patterns: ["*"]` 与 `allow-credentials: true` 的组合被规范禁止，
  同时配置会在启动期直接失败。按需开启：

```yaml
ypbin:
  web:
    cors:
      enabled: true
      allowed-origin-patterns: ["https://*.example.com"]
    xss:
      enabled: true                 # XSS 过滤默认关闭，按需开启
      excludes: ["/webhook/**"]     # 放行路径（不做清洗）
```

XSS 过滤开启后自动清洗请求参数中的脚本注入（`<script>`、`javascript:`、`on事件` 等），转义而非删除正常内容。

**请求链路 ID（X-Request-Id + MDC）**：默认开启。从请求头读取链路 ID，缺失或不合法（超长、含 CR/LF
等控制字符，防日志注入）时生成新值；写入 SLF4J MDC，并把最终值回写响应头，便于客户端/网关串联调用链。
请求结束在 `finally` 中清理 MDC（进入前已有同键值则恢复原值），避免线程池复用串号：

```yaml
ypbin:
  web:
    request-id:
      enabled: true            # 默认开启
      header-name: X-Request-Id # 请求头与响应头名
      mdc-key: requestId        # 写入 MDC 的键，日志 pattern 用 %X{requestId} 引用
```

日志 pattern 里加 `%X{requestId}` 即可让同一请求的所有日志行带上链路 ID。与
`ypbin-starter-cloud-observability` 二选一：两者都注册同名能力时由 cloud-observability 接管
（本模块按 Bean 名 `requestIdMdcFilter` / `requestIdMdcFilterRegistration` 让位，不会重复注册）。

**HTTP 安全响应头**：默认开启，注入三条低风险基础头——`X-Content-Type-Options: nosniff`（禁内容嗅探）、
`X-Frame-Options: SAMEORIGIN`（防点击劫持，同源嵌入仍可用）、`Referrer-Policy:
strict-origin-when-cross-origin`（跨源只带 origin，防 URL 参数经 Referer 泄露）。各头值可覆盖，
**配成空字符串表示不注入该头**：

```yaml
ypbin:
  web:
    security-headers:
      enabled: true
      headers:
        X-Frame-Options: DENY                             # 覆盖默认值
        Referrer-Policy: ""                                # 置空 = 不注入该头
        Content-Security-Policy: "default-src 'self'"      # 追加自定义头
```

过滤器顺序排在安全过滤器与 XSS 清洗之后（先跑安全判定），但仍早于 MVC，异常处理器写出的错误响应
同样带安全头；业务若对单个响应显式设置同名头，以业务为准。CSP、HSTS 与部署强相关（HSTS 需全站
HTTPS 且不可轻易回退），**不默认注入**，按需自行追加。

**可重复读请求**：Servlet 请求体默认只能读一次。开启后以最高优先级包装请求，缓存 body 供签名校验、日志、Controller 等多方重复读取，解决"body 被上游读走后下游读空"。签名模块依赖它：

```yaml
ypbin:
  web:
    repeatable-read:
      enabled: true             # 启用接口签名时需一并开启
      max-body-bytes: 10485760  # 单请求缓存上限（字节），默认 10MB；超限请求体拒绝读取并抛 413 语义异常
```

文件上传（multipart）不缓存，避免大文件占用内存。

### data — 数据访问

MyBatis-Plus 增强，引入即生效：

- 分页拦截器（默认单页上限 500 条，可配 `ypbin.data.max-limit`）。
- 实体继承 `BaseEntity` 即获得主键 `id`（Long）、`createUser/createTime/updateUser/updateTime` 审计字段、业务状态字段 `status`（默认 1 正常）与逻辑删除字段 `isDeleted`（列 `is_deleted`）。
- 主键雪花算法（`@TableId(type = ASSIGN_ID)`），并单独序列化为字符串防前端精度丢失；要全局改自增/UUID，配 `mybatis-plus.global-config.db-config.id-type`。
- 审计字段 INSERT/UPDATE 自动填充；操作人来源实现 `AuditorProvider` 扩展点（引入 security 后自动对接登录用户）。
- 业务状态：`status` 只表达启停等业务状态，默认 1 正常、0 禁用；逻辑删除仍由 `isDeleted` 表达，两者不要混用。
- 逻辑删除：`isDeleted` 带 `@TableLogic`，默认规则（0 未删/1 已删）开箱生效，删除转 UPDATE、查询自动过滤；不需要逻辑删除的表对应实体不继承 `BaseEntity` 或建表不加该列即可。
- 拦截器编排：多租户、数据权限等通过 `InnerInterceptorProvider` 按 order 贡献内部拦截器，顺序可控（租户/数据权限先于分页）。

```java
// 默认雪花 ID（Long），无需再声明 id 字段
public class Article extends BaseEntity {
    private String title;
}
```

**雪花 ID** `IdGenerator`：主动获取分布式唯一 ID（提前生成主键、订单号等）：

```java
long id = IdGenerator.nextId();
String idStr = IdGenerator.nextIdStr();
```

**字段加密**：敏感字段存库自动加密、读库自动解密，对业务透明。配置密钥后在字段上挂 TypeHandler：

```yaml
ypbin:
  data:
    encrypt:
      key: 1234567890abcdef   # AES 密钥，16/24/32 字节
```

```java
@TableField(typeHandler = EncryptTypeHandler.class)
private String idCard;   // 入库密文，查询回来自动解密
```

默认 AES-GCM 实现；需要国密/KMS 时实现 `FieldEncryptor` 覆盖默认 Bean。

**枚举按 value 落库** `BaseEnumTypeHandler`：实现 `BaseEnum<V>` 的枚举默认按 `getValue()`
落库与回填，而不是 MyBatis 默认的 `name()`（改常量名要刷数据）或序号（插入常量即错位）。
引入即生效、无需在实体字段上挂 `@TableField`。

```java
public enum DeviceStatus implements BaseEnum<Integer> {
    OFFLINE(0, "离线"), ONLINE(1, "在线");
    // getValue() / getDescription()
}
```

> ⚠️ **配置陷阱：`scan-packages` 必须覆盖你的枚举所在包**
>
> 该能力需要预先知道候选枚举类型（MyBatis 的类型处理器注册是「具体类型 → 处理器」的显式映射，
> 无法按接口自动匹配），因此靠扫描发现实现类，默认扫描 **`cn.ypbin`**：
>
> ```yaml
> ypbin:
>   data:
>     base-enum:
>       scan-packages: cn.ypbin,com.yourcompany   # 默认值仅 cn.ypbin
> ```
>
> **业务包名不在扫描范围内（或拼错）时，所有 `BaseEnum` 会静默退回 `name()` 落库**，
> 与本能力「按 value 存储」的契约不符，也与其它服务/前端按 value 约定的数据不一致。
> 为此启动期会显式区分两种「扫描 0 命中」：
>
> | 情况 | 日志级别 | 含义 |
> |---|---|---|
> | classpath 上没有任何 `BaseEnum` 实现 | `INFO` | 正常：宿主没用这个能力，不打扰 |
> | classpath 上有实现，但都不在 `scan-packages` 内 | **`WARN`** | 配置错误：当前无任何枚举按 value 落库，需把业务包名加入 `scan-packages` |
>
> 该 WARN 文案包含实际生效的 `scan-packages`、实现数量与示例类名、以及要修改的配置项，
> 可直接据此修正。兜底的全 classpath 扫描只在「扫描 0 命中」时执行一次，正常宿主不付这份启动成本。

### json — 序列化

统一 Jackson 配置，引入即生效：

- `LocalDateTime/LocalDate/LocalTime` 统一格式（默认 `yyyy-MM-dd HH:mm:ss` 等）。
- Long/BigInteger/BigDecimal 序列化为字符串，规避前端 JS 大数精度丢失。
- 反序列化忽略未知字段。

```yaml
ypbin:
  json:
    date-time-format: yyyy-MM-dd HH:mm:ss
    write-big-number-as-string: true   # 默认 true
```

**数据脱敏** `@Sensitive`：响应字段序列化时自动打码，不改动库中原值：

```java
@Sensitive(SensitiveType.PHONE)
private String phone;      // 输出 138****8000

@Sensitive(SensitiveType.ID_CARD)
private String idCard;     // 输出 110101********1234

@Sensitive(value = SensitiveType.CUSTOM, prefixKeep = 2, suffixKeep = 2)
private String custom;     // 保留前 2 后 2
```

内置类型：`CHINESE_NAME` / `PHONE` / `ID_CARD` / `EMAIL` / `BANK_CARD` / `ADDRESS` / `ALL` / `CUSTOM`。

**数据字典翻译** `@DictText`：实体存字典值（code），序列化时**保留原字段原值不变**、并**额外输出**一个展示文本字段（遵循全链路字段同名，不改名只增派生字段）。字典表与 CRUD 归 admin，实现 `DictProvider` 把数据源接进来，starter 负责缓存与翻译：

```java
@DictText("sys_user_status")
private String status;      // 输出 "status":"1","statusText":"正常"

@DictText(value = "gender", suffix = "Label")
private String gender;      // 输出 "gender":"1","genderLabel":"男"
```

```java
// admin 侧实现字典数据源（从 sys_dict_item 读）
@Component
public class DbDictProvider implements DictProvider {
    @Override
    public List<DictItem> getItems(String dictType) { /* 查字典表 */ }
}
```

`DictCache` 带缓存与 TTL（配 `ypbin.json.dict.ttl-seconds` 默认 5 分钟 / `max-size` 默认 1 万；任一设为 0 表示关闭缓存、每次回源）；`DictUtils.translate(type, value)` / `getItems(type)` 供任意层静态调用；未接入 `DictProvider` 时翻译安全退化为原值。

> **刷新语义**：`DictUtils.refresh()` / `refresh(type)` **只清当前 JVM 的本地缓存**，不会通知其它实例。多实例部署下，其它实例的字典文案陈旧时间由 `ttl-seconds` 兜底（TTL 即单个实例的最长陈旧时间）；若要「维护后全实例即时生效」，需业务方自行广播（MQ / 配置中心推送）并在各实例调用 `DictUtils.refresh(type)`——starter 不引入 Redis / 消息广播等外部依赖。

**引用翻译** `@RefText`：实体存引用 ID（如 createUser、deptId），序列化时**保留原字段原值**、并**额外输出**展示名称字段。适合"存 ID、展示中文名"场景。数据源（用户表、部门表）由 admin 实现 `RefTextProvider`，starter 负责缓存与批量：

```java
@RefText("user")
private Long createUser;    // 输出 "createUser":"123","createUserName":"张三"

@RefText(value = "dept", suffix = "Text")
private Long deptId;        // 输出 "deptId":"8","deptIdText":"研发部"
```

**扩展点强制批量**，从根源规避 N+1——`RefTextProvider` 一次传一组 ID、一次返回映射：

```java
@Component
public class UserRefTextProvider implements RefTextProvider {
    @Override public String type() { return "user"; }
    @Override public Map<Object, String> getNames(Collection<Object> ids) {
        // 一条 SQL：SELECT id, nickname FROM sys_user WHERE id IN (...)
    }
}
```

**列表零 N+1 全自动**：无需任何手动调用——响应体序列化前由切面自动扫描对象图、按类型批量预加载，序列化时全命中缓存。业务只管正常返回：

```java
@GetMapping
public R<List<OrderResp>> list() {
    return R.ok(orderService.list());   // 什么都不用做，createUserName 自动翻译且零 N+1
}
```

个别接口想跳过自动预加载（如超大导出），方法/类加 `@RefTextIgnore`；全局关闭设 `ypbin.json.ref-text.auto-resolve=false`。也可手动 `refTextResolver.preload(list)`（非必需）。

缓存带 TTL 与容量上限（配 `ypbin.json.ref-text.ttl-seconds` / `max-size`），重复 ID 不重查、不存在的 ID 走空值哨兵防穿透；不含 `@RefText` 的响应由类级缓存瞬间跳过、零遍历成本；数据变更后调 `RefTextUtils.refresh(type)` 即时生效。未接入 `RefTextProvider` 时不输出名称字段、安全退化。

> 与 `@DictText` 的区别：`@DictText` 翻固定枚举（字典表），`@RefText` 翻动态实体引用（用户/部门等表）；两者同款"保留原字段 + 额外派生字段"，都不改字段名。

### cache — 缓存

基于 Redis 的 `CacheService` 统一缓存接口，值以 JSON 存储：

```java
@Autowired
private CacheService cacheService;

cacheService.set("user:1", user, Duration.ofMinutes(30));
User user = cacheService.get("user:1", User.class);
```

非 Spring 托管场景（静态方法、工具类）无法注入时，用静态门面 `CacheUtils`（内部委托 `CacheService`）：

```java
CacheUtils.set("user:1", user, Duration.ofMinutes(30));
User user = CacheUtils.get("user:1", User.class);
long pv = CacheUtils.increment("page:pv", 1);
```

> Spring 组件仍应优先直接注入 `CacheService`，语义更清晰、更易测试；`CacheUtils` 仅用于拿不到注入的场景。

**缓存旁路 + 三重保护** `getOrLoad`：未命中自动回源并回填，内置防击穿/防穿透/防雪崩：

```java
User user = cacheService.getOrLoad("user:" + id, User.class,
    () -> userMapper.selectById(id),      // 回源函数
    Duration.ofMinutes(30));
```

- **防击穿**：回源时用 Redis 短锁单飞，热点 key 过期瞬间只有一个线程/节点回源，其余等待回填。
- **防穿透**：回源结果为 `null` 时缓存空值哨兵（短 TTL），不存在的 key 不会反复打到数据源。
- **防雪崩**：写入 TTL 叠加 0~10% 随机扰动，避免大量 key 同时过期。

**多级缓存（L1 Caffeine 本地 + L2 Redis）**：读多写少的热点数据，引入 Caffeine 依赖并开启后，`CacheService` 自动升级为多级缓存：

```yaml
ypbin:
  cache:
    multi-level:
      enabled: true
      local-max-size: 10000
      local-expire-seconds: 300
      invalidation-broadcast: true          # 多副本部署需开启
```

- 读先查 L1 本地（无 Redis 往返），未命中再查 L2 并回填 L1。
- 写/删更新 L2 并失效本地 L1，同时经 Redis Pub/Sub 广播，通知其它实例摘除各自 L1，保证多实例最终一致。
- 适合可容忍秒级不一致的读多写少场景；强一致数据不要开多级缓存。业务代码无需改动，仍用 `CacheService` 接口。

**空值哨兵（防穿透）与陈旧窗口**：多级缓存的 `get` 与 `getOrLoad` 同口径——L1 未命中且 L2 也未命中时**回填空值哨兵**，不存在的热点 key 不会每次请求都穿透 L1 打到 Redis（`get` 此前只回填非空值，已修正）。L1 中哨兵的存活时间等于 L1 的 Caffeine `expireAfterWrite`（即 `local-expire-seconds`，默认 300 秒）；窗口内若数据在 L2 出现，只有**经本模块写路径**（`set` / `setIfAbsent` / `delete` / `compareAndDelete` / `increment` / `expire`，本机失效并广播摘除其它实例 L1）或**哨兵自然到期**才会被摘除。因此**绕过本模块直写 L2**（外部系统、另一进程直写同一 Redis key）时，本机最长 `local-expire-seconds` 内仍返回 `null`——强一致场景不要开多级缓存。

**运行时指标（Micrometer，可选依赖）**：引入 micrometer 且宿主注册了 `MeterRegistry` 时自动装配下列 Counter（`cache` 标签值默认 **`multi-level`**，未配置时多副本会聚合到一起）：

| 指标名 | 标签 | 含义 |
|--------|------|------|
| `ypbin.cache.requests` | `level=l1\|l2`、`result=hit\|miss` | 读请求计数（可据此算命中率 `hit / (hit + miss)`） |
| `ypbin.cache.null.sentinel.hits` | `cache` | 被 L1 空值哨兵拦下的**防穿透阻断**次数（与 `l1` 命中同时发生，结果为 `null`） |
| `ypbin.cache.loads` | `cache` | 触发 L2 `getOrLoad` 装载的次数（含「L2 命中」与「真实回源」两种情形，用于观测回源路径是否被高频触发） |

未引入 micrometer 或宿主未注册 `MeterRegistry` 时装配 `CacheMetricsRecorder.NOOP` 空实现（零开销、不改行为）；Micrometer 字节码隔离在 `MicrometerCacheMetrics`，需要自定义指标时提供自己的 `CacheMetricsRecorder` Bean 即可覆盖（`@ConditionalOnMissingBean`）。

`cache` 标签值可配 `ypbin.cache.multi-level.metrics-cache-name`（默认 `multi-level`，支持 `${...}` 占位符，绑定阶段即解析）：

```yaml
ypbin:
  cache:
    multi-level:
      metrics-cache-name: ${HOSTNAME}   # 默认 multi-level；多实例建议配实例名（K8s 中 HOSTNAME 即 Pod 名）
```

- **多实例建议配成实例名**（如 `${HOSTNAME}` 或 `${spring.application.name}:${HOSTNAME}`）：否则各副本产生相同的 `cache` 标签，指标聚合后无法按实例下钻（配合失效广播排查「某实例 L1 未摘除」一类问题；也可用底层 `instance` 标签）。配成空白值启动即失败（空白标签会让所有序列失去区分度）。
- **埋点异常不改变缓存语义**：`CacheMetricsRecorder` 是宿主可自定义的 Bean，其实现抛出的 `RuntimeException` 在调用侧被 `SafeCacheMetricsRecorder` 隔离——只记 **ERROR**（完整堆栈，含方法名与实现类名）后继续，缓存读写的返回值不受影响；`Error`（`OutOfMemoryError` 等 JVM 级故障）仍原样抛出，不被当作「埋点小故障」吞掉。

需要 Redis 专属数据结构（hash/list/set/zset）时，用 `RedisUtils` 静态工具（直接封装 `RedisTemplate` 全能力）：

```java
RedisUtils.setIfAbsent("lock:order:1", "1", Duration.ofSeconds(10));  // 分布式锁
RedisUtils.hSet("user:1", "name", "tom");                            // hash
RedisUtils.zAdd("rank", "player1", 99.5);                            // zset 排行榜
Set<Object> top10 = RedisUtils.zReverseRange("rank", 0, 9);
```

分工：与实现无关的通用缓存走 `CacheService`/`CacheUtils`；Redis 专属结构走 `RedisUtils`。

### security — 认证授权

基于 Sa-Token 封装：

- **全局拦截器**：Servlet Web 环境下自动注册一个 `SaInterceptor`，**做什么由两个开关决定**：`interceptor` 开启时执行全局登录校验，`annotation-check` 开启时执行方法级注解鉴权，两个都关闭时不注册任何拦截器。默认拦截 `/**`，放行 `ypbin.security.excludes`；检测到 api-doc 时自动放行 Swagger/`doc.html`/`v3/api-docs`/`webjars` 等文档路径。

```yaml
ypbin:
  security:
    interceptor: true            # 是否执行全局「登录态」校验（默认开）
    annotation-check: true       # 是否执行方法级注解鉴权（@SaCheckPermission 等，默认开）
    includes: ["/**"]            # 拦截路径
    excludes: ["/login", "/captcha"]   # 放行路径（无需登录）
    exclude-api-doc: true        # 有 SpringDoc 时自动放行文档路径（默认开）
```

**登录校验与注解鉴权是两个独立开关**：`interceptor` 只管 `StpUtil.checkLogin()`，`annotation-check` 只管方法上的 `@SaCheckPermission` / `@SaCheckRole` / `@SaCheckLogin`。**微服务下游服务**（没有 Sa-Token 会话、身份来自网关注入的身份头）应配 `interceptor: false` 而保留 `annotation-check: true`（默认）——这样既不会因登录校验必然失败而 401，注解鉴权又真的生效。两者此前共用一个开关，下游为关登录校验只能把注解鉴权一起关掉，导致权限码全部变成装饰性的。两者都设为 `false` 时不注册任何拦截器（宿主自行接管鉴权）。

下游还需要显式声明身份头信任（默认关闭），**并配置身份头来源签名**（3.5.1 起为强制项，SF-5）：

```yaml
ypbin:
  security:
    interceptor: false
    identity:
      enabled: true                 # 仅当服务位于可信网关之后、且网关负责清洗外部身份头时才可开启
      trusted-source-token: <与网关一致的随机串>   # 必填：校验身份头来源标记（X-Gateway-Signed）
      # trusted-source-header: X-Gateway-Signed  # 可选：覆盖默认标记头名，需与网关一致
```

**身份头来源签名（fail-closed，SF-5）**：身份模式把「请求携带的身份头」当作当前登录用户，因此每个携带身份头的请求都必须带上来源标记——由网关在清洗外部头后签发（`ypbin.gateway.auth.trusted-source-token`）。下游 `identity.trusted-source-token` 必须与网关配置**同一随机串**；未配置而开启身份模式会**启动失败**（不允许"配了 token 才校验、不配就裸奔"的 fail-open）；签名缺失或不匹配的请求一律**拒绝**（业务码 403）——直连下游端口 + 伪造 `X-User-Id` 等头不再能冒充身份。

`identity.enabled: true` 时 starter 会把 `IdentityStpLogic` 注册为 Sa-Token 账号体系实现：注解鉴权以身份头为账号来源，权限数据仍走宿主的 `PermissionProvider`。`StpPermissionAdapter` 会把平台超管约定的 `*:*:*` 归一为 Sa-Token 的 `*` 通配符——`*:*:*` **不是** Sa-Token 的官方通配符（官方「全权限」是单个 `*`），它只按普通权限码参与模糊匹配：能命中含两个及以上冒号的码（如 `system:user:add`），却命不中 `user:add`（只有一个冒号），不归一就会出现「超管反而没权限」。

**identity 的适用边界（判据，也是 2026-10-20 登录 401 事故的结论）**：`identity` 只给
**「位于可信网关之后、不自己签发会话」** 的下游服务（如 system/ai/iot）。**自己签发会话的宿主（如 auth）
必须显式置 `ypbin.security.identity.enabled=false`**——identity 模式下 `StpUtil` 的 token 取自网关身份头，
而 `/auth/login` 请求本身没有身份头 ⇒ 建会话失败 ⇒ **正确口令登录也返回 401**（错误口令反而 409，
故障形态极迷惑）。starter 现在有两道机制兜底：

- **启动告警**：identity 生效且容器里存在路径含 `/login` 的请求映射时，启动期打印 WARN
  （`IdentityLoginConflictWarner`）；检测自身异常只降级为一条带堆栈的 WARN，绝不打断启动；
- **登录 fail-fast**：identity 模式下 `StpUtil.login(...)` 的 5 个重载一律抛
  `IllegalStateException` 并给出修法（取 `IllegalStateException` 而非 `SaTokenException`：
  这是**部署配置错误**，必须 500 暴露，不能被全局异常处理器转成 401/403 而重回迷惑形态）。

该模式下 token 生命周期由网关侧承担：`sa-token.active-timeout` 与自动续期不适用——**有身份头但无 Sa-Token 会话**时 `renewTimeout` 会抛 `SaTokenException`（由 `SaTokenExceptionHandler` 映射为 403），无身份头时按 Sa-Token 基类语义静默返回；`logout` 不改变登录态；`@SaCheckSafe` 等依赖会话的校验一律拒绝（fail-closed，返回 403）；按 token 反查的 API（`isValidToken` / `getLoginIdByToken`）只认与当前请求身份一致的 token。

装配可被覆盖：自定义 `SaTokenWebConfigurer` Bean 可整体替换本配置；自定义 `StpLogic` Bean 会让身份头桥让位（此时账号体系由宿主负责）。**注意**：提供自定义 `WebMvcConfigurer` **不会**替代本配置——两者是并列注册的拦截器。

**管理端点权限收口**（3.5.1 起，反馈 UP-5）：`/actuator/**` 默认是权限模型里的"无主面"——网关只校验登录、下游还把 actuator 排除在 Sa-Token 拦截之外，任何已登录用户都能读平台级指标。显式开启守卫后，servlet 层对管理端点做权限码校验（**fail-closed**）：

```yaml
ypbin:
  security:
    management:
      guard-enabled: true           # 显式开启（默认关，不破坏未配置宿主）
      # base-path: /actuator        # 管理端点基路径，需与 management.endpoints.web.base-path 一致
      # public-paths: ["/health", "/info"]   # 公开端点始终放行（可用性探针，默认 health/info）
      required-permission: system:monitor:view   # 访问其余管理端点所需的权限码（经 PermissionProvider 校验）
```

规则：`health`/`info`（可配 `public-paths`）无条件放行；其余管理端点要求当前用户**已登录**且权限包含 `required-permission`（平台超管 `*:*:*` 自动放行）；`required-permission` 未配置、未登录、或权限不足一律拒绝（业务码 403）。权限数据复用 `PermissionProvider` 扩展点（与注解鉴权同一来源），宿主无需新接口。

**内部调用凭证守卫**（服务间 Feign 直连，默认关闭）：服务间直连不经网关访问 `/internal/**` 时，网关的登录校验管不到这些内部端点（跨租户检索、密钥明文出网等风险）。开启后把「登录可访问」收口为「必须持有内部凭证」：

```yaml
ypbin:
  security:
    internal-token:
      guard-enabled: true                 # 默认 false，显式开启；不装配即完全不改既有宿主行为
      token: <各服务共享的同一随机串>       # 缺省即一律拒绝（fail-closed）；建议经环境变量注入
      # header-name: X-Internal-Token      # 凭证请求头名（默认 X-Internal-Token，需与携带侧逐字一致）
      # envelope-path-patterns: ["/internal/**"]   # ENVELOPE 语义路径（默认 /internal/**；置空即不注册）
      # raw401-path-patterns: ["/internal/mqtt/*"] # RAW_401 语义路径（默认空，即不注册）
```

- **两种拒绝语义并存、按路径配置**：`envelope-path-patterns`（默认 `/internal/**`）→ 抛业务异常，经全局处理器转 **HTTP 200 + `R.code=401`**（浏览器/网关口径）；`raw401-path-patterns`（默认空）→ 写**原始 401**（`{"code":"UNAUTHORIZED","message":"内部调用凭证校验失败"}`），供 EMQX 这类**只看状态码**的对端使用。⚠️ 业务侧切换时若漏配 `raw401-path-patterns`，该路径会**退化为 ENVELOPE（HTTP 200）** ⇒ EMQX 判为投递成功而**静默丢数据**（漏配 ≠ 无校验，而是拒绝形态变了）。同一路径可同时出现在两份清单里：RAW_401 过滤器先执行，两者都通过才放行（纵深防御）。
- **凭证校验 fail-closed**：`token` 未配置、或呈递凭证缺失/不匹配一律拒绝；比较用常量时间 `MessageDigest.isEqual`，日志只记 URI 与「是否携带头」，响应体不含任何输入值。`guard-enabled=true` 但未配置 `token` 时**启动日志显式告警**（受保护路径仍会一律拒绝，不是静默放行）。
- **RAW_401 路径按 Servlet 规范归一化**：Servlet 规范（12.2）只认 `/*` 结尾的路径映射与 `*.ext` 扩展名映射；Spring 习惯的 `/internal/mqtt/**` 会被容器当作**精确字面量**匹配 ⇒ 请求完全跳过过滤器、退化为 HTTP 200（同样是 EMQX 静默丢数据）。启动时尾部 `/**` 自动归一化为 `/*`（打 INFO），其余含通配却无法被 Servlet 规则解释的写法**启动即失败**，不再静默退化。
- **从 Sa-Token 登录拦截中豁免**：守卫接管路径（两份清单的合集，RAW_401 侧用归一化后的结果）经 `SecurityExcludePathProvider` 自动加入登录放行清单，放行范围为守卫覆盖范围的**子集**（不放大、不做 Ant 扩宽，避免留下「既无登录校验、又无凭证校验」的裸路径；实际比 RAW_401 过滤器更窄）。否则 Sa-Token 的全局登录拦截会抢先生效，服务间 Feign 直连（只有 `X-Internal-Token`、没有用户会话）在守卫拿到控制权前就抛 `NotLoginException`、内部调用全部失败——接入方无需手工往 `ypbin.security.excludes` 添加。
- `LoginHelper`：`login(userId)` / `getUserId()` / `logout()`，统一以 `Long` 用户 ID 进出。
- `UserContext` + `LoginUser`：当前登录用户门面，登录时 `setLoginUser` 存会话，任意层 `getLoginUser`/`getUserId`/`getUsername`/`getTenantId`/`getClientId`/`getClientType`/`getAuthType` 读取。
- 登录客户端：`LoginClientProvider` 提供客户端配置，`LoginHelper.login(userId, LoginClientRequest)` 按客户端独立策略登录；starter 提供配置文件版默认实现，admin 有客户端管理表时实现 Provider 覆盖即可。

**登录客户端策略**：适合后台、App、小程序、开放 API 等不同入口配置不同 token 有效期、活跃超时、多端并发和登录方式。starter 只提供运行时抽象，不内置 admin 表和页面。

```yaml
ypbin:
  security:
    client-enabled: true
    default-client-id: web-admin
    clients:
      - client-id: web-admin
        client-type: WEB
        auth-types: [ACCOUNT, PHONE, EMAIL]
        timeout: 86400              # Token 固定有效期(秒)，为空使用 sa-token 全局配置
        active-timeout: 1800        # 活跃超时(秒)，为空使用 sa-token 全局配置
        concurrent: true            # 是否允许同账号多端同时登录
        share: false                # 多端登录是否共享同一个 token
        max-login-count: -1         # 同账号最大登录数量，-1 不限制
        replaced-range: ALL_DEVICE_TYPE
        replaced-login-exit-mode: OLD_DEVICE
        overflow-logout-mode: KICKOUT
        enabled: true
```

登录流程示例：

```java
LoginClientRequest clientReq = new LoginClientRequest(req.getClientId(), req.getAuthType());
clientReq.setClientSecret(req.getClientSecret());      // 浏览器端可不传；服务端/开放平台可启用
clientReq.setDeviceId(req.getDeviceId());              // App/多设备场景可传
LoginClient client = LoginHelper.login(userId, clientReq);

LoginUser user = new LoginUser(userId, username);
user.setClientId(client.getClientId());
user.setClientType(client.getClientType());
user.setAuthType(clientReq.getAuthType());
UserContext.setLoginUser(user);
```

admin 接数据库客户端管理时，只需实现：

```java
@Component
public class DbLoginClientProvider implements LoginClientProvider {
    @Override
    public Optional<LoginClient> findByClientId(String clientId) {
        // 从 sys_client 查询并转换为 LoginClient
    }
}
```

**Token 续期**：Sa-Token 是「续期」机制，不是 OAuth2 的 access+refresh 双令牌——不换 token，延长现有 token 有效期。两层超时：

```yaml
sa-token:
  timeout: 2592000          # 固定有效期(秒)，30 天，到点必过期
  active-timeout: 1800      # 活跃超时(秒)，30 分钟无操作则冻结
  auto-renew: true          # 活跃用户自动续期（开启后通常无需手动续）
```

开了 `auto-renew` 后活跃用户的 token 自动续期，一般不用手动调。需要显式控制或查剩余时长时用 `LoginHelper`：

```java
long timeout = LoginHelper.getTokenTimeout();          // 剩余有效期(秒)，-1 永不过期
long active = LoginHelper.getTokenActiveTimeout();     // 距被冻结剩余(秒)
LoginHelper.renewTimeout(3600);                        // 手动重设有效期
LoginHelper.updateLastActiveToNow();                   // 续活跃，避免被冻结
SaTokenInfo info = LoginHelper.getTokenInfo();         // token 完整信息
```

> 需要开放平台级 access+refresh 双令牌，才引 `sa-token-oauth2`；后台管理系统用上面的续期即可，不必上 OAuth2。
- 权限数据源：实现 `PermissionProvider` 提供用户的权限码与角色码，框架自动适配为 Sa-Token 的 `StpInterface`，无需直接依赖 Sa-Token API。

获取当前登录人信息：

```java
// 登录成功后写入完整用户信息到会话
LoginUser user = new LoginUser(userId, "tom");
user.setNickname("汤姆");
user.setTenantId(1001L);
user.setDeptId(8L);
user.setRoles(Set.of("admin"));
UserContext.setLoginUser(user);

// 之后任意层读取
Long userId = UserContext.getUserId();                 // 当前用户 ID（来自 Sa-Token 登录态）
Optional<LoginUser> current = UserContext.getLoginUser(); // 完整登录用户信息
Optional<String> name = UserContext.getUsername();     // 用户名
Optional<Long> tenant = UserContext.getTenantId();     // 租户 ID
Optional<String> clientId = UserContext.getClientId(); // 客户端 ID
UserContext.setAttribute("postId", 66L);               // 业务自有字段另存
Optional<Long> post = UserContext.getAttribute("postId", Long.class);
```

```java
@Component
public class MyPermissionProvider extends AbstractPermissionProvider {
    @Override
    protected List<String> permissionsOf(long userId) {
        return permissionService.listByUserId(userId);
    }

    @Override
    protected List<String> rolesOf(long userId) {
        return roleService.listCodesByUserId(userId);
    }
}
```

推荐继承 `AbstractPermissionProvider`（**新增类型，不改变 `PermissionProvider` 签名**）：它把「Sa-Token loginId → 业务 userId」的解析口径（`null`/非数字/带空白的数字）与 fail-closed 骨架收敛到框架侧——解析失败记 WARN 并返回空集合且不发起数据源调用，数据源返回 `null` 记 ERROR 并返回空集合；数据源自身抛出的异常原样上抛（不伪装成「空权限」）。直接实现 `PermissionProvider` 仍然合法，需要虚拟主体等特殊分支时也可覆写 `getPermissions`/`getRoles`。

引入本模块后会自动对接 data 的审计字段（用当前登录用户填充 createUser/updateUser）。

**密码编码器** `PasswordEncoderUtil`：BCrypt 加密（自带随机盐），校验用 `matches` 而非比较密文：

```java
String hash = PasswordEncoderUtil.encode(rawPassword);
boolean ok = PasswordEncoderUtil.matches(rawPassword, hash);
```

**密码安全策略**：复杂度校验 + 错误锁定的运行时能力。starter 提供能力与扩展点，不内置策略配置表；策略来源可用配置文件，也可由业务系统实现 `PasswordPolicyProvider` 从配置中心/数据库读取，支持后台可视化调整。

```yaml
ypbin:
  security:
    password:
      min-length: 8               # 最小长度
      max-length: 32              # 最大长度
      require-digit: true         # 必须含数字
      require-letter: true        # 必须含字母
      require-uppercase: false    # 必须含大写
      require-symbol: false       # 必须含特殊字符
      require-lowercase: false    # 必须含小写
      allow-contain-username: false  # 是否允许含用户名（含反序）
      error-lock-count: 5         # 登录错误锁定阈值，0=不锁定
      lock-minutes: 15            # 账号锁定时长(分钟)
      expiration-days: 0          # 密码有效期(天)，0=永不过期
      expiration-warning-days: 0  # 到期提醒天数，0=不提醒
      history-count: 0            # 历史密码不可重复次数，0=不校验
```

> 策略每次实时读取：配置文件方式改 yml 需重启生效；若 admin 实现 `PasswordPolicyProvider` 从数据库读，则后台改配置即时生效，无需重启。

复杂度校验用 `PasswordValidator`（改密/注册时）：

```java
PasswordCheckResult result = passwordValidator.check(rawPassword, username);
if (!result.passed()) {
    throw new BusinessException(result.message());
}
```

错误锁定用 `PasswordAttemptLimiter`（登录流程）。账号标识大小写归一，计数默认按 `账号:IP` 维度：

```java
limiter.checkLocked(username, ip);        // 登录前：已锁定抛 AccountLockedException
if (!PasswordEncoderUtil.matches(raw, hash)) {
    limiter.recordFailure(username, ip);  // 密码错误：计数 +1，本次即达阈值则直接抛锁定
    throw new BusinessException("用户名或密码错误");
}
limiter.reset(username, ip);              // 登录成功：清除计数
```

后台/前端可查锁定状态与解锁：

```java
LockStatus status = limiter.getLockStatus(username, ip); // 是否锁定/失败次数/剩余次数/剩余解锁秒数
limiter.unlock(username);                                // 管理员解锁：清除该账号全部维度（无需知道被哪些 IP 锁）
```

计数默认存 Redis（有 Redis 时自动用，多节点共享）、否则内存，锁定时长即计数键 TTL、到期自动解锁。

密码有效期用 `PasswordExpiration`（纯计算，"强制改密"的登录拦截编排由业务侧结合用户表的最后改密时间实现）：

```java
boolean expired = passwordExpiration.isExpired(user.getPwdResetTime());   // 是否已过期
boolean warn = passwordExpiration.shouldWarn(user.getPwdResetTime());     // 是否进入到期提醒窗口
long days = passwordExpiration.remainingDays(user.getPwdResetTime());     // 距过期剩余天数
```

历史密码不重复（`historyCount`）由 starter 提供策略值，历史密码表与比对由 admin 侧实现。

**在线用户**：基于 Sa-Token 会话枚举在线登录记录，支持查询与强制下线。表与页面归 admin，starter 提供运行时 `OnlineUserService`：

```java
@Autowired
private OnlineUserService onlineUserService;

List<OnlineUser> all = onlineUserService.list();          // 全部在线（一个 token 一条）
List<OnlineUser> hit = onlineUserService.list("张三");     // 按用户名/昵称过滤
onlineUserService.kickoutByToken(token);                  // 踢某个登录设备
onlineUserService.kickoutByUserId(userId);                // 踢某用户全部设备
```

用户名/昵称/租户/客户端等展示字段来自登录时写入会话的 `LoginUser`；IP/浏览器/操作系统/登录时间为可选，登录成功时用 `OnlineUserHelper.record(ip, browser, os)` 记录即可在列表展示：

```java
LoginHelper.login(userId, clientReq);
UserContext.setLoginUser(loginUser);
OnlineUserHelper.record(ip, browser, os);   // 可选：记录终端信息供在线列表展示
```

#### 访问黑名单（`ypbin.security.blocklist`）

按 IP/CIDR、User-Agent 关键字、路径前缀拦截恶意扫描、爬虫与暴力破解；**默认关闭**，宿主显式
`ypbin.security.blocklist.enabled=true` 才装配。命中返回 HTTP 403 + `R.code=403`（入口拒绝例外，
见 `CONTRACT.md` §2.1），并可在窗口内累计违规自动封禁 IP。

| 配置键 | 默认值 | 说明 |
|---|---|---|
| `enabled` | `false` | 总开关；关闭时仍提供内存 `BlocklistStore` 供业务注入，但不注册过滤器 |
| `order` | `Integer.MIN_VALUE+50` | Servlet 过滤器顺序（早于 XSS） |
| `exclude-paths` | `/actuator/health`、`/actuator/health/**`、`/error` | 永不拦截的路径 |
| `exclude-ips` | 空 | 放行 IP/CIDR；**回环不再默认放行**，同机反代请显式配置并同时配可信代理 |
| `trusted-proxies` | 空 | 可信代理 IP/CIDR；只有直连地址命中时才采信 `X-Forwarded-For` / `X-Real-IP`，从右往左取第一个不可信地址 |
| `rules` | 空 | 静态规则（管理端也可下发，二者合并） |
| `rules-cache-seconds` | `5` | Servlet 与网关共用的规则本地缓存 |
| `response-message` | `访问已被限制` | 命中文案 |
| `auto-ban.enabled` | `true` | 自动封禁开关（总开关开启时生效） |
| `auto-ban.threshold` / `window-seconds` / `ban-seconds` | `20` / `60` / `600` | 窗口内次数阈值、封禁时长 |
| `auto-ban.max-violation-entries` | `10000` | 内存存储违规计数上限，超过先清理过期项 |
| `auto-ban.status-codes` | `[429]` | 过滤器按传输层状态码计数的集合；**默认只认真 429** |
| `auto-ban.path-prefixes` | 登录类路径 | 非 429 状态码只在匹配路径上计数 |

**登录失败计数**：本仓业务响应恒 HTTP 200，登录失败是 `200 + R.code=401`，过滤器看不到。`PasswordAttemptLimiter`
已在 `recordFailure` 时调用 `BlocklistAutoBanRecorder#recordLoginFailure(ip)`；宿主自定义登录流程时直接注入
`BlocklistAutoBanRecorder` 调用即可，不要改过滤器去解析响应体。只有真 429（或宿主显式配置的真 401/403）才由
`AccessBlocklistFilter` / `AccessBlocklistGlobalFilter` 自动计数。
注意：`recordFailure` 的 `scope` 需传客户端 IP；不传时只做账号锁定，不进入 IP 自动封禁。

**部署判据**：同机 nginx、LB、K8s Ingress 必须配置 `trusted-proxies`，否则 `getRemoteAddr()` 是代理地址；
`exclude-ips` 默认不再放行 `127.0.0.1`，避免「反代地址命中放行 ⇒ 黑名单静默全放行」。检测到转发头但未配置
可信代理时会打印一次 WARN。

**Redis / Cluster**：规则 Hash、规则临时键、自动封禁索引都带 `{rules}` hash tag；单个 IP 的违规计数键与封禁键
都带 `{ip:<ip>}` hash tag，`RENAME` 与 Lua 多 key 脚本不会 CROSSSLOT。自动封禁索引用单个 Hash 保存
「IP → 到期时间|原因」，列表读取不逐节点 `SCAN`。Redis 读取失败沿用最近快照，封禁查询失败按未封禁处理。

**管理端接入**：数据库是规则事实源，保存后调用 `BlocklistStore#replaceRules` 全量下发；人工封禁/解封用
`ban(ip, duration, reason)` / `unban(ip)`；自动封禁列表用 `autoBans()`。管理表、页面与权限归 admin。

### license — 商业授权

面向「按授权交付」的商业软件：供应方离线签发授权，运行端离线验签放行。基于国密 SM2（签名验签）+ SM4（授权文件对称加密）+ SM3（机器指纹摘要），私钥只在供应方签发端持有，运行端仅需公钥，无需联网即可校验。

- **一行集成**：在需保护的方法或类上标注 `@LicenseCheck`，进入方法前自动校验当前授权；类上标注对其下所有方法生效，方法上可覆盖。注解写在接口方法上同样生效（实现类 + CGLIB、接口 + JDK 代理等组合均已覆盖）。校验不通过抛授权异常，由全局异常处理器转统一响应体。
- **校验维度按需组合**：基础可用性（合法或宽限期内，过期即拦截，默认）；`module()` 要求授权范围包含指定功能模块，实现模块级细粒度授权；`online()` 要求触发一次联机回验以感知远程吊销（需接入联机校验扩展点）。
- **机器指纹绑定**：`MachineFingerprint` 采集主机特征生成 SM3 摘要，授权文件可绑定指纹，换机即失效，默认开启。
- **离线状态机**：`LicenseStatus` 表达合法 / 宽限期 / 过期 / 非法等状态，`LicenseManager` 加载并缓存当前授权，`LicenseVerifier` 做验签与状态判定。
- **启动策略**：默认缺授权即启动失败并暴露原因，避免「以为受保护实则裸奔」；`allow-startup-without-license: true` 则以「非法不可用」状态启动，受保护能力被拦截、其余照常，适配先启动后补授权的交付流程。

```yaml
ypbin:
  license:
    enabled: true                       # 是否启用授权校验（默认开）
    public-key: <SM2 公钥 Base64>        # 运行端仅需公钥验签，私钥仅供应方签发端持有
    secret-key: <SM4 密钥 Base64>        # 授权文件对称加解密密钥（16 字节）
    location: ./license.dat             # 授权文件路径
    fingerprint-enabled: true           # 机器指纹绑定校验（默认开）
    allow-startup-without-license: false # 无授权文件时是否允许启动（默认否）
```

```java
@LicenseCheck                            // 基础可用性校验
public void export() { ... }

@LicenseCheck(module = "report")         // 额外要求授权含 report 模块
public void report() { ... }

@LicenseCheck(online = true)             // 额外触发联机回验
public void sync() { ... }
```

**健康指示器** `LicenseHealthIndicator`（可选，需 classpath 有 Health API——Boot 4 起位于 `spring-boot-health`，本模块仅声明为 `optional`，未引入则不装配）：把授权状态与**证书剩余有效天数**暴露到健康端点，供 Prometheus / Grafana 做续期预警。details 含 `status`（`LicenseStatus.name()`，如 `LEGAL` / `GRACE`）、`description`、`reason`（有则给）、`licenseLoaded`（`false` 表示无授权启动），以及授权标识、被授权方、有效期、模块清单与 `remainingDays` / `graceRemainingDays`（均按**自然日差**计算，避免「不足 24 小时算 0 天」的错觉；无宽限期时 `graceRemainingDays` 等于 `remainingDays`）。状态映射：`ILLEGAL` ⇒ `DOWN`，其余（合法 / 宽限期）⇒ `UP`——**宽限期对外是 `UP`，但 details 的 `status` 标 `GRACE`**，接入方可据此分级告警，而不是把整个应用标成 `DOWN`。不输出任何密钥、机器指纹或授权串原文。

**启动失败诊断** `LicenseStartupFailureAnalyzer`：经 `META-INF/spring.factories` 的 `org.springframework.boot.diagnostics.FailureAnalyzer` 注册，把启动期 `LicenseException` 的数百行堆栈转成 Boot 官方的 **Description + Action**，Action 按错误码给出具体配置项——`LICENSE_MISSING` → `ypbin.license.location` / `allow-startup-without-license`；`LICENSE_CORRUPTED` → 授权文件完整性与 `public-key` / `secret-key`；`LICENSE_REMOTE_REJECTED` → `ypbin.license.online.*` 与签发端「开放应用」状态；`LICENSE_FINGERPRINT_MISMATCH` → 重新签发或 `fingerprint-enabled`；`LICENSE_EXPIRED` / `LICENSE_NOT_YET_VALID` / `LICENSE_CLOCK_TAMPERED` → 有效期与系统时间。**只提示，不改变任何启动/拒绝行为**（fail-fast 语义保持原样）。

**扩展点**：`LicenseStore`（授权串存取，默认文件实现 `FileLicenseStore`）、`RemoteVerifyProvider`（联机回验来源）；集成侧 `LicenseLoginVerifier`（登录时校验授权）、`OnlineVerifyJob`（周期联机回验）。签发端能力（签发 / 审批 / 密钥托管 / 交付）由 admin 授权管理台承载，starter 只提供运行时抽象与验签地基。

**联机校验（可选，感知远程吊销）**：需引入 `ypbin-starter-sign`（接口签名）并配置服务地址，自动装配 `HttpRemoteVerifyProvider` 参考实现。响应 `valid` 字段为明确布尔值时才算「明确裁决」：`true` 放行并进入长缓存窗口，`false` 阻断且不缓存；其余一切（网络不可达/超时/非 200/解析失败/`valid` 缺失或非布尔）都是「放行但不明确」，只进入更短的放行窗口，绝不当作明确有效——避免网络抖动锁死业务，同时绝不掩盖明确吊销。吊销感知延迟 ≤ 缓存窗口。

```yaml
ypbin:
  license:
    online:
      base-url: https://license-admin.example.com   # 联机校验服务根地址；配置后启用
      access-key: <开放应用 AK>                      # 签发端「开放应用管理」为消费端应用签发
      secret-key: <开放应用 SK>                      # 私有密钥，参与请求签名，不下发
      timeout: 5s                                   # 单次校验超时（默认 5s）
      cache-seconds: 3600                           # 长缓存窗口（默认 1 小时）：明确有效后窗口内不重复联机
      fail-open-cache-seconds: 60                    # 放行窗口（默认 1 分钟）：不明确裁决结果的短缓存，防止联机服务故障时被打爆
      fail-open-threshold: 5                         # 连续放行次数阈值（默认 5）：达到后放行窗口升级为退避窗口
      fail-open-backoff-seconds: 300                 # 退避窗口（默认 5 分钟）：连续放行超阈值后使用，仍是放行不是拒绝
```

- **鉴权**：请求经接口签名（`accessKey/timestamp/nonce/sign` 四件套）上报授权编号与机器指纹；应用级 AK/SK 独立可吊销，某应用密钥泄露只影响该应用，可在签发端禁用/重置。
- **缓存窗口**：服务端明确返回有效后，窗口内 `@LicenseCheck(online=true)` 直接放行、不再发 HTTP；「放行但不明确有效」进入更短的放行窗口，连续多次不明确裁决后自动升级为更长的退避窗口，均在窗口到期后重新联机——服务恢复后吊销可被及时感知，故障期间也不会被高频调用打爆。缓存命中判断与实际联机调用之间做了单飞（single-flight），并发请求在缓存未命中时只会有一次真正的 HTTP 调用。
- **安全提示**：机器指纹经请求参数上报，生产环境联机校验服务建议启用 HTTPS，减少指纹在公网传输被窃听的风险。
- **依赖说明**：`ypbin-starter-sign` 是可选依赖，仅启用联机校验时引入；未引入则 HTTP 联机校验不装配，纯离线授权不受影响。

### api-doc — API 文档

SpringDoc OpenAPI 开箱即用，配置文档元信息：

```yaml
ypbin:
  api-doc:
    enabled: true
    disable-in-prod: true        # 生产环境关闭文档端点（默认 true，重要安全默认值）
    title: 订单服务 API
    description: 订单中心接口文档
    version: 1.0.0
    group-name: default
    default-group-enabled: true  # 是否创建默认分组
    order-enabled: true          # 是否启用 @ApiOrder 排序
    paths-to-match: ["/**"]      # 纳入文档的路径
    paths-to-exclude: ["/error", "/actuator/**"]
    packages-to-scan: []         # 限定扫描包（空=全部）
    packages-to-exclude: []
    security-headers: ["Authorization", "X-Request-Id", "X-Tenant-Id", "X-Version"]  # 全局请求头
    contact:
      name: wenbin
      email: dev@example.com
      url: https://example.com
    license:
      name: Apache-2.0
      url: https://www.apache.org/licenses/LICENSE-2.0
```

启动后访问 `/swagger-ui.html`。**生产安全**：`disable-in-prod` 默认 `true`，在 `prod` profile 下自动关闭 SpringDoc 端点，避免接口文档对外暴露。

**接口排序** `@ApiOrder`：控制 Controller / 方法在文档中的展示顺序（数值小的靠前），需 `order-enabled: true`：

```java
@ApiOrder(1)
@RestController
public class UserController { ... }
```

### iot — IoT 域通用原语

IoT 业务通用的纯函数校验口径（下沉自 ypbin-iot，零 IO、无 Spring 依赖）：

- `RequestIdRules`：请求 ID 形态（`[A-Za-z0-9_.:-]{1,64}`，入站幂等键与下行命令共用唯一口径）；
- `PropertyIdRules`：点位标识形态（同字符集，1~128）+ 统一非法原因文案；
- `AvailabilityRules`：可用率固定口径（GOOD 判定、0.995 目标、断档上限公式、东八区墙上时间）。

```java
RequestIdRules.isValid("cmd-1");        // true
PropertyIdRules.isValid("temperature"); // true
```

### storage — 文件存储

本地 + S3 兼容对象存储（阿里云 OSS / 腾讯云 COS / MinIO / 七牛等），支持多存储源共存、按 platform 路由：

```yaml
ypbin:
  storage:
    default-platform: local-disk
    local:
      - platform: local-disk
        base-path: /data/files
        domain: https://cdn.example.com
    oss:
      - platform: aliyun
        endpoint: https://oss-cn-hangzhou.aliyuncs.com
        bucket: my-bucket
        access-key: ${OSS_AK}
        secret-key: ${OSS_SK}
```

```java
@Autowired
private FileStorageService fileStorageService;

FileInfo info = fileStorageService.upload(inputStream, "a.png")
    .platform("aliyun")       // 不指定则用默认平台
    .path("images/")
    .execute();
```

扩展点：`StorageStrategy`（新增存储后端）、`FileProcessor`（上传前校验/改名/生成路径责任链）、`FileRecorder`（记录文件元数据）。S3 上传对未知大小的流会落临时文件规避 OOM，直链自动 URL 编码。

**零配置行为**：未配置任何 `local`/`oss` 源且未指定 `default-platform` 时，模块自动注册一个 platform 为 `default` 的本地源，根目录为 `${java.io.tmpdir}/ypbin-storage`，并打印 INFO 说明。该兜底可用 `ypbin.storage.auto-local-enabled=false` 关闭（关闭后零配置调用 `StorageRouter.route(null)` 会按原语义抛「未指定存储平台」）。生产环境建议显式配置持久化目录，临时目录在容器重启后可能丢失。

**后台动态配置**：存储源默认读 `ypbin.storage.*`，也可由业务方实现 `StorageConfigProvider` 从数据库读取，后台改完调 `StorageStrategyRebuilder.rebuild()` 即时生效（`StorageRouter` 原子刷新，新增/修改/删除的源立即路由，无需重启）：

```java
@Component
public class DbStorageConfigProvider implements StorageConfigProvider {
    @Override public List<LocalConfig> getLocalConfigs() { /* 查存储配置表 */ }
    @Override public List<OssConfig> getOssConfigs() { /* 查存储配置表 */ }
    @Override public String getDefaultPlatform() { /* 默认平台 */ }
}

// 后台保存存储配置后：
storageStrategyRebuilder.rebuild();   // 即时生效
```

### log — 操作日志

`@Log` 注解 AOP 采集，**异步持久化**不阻塞业务：

```java
@Log(value = "创建订单", module = "订单", includes = Include.REQUEST_BODY)
@PostMapping("/orders")
public R<Void> create(@RequestBody OrderReq req) { ... }
```

- `Include` 控制采集粒度：请求头/体/参数、响应体、IP、浏览器、OS、登录客户端信息。默认采集请求参数 + IP + 客户端信息（不采集请求/响应体，防敏感信息与大报文落库）。
- 请求体从 AOP 入参序列化（能拿到 `@RequestBody` 的 JSON），过滤文件流等不可序列化参数。
- 浏览器/操作系统由 User-Agent 解析分别提取（如 `Chrome 120` / `Windows 10`），非原始 UA 整串。
- 持久化：实现 `LogDao` 落库（默认仅打印到日志）；操作人来源实现 `LogUserProvider`。
- **IP 采集口径**：操作日志与访问日志统一使用 `ClientIpResolver`，与访问黑名单同规则——只有直连地址命中 `ypbin.security.blocklist.trusted-proxies` 时才采信 `X-Forwarded-For` / `X-Real-IP`，并从右往左取第一个不可信地址；未配置可信代理时只记录直连地址，客户端自行追加的转发头不会进入日志。服务位于反向代理之后时，务必把代理出口地址配进 `trusted-proxies`，否则日志记录的是代理地址。
- **微服务跨服务上报（推荐）**：下游服务没有数据源时，不必自己实现 `LogDao`、也不必写任何自动配置顺序——只需把自家的远程客户端适配成窄端口 `RemoteLogIngestClient`，starter 会自动用远端实现替换默认的「只打印」实现并保证先于默认实现求值：

  ```java
  @Bean
  RemoteLogIngestClient remoteLogIngestClient(ISystemClient systemClient) {
      return systemClient::ingestLog;   // 返回 starter 的 R<Void>，不依赖任何业务结果类型
  }
  ```

  `RemoteLogDao` 的失败语义是**记完整堆栈并上抛**（传输异常原样重抛；业务失败显式构造 `IllegalStateException`），绝不静默丢日志；异常由异步监听器捕获并记录，不影响业务请求。
- 操作人（`userId`）与登录客户端信息（`clientId/clientType/authType`）：**引入 security 模块后自动对接登录态，身份头模式与单体会话均生效**（security 桥接 `LogUserProvider`/`LogClientProvider` 并前置于 log 默认空实现注册），无需业务实现即可记录“谁、从哪个客户端、用什么方式”操作。其中 `userId` 取自适应入口（身份头**优先**、无身份头回退 Sa-Token 会话——两者同时存在时取身份头值）；三个客户端字段不在网关签发的身份头里，由 security 按 userId 从账号会话中的 `LoginUser` 读取，读不到时留空并记 error（不臆造取值）。
- IP 归属地（`location`）：默认不解析（字段留空）。需要时实现 `IpLocationResolver` 扩展点（接 ip2region 等 IP 库），采集时自动填充：

```java
@Component
public class Ip2regionLocationResolver implements IpLocationResolver {
    @Override
    public String resolve(String ip) { /* 查 IP 库返回“广东省深圳市” */ }
}
```

- 写日志通过事件 + `@Async` 异步执行，DB 抖动不影响主接口（异步线程无 Sa-Token 上下文时，操作人取值安全降级不报错）。

**全量访问日志**（与 `@Log` 互补，无需注解）：基于 AOP 切面记录控制器请求/响应的分块日志——Request/Response Start/End、方法/URI/参数（JSON）、逐请求头（敏感头自动掩码）、IP、响应体、耗时，调试友好：

```yaml
ypbin:
  log:
    access:
      enabled: true
      exclude-path-patterns: ["/actuator/**", "/static/**"]
      mask-headers: [authorization, cookie, token]   # 头名小写包含任一关键字即掩码值
```

请求/响应体按 DTO 字段掩码：字段标 `@LogMask` 后，该字段在访问日志的 JSON 序列化里固定替换为 `******`，不影响该 DTO 正常序列化为接口响应：

```java
public class LoginReq {
    private String username;
    @LogMask
    private String password;   // 日志里打印 "password":"******"，接口响应不受影响
}
```

`@LogMask` 只作用于访问日志专用的序列化器，无侵入性；密码、密钥、Token 等字段应标注。

输出形如：

```
================  Request Start  ================
===> GET: /orders Parameters: {"current":1,"size":10}
===Headers===
  content-type: application/json
  Authorization: ******
===IP===  10.0.0.1
================   Request End   ================

================  Response Start  ================
===Result===  {"code":200,"data":[...]}
<=== GET: /orders (12 ms)
================   Response End   ================
```

> 注意：请求参数（含登录接口的 `@RequestBody`）会以 JSON 打印到日志，敏感**头**默认掩码、请求体不掩码——生产环境请按需通过 `exclude-path-patterns` 或日志级别控制。方法抛异常时 `===Result===` 打印 `exception: {message}` 后继续抛出（由全局异常处理器接管）。

`@Log` 精准采集业务操作（可落库），访问日志是全量流水（打印到日志），按需选用或并用。

### tracking — 埋点

面向「用户怎么用、卡在哪一步、哪个页面慢」的行为事件采集内核。它与相邻能力是**三条不同的线**，不要混用：

| 能力 | 回答的问题 | 可丢？ | 主体 |
|---|---|---|---|
| `log`（审计） | 谁对什么做了什么 | 否 | 必须已认证 |
| 监控指标（actuator / Micrometer） | 系统是否健康 | 是 | 无 |
| `tracking`（埋点） | 用户怎么用、卡在哪 | **是** | 可匿名 |

**默认关闭**（`ypbin.tracking.enabled=false`，采集端点另有 `ingest-enabled`）：埋点会引入一个匿名可写入口，默认开启不是合理的默认值。开启后应覆盖 `TrackEventSink` 落库；未覆盖时装配期会打印一次 WARN 并只把事件打到应用日志——刻意不静默，避免「配了埋点却没有数据」。

**微服务跨服务上报（推荐）**：下游服务没有 `sys_track_event` 数据源时，只需提供窄端口 `RemoteTrackIngestClient` 适配 Bean，starter 会自动装配远端 `TrackEventSink`（先于默认「只打印」落点求值，宿主无需写 `beforeName`）：

```java
@Bean
RemoteTrackIngestClient remoteTrackIngestClient(ISystemClient systemClient) {
    return systemClient::ingestTrackEvents;
}
```

失败同样是「记完整堆栈并上抛」：由采集链路计入失败计数、退避后重试一次后丢弃（不无限重试），不会波及业务请求线程。

```yaml
ypbin:
  tracking:
    enabled: true
    ingest-enabled: false        # 采集端点单独开关
    batch-size: 200
    queue-capacity: 10000        # 有界队列，满即丢弃并计数（严禁无界）
    max-events-per-request: 50
    max-payload-bytes: 8192
    max-request-bytes: 262144    # 实际读流限长（chunked 也拦得住）；与业务共用 Servlet 线程池
    anonymize-ip: true           # IPv4 保留 /24、IPv6 保留 /64（:: 压缩形态同样处理）
    path: /tracking/ingest       # 端点路径（网关前带服务短名，如 /system/tracking/ingest）
    app-id: ypbin-admin-ui       # 事件的应用维度（请求体未带 appId 时使用）
    flush-interval-ms: 1000
    sink-retry-backoff-ms: 100   # 落点写入失败后重试一次的退避
    trust-forwarded: false       # 网关之后需开启，否则记录到的是网关地址
```

**事件目录是唯一事实源**：事件码形如 `{domain}.{object}.{action}`，**禁止动态拼接**，未登记的事件码在采集入口即被拒绝、不会静默入库。目录分**两层**，运行时合并：

| 层 | 位置（谁维护） | 放什么 |
|---|---|---|
| **base** | starter 仓的 `docs/tracking-events.json`（平台维护） | **任何宿主都会用**的事件：web 行为（页面/点击/性能/错误）、API 调用、认证（`auth.user.login` / `auth.user.logout` —— 宿主的登录/登出录制方直接引用它们） |
| **project** | **宿主项目仓**的 `src/main/resources/META-INF/ypbin/tracking-events.json`（宿主维护，随宿主 jar 打包） | 宿主**自己的业务事件**（如 `system.user.export`）。starter 不替任何人预置业务示例事件 |

**为什么分层**：事件码是「生产者（客户端）与平台（采集端）之间的接口」。目录原先由平台单方持有，别的项目要加事件只能改 starter（于是诞生了无人发送的公共事件），或整个覆盖目录（覆盖者须自行维护全部事件）。分层后宿主只维护自己那一份，**未提供 project 文件的宿主 = 纯 base，零破坏**。

**合并规则（决定 ②）**：两层资源**同名同路径、不同 jar**，运行时由 `classpath*:` 取回**全部**同名资源、再按「资源所在归档是否为 starter 自身归档」区分两层后合并（不能用 `getResource` 只取其一——类路径命中顺序不可靠）。

- 同一事件码**以 project 为准**；
- 覆盖发生时**必定逐字段打印差异**（`description` 变化、`properties` 新增/删除、属性 `type`/`maxLength` 变化），logger 名为 `cn.ypbin.starter.tracking.core.TrackingCatalogLoader`；`TrackingEventCatalog#overriddenCodes()` 把同一事实暴露给程序化使用方（监控、管理界面），使「该条已被覆盖」始终可观测。**这是本仓唯一有意偏离「禁静默降级」的地方：用「必须打印差异 + 可编程标注」替代「直接失败」，故实现时不得省略打印。**
- 载入失败一律失败，不降级：base 缺失、宿主侧出现**两份及以上**同名目录（无法确定优先级）、schemaVersion 不识别、资源损坏、同一文件内事件码重复，均在启动期直接抛错。**已知边界**：宿主若用 uber/shade 打包，把 starter 的目录资源与自己的同名资源合并进**同一个**归档，两层会退化为一份；需要分层能力的宿主请勿合并该资源。

改动目录后必须重新生成 / 校验：

```bash
node tools/export-tracking-events.mjs           # 从 base 生成 Java 常量 + 运行时资源
node tools/export-tracking-events.mjs --check   # 漂移门禁（改目录忘记重生成会被 CI 拦下）

# 读两份（base + 宿主 project）并输出联合结果；覆盖差异必定打印到 stderr
node tools/export-tracking-events.mjs --host <宿主资源目录或文件> --merged-out <文件|->   # `-` 即 stdout
node tools/export-tracking-events.mjs --check --host <...> --merged-out <文件>            # 校验联合结果未漂移
```

- 生成物为 `TrackingEventCodes`（编译期常量）与 `META-INF/ypbin/tracking-events.json`（运行期校验用）；**starter 只生成 base 的那份**（现有常量名不删不改），宿主自有事件的常量请宿主自己的工具生成到宿主源码树，**不要复用 starter 的包名**（避免两类事实源混在一起）。
- 联合结果里的顶层 `overriddenCodes` 字段即「被 project 覆盖且字段确有变化」的事件码标注；该字段刻意放在顶层，使 `events` 数组仍能被运行时的 `TrackingEventCatalog` 直接解析。

**持久化扩展点**（在采集消费者线程被调用，与业务请求线程隔离，允许阻塞）：

```java
@Bean
public TrackEventSink trackEventSink(TrackEventMapper mapper) {
    return events -> mapper.batchInsert(events);
}
```

> ⚠️ 落库实现必须**幂等**：同一 `eventId` 重复写入不得产生重复行。批量插入请用 `ON DUPLICATE KEY UPDATE`，
> **不要**用 `INSERT IGNORE`——后者会把数据截断等错误一并降级为告警，属于静默数据丢失。

**采集端点**（`ingest-enabled=true` 才注册，路径由 `ypbin.tracking.path` 决定）：

```
POST /tracking/ingest          # 微服务下经网关为 /system/tracking/ingest（URL 第一段=服务短名）
{
  "appId": "ypbin-admin-ui",
  "events": [
    { "eventId": "<UUID>", "eventCode": "ui.page.view", "eventTime": "2026-09-15T10:00:00Z",
      "sessionId": "s1", "anonId": "a1", "pageUrl": "/system/user", "durationMs": 1200,
      "payload": { "routeKey": "system_user" } }
  ]
}
→ R.data = { "received": 1, "accepted": 1, "rejected": 0, "dropped": 0,
             "reasons": {}, "attributeIssues": {} }
```

三个计数满足 `received = accepted + rejected + dropped`；**属性级问题不计入 `rejected`**——它们对应的事件是被正常
接收的，只是丢了个别属性，单独放在 `attributeIssues` 里（否则会出现 `accepted=1` 同时 `rejected=2` 这种自相矛盾的结果）。

- `eventId` / `eventCode` / `eventTime`（ISO-8601）必填；`payload` 的键必须在该事件白名单内，
  类型必须与目录声明一致，字符串超长按目录声明长度**截断**（明确契约，不是静默降级）。
- `reasons` 的取值：`unregistered`、`missingRequiredField`、`invalidEventTime`、`payloadKeyNotAllowed`、
  `payloadTypeMismatch`、`payloadTooLarge`、`requestTooLarge`、`overRequestLimit`。
- `dropped` 是队列满导致的丢弃：埋点允许丢弃，但**必须可见**。

**部署要点（三条缺一不可）**：

1. **网关免登录白名单**：把端点路径加入 `ypbin.gateway.auth.exclude-paths`，否则未登录事件会被网关拒绝（属预期行为）。
2. **两个 `trust-forwarded` 要一起开**：网关之后所有请求的对端都是网关本身，而限流与埋点各有自己的开关——
   `ypbin.tools.rate-limit.trust-forwarded=true`（限流按真实客户端 IP 分桶）与
   `ypbin.tracking.trust-forwarded=true`（事件记录的 clientIp 才是真实客户端）。
   **只开限流侧**：事件的 `clientIp` 恒为网关地址，脱敏后彻底失真；
   **只开埋点侧**：限流键退化为「方法 + 网关地址」单桶，匿名方可以低成本让正常上报全部被限流。
   装配期会检测这种错配并打印告警。
3. **多租户**：开启 `ypbin.tenant` 时采集链路本身没有租户上下文（`fail-on-missing-tenant=true` 下会直接抛错），
   宿主需把埋点相关表登记进 `ypbin.tenant.ignore-tables`。

**后端业务事件**：

```java
@Tracked("auth.user.login")
public R<LoginResp> login(@RequestBody LoginReq req) { ... }
```

方法抛异常时同样产出 `success=false` 的事件，异常**原样透传**；本注解不携带事件属性
（属性白名单由目录定义），需要属性的事件请直接调用 `TrackRecorder#record`。

**链路健康度**：`TrackCounters#snapshot()` 返回
`accepted / droppedOnQueueFull / flushed / flushFailed / rejectedTotal / rejectedByReason`——
埋点自身的丢弃与失败属于**技术指标**，应接入你的监控体系。

### tools — 常用工具

**分布式限流** `@RateLimit`（有 Redis 时自动用 Redis+Lua 原子限流，否则内存限流）：

```java
@RateLimit(key = "#userId", window = 60, count = 5, message = "操作过于频繁")
public void sendSms(Long userId) { ... }
```

- `key` 支持 SpEL，可按用户等业务维度限流；留空则用方法全限定名。
- `byIp = true`（默认）时把客户端 IP 纳入限流键。IP 默认取**真实对端地址**
  （`request.getRemoteAddr()`），不信任转发头——若服务位于可信反向代理之后且需按真实客户端 IP 限流，
  请显式开启 `ypbin.tools.rate-limit.trust-forwarded=true`（否则所有客户端共享代理出口 IP 一个限流桶）。
  开启后取 `X-Forwarded-For` 的**最右一跳**（代理追加的地址），不取客户端可伪造的最左段；多级代理链
  需要精确回溯时，应使用 `ClientIpResolver` + `trusted-proxies` 的能力。
- 分布式版基于 `StringRedisTemplate` + Lua 脚本，多节点共享窗口。
- `window` 必须 **≥ 1 秒**：`window <= 0` 会让计数键立即过期（`EXPIRE key 0` 等价于删除），每次请求都被当作新窗口、限流形同虚设——该配置错误在**首次调用**时抛 `IllegalArgumentException`（fail-fast，不静默降级）。
- Lua 脚本带 TTL 兜底：计数键已存在却**没有过期时间**（历史残留、人工 `SET`、主从切换/持久化恢复丢 TTL）时补设 `EXPIRE` 自愈，避免键永久驻留、计数只增不减导致该接口/用户被**永久限流**。

**幂等** `@Idempotent`（防重复提交，有 Redis 用 Redis+Lua，否则内存）：

```java
@Idempotent(key = "#req.orderNo", interval = 10, message = "请勿重复提交")
public void create(OrderReq req) { ... }
```

同一幂等键在 `interval` 秒内的重复调用被拒绝；`key` 支持 SpEL，留空则用「方法 + 参数指纹」。

**分布式锁** `@DistributedLock`（有 Redis 时为跨节点分布式锁，否则单机内存锁）：

```java
@DistributedLock(key = "#orderId", ttl = 30)
public void handle(Long orderId) { ... }   // 抢不到锁默认跳过，返回 null

// 方法执行时间可能超过 ttl 时开启自动续期（默认关闭，行为与既有版本一致）
@DistributedLock(key = "#jobId", ttl = 30, autoRenew = true)                       // 续期间隔默认 ttl/3（不足 1 秒取 1 秒）
@DistributedLock(key = "#jobId", ttl = 60, autoRenew = true, renewIntervalSeconds = 20)
```

- 加锁用 `SET key owner NX EX ttl`，释放用 Lua 校验持有者后删除，只释放自己的锁。
- `ttl` 应大于方法最长执行时间，防止持有者宕机死锁。
- `waitTime > 0` 时按 `retryInterval` 毫秒重试等待；`failStrategy` 可选 `SKIP`（默认，静默跳过）或 `EXCEPTION`（抛 `LockAcquireException`，业务码 429）。
- **同线程同 key 可重入**：切面用 `ThreadLocal` 记录「本线程持有哪些锁键（解析后的键，含 SpEL）+ 重入深度」，内层嵌套调用同一 key 直接进入临界区、不再重新要锁；只有最外层退出才真正 `unlock` 并清理 `ThreadLocal`（线程池复用下不留残余状态，不会把下次调用误判为重入而静默失去互斥）。
- **自动续期 `autoRenew`（默认 `false`）**：开启后由独立的 `ScheduledLockRenewalScheduler`（单条 daemon 线程、按「每一次成功持锁」注册）周期性调用 `LockService#renew`，经 `lock_renew.lua` 在**一次原子操作**内完成「`GET` 比对 owner 才 `PEXPIRE`」——**仅持锁者本人可续**，锁已被他人接管则续期无效、**绝不重建**。
- **续期失败不假装持锁**：锁被接管（`renew` 返回 `false`）或存储不可用（抛异常）一律记 WARN 并**立即停止续期**；此后方法虽仍跑完，但临界区不再受互斥保护。`renewIntervalSeconds` 默认 `0` 表示按 `ttl/3` 计算（不足 1 秒取 1 秒），显式值必须**严格小于 `ttl`**，否则锁会在第一次续期前过期、多副本并发执行——该配置错误在**首次调用**时抛 `IllegalStateException`（不静默降级）。
- **只有最外层持锁注册续期**：内层重入直接进入临界区、不重复注册；方法正常返回或抛异常退出时先停止续期并注销调度、再释放锁。续期线程按需创建，未用 `autoRenew` 的调用没有额外线程开销。
- **重入不延长 TTL**：默认（不开 `autoRenew`）下重入既不重新校验、也不续期。**几分钟以上的后台长任务仍推荐 `LeaseLockGuard`** 租约锁（可注入时钟、带 `skipped/unavailable/renew.failed` 指标、抢不到即跳过），不要靠调大 `ttl` 硬撑。
- 也可直接注入 `LockService` 手动 `tryLock/renew/unlock`。
- 自定义装配 `DistributedLockAspect` 时注意其构造器为**两参**（`LockService` + `LockRenewalScheduler`），续期调度器必须注入，以免「忘记装配」表现为静默不续期。

> **Lua 脚本的真实 Redis 集成测试**：`rate_limiter.lua` / `lock_release.lua` / `lock_renew.lua` 均有基于 Testcontainers 的真实 Redis 集成测试（外部实例优先、否则拉起容器），覆盖限流键 **TTL 兜底自愈**（键存在但 TTL 为 -1 时补过期）与**并发计数**、锁的 **owner 归属**（只删/只续自己的锁，锁不存在或已被接管时绝不重建），以及 `SET NX` 并发抢锁只有一个成功。默认 `mvn test` 不执行，需 `mvn -Pit verify`；Docker 不可用且未配外部 Redis 时由 `@EnabledIfRedisAvailable` **显式跳过**（记为 skipped，不是静默通过）。

**定时任务防重**（多实例只让一个节点执行）：`@Scheduled` 方法叠加 `@DistributedLock` 即可，抢不到锁的节点自动跳过。

```java
@Scheduled(cron = "0 0 2 * * ?")
@DistributedLock(key = "job:daily-settle", ttl = 300)
public void dailySettle() { ... }
```

**WARN 节流** `WarnThrottled`（`cn.ypbin.starter.tools.warn`，线程安全、无 Spring 依赖）：同一类告警按
**最小间隔**只打一次，避免「队列满/租约抖/对账不一致」这类持续性问题把日志刷满、淹没真正的线索：

```java
private static final WarnThrottled WARN_DROP = new WarnThrottled(60_000);   // 间隔毫秒，0 = 不节流

WARN_DROP.tryWarn("读数上报队列已满，已抑制 {} 条（累计丢弃 {}）", WARN_DROP.suppressedCount(), dropped);
```

- `tryWarn(format, args...)` 返回**本次是否真的打了日志**（间隔内被抑制返回 `false`），便于断言与分支；
  SLF4J 语义一致：占位符 `{}`，末位传 `Throwable` 时按异常输出。间隔内被抑制的条数累计在
  `suppressedCount()`，可放进 WARN 文案或注册成 Gauge（本类不依赖 micrometer）。
- 构造参数 `minIntervalMillis < 0` 属配置错误，**构造即抛** `IllegalArgumentException`（不静默当作 0）。
- 时钟回拨（系统时间被调早）时按「已到期」立即放行一次，而不是静默等到追平——宁可多打一条也不静默。
- 需要把日志分类到业务组件的日志器时用 `new WarnThrottled(interval, logger)`。

**AES 加解密** `AesUtils`：AES-GCM 认证加密，随机 IV 前置：

```java
byte[] key = AesUtils.generateKey(256);            // 随机密钥（128/192/256）
String cipher = AesUtils.encrypt("secret", key);   // 字符串 → Base64 密文
String plain  = AesUtils.decrypt(cipher, key);

byte[] ct = AesUtils.encryptBytes(data, key);      // 字节级加解密
byte[] pt = AesUtils.decryptBytes(ct, key);

String b64Key = AesUtils.generateKeyBase64(256);   // 密钥 Base64 存取
byte[] derived = AesUtils.deriveKey("口令", AesUtils.generateSalt(16), 256);  // PBKDF2 口令派生
```

**国密 SM4/SM2**（基于 BouncyCastle，合规场景）：

```java
// SM4 对称：ECB / CBC / GCM 三模式（推荐 GCM 认证加密）
byte[] k = Sm4Utils.generateKey();                 // 随机 16 字节密钥
String c = Sm4Utils.encrypt("secret", k);          // ECB + Base64（向后兼容）
byte[] gcm = Sm4Utils.encryptGcm(data, k);         // GCM，IV 前置
byte[] cbc = Sm4Utils.encryptCbc(data, k, Sm4Utils.generateIv(16));
String hex = Sm4Utils.encryptHex("secret", k);     // Hex 形态

// SM2 非对称：加解密 + 签名验签
Sm2Utils.KeyPairBase64 kp = Sm2Utils.generateKeyPair();
String cipher = Sm2Utils.encrypt("secret", kp.publicKey());
String plain  = Sm2Utils.decrypt(cipher, kp.privateKey());
String sign = Sm2Utils.sign("data", kp.privateKey());          // SM3withSM2 签名
boolean ok  = Sm2Utils.verify("data", sign, kp.publicKey());   // 验签
```

### extension-crud — 通用 CRUD

基类库，消除增删改查样板。标准 CRUD 路由由 `CrudController` 一层承担；请求上下文与响应包装以静态工具提供，避免为工具方法而继承基类：

- `CrudController`：标准 CRUD 抽象控制器，声明 `GET /{id}`、`GET /list`、`GET /` 分页、`POST /`、`PUT /{id}`、`DELETE /{id}`。适合接口形态稳定、业务逻辑较轻的实体。
- `WebRequestUtils`（web 模块）：请求上下文静态工具，封装 `request()`、`path()`、`method()`、`header()`、`param()`、`ip()`、`file()/files()`。
- 响应包装直接使用 `R` 静态工厂（`R.ok()/R.fail()`），当前用户读取直接使用 `UserContext`（security 模块）。

```java
// 服务层：继承 BaseServiceImpl，自动拥有 CRUD + 分页
@Service
public class ArticleService extends BaseServiceImpl<ArticleMapper, Article> { }

// 标准 CRUD 控制器：泛型 <实体, 主键, 请求, 响应, 查询>
// REQ/RESP 与实体默认 BeanUtils 同名字段转换；无业务过滤时查询泛型直接用 PageQuery
@RestController
@RequestMapping("/articles")
public class ArticleController extends CrudController<Article, Long, ArticleReq, ArticleResp, PageQuery> {
    private final ArticleService service;
    @Override protected BaseService<Article> getBaseService() { return service; }
}
```

`save/update` 收 `REQ`、查询返回 `RESP`，实体永不直接暴露。简单场景可将 REQ/RESP 直接指定为实体类型；需精细控制时覆盖 `toEntity` / `toResp`（接 MapStruct 等）。分页用 `PageQuery` / `PageResult`，请求参数为 `page/pageSize`，响应数据为 `items/total/page/pageSize/pages`。

**复杂控制器**：直接声明普通 `@RestController`，响应包装用 `R` 静态工厂，请求上下文用 `WebRequestUtils`：

```java
@RestController
@RequestMapping("/articles")
public class ArticleController {
    @GetMapping("/{id}/publish-info")
    public R<ArticlePublishInfo> publishInfo(@PathVariable Long id) {
        return R.ok(articleService.getPublishInfo(id));
    }
}
```

**操作级鉴权（推荐：一次声明全端点覆盖）**：覆盖 `permissionPrefix()` 返回权限前缀，六个端点自动按 `前缀:动作` 校验，杜绝「逐个端点挂注解漏挂导致越权」：

```java
public class ArticleController extends CrudController<Article, Long, ArticleReq, ArticleResp, PageQuery> {
    @Override
    protected String permissionPrefix() {
        return "system:article";   // get/list/page→:list，save→:add，update→:edit，delete→:delete
    }
}
```

> 安全默认：`permissionPrefix()` 默认返回 `null`（不校验，仅受全局登录拦截）；受保护资源务必覆盖它。依赖 Sa-Token，未引入时自动跳过。

**数据归属校验（必读）**：`permissionPrefix()` 只回答「有没有这类权限」，不回答「这条数据是不是我的」。
`checkOwnership(id, action)` 在 `get`/`update`/`delete` 前调用，**默认空实现——这是有意保留的 fail-open**，
保证存量应用升级不中断；不覆盖它时，任何持有 `:edit`/`:delete` 权限的调用方都能按 id 改动他人数据。
启用多租户/数据权限插件时这类越权会被插件兜住，**单租户且未启用数据权限时不会被兜住**，必须自己校验：

```java
public class ArticleController extends CrudController<Article, Long, ArticleReq, ArticleResp, PageQuery> {

    @Override
    protected void checkOwnership(Long id, String action) {
        Article article = service.getById(id);
        if (article == null || !Objects.equals(article.getOwnerId(), UserContext.getUserId())) {
            // 与「影响行数为 0」同一口径，不区分「不存在」与「无权」，避免探测他人数据是否存在
            throw new BusinessException("资源不存在或无权操作：" + id);
        }
    }
}
```

`action` 取值 `get` / `edit` / `delete`，需要按动作区分时可用它分支；校验抛出的 `BusinessException` /
`AccessDeniedException` 会直接中止本次操作。

**精细控制**：需要某端点单独权限码/逻辑时，仍可 `@Override` 端点挂 `@SaCheckPermission` 再 `super.xxx()`，与前缀机制共存：

```java
@Override
@SaCheckPermission("system:article:publish")
public R<Void> save(@RequestBody ArticleReq req) {
    return super.save(req);
}
```

**业务过滤分页**：查询泛型 `Q` 指定为携带过滤字段的 `PageQuery` 子类，覆盖 `buildQueryWrapper`：

```java
// 查询对象继承 PageQuery，加业务过滤字段
public class ArticleQuery extends PageQuery {
    private String title;
    // getter/setter
}

// 控制器第 5 个泛型指定为 ArticleQuery，Spring 会把 ?title=x 绑定进来
public class ArticleController extends CrudController<Article, Long, ArticleReq, ArticleResp, ArticleQuery> {
    @Override
    protected Wrapper<Article> buildQueryWrapper(ArticleQuery q) {
        return Wrappers.<Article>lambdaQuery()
            .like(StringUtils.hasText(q.getTitle()), Article::getTitle, q.getTitle());
    }
}
```

**写操作扩展**：覆盖 `beforeSave/afterSave/beforeUpdate/afterUpdate/beforeDelete/afterDelete` 模板钩子插入密码加密、查重、事务内分配角色等；需事务在覆盖的端点方法上加 `@Transactional`：

```java
@Override
protected void beforeSave(UserReq req, User entity) {
    entity.setPassword(PasswordEncoderUtil.encode(req.getPassword()));  // 密码加密
    if (service.exists(Wrappers.<User>lambdaQuery().eq(User::getUsername, req.getUsername()))) {
        throw new BusinessException("用户名已存在");
    }
}
```

> 定位：标准且轻量的资源用 `CrudController`；业务规则多、端点形态特殊、鉴权编排复杂的资源直接手写普通控制器。

### extension-tenant — 多租户

MyBatis-Plus 行级租户隔离。默认关闭，需显式开启并提供租户来源：

```yaml
ypbin:
  tenant:
    enabled: true
    column: tenant_id
    ignore-tables: [sys_config, sys_dict]   # 这些表不隔离
```

```java
@Component
public class MyTenantProvider implements TenantProvider {
    @Override
    public Optional<Long> getCurrentTenantId() {
        return LoginHelper.getUserIdSafely();  // 示例：从上下文取租户
    }
}
```

**微服务下游免写胶水代码**：网关校验 token 后签发可信身份头、security 模块据此写入 `IdentityContext` 时，下游服务只要 classpath 上有 security（本模块的 optional 依赖），即自动装配 `IdentityTenantProvider`，租户直接取 `IdentityContext.getTenantId()`——业务工程不必再逐个实现「读身份上下文 → 提供租户 ID」的重复 Provider。生效条件与租户总开关一致：`ypbin.tenant.enabled=true`（默认关闭，关闭时不会注册任何 `TenantProvider` Bean）；业务自定义 `TenantProvider` **始终优先**，`TenantContext` 已写入的租户优先于本提供者。**无身份**（未登录，或异步线程/定时任务等本就无请求上下文的场景，`IdentityContext` 是 ThreadLocal 语义）与**身份未携带租户**两种情况一律返回空，随后按 `ypbin.tenant.fail-on-missing-tenant`（默认 `true`，fail-closed）拒绝执行——不兜底猜租户、不静默改用其它来源。

**跨租户逃逸**：超管全局查询、后台定时任务全表扫描时，用 `@TenantIgnore` 或 `TenantContext`：

```java
@TenantIgnore
public List<Tenant> listAllTenants() { ... }

// 或编程式
TenantContext.runIgnore(() -> statisticsMapper.countAll());
```

忽略标记会随异步上下文透传到 `@Async` 子线程。

**租户实体基类** `TenantBaseEntity`：需要租户字段的实体继承它（而非 `BaseEntity`），即在主键/审计/逻辑删除之外多一个 `tenantId` 字段：

```java
public class Order extends TenantBaseEntity {
    private String orderNo;
}
```

租户隔离由行级拦截器自动在 SQL 追加 `tenant_id` 条件，`tenantId` 字段只用于读取；不需要租户的实体继承 `BaseEntity` 即可，避免基础表被迫带 `tenant_id` 列。

写路径是 fail-closed 的：显式携带 `tenant_id` 的 INSERT / INSERT..SELECT 会被追加重复列后由数据库拒绝，`UPDATE ... SET tenant_id` 会被拦截器直接拒绝；实体字段标记了 `updateStrategy = NEVER`。合法的跨租户迁移（后台补数等）必须显式使用 `@TenantIgnore` / `TenantContext.executeIgnore`，不要从请求体绑定 `tenantId`。

### extension-datapermission — 数据权限

行级数据范围过滤。**仅对 `@DataPermission` 标注的方法生效**，避免全局无差别拦截导致定时任务/登录校验等内部查询数据缺失。需提供数据范围规则：

```yaml
ypbin:
  data-permission:
    enabled: true
```

```java
// 提供数据范围 SQL 片段（依赖业务，无默认实现）
@Component
public class MyDataScopeHandler implements DataScopeHandler {
    @Override
    public String getDataScopeSql(String mappedStatementId, String tableName) {
        return "dept_id IN (" + currentUserDeptIds() + ")";
    }
}

// 只有标注的方法才触发数据范围过滤
@DataPermission
public List<Order> listByScope(OrderQuery q) { ... }
```

**算法上收（推荐用法）**：本模块现在提供「算法与机制」，业务只需提供数据源与身份/超管判定。
`DataScopeCalculator` 是**纯逻辑**（零 IO、零 Spring）的数据范围算法，`AbstractDataScopeHandler`
是把它接到 `DataScopeHandler` SPI 上的骨架：

```java
@Component
public class MyDataScopeHandler extends AbstractDataScopeHandler {
    @Override protected Optional<Long> currentUserId() { return IdentityContext.getUserId(); }
    @Override protected Long currentUserDeptId() { return IdentityContext.getLoginUser().map(LoginUser::getDeptId).orElse(null); }
    @Override protected boolean isSuperAdmin(long userId) { return permissionService.isSuperAdmin(userId); }
    @Override protected List<RoleScope> loadRoleScopes(long userId) {
        return roleMapper.selectByUserId(userId).stream()
            .map(role -> new RoleScope(ScopeType.fromCode(role.getDataScope()), customDeptIdsOf(role)))
            .toList();
    }
    @Override protected Map<Long, List<Long>> loadDeptChildren() { /* 一次全量查询建 pid 索引 */ }
}
```

基类负责的部分（业务不要再写一遍）：

- **多角色取并集（最大范围）**：任一角色为「全部」⇒ 不加条件；否则部门与「仅本人」合并。
  **不得取交集**——取交集会让「一个角色管全公司 + 一个角色管本部门」的用户只剩本部门可见。
- `ScopeType` 枚举与 `sys_role.data_scope` 码值一一对应（1 全部 / 2 本部门及以下 / 3 本部门 / 4 仅本人 / 5 自定义），
  `ScopeType.fromCode(Integer)` 解析；**未知/脏 code 该角色不贡献任何范围**（收窄而非放大，是否留痕由调用方决定）。
- `DEPT_AND_CHILD` / `CUSTOM` 含部门树后代；`collectDescendants` 为**迭代 + 已访问集合**，
  部门数据成环（A→B→A）也正常返回而不栈溢出。
- **fail-closed**：无角色、或部门范围角色但用户没有部门 ⇒ 读路径 `id = -1`（查不到任何行）、
  写路径 `isDeptWithinScope` 拒绝；取不到当前用户（无身份头）同样拒绝并记 error。
- **重入防护**：解析范围时的查询（角色/部门/超管判定）若也带 `@DataPermission`，回调会被短路为
  「不叠加数据范围」，不会无限递归（`ThreadLocal` 标记，异常路径也保证清理）。
- **写路径校验** `isDeptWithinScope(deptId)` 与读路径共用同一份算法；目标部门为空一律拒绝
  （读路径是 `dept_id IN (...)`，NULL 不匹配任何部门，写进去就再也读不到）。

`DataScopeCalculator` 也可脱离 Spring 直接单测/复用：

```java
ResolvedScope scope = DataScopeCalculator.resolve(roles, userDeptId, deptChildren);
String sql = DataScopeCalculator.toSql(scope, userId, "id", "dept_id"); // null = 不限；空范围 = "id = -1"
```

> **已知边界**：`DataScopeHandler#getDataScopeSql(mappedStatementId, tableName)` 的签名没有表别名，
> 生成的片段**不带别名前缀**，只适用于单表查询；在 `@DataPermission` 作用域内 JOIN 另一张也有 `dept_id`
> 的表会出现列名歧义，需改写 SQL 或自定义处理器。

### async — 异步与线程池

引入后自动装配统一线程池 `ypbinTaskExecutor` 与调度器 `ypbinTaskScheduler`，并接管 `@Async`（默认执行器指向统一线程池）。线程池自动挂载 core 的上下文透传装饰器，租户/用户/MDC 会传播到异步线程。

```yaml
ypbin:
  async:
    enabled: true
    enable-annotation: true       # 接管 @Async
    virtual-threads: true         # 默认开启（JDK 21+）；置 false 退回平台线程池
    core-size: 8
    max-size: 32
    queue-capacity: 1000
    keep-alive-seconds: 60
    thread-name-prefix: ypbin-async-
    rejection-policy: caller-runs # caller-runs/abort/discard/discard-oldest
    await-termination: true       # 优雅停机
    await-termination-seconds: 30
    scheduler-pool-size: 2
```

**虚拟线程模式的优雅停机**（`virtual-threads: true`）：`await-termination: true` 时给虚拟线程执行器设
`setTaskTerminationTimeout(await-termination-seconds × 1000)`——Spring 该方法的单位是**毫秒**、且仅在 >0 时生效（`await-termination-seconds` 默认 30）；`await-termination: false` 时设 `setCancelRemainingTasksOnClose(true)`，与平台线程池关停时的 `shutdownNow()` 对齐（立即中断在途任务）。平台线程模式下池化参数与停机语义不变。

注解式：

```java
@Async
public void sendMail(String to) { ... }              // 走统一线程池

@Async("otherExecutor")
public void special() { ... }                        // 指定其它执行器
```

`@Async` 返回 void 的方法异常会被统一记录（方法名/入参/堆栈），不再静默丢失。

静态工具 `AsyncUtils`（无需注入执行器，业务方直接调用）：

```java
// 提交
AsyncUtils.run(() -> doSomething());
CompletableFuture<Integer> f = AsyncUtils.supply(() -> calc());

// 编排
AsyncUtils.then(f, v -> v + 1);
AsyncUtils.combine(f1, f2, Integer::sum);
AsyncUtils.withFallback(f, ex -> -1);

// 批量并发（结果顺序与入参一致）
List<R> rs = AsyncUtils.supplyAll(List.of(() -> a(), () -> b()));
List<R> rs2 = AsyncUtils.mapAll(items, item -> handle(item));
AsyncUtils.runAll(List.of(() -> t1(), () -> t2()));

// 批量并发 · 带整体超时（超时抛出并取消未完成的 future，cancel 不会中断在途线程）
List<R> rs3 = AsyncUtils.supplyAll(List.of(() -> a(), () -> b()), Duration.ofSeconds(3));
List<R> rs4 = AsyncUtils.mapAll(items, item -> handle(item), Duration.ofSeconds(3));
AsyncUtils.runAll(List.of(() -> t1(), () -> t2()), Duration.ofSeconds(3));
List<T> results2 = AsyncUtils.joinAll(futures, Duration.ofSeconds(3));

// 等待
AsyncUtils.allOf(futures).join();
List<T> results = AsyncUtils.joinAll(futures);
T r = AsyncUtils.join(future, Duration.ofSeconds(3));   // 带超时

// 调度
AsyncUtils.schedule(task, Duration.ofSeconds(10));
AsyncUtils.scheduleAtFixedRate(task, Duration.ofMinutes(1));
AsyncUtils.scheduleWithFixedDelay(task, Duration.ofMinutes(1));
```

`AsyncUtils.joinAll` / `allOf` 的失败语义：底层 `CompletableFuture.allOf` 的契约是「**全部 future 都完成**才完成」，任一失败**不会**提前抛出——所以 `joinAll` 抛出时集合内所有 future 均已完成，**不存在需要级联取消的在途对象**，本工具也不会取消任何 future。若需「首个失败即返回并取消其余」，请自行用带超时/竞速的编排，不要依赖本方法。

**无超时重载会永久阻塞**：`joinAll(futures)`、`runAll(tasks)`、`supplyAll(suppliers)`、`mapAll(items, mapper)` 只要有一个任务永久挂起，调用线程就**永久阻塞**（Web 线程池耗尽的典型根因），只适合「确定会结束」的本地任务；涉及远程调用、IO、第三方依赖等不可控任务，务必用带 `Duration` 的超时重载（`joinAll` / `runAll` / `supplyAll` / `mapAll` 各有一个）。这些无超时方法**保留且不废弃**，但使用前请自行确认任务一定会结束。

**超时语义**：超时抛 `IllegalStateException`（cause 为 `TimeoutException`，与 `join(future, timeout)` 风格一致），并在抛出前取消所有**尚未完成**的 future、**不返回部分结果**（避免拿到「看起来完整、实则缺项」的列表）；已完成的 future 不受影响。⚠️ **`cancel(true)` 不会中断在途任务**：JDK 契约中 `CompletableFuture.cancel(boolean)` 的 `mayInterruptIfRunning` **无效**，取消只把 future 置为已取消状态，正在执行的任务线程不会被中断、可能仍在后台继续运行并占用执行器线程——要真正止损，需任务自身可被打断或带底层超时（如 HTTP/RPC 超时）。

**超时重载同样非 fail-fast**：仍基于 `allOf`，任一 future 失败不会让等待提前结束；等到的是 `CompletionException`（全部结束）还是超时异常取决于谁先到——失败先发生、超时后发生时，抛出的是超时异常而非失败异常。

业务方自定义同名 `ypbinTaskExecutor` / `AsyncConfigurer` 时不被覆盖。

### job — 定时任务

轻量动态调度：基于 Spring `TaskScheduler` + 自维护调度注册表，支持运行时注册/启停/改 cron/立即执行（无需重启，不引外部调度中心）。多实例下复用分布式锁防重（同一任务只跑一个节点）。

**定位边界**：starter 只做「内存调度运行时 + 执行体路由 + 防重 + 执行回调」，**不持久化任务**；任务表（sys_job）、CRUD、页面、执行日志表由业务方实现，通过 `JobManager` 把任务表与内存调度同步。

**1. 写执行体**：实现 `JobHandler` + `@YpbinJob` 声明执行器名：

```java
@YpbinJob("cleanTempFile")     // 执行器名，任务表用它关联
public class CleanTempFileJob implements JobHandler {
    @Override
    public void execute(JobContext context) {
        // context.getArgs() 取参数、context.isManual() 判断是否手动触发
    }
}
```

**2. 调度管理**：注入 `JobManager`，把任务表记录转 `JobDefinition` 注册（增删改查任务表后同步调用）：

```java
@Autowired
private JobManager jobManager;

JobDefinition def = new JobDefinition(job.getId(), job.getName(), job.getExecutor(), job.getCron());
def.setArgs(job.getArgs());
def.setTimeoutSeconds(60);
jobManager.register(def);        // 注册/替换（改 cron 后重复调用即生效）
jobManager.unregister(id);       // 停止并移除
jobManager.triggerNow(id);       // 手动立即执行一次
```

启动时业务方从任务表加载所有启用任务逐个 `register`。

**3. 执行日志落库**：实现 `JobExecutionListener`，starter 在各阶段回调，业务写 sys_job_log：

```java
@Component
public class DbJobExecutionListener implements JobExecutionListener {
    @Override public void onSuccess(JobContext ctx, long durationMs) { /* 写成功日志 */ }
    @Override public void onError(JobContext ctx, long durationMs, Throwable e) { /* 写失败日志 */ }
    @Override public void onSkip(JobContext ctx) { /* 本节点未抢到锁，跳过 */ }
}
```

**失败日志**：`JobManager` 在任务抛异常时把异常对象作为最后一个参数传给 `log.warn`，日志框架据此打印**完整堆栈**（只记 `e.getMessage()` 时，NPE 等 message 为 `null` 的异常会退化成 `err=null`、线上无法定位），并照常回调 `onError`。

**多实例防重**：默认开启（`JobDefinition.concurrentGuard`），执行入口抢分布式锁（锁键带触发时间片），只有抢到的节点执行、其余回调 `onSkip`。**需引入 `ypbin-starter-tools` 提供分布式锁**；未引入时退化为单机无锁（单节点安全，多节点会重复执行）。

```yaml
ypbin:
  job:
    enabled: true
    pool-size: 4              # 调度线程池大小
    thread-name-prefix: ypbin-job-
```

### xxljob — XXL-JOB 执行器

把本服务接成 XXL-JOB **执行器**：自动装配 `XxlJobSpringExecutor` 并绑定配置，标注 `@XxlJob("名字")` 的方法即任务。
调度编排（cron、失败重试、告警、日志页面）全部在 XXL-JOB admin，本模块不重复实现——需要「任务表 + 页面都由本服务管理」时用上文的 `job` 模块。

```yaml
ypbin:
  xxl-job:
    enabled: true
    admin-addresses: http://127.0.0.1:8080/xxl-job-admin
    appname: demo-executor          # 必填，admin 端按此注册与路由
    access-token: change-me         # 必填（3.5.0 起执行器维度且不可为空）
    port: 9999
    log-path: /data/applogs/xxl-job/jobhandler
    log-retention-days: 30
```

```java
@Component
public class DemoJob {

    @XxlJob("demoHandler")
    public void demo() {
        XxlJobHelper.log("hello");
    }
}
```

> ⚠️ 自 XXL-JOB **3.5.0** 起 AccessToken 改为执行器（AppName）维度、通讯协议也变了：admin 与执行器必须**同版本成对升级/回退**，详见 README 的「版本与兼容性」章节。

### excel — 导入导出

基于 FastExcel，注解驱动。实体字段用 `@ExcelProperty` 标注列名：

```java
public class UserExcel {
    @ExcelProperty("用户名")
    private String username;
    @ExcelProperty("年龄")
    private Integer age;
}

// 导入：同步全量 / 指定 sheet / 自定义表头行
List<UserExcel> list = ExcelUtils.read(inputStream, UserExcel.class);
List<UserExcel> s2 = ExcelUtils.read(inputStream, UserExcel.class, 1);          // 第 2 个 sheet
List<UserExcel> h2 = ExcelUtils.read(inputStream, UserExcel.class, 0, 2);       // 表头占 2 行

// 大文件分批流式读取，避免一次性载入内存
ExcelUtils.readInBatch(inputStream, UserExcel.class, 1000, batch -> saveBatch(batch));

// 导出到 HTTP 响应（浏览器下载，文件名自动 UTF-8 编码）
ExcelUtils.export(response, "用户列表", UserExcel.class, list);

// 仅导出/排除指定列（字段名）
ExcelUtils.writeIncludeColumns(out, "用户", UserExcel.class, list, List.of("username"));

// 多 sheet 导出
ExcelUtils.exportMultiSheet(response, "报表", List.of(
    ExcelUtils.SheetData.of("用户", UserExcel.class, users),
    ExcelUtils.SheetData.of("订单", OrderExcel.class, orders)));
```

**CSV 导出** `CsvUtils`（已下沉到 `ypbin-starter-tools`，包 `cn.ypbin.starter.tools.csv`；UTF-8 BOM + RFC 4180 转义 + 公式注入中和），与 Excel 共用同一套下载响应头（`cn.ypbin.starter.tools.web.DownloadResponses`）：

```java
// 整段文本：小数据量，或需要复用 CSV 文本时
String csv = CsvUtils.toCsv(headers, rows);          // headers 为 List<String>，rows 为 List<List<String>>
CsvUtils.write(outputStream, csv);                   // 写出（含 BOM）
CsvUtils.export(response, "用户列表", csv);           // 导出到 HTTP 响应（浏览器下载）

// 流式：边遍历边写、每行 flush，堆内存只与单行宽度相关（数万行以上大导出用）
CsvUtils.write(outputStream, headers, rows);
CsvUtils.export(response, "用户列表", headers, rows);
```

- 流式 `write(OutputStream, headers, rows)` 与 `write(outputStream, toCsv(headers, rows))` **逐字节一致**（同一 BOM、同一 `escapeCell` 转义、同一 CRLF 行尾）；流式 `export(...)` 的响应头与整段文本版完全一致（`text/csv;charset=UTF-8`、RFC 5987 文件名、`.csv` 扩展名）。
- 公式注入中和为安全优先口径：单元格首字符是 `=` / `+` / `-` / `@` / `TAB` / `CR` 时前缀 `'`（**负数 `-1` 同样被中和**）；空值单元格输出为空串。
- `write` / `export` **不关闭**传入的流/响应，关闭责任归调用方；写入失败以 `IllegalStateException` 抛出，不静默吞掉。
- **能力归属（已下沉 tools）**：CSV 导出（UTF-8 BOM / RFC 4180 转义 / 公式注入中和 / 流式导出）与下载响应头（`Content-Disposition` + RFC 5987 文件名编码）统一由 **`ypbin-starter-tools`** 提供——`cn.ypbin.starter.tools.csv.CsvUtils` 与 `cn.ypbin.starter.tools.web.DownloadResponses` 是**唯一实现**，本模块（excel）已依赖 tools 并复用同一份下载响应头，不再各写一份。安全特性（BOM / RFC 4180 / 公式注入中和 / 流式）不变；包名随之变更，原先引用 `cn.ypbin.starter.excel.util.CsvUtils` / `...util.DownloadResponses` 的代码需改 import。仅引入 tools、不引入 Excel 组件的宿主也可直接用 `CsvUtils`。

### captcha — 行为验证码

基于 tianai-captcha，支持滑块、旋转、点选、拼接，带行为轨迹校验。验证码状态由其自带缓存
（本地/Redis 自动切换）管理，一次性有效：

```java
@Autowired
private CaptchaService captchaService;

// 生成（默认滑块，也可传 CaptchaTypeConstant.ROTATE 等）
ApiResponse<?> data = captchaService.generate();   // 返回 id + 图片，前端渲染

// 校验：前端回传采集到的行为轨迹
boolean ok = captchaService.verify(id, track);
```

内置默认资源（SLIDER/ROTATE 模板、字体、背景图）由 starter 在启动时幂等自动加载，零配置即可
开箱使用；如需自定义模板/背景图或二次校验，通过 tianai 自身的配置项调整。

默认只加载 tianai 内置的单张背景图，验证码画面单一。配置多张自定义背景后全部注册，验证码随机取用：

```yaml
ypbin:
  captcha:
    enabled: true
    background-resources:            # classpath 相对路径，为空则回退加载内置默认背景
      - captcha/bg/1.jpg
      - captcha/bg/2.jpg
      - captcha/bg/3.jpg
```

对应资源需放在 `resources/captcha/bg/` 下随 jar 打包。

### messaging — 消息（邮件 / WebSocket / SSE / MQTT）

**邮件**：SMTP 配置默认读 `ypbin.mail.*`，也可由业务方实现 `MailConfigProvider` 从数据库读取，支持后台可视化配置、改完不重启即时生效（`MailService` 按配置指纹缓存底层 sender，配置变化自动重建）：

```yaml
ypbin:
  mail:
    host: smtp.qq.com
    port: 465
    username: your@qq.com
    password: your-auth-code      # 授权码/密码
    from: noreply@qq.com          # 发件人，为空取 username
    from-name: 系统通知            # 发件人显示名（可选）
    ssl-enabled: true
    starttls-enabled: false
```

```java
@Autowired
private MailService mailService;

mailService.sendText("to@example.com", "标题", "正文");
mailService.sendHtml("to@example.com", "标题", "<h1>HTML 正文</h1>");
mailService.sendWithAttachments("to@example.com", "标题", "正文", false, new File("report.xlsx"));
mailService.sendTest("to@example.com");   // 后台"保存配置前先测一封"，失败抛异常带原因
boolean ready = mailService.isConfigured();
```

发件人默认取 `from`（为空取 `username`）。非注入场景（异步任务、工具方法）可用静态门面 `MailUtils`：

```java
MailUtils.sendText("to@example.com", "标题", "正文");
MailUtils.sendHtml("to@example.com", "标题", "<h1>HTML</h1>");
```

**后台动态配置**：admin 把 SMTP 配置存表、做页面时，实现 `MailConfigProvider` 从数据库读即可覆盖默认配置文件来源，改完下次发送即时生效：

```java
@Component
public class DbMailConfigProvider implements MailConfigProvider {
    @Override
    public MailConfig getConfig() {
        // 从配置表读 SMTP 参数，组装为 MailConfig
    }
}
```

**短信**：基于短信聚合框架 sms4j，一套接口统一阿里云/腾讯云/华为云等多厂商。需引入 sms4j 依赖与对应厂商依赖并配置：

```xml
<dependency>
    <groupId>org.dromara.sms4j</groupId>
    <artifactId>sms4j-spring-boot-starter</artifactId>
</dependency>
```

```yaml
# sms4j 原生配置（厂商密钥/模板），配置文件方式
sms:
  blends:
    ali:                      # configId
      supplier: alibaba
      access-key-id: xxx
      access-key-secret: xxx
      signature: 签名
      template-id: SMS_xxx
```

```java
@Autowired
private SmsService smsService;

smsService.send("13800138000", "1234");                               // 单变量
smsService.sendByTemplate("13800138000", "SMS_xxx", Map.of("code", "1234"));
smsService.sendByConfig("ali", "138...", "SMS_xxx", Map.of("code", "1234")); // 指定厂商
```

非注入场景用静态门面 `SmsUtils.send(...)`。**后台动态配置**：厂商密钥要做成后台可配置时，实现 sms4j 的 `SmsReadConfig` 从数据库读取（sms4j 原生扩展点），改完即时生效，无需重启——starter 不再包一层，避免配置翻译。

**WebSocket（STOMP 实时推送）**：需引入 `spring-boot-starter-websocket` 并开启：

```yaml
ypbin:
  websocket:
    enabled: true
    endpoint: /ws
    broker-prefix: /topic
    heartbeat-server: 10000   # 服务端心跳(ms)，保活并探测半开连接
```

业务方注入 `SimpMessagingTemplate` 向客户端广播。**可靠性说明**：内置 SimpleBroker 为内存代理，服务重启消息丢失、不保证送达；生产需可靠投递时，自定义 `WebSocketMessageBrokerConfigurer` 接入 RabbitMQ/ActiveMQ 的 STOMP relay。

**SSE（服务端单向推送）+ 统一推送门面**：适合「全局未读提醒」「扫码登录状态变更」「大屏数据刷新」等服务端主动推、免前端长轮询的场景。SSE 基于 HTTP，比 WebSocket 更轻、浏览器 `EventSource` 自动重连。开启：

```yaml
ypbin:
  sse:
    enabled: true
    register-endpoint: true      # 是否注册内置订阅端点与换票端点（还需存在鉴权来源，见下）
    path: /ypbin/sse/subscribe
    ticket-path: /ypbin/sse/ticket   # 一次性票据签发端点（Header 令牌鉴权场景用）
    ticket-ttl-seconds: 30           # 票据有效期(秒)，换票后应尽快订阅
    timeout: 0                       # 连接总超时(ms)，默认 0 不超时（长连接常驻，见下）
    heartbeat-interval-seconds: 30   # 心跳间隔(秒)，定期发 : ping 注释帧保活/检测死连接；0 关闭
```

**长连接保活与回收**：默认 `timeout: 0`（不设总超时）+ 心跳（默认 30 秒一条 `: ping` 注释帧）——心跳保活中间代理并尽早发现死连接（发送失败即回收），适合通知中心等长连接场景（前端 `EventSource` 有自动重连兜底）。若配了有限 `timeout`，连接到点由容器回收（Tomcat 的异步超时是**自建连起算的总超时**，心跳无法重置），回收时全局异常处理器已静默化处理，不会刷 ERROR 日志、前端自动重连后无感续连。

**订阅端点的安全模型**：内置端点**不接收前端传入的 userId**，而是由服务端从登录态解析当前用户来建立连接——前端连接参数无需被信任，从根源杜绝「凭 URL 上的 userId 订阅他人推送」的越权。

因此内置端点仅在存在 `SseUserIdResolver` Bean 时才注册：**引入 security 模块即自动桥接**一个基于登录会话的实现（用当前登录用户 ID 订阅）；未引入 security（或无该 Bean）时内置端点不注册，需自行提供实现或自建带鉴权的端点。

> **与全局登录拦截的关系（自动处理，无需手动配白名单）**：引入 security 且启用全局登录拦截时，starter 会**自动把订阅端点 `ypbin.sse.path` 加入 Sa-Token 放行列表**——订阅靠 ticket 或 Cookie 登录态自证，若被登录拦截器在进控制器前拦死，ticket 逻辑就走不到。**换票端点 `ypbin.sse.ticket-path` 不放行**（它靠登录态签发票据，必须保留拦截）。这一放行是 starter 端点自己的契约要求，如同自动放行 SpringDoc 文档路径，接入方无需往 `ypbin.security.excludes` 手动添加。

前端建立订阅——不传 userId，鉴权走登录态（Cookie/Session 会随 `EventSource` 自动携带；`EventSource` 原生不能带 `Authorization` 头，若鉴权依赖 header，见下方自建端点）：

```javascript
const es = new EventSource('/ypbin/sse/subscribe');
es.addEventListener('unread-count', e => render(JSON.parse(e.data)));
```

自定义订阅用户来源（覆盖默认桥接，或在未引入 security 时提供）：

```java
@Component
public class MySseUserIdResolver implements SseUserIdResolver {
    @Override
    public Optional<String> resolve() {
        return LoginHelper.getUserIdSafely().map(String::valueOf);  // 从服务端登录态取，切勿读请求参数
    }
}
```

**Token 走 header 的场景（内置一次性票据）**：`EventSource` 不能设自定义头，若登录态靠 `Authorization` 头而非 Cookie，直接用内置的「先换票再订阅」流程——无需自建端点：

1. 前端先用**带令牌的普通请求**（能带 Authorization 头）换票：

```javascript
// 携带你正常的鉴权头（如 Authorization），换取一次性票据
const { data } = await axios.post('/ypbin/sse/ticket');   // 返回 { ticket, expiresIn }
```

2. 再用票据订阅（`EventSource` 不带头也没关系，票据本身即已鉴权的凭证）：

```javascript
const es = new EventSource(`/ypbin/sse/subscribe?ticket=${data.ticket}`);
es.addEventListener('unread-count', e => render(JSON.parse(e.data)));
```

票据**短时有效（默认 30 秒）、一次性消费**（订阅时即失效，杜绝重放），绑定的用户在换票时已由登录态确定。存储有 Redis 用 Redis（多节点共享、Lua 原子消费）、否则内存。订阅端点按 `ticket` 是否存在自动切换：带 `ticket` 走票据校验，不带则走登录态（Cookie 场景）——同一端点两种鉴权方式共存，无需业务方选择。

> 换票端点 `/ypbin/sse/ticket` 需处于你的登录鉴权拦截范围内（它靠 `SseUserIdResolver` 解析当前登录用户来签发票据）。若引入 security 模块并启用全局拦截，默认即受保护。

后端用统一门面 `PushService` 推送，屏蔽底层通道：

```java
@Autowired
private PushService pushService;

pushService.sendToUser("123", "unread-count", Map.of("count", 5));   // 推指定用户
pushService.broadcast("dashboard-refresh", dashboardData);           // 广播（大屏刷新）
boolean online = pushService.isOnline("123");                        // 是否在线
```

非注入场景（异步任务、事件监听、工具方法）用静态门面 `PushUtils`（内部委托 `PushService`）：

```java
PushUtils.sendToUser("123", "unread-count", Map.of("count", 5));
PushUtils.broadcast("dashboard-refresh", dashboardData);
```

**多实例说明**：SSE 连接表是内存态（单实例自洽）。classpath 与容器同时存在 `StringRedisTemplate` 时，`sendToUser` / `sendToAudience` / `broadcast` 会经 Redis Pub/Sub **自动跨实例扇出**：发布侧投本实例连接，订阅侧投各自实例的连接，并丢弃本实例自己发布的帧以防回环；`ypbin.sse.fanout-enabled`（默认 `true`）可关闭，多应用共用同一 Redis 时须用 `ypbin.sse.fanout-channel` 指定本应用专属频道（默认 `ypbin:sse:fanout`）。无 Redis 时退化为纯单实例投递。

**跨实例扇出载荷 codec** `SseFanoutCodec`：扇出帧内带 codecId，订阅方**丢弃 codecId 与自身不一致的帧**（跨版本帧不猜类型解码）。默认实现 `TextSseFanoutCodec`（协议 id `text-v1`）只承载 `null`/布尔/数字/字符串等**标量**；classpath 存在 Jackson 3 且容器有 `ObjectMapper` Bean 时自动装配 `JacksonSseFanoutCodec`（协议 id `json-v1`）——标量分支与 `text-v1` **逐字节一致**，结构化对象（`Map`/集合/POJO/`record`）编成 `j<JSON 文本>`，对端还原为 JSON 文本原文投递（业务侧照常 `JSON.parse`）。`spring-boot-jackson` 对本模块是 optional 依赖、不向宿主传递；宿主自定义 `SseFanoutCodec` Bean 始终优先。

- **不可承载的载荷不静默降级**：`encode` 返回空即「本 codec 承载不了」，发布方记 WARN 并**只投本实例**（跨实例部分显式丢失），不会 `toString()` 成垃圾帧。
- **非有限数字按「不支持」处理**：`NaN`、`±Infinity`（`Double`/`Float` 等）无法用十进制字面量表达，`encode` 一律返回空 ⇒ 发布方记 WARN 并**只投本实例**，**不再产出对端无法解码的帧**；`json-v1` 同样如此（不会退化成带引号的 `"NaN"`），其标量语义与 `text-v1` 保持一致（判据同源：`encode` 产出的帧一定能被 `decode` 还原）。
- **解码容错不抛异常**：非法的 `d<文本>`（如滚动升级窗口内旧对端把 `NaN`/`Infinity` 直接编进帧）**不抛异常**，按「保留原文」返回去掉标签后的文本；未知标签同样保留原文——单条坏帧不得让订阅线程出错。
- **订阅侧坏帧只丢一帧**：解析/解码/投递任一环节异常（含中断语义：恢复中断标志位后照常丢弃该帧）都只 WARN（带完整堆栈）并丢弃**该帧**，订阅线程与后续帧不受影响。
- **发布/订阅 codec 结构上同源**：`SseFanoutSubscriber` 不持有自己的 codec，始终用 `SseEmitterManager#getCodec()`（`final`、无 setter、构造期注入）——即便宿主自定义 `SseEmitterManager`，发布侧与订阅侧的 codecId 也自动一致，不会因两者不一致把跨实例帧整批丢弃。
- ⚠️ **滚动升级**：`json-v1` 与 `text-v1` 是不同协议，混版本窗口内**两个方向**的跨实例扇出都会失效（含标量：新节点发的标量帧以 `json-v1` 打标、旧节点不认，反之亦然）。建议整批升级；必须滚动时在滚动期显式注册一个 `TextSseFanoutCodec` Bean 钉住 `text-v1`，升级完成后再放开。
- ⚠️ **敏感数据**：结构化载荷以 **JSON 明文**进 Redis Pub/Sub（含订阅方日志/抓包），手机号、身份证、令牌等敏感字段须由业务侧在推送前脱敏或加密，starter 不做字段裁剪。

**Flux 流式桥接** `SseStreamBridge`（大模型逐 token 输出等场景）：Servlet Web 环境下自动装配，需 classpath 有 `reactor-core` 与 `spring-webmvc`（二者均为 optional 依赖），把 `Flux<String>` 桥接成浏览器可直接消费的 `SseEmitter`：

```java
SseEmitter emitter = sseStreamBridge.stream(aiChatService.chatStream(conversationId, userMessage)); // 逐 token 立即发送
SseEmitter opts = sseStreamBridge.stream(flux, SseStreamOptions.builder().errorPrefix("对话出错：").build());
```

- **错误信号由订阅端消费**：订阅时显式传入 errorConsumer，终止错误恰好被消费一次，不再冒泡到 Reactor 的 `onErrorDropped` 全局兜底（后者会丢请求上下文并误导监控）。
- **异常按形态分级**：服务端真实故障 → `log.error` + **完整堆栈** + 错误帧（对外报文契约不变）；**客户端断开 / 连接已不可用** → 降级 `log.debug`（不带堆栈）并**跳过错误帧**——向已断开的连接补发必然再失败一次，「正常断开」不应刷成 ERROR/WARN 告警。判定分两路，**口径刻意不同**：
  - **上游错误**（Flux 的 errorConsumer）：只按**类型 / 类名**判定（`AsyncRequestNotUsableException`、Tomcat `ClientAbortException`），**不看消息片段**——上游服务端（模型 API / 下游 HTTP）重置连接同样会抛 `IOException("Connection reset")`，若按消息降级就会把真实故障静默成「客户端正常断开」，客户端看到一条没有错误帧的截断流；
  - **发送路径失败**（`sendToken` / `sendErrorFrame` 的 catch）：类型 / 类名之外**还**按消息片段（`broken pipe` / `connection reset` / `connection aborted`）判定——此处写失败基本就是本端连接已断。
  判定未命中时走保守路径（ERROR + 完整堆栈 + 错误帧），宁可多一条堆栈也不静默真实故障。
- 客户端断开 / 超时 / 上游完成三条路径都会 `dispose()` 上游订阅并结束响应，防 Reactor 流空转；`complete()` 语义不受分级影响。

**MQTT（Paho）**：需引入 `org.eclipse.paho.client.mqttv3` 并开启：

```yaml
ypbin:
  mqtt:
    enabled: true
    url: tcp://127.0.0.1:1883
    default-qos: 1
    automatic-reconnect: true       # 断线自动重连
    max-reconnect-delay: 30000      # 重连退避上限(ms)
    max-inflight: 10                # QoS1/2 最大在途消息
    persistence-dir: /data/mqtt     # 文件持久化，重启不丢 QoS1/2 未确认消息（留空则内存）
```

```java
@Autowired
private MqttPublisher mqttPublisher;

mqttPublisher.publish("device/1/cmd", payload);          // 默认 QoS
mqttPublisher.publish("device/1/cmd", payload, 2, false); // 指定 QoS/retained
```

消费推荐实现 `MqttMessageHandler` Bean，容器启动后自动订阅并进入回调：

```java
@Component
public class DeviceUpMessageHandler implements MqttMessageHandler {
    @Override
    public String topic() {
        return "device/+/up";
    }

    @Override
    public Integer qos() {
        return 1;
    }

    @Override
    public void handle(String topic, String payload) {
        // 这里就是 MQTT 消费回调
    }
}
```

临时订阅也可直接使用 `MqttSubscriber`，以「主题 → 回调」接收消息（回调参数为 topic 与 UTF-8 解码后的 payload）：

```java
@Autowired
private MqttSubscriber mqttSubscriber;

mqttSubscriber.subscribe("device/+/up", (topic, payload) -> handle(topic, payload));
mqttSubscriber.subscribe("alarm/#", 2, (topic, payload) -> alarm(payload));  // 指定 QoS
mqttSubscriber.unsubscribe("device/+/up");
```

断线自动重连后 Paho 会丢失原订阅，`MqttSubscriber` 会登记主题和消费回调，并在重连完成时自动恢复订阅，业务无需处理。

### sensitive-words — 敏感词过滤

基于 Hutool DFA，检测/替换敏感词。词库来源：配置静态词库，或实现 `SensitiveWordProvider` 从库/远程加载：

```yaml
ypbin:
  sensitive-words:
    words: [赌博, 色情, 违禁]   # 静态词库
    replacement: '*'             # 命中词替换字符，默认 *
```

**注解驱动（推荐，1.4.0-SNAPSHOT+）**：DTO 字段标 `@SensitiveWordFilter` 声明需过滤，Service 方法标触发 AOP 自动处理：

```java
// DTO 字段声明
public class NoticeSaveReq {
    @SensitiveWordFilter
    private String title;
    @SensitiveWordFilter
    private String content;
}

// Service 方法触发
@Override
@SensitiveWordFilter   // 执行前自动过滤所有标注字段，无需手动注入 SensitiveWordService
@Transactional
public void createNotice(NoticeSaveReq req) { ... }
```

**编程式调用**：

```java
@Autowired
private SensitiveWordService service;

boolean hit = service.contains(text);
String clean = service.filter(text, '*');   // 命中词替换为等长 *
List<String> hits = service.findAll(text);
service.reload(newWords);                    // 词库热更新
```

非注入场景（校验工具、DTO 自校验）可用静态门面 `SensitiveWordUtils`：

```java
if (SensitiveWordUtils.contains(text)) { ... }
String clean = SensitiveWordUtils.filter(text, '*');
```

### i18n — 国际化

基于 Spring MessageSource（配 `spring.messages.basename` 指定资源文件）。按请求参数（`?lang=en_US`）或请求头（`Accept-Language`）解析语言：

```yaml
ypbin:
  i18n:
    param-name: lang
    default-locale: zh_CN
```

```java
// 静态调用，按当前请求 Locale 翻译；args 为占位参数
String msg = I18nUtil.message("user.not.found");
String msg2 = I18nUtil.message("greeting", userName);
```

### api-crypto — 接口加解密

`@ApiEncrypt` 标注的接口自动对请求体解密、响应体加密，对 Controller 透明。基于 Spring MVC 的 RequestBody/ResponseBodyAdvice：

```yaml
ypbin:
  api-crypto:
    key: 1234567890abcdef   # AES 密钥；配置后装配默认 AES 实现
```

```java
@ApiEncrypt                       // 请求体解密 + 响应体加密
@PostMapping("/secure")
public R<Data> secure(@RequestBody Req req) { ... }

@ApiEncrypt(requestDecrypt = false)   // 仅加密响应
@GetMapping("/only-resp")
public R<Data> onlyResp() { ... }
```

默认 AES-GCM；实现 `ApiCryptoProvider` 可换国密 SM4 / RSA。返回 `R` 时仅加密其 data，保留统一结构。

### sign — 接口签名

对外提供给第三方对接的接口做签名校验（`accessKey + timestamp + nonce + sign` 四件套），防篡改与重放。**需同时开启 web 的可重复读请求**（见 web 章节）：

```yaml
ypbin:
  sign:
    enabled: true
    mode: ANNOTATION          # ANNOTATION（仅 @ApiSign 接口）或 GLOBAL（全局，按 skip-path 排除）
    algorithm: HMAC_SHA256    # 或 MD5（兼容旧系统）
    timeout: 60               # 签名有效期(秒)
    replay-protect: true      # nonce 防重放（有 Redis 用 Redis，否则内存）
    # 来源 IP 白名单的取值口径（apps[].ip-whitelist）：
    #   false（默认）            → 只用 TCP 对端地址 getRemoteAddr()，转发头一律忽略
    #   true                     → 只信任一跳：取 X-Forwarded-For 的**最右**值（由最近的代理追加，客户端无法伪造）
    #   true + trusted-proxies   → 按 ClientIpResolver「右起跳过可信代理、取第一个不可信跳」解析，支持多级代理
    trust-forwarded-header: false
    trusted-proxies: []       # 可信代理网段（IP/CIDR），与 ypbin.security.blocklist.trusted-proxies 同口径
    apps:
      - access-key: ak-001
        secret-key: your-secret-key
        app-name: 合作方A
        expire-time: 2027-01-01T00:00:00   # 失效时间，为空永不过期
        enabled: true
  web:
    repeatable-read:
      enabled: true             # 签名校验需读 body，必须开启
      max-body-bytes: 10485760  # 单请求缓存上限（字节），默认 10MB；超限请求体拒绝读取并抛 413 语义异常
```

```java
@ApiSign                          // 该接口要求验签
@PostMapping("/open/order")
public R<Void> createOrder(@RequestBody OrderReq req) { ... }
```

**JSON 请求体解析失败即 fail-closed**：参与签名的参数 = Query/表单参数 + JSON body **顶层字段**（排除 `sign` 与 `skip-param-names`）。当 `Content-Type` 声明 JSON 且请求体**非空**但解析失败时，直接判验签失败（业务文案 `JSON 请求体格式非法`），并在占用 nonce **之前**返回——否则「签名覆盖的字段集合」与「业务实际读取到的内容」会脱钩（下游容错解析仍可能读出字段），形成签名降级绕过。**空请求体仍然放行**：签名侧与业务侧都读不到 body 字段，不存在降级空间。
JSON 判定口径与 Spring MVC 默认 Jackson 转换器**一致**：`application/json` 与 `application/*+json`（结构化后缀，如 `application/vnd.api+json`、`application/merge-patch+json`）都会参与签名；无法解析的 `Content-Type` 按「声明了 JSON」处理（fail-closed 方向）。这一点必须保持——只认字面量 `application/json` 时，攻击者仅改请求头即可让 body 中未签名的字段绕过签名校验。

**第三方对接方**用 `SignClient` 生成签名（算法需与服务端一致）：

```java
Map<String, String> signed = SignClient.sign(bizParams, "ak-001", "your-secret-key", SignAlgorithm.HMAC_SHA256);
// signed 含 accessKey/timestamp/nonce/sign + 业务参数，随请求发送
```

**应用来源**：默认读 `ypbin.sign.apps` 配置。应用有管理表时实现 `SignAppProvider` 从数据库按 accessKey 加载（密钥建议加密存储），覆盖默认实现即可；校验时自动判断应用是否禁用、是否过期。

```java
@Component
public class DbSignAppProvider implements SignAppProvider {
    @Override
    public Optional<SignApp> findByAccessKey(String accessKey) {
        // 从 sys_app 查询并转换为 SignApp（含 secretKey/expireTime/enabled）
    }
}
```

### social — 第三方登录

基于 JustAuth 的 OAuth 登录。各平台的 appId/secret/回调由业务方持有，故为每个平台实现 `AuthRequestProvider` 注册授权请求，`SocialService` 按平台调度：

```java
@Component
public class GithubAuthProvider implements AuthRequestProvider {
    @Override public String getSource() { return "github"; }
    @Override public AuthRequest getAuthRequest() {
        return new AuthGithubRequest(AuthConfig.builder()
            .clientId("...").clientSecret("...").redirectUri("...").build());
    }
}
```

```java
@Autowired
private SocialService socialService;

String url = socialService.authorizeUrl("github");        // 生成授权跳转地址
AuthUser user = socialService.login("github", callback);  // 回调换取用户信息
```

### cloud-core — 微服务 Feign 增强

引入即自动装配，默认提供请求头透传与 R 响应错误解码。依赖 `spring-cloud-starter-openfeign`
和 `spring-cloud-starter-circuitbreaker-resilience4j`。

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-cloud-core</artifactId>
</dependency>
```

**请求头透传**：Feign 调用时自动把上游请求头（默认 `Authorization` / `X-Request-Id` / `X-Trace-Id`）
透传给下游。可通过配置扩展白名单：

```yaml
ypbin:
  cloud:
    feign:
      propagate-headers:
        - Authorization
        - X-Request-Id
        - X-Tenant-Id
```

**内部调用凭证**（与 security 的内部端点守卫配套）：下游用 `ypbin.security.internal-token.guard-enabled=true` 开启 `/internal/**` 守卫后，配置 `ypbin.cloud.feign.internal-token` 即可让每个 Feign 请求自动携带 `ypbin.cloud.feign.internal-token-header`（默认 `X-Internal-Token`）头通过校验。与白名单透传不同，该头**不依赖入站请求上下文**——定时任务、异步线程发起的服务间调用同样携带；模板已显式设置同名头时不覆盖；未配置时仅启动期记一条 WARN（只说明「未配置」，不含凭证值）。

拦截器的装配条件已放宽为「**classpath 存在 Servlet API**」（`@ConditionalOnClass(HttpServletRequest.class)`），**不再要求应用是 Servlet Web 应用**：`spring.main.web-application-type=none` 的纯后台/定时任务应用同样会装配并携带内部凭证，否则下游开启内部端点守卫（fail-closed）时会 401。无请求上下文时身份头透传自然跳过（空安全），不影响凭证注入。已知边界：classpath 完全没有 Servlet API 时（本模块对 `jakarta.servlet-api` 是 optional 依赖）无法装配，需业务方自行提供等价的 `RequestInterceptor`，此时「内部凭证携带」能力不可用。

```yaml
ypbin:
  cloud:
    feign:
      internal-token-header: X-Internal-Token   # 须与守卫侧 ypbin.security.internal-token.header-name 逐字一致
      internal-token: ${INTERNAL_TOKEN:}        # 空即不注入；真实凭据，经环境变量注入
```

`internal-token` 是**真实凭据**：本模块只把它写进请求头，不进入日志、异常消息或 `toString`。但它终究会出现在请求头里——Feign 客户端的 `logger-level` 配成 `headers` / `full` 时会把**全部**请求头打进日志（`full` 另含请求/响应报文），建议保持 `none` / `basic`，排障时勿长期调高。另一个暴露面是 actuator：`/actuator/configprops` 会列出该配置项的值；Spring Boot 4.1.1 的 `management.endpoint.configprops.show-values` 默认为 `never`（不展示任何配置值），只有显式改为 `always` / `when-authorized` 且未注册相应 `SanitizingFunction` 时才可见——仍建议限制 actuator 端点暴露范围，或把该值放在配置中心密文/环境变量中。

**统一错误解码**：下游返回非 2xx 且响应体为 ypbin 统一 `R` 时，自动转为 `FeignRemoteException`
（含下游业务码与提示），由全局异常处理器转换为 HTTP 200 + `R.code` 的错误响应。

**CircuitBreaker 默认开启**：模块自动注入最低优先级默认值 `spring.cloud.openfeign.circuitbreaker.enabled=true`，
使 Resilience4j 熔断实际参与 Feign 调用链，并同步注入一组 resilience4j 默认熔断/超时参数（均可被业务配置
整体或逐项覆盖）：

| resilience4j 默认项 | 默认值 | 说明 |
|--------|--------|------|
| `resilience4j.timelimiter.configs.default.timeout-duration` | `10s` | TimeLimiter 超时（库内建默认仅 1s，未配置时慢接口会被误杀） |
| `resilience4j.circuitbreaker.configs.default.sliding-window-size` | `20` | 计数滑动窗口大小 |
| `resilience4j.circuitbreaker.configs.default.failure-rate-threshold` | `50` | 失败率阈值（%），超限熔断打开 |
| `resilience4j.circuitbreaker.configs.default.minimum-number-of-calls` | `10` | 最少调用次数，不足不参与熔断判定 |
| `resilience4j.circuitbreaker.configs.default.permitted-number-of-calls-in-half-open-state` | `10` | 半开态放行探测数 |
| `resilience4j.circuitbreaker.configs.default.wait-duration-in-open-state` | `10s` | 熔断打开维持时长，到期转半开 |

关闭方式：

```yaml
ypbin:
  cloud:
    feign:
      circuitbreaker-enabled: false
```

**R 专用 Fallback 辅助**：对返回 `R<T>` 的 FeignClient，可继承 `RFeignFallbackFactory` 减少重复代码：

```java
@Component
class UserClientFallbackFactory extends RFeignFallbackFactory<UserClient> {
    @Override public UserClient create(Throwable cause) {
        return id -> fail(cause, "用户服务暂不可用");
    }
}

@FeignClient(name = "user-service", fallbackFactory = UserClientFallbackFactory.class)
public interface UserClient {
    R<UserDto> getById(Long id);
}
```

完整配置项：

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `ypbin.cloud.feign.enabled` | `true` | 总开关 |
| `ypbin.cloud.feign.error-decoder-enabled` | `true` | R 错误解码 |
| `ypbin.cloud.feign.circuitbreaker-enabled` | `true` | 默认开启 CircuitBreaker |
| `ypbin.cloud.feign.propagate-headers` | `Authorization`, `X-Request-Id`, `X-Trace-Id` | 透传请求头白名单 |
| `ypbin.cloud.feign.internal-token` | 空 | 内部调用凭证（真实凭据；空即不注入） |
| `ypbin.cloud.feign.internal-token-header` | `X-Internal-Token` | 凭证请求头名，须与 security 守卫侧 `ypbin.security.internal-token.header-name` 一致 |

### cloud-nacos — Nacos 依赖聚合

一键引入 Nacos 注册发现 + 配置中心 + LoadBalancer，版本锁定无需手动指定：

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-cloud-nacos</artifactId>
</dependency>
```

本模块整合 Nacos 注册发现、配置中心、LoadBalancer 依赖，并提供 Nacos ConfigData 启动兜底。Nacos 自动配置由 spring-cloud-alibaba 提供，业务方按常规配置
`spring.cloud.nacos.discovery.server-addr` 和 `spring.cloud.nacos.config.server-addr` 即可。

同时，模块会处理 Spring Boot 3.x / Spring Cloud Alibaba 下的 Nacos 启动早期默认值：默认 profile、Nacos ConfigData 导入、Nacos 日志、Actuator info 与 Bean 覆盖开关。

默认注入低优先级配置，不覆盖业务方显式配置；无 active profile 时默认使用 `dev`，并按公共配置 + 环境配置 + 应用环境配置生成 Nacos 导入：

```properties
spring.profiles.default=dev
spring.config.import=optional:nacos:application.yaml,optional:nacos:application-dev.yaml
spring.cloud.nacos.config.import-check.enabled=false
nacos.logging.default.config.enabled=false
management.info.process.enabled=true
spring.main.allow-bean-definition-overriding=false
```

业务方配置了 `spring.application.name=order-service` 且 profile 为 `prod` 时，默认导入：

```properties
spring.config.import=optional:nacos:application.yaml,optional:nacos:application-prod.yaml,optional:nacos:order-service-prod.yaml
```

业务方可覆盖或关闭：

```yaml
ypbin:
  cloud:
    nacos:
      enabled: true
      default-profile-enabled: true
      default-profile: dev
      fail-on-multiple-preset-profiles: true
      application-name: order-service       # 可选：为空则不注入 spring.application.name
      application-description: 订单服务      # 可选：为空则不注入 info.desc
      service-version: 1.0.0                # 可选：为空则不注入 info.version
      config-import-enabled: true
      config-import:                        # 可选：显式指定后不再自动生成
      config-prefix: application
      config-file-extension: yaml
      include-profile-config: true
      include-application-profile-config: true
      config-import-check-enabled: false
      logging-default-config-enabled: false
      management-info-process-enabled: true
      bean-definition-overriding-enabled: false
```

定位：Nacos 相关默认值、Nacos ConfigData 导入和 Nacos 集成测试都归属于 `cloud-nacos`，不再单独拆启动模块，避免模块边界发散。

### cloud-loadbalancer — 版本灰度负载均衡

提供请求头驱动的灰度流量路由，与 Spring Cloud LoadBalancer 无缝集成。引入即替换默认轮询策略为版本灰度策略：

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-cloud-loadbalancer</artifactId>
</dependency>
```

```yaml
ypbin:
  cloud:
    loadbalancer:
      enabled: true
      version: gray             # 当前服务灰度版本（可选）
      version-headers:          # 按顺序取第一个非空请求头作为请求灰度版本
        - X-Version
        - version
      metadata-key: version     # 服务实例 metadata 中版本字段名
      weight-metadata-key: weight
      default-weight: 1
      fallback-to-stable: true  # 灰度实例匹配不到时是否回退正式实例
      prior-ip-patterns:
        - 10.20.0.*
```

**路由规则**：
- 请求头有灰度版本 → 只选匹配 metadata 的实例，无匹配时按 `fallback-to-stable` 决定是否回退正式实例。
- 请求头无灰度版本 → 默认只选无版本标记的正式实例。
- 配置 `version` → 自动以低优先级写入 Nacos discovery metadata，无需手动维护。

### cloud-gateway — 网关通用横切能力

在 Spring Cloud Gateway（WebFlux）基础上提供开箱即用的横切能力，不预设路由规则：

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-cloud-gateway</artifactId>
</dependency>
```

**核心能力**（默认开启）：

- **请求 ID 透传**：入口生成/复用 `X-Request-Id`，写入响应头，与 cloud-core 配合贯穿调用链。
- **身份头清洗**：默认移除客户端传入的 `X-User-Id` / `X-Tenant-Id` / `X-Dept-Id` / `X-Roles`，防身份伪造。
- **全局异常 JSON 响应**：Gateway 异常统一转为 `R` JSON（HTTP 200），与 Servlet 全局异常保持风格一致。
- **WebFlux CORS**：与 Servlet CorsFilter 独立，`ypbin.gateway.cors` 前缀单独配置。
- **内部端点路径阻断**：默认拦截「任意层级下含 `/internal/` 分段」的入站请求（默认模式 `/**/internal/**`），命中即**不转发**，返回 404 + 统一 `R` 信封（固定文案，**不回显请求路径**）。

**内部端点路径阻断**（默认开启，属对外行为变更）：内部端点（`/internal/**`，如跨服务查询、密钥下发）的前提是**服务间直连、不经网关**，故本模块默认把它们挡在网关外，尽早收敛内部 API 面；命中即拒绝、不进入鉴权链路（本过滤器顺序早于统一认证）。确有经网关访问内部端点的调用链时，显式关闭或收窄模式——不要依赖「服务侧守卫兜底」当作常态。

```yaml
ypbin:
  gateway:
    internal-path-block:
      enabled: true                        # 默认 true；置 false 关闭阻断
      path-patterns: ["/**/internal/**"]   # 默认：任意层级前缀下的 /internal/**（含顶层）
      not-found-status: 404                # 默认 404（非 403，避免暴露端点存在性）；须为 100–599
```

- **路径模式**：普通模式走 `PathPattern` 语义（与 Gateway 路由谓词同口径）；以 `/**` + 斜杠开头表示「任意层级前缀」且**含顶层**（`PathPattern` 只允许一个 `**`，`/a/**/internal/**` 这类两个 `**` 的写法**启动即失败**，不会静默跳过某条模式）。匹配在 `PathContainer` 上做，百分号编码（如 `/%69nternal/x`）与矩阵参数（如 `/internal/x;jsessionid=1`）同样被拦。
- **配成空清单**等于不拦任何请求，启动期会记一条 WARN 提示可能是配置源覆盖了默认值。
- **与未知路由的 404 响应体不可区分**：阻断返回的 `R` 信封与「未知路由」404（`GatewayExceptionHandler`）统一由 `GatewayResponseSupport` 构造，`code` / `message`（同一常量 `GatewayResponseSupport.NOT_FOUND_MESSAGE` = `接口不存在`）/ `success` 逐字段一致，仅动态 `timestamp` 各自取**本次请求**时刻——调用方无法据响应体判断某个内部端点是否存在。**HTTP 状态码仍刻意不同**：内部路径阻断为 `404`（即 `not-found-status`，默认 404），未知路由沿用既有约定 `200`；不要为了「一致」把两者状态码统一，也不要预生成响应体（时间戳会被冻成启动时刻，反而成为可区分信号）。

可选能力（按需开启）：

**统一认证**：

```yaml
ypbin:
  gateway:
    auth:
      enabled: true
      exclude-paths:
        - /actuator/**
        - /swagger-ui/**
```

```java
@Component
public class JwtAuthProvider implements GatewayAuthProvider {
    @Override public Mono<GatewayAuthResult> authenticate(ServerWebExchange exchange) {
        // 校验 token，成功则返回可信身份头
        return Mono.just(GatewayAuthResult.success(Map.of("X-User-Id", userId)));
    }
}
```

**Swagger 文档聚合**：自动从 Gateway 路由表解析 `lb://service-name` 生成 Swagger UI 下拉列表：

```yaml
ypbin:
  gateway:
    swagger:
      enabled: true
```

网关需同时引入 `springdoc-openapi-starter-webflux-ui`，前端访问 `/swagger-ui.html` 即可切换下游微服务文档。

**Nacos 动态路由**：从 Nacos 配置中心加载 JSON 路由定义，变更实时刷新：

```yaml
ypbin:
  gateway:
    route:
      nacos:
        enabled: true
        data-id: gateway-routes.json
        group: DEFAULT_GROUP
```

Nacos 配置示例：

```json
[
  {
    "id": "user-service",
    "uri": "lb://user-service",
    "predicates": [{"name": "Path", "args": {"pattern": "/user/**"}}],
    "order": 0
  }
]
```

**刷新是原子增量**：配置变更时先 `save` 全部新路由（同 id 覆盖），**全部成功后**再 `delete`「旧有新无」的 id，最后发 `RefreshRoutesEvent`——不再「先全量删除再写入」，刷新期间网关内存中始终保留一套完整可用路由（无 404 空窗）；`save` 阶段失败时旧路由一条都不会被删除（不会全量丢失）。JSON 解析失败、配置为空或为合法空列表 `[]` 时仍保留当前路由（仅告警）；Nacos 不可达保留默认路由。启动加载与 Nacos 监听回调由 `synchronized` 串行化，单批应用带 10 秒超时，避免路由存储挂起时无限阻塞。

### cloud-observability — 可观测性

打通日志与链路：入口读取（网关签发的）`X-Request-Id` 写入 SLF4J MDC，使同一请求的所有日志携带同一
requestId，便于跨服务聚合。核心能力零重依赖，引入即生效：

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-cloud-observability</artifactId>
</dependency>
```

日志 pattern 引用 MDC 键即可输出：

```yaml
logging:
  pattern:
    level: "%5p [${spring.application.name:},%X{requestId:-}]"
```

配置项：

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `ypbin.observability.enabled` | `true` | 总开关 |
| `ypbin.observability.request-id-header` | `X-Request-Id` | 请求 ID 头名，与网关保持一致 |
| `ypbin.observability.mdc-key` | `requestId` | 写入 MDC 的键名 |

**完整分布式链路追踪（可选）**：本模块默认只做 requestId ↔ MDC 关联。若需要 span 上报到
Zipkin / Tempo / SkyWalking，额外引入 Micrometer Tracing 桥接与 exporter，不绑定具体后端：

```xml
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-tracing-bridge-otel</artifactId>
</dependency>
<dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-exporter-otlp</artifactId>
</dependency>
```

```yaml
management:
  tracing:
    sampling:
      probability: 1.0
  otlp:
    tracing:
      endpoint: http://localhost:4318/v1/traces
```

微服务链路的本地端到端自测见 [`deploy/README.md`](deploy/README.md)。

### cloud-sentinel — 流量防护

在 cloud-core 的 Resilience4j（调用方 Feign 熔断）之外，提供**被调方保护**：Web 接口限流、网关限流、
热点参数限流，配合可视化 Dashboard 与 Nacos 规则热更新。两者定位互补、可共存：

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-cloud-sentinel</artifactId>
</dependency>
```

引入即生效的能力：Sentinel Web 过滤器、`@SentinelResource` 切面、Dashboard 传输、Nacos 规则数据源
由 spring-cloud-starter-alibaba-sentinel 自动装配；本模块额外提供**被限流/降级时的统一 `R` 响应**
（`code=429`，遵循项目 HTTP 200 约定），替换 Sentinel 默认纯文本。

```yaml
spring:
  cloud:
    sentinel:
      transport:
        dashboard: localhost:8858      # 连接 Sentinel 控制台（需单独部署）
      datasource:
        flow:
          nacos:
            server-addr: localhost:8848
            data-id: ${spring.application.name}-flow-rules
            group-id: SENTINEL_GROUP
            rule-type: flow

ypbin:
  cloud:
    sentinel:
      block-message: 请求过于频繁，请稍后重试   # 被限流提示，可自定义
```

配置项：

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `ypbin.cloud.sentinel.enabled` | `true` | 是否启用统一 R 限流响应 |
| `ypbin.cloud.sentinel.block-message` | 请求过于频繁，请稍后重试 | 被限流时的提示信息 |

**网关限流（可选）**：网关应用额外引入 `sentinel-spring-cloud-gateway-v6x-adapter`（本模块已声明为
optional 依赖），即可对路由维度限流，规则同样从 Nacos 热加载。

> Sentinel Dashboard 是独立进程，需单独部署（`deploy/docker-compose.yml` 已内置一个用于本地自测）。
> Resilience4j 与 Sentinel 是「调用方容错」与「被调方保护」的分工，无需二选一。

---

### ai — AI 对话

基于 Spring AI 2.0 的对话能力封装（`AiChatService`）：流式/非流式对话、多轮记忆、可选 RAG。模型不写在 yml，由业务方实现 `AiModelConfigResolver` 从配置表读取默认模型，starter 动态构建 OpenAI 兼容客户端。

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-ai</artifactId>
</dependency>
```

**动态模型解析**：实现 `AiModelConfigResolver`（返回 `AiModelInfo(baseUrl, apiKey, modelName)`）后，`DefaultAiChatService` 每次调用按配置动态构建 `OpenAiChatModel`；yml 存在 `ChatClient` Bean 时优先使用 yml 实例，两者皆无则调用时报「未配置可用的模型」。

使用示例：

```java
@Autowired
private AiChatService aiChatService;

Flux<String> stream = aiChatService.chatStream(conversationId, userMessage);  // 流式
String answer = aiChatService.chat(conversationId, userMessage);              // 非流式
Flux<String> withKb = aiChatService.chatWithKnowledge(conversationId, userMessage, knowledgeBaseId); // RAG
aiChatService.clearMemory(conversationId);                                     // 清记忆
```

配置项：

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `ypbin.ai.enabled` | `true` | 模块总开关 |
| `ypbin.ai.chat.enabled` | `true` | 对话能力开关 |
| `ypbin.ai.chat.default-system-prompt` | 你是一个专业的企业级 AI 助手… | 默认系统提示词（支持 `{username}`/`{tenantName}` 占位符） |
| `ypbin.ai.chat.window-size` | `20` | 携带历史消息条数（影响首 token 延迟） |
| `ypbin.ai.chat.rag-enabled` | `false` | 对话附加全局 RAG（需 rag.enabled=true） |
| `ypbin.ai.chat.stream-timeout-ms` | `0` | 流式超时（毫秒），0 不超时 |
| `ypbin.ai.memory.type` | `in-memory` | 记忆存储：`in-memory` / `jdbc`（需引入 spring-ai-starter-model-chat-memory-repository-jdbc 并建表） |
| `ypbin.ai.memory.window-size` | `20` | 记忆窗口大小 |
| `ypbin.ai.rag.enabled` | `false` | RAG 总开关（需 VectorStore） |
| `ypbin.ai.rag.top-k` / `similarity-threshold` / `max-context-length` | `5` / `0.7` / `8000` | RAG 检索参数 |

**注意事项**（踩坑沉淀）：

- 动态构建需同时提供同步与异步客户端（`OpenAIClientImpl` + `OpenAIClientAsyncImpl`），缺异步客户端时 `OpenAiChatModel.build()` 自行装配会因无凭证报错；
- 传输层客户端（okhttp 连接池）必须按请求独立创建：Spring AI 流式结束后会关闭持有的客户端（连带关闭连接池），共享实例导致后续请求被拒绝；okhttp 空闲资源自动回收，独立创建无泄漏；
- `baseUrl` 需以 `/v1` 结尾（OpenAI 兼容惯例），SDK 按 `{baseUrl}/chat/completions` 拼路径；
- `memory.type=jdbc` 使用 Spring AI `JdbcChatMemoryRepository`，需按 Spring AI 官方 `schema-mysql.sql` 建 `SPRING_AI_CHAT_MEMORY` 表（列名/索引完全一致，表名大写硬编码于查询语句）。
- **向量库装配顺序**：`AiRagAutoConfiguration` 的 `@AutoConfigureAfter(name = {...})` 覆盖了 Spring AI 2.0.1 **全部 20 个**提供 `VectorStore` Bean 的官方向量库自动配置——azure、bedrock-knowledgebase、cassandra、chroma、couchbase、elasticsearch、gemfire、mariadb、milvus、mongodb-atlas、neo4j、opensearch、oracle、pgvector、pinecone、qdrant、redis、s3、typesense、weaviate（完整 FQCN 见 `AiRagAutoConfiguration`，架构门禁 `AutoConfigurationOrderingTest` 登记同一份清单）。原因：`@ConditionalOnBean(VectorStore.class)` 只看得见「先处理完」的 Bean 定义，而 Spring AI 这些自动配置没有一个对本类声明顺序，且 `cn.ypbin.starter.ai.*` 在 Boot 排序中先于 `org.springframework.ai.*` ⇒ 不做顺序声明时条件恒假、`AiRagService` **整块静默不装配**（宿主开了 `ypbin.ai.rag.enabled=true` 却没有任何报错）。用 `name` 而非 `Class` 形式是为避免 optional 依赖缺席时触发类加载。
- **文档解析的可选依赖**：`DocumentLoader` 解析 docx/xlsx 需 `org.apache.poi:poi-ooxml`、解析 html 需 `org.jsoup:jsoup`，二者在 ai 模块均为 `optional`（版本由 `ypbin-starter-dependencies` 统一管理：POI 5.5.1、jsoup 1.23.2），**宿主按需显式引入**。依赖缺席时解析这些格式抛带依赖坐标的 `IllegalStateException`（不静默降级——二进制格式按 UTF-8 解码只会得到乱码）；PDF 仍为 WARN + 纯文本降级。


### test — 测试基座

`ypbin-starter-test` 只在 **test 作用域** 引入，用于给宿主编排集成测试：外部实例优先，没配外部实例时回退 Testcontainers，Docker 也不可用时可被条件跳过（不会假绿）。

```xml
<dependency>
    <groupId>cn.ypbin</groupId>
    <artifactId>ypbin-starter-test</artifactId>
    <scope>test</scope>
</dependency>
```

外部实例用环境变量指定（缺省才起容器）：

| 依赖 | 环境变量 |
|------|----------|
| Redis | `YPBIN_TEST_REDIS_HOST` / `YPBIN_TEST_REDIS_PORT` / `YPBIN_TEST_REDIS_PASSWORD` |
| MySQL | `YPBIN_TEST_MYSQL_URL` / `YPBIN_TEST_MYSQL_USERNAME` / `YPBIN_TEST_MYSQL_PASSWORD` |
| Nacos | `YPBIN_TEST_NACOS_ADDR`（或系统属性 `ypbin.it.nacos-addr`） |

```java
@EnabledIfRedisAvailable
class CacheIntegrationTest {

    @Test
    void shouldReadWrite() {
        // 连接信息统一从这里取（外部实例 / 容器两种模式都适用）
        RedisConnectionFactory factory = RedisIntegrationTestSupport.connectionFactory();
        String key = RedisIntegrationTestSupport.keyPrefix("demo");
        // ...
    }
}
```

- `@EnabledIfRedisAvailable` / `@EnabledIfMySqlAvailable` / `@EnabledIfNacosAvailable`：依赖不可用时**跳过**而不是失败（`ContainerSupport.dockerAvailable()` 可自行判断）。
- `MySqlIntegrationTestSupport.springProperties()` 直接产出 `spring.datasource.*` 配置，`execute(String...)` 执行建表语句。
- 测试结束调用 `ContainerSupport.stopContainers()` 可回收容器（JVM 退出时也会自动回收）。
