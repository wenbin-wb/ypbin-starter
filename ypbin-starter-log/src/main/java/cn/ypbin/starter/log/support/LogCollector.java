/*
 * Copyright (c) 2024-present ypbin-starter authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package cn.ypbin.starter.log.support;

import cn.hutool.http.useragent.UserAgent;
import cn.hutool.http.useragent.UserAgentUtil;
import cn.ypbin.starter.core.blocklist.ClientIpResolver;
import cn.ypbin.starter.core.util.UserAgentFormatter;
import cn.ypbin.starter.log.core.IpLocationResolver;
import cn.ypbin.starter.log.core.LogClientProvider;
import cn.ypbin.starter.log.core.LogUserProvider;
import cn.ypbin.starter.log.enums.Include;
import cn.ypbin.starter.log.model.LogRecord;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

/**
 * 日志信息采集器。
 *
 * <p>从当前 Servlet 请求按 {@link Include} 集合选择性采集请求元信息、客户端信息与操作人。
 * 采集在无 Web 上下文（如异步、定时任务）时安全降级，不抛异常。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class LogCollector {

    private static final Logger log = LoggerFactory.getLogger(LogCollector.class);

    private static final ClientIpResolver DEFAULT_CLIENT_IP_RESOLVER = new ClientIpResolver(List.of());

    private final LogUserProvider userProvider;
    private final LogClientProvider clientProvider;
    private final IpLocationResolver ipLocationResolver;
    private final ObjectMapper objectMapper;
    private final ClientIpResolver clientIpResolver;

    public LogCollector(LogUserProvider userProvider, ObjectMapper objectMapper) {
        this(userProvider, Optional::empty, ip -> null, objectMapper, DEFAULT_CLIENT_IP_RESOLVER);
    }

    public LogCollector(LogUserProvider userProvider, LogClientProvider clientProvider, ObjectMapper objectMapper) {
        this(userProvider, clientProvider, ip -> null, objectMapper, DEFAULT_CLIENT_IP_RESOLVER);
    }

    public LogCollector(LogUserProvider userProvider, LogClientProvider clientProvider,
        IpLocationResolver ipLocationResolver, ObjectMapper objectMapper) {
        this(userProvider, clientProvider, ipLocationResolver, objectMapper, DEFAULT_CLIENT_IP_RESOLVER);
    }

    public LogCollector(LogUserProvider userProvider, LogClientProvider clientProvider,
        IpLocationResolver ipLocationResolver, ObjectMapper objectMapper, ClientIpResolver clientIpResolver) {
        this.userProvider = userProvider;
        this.clientProvider = clientProvider;
        this.ipLocationResolver = ipLocationResolver;
        this.objectMapper = objectMapper;
        this.clientIpResolver = clientIpResolver;
    }

    /**
     * 采集日志信息。
     *
     * @param record   日志记录（原地填充）
     * @param includes 采集项集合
     * @param args     方法入参（用于采集 JSON 请求体，绕开 Servlet 流只能读一次的限制）
     * @param result   方法返回值（用于响应体，可空）
     * @param error    异常（可空）。<b>参数保留为公开 API 的一部分</b>：异常文本由
     *                 {@code LogAspect} 直接写入 {@code record.errorMsg}（它同时负责设置状态码与耗时），
     *                 这里不再重复设置；删除该参数属于对已发布库的破坏性变更，故保留并在此说明。
     *                 （CodeQL {@code java/unused-parameter} 对此外报 note，已按「won't fix」结案。）
     */
    public void collect(LogRecord record, Set<Include> includes, Object[] args, @Nullable Object result,
            @Nullable Throwable error) {
        userProvider.getCurrentUserId().ifPresent(record::setUserId);

        if (includes.contains(Include.CLIENT)) {
            clientProvider.getCurrentClient().ifPresent(client -> {
                record.setClientId(client.clientId());
                record.setClientType(client.clientType());
                record.setAuthType(client.authType());
            });
        }

        HttpServletRequest request = currentRequest();
        if (request != null) {
            record.setRequestMethod(request.getMethod());
            record.setRequestUri(request.getRequestURI());
            if (includes.contains(Include.IP)) {
                String ip = LogPayloadSupport.resolveIp(request, clientIpResolver);
                record.setIp(ip);
                // 归属地：接入 IpLocationResolver 时填充，未接入返回 null（字段留空）
                try {
                    record.setLocation(ipLocationResolver.resolve(ip));
                } catch (Exception e) {
                    // 可选字段增强失败：本条操作日志本身照常记录，仅 location 字段留空。
                    // 保留 debug 级（该处按请求触发，宿主解析器故障时升 WARN 会按请求量刷堆栈放大日志），但必须带完整堆栈以便开启 debug 即可定位。
                    log.debug("[ypbin-starter] IP 归属地解析失败，location 字段留空: {}", e.getMessage(), e);
                }
            }
            if (includes.contains(Include.REQUEST_PARAM)) {
                record.setRequestParam(resolveParams(request));
            }
            if (includes.contains(Include.REQUEST_HEADERS)) {
                record.setRequestHeaders(resolveHeaders(request));
            }
            String userAgent = request.getHeader("User-Agent");
            if (userAgent != null && !userAgent.isBlank()
                && (includes.contains(Include.BROWSER) || includes.contains(Include.OS))) {
                UserAgent ua = UserAgentUtil.parse(userAgent);
                if (ua != null) {
                    if (includes.contains(Include.BROWSER)) {
                        record.setBrowser(UserAgentFormatter.formatBrowser(ua));
                    }
                    if (includes.contains(Include.OS)) {
                        record.setOs(ua.getOs() == null ? null : ua.getOs().getName());
                    }
                }
            }
        }

        // 请求体从 AOP 入参序列化：Servlet 流只能读一次，@RequestBody 的 JSON 从 request 里读不到
        if (includes.contains(Include.REQUEST_BODY)) {
            record.setRequestBody(serializeArgs(args));
        }
        // 响应体从方法返回值序列化
        if (includes.contains(Include.RESPONSE_BODY) && result != null) {
            record.setResponseBody(serialize(result));
        }
    }

    @Nullable
    private HttpServletRequest currentRequest() {
        // getRequestAttributes() 在没有请求上下文时返回 null 而不是抛异常（异步线程、定时任务均如此），
        // 原先的 try/catch 永远不会命中，那条「不存在请求上下文」的日志也因此从未出现过。
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
            ? attrs.getRequest()
            : null;
    }


    @Nullable
    private String resolveParams(HttpServletRequest request) {
        Map<String, String[]> params = request.getParameterMap();
        if (params.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        params.forEach((key, values) -> {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            String value = SensitiveFieldNames.matches(key) ? LogValueMasker.MASK : String.join(",", values);
            sb.append(key).append('=').append(value);
        });
        return sb.toString();
    }

    @Nullable
    private Map<String, String> resolveHeaders(HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        if (names == null) {
            return Map.of();
        }
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (InternalTokenHeaders.isInternalTokenHeader(name)) {
                // 内部令牌头整条不记录：值是服务间凭据（网关来源标记/内部调用凭证），
                // 落库即等于把内部令牌永久写进操作日志表
                continue;
            }
            headers.put(name, SensitiveFieldNames.matches(name) ? LogValueMasker.MASK : request.getHeader(name));
        }
        return headers;
    }

    /**
     * 序列化方法入参为 JSON，剔除无法/不宜序列化的特殊参数
     * （Servlet 请求响应、文件上传等），保留业务 DTO（含 @RequestBody 的 JSON 对象）。
     */
    @Nullable
    private String serializeArgs(Object[] args) {
        if (args == null || args.length == 0) {
            return null;
        }
        List<Object> loggable = Arrays.stream(args)
            .filter(LogPayloadSupport::isLoggable)
            .toList();
        if (loggable.isEmpty()) {
            return null;
        }
        // 单参数直接序列化该对象，多参数序列化为数组；序列化前先按名字脱敏：
        // 请求体常是 Map<String, Object>，Jackson 掩码扩展只认 Bean 属性，字典键拦不住
        Object target = loggable.size() == 1 ? loggable.getFirst() : loggable;
        return serialize(LogValueMasker.maskValue(target));
    }

    @Nullable
    private String serialize(@Nullable Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            // 请求/响应体属可选采集内容，序列化失败即降级为不记录该字段；保留 debug 级但必须带完整堆栈
            log.debug("[ypbin-starter] log payload serialize failed: {}", e.getMessage(), e);
            return null;
        }
    }
}
