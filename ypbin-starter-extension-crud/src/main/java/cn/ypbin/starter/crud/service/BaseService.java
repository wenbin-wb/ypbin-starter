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
package cn.ypbin.starter.crud.service;

import cn.ypbin.starter.crud.model.PageQuery;
import cn.ypbin.starter.crud.model.PageResult;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.spring.service.IService;
import org.jspecify.annotations.Nullable;

/**
 * 通用业务服务契约。
 *
 * <p>继承 MyBatis-Plus 的 {@link IService} 复用其成熟的增删改查方法（save / updateById /
 * removeById / getById / list 等），仅额外定义与框架 {@link PageResult} 对接的分页方法，
 * 避免重复声明造成的方法签名冲突。业务服务接口继承本接口即可。</p>
 *
 * @param <T> 实体类型
 * @author wenbin
 * @since 2026-07-30
 */
public interface BaseService<T> extends IService<T> {

    /**
     * 分页查询（无业务过滤）。
     *
     * @param query 分页参数
     * @return 分页结果
     */
    PageResult<T> page(PageQuery query);

    /**
     * 分页查询（带业务过滤条件）。
     *
     * @param query   分页参数
     * @param wrapper 查询条件，为 {@code null} 时等价于无条件分页
     * @return 分页结果
     */
    PageResult<T> page(PageQuery query, @Nullable Wrapper<T> wrapper);

    /**
     * 唯一性校验模板方法：若指定列存在重复值则抛出异常。
     *
     * <p>典型场景：新增用户时校验用户名唯一性；更新用户时排除当前用户自身。</p>
     *
     * @param column   要校验的列，使用 Lambda 表达式写法（如 {@code User::getName}）
     * @param value    待校验的值
     * @param excludeId 排除的 ID（更新场景），为 {@code null} 时不过滤
     * @param message  唯一性校验失败的异常消息
     * @throws cn.ypbin.starter.core.exception.BusinessException 当发现重复值时抛出
     */
    default void checkUnique(SFunction<T, ?> column, Object value, @Nullable Long excludeId, String message) {
        throw new UnsupportedOperationException("请在 BaseServiceImpl 子类中实现 checkUnique");
    }
}
