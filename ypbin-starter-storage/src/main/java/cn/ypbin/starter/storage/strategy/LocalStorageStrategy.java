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

import cn.ypbin.starter.storage.autoconfigure.StorageProperties.LocalConfig;
import cn.ypbin.starter.storage.exception.StorageException;
import cn.ypbin.starter.storage.model.FileInfo;
import cn.ypbin.starter.storage.model.UploadContext;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 本地磁盘存储策略。
 *
 * <p>基于 NIO {@link Files} 读写。桶映射为根目录下的子目录，URL 由配置的域名前缀拼接。
 * 零配置即可用，适合开发环境与单机部署。</p>
 *
 * <p><b>三条不变量</b>（任意一条被破坏都可能从「上传文件」升级成代码执行或数据被覆盖）：</p>
 * <ol>
 *   <li><b>扩展名</b>：默认拒绝可执行/脚本后缀，可由 {@code allowed-extensions} /
 *       {@code blocked-extensions} 配置，规则见 {@link FileExtensionPolicy}。</li>
 *   <li><b>路径范围</b>：目标路径先做词法归一（拦 {@code ../} 与绝对路径），再按<b>真实路径</b>
 *       （{@link Path#toRealPath()}，即解析符号链接后）校验必须落在根目录内——只做词法校验时，
 *       「根目录里预先存在的软链指向 /etc」可以把写入引到根目录之外。</li>
 *   <li><b>写入原子性</b>：内容先写临时文件并 {@code fsync}，再原子改名到最终路径。任何时刻最终
 *       路径要么不存在、要么是完整文件；中途崩溃只可能留下临时文件，不会留下「写了一半」的正式文件。</li>
 * </ol>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class LocalStorageStrategy implements StorageStrategy {

    private static final Logger log = LoggerFactory.getLogger(LocalStorageStrategy.class);

    /** 临时文件后缀：与正式文件同目录时便于识别与清理。 */
    private static final String TEMP_FILE_SUFFIX = ".tmp";

    /** 回退路径用的暂存文件后缀：始终与目标同目录，因此改名一定是同文件系统内的原子操作。 */
    private static final String STAGING_FILE_SUFFIX = ".part";

    /** 越界路径的统一错误前缀（词法越界与符号链接越界共用，避免上游按文案分支）。 */
    private static final String ILLEGAL_PATH_PREFIX = "非法存储路径（越界）：";

    /** 扩展名分隔符：用于回填 {@link FileInfo#getExtension()}。 */
    private static final char EXTENSION_SEPARATOR = '.';

    private final LocalConfig config;

    private final FileExtensionPolicy extensionPolicy;

    private final FileMover fileMover;

    public LocalStorageStrategy(LocalConfig config) {
        this(config, FileMover.ATOMIC);
    }

    /**
     * 可替换移动动作的构造器（包内可见，仅用于测试跨文件系统回退分支）。
     *
     * @param config    本地存储配置
     * @param fileMover 移动动作
     */
    LocalStorageStrategy(LocalConfig config, FileMover fileMover) {
        this.config = config;
        this.extensionPolicy = new FileExtensionPolicy(config.getAllowedExtensions(), config.getBlockedExtensions());
        this.fileMover = fileMover;
    }

    @Override
    public String platform() {
        return config.getPlatform();
    }

    @Override
    public String defaultBucket() {
        // 本地存储以空桶表示直接放在根目录下
        return "";
    }

    @Override
    public FileInfo upload(UploadContext context) {
        String bucket = (context.getBucket() != null) ? context.getBucket() : defaultBucket();
        String relativePath = context.fullPath();
        Path target = resolve(bucket, relativePath);
        extensionPolicy.verify(relativePath);
        Path base = basePath();
        Path parent = requireParent(target);
        try {
            Files.createDirectories(parent);
            // 目录建好后再校验一次真实路径：createDirectories 会顺着已存在的软链建目录，
            // 只在上一步校验「最近已存在祖先」时，链后面的部分还来不及暴露
            assertRealPathInside(base, parent, relativePath);
            long size = writeAtomically(context, target);
            reportComplete(context, size);
            return buildFileInfo(context, bucket, relativePath, size);
        } catch (IOException e) {
            throw new StorageException("本地文件写入失败：" + target, e);
        }
    }

    @Override
    public InputStream download(String bucket, String path) {
        Path target = resolve(bucket, path);
        try {
            return Files.newInputStream(target);
        } catch (IOException e) {
            throw new StorageException("本地文件读取失败：" + target, e);
        }
    }

    @Override
    public void delete(String bucket, String path) {
        try {
            Files.deleteIfExists(resolve(bucket, path));
        } catch (IOException e) {
            throw new StorageException("本地文件删除失败：" + path, e);
        }
    }

    @Override
    public boolean exists(String bucket, String path) {
        return Files.exists(resolve(bucket, path));
    }

    @Override
    public String url(String bucket, String path, @Nullable Duration expire) {
        String prefix = config.getDomain();
        StringBuilder sb = new StringBuilder();
        if (prefix != null && !prefix.isBlank()) {
            sb.append(prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix);
        }
        if (bucket != null && !bucket.isBlank()) {
            sb.append('/').append(bucket);
        }
        // 对路径做 URL 编码，避免中文/空格/加号等导致前端访问出错
        sb.append('/').append(StoragePaths.encodePath(path));
        return sb.toString();
    }

    /**
     * 计算根目录的绝对归一化路径。
     *
     * @return 根目录路径
     */
    private Path basePath() {
        String configured = config.getBasePath();
        if (configured == null || configured.isBlank()) {
            throw new StorageException("本地存储未配置根目录（base-path）：platform=" + config.getPlatform());
        }
        return Paths.get(configured).toAbsolutePath().normalize();
    }

    /**
     * 把桶与相对路径解析为根目录下的绝对路径，并做词法 + 真实路径双重越界校验。
     *
     * @param bucket       桶（可空，空表示根目录）
     * @param path         存储相对路径
     * @return 归一化后的绝对路径
     */
    private Path resolve(String bucket, String path) {
        Path base = basePath();
        Path resolved = (bucket == null || bucket.isBlank())
            ? base.resolve(path)
            : base.resolve(bucket).resolve(path);
        Path normalizedTarget = resolved.toAbsolutePath().normalize();
        // 词法校验：normalize 已消化 ../，拦下 ../ 越界与绝对路径（resolve 遇到绝对路径会直接丢弃 base）
        if (!normalizedTarget.startsWith(base)) {
            throw new StorageException(ILLEGAL_PATH_PREFIX + path);
        }
        // 真实路径校验：解析符号链接后仍必须在根目录内
        assertRealPathInside(base, normalizedTarget, path);
        return normalizedTarget;
    }

    /**
     * 校验目标（或目标最近的已存在祖先）的真实路径仍在根目录真实路径之内。
     *
     * <p>目标尚不存在是常态（新建目录/文件），此时上溯到最近的已存在祖先再解析真实路径；
     * 根目录本身也不存在时无可比对，交由「建目录后的二次校验」兜底。</p>
     *
     * @param base   根目录（绝对归一化路径）
     * @param target 目标路径
     * @param path   原始相对路径（用于错误信息）
     */
    private void assertRealPathInside(Path base, Path target, String path) {
        Path baseReal = realPathOfNearestExisting(base);
        Path targetReal = realPathOfNearestExisting(target);
        if (baseReal == null || targetReal == null) {
            return;
        }
        if (!targetReal.startsWith(baseReal)) {
            throw new StorageException(ILLEGAL_PATH_PREFIX + path);
        }
    }

    /**
     * 取路径最近一个「已存在祖先」的真实路径（解析全部符号链接）。
     *
     * @param path 目标路径
     * @return 真实路径；整条链都不存在时返回 {@code null}
     */
    @Nullable
    private Path realPathOfNearestExisting(Path path) {
        Path current = path;
        while (current != null) {
            try {
                return current.toRealPath();
            } catch (NoSuchFileException e) {
                // 该层尚不存在（或是指向不存在目标的悬空链接）：上溯一层继续判定
                current = current.getParent();
            } catch (IOException e) {
                throw new StorageException("本地存储路径解析失败：" + path, e);
            }
        }
        return null;
    }

    /**
     * 原子写入：内容写临时文件并 fsync，再移入最终路径。
     *
     * @param context 上传上下文（提供内容流）
     * @param target  最终路径
     * @return 实际写入字节数
     * @throws IOException 写入或移动失败（此时临时文件已被清理）
     */
    private long writeAtomically(UploadContext context, Path target) throws IOException {
        Path tempDir = resolveTempDir(target);
        Files.createDirectories(tempDir);
        Path tempFile = tempDir.resolve(target.getFileName() + TEMP_FILE_SUFFIX + UUID.randomUUID());
        try (InputStream in = context.getInputStream()) {
            long size = copyToTempFile(in, tempFile);
            commit(tempFile, target);
            return size;
        } catch (IOException | RuntimeException e) {
            // 失败即清理：不留下半成品临时文件，宿主不需要额外的清扫任务
            deleteQuietly(tempFile);
            throw e;
        }
    }

    /**
     * 取父目录：文件系统根目录下的目标没有父目录，属配置错误，显式报错而不是让 {@code NullPointerException} 冒泡。
     *
     * @param target 目标路径
     * @return 父目录（非空）
     */
    private Path requireParent(Path target) {
        Path parent = target.getParent();
        if (parent == null) {
            throw new StorageException("非法存储路径（无父目录）：" + target);
        }
        return parent;
    }

    /**
     * 解析临时文件目录：未配置时与目标文件同目录（同文件系统，移动天然是原子操作）。
     *
     * @param target 最终路径
     * @return 临时文件目录
     */
    private Path resolveTempDir(Path target) {
        String configured = config.getTmpDir();
        if (configured == null || configured.isBlank()) {
            return requireParent(target);
        }
        Path tempDir = Paths.get(configured);
        if (!tempDir.isAbsolute()) {
            tempDir = basePath().resolve(tempDir);
        }
        return tempDir.toAbsolutePath().normalize();
    }

    /**
     * 把输入流完整写入临时文件并 fsync。
     *
     * @param in       内容流
     * @param tempFile 临时文件
     * @return 写入字节数
     * @throws IOException 写入失败
     */
    private long copyToTempFile(InputStream in, Path tempFile) throws IOException {
        try (FileChannel channel = FileChannel.open(tempFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            long size = in.transferTo(Channels.newOutputStream(channel));
            // fsync：先落盘再改名，否则崩溃后可能出现「文件名已就位、内容还在页缓存里丢失」的残缺文件
            channel.force(true);
            return size;
        }
    }

    /**
     * 把临时文件移入最终路径：优先原子移动，跨文件系统时回退为「复制到目标目录 + 原子改名」。
     *
     * @param tempFile 临时文件
     * @param target   最终路径
     * @throws IOException 移动与回退均失败
     */
    private void commit(Path tempFile, Path target) throws IOException {
        try {
            fileMover.move(tempFile, target);
        } catch (AtomicMoveNotSupportedException e) {
            // 不同文件系统（如临时目录在内存盘）：ATOMIC_MOVE 不可用，退化路径必须保住「不留半成品」
            log.warn("[ypbin-starter] 原子移动不被支持（临时目录与存储根目录可能不同文件系统），"
                + "回退为「复制到目标目录 + 原子改名」：{} -> {}", tempFile, target, e);
            copyIntoPlace(tempFile, target);
        }
    }

    /**
     * 回退路径：完整复制到目标目录内的暂存文件并 fsync，再在同目录内原子改名。
     *
     * @param tempFile 临时文件（可能位于另一文件系统）
     * @param target   最终路径
     * @throws IOException 复制或改名失败（暂存文件与临时文件均被清理）
     */
    private void copyIntoPlace(Path tempFile, Path target) throws IOException {
        Path staging = requireParent(target).resolve(target.getFileName() + STAGING_FILE_SUFFIX + UUID.randomUUID());
        try {
            try (InputStream in = Files.newInputStream(tempFile);
                 FileChannel channel = FileChannel.open(staging, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                in.transferTo(Channels.newOutputStream(channel));
                channel.force(true);
            }
            // 暂存文件与目标同目录 ⇒ 同文件系统 ⇒ 这一步改名是原子的
            fileMover.move(staging, target);
        } finally {
            deleteQuietly(staging);
            deleteQuietly(tempFile);
        }
    }

    /**
     * 清理临时文件：失败不影响主流程结果，但必须留完整堆栈，禁止静默吞掉（否则临时文件会无声堆积）。
     *
     * @param file 待清理文件
     */
    private void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("[ypbin-starter] 临时文件清理失败，请检查目录权限与磁盘状态：{}", file, e);
        }
    }

    private void reportComplete(UploadContext context, long size) {
        if (context.getProgressListener() != null) {
            context.getProgressListener().onProgress(size, size, 100);
        }
    }

    private FileInfo buildFileInfo(UploadContext context, String bucket, String relativePath, long size) {
        FileInfo info = new FileInfo();
        info.setPlatform(platform());
        info.setBucket(bucket);
        info.setPath(relativePath);
        info.setOriginalName(context.getOriginalName());
        info.setFileName(context.getFileName());
        info.setContentType(context.getContentType());
        info.setSize(size);
        info.setUrl(url(bucket, relativePath, null));
        info.setCreateTime(LocalDateTime.now());
        int dot = relativePath.lastIndexOf(EXTENSION_SEPARATOR);
        if (dot >= 0) {
            info.setExtension(relativePath.substring(dot + 1));
        }
        return info;
    }
}
