package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiIds;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneInviteLinkRules;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TkBusinessSubmissionService {
    public static final String ROOT = "/admin-api/tk/open/v1/tiktok-business/";
    public static final String ATTACH = "PUBLISH_AND_ATTACH", PURE = "PUBLISH", LINK = "LINK_EXISTING", DRAFT = "PUBLISH_DRAFT";
    private static final String SELECT = "SELECT * FROM tk_business_submission";
    private final JdbcTemplate jdbc;
    private final TkTiktokBusinessCenterServiceImpl center;
    private final TkDataScopeService scope;
    private final TkTiktokBusinessAccountMapper accounts;
    private final TkTiktokBusinessTokenService tokens;
    private final TkTiktokBusinessApiClient api;

    public Task submitAdmin(AdminRequest request) {
        Owner owner = adminOwner(request.businessAccountId);
        String invite = officialInvite(request.officialInviteLink);
        if ((request.generationTaskId == null) == (request.videoUrl == null)) {
            throw invalid("Choose exactly one video source");
        }
        String caption = trim(request.caption);
        return submit(owner, request.idempotencyKey, ATTACH,
                Arrays.asList(invite, request.generationTaskId, request.videoUrl, caption),
                () -> Collections.singletonList(center.resolveAttachmentVideo(request.generationTaskId, request.videoUrl,
                        owner.tenant, owner.company)), invite, caption, null, "VIDEO");
    }

    public List<Task> listAdmin(long accountId) {
        Owner owner = adminOwner(accountId);
        return history(owner, 50, 0);
    }

    List<Task> history(Owner owner, int limit, int offset) {
        return jdbc.query(SELECT + " WHERE owner_key=? AND tenant_id=? AND company_id=? AND account_id=?"
                        + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", ROW,
                owner.key, owner.tenant, owner.company, owner.account, limit, offset)
                .stream().map(Entry::toTask).collect(java.util.stream.Collectors.toList());
    }

    public Task pollAdmin(String id) {
        Entry entry = find(id);
        if (entry == null || !entry.owner.startsWith("admin:")) throw missing();
        return status(adminOwner(entry.account), id);
    }

    public Task submit(Owner owner, String key, String kind, List<?> fingerprint,
                       java.util.function.Supplier<List<String>> media, String invite, String caption,
                       String postId, String mediaType) {
        return submit(owner, key, kind, fingerprint, media, invite, caption, postId, mediaType, null, () -> null);
    }

    Task submit(Owner owner, String key, String kind, List<?> fingerprint,
                java.util.function.Supplier<List<String>> media, String invite, String caption,
                String postId, String mediaType, TkBusinessOpenService.PublishOptions options,
                java.util.function.Supplier<String> thumbnail) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw invalid("Invalid idempotencyKey");
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(JsonUtils.toJsonString(Arrays.asList(owner.account, kind, fingerprint)));
        Entry old = byKey(owner, key);
        if (old != null) return replay(old, hash);
        TkTiktokBusinessAccountDO account = account(owner);
        List<String> urls = media.get();
        String thumbnailUrl = thumbnail.get();
        String token;
        try {
            token = TenantUtils.execute(owner.tenant, () -> tokens.getValidAccessToken(owner.account));
        } catch (RuntimeException ex) {
            throw TkOpenApiException.unavailable("BUSINESS_AUTH_UNAVAILABLE", "Business authorization is unavailable");
        }
        if (DRAFT.equals(kind) && !TkTiktokOneAttachRules.hasScope(account.getScopes(), "video.upload")) {
            throw invalid("Business account is missing video.upload");
        }
        if (!DRAFT.equals(kind) && !LINK.equals(kind) && !TkTiktokOneAttachRules.hasPublishScope(account.getScopes())) {
            throw invalid("Business account is missing video.publish");
        }
        String id = TkOpenApiIds.next("biztask");
        try {
            jdbc.update("INSERT INTO tk_business_submission (id,owner_key,request_key,request_hash,tenant_id,company_id,account_id,kind,state)"
                            + " VALUES (?,?,?,?,?,?,?,?,'IN_FLIGHT')",
                    id, owner.key, key, hash, owner.tenant, owner.company, owner.account, kind);
        } catch (DuplicateKeyException ex) {
            Entry winner = byKey(owner, key);
            if (winner == null) throw ex;
            return replay(winner, hash);
        }

        String join = null;
        boolean writeStarted = false;
        try {
            JsonNode response;
            if (ATTACH.equals(kind)) {
                JsonNode joined = api.joinCreatorCampaign(token, TkTiktokOneAttachRules.joinBody(account.getOpenId(), invite));
                if (joined == null || (TkTiktokBusinessApiClient.isBusinessError(joined)
                        && !TkTiktokOneAttachRules.looksAlreadyJoined(joined.path("code").asText(), joined.path("message").asText()))) {
                    finish(id, "FAILED", null, "JOIN_FAILED", null, null, "TikTok rejected campaign join");
                    return require(owner, id).toTask();
                }
                join = "JOINED";
                Map<String, Object> body = TkTiktokOneAttachRules.attachPublishBody(account.getOpenId(), urls.get(0), invite, caption, null);
                writeStarted = true;
                response = api.publishBrandedVideo(token, body);
            } else if (LINK.equals(kind)) {
                Map<String, Object> body = TkTiktokOneAttachRules.joinBody(account.getOpenId(), invite);
                body.put("video_id", postId);
                writeStarted = true;
                response = api.creatorLinkVideo(token, body);
            } else {
                TkBusinessOpenService.PublishOptions o = options == null ? new TkBusinessOpenService.PublishOptions() : options;
                String description = TkTiktokBusinessOrganicPublishRules.mergeCaption(caption, o.hashtags);
                Map<String, Object> body = "PHOTO".equals(mediaType)
                        ? TkTiktokBusinessOrganicPublishRules.photoPublishBody(account.getOpenId(), urls,
                          o.photoCoverIndex == null ? 0 : o.photoCoverIndex, o.title, description, DRAFT.equals(kind),
                          o.locationId, o.locationName, o.privacyLevel, o.getDisableComment(), o.getAutoAddMusic())
                        : TkTiktokBusinessOrganicPublishRules.videoPublishBody(account.getOpenId(), urls.get(0),
                          description, DRAFT.equals(kind), o.locationId, o.locationName, o.getDisableComment(),
                          o.getDisableDuet(), o.getDisableStitch(), o.getIsAiGenerated(), o.thumbnailOffset, thumbnailUrl);
                writeStarted = true;
                response = "PHOTO".equals(mediaType) ? api.publishPhoto(token, body) : api.publishOrganicVideo(token, body);
            }
            if (TkTiktokBusinessApiClient.isBusinessError(response)) {
                finish(id, "FAILED", null, join, null, null, providerError(response));
            } else if (LINK.equals(kind)) {
                finish(id, "LINK_SUBMITTED", null, null, null, postId, null);
            } else {
                JsonNode data = response.hasNonNull("data") ? response.path("data") : response;
                String share = TkTiktokBusinessApiClient.firstText(data, "share_id", "publish_id");
                finish(id, share == null ? "UNKNOWN" : "PROCESSING", share, join, "SUBMITTED", null,
                        share == null ? "TikTok returned no publish reference; do not resubmit" : null);
            }
        } catch (RuntimeException ex) {
            finish(id, writeStarted ? "UNKNOWN" : "FAILED", null, join, null, null,
                    writeStarted ? "TikTok outcome is unknown; do not resubmit" : "TikTok campaign join could not be completed");
        }
        return require(owner, id).toTask();
    }

    public Task status(Owner owner, String id) {
        Entry row = require(owner, id);
        if (!"PROCESSING".equals(row.state) || row.share == null) return row.toTask();
        int claimed = jdbc.update("UPDATE tk_business_submission SET last_poll=NOW() WHERE id=? AND state='PROCESSING'"
                + " AND (last_poll IS NULL OR last_poll < DATE_SUB(NOW(), INTERVAL 10 SECOND))", id);
        if (claimed == 0) return require(owner, id).toTask();
        TkTiktokBusinessAccountDO account = account(owner);
        try {
            String token = TenantUtils.execute(owner.tenant, () -> tokens.getValidAccessToken(owner.account));
            JsonNode result = api.getPublishStatus(token, account.getOpenId(), row.share);
            if (TkTiktokBusinessApiClient.isBusinessError(result)) return row.toTask();
            JsonNode data = result.path("data");
            String provider = TkTiktokBusinessApiClient.firstText(data, "status", "publish_status");
            if (provider == null || !provider.matches("[A-Z_]{1,48}")) return row.toTask();
            List<String> ids = new ArrayList<>();
            for (String field : Arrays.asList("post_ids", "publicaly_available_post_id", "publicly_available_post_id", "video_id")) {
                JsonNode value = data.path(field);
                if (value.isArray()) value.forEach(part -> addPostId(ids, part));
                else addPostId(ids, value);
            }
            String state = DRAFT.equals(row.kind) && "SEND_TO_USER_INBOX".equals(provider) ? "DRAFT_DELIVERED"
                    : "PUBLISH_COMPLETE".equals(provider) ? provider
                    : ("FAILED".equals(provider) || "SEND_TO_USER_INBOX".equals(provider) ? "FAILED" : "PROCESSING");
            jdbc.update("UPDATE tk_business_submission SET state=?,publish_status=?,post_ids=?,error_message=?"
                            + " WHERE id=? AND state='PROCESSING'", state, provider, String.join(",", ids),
                    "FAILED".equals(state) ? "TikTok did not complete direct publishing" : null, id);
        } catch (RuntimeException ex) {
            return row.toTask();
        }
        return require(owner, id).toTask();
    }

    private static void addPostId(List<String> ids, JsonNode node) {
        String id = node.asText("");
        if (ids.size() < 30 && id.matches("[0-9]{1,32}") && !ids.contains(id)) ids.add(id);
    }

    public TkTiktokBusinessAccountDO account(Owner owner) {
        TkTiktokBusinessAccountDO account = TenantUtils.execute(owner.tenant, () -> accounts.selectById(owner.account));
        if (account == null || !Objects.equals(account.getTenantId(), owner.tenant)
                || !Objects.equals(account.getCompanyId(), owner.company)
                || !"AUTHORIZED".equals(account.getAuthStatus()) || !Integer.valueOf(0).equals(account.getStatus())) {
            throw TkOpenApiException.forbidden("BUSINESS_ACCOUNT_UNAVAILABLE", "Account authorization is unavailable");
        }
        return account;
    }

    private Owner adminOwner(long accountId) {
        TkTiktokBusinessAccountDO account = accounts.selectById(accountId);
        if (account == null || account.getCompanyId() == null || account.getTenantId() == null) throw missing();
        scope.validateWritable(account.getTenantId(), account.getCompanyId());
        return new Owner("admin:" + account.getTenantId() + ":" + account.getCompanyId(),
                account.getTenantId(), account.getCompanyId(), accountId);
    }

    private Entry require(Owner owner, String id) {
        Entry row = find(id);
        if (row == null || !owner.key.equals(row.owner) || owner.account != row.account
                || owner.tenant != row.tenant || owner.company != row.company) throw missing();
        return row;
    }

    private Entry find(String id) {
        return jdbc.query(SELECT + " WHERE id=?", ROW, id).stream().findFirst().orElse(null);
    }

    private Entry byKey(Owner owner, String key) {
        return jdbc.query(SELECT + " WHERE owner_key=? AND request_key=?", ROW, owner.key, key).stream().findFirst().orElse(null);
    }

    private static Task replay(Entry row, String hash) {
        if (!hash.equals(row.hash)) throw TkOpenApiException.conflict("BUSINESS_IDEMPOTENCY_CONFLICT", "Idempotency key already used with a different request");
        return row.toTask();
    }

    private void finish(String id, String state, String share, String join, String status, String ids, String error) {
        jdbc.update("UPDATE tk_business_submission SET state=?,share_id=?,join_status=?,publish_status=?,post_ids=?,error_message=? WHERE id=?",
                state, share, join, status, ids, error, id);
    }

    private static final RowMapper<Entry> ROW = (rs, n) -> new Entry(rs.getString("id"), rs.getString("owner_key"),
            rs.getString("request_hash"), rs.getLong("tenant_id"), rs.getLong("company_id"), rs.getLong("account_id"),
            rs.getString("kind"), rs.getString("state"), rs.getString("share_id"), rs.getString("join_status"),
            rs.getString("publish_status"), rs.getString("post_ids"), rs.getString("error_message"),
            rs.getTimestamp("created_at").toLocalDateTime());

    private static String providerError(JsonNode response) {
        String code = response == null ? "" : response.path("code").asText("");
        return code.matches("[0-9]{1,16}") ? "TikTok rejected the request (" + code + ")" : "TikTok rejected the request";
    }

    public static String trim(String value) { return value == null ? null : value.trim(); }

    public static String officialInvite(String value) {
        try {
            return TkTiktokOneInviteLinkRules.requireOfficialInviteLink(value);
        } catch (IllegalArgumentException ex) {
            throw invalid("Provide an official HTTPS TikTok One invitation link");
        }
    }

    public static TkOpenApiException invalid(String message) { return TkOpenApiException.badRequest("BUSINESS_REQUEST_INVALID", message); }
    public static TkOpenApiException missing() { return TkOpenApiException.notFound("BUSINESS_RESOURCE_NOT_FOUND", "Business resource not found"); }

    @RequiredArgsConstructor
    public static class Owner {
        final String key;
        final long tenant, company, account;
    }

    @RequiredArgsConstructor
    private static class Entry {
        final String id, owner, hash;
        final long tenant, company, account;
        final String kind, state, share, join, publish, posts, error;
        final LocalDateTime createdAt;

        Task toTask() {
            String visible = "IN_FLIGHT".equals(state) && createdAt.isBefore(LocalDateTime.now().minusMinutes(5)) ? "UNKNOWN" : state;
            boolean withProject = ATTACH.equals(kind) || LINK.equals(kind);
            return new Task(id, visible, join, publish, withProject ? "NOT_VERIFIED" : null,
                    withProject ? "NOT_VERIFIED" : null, posts, error, createdAt);
        }
    }

    @lombok.Value
    public static class Task {
        String id, state, joinStatus, publishStatus, associationStatus, watchNowStatus, postIds, error;
        LocalDateTime createdAt;
    }

    @Data
    public static class AdminRequest {
        @NotNull private Long businessAccountId;
        @NotBlank @Size(max = 2048) private String officialInviteLink;
        private Long generationTaskId;
        @Size(max = 2048) private String videoUrl;
        @Size(max = 4000) private String caption;
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{1,128}") private String idempotencyKey;
    }
}
