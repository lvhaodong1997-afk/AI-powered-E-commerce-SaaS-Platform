package cn.iocoder.yudao.module.tk.service.tiktokone;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneAttachPublishReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneAttachPublishRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOnePosthocLinkReqVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokOneAttachPublishDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokOneCampaignJoinDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokOnePublishDO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokOneAttachPublishMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokOneCampaignJoinMapper;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokOnePublishMapper;
import cn.iocoder.yudao.module.tk.service.generation.TkGenerationTaskService;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessApiClient;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessTokenService;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmAccountService;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_ACCOUNT_NOT_EXISTS;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_ONE_ATTACH_NOT_EXISTS;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_ONE_ATTACH_RATE_LIMITED;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_TTO_TCM_ACCOUNT_NOT_EXISTS;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_USER_SCOPE_NOT_CONFIGURED;

@Service
@Validated
@RequiredArgsConstructor
public class TkTiktokOneAttachService {

    public static final String PRODUCTION_NOTE = "「发布并挂载」走 Business Organic，不是普通 Content Posting 或 inbox 发布。商务应用仍在审核中，凭证尚未填写时点击可能失败。成功标准是普通观众能点击 Watch Now；API “already associated” 不足以为成功。";

    private final TkTiktokOneAttachPublishMapper attachMapper;
    private final TkTiktokOneCampaignJoinMapper joinMapper;
    private final TkTiktokOnePublishMapper onePublishMapper;
    private final TkTiktokBusinessAccountMapper businessAccountMapper;
    private final TkTiktokBusinessTokenService businessTokenService;
    private final TkTiktokBusinessApiClient apiClient;
    private final TkTiktokTtoTcmAccountService tcmAccountService;
    private final TkGenerationTaskService generationTasks;
    private final TkDataScopeService dataScope;

    @Transactional(rollbackFor = Exception.class)
    public TkTiktokOneAttachPublishRespVO publishAndAttach(TkTiktokOneAttachPublishReqVO request) {
        TkUserScope scope = requireScope();
        return TenantUtils.execute(scope.getTenantId(), () -> doPublishAndAttach(scope, request));
    }

    public TkTiktokOneAttachPublishRespVO poll(Long id) {
        TkUserScope scope = requireScope();
        return TenantUtils.execute(scope.getTenantId(), () -> {
            TkTiktokOneAttachPublishDO row = requireAttach(scope, id);
            if (StrUtil.isBlank(row.getShareId())) {
                return toResp(row);
            }
            String accessToken = businessTokenService.getValidAccessToken(row.getBusinessAccountId());
            JsonNode root = apiClient.getPublishStatus(accessToken, row.getOpenId(), row.getShareId());
            applyPublishStatus(row, root);
            row.setLastPollTime(LocalDateTime.now());
            attachMapper.updateById(row);
            return toResp(row);
        });
    }

    public PageResult<TkTiktokOneAttachPublishRespVO> page(PageParam param, Long onePublishId) {
        TkUserScope scope = requireScope();
        PageResult<TkTiktokOneAttachPublishDO> page = TenantUtils.execute(scope.getTenantId(),
                () -> attachMapper.selectPage(param, null, onePublishId));
        return new PageResult<>(page.getList().stream().map(this::toResp).collect(Collectors.toList()), page.getTotal());
    }

    public JsonNode brandLink(TkTiktokOnePosthocLinkReqVO request) {
        TcmCaller caller = resolveTcm(request);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tto_tcm_account_id", caller.ttoTcmAccountId);
        body.put("campaign_id", request.getCampaignId());
        body.put("video_id", request.getVideoId());
        body.put("action", StrUtil.blankToDefault(request.getAction(), "LINK"));
        return apiClient.brandLinkVideo(caller.accessToken, body);
    }

    public JsonNode brandLinkStatus(TkTiktokOnePosthocLinkReqVO request) {
        TcmCaller caller = resolveTcm(request);
        return apiClient.brandLinkStatus(caller.accessToken, caller.ttoTcmAccountId,
                request.getCampaignId(), request.getHandleName(), request.getPage(), request.getPageSize());
    }

    public JsonNode creatorLink(TkTiktokOnePosthocLinkReqVO request) {
        BusinessCaller caller = resolveBusiness(request.getBusinessAccountId());
        String invite = resolveInvite(request.getOfficialInviteLink(), null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("creator_id", caller.openId);
        body.put("tto_invite_link", invite);
        body.put("video_id", request.getVideoId());
        return apiClient.creatorLinkVideo(caller.accessToken, body);
    }

    public JsonNode creatorLinkRequests(TkTiktokOnePosthocLinkReqVO request) {
        BusinessCaller caller = resolveBusiness(request.getBusinessAccountId());
        String invite = resolveInvite(request.getOfficialInviteLink(), null);
        return apiClient.creatorLinkRequests(caller.accessToken, caller.openId, invite);
    }

    public JsonNode creatorConfirmLink(TkTiktokOnePosthocLinkReqVO request) {
        BusinessCaller caller = resolveBusiness(request.getBusinessAccountId());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("creator_id", caller.openId);
        body.put("link_request_id", request.getLinkRequestId());
        body.put("action", StrUtil.blankToDefault(request.getAction(), "APPROVE"));
        return apiClient.creatorConfirmLink(caller.accessToken, body);
    }

    private TkTiktokOneAttachPublishRespVO doPublishAndAttach(TkUserScope scope, TkTiktokOneAttachPublishReqVO request) {
        TkTiktokBusinessAccountDO account = businessAccountMapper.selectById(request.getBusinessAccountId());
        if (account == null) {
            throw exception(TK_TIKTOK_BUSINESS_ACCOUNT_NOT_EXISTS);
        }
        dataScope.validateWritable(account.getTenantId(), account.getCompanyId());
        enforceRateLimit(account.getId());

        TkTiktokOnePublishDO oneTask = null;
        if (request.getOnePublishId() != null) {
            oneTask = onePublishMapper.selectById(request.getOnePublishId());
            if (oneTask == null) {
                throw invalidParamException("合作发布任务不存在");
            }
            dataScope.validateWritable(oneTask.getTenantId(), oneTask.getCompanyId());
        }
        String inviteLink;
        try {
            inviteLink = resolveInvite(request.getOfficialInviteLink(), oneTask);
        } catch (IllegalArgumentException ex) {
            throw invalidParamException(ex.getMessage());
        }
        String campaignId = StrUtil.blankToDefault(request.getCampaignId(),
                oneTask == null ? null : oneTask.getCampaignId());
        String videoUrl;
        try {
            videoUrl = resolveVideoUrl(request.getVideoUrl(), oneTask);
        } catch (IllegalArgumentException ex) {
            throw invalidParamException(ex.getMessage());
        }

        String accessToken = businessTokenService.getValidAccessToken(account.getId());
        String tokenScopes = inspectPublishScope(accessToken, account.getScopes());

        TkTiktokOneAttachPublishDO row = TkTiktokOneAttachPublishDO.builder()
                .companyId(account.getCompanyId())
                .onePublishId(request.getOnePublishId())
                .businessAccountId(account.getId())
                .openId(account.getOpenId())
                .officialInviteLink(inviteLink)
                .campaignId(campaignId)
                .videoUrl(videoUrl)
                .caption(StrUtil.trim(request.getCaption()))
                .privacyLevel(StrUtil.blankToDefault(request.getPrivacyLevel(), TkTiktokOneAttachRules.DEFAULT_PRIVACY_LEVEL))
                .attachStatus("JOINING")
                .tokenInfoScopes(tokenScopes)
                .watchNowVerified(0)
                .build();
        row.setTenantId(scope.getTenantId());
        if (scope.getUserId() != null) {
            row.setCreator(String.valueOf(scope.getUserId()));
        }
        attachMapper.insert(row);

        JoinOutcome join = ensureJoined(account, accessToken, inviteLink, campaignId, scope);
        row.setJoinStatus(join.status);
        if (!"JOINED".equals(join.status)) {
            row.setAttachStatus("JOIN_FAILED");
            row.setFailReason(join.failReason);
            attachMapper.updateById(row);
            throw invalidParamException(StrUtil.blankToDefault(join.failReason, "请先让达人加入项目后再发布并挂载"));
        }

        Map<String, Object> body = TkTiktokOneAttachRules.attachPublishBody(
                account.getOpenId(), videoUrl, inviteLink, request.getCaption(), request.getPrivacyLevel());
        row.setAttachStatus("PUBLISHING");
        attachMapper.updateById(row);
        try {
            JsonNode root = apiClient.publishBrandedVideo(accessToken, body);
            if (TkTiktokBusinessApiClient.isBusinessError(root)) {
                row.setAttachStatus("FAILED");
                row.setFailReason("调用 /business/video/publish/ 失败：" + summarize(root));
                attachMapper.updateById(row);
                throw invalidParamException(row.getFailReason());
            }
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull() || data.isEmpty()) {
                data = root;
            }
            String shareId = TkTiktokBusinessApiClient.firstText(data, "share_id", "shareId", "publish_id", "publishId");
            row.setShareId(shareId);
            row.setPublishStatus("SUBMITTED");
            row.setAttachStatus(StrUtil.isBlank(shareId) ? "FAILED" : "PROCESSING");
            if (StrUtil.isBlank(shareId)) {
                row.setFailReason("发布响应缺少 share_id：" + summarize(root));
            }
            attachMapper.updateById(row);
            if (StrUtil.isNotBlank(shareId)) {
                try {
                    applyPublishStatus(row, apiClient.getPublishStatus(accessToken, account.getOpenId(), shareId));
                    row.setLastPollTime(LocalDateTime.now());
                    attachMapper.updateById(row);
                } catch (Exception ignored) {
                    // first poll is best-effort; caller can poll later
                }
            }
        } catch (IllegalArgumentException | IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            if ("FAILED".equals(row.getAttachStatus()) && StrUtil.isNotBlank(row.getFailReason())) {
                throw invalidParamException(row.getFailReason());
            }
            row.setAttachStatus("FAILED");
            row.setFailReason("调用 /business/video/publish/ 失败：" + ex.getMessage());
            attachMapper.updateById(row);
            throw invalidParamException(row.getFailReason());
        }
        return toResp(row);
    }

    private void enforceRateLimit(Long businessAccountId) {
        long minute = attachMapper.countAttemptsSince(businessAccountId, LocalDateTime.now().minusMinutes(1));
        long day = attachMapper.countAttemptsSince(businessAccountId, LocalDateTime.now().minusDays(1));
        if (minute >= TkTiktokOneAttachRules.RATE_LIMIT_PER_MINUTE || day >= TkTiktokOneAttachRules.RATE_LIMIT_PER_DAY) {
            throw exception(TK_TIKTOK_ONE_ATTACH_RATE_LIMITED);
        }
    }

    private String resolveVideoUrl(String requested, TkTiktokOnePublishDO oneTask) {
        String raw = StrUtil.trim(requested);
        if (StrUtil.isBlank(raw) && oneTask != null) {
            TkGenerationTaskDO source = generationTasks.getGenerationTask(oneTask.getGenerationTaskId());
            raw = source == null ? null : source.getOutputUrl();
        }
        raw = TkTiktokOneAttachRules.preferPropertyDomain(raw, apiClient.getUrlPropertyDomain(),
                apiClient.getUrlPropertyOssOrigin());
        return TkTiktokOneAttachRules.requireVerifiedVideoUrl(raw, apiClient.getUrlPropertyDomain());
    }

    private String resolveInvite(String requested, TkTiktokOnePublishDO oneTask) {
        String raw = StrUtil.blankToDefault(requested, oneTask == null ? null : oneTask.getOfficialInviteLink());
        if (StrUtil.isBlank(raw)) {
            throw new IllegalArgumentException("发布并挂载需要官方 tto_invite_link。请先通过 /tto/tcm/campaign/ 拉取或手工粘贴官方邀请链接，不要默认使用项目二维码短链");
        }
        if (TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK.equals(raw.trim())
                && (oneTask == null || !"TCM_CAMPAIGN".equals(oneTask.getInviteLinkSource()))) {
            throw new IllegalArgumentException("项目二维码短链尚未与官方 /tto/tcm/campaign/ 响应比对确认，不能直接当作 tto_invite_link");
        }
        return TkTiktokOneInviteLinkRules.requireOfficialInviteLink(raw);
    }

    private String inspectPublishScope(String accessToken, String storedScopes) {
        String scopes = storedScopes;
        try {
            JsonNode root = apiClient.getTokenInfo(accessToken);
            if (!TkTiktokBusinessApiClient.isBusinessError(root)) {
                JsonNode data = root.path("data");
                String fromApi = data.path("scope").isArray() || data.path("scopes").isArray()
                        ? data.toString()
                        : TkTiktokBusinessApiClient.firstText(data, "scope", "scopes");
                if (StrUtil.isNotBlank(fromApi)) {
                    scopes = fromApi;
                }
            }
        } catch (Exception ignored) {
            // token_info is optional confirmation
        }
        if (!TkTiktokOneAttachRules.hasPublishScope(scopes) && !TkTiktokOneAttachRules.hasPublishScope(storedScopes)) {
            throw invalidParamException("当前商务发布授权缺少 video.publish 权限，请重新发起商务发布授权后再发布并挂载");
        }
        return scopes;
    }

    private JoinOutcome ensureJoined(TkTiktokBusinessAccountDO account, String accessToken,
                                     String inviteLink, String campaignId, TkUserScope scope) {
        TkTiktokOneCampaignJoinDO existing = joinMapper.selectLatestJoined(account.getId(), inviteLink);
        if (existing != null) {
            return new JoinOutcome("JOINED", null);
        }
        Map<String, Object> body = TkTiktokOneAttachRules.joinBody(account.getOpenId(), inviteLink);
        try {
            JsonNode root = apiClient.joinCreatorCampaign(accessToken, body);
            boolean error = TkTiktokBusinessApiClient.isBusinessError(root);
            String message = root == null ? "" : TkTiktokBusinessApiClient.firstText(root, "message", "msg");
            String code = root == null ? "" : root.path("code").asText("");
            if (error && !TkTiktokOneAttachRules.looksAlreadyJoined(code, message)) {
                saveJoin(account, inviteLink, campaignId, scope, "FAILED",
                        root == null ? null : root.path("request_id").asText(null),
                        "加入项目失败：" + summarize(root));
                return new JoinOutcome("FAILED", "加入项目失败：" + summarize(root));
            }
            saveJoin(account, inviteLink, campaignId, scope, "JOINED",
                    root == null ? null : root.path("request_id").asText(null), null);
            return new JoinOutcome("JOINED", null);
        } catch (Exception ex) {
            saveJoin(account, inviteLink, campaignId, scope, "FAILED", null, ex.getMessage());
            return new JoinOutcome("FAILED", "加入项目失败：" + ex.getMessage());
        }
    }

    private void saveJoin(TkTiktokBusinessAccountDO account, String inviteLink, String campaignId,
                          TkUserScope scope, String status, String requestId, String failReason) {
        TkTiktokOneCampaignJoinDO row = TkTiktokOneCampaignJoinDO.builder()
                .companyId(account.getCompanyId())
                .businessAccountId(account.getId())
                .openId(account.getOpenId())
                .officialInviteLink(inviteLink)
                .campaignId(campaignId)
                .joinStatus(status)
                .tiktokRequestId(requestId)
                .failReason(failReason)
                .joinedTime("JOINED".equals(status) ? LocalDateTime.now() : null)
                .build();
        row.setTenantId(scope.getTenantId());
        joinMapper.insert(row);
    }

    private void applyPublishStatus(TkTiktokOneAttachPublishDO row, JsonNode root) {
        if (TkTiktokBusinessApiClient.isBusinessError(root)) {
            row.setFailReason("查询发布状态失败：" + summarize(root));
            return;
        }
        JsonNode data = root.path("data");
        String status = TkTiktokBusinessApiClient.firstText(data, "status");
        row.setPublishStatus(status);
        if ("PUBLISH_COMPLETE".equals(status)) {
            row.setAttachStatus("PUBLISH_COMPLETE");
            row.setPublishedTime(LocalDateTime.now());
            List<String> postIds = new ArrayList<>();
            JsonNode posts = data.path("post_ids");
            if (posts.isArray()) {
                posts.forEach(item -> {
                    if (StrUtil.isNotBlank(item.asText(null))) {
                        postIds.add(item.asText());
                    }
                });
            }
            if (!postIds.isEmpty()) {
                row.setPostIds(String.join(",", postIds));
            }
        } else if ("FAILED".equals(status)) {
            row.setAttachStatus("FAILED");
            row.setFailReason(StrUtil.blankToDefault(TkTiktokBusinessApiClient.firstText(data, "reason", "message"),
                    "TikTok 发布失败"));
        } else if ("SEND_TO_USER_INBOX".equals(status)) {
            row.setAttachStatus("FAILED");
            row.setFailReason("接口返回 SEND_TO_USER_INBOX，说明请求可能按草稿处理，post_info 会被忽略，无法挂载。发布并挂载不得使用 upload_to_draft=true");
        } else if (StrUtil.isNotBlank(status)) {
            row.setAttachStatus("PROCESSING");
        }
    }

    private TkTiktokOneAttachPublishDO requireAttach(TkUserScope scope, Long id) {
        TkTiktokOneAttachPublishDO row = attachMapper.selectById(id);
        if (row == null) {
            throw exception(TK_TIKTOK_ONE_ATTACH_NOT_EXISTS);
        }
        dataScope.validateWritable(row.getTenantId(), row.getCompanyId());
        return row;
    }

    private BusinessCaller resolveBusiness(Long businessAccountId) {
        if (businessAccountId == null) {
            throw exception(TK_TIKTOK_BUSINESS_ACCOUNT_NOT_EXISTS);
        }
        TkUserScope scope = requireScope();
        return TenantUtils.execute(scope.getTenantId(), () -> {
            TkTiktokBusinessAccountDO account = businessAccountMapper.selectById(businessAccountId);
            if (account == null) {
                throw exception(TK_TIKTOK_BUSINESS_ACCOUNT_NOT_EXISTS);
            }
            dataScope.validateWritable(account.getTenantId(), account.getCompanyId());
            return new BusinessCaller(businessTokenService.getValidAccessToken(account.getId()), account.getOpenId());
        });
    }

    private TcmCaller resolveTcm(TkTiktokOnePosthocLinkReqVO request) {
        TkTiktokTtoTcmAccountDO account = request.getTcmAccountId() == null
                ? tcmAccountService.getAuthorizedAccount(null)
                : tcmAccountService.getAccount(request.getTcmAccountId());
        if (account == null) {
            throw exception(TK_TIKTOK_TTO_TCM_ACCOUNT_NOT_EXISTS);
        }
        return new TcmCaller(tcmAccountService.getValidAccessToken(account.getId()), account.getTtoTcmAccountId());
    }

    private TkTiktokOneAttachPublishRespVO toResp(TkTiktokOneAttachPublishDO row) {
        TkTiktokOneAttachPublishRespVO vo = new TkTiktokOneAttachPublishRespVO();
        vo.setId(row.getId());
        vo.setOnePublishId(row.getOnePublishId());
        vo.setBusinessAccountId(row.getBusinessAccountId());
        vo.setOpenId(row.getOpenId());
        vo.setOfficialInviteLink(row.getOfficialInviteLink());
        vo.setCampaignId(row.getCampaignId());
        vo.setVideoUrl(row.getVideoUrl());
        vo.setCaption(row.getCaption());
        vo.setPrivacyLevel(row.getPrivacyLevel());
        vo.setShareId(row.getShareId());
        vo.setPostIds(row.getPostIds());
        vo.setAttachStatus(row.getAttachStatus());
        vo.setJoinStatus(row.getJoinStatus());
        vo.setPublishStatus(row.getPublishStatus());
        vo.setTokenInfoScopes(row.getTokenInfoScopes());
        vo.setFailReason(row.getFailReason());
        vo.setLastPollTime(row.getLastPollTime());
        vo.setPublishedTime(row.getPublishedTime());
        vo.setWatchNowVerified(Integer.valueOf(1).equals(row.getWatchNowVerified()));
        vo.setProductionNote(PRODUCTION_NOTE);
        vo.setCreateTime(row.getCreateTime());
        return vo;
    }

    private TkUserScope requireScope() {
        TkUserScope scope = dataScope.getCurrentScope();
        if (scope.getTenantId() == null || scope.getTenantId() <= 0) {
            throw exception(TK_USER_SCOPE_NOT_CONFIGURED);
        }
        return scope;
    }

    private String summarize(JsonNode root) {
        String body = root == null ? "" : root.toString();
        body = body.replaceAll("\"access_token\"\\s*:\\s*\"[^\"]*\"", "\"access_token\":\"***\"");
        return body.length() > 240 ? body.substring(0, 240) : body;
    }

    private static final class JoinOutcome {
        private final String status;
        private final String failReason;

        private JoinOutcome(String status, String failReason) {
            this.status = status;
            this.failReason = failReason;
        }
    }

    private static final class BusinessCaller {
        private final String accessToken;
        private final String openId;

        private BusinessCaller(String accessToken, String openId) {
            this.accessToken = accessToken;
            this.openId = openId;
        }
    }

    private static final class TcmCaller {
        private final String accessToken;
        private final String ttoTcmAccountId;

        private TcmCaller(String accessToken, String ttoTcmAccountId) {
            this.accessToken = accessToken;
            this.ttoTcmAccountId = ttoTcmAccountId;
        }
    }
}
