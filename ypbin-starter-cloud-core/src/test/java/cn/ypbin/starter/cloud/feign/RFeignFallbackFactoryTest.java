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
package cn.ypbin.starter.cloud.feign;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.cloud.exception.FeignRemoteException;
import cn.ypbin.starter.cloud.feign.fallback.FeignFallbackException;
import cn.ypbin.starter.cloud.feign.fallback.RFeignFallbackFactory;
import cn.ypbin.starter.core.exception.GlobalErrorCode;
import cn.ypbin.starter.core.model.R;
import org.junit.jupiter.api.Test;

/**
 * {@link RFeignFallbackFactory} 单元测试。
 *
 * @author wenbin
 * @since 2026-07-31
 */
class RFeignFallbackFactoryTest {

    @Test
    void shouldNotLeakInternalExceptionMessage() {
        DemoClient client = new DemoFallbackFactory().create(new IllegalStateException("远程超时"));

        R<String> result = client.get();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getCode()).isEqualTo(GlobalErrorCode.INTERNAL_ERROR.getCode());
        // 底层异常文案可能含主机/端口/类名等内部细节，不得回传调用方
        assertThat(result.getMessage()).isEqualTo("远程服务暂不可用，请稍后重试");
    }

    @Test
    void shouldUseExplicitDefaultMessageWhenProvided() {
        DemoClient client = new DemoFallbackFactory().create(
            new IllegalStateException("connect timed out: 10.0.0.5:8080"));

        R<String> result = client.getWithMessage();

        assertThat(result.getMessage()).isEqualTo("用户服务暂不可用，请稍后重试");
    }

    @Test
    void shouldKeepCustomFallbackCode() {
        DemoClient client = new DemoFallbackFactory().create(new FeignFallbackException(409, "库存不足"));

        R<String> result = client.get();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getCode()).isEqualTo(409);
        assertThat(result.getMessage()).isEqualTo("库存不足");
    }

    @Test
    void shouldPassThroughDownstreamBusinessError() {
        // 下游明确返回了业务错误：降级不能把它替换成「远程服务暂不可用」，
        // 否则「库存不足」「无权限」这类提示到调用方就丢了
        DemoClient client = new DemoFallbackFactory().create(
            new FeignRemoteException(409, "库存不足", 500, "StockClient#deduct"));

        R<String> result = client.get();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getCode()).isEqualTo(409);
        assertThat(result.getMessage()).isEqualTo("库存不足");
    }

    @Test
    void shouldPassThroughDownstreamErrorEvenWhenDefaultMessageProvided() {
        // 显式兜底文案只用于「调用失败」，不得覆盖下游已给出的业务文案
        DemoClient client = new DemoFallbackFactory().create(
            new FeignRemoteException(403, "无权限访问该资源", 403, "StockClient#deduct"));

        R<String> result = client.getWithMessage();

        assertThat(result.getCode()).isEqualTo(403);
        assertThat(result.getMessage()).isEqualTo("无权限访问该资源");
    }

    private interface DemoClient {
        R<String> get();

        R<String> getWithMessage();
    }

    private static class DemoFallbackFactory extends RFeignFallbackFactory<DemoClient> {

        @Override
        public DemoClient create(Throwable cause) {
            return new DemoClient() {
                @Override
                public R<String> get() {
                    return fail(cause);
                }

                @Override
                public R<String> getWithMessage() {
                    return fail(cause, "用户服务暂不可用，请稍后重试");
                }
            };
        }
    }
}
