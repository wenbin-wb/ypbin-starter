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
package cn.ypbin.starter.crud.controller;

import cn.ypbin.starter.core.exception.BusinessException;
import cn.ypbin.starter.core.model.R;
import cn.ypbin.starter.crud.model.PageQuery;
import cn.ypbin.starter.crud.model.PageResult;
import cn.ypbin.starter.crud.service.BaseService;
import cn.ypbin.starter.crud.support.CrudReflectSupport;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.Serializable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 标准 CRUD 控制器抽象类。
 *
 * <p>本类面向「接口形态稳定、业务逻辑较轻」的资源，提供 get/list/page/save/update/delete/
 * deleteBatch/updateStatus 八个标准端点。复杂业务、非标准端点或需要精细编排鉴权的控制器，
 * 直接声明普通 Controller 即可，请求上下文读取用 {@code WebRequestUtils}，响应包装直接使用
 * {@link R} 静态工厂。</p>
 *
 * <p>为规避 Over-Posting（过度提交）风险，接口层严格区分三类模型：</p>
 * <ul>
 *     <li>{@code REQ} —— 接收前端提交的请求参数，只暴露允许写入的字段；</li>
 *     <li>{@code RESP} —— 返回给前端的视图，可隐藏敏感字段；</li>
 *     <li>{@code T} —— 数据库实体，永不直接暴露给前端。</li>
 * </ul>
 *
 * <p>REQ/RESP 与实体的转换默认用 {@link BeanUtils} 按同名字段拷贝（简单场景零成本）。
 * 需要精细控制时覆盖 {@link #toEntity} / {@link #toResp}；若某实体无需区分模型，REQ/RESP
 * 可直接指定为实体类型 T。</p>
 *
 * <p>查询参数类型由泛型 {@code Q} 指定（{@link PageQuery} 或其携带过滤字段的子类），
 * 覆盖 {@link #buildQueryWrapper(PageQuery)} 返回查询条件即可按业务字段过滤。</p>
 *
 * <p><b>权限校验：</b>覆盖 {@link #permissionPrefix()} 返回权限前缀（如 {@code "system:user"}），
 * 六个标准端点（get/list/page/save/update/delete）及新增端点（deleteBatch/updateStatus）即
 * 自动按 {@code 前缀:list/add/edit/delete} 校验权限——一次声明、全端点覆盖，避免逐个端点挂注解时漏挂越权。
 * deleteBatch 与 delete 共用 {@code delete} 动作；updateStatus 与 update/edit 共用 {@code edit} 动作。
 * 默认不校验（仅受全局登录拦截）；也可继续用 {@code @Override} + {@code @SaCheckPermission} 精细控制。</p>
 *
 * @param <T>    数据库实体类型
 * @param <ID>   主键类型
 * @param <REQ>  请求参数类型
 * @param <RESP> 响应视图类型
 * @param <Q>    分页查询参数类型（{@link PageQuery} 或其子类）
 * @author wenbin
 * @since 2026-08-01
 */
public abstract class CrudController<T, ID extends Serializable, REQ, RESP, Q extends PageQuery> {

    /** Sa-Token 权限校验入口，反射调用以避免 crud 模块强依赖 security/sa-token */
    private static final String STP_UTIL_CLASS = "cn.dev33.satoken.stp.StpUtil";

    /** 权限动作：查询详情/列表/分页归为 list（读），写操作各自区分 */
    private static final String ACTION_LIST = "list";
    private static final String ACTION_ADD = "add";
    private static final String ACTION_EDIT = "edit";
    private static final String ACTION_DELETE = "delete";

    /** 批量删除单批上限：防止一次请求清空整表（与 {@link BatchDeleteBody} 的 {@code @Size} 同源） */
    static final int BATCH_DELETE_MAX_SIZE = 200;

    private static final Logger log = LoggerFactory.getLogger(CrudController.class);

    /** Sa-Token 方法解析结果缓存（类名 → 方法，未引入时为空）。 */
    private static final Map<String, Optional<Method>> STP_METHOD_CACHE = new ConcurrentHashMap<>();

    /**
     * 提供业务服务实例。
     *
     * @return 业务服务
     */
    protected abstract BaseService<T> getBaseService();

    @GetMapping("/{id}")
    public R<RESP> get(@PathVariable ID id) {
        checkPermission(ACTION_LIST);
        checkOwnership(id, "get");
        return R.ok(toResp(getBaseService().getById(id)));
    }

    @GetMapping("/list")
    public R<List<RESP>> list() {
        checkPermission(ACTION_LIST);
        return R.ok(getBaseService().list().stream().map(this::toResp).toList());
    }

    @GetMapping
    public R<PageResult<RESP>> page(@Valid Q query) {
        checkPermission(ACTION_LIST);
        PageResult<T> source = getBaseService().page(query, buildQueryWrapper(query));
        PageResult<RESP> view = PageResult.of(
            source.getItems().stream().map(this::toResp).toList(),
            source.getTotal(), source.getPage(), source.getPageSize());
        return R.ok(view);
    }

    @PostMapping
    public R<Void> save(@Valid @RequestBody REQ req) {
        checkPermission(ACTION_ADD);
        T entity = toEntity(req);
        beforeSave(req, entity);
        // 写操作必须看结果：失败时不能返回 R.ok() 让调用方以为已保存
        if (!getBaseService().save(entity)) {
            throw new BusinessException("保存失败，请稍后重试");
        }
        afterSave(req, entity);
        return R.ok();
    }

    @PutMapping("/{id}")
    public R<Void> update(@PathVariable ID id, @Valid @RequestBody REQ req) {
        checkPermission(ACTION_EDIT);
        checkOwnership(id, ACTION_EDIT);
        T entity = toEntity(req);
        beforeUpdate(id, req, entity);
        // 影响行数为 0：id 不存在、已被删除，或（启用租户/数据权限时）目标行不属于当前用户——
        // 一律按「资源不存在或无权操作」处理，不能返回成功掩盖越权/无效写入
        if (!getBaseService().updateById(entity)) {
            throw new BusinessException("资源不存在或无权操作：" + id);
        }
        afterUpdate(id, req, entity);
        return R.ok();
    }

    /**
     * 按 id 操作前的归属校验扩展点。
     *
     * <p><b>默认空实现，必须由业务按需覆盖</b>：仅靠 {@link #permissionPrefix()} 只能校验「有没有
     * 某类权限」，不能校验「这条数据是不是我的」。未覆盖本方法时，任何持有 {@code :edit}/{@code :delete}
     * 权限的调用方都能按 id 改动他人数据；启用多租户/数据权限时这类越权会被插件兜住，单租户场景则不会。</p>
     *
     * <p>典型实现：按 id 查出记录并比对当前用户/部门，不匹配时抛 {@code BusinessException}（或
     * {@code AccessDeniedException}），失败即中止本次操作。</p>
     *
     * @param id     目标数据 ID
     * @param action 动作（get / edit / delete）
     */
    protected void checkOwnership(ID id, String action) {
        // 默认不校验：保持向后兼容；受保护资源请覆盖本方法或依赖租户/数据权限插件
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable ID id) {
        checkPermission(ACTION_DELETE);
        checkOwnership(id, ACTION_DELETE);
        beforeDelete(id);
        if (!getBaseService().removeById(id)) {
            throw new BusinessException("资源不存在或无权操作：" + id);
        }
        afterDelete(id);
        return R.ok();
    }

    /**
     * 权限码前缀。返回非空即为六个标准端点自动挂权限校验：
     * {@code 前缀:list}（get/list/page）、{@code 前缀:add}（save）、{@code 前缀:edit}（update）、
     * {@code 前缀:delete}（delete）。例如返回 {@code "system:user"} 则分页需 {@code system:user:list}。
     *
     * <p><b>安全默认值意图：</b>默认返回 {@code null}（不校验，仅受全局登录拦截约束），保持向后兼容与
     * 「非受保护资源」场景可用；但对后台受保护资源，只需覆盖本方法返回前缀，即可让全部端点一次性获得
     * 细粒度权限校验，避免逐个 {@code @Override} 端点挂 {@code @SaCheckPermission} 时漏挂导致的越权风险。</p>
     *
     * <p>仍可继续用「{@code @Override} 端点 + {@code @SaCheckPermission} + {@code super.xxx()}」做更精细控制，
     * 两者可共存；本机制依赖 Sa-Token，未引入 security/sa-token 时自动跳过（不报错）。</p>
     *
     * @return 权限码前缀；{@code null} 或空表示不自动校验
     */
    @Nullable
    protected String permissionPrefix() {
        return null;
    }

    /**
     * 按权限前缀 + 动作自动校验权限。前缀为空或 Sa-Token 不在类路径时静默跳过。
     *
     * @param action 动作（list/add/edit/delete）
     */
    protected void checkPermission(String action) {
        String prefix = permissionPrefix();
        if (prefix == null || prefix.isBlank()) {
            return;
        }
        Optional<Method> resolved = resolveStpCheckPermission();
        if (resolved.isEmpty()) {
            // 未引入 sa-token：不做权限校验（仅受全局登录拦截约束）
            return;
        }
        try {
            resolved.get().invoke(null, prefix + ":" + action);
        } catch (InvocationTargetException e) {
            // Sa-Token 抛出的鉴权异常（无权限）需向上传播，交全局异常处理器转 403
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException(cause);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 解析并缓存 Sa-Token 的 {@code checkPermission(String)} 方法。
     *
     * <p>每请求 {@code Class.forName} + {@code getMethod} 纯属浪费，故按类名缓存。缓存必须区分两种情况：
     * <b>类不存在</b>（未引入 sa-token，合法跳过）与<b>类存在但方法不在</b>（版本不兼容，权限校验会整体
     * 失效）——后者曾被静默吞掉，sa-token 换签名后所有 CRUD 端点直接放开且无任何日志。</p>
     *
     * @return 方法；未引入 sa-token 时为空
     */
    static Optional<Method> resolveStpCheckPermission() {
        return STP_METHOD_CACHE.computeIfAbsent(STP_UTIL_CLASS, className -> {
            try {
                return Optional.of(Class.forName(className).getMethod("checkPermission", String.class));
            } catch (ClassNotFoundException e) {
                return Optional.empty();
            } catch (NoSuchMethodException e) {
                log.error("[ypbin-starter] 检测到 Sa-Token 但缺少 checkPermission(String)，CRUD 权限校验无法执行", e);
                throw new IllegalStateException("Sa-Token 版本不兼容：缺少 checkPermission(String) 方法", e);
            }
        });
    }

    /**
     * 构建分页查询条件。默认返回 {@code null}（无业务过滤），子类覆盖以按业务字段过滤。
     *
     * @param query 分页查询参数（含业务过滤字段）
     * @return 查询条件，{@code null} 表示无条件
     */
    @Nullable
    protected Wrapper<T> buildQueryWrapper(Q query) {
        return null;
    }

    /**
     * 保存前置钩子。默认空实现，子类覆盖以插入密码加密、字段查重等逻辑。
     *
     * @param req    请求参数
     * @param entity 待保存实体
     */
    protected void beforeSave(REQ req, T entity) {
    }

    /**
     * 保存后置钩子。默认空实现。
     *
     * @param req    请求参数
     * @param entity 已保存实体
     */
    protected void afterSave(REQ req, T entity) {
    }

    /**
     * 更新前置钩子。默认空实现。
     *
     * @param id     主键
     * @param req    请求参数
     * @param entity 待更新实体
     */
    protected void beforeUpdate(ID id, REQ req, T entity) {
        CrudReflectSupport.writeId(entity, id);
    }

    /**
     * 更新后置钩子。默认空实现。
     *
     * @param id     主键
     * @param req    请求参数
     * @param entity 已更新实体
     */
    protected void afterUpdate(ID id, REQ req, T entity) {
    }

    /**
     * 删除前置钩子。默认空实现。
     *
     * @param id 主键
     */
    protected void beforeDelete(ID id) {
    }

    /**
     * 删除后置钩子。默认空实现。
     *
     * @param id 主键
     */
    protected void afterDelete(ID id) {
    }

    /**
     * 请求参数转数据库实体。默认按同名字段拷贝，子类可覆盖以定制转换。
     *
     * @param req 请求参数
     * @return 数据库实体
     */
    @SuppressWarnings("unchecked")
    protected T toEntity(@Nullable REQ req) {
        if (req == null) {
            // 不静默返回 null：入参由 @RequestBody 保证非空，为空即编程错误，显式失败更易定位
            throw new IllegalArgumentException("req 不可为 null；如需支持空请求体，请覆写本方法");
        }
        Class<T> entityType = CrudReflectSupport.resolveTypeArg(getClass(), CrudController.class, 0);
        if (entityType.isInstance(req)) {
            return (T) req;
        }
        T entity = CrudReflectSupport.instantiate(entityType);
        BeanUtils.copyProperties(req, entity);
        return entity;
    }

    /**
     * 数据库实体转响应视图。默认按同名字段拷贝，子类可覆盖以定制转换。
     *
     * @param entity 数据库实体
     * @return 响应视图
     */
    @SuppressWarnings("unchecked")
    @Nullable
    protected RESP toResp(@Nullable T entity) {
        if (entity == null) {
            // 查无此记录时透传 null，由调用方决定如何呈现（R.ok(null)）
            return null;
        }
        Class<RESP> respType = CrudReflectSupport.resolveTypeArg(getClass(), CrudController.class, 3);
        if (respType.isInstance(entity)) {
            return (RESP) entity;
        }
        RESP resp = CrudReflectSupport.instantiate(respType);
        BeanUtils.copyProperties(entity, resp);
        return resp;
    }

    /**
     * 批量删除端点。
     *
     * <p>单批最多 {@value #BATCH_DELETE_MAX_SIZE} 条（由 {@link BatchDeleteBody} 上的
     * {@code @Size} 校验），超过即校验失败；逐 ID 复用 {@link #checkOwnership} 归属校验。</p>
     *
     * @param body 批量删除请求体
     */
    @SuppressWarnings("unchecked")
    @DeleteMapping("/batch")
    public R<Void> deleteBatch(@Valid @RequestBody BatchDeleteBody body) {
        checkPermission(ACTION_DELETE);
        List<Long> ids = body.getIds();
        for (Long id : ids) {
            checkOwnership((ID) id, ACTION_DELETE);
        }
        beforeBatchDelete(ids);
        if (!getBaseService().removeByIds(ids)) {
            throw new BusinessException("批量删除失败，请稍后重试");
        }
        afterBatchDelete(ids);
        return R.ok();
    }

    /**
     * 状态切换端点。
     *
     * <p>使用 {@link Wrappers} 构造按主键列的更新条件，仅更新 {@code status} 字段，
     * 避免整实体覆写带来的 Over-Posting 风险。</p>
     *
     * @param id   实体主键
     * @param body 状态更新请求体
     */
    @PatchMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable ID id, @Valid @RequestBody StatusUpdateBody body) {
        checkPermission(ACTION_EDIT);
        checkOwnership(id, ACTION_EDIT);
        Integer status = body.getStatus();
        if (status == null) {
            // 非 Web 容器直调（无 @Valid 兜底）时的防御：缺失状态值显式失败而非写 null
            throw new BusinessException("状态值不能为空");
        }
        beforeStatusChange(id, status);
        boolean updated = getBaseService().update(
            Wrappers.<T>update().set("status", status).eq("id", id));
        if (!updated) {
            throw new BusinessException("资源不存在或无权操作：" + id);
        }
        afterStatusChange(id, status);
        return R.ok();
    }

    /**
     * 批量删除前钩子。默认空实现，子类覆盖以插入前置校验逻辑。
     *
     * @param ids 待删除的 ID 列表
     */
    protected void beforeBatchDelete(List<Long> ids) {
        // 默认不校验，按需覆盖
    }

    /**
     * 批量删除后置钩子。默认空实现。
     *
     * @param ids 已删除的 ID 列表
     */
    protected void afterBatchDelete(List<Long> ids) {
        // 默认不处理
    }

    /**
     * 状态变更前置钩子。默认空实现。
     *
     * @param id     实体 ID
     * @param status 新状态值
     */
    protected void beforeStatusChange(ID id, Integer status) {
        // 默认不处理
    }

    /**
     * 状态变更后置钩子。默认空实现。
     *
     * @param id     实体 ID
     * @param status 新状态值
     */
    protected void afterStatusChange(ID id, Integer status) {
        // 默认不处理
    }

    /**
     * 批量删除请求体。
     *
     * @param ids 待删除的 ID 列表（单批最多 {@value #BATCH_DELETE_MAX_SIZE} 条）
     */
    public static class BatchDeleteBody {

        /** 待删除 ID 列表；@NotEmpty 确保非空，@Size(max=200) 限制单批上限 */
        @NotEmpty
        @Size(max = BATCH_DELETE_MAX_SIZE, message = "单次批量删除不得超过 " + BATCH_DELETE_MAX_SIZE + " 条")
        private List<Long> ids = new ArrayList<>();

        public List<Long> getIds() {
            return ids;
        }

        public void setIds(List<Long> ids) {
            this.ids = ids;
        }
    }

    /**
     * 状态更新请求体。
     *
     * @param status 新状态值（如 {@link cn.ypbin.starter.data.core.EntityStatus#ENABLED} 的 {@code code}）
     */
    public static class StatusUpdateBody {

        /** 新状态值；@NotNull 确保请求体必须携带该字段 */
        @NotNull
        @Nullable
        private Integer status;

        @Nullable
        public Integer getStatus() {
            return status;
        }

        public void setStatus(@Nullable Integer status) {
            this.status = status;
        }
    }
}
