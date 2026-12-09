package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.crypto.digest.DigestUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkGenerationTaskMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAccountMapper;
import cn.iocoder.yudao.module.tk.enums.TkGenerationStatusEnum;
import cn.iocoder.yudao.module.tk.framework.openapi.TkBusinessOpenOperation;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmTokenCipher;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenService.BinaryMedia;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenService.Connection;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessCenterServiceImpl.AccountContext;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService.*;

@Service
@RequiredArgsConstructor
public class TkBusinessOpenOperations {
    private final TkBusinessOpenService business;
    private final TkBusinessSubmissionService submissions;
    private final TkTiktokBusinessCenterServiceImpl center;
    private final TkTiktokBusinessTokenService tokens;
    private final TkTiktokBusinessApiClient api;
    private final TkTiktokTtoTcmTokenCipher cipher;
    private final TkTiktokTtoTcmAccountMapper brands;
    private final TkGenerationTaskMapper generations;
    private final JdbcTemplate jdbc;

    public Object read(String workspace, String connectionId, TkBusinessOpenOperation operation, Map<String, String> input) {
        Connection c = authorize(workspace, connectionId, operation);
        TkTiktokBusinessAccountDO account = submissions.account(c.owner());
        switch (operation) {
            case JOIN_STATUS:
                if (!c.scope.relay()) throw missing();
                return center.relayJoinStatus(account, officialInvite(input.get("officialInviteLink")));
            case TOKEN_INFO:
                Map<String, Object> info = new LinkedHashMap<>();
                info.put("scopes", account.getScopes());
                info.put("tokenStatus", account.getTokenStatus());
                info.put("accessTokenExpiresAt", account.getAccessTokenExpireTime());
                info.put("refreshTokenExpiresAt", account.getRefreshTokenExpireTime());
                return info;
            case READY_VIDEOS:
                List<Map<String, Object>> videos = new ArrayList<>();
                for (Long id : jdbc.queryForList("SELECT generation_id FROM tk_business_open_ready_video WHERE connection_id=?"
                        + " ORDER BY generation_id DESC LIMIT ? OFFSET ?", Long.class, c.id, size(input), offset(input))) {
                    TkGenerationTaskDO task = TenantUtils.execute(c.tenant, () -> generations.selectById(id));
                    if (task != null && Objects.equals(task.getTenantId(), c.tenant) && Objects.equals(task.getCompanyId(), c.company)
                            && TkGenerationStatusEnum.SUCCESS.equals(task.getStatus()) && task.getOutputUrl() != null) {
                        Map<String, Object> video = new LinkedHashMap<>();
                        video.put("generationTaskId", id.toString());
                        video.put("title", task.getTitle() == null ? task.getScriptTitle() : task.getTitle());
                        video.put("createdAt", task.getCreateTime());
                        videos.add(video);
                    }
                }
                return videos;
            case HISTORY: return submissions.history(c.owner(), size(input), offset(input));
            case PREREQUISITES:
                return Collections.singletonMap("officialInviteReady", brand(c, input.get("brandConnectionId")).isPresent());
            case CAMPAIGNS:
                int campaignPage = page(input), campaignSize = number(input, "pageSize", 5, 1, 5);
                TkTiktokTtoTcmAccountDO b = brand(c, input.get("brandConnectionId")).orElseThrow(() -> TkOpenApiException.forbidden(
                        "BUSINESS_TCM_NOT_BOUND", c.scope.relay() ? "Supply an authorized brandConnectionId" : "Bind an authorized brand account to this connection"));
                return provider(() -> official(api.listTcmCampaigns(cipher.decrypt(b.getAccessTokenCipher()),
                        b.getTtoTcmAccountId(), null, null, campaignPage, campaignSize)));
            default: break;
        }
        AccountContext ctx = context(c, account);
        switch (operation) {
            case PROFILE: return provider(() -> data(center.getProfile(ctx)));
            case INSIGHTS:
                String from = day(input.get("startDate")), to = day(input.get("endDate"));
                if (from == null ^ to == null || from != null && from.compareTo(to) > 0) throw invalid("Invalid date range");
                return provider(() -> data(center.getInsights(ctx, from, to)));
            case SETTINGS: return provider(() -> data(center.getVideoSettings(ctx)));
            case HASHTAGS:
                String keyword = need(input, "keyword", 200), language = optional(input, "language", 20);
                return provider(() -> data(center.suggestHashtags(ctx, keyword, language)));
            case LOCATIONS:
                String location = need(input, "query", 200);
                return provider(() -> data(center.searchLocations(ctx, location)));
            case VIDEOS: return paged(input, p -> data(center.listVideos(ctx, p)));
            case COMMENTS:
            case REPLIES:
                Map<String, String> commentQuery = pagination(input);
                commentQuery.put("video_id", id(input, "videoId"));
                if (operation == TkBusinessOpenOperation.REPLIES) commentQuery.put("comment_id", id(input, "commentId"));
                return provider(() -> data(operation == TkBusinessOpenOperation.REPLIES
                        ? center.listCommentReplies(ctx, commentQuery) : center.listComments(ctx, commentQuery)));
            case TRENDING:
                Boolean personalized = bool(input, "personalized");
                return provider(() -> data(center.trendingSearch(ctx, personalized)));
            case KEYWORDS:
                String query = need(input, "query", 200);
                Boolean forAccount = bool(input, "personalized");
                return provider(() -> data(center.recommendedKeywords(ctx, query, forAccount)));
            case SPARK_STATUS:
                String item = id(input, "itemId");
                return provider(() -> data(center.getSparkStatus(ctx, item)));
            case SPARK_RECOMMEND: return paged(input, p -> data(center.recommendSparkVideos(ctx, p)));
            case LINK_REQUESTS:
                String invite = officialInvite(input.get("officialInviteLink"));
                return provider(() -> official(api.creatorLinkRequests(ctx.accessToken, ctx.openId, invite)));
            default: throw missing();
        }
    }

    public Object write(String workspace, String connectionId, TkBusinessOpenOperation operation, String key,
                        Map<String, String> input) {
        Connection c = authorize(workspace, connectionId, operation);
        if (operation == TkBusinessOpenOperation.DISCONNECT) {
            jdbc.update("UPDATE tk_business_open_connection SET enabled=0 WHERE connection_id=? AND client_id=? AND workspace_id=?",
                    c.id, c.scope.client, c.scope.workspace);
            return Collections.singletonMap("state", "DISCONNECTED");
        }
        AccountContext ctx = context(c, submissions.account(c.owner()));
        Supplier<Object> action;
        switch (operation) {
            case COMMENT:
            case REPLY:
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("video_id", id(input, "videoId"));
                if (operation == TkBusinessOpenOperation.REPLY) body.put("comment_id", id(input, "commentId"));
                String text = optional(input, "text", 1000), image = optional(input, "imageUri", 512);
                if (text == null && image == null) throw invalid("Provide text or imageUri");
                if (text != null) body.put("text", text);
                if (image != null) {
                    int width = number(input, "imageWidth", 0, 1, 9999);
                    int height = number(input, "imageHeight", 0, 1, 9999);
                    if (width == 0 || height == 0) throw invalid("imageWidth and imageHeight are required with imageUri");
                    body.put("image_uri", image);
                    body.put("image_width", width);
                    body.put("image_height", height);
                } else if (input.containsKey("imageWidth") || input.containsKey("imageHeight")) {
                    throw invalid("Image dimensions require imageUri");
                }
                action = () -> data(operation == TkBusinessOpenOperation.REPLY
                        ? center.createCommentReply(ctx, body) : center.createComment(ctx, body));
                break;
            case LIKE:
                String likedId = id(input, "commentId"), likeAction = choice(input, "action", "LIKE", "UNLIKE");
                action = () -> data(center.likeComment(ctx, likedId, likeAction));
                break;
            case HIDE:
                String hiddenId = id(input, "commentId"), videoId = id(input, "videoId");
                String hideAction = choice(input, "action", "HIDE", "UNHIDE");
                action = () -> data(center.hideComment(ctx, hiddenId, videoId, hideAction));
                break;
            case DELETE_COMMENT:
                String deletedId = id(input, "commentId");
                action = () -> data(center.deleteComment(ctx, deletedId));
                break;
            case SPARK_SETTING:
                String settingId = id(input, "itemId");
                Boolean enabled = bool(input, "adPromotable");
                if (enabled == null) throw invalid("adPromotable is required");
                Integer settingDays = days(input);
                action = () -> data(center.updateSparkSetting(ctx, settingId, enabled, settingDays));
                break;
            case SPARK_AUTHORIZE:
                String authId = id(input, "itemId");
                Integer authDays = days(input);
                action = () -> data(center.createSparkAuthorize(ctx, authId, authDays));
                break;
            case SPARK_DELETE:
                String sparkId = id(input, "itemId");
                action = () -> data(center.deleteSparkAuthorize(ctx, sparkId));
                break;
            case JOIN:
                String invite = officialInvite(input.get("officialInviteLink"));
                action = () -> data(c.scope.relay() ? center.joinRelayCampaign(ctx, invite) : center.joinCampaign(ctx, invite));
                break;
            case CONFIRM:
                Map<String, Object> confirm = new LinkedHashMap<>();
                confirm.put("creator_id", ctx.openId);
                confirm.put("link_request_id", id(input, "linkRequestId"));
                confirm.put("action", choice(input, "action", "APPROVE", "REJECT"));
                action = () -> official(api.creatorConfirmLink(ctx.accessToken, confirm));
                break;
            default: throw missing();
        }
        return executeOnce(c, operation, key, DigestUtil.sha256Hex(JsonUtils.toJsonString(new TreeMap<>(input))), action);
    }

    public Object image(String workspace, String connectionId, String key, byte[] bytes) {
        TkBusinessOpenOperation op = TkBusinessOpenOperation.COMMENT_IMAGE;
        Connection c = authorize(workspace, connectionId, op);
        if (bytes == null || bytes.length > 8 * 1024 * 1024 || !TkBusinessOpenService.matchesMedia("PHOTO", bytes)) {
            throw invalid("Comment image must be JPEG, at most 8 MiB");
        }
        AccountContext ctx = context(c, submissions.account(c.owner()));
        return executeOnce(c, op, key, DigestUtil.sha256Hex(bytes),
                () -> data(center.uploadCommentImage(ctx, new BinaryMedia("PHOTO", bytes))));
    }

    private Object executeOnce(Connection c, TkBusinessOpenOperation operation, String key, String hash, Supplier<Object> call) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw invalid("Idempotency-Key is required");
        try {
            jdbc.update("INSERT INTO tk_business_open_action (connection_id,request_key,request_hash,operation,state)"
                    + " VALUES (?,?,?,?,'IN_FLIGHT')", c.id, key, hash, operation.name());
        } catch (DuplicateKeyException ex) {
            List<Map<String, Object>> existing = jdbc.queryForList("SELECT request_hash,operation,state FROM tk_business_open_action"
                    + " WHERE connection_id=? AND request_key=?", c.id, key);
            if (existing.size() != 1 || !hash.equals(existing.get(0).get("request_hash"))
                    || !operation.name().equals(existing.get(0).get("operation"))) {
                throw TkOpenApiException.conflict("BUSINESS_IDEMPOTENCY_CONFLICT", "Idempotency key already used");
            }
            return Collections.singletonMap("state", existing.get(0).get("state"));
        }
        Object result;
        try {
            result = call.get();
        } catch (RuntimeException ex) {
            setActionState(c, key, "UNKNOWN");
            throw TkOpenApiException.unavailable("BUSINESS_ACTION_UNKNOWN", "Check TikTok before any retry; do not replace the key");
        }
        setActionState(c, key, "SUCCEEDED");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", "SUCCEEDED");
        out.put("result", result);
        return out;
    }

    private void setActionState(Connection c, String key, String state) {
        jdbc.update("UPDATE tk_business_open_action SET state=? WHERE connection_id=? AND request_key=?", state, c.id, key);
    }

    private Connection authorize(String workspace, String id, TkBusinessOpenOperation op) {
        return business.connection(TkBusinessOpenService.scope(workspace == null ? null : "workspaceId=" + workspace, op.permission), id);
    }

    private AccountContext context(Connection c, TkTiktokBusinessAccountDO account) {
        String token = provider(() -> TenantUtils.execute(c.tenant, () -> tokens.getValidAccessToken(c.account)));
        if (token == null || token.isEmpty() || account.getOpenId() == null) {
            throw TkOpenApiException.forbidden("BUSINESS_ACCOUNT_UNAVAILABLE", "Account authorization is unavailable");
        }
        return new AccountContext(account, account.getOpenId(), token);
    }

    private Optional<TkTiktokTtoTcmAccountDO> brand(Connection c, String brandId) {
        List<Long> ids;
        if (c.scope.relay()) {
            if (brandId == null) return Optional.empty();
            if (!brandId.matches("bizbrand_[0-9a-f]{32}")) throw invalid("Invalid brandConnectionId");
            ids = jdbc.queryForList("SELECT account_id FROM tk_business_relay_brand WHERE client_id=? AND partition_id=? AND connection_id=?",
                    Long.class, c.scope.client, c.tenant, brandId);
        } else {
            ids = jdbc.queryForList("SELECT tcm_account_id FROM tk_business_open_brand WHERE connection_id=?", Long.class, c.id);
        }
        if (ids.size() != 1) return Optional.empty();
        TkTiktokTtoTcmAccountDO b = TenantUtils.execute(c.tenant, () -> brands.selectById(ids.get(0)));
        return Optional.ofNullable(b).filter(a -> Objects.equals(a.getTenantId(), c.tenant)
                && Objects.equals(a.getCompanyId(), c.company) && Integer.valueOf(0).equals(a.getStatus())
                && "AUTHORIZED".equals(a.getAuthStatus()) && "VALID".equals(a.getTokenStatus())
                && a.getAccessTokenCipher() != null && a.getTtoTcmAccountId() != null);
    }

    private static <T> T provider(Supplier<T> read) {
        try { return read.get(); }
        catch (RuntimeException ex) {
            throw TkOpenApiException.unavailable("BUSINESS_PROVIDER_UNAVAILABLE", "TikTok request failed; verify platform permissions");
        }
    }

    private static Object data(Map<String, Object> response) { return response.get("data"); }

    private static JsonNode official(JsonNode response) {
        if (TkTiktokBusinessApiClient.isBusinessError(response)) throw new IllegalStateException("TikTok rejected the operation");
        return response.get("data");
    }

    private static Object paged(Map<String, String> input, java.util.function.Function<Map<String, String>, Object> load) {
        Map<String, String> p = pagination(input);
        return provider(() -> load.apply(p));
    }

    private static Map<String, String> pagination(Map<String, String> input) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("max_count", String.valueOf(size(input)));
        String cursor = optional(input, "cursor", 128);
        if (cursor != null) p.put("cursor", cursor);
        return p;
    }

    private static int size(Map<String, String> input) { return number(input, "pageSize", 20, 1, 50); }
    private static int page(Map<String, String> input) { return number(input, "page", 1, 1, 200); }
    private static int offset(Map<String, String> input) { return (page(input) - 1) * size(input); }

    private static int number(Map<String, String> input, String name, int defaultValue, int min, int max) {
        String s = input.get(name);
        if (s == null) return defaultValue;
        if (!s.matches("[0-9]{1,4}")) throw invalid("Invalid " + name);
        int value = Integer.parseInt(s);
        if (value < min || value > max) throw invalid("Invalid " + name);
        return value;
    }

    private static Integer days(Map<String, String> input) {
        return input.containsKey("authorizationDays") ? Integer.valueOf(choice(input, "authorizationDays", "7", "30", "60", "365")) : null;
    }

    private static Boolean bool(Map<String, String> input, String field) {
        return input.containsKey(field) ? Boolean.valueOf(choice(input, field, "true", "false")) : null;
    }

    private static String choice(Map<String, String> input, String field, String... choices) {
        String value = input.get(field);
        if (!Arrays.asList(choices).contains(value)) throw invalid("Invalid " + field);
        return value;
    }

    private static String id(Map<String, String> input, String field) {
        String value = input.get(field);
        if (value == null || !value.matches("[0-9]{1,32}")) throw invalid("Invalid " + field);
        return value;
    }

    private static String optional(Map<String, String> input, String field, int max) {
        String value = input.get(field);
        if (value == null) return null;
        if (value.trim().isEmpty() || value.length() > max) throw invalid("Invalid " + field);
        return value;
    }

    private static String need(Map<String, String> input, String field, int max) {
        String value = optional(input, field, max);
        if (value == null) throw invalid(field + " is required");
        return value;
    }

    private static String day(String date) {
        if (date == null) return null;
        try { return LocalDate.parse(date).toString(); }
        catch (java.time.DateTimeException ex) { throw invalid("Invalid date"); }
    }
}
