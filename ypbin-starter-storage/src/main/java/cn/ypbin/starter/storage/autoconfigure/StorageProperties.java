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
package cn.ypbin.starter.storage.autoconfigure;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 存储模块配置项。
 *
 * <p>支持多存储源共存：{@link #local} 与 {@link #oss} 均为列表，每项以 platform 为唯一键，
 * 运行时按 key 路由；{@link #defaultPlatform} 指定默认源。默认零配置时自动启用一个本地源，
 * 根目录为 {@code ${java.io.tmpdir}/ypbin-storage}，可用 {@link #autoLocalEnabled} 关闭。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@ConfigurationProperties(prefix = StorageProperties.PREFIX)
// 字段由 Spring Boot 在对象构造后绑定（@ConfigurationProperties），构造器结束时必然为 null；
// NullAway 的「字段未初始化」在此属框架装配语义，故按类抑制并在此说明原因
@SuppressWarnings("NullAway.Init")
public class StorageProperties {

    public static final String PREFIX = "ypbin.storage";

    /** 是否启用存储模块，默认开启 */
    private boolean enabled = true;

    /** 默认存储平台标识 */
    private String defaultPlatform;

    /** 未配置任何本地/OSS 源时是否自动启用一个本地源；默认开启 */
    private boolean autoLocalEnabled = true;

    /** 单次上传默认最大字节数，默认 100MB；-1 表示不限制 */
    private long maxFileSize = 100L * 1024 * 1024;

    /** 本地存储源列表 */
    private List<LocalConfig> local = new ArrayList<>();

    /** S3 兼容对象存储源列表 */
    private List<OssConfig> oss = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultPlatform() {
        return defaultPlatform;
    }

    public void setDefaultPlatform(String defaultPlatform) {
        this.defaultPlatform = defaultPlatform;
    }

    public boolean isAutoLocalEnabled() {
        return autoLocalEnabled;
    }

    public void setAutoLocalEnabled(boolean autoLocalEnabled) {
        this.autoLocalEnabled = autoLocalEnabled;
    }

    public long getMaxFileSize() {
        return maxFileSize;
    }

    public void setMaxFileSize(long maxFileSize) {
        this.maxFileSize = maxFileSize;
    }

    public List<LocalConfig> getLocal() {
        return local;
    }

    public void setLocal(List<LocalConfig> local) {
        this.local = local;
    }

    public List<OssConfig> getOss() {
        return oss;
    }

    public void setOss(List<OssConfig> oss) {
        this.oss = oss;
    }

    /**
     * 本地存储源配置。
     */
// 字段由 Spring Boot 在对象构造后绑定（@ConfigurationProperties），构造器结束时必然为 null；
// NullAway 的「字段未初始化」在此属框架装配语义，故按类抑制并在此说明原因
@SuppressWarnings("NullAway.Init")
    public static class LocalConfig {

        /** 平台标识（唯一键） */
        private String platform;

        /** 是否启用 */
        private boolean enabled = true;

        /** 存储根目录 */
        private String basePath;

        /** 访问域名前缀（拼接生成 URL） */
        private String domain = "";

        /**
         * 允许上传的扩展名白名单（小写、不含点，如 {@code png}）。
         *
         * <p>非空时<b>只放行</b>列出的扩展名（白名单优先于黑名单，无扩展名的文件同样被拒绝）；
         * 为空时退回黑名单模式，内置拒绝可执行/脚本后缀。</p>
         */
        private List<String> allowedExtensions = new ArrayList<>();

        /**
         * 额外拒绝的扩展名黑名单（小写、不含点）。
         *
         * <p>语义是<b>追加</b>到内置拒绝集合（{@code jsp}/{@code php}/{@code sh}/{@code exe} 等），
         * 不能借此放行内置项；确需上传此类文件时用 {@link #allowedExtensions} 显式白名单。</p>
         */
        private List<String> blockedExtensions = new ArrayList<>();

        /**
         * 上传临时文件目录；为空表示与目标文件同目录（同一文件系统，移入为原子操作）。
         *
         * <p>指向独立挂载点（如内存盘）时临时目录与存储根目录可能不在同一文件系统，
         * 此时策略会自动回退为「复制到目标目录 + 原子改名」并输出 WARN，不会留下残缺文件。</p>
         */
        private String tmpDir = "";

        public String getPlatform() {
            return platform;
        }

        public void setPlatform(String platform) {
            this.platform = platform;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBasePath() {
            return basePath;
        }

        public void setBasePath(String basePath) {
            this.basePath = basePath;
        }

        public String getDomain() {
            return domain;
        }

        public void setDomain(String domain) {
            this.domain = domain;
        }

        public List<String> getAllowedExtensions() {
            return allowedExtensions;
        }

        public void setAllowedExtensions(List<String> allowedExtensions) {
            this.allowedExtensions = allowedExtensions;
        }

        public List<String> getBlockedExtensions() {
            return blockedExtensions;
        }

        public void setBlockedExtensions(List<String> blockedExtensions) {
            this.blockedExtensions = blockedExtensions;
        }

        public String getTmpDir() {
            return tmpDir;
        }

        public void setTmpDir(String tmpDir) {
            this.tmpDir = tmpDir;
        }
    }

    /**
     * S3 兼容对象存储源配置。
     *
     * <p>阿里云 OSS / 腾讯云 COS / MinIO / 七牛等均兼容 S3 协议，通过 endpoint /
     * region / pathStyle 区分，无需为每家单独实现。</p>
     */
// 字段由 Spring Boot 在对象构造后绑定（@ConfigurationProperties），构造器结束时必然为 null；
// NullAway 的「字段未初始化」在此属框架装配语义，故按类抑制并在此说明原因
@SuppressWarnings("NullAway.Init")
    public static class OssConfig {

        /** 平台标识（唯一键） */
        private String platform;

        /** 是否启用 */
        private boolean enabled = true;

        /** 服务端点 */
        private String endpoint;

        /** 区域 */
        private String region = "us-east-1";

        /** 访问密钥 ID */
        private String accessKey;

        /** 访问密钥 */
        private String secretKey;

        /** 桶名 */
        private String bucket;

        /** 是否使用 path-style 访问（MinIO 等需开启） */
        private boolean pathStyleAccess = true;

        /** 访问域名前缀（自定义 CDN 域名，为空则由客户端生成） */
        private String domain = "";

        /** 单次 API 调用总超时（秒），含重试；默认 30 */
        private int apiCallTimeoutSeconds = 30;

        /** 单次尝试超时（秒，含建连与一次往返）；默认 10 */
        private int apiCallAttemptTimeoutSeconds = 10;

        public String getPlatform() {
            return platform;
        }

        public void setPlatform(String platform) {
            this.platform = platform;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            this.region = region;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public boolean isPathStyleAccess() {
            return pathStyleAccess;
        }

        public void setPathStyleAccess(boolean pathStyleAccess) {
            this.pathStyleAccess = pathStyleAccess;
        }

        public String getDomain() {
            return domain;
        }

        public void setDomain(String domain) {
            this.domain = domain;
        }

        public int getApiCallTimeoutSeconds() {
            return apiCallTimeoutSeconds;
        }

        public void setApiCallTimeoutSeconds(int apiCallTimeoutSeconds) {
            this.apiCallTimeoutSeconds = apiCallTimeoutSeconds;
        }

        public int getApiCallAttemptTimeoutSeconds() {
            return apiCallAttemptTimeoutSeconds;
        }

        public void setApiCallAttemptTimeoutSeconds(int apiCallAttemptTimeoutSeconds) {
            this.apiCallAttemptTimeoutSeconds = apiCallAttemptTimeoutSeconds;
        }
    }
}
