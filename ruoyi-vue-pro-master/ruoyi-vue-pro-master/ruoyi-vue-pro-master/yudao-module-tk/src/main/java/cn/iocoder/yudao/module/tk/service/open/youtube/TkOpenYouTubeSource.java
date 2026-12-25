package cn.iocoder.yudao.module.tk.service.open.youtube;

import cn.iocoder.yudao.module.tk.dal.dataobject.openapi.TkOpenYouTubeMediaDO;
import cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.upload.TkOssObjectStorageService;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class TkOpenYouTubeSource {
    static final String MODE = "OSS_SOURCE";
    private final Settings settings;
    private final TkOssObjectStorageService configuredStorage;

    String location(String client, String workspace, String key) {
        if (!client.equals(settings.clientId) || !workspace.equals(settings.workspaceId)
                || !settings.origin.matches("https://[a-z0-9-]{3,63}\\.oss-[a-z0-9-]+\\.aliyuncs\\.com")) {
            throw unavailable();
        }
        if (!key.toLowerCase(Locale.ROOT).endsWith(".mp4") || key.startsWith("/") || key.contains("//")
                || key.contains("..") || key.matches("(?s).*[\\p{Cntrl}\\\\%?#:].*")) {
            throw TkOpenApiException.badRequest("MEDIA_FILE_INVALID", "invalid source object key");
        }
        if (settings.prefixes.stream().noneMatch(prefix -> prefix != null && prefix.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)+/")
                && key.startsWith(prefix) && key.length() > prefix.length())) throw unavailable();
        try {
            String location = settings.origin + new URI(null, null, "/" + key, null).toASCIIString();
            if (location.length() > 2048) throw unavailable();
            return location;
        } catch (URISyntaxException ex) {
            throw TkOpenApiException.badRequest("MEDIA_FILE_INVALID", "invalid source object key");
        }
    }

    String readUrl(TkOpenYouTubeMediaDO media) {
        String location = location(media.getClientId(), media.getWorkspaceId(), media.getObjectKey());
        if (!location.equals(media.getFileUrl())) throw changed();
        return sign(location, media.getObjectKey());
    }

    private String sign(String location, String key) {
        try {
            TkOssObjectStorageService storage;
            if (!settings.accessKeyId.isEmpty() || !settings.accessKeySecret.isEmpty()) {
                String host = URI.create(settings.origin).getHost();
                TkGenerationProperties.Oss source = new TkGenerationProperties.Oss();
                source.setBucket(host.substring(0, host.indexOf('.')));
                source.setEndpoint(host);
                source.setAccessKeyId(settings.accessKeyId);
                source.setAccessKeySecret(settings.accessKeySecret);
                storage = TkOssObjectStorageService.forConfiguredBucket(source);
            } else {
                storage = configuredStorage.storageForUrl(location);
            }
            if (!settings.origin.equals(storage.browserUploadUrl())) throw unavailable();
            return storage.createPullReadUrl(key, settings.origin, 3600);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            throw unavailable();
        }
    }

    void probe(String location, String key, long size, String etag) {
        HttpURLConnection request = null;
        try {
            request = (HttpURLConnection) URI.create(sign(location, key)).toURL().openConnection();
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(3000);
            request.setReadTimeout(5000);
            request.setRequestProperty("Range", "bytes=0-11");
            request.setRequestProperty("If-Match", "\"" + etag + "\"");
            verifyProbe(request, size, etag);
        } catch (IOException ex) {
            throw unavailable();
        } finally {
            if (request != null) request.disconnect();
        }
    }

    static void verifyProbe(HttpURLConnection request, long size, String etag) throws IOException {
        int status = request.getResponseCode();
        if (status == 412) throw changed();
        if (status != 206) throw unavailable();
        if (!("bytes 0-11/" + size).equals(request.getHeaderField("Content-Range"))
                || !etag.equals(unquote(request.getHeaderField("ETag")))) throw changed();
        try (DataInputStream input = new DataInputStream(request.getInputStream())) {
            input.readInt();
            if (input.readInt() != 0x66747970) {
                throw TkOpenApiException.badRequest("MEDIA_FILE_INVALID", "mp4 header is missing");
            }
            input.readInt();
        }
    }

    private static String unquote(String etag) { return etag == null ? "" : etag.replace("\"", ""); }

    private static TkOpenApiException unavailable() {
        return TkOpenApiException.badRequest("YOUTUBE_DIRECT_SOURCE_UNAVAILABLE", "direct video source is unavailable");
    }

    private static TkOpenApiException changed() {
        return TkOpenApiException.badRequest("MEDIA_SOURCE_CHANGED", "registered video identity does not match");
    }

    @Getter @Setter @Component
    @ConfigurationProperties(prefix = "tk.youtube-open-api.direct-source")
    public static class Settings {
        private String clientId = "";
        private String workspaceId = "";
        private String origin = "";
        private List<String> prefixes = Collections.emptyList();
        private String accessKeyId = "";
        private String accessKeySecret = "";
    }
}
