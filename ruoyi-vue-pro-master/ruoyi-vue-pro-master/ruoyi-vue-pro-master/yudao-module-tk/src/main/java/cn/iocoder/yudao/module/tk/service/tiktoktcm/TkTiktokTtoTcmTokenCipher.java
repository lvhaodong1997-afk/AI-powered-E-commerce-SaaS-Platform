package cn.iocoder.yudao.module.tk.service.tiktoktcm;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.service.config.TkApiKeyConfigService;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

@Component
public class TkTiktokTtoTcmTokenCipher {

    public static final String PROVIDER = "TIKTOK_TTO_TCM";
    private static final String AES_PREFIX = "aesgcm:";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;

    @Resource
    private TkApiKeyConfigService configService;

    public String encrypt(String value) {
        if (StrUtil.isBlank(value)) {
            return value;
        }
        String secret = requireSecret();
        try {
            byte[] iv = new byte[IV_BYTES];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(secretKey(secret), "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            return AES_PREFIX + Base64.getEncoder().encodeToString(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("TikTok 品牌 TCM Token 加密失败", ex);
        }
    }

    public String decrypt(String value) {
        if (StrUtil.isBlank(value)) {
            return value;
        }
        if (!value.startsWith(AES_PREFIX)) {
            throw new IllegalStateException("TikTok 品牌 TCM Token 密文格式不受支持");
        }
        String secret = requireSecret();
        try {
            byte[] payload = Base64.getDecoder().decode(value.substring(AES_PREFIX.length()));
            byte[] iv = Arrays.copyOfRange(payload, 0, IV_BYTES);
            byte[] encrypted = Arrays.copyOfRange(payload, IV_BYTES, payload.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(secretKey(secret), "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("TikTok 品牌 TCM Token 解密失败", ex);
        }
    }

    public String decryptForVerification(String value) {
        if (StrUtil.isNotBlank(configService.getValue(PROVIDER, "token-secret"))) {
            return decrypt(value);
        }
        // Some deployments store the common TCM cipher key in the platform tenant.
        // Only the key lookup runs there; the caller has already scoped the account row.
        return TenantUtils.execute(1L, () -> decrypt(value));
    }

    private String requireSecret() {
        String secret = configService.getValue(PROVIDER, "token-secret");
        if (StrUtil.isBlank(secret)) {
            throw new IllegalStateException("TIKTOK_TTO_TCM/token-secret 未配置，无法处理品牌 TCM Token；禁止回退到 TIKTOK 或 TIKTOK_BUSINESS 的 token-secret");
        }
        return secret;
    }

    private byte[] secretKey(String secret) throws Exception {
        return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)), 16);
    }
}
