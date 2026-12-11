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
package cn.ypbin.starter.tenant.handler;

import cn.ypbin.starter.core.exception.BusinessException;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.statement.update.UpdateSet;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.jspecify.annotations.Nullable;

/**
 * 拒绝显式改写租户列的 UPDATE 的租户行拦截器。
 *
 * <p>MyBatis-Plus 的 {@link TenantLineInnerInterceptor} 只在 WHERE 上追加当前租户条件，
 * 不会拒绝 {@code UPDATE ... SET tenant_id = ?}：当前租户的行仍可被整体迁移到另一个租户。
 * 本类在父类改写前检查 SET 子句，命中租户列即抛 {@link BusinessException}（fail-closed）。
 * 合法的跨租户迁移必须显式使用 {@code @TenantIgnore} / {@code TenantContext.executeIgnore}。</p>
 *
 * <p><b>INSERT 侧的同义路径（本次修复起）：</b>MySQL 的 {@code INSERT ... ON DUPLICATE KEY UPDATE}
 * 与 {@code INSERT ... SET} 都带赋值子句，冲突时同样能把已有行改到另一租户——它们在语法上属于
 * INSERT，走的是 {@link #processInsert} 而非 {@link #processUpdate}，因此不受上面的 SET 校验约束，
 * 构成一条与 {@code UPDATE SET tenant_id} 等价的绕过路径。本类对这两种子句的租户列一律拒绝
 * （{@link #rejectTenantColumnAssignment(List, String, String)}），{@code ignoreTable} 命中时照旧放行。</p>
 *
 * <p><b>INSERT 侧（4.4.1 起）：</b>{@link DefaultTenantLineHandler#ignoreInsert(List, String)} 恒返回
 * {@code false}，插件总会再追加一次租户列——因此<strong>显式携带租户列的 INSERT 若与上下文不一致，
 * 数据库会因「同名列重复」直接拒绝</strong>。这条 fail-closed 能挡住「请求体绑定 {@code tenantId}
 * 写入任意租户」，但也会误伤「显式值本就等于上下文」的正常写入（4.4.0 的兼容性问题：宿主实体
 * 在 INSERT 前置了 {@code setTenantId(当前租户)}，升级后全部写入失败）。</p>
 *
 * <p>本类在父类改写前先行校验：显式租户列存在时，值必须可判定且<strong>等于当前上下文租户</strong>
 * ——相等则跳过追加（保持原 SQL，行为与 4.3.x 一致），不等或无法判定则抛 {@link BusinessException}
 * 并给出修复指引。跨租户写入仍走 {@code @TenantIgnore}/{@code TenantContext.executeIgnore}
 * （{@code ignoreTable} 命中时本校验不介入，显式值原样保留）。</p>
 *
 * <p><b>WHERE 子查询（4.4.1 起补，MyBatis-Plus 3.5.19 起由上游覆盖）：</b>{@code 3.5.18.1} 下
 * MyBatis-Plus 只在 SELECT 的 {@code PlainSelect} 里处理 WHERE 子查询，{@code UPDATE}/{@code DELETE}
 * 的 WHERE 会被直接交给租户条件拼接——{@code ... WHERE id IN (SELECT id FROM other_table)} 里的
 * 子查询不追加租户条件，等于让当前租户按其它租户的数据决定改/删哪些行（越权读 + 跨租户命中）。
 * {@code 3.5.19} 的上游 {@code TenantLineInnerInterceptor#processUpdate/processDelete} 已内置
 * {@code processSelectExpression} 处理这两种语句的 WHERE 子查询，<strong>本类不再重复处理</strong>
 * ——重复处理会让子查询 WHERE 变成 {@code ... AND tenant_id = 1 AND tenant_id = 1}（语义不变但
 * SQL 冗余，且断言会与上游行为冲突）。</p>
 *
 * <p><b>INSERT 参数对象（4.4.1 起）：</b>{@code TenantLineInnerInterceptor#beforePrepare} 调用
 * {@code parserMulti(sql, null)}（字节码 {@code aconst_null}），因此所有 {@code processXxx} 收到的
 * {@code obj} 形参<strong>运行时恒为 {@code null}</strong>，无法据此读取实体上的显式租户值。
 * 本类在 {@link #beforePrepare} 里把 {@code BoundSql#getParameterObject()} 存入 {@code ThreadLocal}
 * 供 {@link #processInsert} 取用，并在 {@code finally} 中清理，避免线程复用污染。</p>
 *
 * @author wenbin
 * @since 2026-11-06
 */
public class StrictTenantLineInnerInterceptor extends TenantLineInnerInterceptor {

    /**
     * 当前 SQL 的参数对象：由 {@link #beforePrepare} 写入，仅在本次 prepared 阶段内可见。
     *
     * <p>上游把 {@code processXxx} 的 {@code obj} 恒传 {@code null}，这是读取「实体显式租户值」的唯一来源。</p>
     */
    private static final ThreadLocal<@Nullable Object> CURRENT_PARAMETER_OBJECT = new ThreadLocal<>();

    public StrictTenantLineInnerInterceptor(TenantLineHandler tenantLineHandler) {
        super(tenantLineHandler);
    }

    /**
     * 在父类改写 SQL 前捕获本次语句的参数对象，供 {@link #processInsert} 读取显式租户值。
     *
     * @param statementHandler   语句处理器（提供 {@link BoundSql}）
     * @param connection         数据库连接
     * @param transactionTimeout 事务超时（父类约定）
     */
    @Override
    public void beforePrepare(StatementHandler statementHandler, Connection connection, Integer transactionTimeout) {
        BoundSql boundSql = statementHandler.getBoundSql();
        executeWithParameterObject(boundSql == null ? null : boundSql.getParameterObject(),
            () -> super.beforePrepare(statementHandler, connection, transactionTimeout));
    }

    /**
     * 在给定参数对象的作用域内执行改写动作，结束后无条件清理 {@link #CURRENT_PARAMETER_OBJECT}。
     *
     * <p>包级可见：生产路径由 {@link #beforePrepare} 调用，测试用它复现「上游把 {@code obj}
     * 传成 {@code null}」的真实调用形态。</p>
     *
     * @param parameterObject 本次语句的参数对象
     * @param action          改写动作
     */
    static void executeWithParameterObject(@Nullable Object parameterObject, Runnable action) {
        CURRENT_PARAMETER_OBJECT.set(parameterObject);
        try {
            action.run();
        } finally {
            CURRENT_PARAMETER_OBJECT.remove();
        }
    }

    /**
     * INSERT 的租户列校验（见类注释）：显式值与上下文一致时跳过追加，不一致或无法判定即拒绝。
     *
     * @param insert 待改写语句
     * @param index  语句序号（父类约定）
     * @param sql    原始 SQL
     * @param obj    参数对象（上游恒传 {@code null}，因此回退到 {@link #CURRENT_PARAMETER_OBJECT}）
     */
    @Override
    protected void processInsert(Insert insert, int index, String sql, Object obj) {
        TenantLineHandler handler = getTenantLineHandler();
        if (handler.ignoreTable(insert.getTable().getName())) {
            // 忽略上下文/忽略表：不追加、不改写，显式租户值原样保留（跨租户写入的合法通道）
            super.processInsert(insert, index, sql, obj);
            return;
        }
        String tenantColumn = handler.getTenantIdColumn();
        // ON DUPLICATE KEY UPDATE / INSERT ... SET 的赋值子句与 UPDATE 的 SET 同义，都能改写已有行的租户列：
        // 冲突时 ON DUPLICATE KEY UPDATE tenant_id = ? 会把该行整体迁到另一租户，而本类此前只在
        // processUpdate 校验 SET，INSERT 语句走的是 processInsert，等于留下一条与 UPDATE 等价的绕过路径。
        // 两者一律 fail-closed，跨租户迁移仍走 @TenantIgnore / TenantContext.executeIgnore。
        rejectTenantColumnAssignment(insert.getDuplicateUpdateSets(), tenantColumn, "INSERT ... ON DUPLICATE KEY UPDATE");
        rejectTenantColumnAssignment(insert.getSetUpdateSets(), tenantColumn, "INSERT ... SET");
        int tenantIndex = indexOfColumn(insert.getColumns(), tenantColumn);
        if (tenantIndex < 0) {
            // 未显式携带租户列：交给父类追加，保持原有行为
            super.processInsert(insert, index, sql, obj);
            return;
        }

        Long contextTenant = currentTenant(handler);
        Long declaredTenant = declaredTenant(insert, tenantIndex, parameterObject(obj));
        if (contextTenant == null || declaredTenant == null || !contextTenant.equals(declaredTenant)) {
            throw new BusinessException("INSERT 显式携带的 " + tenantColumn + "=" + describe(declaredTenant)
                + " 与当前租户上下文 " + describe(contextTenant) + " 不一致或无法校验，已拒绝执行；"
                + "跨租户写入请使用 TenantContext.executeWithTenant / executeIgnore 包裹，"
                + "或移除实体上的显式租户值，交由租户插件按上下文写入");
        }
        // 显式值与上下文一致：保持原 SQL（父类若再追加会因同名列重复被数据库拒绝）
    }

    @Override
    protected void processUpdate(Update update, int index, String sql, Object obj) {
        TenantLineHandler handler = getTenantLineHandler();
        if (!handler.ignoreTable(update.getTable().getName())) {
            rejectTenantColumnAssignment(update.getUpdateSets(), handler.getTenantIdColumn(), "UPDATE");
        }
        // WHERE 子查询由父类 3.5.19 起的 processSelectExpression 处理，此处不再重复追加（否则条件重复）
        super.processUpdate(update, index, sql, obj);
    }

    /**
     * 拒绝任何直接给租户列赋值的 SET 子句（fail-closed）。
     *
     * <p>覆盖三种语法形态，语义完全一致：{@code UPDATE ... SET tenant_id = ?}、MySQL 的
     * {@code INSERT ... ON DUPLICATE KEY UPDATE tenant_id = ?}、{@code INSERT ... SET tenant_id = ?}。
     * 后两者此前只走 {@link #processInsert}，不受「禁止 UPDATE 修改租户列」约束，冲突时会静默改写
     * 已有行的租户归属，是 UPDATE 那条规则的等价绕过。</p>
     *
     * <p>不做「值等于当前租户就放行」的判定：与 {@code UPDATE} 侧口径保持一致（那里同样拒绝
     * {@code SET tenant_id = 当前租户}），避免两处安全默认值分叉。</p>
     *
     * @param updateSets   语句的赋值子句，可为 {@code null}（语法没有该子句）
     * @param tenantColumn 租户列名
     * @param syntax       出现该子句的语法名称，仅用于错误提示
     */
    private static void rejectTenantColumnAssignment(@Nullable List<UpdateSet> updateSets, String tenantColumn,
            String syntax) {
        if (updateSets == null) {
            return;
        }
        for (UpdateSet updateSet : updateSets) {
            if (updateSet.getColumns() == null) {
                continue;
            }
            for (Column column : updateSet.getColumns()) {
                if (tenantColumn.equalsIgnoreCase(column.getColumnName())) {
                    throw new BusinessException("禁止通过 " + syntax + " 修改租户列 " + tenantColumn
                        + "；跨租户迁移请显式使用 @TenantIgnore 或 TenantContext.executeIgnore");
                }
            }
        }
    }

    /**
     * 取本次语句的实际参数对象：优先用 MyBatis 传入的形参，为空时回退到 {@link #beforePrepare} 捕获值。
     *
     * @param obj 父类传入的参数对象（上游恒为 {@code null}）
     * @return 参数对象；两者都取不到时为 {@code null}
     */
    private static @Nullable Object parameterObject(@Nullable Object obj) {
        return obj != null ? obj : CURRENT_PARAMETER_OBJECT.get();
    }

    private static int indexOfColumn(@Nullable List<Column> columns, String tenantColumn) {
        if (columns == null) {
            return -1;
        }
        for (int index = 0; index < columns.size(); index++) {
            if (tenantColumn.equalsIgnoreCase(columns.get(index).getColumnName())) {
                return index;
            }
        }
        return -1;
    }

    /**
     * 当前上下文租户（与 {@link DefaultTenantLineHandler#getTenantId()} 同源，含 fail-on-missing-tenant 拒绝）。
     *
     * @param handler 租户处理器
     * @return 租户 ID；无法确定时为 {@code null}
     */
    private static @Nullable Long currentTenant(TenantLineHandler handler) {
        Expression tenant = handler.getTenantId();
        return tenant instanceof LongValue longValue ? longValue.getValue() : null;
    }

    /**
     * 读取 INSERT 语句里显式租户列的值。
     *
     * <p>只接受单行 VALUES：字面量直接取值；占位符（MyBatis-Plus 由实体生成）则从参数对象上读
     * {@code tenantId}。多行 VALUES / INSERT..SELECT 无法用单个参数对象核对，返回 {@code null}
     * 由调用方按 fail-closed 拒绝。</p>
     *
     * @param insert         待改写语句
     * @param tenantIndex    租户列在列清单中的下标
     * @param parameterObject MyBatis 参数对象
     * @return 显式租户值；无法判定时为 {@code null}
     */
    private static @Nullable Long declaredTenant(Insert insert, int tenantIndex, @Nullable Object parameterObject) {
        // 注意：Insert#getValues() 在 INSERT..SELECT 上会直接把 Select 强转为 Values 并抛 ClassCastException，
        // 故先在 Select 上判定形态
        Values values = insert.getSelect() instanceof Values candidate ? candidate : null;
        if (values == null) {
            // INSERT ... SELECT：值来自子查询，无法静态核对
            return null;
        }
        Optional<List<Expression>> singleRow = singleRow(values);
        if (singleRow.isEmpty() || tenantIndex >= singleRow.get().size()) {
            return null;
        }
        Expression value = singleRow.get().get(tenantIndex);
        if (value instanceof LongValue longValue) {
            return longValue.getValue();
        }
        return entityTenantId(parameterObject);
    }

    /**
     * 取单行 VALUES 的表达式列表；多行或空列表（无法核对）返回 {@link Optional#empty()}。
     *
     * <p>返回 {@code Optional} 而不是 {@code null}：本仓规范禁止集合返回值出现 {@code null}。</p>
     *
     * @param values VALUES 子句
     * @return 单行表达式列表；无法判定时为空
     */
    private static Optional<List<Expression>> singleRow(Values values) {
        List<Expression> expressions = values.getExpressions();
        if (expressions == null || expressions.isEmpty()) {
            return Optional.empty();
        }
        if (expressions.size() == 1 && expressions.get(0) instanceof ParenthesedExpressionList<?> row) {
            return Optional.of(List.copyOf(row));
        }
        for (Expression expression : expressions) {
            if (expression instanceof ParenthesedExpressionList<?>) {
                // 多行 VALUES：每行一个括号列表，无法用单个实体对象核对
                return Optional.empty();
            }
        }
        return Optional.of(List.copyOf(expressions));
    }

    /**
     * 从 MyBatis 参数对象（实体本身或其 ParamMap 包装）读取 {@code tenantId}。
     *
     * @param parameterObject 参数对象
     * @return 实体上的租户 ID；读不到时为 {@code null}
     */
    private static @Nullable Long entityTenantId(@Nullable Object parameterObject) {
        Object candidate = parameterObject;
        if (candidate instanceof Map<?, ?> map) {
            candidate = map.containsKey("et") ? map.get("et") : map.get("param1");
        }
        if (candidate == null) {
            return null;
        }
        try {
            Method getter = candidate.getClass().getMethod("getTenantId");
            Object value = getter.invoke(candidate);
            return value instanceof Number number ? number.longValue() : null;
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    private static String describe(@Nullable Long tenantId) {
        return tenantId == null ? "（无法校验）" : tenantId.toString();
    }
}
