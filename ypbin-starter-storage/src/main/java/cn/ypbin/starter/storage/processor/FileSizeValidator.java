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
package cn.ypbin.starter.storage.processor;

import cn.ypbin.starter.storage.exception.StorageException;
import cn.ypbin.starter.storage.model.UploadContext;

/**
 * 文件大小校验处理器。
 *
 * <p>当配置了最大字节数且能得知文件大小时，超限抛出 {@link StorageException} 中断上传。
 * 优先级高于生成类处理器，确保校验先行。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class FileSizeValidator implements FileProcessor {

    private final long maxFileSize;

    public FileSizeValidator(long maxFileSize) {
        this.maxFileSize = maxFileSize;
    }

    @Override
    public boolean support(UploadContext context) {
        // 只要配置了上限就参与：大小已知时直接校验，未知时用限流流兜底
        return maxFileSize > 0;
    }

    @Override
    public void process(UploadContext context) {
        long declaredSize = context.getSize();
        if (declaredSize > maxFileSize) {
            throw new StorageException(
                "文件大小 " + declaredSize + " 字节超过上限 " + maxFileSize + " 字节");
        }
        // 无论声明大小是否已知，一律用限流流兜底：调用方伪造较小的 size/Content-Length 时，
        // 仍会在实际读取超过上限处中断，防绕过限制写满磁盘
        if (context.getInputStream() != null) {
            context.setInputStream(new BoundedInputStream(context.getInputStream(), maxFileSize));
        }
    }

    @Override
    public int getOrder() {
        // 校验先于生成执行
        return 10;
    }
}
