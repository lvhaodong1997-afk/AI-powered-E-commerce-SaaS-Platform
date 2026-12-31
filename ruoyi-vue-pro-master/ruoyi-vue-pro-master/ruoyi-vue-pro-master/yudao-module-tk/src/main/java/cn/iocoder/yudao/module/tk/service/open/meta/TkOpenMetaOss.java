package cn.iocoder.yudao.module.tk.service.open.meta;

import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties;
import cn.iocoder.yudao.module.tk.service.upload.TkOssObjectStorageClient.ObjectMetadata;
import cn.iocoder.yudao.module.tk.service.upload.TkOssObjectStorageService;
import cn.iocoder.yudao.module.tk.service.upload.TkOssPostPolicySigner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.Semaphore;

import static cn.iocoder.yudao.module.tk.service.open.meta.TkOpenMetaAuth.result;

/** Only staging keys are writable by browsers. The verified copy is server-owned. */
@Service
@RequiredArgsConstructor
public class TkOpenMetaOss {
    private final TkOssObjectStorageService storage;
    private final Semaphore verifications = new Semaphore(4);

    static boolean direct(String id) { return id != null && id.matches("metaoss_[0-9a-f]{32}"); }

    private static String key(String id, boolean verified) {
        if (!direct(id)) throw invalid();
        return "meta-open/" + (verified ? "videos/" : "uploads/") + id + ".mp4";
    }

    private TkOssObjectStorageService bucket() {
        if (!storage.isPublishEnabled()) throw unavailable();
        return storage.publishStorage();
    }

    private static String publicEndpoint(TkOssObjectStorageService bucket) {
        String endpoint = bucket.browserUploadUrl().replace("-internal.aliyuncs.com", ".aliyuncs.com");
        if (!endpoint.startsWith("https://" + bucket.bucket() + ".oss-")
                || !endpoint.matches("https://[a-z0-9-]+\\.oss-[a-z0-9-]+\\.aliyuncs\\.com"))
            throw unavailable();
        return endpoint;
    }

    Map<String, Object> ticket(String id, long size, String sha) {
        TkOssObjectStorageService bucket = bucket();
        String uploadKey = key(id, false);
        TkGenerationProperties.Oss config = storage.publishConfig();
        TkOssPostPolicySigner.Policy policy = TkOssPostPolicySigner.signPrivateVideo(config.getAccessKeyId(), config.getAccessKeySecret(),
                bucket.bucket(), uploadKey, size, sha, Clock.systemUTC());
        return result("uploadUrl", publicEndpoint(bucket), "objectKey", uploadKey, "fields",
                result("policy", policy.getPolicy(), "signature", policy.getSignature(),
                        "accessKeyId", policy.getAccessKeyId(), "sha256", sha));
    }

    void complete(String id, long size, String hash) {
        if (!verifications.tryAcquire())
            throw TkOpenApiException.tooManyRequests("META_VERIFY_BUSY", "Too many uploads being verified");
        try {
            TkOssObjectStorageService bucket = bucket();
            String source = key(id, false), target = key(id, true);
            ObjectMetadata original = check(bucket, source, size, hash);
            bucket.readObject(source, original, size, in -> verify(in, size, hash));
            bucket.copyPrivateVideo(source, target, original);
            check(bucket, target, size, hash);
        } catch (IllegalStateException ex) {
            throw unavailable();
        } catch (IllegalArgumentException ex) {
            throw invalid();
        } finally {
            verifications.release();
        }
    }

    private static ObjectMetadata check(TkOssObjectStorageService bucket, String key, long size, String hash) {
        ObjectMetadata meta = bucket.headObject(key);
        if (meta.getContentLength() != size || !hash.equals(meta.getSha256())
                || !"video/mp4".equalsIgnoreCase(meta.getContentType()) || !bucket.hasPrivateObjectAcl(key))
            throw invalid();
        return meta;
    }

    static long verify(InputStream stream, long size, String hash) throws IOException {
        if (size < 16 || size > 100_000_000) throw invalid();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            DataInputStream input = new DataInputStream(new DigestInputStream(stream, digest));
            int boxSize = input.readInt();
            if (boxSize < 16 || boxSize > size || input.readInt() != 0x66747970) throw invalid();
            long count = 8 + TkOssObjectStorageService.copyBounded(input, OutputStream.nullOutputStream(), size - 8);
            if (count != size || !TkOpenMetaMedia.hex(digest.digest()).equals(hash)) throw invalid();
            return count;
        } catch (NoSuchAlgorithmException ex) { throw unavailable(); }
    }

    String pull(String id) {
        TkOssObjectStorageService bucket = bucket();
        return bucket.createPullReadUrl(key(id, true), publicEndpoint(bucket), 3600);
    }

    void cleanup(String id) {
        TkOssObjectStorageService bucket = bucket();
        bucket.deleteObject(key(id, false));
        bucket.deleteObject(key(id, true));
    }

    private static TkOpenApiException invalid() {
        return TkOpenApiException.badRequest("META_MEDIA_INVALID", "Invalid private video");
    }
    private static TkOpenApiException unavailable() {
        return TkOpenApiException.unavailable("META_MEDIA_UNAVAILABLE", "Publish storage is unavailable");
    }
}
