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
import cn.ypbin.starter.crud.model.BatchDeleteBody;
import cn.ypbin.starter.crud.model.PageQuery;
import cn.ypbin.starter.crud.model.StatusUpdateBody;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.io.Serializable;
import java.util.List;

/**
 * 批量删除 / 状态切换端点的逻辑支撑，保持 {@link CrudController} 极薄。
 *
 * @author wenbin
 * @since 2026-12-22
 */
final class CrudBatchControllerSupport {

    private static final String ACTION_EDIT = "edit";
    private static final String ACTION_DELETE = "delete";

    private CrudBatchControllerSupport() {
    }

    @SuppressWarnings("unchecked")
    static <T, ID extends Serializable, REQ, RESP, Q extends PageQuery> void deleteBatch(
            CrudController<T, ID, REQ, RESP, Q> controller, BatchDeleteBody body) {
        controller.checkPermission(ACTION_DELETE);
        List<Long> ids = body.getIds();
        for (Long id : ids) {
            controller.checkOwnership((ID) id, ACTION_DELETE);
        }
        controller.beforeBatchDelete(ids);
        if (!controller.getBaseService().removeByIds(ids)) {
            throw new BusinessException("批量删除失败，请稍后重试");
        }
        controller.afterBatchDelete(ids);
    }

    static <T, ID extends Serializable, REQ, RESP, Q extends PageQuery> void updateStatus(
            CrudController<T, ID, REQ, RESP, Q> controller, ID id, StatusUpdateBody body) {
        controller.checkPermission(ACTION_EDIT);
        controller.checkOwnership(id, ACTION_EDIT);
        Integer status = body.getStatus();
        if (status == null) {
            // 非 Web 容器直调（无 @Valid 兜底）时的防御：缺失状态值显式失败而非写 null
            throw new BusinessException("状态值不能为空");
        }
        controller.beforeStatusChange(id, status);
        boolean updated = controller.getBaseService().update(
            Wrappers.<T>update().set("status", status).eq("id", id));
        if (!updated) {
            throw new BusinessException("资源不存在或无权操作：" + id);
        }
        controller.afterStatusChange(id, status);
    }
}
