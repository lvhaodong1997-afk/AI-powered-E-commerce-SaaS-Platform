package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.framework.openapi.*;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.Owner;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.Task;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
import java.io.*;
import java.nio.file.Files;
import java.util.*;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.*;

@Service
@RequiredArgsConstructor
public class TkBusinessOpenService {
    private static final String OWNED = "SELECT * FROM tk_business_open_connection WHERE client_id=? AND workspace_id=? AND enabled=1";
    private final JdbcTemplate jdbc;
    private final TkBusinessSubmissionService submissions;
    private final TkTiktokBusinessCenterServiceImpl center;

    public List<ConnectionView> connections(String query) {
        Scope scope = scope(query, "auth");
        return jdbc.query(OWNED + " ORDER BY connection_id LIMIT 100", CONNECTION, scope.client, scope.workspace)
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
        String url;
        try {
            url = center.uploadScopedMedia(new BinaryMedia(type, content), connection.tenant, connection.company).getUrl();
        } catch (RuntimeException ex) {
            throw TkOpenApiException.unavailable("BUSINESS_STORAGE_UNAVAILABLE", "Business media upload failed");
        }
        String id = TkOpenApiIds.next("bizmedia");
        jdbc.update("INSERT INTO tk_business_open_media (media_id,connection_id,media_url,media_type) VALUES (?,?,?,?)",
                id, connection.id, url, type);
        return new MediaView(id, type);
    }

    public Task create(String query, Publish request, String headerKey) {
        Connection connection = connection(scope(query, "publish"), request.connectionId);
        if (headerKey != null && !headerKey.equals(request.idempotencyKey)) throw invalid("Idempotency keys do not match");
        String invite = PURE.equals(request.operation) ? null : officialInvite(request.officialInviteLink);
        List<String> ids = request.mediaIds == null ? Collections.emptyList() : new ArrayList<>(request.mediaIds);
        boolean linking = LINK.equals(request.operation);
        String type = request.mediaType == null ? "VIDEO" : request.mediaType;
        if (linking) {
            if (!ids.isEmpty() || request.postId == null || request.mediaType != null || request.caption != null) {
                throw invalid("Existing link requires postId and invitation only");
            }
        } else if (ids.isEmpty() || ("VIDEO".equals(type) && ids.size() != 1) || request.postId != null
                || (ATTACH.equals(request.operation) && !"VIDEO".equals(type))
                || (PURE.equals(request.operation) && request.officialInviteLink != null)) {
            throw invalid("Invalid media, invitation or postId for this publishing operation");
        }
        String caption = trim(request.caption);
        return submissions.submit(connection.owner(), request.idempotencyKey, request.operation,
                Arrays.asList(connection.id, ids, invite, caption, request.postId, type),
                () -> mediaUrls(connection, ids, type), invite, caption, request.postId, type);
    }

    public Task status(String query, String id) {
        Scope scope = scope(query, "publish");
        List<String> connectionIds = jdbc.queryForList("SELECT connection_id FROM tk_business_open_connection c"
                + " JOIN tk_business_submission s ON c.account_id=s.account_id AND c.tenant_id=s.tenant_id"
                + " AND c.company_id=s.company_id WHERE s.id=? AND s.owner_key=? AND c.client_id=? AND c.workspace_id=?"
                + " AND c.enabled=1", String.class, id, scope.key(), scope.client, scope.workspace);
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
                    cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules.hasPublishScope(account.getScopes()));
        } catch (TkOpenApiException ex) {
            return new ConnectionView(connection.id, null, null, "UNAVAILABLE", false);
        }
    }

    private Connection connection(Scope scope, String id) {
        return jdbc.query(OWNED + " AND connection_id=?", CONNECTION, scope.client, scope.workspace, id)
                .stream().findFirst().orElseThrow(TkBusinessSubmissionService::missing);
    }

    static Scope scope(String query, String permission) {
        TkOpenApiPrincipal principal = TkOpenApiContext.getPrincipal();
        if (principal == null) throw TkOpenApiException.unauthorized("OPEN_API_AUTH_HEADER_MISSING", "HMAC is required");
        if (!principal.hasPermission("tiktok-business." + permission)) {
            throw TkOpenApiException.forbidden("OPEN_API_PERMISSION_DENIED", "Business permission is not granted");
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
        String key() { return "open:" + client + ":" + workspace; }
    }

    @RequiredArgsConstructor
    private static class Connection {
        final String id;
        final Scope scope;
        final long tenant, company, account;
        Owner owner() { return new Owner(scope.key(), tenant, company, account); }
    }

    @lombok.Value
    public static class ConnectionView { String connectionId, displayName, username, authorization; boolean canPublish; }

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
    }

    @RequiredArgsConstructor
    private static class BinaryMedia implements MultipartFile {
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
