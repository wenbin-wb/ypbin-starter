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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cn.ypbin.starter.core.exception.BusinessException;
import cn.ypbin.starter.datapermission.core.DataPermissionContext;
import cn.ypbin.starter.datapermission.handler.DataScopeMultiHandler;
import org.apache.ibatis.mapping.SqlCommandType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link StrictDataPermissionInterceptor} 的改写断言。
 *
 * <p>覆盖上游 {@code DataPermissionInterceptor} 未处理的写路径：{@code INSERT ... SELECT} 的
 * 读取来源必须带数据范围条件，{@code UPDATE}/{@code DELETE} 带 JOIN 必须 fail-closed 拒绝。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class StrictDataPermissionInterceptorTest {

    private static final String SCOPE_SQL = "dept_id IN (1,2)";

    private final StrictDataPermissionInterceptor interceptor =
        new StrictDataPermissionInterceptor(new DataScopeMultiHandler((statementId, tableName) -> SCOPE_SQL));

    @AfterEach
    void clearContext() {
        while (DataPermissionContext.isActive()) {
            DataPermissionContext.exit();
        }
    }

    @Test
    @DisplayName("INSERT ... SELECT 的源查询追加数据范围条件")
    void insertSelectShouldBeScoped() {
        DataPermissionContext.enter();
        String sql = "INSERT INTO sys_order (id, user_id) SELECT id, user_id FROM sys_order_archive";

        String rewritten = interceptor.supplement(sql, SqlCommandType.INSERT, "com.demo.OrderMapper.archive");

        assertThat(rewritten).contains("dept_id IN");
        assertThat(rewritten).contains("sys_order_archive");
        assertThat(rewritten).contains("INSERT INTO sys_order");
    }

    @Test
    @DisplayName("INSERT ... VALUES 里的标量子查询追加数据范围条件")
    void insertValuesSubSelectShouldBeScoped() {
        DataPermissionContext.enter();
        String sql = "INSERT INTO sys_order (id, user_id) VALUES (1, (SELECT owner_id FROM sys_order_archive))";

        String rewritten = interceptor.supplement(sql, SqlCommandType.INSERT, "com.demo.OrderMapper.copyOne");

        assertThat(rewritten).contains("dept_id IN");
    }

    @Test
    @DisplayName("纯字面量 VALUES 插入不改写：没有读取来源")
    void insertLiteralValuesShouldStayUntouched() {
        DataPermissionContext.enter();
        String sql = "INSERT INTO sys_order (id, user_id) VALUES (1, 2)";

        assertThat(interceptor.supplement(sql, SqlCommandType.INSERT, "com.demo.OrderMapper.insert"))
            .isEqualTo(sql);
    }

    @Test
    @DisplayName("数据权限未激活时不解析、不改写")
    void inactiveContextShouldStayUntouched() {
        String sql = "INSERT INTO sys_order (id, user_id) SELECT id, user_id FROM sys_order_archive";

        assertThat(interceptor.supplement(sql, SqlCommandType.INSERT, "com.demo.OrderMapper.archive"))
            .isEqualTo(sql);
    }

    @Test
    @DisplayName("UPDATE 带 JOIN 时 fail-closed 拒绝")
    void updateWithJoinShouldBeRejected() {
        DataPermissionContext.enter();
        String sql = "UPDATE sys_order o JOIN sys_order_archive a ON o.id = a.id SET o.status = 1 WHERE a.status = 0";

        assertThatThrownBy(() -> interceptor.supplement(sql, SqlCommandType.UPDATE, "com.demo.OrderMapper.bulk"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("JOIN")
            .hasMessageContaining("com.demo.OrderMapper.bulk");
    }

    @Test
    @DisplayName("DELETE 带 JOIN 时 fail-closed 拒绝")
    void deleteWithJoinShouldBeRejected() {
        DataPermissionContext.enter();
        String sql = "DELETE o FROM sys_order o JOIN sys_order_archive a ON o.id = a.id";

        assertThatThrownBy(() -> interceptor.supplement(sql, SqlCommandType.DELETE, "com.demo.OrderMapper.purge"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("JOIN");
    }

    @Test
    @DisplayName("DELETE ... USING 时 fail-closed 拒绝")
    void deleteWithUsingShouldBeRejected() {
        DataPermissionContext.enter();
        String sql = "DELETE FROM sys_order USING sys_order_archive WHERE sys_order.id = sys_order_archive.id";

        assertThatThrownBy(() -> interceptor.supplement(sql, SqlCommandType.DELETE, "com.demo.OrderMapper.purge"))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("USING");
    }

    @Test
    @DisplayName("无 JOIN 的 UPDATE 原样返回，改写交由父类")
    void updateWithoutJoinShouldStayUntouched() {
        DataPermissionContext.enter();
        String sql = "UPDATE sys_order SET status = 1 WHERE id = 1";

        assertThat(interceptor.supplement(sql, SqlCommandType.UPDATE, "com.demo.OrderMapper.update"))
            .isEqualTo(sql);
    }

    @Test
    @DisplayName("SELECT 不在本类补全范围")
    void selectShouldStayUntouched() {
        DataPermissionContext.enter();
        String sql = "SELECT id FROM sys_order";

        assertThat(interceptor.supplement(sql, SqlCommandType.SELECT, "com.demo.OrderMapper.list"))
            .isEqualTo(sql);
    }
}
