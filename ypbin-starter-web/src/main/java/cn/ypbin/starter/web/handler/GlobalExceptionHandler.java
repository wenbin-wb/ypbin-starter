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
package cn.ypbin.starter.web.handler;

import cn.ypbin.starter.core.exception.BaseException;
import cn.ypbin.starter.core.exception.BusinessException;
import cn.ypbin.starter.core.exception.GlobalErrorCode;
import cn.ypbin.starter.core.model.R;
import cn.ypbin.starter.core.util.LogSanitizer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理器。
 *
 * <p>将框架异常、参数校验异常与未捕获异常统一转换为 {@link R} 响应体，
 * 保证对外错误格式一致。业务异常记 warn，未知异常记 error 以便排查。</p>
 *
 * <p>约定：所有异常统一返回 HTTP 200，由 {@link R#getCode()} 中的业务码区分成功与
 * 各类错误，便于前端在单一响应回调中集中处理，无需在 error 回调里另行解析。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 参数类型不匹配的统一文案（参数名可读时追加，避免重复字面量） */
    private static final String PARAM_TYPE_MISMATCH_MESSAGE = "请求参数类型不正确";

    /**
     * 业务异常：可预期，返回 200 + 业务码，仅告警。
     */
    @ExceptionHandler(BusinessException.class)
    public R<Void> handleBusinessException(BusinessException e, HttpServletRequest request) {
        log.warn("[业务异常] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
            LogSanitizer.sanitize(e.getMessage()));
        return R.fail(e.getCode(), e.getMessage());
    }

    /**
     * 框架其它异常。
     */
    @ExceptionHandler(BaseException.class)
    public R<Void> handleBaseException(BaseException e, HttpServletRequest request) {
        log.warn("[框架异常] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
            LogSanitizer.sanitize(e.getMessage()));
        return R.fail(e.getCode(), e.getMessage());
    }

    /**
     * 参数校验失败（{@code @RequestBody} 校验与表单/普通对象绑定校验共用此入口，
     * {@link MethodArgumentNotValidException} 本身是 {@link BindException} 的子类）。
     */
    @ExceptionHandler(BindException.class)
    public R<Void> handleBindException(BindException e) {
        String msg = e.getFieldErrors().stream()
            .map(GlobalExceptionHandler::formatFieldError)
            .collect(Collectors.joining("; "));
        return R.fail(GlobalErrorCode.BAD_REQUEST.getCode(), msg);
    }

    /**
     * 方法级校验失败（{@code @Validated} 方法参数约束，如 Service/Controller 方法上
     * {@code @Valid @NotNull} 等，由 MethodValidationPostProcessor 抛出）。
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public R<Void> handleConstraintViolation(ConstraintViolationException e) {
        String msg = e.getConstraintViolations().stream()
            .map(v -> v.getPropertyPath() + " " + v.getMessage())
            .collect(Collectors.joining("; "));
        return R.fail(GlobalErrorCode.BAD_REQUEST.getCode(), msg);
    }

    /**
     * Spring 6.1+（本框架 Spring 7）控制器方法参数校验失败新异常
     * （{@code @Validated} 标注在 Controller 方法参数上，由参数校验器抛出）。
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public R<Void> handleHandlerMethodValidation(HandlerMethodValidationException e) {
        String msg = e.getAllErrors().stream()
            .map(MessageSourceResolvable::getDefaultMessage)
            .filter(m -> m != null && !m.isBlank())
            .collect(Collectors.joining("; "));
        return R.fail(GlobalErrorCode.BAD_REQUEST.getCode(),
            msg.isBlank() ? "请求参数校验失败" : msg);
    }

    /**
     * 请求体不可读：JSON 语法错误、请求体为空或无法反序列化为目标类型。
     *
     * <p>属客户端请求错误（非系统故障）：记 {@code warn} 而非 {@code error}，避免生产告警误报；
     * 响应文案不暴露框架/解析器细节与请求原文，日志中的外部可控消息经 {@link LogSanitizer} 处理。</p>
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public R<Void> handleMessageNotReadable(HttpMessageNotReadableException e, HttpServletRequest request) {
        log.warn("[请求体不可读] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
            LogSanitizer.sanitize(e.getMessage()));
        return R.fail(GlobalErrorCode.BAD_REQUEST.getCode(), "请求体格式错误或为空，请检查请求内容");
    }

    /**
     * 路径变量/查询参数类型转换失败（如 {@code /orders/abc} 绑定到 {@code Long id}）。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public R<Void> handleArgumentTypeMismatch(MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        log.warn("[参数类型不匹配] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
            LogSanitizer.sanitize(e.getMessage()));
        String name = e.getName();
        return R.fail(GlobalErrorCode.BAD_REQUEST.getCode(),
            (name == null || name.isBlank()) ? PARAM_TYPE_MISMATCH_MESSAGE
                : PARAM_TYPE_MISMATCH_MESSAGE + "：" + name);
    }

    /**
     * 必填请求参数缺失。
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public R<Void> handleMissingParameter(MissingServletRequestParameterException e, HttpServletRequest request) {
        log.warn("[缺少必填参数] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
            LogSanitizer.sanitize(e.getMessage()));
        return R.fail(GlobalErrorCode.BAD_REQUEST.getCode(), "缺少必填参数：" + e.getParameterName());
    }

    /**
     * 上传文件超出大小限制。
     *
     * <p>业务码用 {@link GlobalErrorCode#PAYLOAD_TOO_LARGE}（413）而非 400：Spring 7 对该异常的
     * {@code getStatusCode()} 即 {@code 413 Content Too Large}，两者对外口径一致，前端也才能据此做
     * 「文件过大」的专门提示；同时仍避免跌入 500 系统错误分支。</p>
     *
     * <p>响应文案只提示超限，不回显请求体/文件内容，也不暴露服务端具体阈值配置。</p>
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public R<Void> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException e, HttpServletRequest request) {
        log.warn("[上传超限] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
            LogSanitizer.sanitize(e.getMessage()));
        return R.fail(GlobalErrorCode.PAYLOAD_TOO_LARGE, "上传文件超出大小限制，请压缩后重试");
    }

    /**
     * 请求媒体类型不支持（{@code Content-Type} 与接口声明不符）。
     *
     * <p>此前该异常落到 {@code Exception.class} 兜底，返回 {@code code=500 / "系统内部错误"}：
     * 调用方按 500 重试而不会修正 Content-Type，监控也会把它算成服务端故障。按 415 返回，
     * 与 {@code CONTRACT.md} §3 码表一致；响应文案不回显客户端提供的媒体类型。</p>
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public R<Void> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        log.warn("[媒体类型不支持] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
            LogSanitizer.sanitize(String.valueOf(e.getContentType())));
        return R.fail(GlobalErrorCode.UNSUPPORTED_MEDIA_TYPE, "不支持的请求媒体类型，请检查 Content-Type");
    }

    /**
     * 请求方法不支持。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public R<Void> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return R.fail(GlobalErrorCode.METHOD_NOT_ALLOWED, "不支持的请求方法：" + e.getMethod());
    }

    /**
     * 接口不存在（无匹配的处理器）。
     *
     * <p>纯 JSON REST 服务下，替代 Spring Boot 默认返回的 HTML Whitelabel 错误页，
     * 保证 404 也走统一的 {@link R} 结构，前端可正常解析。
     * Spring Framework 对无处理器路径默认抛 {@code NoResourceFoundException}；
     * 本模块另注入 {@code spring.web.resources.add-mappings=false} 作为防御性配置，
     * <strong>不依赖</strong> {@code spring.mvc.throw-exception-if-no-handler-found}
     * （该属性未由本模块设置，勿依赖其改变 404 行为）。</p>
     *
     * <p><strong>陷阱警示</strong>：本方法返回的「业务 404」仍按全局约定包在 HTTP 200 里
     * （{@code R.code=404}）——健康探针不能只看状态码，需同时判 body
     * （{@code "success":false} / {@code "code":404} 即业务 404，非健康文档）。</p>
     */
    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public R<Void> handleNotFound(HttpServletRequest request) {
        log.warn("[接口不存在] {}", LogSanitizer.sanitize(request.getRequestURI()));
        return R.fail(GlobalErrorCode.NOT_FOUND.getCode(), "接口不存在");
    }

    /**
     * SSE 长连接异步超时：属预期内的连接回收（非业务异常），记一行 WARN 即可。
     *
     * <p>返回 void 不写响应体——连接已达超时被容器回收，响应 Content-Type 已是 {@code text/event-stream}，
     * 若返回 {@link R} 会因无转换器抛 {@code HttpMessageNotWritableException} 产生二次噪音。</p>
     */
    @ExceptionHandler(AsyncRequestTimeoutException.class)
    public void handleAsyncRequestTimeout(AsyncRequestTimeoutException e, HttpServletRequest request) {
        log.warn("[SSE 超时回收] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
                LogSanitizer.sanitize(e.getMessage()));
    }

    /**
     * 语义化状态异常：{@link ResponseStatusException} 及其子类（如 Spring 的
     * {@code InvalidApiVersionException}）。
     *
     * <p>此类异常自带 HTTP 状态语义。此前没有对应处理器，会落到 {@link #handleException} 的
     * {@code Exception} 兜底被打成 {@code code=500} 并记 ERROR——既与 {@code CONTRACT.md} 的码表
     * 不符（4xx 应返回对应业务码），也让客户端可以用一个错误请求反复刷服务端错误日志。</p>
     */
    @ExceptionHandler(ResponseStatusException.class)
    public R<Void> handleResponseStatusException(ResponseStatusException e, HttpServletRequest request) {
        return handleErrorResponse(e, request);
    }

    /**
     * 框架的 {@link ErrorResponseException} 族（如方法参数解析失败、版本协商失败）。
     *
     * @param e       语义化异常
     * @param request 当前请求
     * @return 统一响应
     */
    @ExceptionHandler(ErrorResponseException.class)
    public R<Void> handleErrorResponseException(ErrorResponseException e, HttpServletRequest request) {
        return handleErrorResponse(e, request);
    }

    /**
     * 按异常携带的 HTTP 状态映射为业务码：4xx 记 warn 并回传原因，5xx 记 error 且不泄漏内部细节。
     *
     * @param e       语义化状态异常（同时是 {@link Throwable}，日志可直接记录堆栈）
     * @param request 当前请求
     * @return 统一响应
     */
    private R<Void> handleErrorResponse(ErrorResponseException e, HttpServletRequest request) {
        HttpStatusCode status = e.getStatusCode();
        GlobalErrorCode code = toErrorCode(status);
        String uri = LogSanitizer.sanitize(request.getRequestURI());
        if (code == GlobalErrorCode.INTERNAL_ERROR) {
            // 5xx 视为服务端故障：完整堆栈进日志，对外只给通用文案，避免把内部原因透给客户端
            log.error("[系统异常] {} status={}", uri, status.value(), e);
            return R.fail(code);
        }
        String detail = detailOf(e);
        log.warn("[请求错误] {} status={} detail={}", uri, status.value(), LogSanitizer.sanitize(detail));
        return detail == null || detail.isBlank() ? R.fail(code) : R.fail(code, detail);
    }

    /**
     * 取异常携带的原因描述。
     *
     * @param e 语义化异常
     * @return 原因；未提供时为 {@code null}
     */
    @Nullable
    private static String detailOf(ErrorResponse e) {
        return e.getBody().getDetail();
    }

    /**
     * HTTP 状态码到业务码的映射。
     *
     * <p>未单列的状态按区间归类：5xx 归 {@link GlobalErrorCode#INTERNAL_ERROR}，其余 4xx 归
     * {@link GlobalErrorCode#BAD_REQUEST}（4xx 一定是请求方问题，不能报成系统故障）。</p>
     *
     * @param status HTTP 状态码
     * @return 对应业务码
     */
    private static GlobalErrorCode toErrorCode(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> GlobalErrorCode.BAD_REQUEST;
            case 401 -> GlobalErrorCode.UNAUTHORIZED;
            case 403 -> GlobalErrorCode.FORBIDDEN;
            case 404 -> GlobalErrorCode.NOT_FOUND;
            case 405 -> GlobalErrorCode.METHOD_NOT_ALLOWED;
            case 409 -> GlobalErrorCode.BUSINESS_ERROR;
            case 413 -> GlobalErrorCode.PAYLOAD_TOO_LARGE;
            case 415 -> GlobalErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case 429 -> GlobalErrorCode.TOO_MANY_REQUESTS;
            default -> status.is5xxServerError()
                ? GlobalErrorCode.INTERNAL_ERROR
                : GlobalErrorCode.BAD_REQUEST;
        };
    }

    /**
     * 兜底：未预期的系统异常。
     *
     * <p>框架（MyBatis、事务代理、异步执行器等）常把业务异常包装成自有异常类型后再抛出，
     * 例如 MyBatis 会把租户拦截器抛出的 {@link BusinessException} 包成
     * {@code MyBatisSystemException}。此处先沿 cause 链解包：若根因是 {@link BaseException}，
     * 仍按其业务码与提示返回，避免可预期的业务原因被降级为无从排查的「系统内部错误」。</p>
     */
    @ExceptionHandler(Exception.class)
    public R<Void> handleException(Exception e, HttpServletRequest request) {
        BaseException cause = findBaseException(e);
        if (cause != null) {
            log.warn("[业务异常-被包装] {} -> {}", LogSanitizer.sanitize(request.getRequestURI()),
                LogSanitizer.sanitize(cause.getMessage()), e);
            return R.fail(cause.getCode(), cause.getMessage());
        }
        log.error("[系统异常] {} ", LogSanitizer.sanitize(request.getRequestURI()), e);
        return R.fail(GlobalErrorCode.INTERNAL_ERROR);
    }

    /**
     * 沿 cause 链查找被包装的业务/框架异常。
     *
     * @param throwable 原始异常
     * @return 命中的 {@link BaseException}，未命中返回 {@code null}
     */
    @Nullable
    private static BaseException findBaseException(Throwable throwable) {
        Throwable current = throwable;
        // 上限 10 层，防御异常链自引用导致的死循环
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (current instanceof BaseException baseException) {
                return baseException;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return null;
    }

    private static String formatFieldError(FieldError error) {
        return error.getField() + " " + error.getDefaultMessage();
    }
}
