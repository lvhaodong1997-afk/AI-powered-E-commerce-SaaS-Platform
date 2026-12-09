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
import com.fasterxml.jackson.annotation.JsonInclude;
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
import java.util.regex.Matcher;

@Service
@RequiredArgsConstructor
public class TkBusinessSubmissionService {
    public static final String ROOT = "/admin-api/tk/open/v1/tiktok-business/";
    public static final String ATTACH = "PUBLISH_AND_ATTACH", PURE = "PUBLISH", LINK = "LINK_EXISTING", DRAFT = "PUBLISH_DRAFT";
    private static final String COMPLETE = "PUBLISH_COMPLETE";
    private static final int FAST_POST_ID_POLLS = 3;
    private static final java.util.regex.Pattern ATTACH_FIELD_ERROR = java.util.regex.Pattern.compile(
            "((?:post_info\\.)?(?:is_brand_organic|is_branded_content|tto_invite_link|privacy_level|caption)"
                    + "|business_id|video_url):\\s*(missing data for required field|invalid value|unknown field)\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final String SELECT = "SELECT *, LOCALTIMESTAMP(0) AS poll_clock FROM tk_business_submission";
    private static final String BACKFILL_WHERE = " WHERE id=? AND owner_key=? AND tenant_id=? AND company_id=?"
            + " AND account_id=? AND kind=? AND share_id=? AND state='PUBLISH_COMPLETE'"
            + " AND COALESCE(TRIM(post_ids),'')='' AND COALESCE(publish_status,'')=? AND post_id_poll_attempts=?";
    private final JdbcTemplate jdbc;
    private final TkTiktokBusinessCenterServiceImpl center;
    private final TkDataScopeService scope;
    private final TkTiktokBusinessAccountMapper accounts;
    private final TkTiktokBusinessTokenService tokens;
    private final TkTiktokBusinessApiClient api;
    private final TkTiktokOneJoinedCampaigns joinedCampaigns;

    public Task submitAdmin(AdminRequest request) {
        return submitAdmin(request, null);
    }

    public Task submitAdmin(AdminRequest request, String savedInvite) {
        Owner owner = adminOwner(request.businessAccountId);
        String invite = officialInvite(savedInvite == null ? request.officialInviteLink : savedInvite);
        if ((request.generationTaskId == null) == (request.videoUrl == null)) {
            throw invalid("Choose exactly one video source");
        }
        String caption = trim(request.caption);
        return submit(owner, request.idempotencyKey, ATTACH,
                Arrays.asList(invite, request.generationTaskId, request.videoUrl, caption),
                () -> Collections.singletonList(center.resolveAttachmentVideo(request.generationTaskId, request.videoUrl,
                        owner.tenant, owner.company)), invite, caption, null, "VIDEO", null, () -> null, savedInvite != null);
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
        return submit(owner, key, kind, fingerprint, media, invite, caption, postId, mediaType, options, thumbnail, false);
    }

    private Task submit(Owner owner, String key, String kind, List<?> fingerprint,
                        java.util.function.Supplier<List<String>> media, String invite, String caption,
                        String postId, String mediaType, TkBusinessOpenService.PublishOptions options,
                        java.util.function.Supplier<String> thumbnail, boolean requirePriorJoin) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw invalid("Invalid idempotencyKey");
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(JsonUtils.toJsonString(Arrays.asList(owner.account, kind, fingerprint)));
        Entry old = byKey(owner, key);
        if (old != null) return replay(old, hash);
        TkTiktokBusinessAccountDO account = account(owner);
        if (requirePriorJoin && joinedCampaigns.status(account, invite) != TkTiktokOneSavedInvites.JoinState.JOINED_CONFIRMED) {
            throw invalid("请先确认达人已加入本项目");
        }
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
            if (ATTACH.equals(kind) && owner.key.startsWith("admin:")) {
                jdbc.update("INSERT INTO tk_business_submission (id,owner_key,request_key,request_hash,tenant_id,company_id,account_id,kind,state,tto_invite_hash)"
                                + " VALUES (?,?,?,?,?,?,?,?,'IN_FLIGHT',?)",
                        id, owner.key, key, hash, owner.tenant, owner.company, owner.account, kind,
                        cn.hutool.crypto.digest.DigestUtil.sha256Hex(invite));
            } else {
                jdbc.update("INSERT INTO tk_business_submission (id,owner_key,request_key,request_hash,tenant_id,company_id,account_id,kind,state)"
                                + " VALUES (?,?,?,?,?,?,?,?,'IN_FLIGHT')",
                        id, owner.key, key, hash, owner.tenant, owner.company, owner.account, kind);
            }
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
                boolean admin = owner.key.startsWith("admin:");
                boolean skipJoin = requirePriorJoin
                        || (admin ? joinedCampaigns.contains(account, invite)
                        : joinedCampaigns.detail(account, invite).getSource()
                        == TkTiktokOneSavedInvites.JoinSource.OFFICIAL);
                if (!skipJoin) {
                    JsonNode joined = api.joinCreatorCampaign(token, TkTiktokOneAttachRules.joinBody(account.getOpenId(), invite));
                    boolean accepted = admin ? TkTiktokOneJoinedCampaigns.confirmed(joined)
                            : joined != null && (!TkTiktokBusinessApiClient.isBusinessError(joined)
                            || TkTiktokOneAttachRules.looksAlreadyJoined(joined.path("code").asText(), joined.path("message").asText()));
                    if (!accepted) {
                        finish(id, "FAILED", null, "JOIN_FAILED", null, null, "TikTok rejected campaign join");
                        return require(owner, id).toTask();
                    }
                    if (admin) joinedCampaigns.recordSuccess(account, invite, joined);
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
                String error = providerError(response);
                if (ATTACH.equals(kind)) {
                    error = attachProviderError(error, response);
                }
                finish(id, "FAILED", null, join, null, null, error);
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
        if (COMPLETE.equals(row.state)) return backfillPostIds(owner, row);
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
            String state = DRAFT.equals(row.kind) && "SEND_TO_USER_INBOX".equals(provider) ? "DRAFT_DELIVERED"
                    : COMPLETE.equals(provider) ? provider
                    : ("FAILED".equals(provider) || "SEND_TO_USER_INBOX".equals(provider) ? "FAILED" : "PROCESSING");
            jdbc.update("UPDATE tk_business_submission SET state=?,publish_status=?,post_ids=?,error_message=?"
                            + " WHERE id=? AND state='PROCESSING'", state, provider, postIds(data),
                    "FAILED".equals(state) ? "TikTok did not complete direct publishing" : null, id);
        } catch (RuntimeException ex) {
            return row.toTask();
        }
        return require(owner, id).toTask();
    }

    private Task backfillPostIds(Owner owner, Entry row) {
        String storedStatus = row.publish == null ? "" : row.publish;
        if (!(PURE.equals(row.kind) || ATTACH.equals(row.kind)) || row.share == null || row.share.trim().isEmpty()
                || (row.posts != null && !row.posts.trim().isEmpty())
                || (!storedStatus.trim().isEmpty() && !COMPLETE.equals(storedStatus))) return row.toTask();

        int nextAttempts = Math.min(FAST_POST_ID_POLLS, row.postIdPollAttempts + 1);
        long cooldownSeconds = row.postIdPollAttempts < FAST_POST_ID_POLLS ? 60 : 3600;
        LocalDateTime pollTime = row.pollClock;
        int claimed = jdbc.update("UPDATE tk_business_submission SET last_poll=?,post_id_poll_attempts=?"
                        + BACKFILL_WHERE + " AND (last_poll IS NULL OR last_poll <= ?)",
                pollTime, nextAttempts, row.id, owner.key, owner.tenant, owner.company, owner.account,
                row.kind, row.share, storedStatus, row.postIdPollAttempts, pollTime.minusSeconds(cooldownSeconds));
        if (claimed == 0) return require(owner, row.id).toTask();

        String ids;
        try {
            TkTiktokBusinessAccountDO account = account(owner);
            String token = TenantUtils.execute(owner.tenant, () -> tokens.getValidAccessToken(owner.account));
            ids = confirmedPostIds(api.getPublishStatus(token, account.getOpenId(), row.share), row.share);
        } catch (RuntimeException ex) {
            return require(owner, row.id).toTask();
        }
        if (!ids.isEmpty()) {
            // The claim time still fences late responses once the attempt counter stops increasing.
            jdbc.update("UPDATE tk_business_submission SET post_ids=?" + BACKFILL_WHERE + " AND last_poll=?",
                    ids, row.id, owner.key, owner.tenant, owner.company, owner.account, row.kind, row.share,
                    storedStatus, nextAttempts, pollTime);
        }
        return require(owner, row.id).toTask();
    }

    private static String confirmedPostIds(JsonNode result, String share) {
        if (TkTiktokBusinessApiClient.isBusinessError(result) || !"0".equals(result.path("code").asText())) return "";
        JsonNode data = result.path("data");
        if (!COMPLETE.equals(TkTiktokBusinessApiClient.firstText(data, "status", "publish_status"))
                || !fieldsMatch(data, COMPLETE, "status", "publish_status")
                || !fieldsMatch(data, share, "share_id", "publish_id")
                || !fieldsMatch(result, share, "share_id", "publish_id")) return "";
        return postIds(data);
    }

    private static boolean fieldsMatch(JsonNode node, String expected, String... fields) {
        for (String field : fields) {
            if (node.hasNonNull(field) && !expected.equals(node.path(field).asText())) return false;
        }
        return true;
    }

    private static String postIds(JsonNode data) {
        List<String> ids = new ArrayList<>();
        for (String field : Arrays.asList("post_ids", "publicaly_available_post_id", "publicly_available_post_id", "video_id")) {
            JsonNode value = data.path(field);
            if (value.isArray()) value.forEach(part -> addPostId(ids, part));
            else addPostId(ids, value);
        }
        return String.join(",", ids);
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
        if (account == null || account.getCompanyId() == null || account.getTenantId() == null
                || account.getTenantId() <= 0) throw missing();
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
            rs.getTimestamp("created_at").toLocalDateTime(), rs.getObject("poll_clock", LocalDateTime.class),
            rs.getInt("post_id_poll_attempts"), rs.getString("tto_association_status"),
            rs.getString("tto_anchor_status"), rs.getObject("tto_verified_at", LocalDateTime.class),
            rs.getString("tto_campaign_id"), rs.getString("tto_invite_hash") != null);

    private static String providerError(JsonNode response) {
        String code = response == null ? "" : response.path("code").asText("");
        return code.matches("[0-9]{1,16}") ? "TikTok rejected the request (" + code + ")" : "TikTok rejected the request";
    }

    private static String attachProviderError(String error, JsonNode response) {
        if (response == null) return error;
        // TikTok can echo signed video URLs or invitation links. Persist only recognized diagnostic fields.
        Matcher detail = ATTACH_FIELD_ERROR.matcher(response.path("message").asText(""));
        if (detail.lookingAt()) {
            error += ": " + detail.group(1).toLowerCase(Locale.ROOT) + ": " + detail.group(2).toLowerCase(Locale.ROOT);
        }
        String requestId = response.path("request_id").asText("");
        return requestId.matches("[0-9]{14}[A-Z0-9]{20}") ? error + "; request_id=" + requestId : error;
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
        final LocalDateTime createdAt, pollClock;
        final int postIdPollAttempts;
        final String association, anchor;
        final LocalDateTime verifiedAt;
        final String campaignId;
        final boolean hasInviteHash;

        Task toTask() {
            String visible = "IN_FLIGHT".equals(state) && createdAt.isBefore(LocalDateTime.now().minusMinutes(5)) ? "UNKNOWN" : state;
            boolean withProject = ATTACH.equals(kind) || LINK.equals(kind);
            boolean admin = owner.startsWith("admin:");
            String projectStatus = "NOT_VERIFIED";
            if (admin && ATTACH.equals(kind) && COMPLETE.equals(state)) {
                projectStatus = association != null ? association : hasInviteHash || campaignId != null ? "PENDING" : "TARGET_UNKNOWN";
            }
            return new Task(id, visible, join, publish,
                    withProject ? projectStatus : null,
                    withProject ? "NOT_VERIFIED" : null, posts, error, createdAt,
                    admin ? anchor : null, admin ? verifiedAt : null, admin ? campaignId : null);
        }
    }

    @lombok.Value
    public static class Task {
        String id, state, joinStatus, publishStatus, associationStatus, watchNowStatus, postIds, error;
        LocalDateTime createdAt;
        @JsonInclude(JsonInclude.Include.NON_NULL) String anchorStatus;
        @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime verifiedAt;
        @JsonInclude(JsonInclude.Include.NON_NULL) String campaignId;
    }

    @Data
    public static class AdminRequest {
        @NotNull private Long businessAccountId;
        @Size(max = 2048) private String officialInviteLink;
        @Size(min = 36, max = 36) private String inviteId;
        private Long generationTaskId;
        @Size(max = 2048) private String videoUrl;
        @Size(max = 4000) private String caption;
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{1,128}") private String idempotencyKey;
    }
}
