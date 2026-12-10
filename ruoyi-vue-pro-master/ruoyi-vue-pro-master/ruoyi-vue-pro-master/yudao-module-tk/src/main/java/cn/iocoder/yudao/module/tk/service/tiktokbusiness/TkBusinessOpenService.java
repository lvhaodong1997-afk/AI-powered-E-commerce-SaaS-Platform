package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.framework.openapi.*;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.Owner;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.Task;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.*;

@Service
@RequiredArgsConstructor
public class TkBusinessOpenService {
    static final String RELAY = "relay-v2";
    static final String RELAY_OWNER = " AND EXISTS (SELECT 1 FROM tk_open_api_client a WHERE a.client_id=c.client_id"
            + " AND c.tenant_id=-CAST(a.id AS SIGNED) AND c.company_id=c.tenant_id AND a.deleted=0 AND a.status=0)";
    private static final String WORKSPACE_ALLOWED = " AND EXISTS (SELECT 1 FROM tk_business_open_workspace w"
            + " WHERE w.client_id=c.client_id AND w.workspace_id=c.workspace_id"
            + " AND w.enabled=1 AND w.tenant_id=c.tenant_id AND w.company_id=c.company_id)";
    private static final String OWNED = "SELECT c.* FROM tk_business_open_connection c"
            + " WHERE c.client_id=? AND c.workspace_id=? AND c.enabled=1";
    private final JdbcTemplate jdbc;
    private final TkBusinessSubmissionService submissions;
    private final TkTiktokBusinessCenterServiceImpl center;
    @Value("${tk.business-direct-video-clients:${TK_BUSINESS_DIRECT_VIDEO_CLIENTS:}}")
    private String directVideoClients = "";

    public List<ConnectionView> connections(String query) {
        Scope scope = scope(query, "auth");
        return jdbc.query(OWNED + scope.ownerCondition() + " ORDER BY connection_id LIMIT 100", CONNECTION, scope.client, scope.workspace)
                .stream().map(this::view).collect(java.util.stream.Collectors.toList());
    }

    public ConnectionView authorization(String query, String connectionId) {
        return view(connection(scope(query, "auth"), connectionId));
    }

    public MediaView upload(String query, String connectionId, String type, byte[] content) {
        Connection connection = connection(scope(query, "publish"), connectionId);
        submissions.account(connection.owner());
        if (content == null || content.length > 8 * 1024 * 1024 || !matchesMedia(type, content)) {
            throw invalid("Upload must be an MP4 or JPEG matching the media type, at most 8 MiB");
        }
        return saveMedia(connection, type, new BinaryMedia(type, content));
    }

    public MediaView registerVideoUrl(String query, String connectionId, VideoUrl request) {
        Scope scope = scope(query, "publish");
        requireDirectVideoClient(scope);
        Connection connection = connection(scope, connectionId);
        submissions.account(connection.owner());
        URI url = directVideoUrl(request.url, request.fileSize);
        verifyDirectVideo(url, request.fileSize);
        String value = url.toASCIIString();
        String id = "bizmedia_" + UUID.nameUUIDFromBytes(("direct-video\n" + connection.id + "\n" + value)
                .getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
        try {
            return recordMedia(connection, id, value, "VIDEO");
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            if (!mediaUrls(connection, Collections.singletonList(id), "VIDEO").get(0).equals(value)) throw missing();
            return new MediaView(id, "VIDEO");
        }
    }

    private void requireDirectVideoClient(Scope scope) {
        if (!scope.relay() || Arrays.stream(directVideoClients.split(",")).map(String::trim).noneMatch(scope.client::equals)) {
            throw TkOpenApiException.forbidden("BUSINESS_DIRECT_VIDEO_NOT_ENABLED", "Direct video is not enabled");
        }
    }

    static URI mapOssVideoUrl(String value, String property, String origin) {
        try {
            URI raw = URI.create(value);
            String host = origin.contains("://") ? URI.create(origin).getHost() : origin;
            if (value.length() <= 2048 && "https".equals(raw.getScheme()) && host.equalsIgnoreCase(raw.getRawAuthority())
                    && raw.getRawFragment() == null && raw.getRawPath() != null) {
                String unsigned = "https://" + host + raw.getRawPath();
                String mapped = TkTiktokBusinessOrganicPublishRules.requireVerifiedMediaUrl(unsigned, property, origin);
                if (!mapped.equals(unsigned)) return directVideoUrl(mapped, 1);
            }
        } catch (IllegalArgumentException ignored) {
        }
        throw invalid("Invalid OSS video URL");
    }

    static URI directVideoUrl(String value, long fileSize) {
        URI url;
        try { url = URI.create(value == null ? "" : value); }
        catch (IllegalArgumentException ex) { throw invalid("Invalid direct video URL"); }
        String path = url.getPath();
        if (value == null || value.length() > 2048 || fileSize < 1 || fileSize > TkBusinessVideoParts.LIMIT
                || !"https".equals(url.getScheme()) || !"tkpublish.fnn.net.cn".equals(url.getRawAuthority())
                || url.getRawQuery() != null || url.getRawFragment() != null || path == null
                || !path.startsWith("/TK/") || !path.toLowerCase(Locale.ROOT).endsWith(".mp4")
                || path.matches(".*(?:/\\.{1,2}/|//).*") || path.indexOf('\\') >= 0 || path.indexOf('%') >= 0
                || path.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("Invalid direct video URL or file size");
        }
        return url;
    }

    private static void verifyDirectVideo(URI url, long size) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) url.toURL().openConnection();
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("HEAD");
            if (connection.getResponseCode() == 200) {
                long length = connection.getContentLengthLong();
                if (length > 0 && length <= TkBusinessVideoParts.LIMIT && (size == 0 || length == size)
                        && "video/mp4".equalsIgnoreCase(connection.getContentType())) return;
            }
        } catch (IOException ignored) {
        } finally {
            if (connection != null) connection.disconnect();
        }
        throw TkOpenApiException.unavailable("BUSINESS_DIRECT_VIDEO_UNAVAILABLE", "Direct video is not readable with the expected size and type");
    }

    @Data
    public static class VideoUrl {
        private String url;
        private long fileSize;
    }

    private MediaView saveMedia(Connection connection, String type, MultipartFile file) {
        String url;
        try {
            url = center.uploadScopedMedia(file, connection.tenant, connection.company).getUrl();
        } catch (RuntimeException ex) {
            throw TkOpenApiException.unavailable("BUSINESS_STORAGE_UNAVAILABLE", "Business media upload failed");
        }
        return recordMedia(connection, TkOpenApiIds.next("bizmedia"), url, type);
    }

    String archiveVideo(Connection connection, MultipartFile file, String objectId) {
        try {
            return center.uploadScopedMedia(file, connection.tenant, connection.company, objectId).getUrl();
        } catch (RuntimeException ex) {
            throw TkOpenApiException.unavailable("BUSINESS_STORAGE_UNAVAILABLE", "Business media upload failed");
        }
    }

    MediaView recordMedia(Connection connection, String id, String url, String type) {
        jdbc.update("INSERT INTO tk_business_open_media (media_id,connection_id,media_url,media_type) VALUES (?,?,?,?)",
                id, connection.id, url, type);
        return new MediaView(id, type);
    }

    public Task create(String query, Publish request, String headerKey) {
        Scope scope = scope(query, "publish");
        if (request.ossVideoUrl != null) requireDirectVideoClient(scope);
        Connection connection = connection(scope, request.connectionId);
        if (headerKey != null && !headerKey.equals(request.idempotencyKey)) throw invalid("Idempotency keys do not match");
        String invite = PURE.equals(request.operation) ? null : officialInvite(request.officialInviteLink);
        List<String> ids = request.mediaIds == null ? Collections.emptyList() : new ArrayList<>(request.mediaIds);
        boolean linking = LINK.equals(request.operation);
        String type = request.mediaType == null ? "VIDEO" : request.mediaType;
        int sources = (ids.isEmpty() ? 0 : 1) + (request.generationTaskId == null ? 0 : 1)
                + (request.verifiedVideoUrl == null ? 0 : 1) + (request.ossVideoUrl == null ? 0 : 1);
        if ((request.options != null && !PURE.equals(request.operation))
                || (!"VIDEO".equals(type) && (request.generationTaskId != null || request.verifiedVideoUrl != null || request.ossVideoUrl != null))) {
            throw invalid("Publishing options apply to organic publishing; external video sources require VIDEO");
        }
        if (linking) {
            if (sources != 0 || request.postId == null || request.mediaType != null || request.caption != null) {
                throw invalid("Existing link requires postId and invitation only");
            }
        } else if (sources != 1 || ("VIDEO".equals(type) && ids.size() > 1) || request.postId != null
                || (ATTACH.equals(request.operation) && !"VIDEO".equals(type))
                || (PURE.equals(request.operation) && request.officialInviteLink != null)) {
            throw invalid("Invalid media, invitation or postId for this publishing operation");
        }
        String caption = trim(request.caption);
        if (request.options != null) {
            PublishOptions o = request.options;
            boolean photo = "PHOTO".equals(type);
            if ((photo && (o.isAiGenerated != null || o.disableDuet != null || o.disableStitch != null
                    || o.thumbnailOffset != null || o.customThumbnailMediaId != null))
                    || (!photo && (o.photoCoverIndex != null || o.autoAddMusic != null || o.title != null || o.privacyLevel != null))
                    || (o.photoCoverIndex != null && o.photoCoverIndex >= ids.size())
                    || (o.thumbnailOffset != null && o.customThumbnailMediaId != null)) {
                throw invalid("Options do not match the selected media type");
            }
        }
        List<Object> fingerprint = new ArrayList<>(Arrays.asList(connection.id, ids, invite, caption, request.postId, type));
        if (request.options != null || sources == 1 && ids.isEmpty()) {
            fingerprint.addAll(Arrays.asList(request.generationTaskId, request.verifiedVideoUrl, request.options));
        }
        URI direct = request.ossVideoUrl == null ? null : center.mapOpenOssVideo(request.ossVideoUrl);
        if (direct != null) fingerprint.add(direct.toASCIIString());
        String kind = request.options != null && Boolean.TRUE.equals(request.options.draft) ? DRAFT : request.operation;
        return submissions.submit(connection.owner(), request.idempotencyKey, kind, fingerprint,
                () -> {
                    if (direct == null) return resolveMedia(connection, request, ids, type);
                    verifyDirectVideo(direct, 0);
                    return Collections.singletonList(direct.toASCIIString());
                }, invite, caption, request.postId, type,
                request.options, () -> request.options == null || request.options.customThumbnailMediaId == null ? null
                        : mediaUrls(connection, Collections.singletonList(request.options.customThumbnailMediaId), "PHOTO").get(0));
    }

    private List<String> resolveMedia(Connection c, Publish request, List<String> ids, String type) {
        if (request.generationTaskId == null && request.verifiedVideoUrl == null) return mediaUrls(c, ids, type);
        Long generation = request.generationTaskId == null ? null : Long.valueOf(request.generationTaskId);
        if (generation != null && jdbc.queryForList("SELECT generation_id FROM tk_business_open_ready_video"
                + " WHERE connection_id=? AND generation_id=?", Long.class, c.id, generation).isEmpty()) throw missing();
        if (generation == null) {
            boolean mapped = jdbc.queryForList("SELECT media_id FROM tk_business_open_media WHERE connection_id=?"
                    + " AND media_type='VIDEO' AND BINARY media_url=BINARY ?", String.class, c.id, request.verifiedVideoUrl).size() > 0;
            if (!mapped) throw missing();
            return Collections.singletonList(request.verifiedVideoUrl);
        }
        return Collections.singletonList(TenantUtils.execute(c.tenant,
                () -> center.resolveAttachmentVideo(generation, null, c.tenant, c.company)));
    }

    public Task status(String query, String id) {
        Scope scope = scope(query, "publish");
        List<String> connectionIds = jdbc.queryForList("SELECT connection_id FROM tk_business_open_connection c"
                + " JOIN tk_business_submission s ON c.account_id=s.account_id AND c.tenant_id=s.tenant_id"
                + " AND c.company_id=s.company_id WHERE s.id=? AND s.owner_key=? AND c.client_id=? AND c.workspace_id=?"
                + " AND c.enabled=1" + scope.ownerCondition(), String.class, id, scope.key(), scope.client, scope.workspace);
        if (connectionIds.size() != 1) throw missing();
        return submissions.status(connection(scope, connectionIds.get(0)).owner(), id);
    }

    private List<String> mediaUrls(Connection connection, List<String> ids, String type) {
        List<String> urls = new ArrayList<>();
        for (String id : ids) {
            List<String> rows = jdbc.queryForList("SELECT media_url FROM tk_business_open_media WHERE media_id=?"
                    + " AND connection_id=? AND media_type=?", String.class, id, connection.id, type);
            if (rows.size() != 1) throw missing();
            urls.add(rows.get(0));
        }
        return urls;
    }

    private ConnectionView view(Connection connection) {
        try {
            TkTiktokBusinessAccountDO account = submissions.account(connection.owner());
            return new ConnectionView(connection.id, account.getDisplayName(), account.getUsername(), "AUTHORIZED",
                    cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules.hasPublishScope(account.getScopes()),
                    cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules.hasScope(account.getScopes(), "video.upload"));
        } catch (TkOpenApiException ex) {
            return new ConnectionView(connection.id, null, null, "UNAVAILABLE", false, false);
        }
    }

    Connection connection(Scope scope, String id) {
        return jdbc.query(OWNED + scope.ownerCondition() + " AND connection_id=?", CONNECTION, scope.client, scope.workspace, id)
                .stream().findFirst().orElseThrow(TkBusinessSubmissionService::missing);
    }

    static Scope scope(String query, String permission) {
        TkOpenApiPrincipal principal = TkOpenApiContext.getPrincipal();
        if (principal == null) throw TkOpenApiException.unauthorized("OPEN_API_AUTH_HEADER_MISSING", "HMAC is required");
        if (!principal.hasPermission("tiktok-business." + permission)) {
            throw TkOpenApiException.forbidden("OPEN_API_PERMISSION_DENIED", "Business permission is not granted");
        }
        if (TkOpenApiContext.isBusinessRelay()) {
            if (query != null && !query.isEmpty()) throw invalid("This v2 operation does not accept query parameters");
            return new Scope(principal.getClientId(), RELAY);
        }
        if (query == null || !query.matches("workspaceId=[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw invalid("Supply exactly one lowercase workspaceId in the signed query");
        }
        return new Scope(principal.getClientId(), query.substring(12));
    }

    static boolean matchesMedia(String type, byte[] content) {
        if ("PHOTO".equals(type)) return content.length > 3 && content[0] == (byte) 0xff
                && content[1] == (byte) 0xd8 && content[2] == (byte) 0xff;
        return "VIDEO".equals(type) && content.length >= 12 && content[4] == 'f'
                && content[5] == 't' && content[6] == 'y' && content[7] == 'p';
    }

    private static final RowMapper<Connection> CONNECTION = (rs, i) -> new Connection(rs.getString("connection_id"),
            new Scope(rs.getString("client_id"), rs.getString("workspace_id")), rs.getLong("tenant_id"),
            rs.getLong("company_id"), rs.getLong("account_id"));

    @RequiredArgsConstructor
    static class Scope {
        final String client, workspace;
        boolean relay() { return RELAY.equals(workspace); }
        String ownerCondition() { return relay() ? RELAY_OWNER : WORKSPACE_ALLOWED; }
        String key() { return "open:" + client + ":" + workspace; }
    }

    @RequiredArgsConstructor
    static class Connection {
        final String id;
        final Scope scope;
        final long tenant, company, account;
        Owner owner() { return new Owner(scope.key(), tenant, company, account); }
    }

    @lombok.Value
    public static class ConnectionView { String connectionId, displayName, username, authorization; boolean canPublish, canDraft; }

    @lombok.Value
    public static class MediaView { String mediaId, mediaType; }

    @Data
    public static class Publish {
        @NotBlank @Pattern(regexp = "bizconn_[0-9a-f]{32}") private String connectionId;
        @NotBlank @Pattern(regexp = "PUBLISH|PUBLISH_AND_ATTACH|LINK_EXISTING") private String operation;
        @Pattern(regexp = "VIDEO|PHOTO") private String mediaType;
        @Size(max = 35) private List<@NotBlank @Pattern(regexp = "bizmedia_[0-9a-f]{32}") String> mediaIds;
        @Size(max = 2048) private String officialInviteLink;
        @Pattern(regexp = "[0-9]{1,32}") private String postId;
        @Size(max = 4000) private String caption;
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{1,128}") private String idempotencyKey;
        @Pattern(regexp = "[1-9][0-9]{0,17}") private String generationTaskId;
        @Size(max = 2048) private String verifiedVideoUrl;
        @Size(max = 2048) private String ossVideoUrl;
        @javax.validation.Valid private PublishOptions options;
    }

    @Data
    public static class PublishOptions {
        private Boolean draft, isAiGenerated, autoAddMusic, disableComment, disableDuet, disableStitch;
        @Size(max = 200) String title, locationName;
        @Pattern(regexp = "[0-9]{1,32}") String locationId;
        @Pattern(regexp = "PUBLIC_TO_EVERYONE|MUTUAL_FOLLOW_FRIENDS|FOLLOWER_OF_CREATOR|SELF_ONLY") String privacyLevel;
        @javax.validation.constraints.Min(0) Integer photoCoverIndex;
        @javax.validation.constraints.Min(0) Integer thumbnailOffset;
        @Pattern(regexp = "bizmedia_[0-9a-f]{32}") String customThumbnailMediaId;
        @Size(max = 10) List<@NotBlank @Size(max = 100) String> hashtags;
    }

    @RequiredArgsConstructor
    static class BinaryMedia implements MultipartFile {
        final String type;
        final byte[] content;
        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return "PHOTO".equals(type) ? "media.jpg" : "media.mp4"; }
        @Override public String getContentType() { return "PHOTO".equals(type) ? "image/jpeg" : "video/mp4"; }
        @Override public boolean isEmpty() { return content.length == 0; }
        @Override public long getSize() { return content.length; }
        @Override public byte[] getBytes() { return content; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
        @Override public void transferTo(File dest) throws IOException { Files.write(dest.toPath(), content); }
    }
}
