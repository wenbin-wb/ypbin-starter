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
package cn.ypbin.starter.apicrypto.core;

import cn.ypbin.starter.core.exception.BusinessException;
import cn.ypbin.starter.core.exception.GlobalErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 基于 AES-GCM 的默认接口加解密实现。
 *
 * <p>每次加密生成随机 IV 并前置到密文（Base64 传输），前后端约定同一密钥。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class AesApiCryptoProvider implements ApiCryptoProvider {

    private static final String ALGORITHM = "AES";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_LENGTH_BIT = 128;

    /** GCM 认证标签字节数（12 字节 IV + 16 字节 Tag 为最短合法密文） */
    private static final int TAG_LENGTH_BYTES = TAG_LENGTH_BIT / Byte.SIZE;

    private static final int MIN_CIPHERTEXT_BYTES = IV_LENGTH + TAG_LENGTH_BYTES;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] key;

    /**
     * 以 UTF-8 编码的密钥构造。
     *
     * <p><b>长度在构造期校验</b>：AES 只接受 16/24/32 字节密钥。原先不校验，配错（空串、中文多字节
     * 导致实际长度不符）时直到<b>首个加解密请求</b>才抛 {@code IllegalStateException}——那时才发现的
     * 代价是线上接口整体不可用；现在启动期 fail-fast 并写明允许长度。</p>
     *
     * @param key 密钥（UTF-8 编码后必须为 16/24/32 字节）
     */
    public AesApiCryptoProvider(String key) {
        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        if (bytes.length != 16 && bytes.length != 24 && bytes.length != 32) {
            throw new IllegalStateException("接口加解密密钥长度非法：AES 要求 UTF-8 编码后为 16/24/32 字节，当前 "
                + bytes.length + " 字节（ypbin.api-crypto.key）");
        }
        this.key = bytes;
    }

    @Override
    public String encrypt(String plainText) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, ALGORITHM),
                new GCMParameterSpec(TAG_LENGTH_BIT, iv));
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherText, 0, combined, iv.length, cipherText.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException("接口响应加密失败", e);
        }
    }

    @Override
    public String decrypt(String cipherText) {
        try {
            byte[] combined = Base64.getDecoder().decode(cipherText);
            if (combined.length < MIN_CIPHERTEXT_BYTES) {
                throw new BusinessException(GlobalErrorCode.BAD_REQUEST, "接口请求解密失败：密文长度非法");
            }
            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, ALGORITHM),
                new GCMParameterSpec(TAG_LENGTH_BIT, iv));
            byte[] plain = cipher.doFinal(combined, IV_LENGTH, combined.length - IV_LENGTH);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            BusinessException failure = new BusinessException(GlobalErrorCode.BAD_REQUEST, "接口请求解密失败");
            failure.initCause(e);
            throw failure;
        }
    }
}
