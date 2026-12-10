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
package cn.ypbin.starter.storage.strategy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 文件移动动作（可替换的接缝）。
 *
 * <p>策略默认用 {@link StandardCopyOption#ATOMIC_MOVE} 把临时文件挪到最终路径；当临时目录与目标目录
 * 位于不同文件系统时，JDK 会抛 {@link java.nio.file.AtomicMoveNotSupportedException}，策略据此回退到
 * 「复制 + 改名」。</p>
 *
 * <p>抽出这个函数式接口只是为了让「跨卷」这一分支可被确定性地测试：单元测试无法把 {@code @TempDir}
 * 变成两个文件系统，注入一个必然抛异常的移动器是唯一不依赖环境（Docker 里有没有第二个挂载点）的
 * 验证方式。生产装配始终使用 {@link #ATOMIC}。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
@FunctionalInterface
interface FileMover {

    /** 生产实现：原子移动；不支持时抛 {@link java.nio.file.AtomicMoveNotSupportedException} 交给调用方回退。 */
    FileMover ATOMIC = (source, target) -> Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);

    /**
     * 把 {@code source} 移动到 {@code target}（覆盖已存在的目标）。
     *
     * @param source 源文件
     * @param target 目标文件
     * @throws IOException 移动失败或当前文件系统不支持原子移动
     */
    void move(Path source, Path target) throws IOException;
}
