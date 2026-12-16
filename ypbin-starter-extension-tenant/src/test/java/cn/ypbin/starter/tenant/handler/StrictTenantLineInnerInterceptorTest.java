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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cn.ypbin.starter.core.exception.BusinessException;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import java.util.List;
import java.util.Map;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.ExistsExpression;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.update.Update;
import org.junit.jupiter.api.Test;

/**
 * {@link StrictTenantLineInnerInterceptor} 的 SQL 改写断言。
 *
 * <p>重点覆盖 MyBatis-Plus 父类未处理的场景：{@code UPDATE}/{@code DELETE} 的 WHERE 子查询
 * 是否会追加租户条件。</p>
 *
 * @author wenbin
 * @since 2026-11-06
 */
class StrictTenantLineInnerInterceptorTest {

    private static final String TENANT_COLUMN = "tenant_id";

    private final ExposedInterceptor interceptor = new ExposedInterceptor(new StubTenantLineHandler());

    @Test
    void updateShouldAppendTenantConditionInsideWhereSubSelect() throws Exception {
        Update update = (Update) CCJSqlParserUtil.parse(
            "UPDATE sys_order SET status = 1 WHERE user_id IN (SELECT id FROM sys_user WHERE status = 1)");

        interceptor.rewriteUpdate(update);

        AndExpression outer = (AndExpression) update.getWhere();
        assertThat(outer.getRightExpression()).hasToString(TENANT_COLUMN + " = 1");
        // 子查询内部同样要追加租户条件，否则会按其它租户的数据决定改哪些行
        assertThat(subSelectWhere(outer.getLeftExpression()).toString()).isEqualToIgnoringWhitespace("status = 1 AND tenant_id = 1");
    }

    @Test
    void deleteShouldAppendTenantConditionInsideWhereSubSelect() throws Exception {
        Delete delete = (Delete) CCJSqlParserUtil.parse(
            "DELETE FROM sys_order WHERE user_id IN (SELECT id FROM sys_user WHERE status = 1)");

        interceptor.rewriteDelete(delete);

        AndExpression outer = (AndExpression) delete.getWhere();
        assertThat(outer.getRightExpression()).hasToString(TENANT_COLUMN + " = 1");
        assertThat(subSelectWhere(outer.getLeftExpression()).toString()).isEqualToIgnoringWhitespace("status = 1 AND tenant_id = 1");
    }

    @Test
    void deleteShouldAppendTenantConditionInsideExistsSubSelect() throws Exception {
        Delete delete = (Delete) CCJSqlParserUtil.parse(
            "DELETE FROM sys_order WHERE EXISTS (SELECT 1 FROM sys_user WHERE status = 1)");

        interceptor.rewriteDelete(delete);

        AndExpression outer = (AndExpression) delete.getWhere();
        assertThat(subSelectWhere(outer.getLeftExpression()).toString()).isEqualToIgnoringWhitespace("status = 1 AND tenant_id = 1");
    }

    @Test
    void updateShouldRejectExplicitTenantColumnAssignment() throws Exception {
        Update update = (Update) CCJSqlParserUtil.parse(
            "UPDATE sys_order SET tenant_id = 2 WHERE id = 1");

        assertThatThrownBy(() -> interceptor.rewriteUpdate(update))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("禁止通过 UPDATE 修改租户列");
    }

    // ---------- ON DUPLICATE KEY UPDATE / INSERT ... SET：与 UPDATE 等价的租户列改写路径 ----------

    @Test
    void insertOnDuplicateKeyUpdateShouldRejectTenantColumnAssignment() throws Exception {
        // 冲突时把已存在的行迁到租户 2：VALUES 里的租户值等于上下文（能过 VALUES 校验），
        // 真正的改写发生在 ON DUPLICATE KEY UPDATE 子句，必须在这里 fail-closed
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id, amount) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE tenant_id = 2");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, new TenantEntity(1L)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("禁止通过 INSERT ... ON DUPLICATE KEY UPDATE 修改租户列");
    }

    @Test
    void insertOnDuplicateKeyUpdateWithOtherColumnsShouldBeRewritten() throws Exception {
        // 子句不涉及租户列时保持既有行为：认作合法语句，正常走后续 VALUES 校验
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id, amount) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE amount = 99");

        interceptor.rewriteInsert(insert, new TenantEntity(1L));

        assertThat(insert.toString()).containsIgnoringCase("ON DUPLICATE KEY UPDATE amount = 99");
    }

    @Test
    void insertSetSyntaxShouldRejectTenantColumnAssignment() throws Exception {
        // INSERT ... SET 是 MySQL 的另一写法，租户列赋值同样不允许
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order SET id = 1, tenant_id = 2, amount = 10");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, null))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("禁止通过 INSERT ... SET 修改租户列");
    }

    @Test
    void ignoredTableShouldStillAllowTenantColumnInUpsert() throws Exception {
        // @TenantIgnore / ignoreTable 是合法的跨租户通道，upsert 校验不得把这条路一起堵死
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id, amount) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE tenant_id = 2");

        new ExposedInterceptor(new StubTenantLineHandler(true)).rewriteInsert(insert, new TenantEntity(1L));

        assertThat(insert.toString()).containsIgnoringCase("ON DUPLICATE KEY UPDATE tenant_id = 2");
    }

    // ---------- INSERT：显式租户列与上下文的一致性 ----------

    @Test
    void insertWithDeclaredTenantMatchingContextShouldKeepSingleTenantColumn() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (1, 1)");

        interceptor.rewriteInsert(insert, null);

        // 相等 ⇒ 不追加（追加会变成同名列，数据库直接拒绝）
        assertThat(insert.toString()).isEqualToIgnoringWhitespace(
            "INSERT INTO sys_order (id, tenant_id) VALUES (1, 1)");
    }

    @Test
    void insertWithDeclaredTenantDifferentFromContextShouldBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (1, 2)");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, null))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("与当前租户上下文 1 不一致");
    }

    @Test
    void insertWithoutDeclaredTenantShouldAppendTenantColumn() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse("INSERT INTO sys_order (id) VALUES (1)");

        interceptor.rewriteInsert(insert, null);

        assertThat(insert.getColumns()).extracting(Column::getColumnName).contains("tenant_id");
        assertThat(insert.toString()).isEqualToIgnoringWhitespace(
            "INSERT INTO sys_order (id, tenant_id) VALUES (1, 1)");
    }

    @Test
    void insertFromEntityWithMatchingTenantShouldNotBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        interceptor.rewriteInsert(insert, new TenantEntity(1L));

        assertThat(insert.getColumns()).extracting(Column::getColumnName)
            .containsExactly("id", "tenant_id");
    }

    @Test
    void insertFromEntityWithDifferentTenantShouldBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, new TenantEntity(2L)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("不一致或无法校验");
    }

    @Test
    void insertInsideIgnoredContextShouldKeepDeclaredTenant() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (1, 2)");
        ExposedInterceptor ignoring = new ExposedInterceptor(new StubTenantLineHandler(true));

        ignoring.rewriteInsert(insert, null);

        assertThat(insert.getColumns()).extracting(Column::getColumnName)
            .containsExactly("id", "tenant_id");
    }

    @Test
    void insertShouldBeRejectedWhenContextTenantMissing() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (1, 1)");
        ExposedInterceptor noContext = new ExposedInterceptor(new StubTenantLineHandler(false, null));

        assertThatThrownBy(() -> noContext.rewriteInsert(insert, null))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("（无法校验）");
    }

    @Test
    void insertSelectShouldBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) SELECT id, 1 FROM sys_order");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, null))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void multiRowInsertShouldBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (1, 1), (2, 1)");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, null))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void paramMapWrappedEntityShouldBeAccepted() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        interceptor.rewriteInsert(insert, Map.of("et", new TenantEntity(1L)));

        assertThat(insert.getColumns()).extracting(Column::getColumnName)
            .containsExactly("id", "tenant_id");
    }

    @Test
    void paramMapParam1EntityShouldBeAccepted() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        interceptor.rewriteInsert(insert, Map.of("param1", new TenantEntity(1L)));

        assertThat(insert.getColumns()).extracting(Column::getColumnName)
            .containsExactly("id", "tenant_id");
    }

    @Test
    void paramMapWithoutEntityShouldBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, Map.of("other", 1)))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void entityWithoutTenantGetterShouldBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, new Object()))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void entityWithNonNumericTenantShouldBeRejected() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        assertThatThrownBy(() -> interceptor.rewriteInsert(insert, new StringTenantEntity()))
            .isInstanceOf(BusinessException.class);
    }

    // ---------- 上游把 obj 恒传 null：参数对象必须从 beforePrepare 作用域取得（issue #181） ----------

    @Test
    void parameterObjectFromPrepareScopeShouldBeUsedWhenParentPassesNull() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        // 复现上游真实调用形态：processInsert 的 obj 恒为 null，实体只在 beforePrepare 阶段可见
        StrictTenantLineInnerInterceptor.executeWithParameterObject(new TenantEntity(1L),
            () -> interceptor.rewriteInsert(insert, null));

        assertThat(insert.getColumns()).extracting(Column::getColumnName)
            .containsExactly("id", "tenant_id");
    }

    @Test
    void parameterObjectFromPrepareScopeIsCheckedAgainstContext() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        assertThatThrownBy(() -> StrictTenantLineInnerInterceptor.executeWithParameterObject(
            new TenantEntity(2L), () -> interceptor.rewriteInsert(insert, null)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("不一致或无法校验");
    }

    @Test
    void prepareScopeIsClearedAfterRewrite() throws Exception {
        Insert insert = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");

        StrictTenantLineInnerInterceptor.executeWithParameterObject(new TenantEntity(1L),
            () -> interceptor.rewriteInsert(insert, null));

        // 作用域退出后必须清理，否则同线程后续语句会读到上一条语句的实体（线程池下串租户）
        Insert next = (Insert) CCJSqlParserUtil.parse(
            "INSERT INTO sys_order (id, tenant_id) VALUES (?, ?)");
        assertThatThrownBy(() -> interceptor.rewriteInsert(next, null))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("（无法校验）");
    }

    private static Expression subSelectWhere(Expression expression) {
        Expression right = expression instanceof InExpression inExpression
            ? inExpression.getRightExpression()
            : ((ExistsExpression) expression).getRightExpression();
        Select select = (Select) right;
        PlainSelect plainSelect = select instanceof ParenthesedSelect parenthesedSelect
            ? parenthesedSelect.getPlainSelect()
            : (PlainSelect) select;
        return plainSelect.getWhere();
    }

    /**
     * 暴露父类 protected 的改写入口，便于直接对解析后的语句做断言。
     */
    private static final class ExposedInterceptor extends StrictTenantLineInnerInterceptor {

        private ExposedInterceptor(TenantLineHandler tenantLineHandler) {
            super(tenantLineHandler);
        }

        private void rewriteUpdate(Update update) {
            processUpdate(update, 0, update.toString(), null);
        }

        private void rewriteDelete(Delete delete) {
            processDelete(delete, 0, delete.toString(), null);
        }

        private void rewriteInsert(Insert insert, Object parameterObject) {
            processInsert(insert, 0, insert.toString(), parameterObject);
        }
    }

    /** 模拟 MyBatis-Plus 由实体生成的 INSERT 参数对象（读取 {@code getTenantId()}）。 */
    private static final class TenantEntity {

        private final Long tenantId;

        private TenantEntity(Long tenantId) {
            this.tenantId = tenantId;
        }

        public Long getTenantId() {
            return tenantId;
        }
    }

    /** 租户值非数值：无法与上下文比较，应按 fail-closed 拒绝。 */
    private static final class StringTenantEntity {

        public String getTenantId() {
            return "1";
        }
    }

    private static final class StubTenantLineHandler implements TenantLineHandler {

        private final boolean ignoreTable;

        private final Expression tenantId;

        private StubTenantLineHandler() {
            this(false);
        }

        private StubTenantLineHandler(boolean ignoreTable) {
            this(ignoreTable, new LongValue(1));
        }

        private StubTenantLineHandler(boolean ignoreTable, Expression tenantId) {
            this.ignoreTable = ignoreTable;
            this.tenantId = tenantId;
        }

        @Override
        public Expression getTenantId() {
            return tenantId;
        }

        @Override
        public String getTenantIdColumn() {
            return TENANT_COLUMN;
        }

        @Override
        public boolean ignoreTable(String tableName) {
            return ignoreTable;
        }

        @Override
        public boolean ignoreInsert(List<Column> columns, String tenantIdColumn) {
            // 与生产实现一致：未显式携带租户列时由插件追加
            return false;
        }
    }
}
