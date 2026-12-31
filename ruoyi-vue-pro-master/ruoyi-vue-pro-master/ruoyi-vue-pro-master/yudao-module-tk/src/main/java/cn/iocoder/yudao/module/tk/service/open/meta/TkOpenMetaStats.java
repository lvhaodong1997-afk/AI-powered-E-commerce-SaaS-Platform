package cn.iocoder.yudao.module.tk.service.open.meta;

import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.social.TkSocialPublishDetailDO;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.social.platform.TkSocialPlatformClient;
import cn.iocoder.yudao.module.tk.service.social.platform.TkSocialPlatformException;
import cn.iocoder.yudao.module.tk.service.social.stats.TkSocialStatsCollector;
import cn.iocoder.yudao.module.tk.service.social.stats.TkSocialStatsMetric;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import static cn.iocoder.yudao.module.tk.service.open.meta.TkOpenMetaAuth.*;

/** Live reads only. Open connections and tasks never enter the tenant statistics queue. */
@Service
@RequiredArgsConstructor
public class TkOpenMetaStats {
    private static final int MAX_TASKS = 5;
    private static final Set<String> CDN_IMAGE_KEYS = new HashSet<>(Arrays.asList(
            "oh", "oe", "stp", "efg", "ccb", "edm", "ig_cache_key",
            "_nc_cat", "_nc_sid", "_nc_ohc", "_nc_oc", "_nc_ht", "_nc_zt", "_nc_gid",
            "_nc_eui2", "_nc_rid", "_nc_ad", "_nc_cid", "_nc_cb"));
    private static final Pattern CREDENTIAL_MARKER = Pattern.compile(
            "token|bearer|secret|authorization|password|api[_-]?key|signed[_-]?request", Pattern.CASE_INSENSITIVE);
    private final JdbcTemplate db;
    private final TkOpenMetaAccess access;
    private final TkOpenMetaAuth auth;
    private final TkSocialPlatformClient provider;
    private final Semaphore slots = new Semaphore(4);

    public Map<String, Object> connection(String platform, String id) {
        TkOpenMetaAccess.Scope scope = access.require(platform, "auth");
        return bounded(reader -> {
            Connection connection = load(scope, id, reader);
            verifyIdentity(connection);
            String external = connection.account.getExternalAccountId();
            Map<String, Object> data = result("workspaceId", scope.workspaceId, "connectionId", id,
                    "externalAccountId", external, "metrics", metrics(connection.collector.account(connection.account, connection.token)));
            String username = field(connection, external, "username");
            if (username != null && username.matches("[A-Za-z0-9._]{1,100}")) data.put("username", username);
            if (TkOpenMetaAccess.INSTAGRAM.equals(platform)) {
                String type = field(connection, external, "account_type");
                if (Arrays.asList("BUSINESS", "MEDIA_CREATOR", "CREATOR").contains(type)) data.put("accountType", type);
                image(data, "avatarUrl", field(connection, external, "profile_picture_url"));
            } else {
                data.put("accountType", "FACEBOOK_PAGE");
                image(data, "avatarUrl", field(connection, external, "picture", "data", "url"));
            }
            return data;
        });
    }

    public Map<String, Object> task(String platform, String id) {
        return batch(platform, Collections.singletonList(id)).get(0);
    }

    public List<Map<String, Object>> batch(String platform, List<String> ids) {
        TkOpenMetaAccess.Scope scope = access.require(platform, "publish");
        if (ids == null || ids.isEmpty() || ids.size() > MAX_TASKS || new HashSet<>(ids).size() != ids.size()
                || ids.stream().anyMatch(id -> id == null || !id.matches("metatask_[0-9a-f]{32}")))
            throw TkOpenApiException.badRequest("META_TASK_IDS_INVALID", "Provide 1 to 5 distinct Meta task IDs");
        return bounded(reader -> {
            List<Map<String, Object>> tasks = new ArrayList<>();
            Map<String, Connection> connections = new LinkedHashMap<>();
            // Authorize the entire batch locally before spending provider quota.
            for (String id : ids) {
                Map<String, Object> row = one(db.queryForList("SELECT id, connection_id, status, media_type, "
                        + "provider_media_id, provider_post_id FROM tk_open_meta_task" + SCOPED, scope.args(id)));
                if (row == null) throw TkOpenApiException.notFound("META_TASK_NOT_FOUND", "Publish task not found");
                if (!"SUCCESS".equals(row.get("status")))
                    throw TkOpenApiException.conflict("META_TASK_NOT_PUBLISHED", "Task has not been published successfully");
                String connectionId = str(row, "connection_id");
                Connection connection = connections.computeIfAbsent(connectionId, key -> load(scope, key, reader));
                String post = str(row, "provider_post_id");
                if (post != null && post.contains("_") && !post.startsWith(connection.account.getExternalAccountId() + "_"))
                    throw TkOpenApiException.conflict("META_IDENTITY_MISMATCH", "Published post does not match the connection");
                tasks.add(row);
            }
            connections.values().forEach(this::verifyIdentity);
            List<Map<String, Object>> data = new ArrayList<>();
            for (Map<String, Object> row : tasks) {
                data.add(insights(scope, row, connections.get(str(row, "connection_id"))));
            }
            return data;
        });
    }

    private Connection load(TkOpenMetaAccess.Scope scope, String id, TkSocialPlatformClient reader) {
        if (id == null || !id.matches("metaconn_[0-9a-f]{32}"))
            throw TkOpenApiException.notFound("META_CONNECTION_NOT_FOUND", "Connection not found");
        Map<String, Object> row = auth.connection(scope, id);
        String external = str(row, "external_id");
        if (external == null || !external.matches("[0-9]{1,100}") || row.get("token_cipher") == null)
            throw reauth();
        TkSocialAccountDO account = new TkSocialAccountDO();
        account.setPlatform(TkOpenMetaAccess.provider(scope.platform));
        account.setExternalAccountId(external);
        try {
            String token = auth.token(scope, row);
            if (token == null || token.trim().isEmpty()) throw reauth();
            return new Connection(account, token, reader);
        } catch (IllegalStateException unavailable) {
            throw reauth();
        }
    }

    private void verifyIdentity(Connection connection) {
        try {
            String identity = connection.reader.statisticsIdentity(connection.account.getPlatform(), connection.token);
            if (!connection.account.getExternalAccountId().equals(identity)) throw reauth();
        } catch (TkSocialPlatformException ex) {
            if (ex.isReauthRequired()) throw reauth();
            throw TkOpenApiException.unavailable("META_IDENTITY_UNAVAILABLE", "Cannot verify connection identity");
        }
    }

    private Map<String, Object> insights(TkOpenMetaAccess.Scope scope, Map<String, Object> row, Connection connection) {
        String type = str(row, "media_type");
        String media = str(row, "provider_media_id"), post = str(row, "provider_post_id");
        TkSocialPublishDetailDO detail = new TkSocialPublishDetailDO();
        detail.setStatus(str(row, "status"));
        detail.setPlatform(connection.account.getPlatform());
        if (media != null && media.matches("[0-9]{1,100}")) detail.setExternalMediaId(media);
        if (post != null && post.matches("[0-9]{1,100}(_[0-9]{1,100})?")) detail.setExternalPostId(post);
        Map<String, Object> data = result("workspaceId", scope.workspaceId, "connectionId", row.get("connection_id"),
                "taskId", row.get("id"), "metrics", metrics(connection.collector.openMedia(connection.account, detail, connection.token, type)));
        if (detail.getExternalPostId() != null) data.put("providerPostId", post);
        if (detail.getExternalMediaId() != null) data.put("providerMediaId", media);

        boolean instagram = TkOpenMetaAccess.INSTAGRAM.equals(scope.platform);
        boolean video = "VIDEO".equals(type);
        String object = instagram || video || detail.getExternalPostId() == null
                ? detail.getExternalMediaId() : detail.getExternalPostId();
        if (object != null) {
            publishedAt(data, field(connection, object, instagram ? "timestamp" : "created_time"));
            if (!"TEXT".equals(type)) {
                String cover = instagram ? (video ? "thumbnail_url" : "media_url") : (video ? "picture" : "full_picture");
                image(data, "coverUrl", field(connection, object, cover));
            }
        }
        return data;
    }

    private String field(Connection connection, String id, String name, String... path) {
        try {
            JsonNode node = connection.reader.statisticsFields(connection.account.getPlatform(), id, connection.token, name).path(name);
            for (String part : path) node = node.path(part);
            String value = node.textValue();
            if (value == null || value.contains(connection.token)) return null;
            // CDN base64 padding is the only escape accepted by safeImageQuery.
            if (value.indexOf('%') >= 0 && value.replace("%3D", "=").replace("%3d", "=").contains(connection.token)) return null;
            return value;
        } catch (TkSocialPlatformException missing) {
            return null;
        }
    }

    private static List<Map<String, Object>> metrics(List<TkSocialStatsMetric> values) {
        List<Map<String, Object>> data = new ArrayList<>();
        for (TkSocialStatsMetric m : values) {
            Map<String, Object> item = result("key", m.getKey(), "value", m.getValue() == null ? NullNode.instance : m.getValue(),
                    "availability", m.getAvailability());
            if (m.getSourceMetric() != null) item.put("sourceMetric", m.getSourceMetric());
            data.add(item);
        }
        return data;
    }

    private static void publishedAt(Map<String, Object> data, String time) {
        if (time == null || time.length() > 64) return;
        try {
            String normalized = time.replaceFirst("([+-][0-9]{2})([0-9]{2})$", "$1:$2");
            data.put("publishedAt", OffsetDateTime.parse(normalized).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        } catch (DateTimeParseException ignored) { /* No local time, inferred timezone or task scheduling timestamp. */ }
    }

    private static void image(Map<String, Object> data, String name, String value) {
        if (value == null || value.length() > 2048) return;
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if ("https".equals(uri.getScheme()) && host != null && uri.getRawUserInfo() == null && uri.getPort() == -1
                    && uri.getRawFragment() == null && safeImageQuery(uri.getRawQuery())
                    && (host.endsWith(".fbcdn.net") || host.endsWith(".cdninstagram.com"))
                    && uri.getRawPath().matches("/[a-zA-Z0-9_./-]+")) data.put(name, value);
        } catch (IllegalArgumentException ignored) { /* Omit malformed or credential-bearing URLs. */ }
    }

    private static boolean safeImageQuery(String query) {
        if (query == null) return true;
        // Validate the raw pairs without rebuilding the signed URL or accepting encoded delimiters.
        Set<String> seen = new HashSet<>();
        for (String pair : query.split("&", -1)) {
            int separator = pair.indexOf('=');
            if (separator < 1) return false;
            String key = pair.substring(0, separator);
            if (!CDN_IMAGE_KEYS.contains(key) || !seen.add(key)) return false;
            String value = pair.substring(separator + 1);
            if (CREDENTIAL_MARKER.matcher(value).find()) return false;
            if ("ig_cache_key".equals(key)) {
                if (!value.matches("[A-Za-z0-9_-]+(?:=|%3[Dd]){0,2}(?:\\.[A-Za-z0-9_.-]+)?")) return false;
            } else if ("efg".equals(key) || "edm".equals(key) || "oh".equals(key)) {
                if (!value.matches("[A-Za-z0-9._~-]+(?:=|%3[Dd]){0,2}")) return false;
            } else if (!value.matches("[A-Za-z0-9._~-]+")) return false;
        }
        return true;
    }

    private <T> T bounded(Function<TkSocialPlatformClient, T> read) {
        if (!slots.tryAcquire()) throw TkOpenApiException.tooManyRequests("META_STATS_BUSY", "Too many statistics reads");
        try {
            // Stop starting Graph calls after the budget. In-flight reads retain the transport's own timeouts.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            return read.apply(provider.statisticsReader(() -> {
                if (System.nanoTime() - deadline >= 0)
                    throw TkOpenApiException.unavailable("META_STATS_TIMEOUT", "Statistics request timed out");
            }));
        } finally {
            slots.release();
        }
    }

    private static TkOpenApiException reauth() {
        return TkOpenApiException.conflict("META_REAUTH_REQUIRED", "Connection is no longer authorized");
    }

    private static class Connection {
        final TkSocialAccountDO account;
        final String token;
        final TkSocialPlatformClient reader;
        final TkSocialStatsCollector collector;

        Connection(TkSocialAccountDO account, String token, TkSocialPlatformClient reader) {
            this.account = account;
            this.token = token;
            this.reader = reader;
            this.collector = new TkSocialStatsCollector(reader);
        }
    }
}
