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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cn.ypbin.starter.storage.autoconfigure.StorageProperties.LocalConfig;
import cn.ypbin.starter.storage.exception.StorageException;
import cn.ypbin.starter.storage.model.FileInfo;
import cn.ypbin.starter.storage.model.UploadContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link LocalStorageStrategy} 的扩展名策略、路径越界与原子写入用例。
 *
 * <p>三条不变量各自都有「看起来能过、实际不设防」的写法，故每一条都按**可观测行为**断言：
 * 文件是否真的落盘、异常是否真的抛出、临时文件是否真的被清掉。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class LocalStorageStrategyTest {

    private static final String PLATFORM = "local";
    private static final String CONTENT = "hello ypbin";

    @TempDir
    Path baseDir;

    @TempDir
    Path tmpDir;

    @Test
    @DisplayName("上传：内容落盘并回填 FileInfo（扩展名/大小/路径）")
    void uploadShouldWriteFileAndReportInfo() throws IOException {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config());

        FileInfo info = strategy.upload(context("a.png", CONTENT));

        assertThat(Files.readString(baseDir.resolve("a.png"))).isEqualTo(CONTENT);
        assertThat(info.getSize()).isEqualTo(CONTENT.getBytes(StandardCharsets.UTF_8).length);
        assertThat(info.getPath()).isEqualTo("a.png");
        assertThat(info.getExtension()).isEqualTo("png");
        assertThat(info.getUrl()).isEqualTo("/a.png");
    }

    @Test
    @DisplayName("扩展名：默认拒绝可执行/脚本后缀（含大小写与末尾点变体）")
    void uploadShouldRejectExecutableSuffixByDefault() {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config());

        for (String name : List.of("shell.jsp", "shell.JSP", "shell.jsp.", "evil.sh", "x.exe", "x.php",
            "x.war", "x.htaccess")) {
            assertThatThrownBy(() -> strategy.upload(context(name, CONTENT)))
                .as("后缀 %s 必须被拒绝", name)
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("禁止上传可执行或脚本类型文件");
            assertThat(baseDir.resolve(name)).doesNotExist();
        }
    }

    @Test
    @DisplayName("扩展名：普通业务后缀默认放行")
    void uploadShouldAllowBusinessSuffixByDefault() throws IOException {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config());

        strategy.upload(context("报表.xlsx", CONTENT));
        strategy.upload(context("a.png", CONTENT));
        strategy.upload(context("无后缀", CONTENT));

        assertThat(Files.exists(baseDir.resolve("报表.xlsx"))).isTrue();
        assertThat(Files.exists(baseDir.resolve("a.png"))).isTrue();
        assertThat(Files.exists(baseDir.resolve("无后缀"))).isTrue();
    }

    @Test
    @DisplayName("扩展名：配置白名单后只放行列出的后缀（无后缀同样拒绝）")
    void uploadShouldHonourAllowList() {
        LocalConfig config = config();
        config.setAllowedExtensions(List.of(".PDF"));
        LocalStorageStrategy strategy = new LocalStorageStrategy(config);

        assertThat(strategy.upload(context("a.pdf", CONTENT)).getExtension()).isEqualTo("pdf");
        assertThatThrownBy(() -> strategy.upload(context("a.png", CONTENT)))
            .isInstanceOf(StorageException.class)
            .hasMessageContaining("不在允许列表内");
        assertThatThrownBy(() -> strategy.upload(context("没有后缀", CONTENT)))
            .isInstanceOf(StorageException.class)
            .hasMessageContaining("无扩展名");
    }

    @Test
    @DisplayName("扩展名：blocked-extensions 追加到内置集合，无法借此放行内置项")
    void uploadShouldTreatBlockedListAsAddition() {
        LocalConfig config = config();
        config.setBlockedExtensions(List.of("png"));
        LocalStorageStrategy strategy = new LocalStorageStrategy(config);

        assertThatThrownBy(() -> strategy.upload(context("a.png", CONTENT)))
            .isInstanceOf(StorageException.class)
            .hasMessageContaining("禁止上传可执行或脚本类型文件");
        // 内置项仍在拒绝范围内：追加语义不允许"减掉"内置保护
        assertThatThrownBy(() -> strategy.upload(context("a.jsp", CONTENT)))
            .isInstanceOf(StorageException.class)
            .hasMessageContaining("禁止上传可执行或脚本类型文件");
        assertThat(strategy.upload(context("a.txt", CONTENT)).getExtension()).isEqualTo("txt");
    }

    @Test
    @DisplayName("路径穿越：../ 与绝对路径都被拒绝，且不产生任何文件")
    void uploadShouldRejectTraversal() {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config());

        for (String name : List.of("../../tmp/evil.txt", "/etc/passwd", "a/../../evil.txt")) {
            assertThatThrownBy(() -> strategy.upload(context(name, CONTENT)))
                .as("越界路径 %s 必须被拒绝", name)
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("非法存储路径（越界）");
        }
        assertThat(listAll(baseDir)).isEmpty();
    }

    @Test
    @DisplayName("路径穿越：桶名同样不允许越界")
    void downloadShouldRejectBucketTraversal() {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config());

        assertThatThrownBy(() -> strategy.download("../outside", "a.txt"))
            .isInstanceOf(StorageException.class)
            .hasMessageContaining("非法存储路径（越界）");
        assertThatThrownBy(() -> strategy.exists("../outside", "a.txt"))
            .isInstanceOf(StorageException.class)
            .hasMessageContaining("非法存储路径（越界）");
    }

    @Test
    @DisplayName("路径穿越：根目录内的符号链接指向根目录外时拒绝写入（词法校验挡不住这一层）")
    void uploadShouldRejectSymbolicLinkEscape() throws IOException {
        Path outsideDir = Files.createTempDirectory("ypbin-storage-outside");
        try {
            createSymbolicLinkOrSkip(baseDir.resolve("link"), outsideDir);
            LocalStorageStrategy strategy = new LocalStorageStrategy(config());

            assertThatThrownBy(() -> strategy.upload(context("link/evil.txt", CONTENT)))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("非法存储路径（越界）");
            assertThat(outsideDir.resolve("evil.txt")).doesNotExist();
            assertThatThrownBy(() -> strategy.download("link", "evil.txt"))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("非法存储路径（越界）");
        } finally {
            deleteRecursively(outsideDir);
        }
    }

    @Test
    @DisplayName("原子写入：跨文件系统（原子移动不可用）时回退复制，内容完整且不留临时文件")
    void uploadShouldFallBackWhenAtomicMoveUnsupported() throws IOException {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config(), crossVolumeMover());

        FileInfo info = strategy.upload(context("a.txt", CONTENT));

        assertThat(info.getSize()).isEqualTo(CONTENT.getBytes(StandardCharsets.UTF_8).length);
        assertThat(Files.readString(baseDir.resolve("a.txt"))).isEqualTo(CONTENT);
        // 只应有正式文件：临时文件与暂存文件都必须清干净
        assertThat(listAll(baseDir)).containsExactly("a.txt");
    }

    @Test
    @DisplayName("原子写入：中途读取失败时抛 StorageException 并清理临时文件")
    void uploadShouldCleanTempFileOnFailure() {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config());
        UploadContext context = context("a.txt", CONTENT);
        context.setInputStream(failingInputStream());

        assertThatThrownBy(() -> strategy.upload(context))
            .isInstanceOf(StorageException.class)
            // 异常类型保留 StorageException（仓库既有类型），原始 IO 失败原因在 cause 里
            .hasCauseInstanceOf(IOException.class)
            .cause()
            .hasMessageContaining("模拟上传中断");
        assertThat(listAll(baseDir)).isEmpty();
    }

    @Test
    @DisplayName("原子写入：配置独立临时目录时内容仍正确落到目标，临时目录不残留")
    void uploadShouldUseConfiguredTmpDir() throws IOException {
        LocalConfig config = config();
        config.setTmpDir(tmpDir.toString());
        LocalStorageStrategy strategy = new LocalStorageStrategy(config);

        strategy.upload(context("a.txt", CONTENT));

        assertThat(Files.readString(baseDir.resolve("a.txt"))).isEqualTo(CONTENT);
        assertThat(listAll(tmpDir)).isEmpty();
    }

    @Test
    @DisplayName("读删存：exists / download / delete 走同一套路径校验")
    void existsDownloadDeleteShouldWork() throws IOException {
        LocalStorageStrategy strategy = new LocalStorageStrategy(config());
        strategy.upload(context("a.txt", CONTENT));

        assertThat(strategy.exists(null, "a.txt")).isTrue();
        try (InputStream in = strategy.download(null, "a.txt")) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(CONTENT);
        }
        strategy.delete(null, "a.txt");
        assertThat(strategy.exists(null, "a.txt")).isFalse();
    }

    private LocalConfig config() {
        LocalConfig config = new LocalConfig();
        config.setPlatform(PLATFORM);
        config.setBasePath(baseDir.toString());
        return config;
    }

    private UploadContext context(String fileName, String content) {
        UploadContext context = new UploadContext();
        context.setFileName(fileName);
        context.setPathPrefix("");
        context.setOriginalName(fileName);
        context.setInputStream(new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
        context.setSize(content.getBytes(StandardCharsets.UTF_8).length);
        return context;
    }

    /**
     * 模拟跨文件系统的移动器：临时文件（{@code .tmp}）移到最终路径时报「不支持原子移动」，
     * 目标目录内的暂存文件（{@code .part}）改名则按原子移动执行——与真实系统的行为一致。
     */
    private FileMover crossVolumeMover() {
        return (source, target) -> {
            if (source.getFileName().toString().endsWith(".tmp")) {
                throw new AtomicMoveNotSupportedException(source.toString(), target.toString(), "模拟跨文件系统");
            }
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        };
    }

    private InputStream failingInputStream() {
        return new InputStream() {
            private int count;

            @Override
            public int read() throws IOException {
                if (count++ < 4) {
                    return 'a';
                }
                throw new IOException("模拟上传中断");
            }
        };
    }

    private void createSymbolicLinkOrSkip(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("当前文件系统不支持创建符号链接，跳过软链越界用例：" + e.getMessage());
        }
    }

    /** 列出目录下的所有文件（相对路径，排好序，便于断言"只应有正式文件"）。 */
    private List<String> listAll(Path dir) {
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            return paths.filter(Files::isRegularFile)
                .map(path -> dir.relativize(path).toString())
                .sorted()
                .toList();
        } catch (IOException e) {
            throw new IllegalStateException("测试目录遍历失败：" + dir, e);
        }
    }

    private void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : paths.sorted((left, right) -> right.getNameCount() - left.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
