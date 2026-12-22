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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.ypbin.starter.crud.model.BatchDeleteBody;
import cn.ypbin.starter.crud.model.PageQuery;
import cn.ypbin.starter.crud.model.StatusUpdateBody;
import cn.ypbin.starter.crud.service.BaseService;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * CrudController 批量删除与状态切换端点测试。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class CrudControllerBatchAndStatusTest {

    static class Demo {
        private Long id;
        private String name;
        private Integer status;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getStatus() { return status; }
        public void setStatus(Integer status) { this.status = status; }
    }

    @RestController
    @RequestMapping("/batch-demos")
    static class BatchController extends CrudController<Demo, Long, Demo, Demo, PageQuery> {
        private final BaseService<Demo> service;

        BatchController(BaseService<Demo> service) {
            this.service = service;
        }

        @Override
        protected BaseService<Demo> getBaseService() {
            return service;
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void deleteBatchShouldRemoveAll() throws Exception {
        BaseService<Demo> service = mock(BaseService.class);
        when(service.removeByIds(anyCollection())).thenReturn(true);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new BatchController(service)).build();

        mockMvc.perform(delete("/batch-demos/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":[1,2,3]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));

        verify(service).removeByIds(anyCollection());
    }

    @SuppressWarnings("unchecked")
    @Test
    void deleteBatchShouldFailWhenRemoveByIdsFails() {
        BaseService<Demo> service = mock(BaseService.class);
        when(service.removeByIds(anyCollection())).thenReturn(false);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new BatchController(service)).build();

        assertThatThrownBy(() ->
            mockMvc.perform(delete("/batch-demos/batch")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"ids\":[1,2,3]}")))
            .isInstanceOf(ServletException.class)
            .hasMessageContaining("批量删除失败");
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateStatusShouldSucceed() throws Exception {
        BaseService<Demo> service = mock(BaseService.class);
        when(service.update(any())).thenReturn(true);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new BatchController(service)).build();

        mockMvc.perform(patch("/batch-demos/1/status")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":0}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));

        verify(service).update(any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateStatusShouldFailWhenUpdateFails() {
        BaseService<Demo> service = mock(BaseService.class);
        when(service.update(any())).thenReturn(false);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new BatchController(service)).build();

        assertThatThrownBy(() ->
            mockMvc.perform(patch("/batch-demos/1/status")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":0}")))
            .isInstanceOf(ServletException.class)
            .hasMessageContaining("资源不存在或无权操作");
    }

    @Test
    void deleteBatchBodyShouldRejectTooManyIds() throws Exception {
        // 201 个 ID 应超过 @Size(max = 200) 校验
        @SuppressWarnings("unchecked")
        BaseService<Demo> service = mock(BaseService.class);
        MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new BatchController(service))
            .setControllerAdvice()
            .build();

        StringBuilder idsJson = new StringBuilder("[");
        for (int i = 1; i <= 201; i++) {
            idsJson.append(i);
            if (i < 201) idsJson.append(",");
        }
        idsJson.append("]");

        // 超过 200 条时，@Valid 应拦截请求（400 Bad Request 或抛出 BindException）
        // standalone MockMvc 未设置全局异常处理时返回 400
        mockMvc.perform(delete("/batch-demos/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\":" + idsJson + "}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void batchDeleteBodyDtoShouldWork() {
        BatchDeleteBody body = new BatchDeleteBody();
        body.setIds(java.util.List.of(1L, 2L));
        assertThat(body.getIds()).containsExactly(1L, 2L);
    }

    @Test
    void statusUpdateBodyDtoShouldWork() {
        StatusUpdateBody body = new StatusUpdateBody();
        body.setStatus(1);
        assertThat(body.getStatus()).isEqualTo(1);
    }
}
