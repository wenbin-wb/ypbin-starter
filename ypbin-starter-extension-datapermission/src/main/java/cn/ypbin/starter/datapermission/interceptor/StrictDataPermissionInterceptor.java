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
package cn.ypbin.starter.datapermission.interceptor;

import cn.ypbin.starter.core.exception.BusinessException;
import cn.ypbin.starter.datapermission.core.DataPermissionContext;
import com.baomidou.mybatisplus.core.plugins.InterceptorIgnoreHelper;
import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.handler.DataPermissionHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.update.Update;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 补全 MyBatis-Plus {@link DataPermissionInterceptor} 未覆盖写路径的数据权限拦截器。
 *
 * <p><b>为什么需要子类：</b>上游 {@code beforePrepare}（3.5.19 实测字节码）只对
 * {@link SqlCommandType#UPDATE} / {@link SqlCommandType#DELETE} 调 {@code parserMulti}，
 * {@link SqlCommandType#INSERT} 直接返回——{@code INSERT INTO target SELECT * FROM secret_table}
 * 的 SELECT 子句因此<strong>完全绕过数据权限</strong>，攻击者可把越权数据搬进自己可读的表。
 * 上游把 WHERE 子查询与 WITH 项补齐后，{@code UPDATE}/{@code DELETE} 的 JOIN 分支仍无人处理
 * （{@code UPDATE a JOIN secret b ON ...} 的 ON 可随意引用其它表数据）。</p>
 *
 * <p><b>本类的处理策略：</b></p>
 * <ol>
 *   <li>{@code INSERT ... SELECT}：对 SELECT 主体调用父类 {@code processSelect}，按业务方
 *       {@code DataScopeHandler} 追加数据范围条件；{@code INSERT ... VALUES ((SELECT ...))}
 *       的标量子查询同样处理。</li>
 *   <li>{@code UPDATE}/{@code DELETE} 带 {@code JOIN}：<strong>fail-closed 拒绝</strong>。
 *       JOIN 的 ON 表达式可把「本表行」与「无权表行」关联后再改/删，仅给主表追加条件不足以
 *       挡住越权读，而逐个 JOIN 表改写 ON 会改变业务 SQL 语义；报错要求业务改写为子查询形式，
 *       比静默越权可接受。</li>
 * </ol>
 *
 * <p><b>生效范围：</b>仅在 {@link DataPermissionContext#isActive()}（{@code @DataPermission}
 * 方法作用域内）且 Mapper 方法未被 {@link InterceptorIgnoreHelper} 忽略时介入；不激活时不解析
 * SQL，避免给所有写语句增加解析开销。</p>
 *
 * <p><b>与上游的关系：</b>本类只做「补全」，不改父类既有改写路径；上游若在后续版本处理 INSERT
 * 与 JOIN，可整体删除本类并把自动配置换回 {@link DataPermissionInterceptor}。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public class StrictDataPermissionInterceptor extends DataPermissionInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StrictDataPermissionInterceptor.class);

    public StrictDataPermissionInterceptor(DataPermissionHandler dataPermissionHandler) {
        super(dataPermissionHandler);
    }

    @Override
    public void beforePrepare(StatementHandler statementHandler, Connection connection, Integer transactionTimeout) {
        PluginUtils.MPStatementHandler handler = PluginUtils.mpStatementHandler(statementHandler);
        MappedStatement mappedStatement = handler.mappedStatement();
        SqlCommandType commandType = mappedStatement.getSqlCommandType();
        if (needsSupplement(commandType)
            && !InterceptorIgnoreHelper.willIgnoreDataPermission(mappedStatement.getId())
            && DataPermissionContext.isActive()) {
            PluginUtils.MPBoundSql boundSql = handler.mPBoundSql();
            String sql = boundSql.sql();
            String rewritten = supplement(sql, commandType, mappedStatement.getId());
            if (!sql.equals(rewritten)) {
                boundSql.sql(rewritten);
            }
        }
        super.beforePrepare(statementHandler, connection, transactionTimeout);
    }

    /**
     * 补全 INSERT 的读取侧条件，并对带 JOIN 的 UPDATE/DELETE fail-closed 拒绝。
     *
     * <p>包级可见：生产路径由 {@link #beforePrepare} 调用，测试直接用它验证改写结果，
     * 无需构造真实 {@link StatementHandler}。</p>
     *
     * @param sql         原始 SQL
     * @param commandType 语句类型
     * @param statementId Mapper 方法全限定名（作为数据范围规则的 whereSegment）
     * @return 改写后的 SQL；无需改写或无法解析时原样返回
     */
    String supplement(String sql, SqlCommandType commandType, String statementId) {
        if (!DataPermissionContext.isActive()) {
            // 未激活（非 @DataPermission 作用域）：不改写、不解析
            return sql;
        }
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (JSQLParserException e) {
            // 解析失败不在此处改语义：父类同样要解析，异常会在同一语句上暴露，避免双重报错掩盖根因
            log.error("[ypbin-starter] 数据权限补全解析失败，交由父类处理: statementId={}, sql={}", statementId, sql, e);
            return sql;
        }
        return switch (commandType) {
            case INSERT -> rewriteInsert(statement, statementId, sql);
            case UPDATE -> rejectUpdateJoin(statement, statementId, sql);
            case DELETE -> rejectDeleteJoin(statement, statementId, sql);
            default -> sql;
        };
    }

    /**
     * 判断语句类型是否需要本类补全（SELECT 由父类完整处理，无需重复解析）。
     *
     * @param commandType 语句类型
     * @return 是否需要补全
     */
    private static boolean needsSupplement(SqlCommandType commandType) {
        return commandType == SqlCommandType.INSERT
            || commandType == SqlCommandType.UPDATE
            || commandType == SqlCommandType.DELETE;
    }

    /**
     * 对 {@code INSERT ... SELECT} 与 {@code INSERT ... VALUES ((SELECT ...))} 的数据来源追加数据范围条件。
     *
     * @param statement   解析后的语句
     * @param statementId Mapper 方法全限定名
     * @param sql         原始 SQL（作为 whereSegment 上下文）
     * @return 改写后的 SQL；非 INSERT 或无可改写子查询时原样返回
     */
    private String rewriteInsert(Statement statement, String statementId, String sql) {
        if (!(statement instanceof Insert insert)) {
            return sql;
        }
        List<Select> sources = insertedSources(insert);
        if (sources.isEmpty()) {
            // 纯 VALUES 字面量插入：没有读取来源，无越权读面
            return sql;
        }
        for (Select source : sources) {
            processSelect(source, 0, sql, statementId);
        }
        return insert.toString();
    }

    /**
     * 收集 INSERT 的读取来源：{@code INSERT ... SELECT} 的 SELECT 主体与 VALUES 中的标量子查询。
     *
     * @param insert 待分析语句
     * @return 需要追加数据范围条件的 SELECT 列表（无则为空集合）
     */
    private static List<Select> insertedSources(Insert insert) {
        List<Select> sources = new ArrayList<>();
        if (insert.getSelect() instanceof Select select && !(select instanceof Values)) {
            sources.add(select);
            return sources;
        }
        if (insert.getSelect() instanceof Values values && values.getExpressions() != null) {
            for (Expression expression : values.getExpressions()) {
                if (expression instanceof ParenthesedSelect parenthesedSelect) {
                    sources.add(parenthesedSelect);
                } else if (expression instanceof ParenthesedExpressionList<?> row) {
                    for (Object item : row) {
                        if (item instanceof Select nested) {
                            sources.add(nested);
                        }
                    }
                }
            }
        }
        return sources;
    }

    /**
     * UPDATE 带 JOIN 时拒绝执行：JOIN 的 ON 可把无权表的数据关联进来，只给主表加条件挡不住。
     *
     * <p>JSqlParser 把 MySQL 的 {@code UPDATE a JOIN b ON ...} 解析进 {@code getStartJoins()}
     * （{@code getJoins()} 为 {@code null}），两处都要判定。</p>
     *
     * @param statement   解析后的语句
     * @param statementId Mapper 方法全限定名
     * @param sql         原始 SQL
     * @return 无 JOIN 时原样返回 SQL
     */
    private static String rejectUpdateJoin(Statement statement, String statementId, String sql) {
        if (!(statement instanceof Update update)) {
            return sql;
        }
        if (hasItems(update.getJoins()) || hasItems(update.getStartJoins())) {
            throw joinRejected("UPDATE", statementId);
        }
        return sql;
    }

    /**
     * DELETE 带 JOIN / USING 或多目标删除时拒绝执行。
     *
     * <p>多目标删除（{@code DELETE a, b FROM ...}）同样可能跨表读取无权数据，一并 fail-closed。</p>
     *
     * @param statement   解析后的语句
     * @param statementId Mapper 方法全限定名
     * @param sql         原始 SQL
     * @return 单表 DELETE 时原样返回 SQL
     */
    private static String rejectDeleteJoin(Statement statement, String statementId, String sql) {
        if (!(statement instanceof Delete delete)) {
            return sql;
        }
        // getUsingList() 在 JSqlParser 5.x 已废弃（官方注释：由 getUsingFromItemList 取代），
        // 两者读的是同一份 usingFromItemList；改用新 API 避免废弃调用。
        if (hasItems(delete.getJoins()) || hasItems(delete.getUsingFromItemList())
            || hasItems(delete.getTables())) {
            throw joinRejected("DELETE", statementId);
        }
        return sql;
    }

    /**
     * 集合是否非空（JSqlParser 未命中时返回 {@code null}）。
     *
     * @param items 待判定集合
     * @return 是否包含元素
     */
    private static boolean hasItems(@Nullable List<?> items) {
        return items != null && !items.isEmpty();
    }

    /**
     * 构造 JOIN 场景的拒绝异常。
     *
     * @param command     语句类型（用于报错文案）
     * @param statementId Mapper 方法全限定名
     * @return 拒绝异常
     */
    private static BusinessException joinRejected(String command, String statementId) {
        return new BusinessException(command + " 语句包含 JOIN / USING / 多目标删除，数据权限无法在不改变业务语义的前提下"
            + "逐表改写（JOIN 的 ON 可关联到无权表的数据），已拒绝执行：statementId=" + statementId
            + "；请改写为子查询形式（如 " + command + " t WHERE t.id IN (SELECT id FROM ...)），"
            + "或确认该操作无需数据权限时用 InterceptorIgnoreHelper 显式忽略");
    }
}
