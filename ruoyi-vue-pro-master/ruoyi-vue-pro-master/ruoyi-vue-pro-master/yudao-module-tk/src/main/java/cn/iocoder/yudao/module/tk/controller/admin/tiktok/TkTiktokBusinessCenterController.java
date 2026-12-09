package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterMediaUploadRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterPublishReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterPublishRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterReadyVideoRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterTtoPrerequisiteVO;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessCenterService;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessSubmissionService;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokOneSavedInvites;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.ratelimiter.core.annotation.RateLimiter;
import cn.iocoder.yudao.framework.ratelimiter.core.keyresolver.impl.ExpressionRateLimiterKeyResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import javax.validation.Valid;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - TK 商务发布中心")
@RestController
@RequestMapping("/tk/tiktok-business-center")
@Validated
@Slf4j
public class TkTiktokBusinessCenterController {

    @Resource
    private TkTiktokBusinessCenterService businessCenterService;
    @Resource
    private TkBusinessSubmissionService submissions;
    @Resource
    private TkTiktokOneSavedInvites savedInvites;

    @PostMapping("/tto/publish")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<TkBusinessSubmissionService.Task> submitTtoPublish(
            @Valid @RequestBody TkBusinessSubmissionService.AdminRequest request) {
        return submissionResult(() -> request.getInviteId() == null ? submissions.submitAdmin(request)
                : submissions.submitAdmin(request, savedInvites.resolveForAccount(request.getBusinessAccountId(), request.getInviteId())));
    }

    @GetMapping("/tto/publish")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<List<TkBusinessSubmissionService.Task>> listTtoPublishes(@RequestParam("businessAccountId") long accountId) {
        return submissionResult(() -> submissions.listAdmin(accountId));
    }

    @GetMapping("/tto/publish/{id}/status")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<TkBusinessSubmissionService.Task> pollTtoPublish(@PathVariable("id") String id) {
        return submissionResult(() -> submissions.pollAdmin(id));
    }

    private static <T> CommonResult<T> submissionResult(java.util.function.Supplier<T> supplier) {
        try {
            return success(supplier.get());
        } catch (TkOpenApiException ex) {
            return CommonResult.error(ex.getHttpStatus(), ex.getMessage());
        } catch (DataAccessException ex) {
            log.error("[ttoSubmission][database operation failed, errorType({})]", ex.getClass().getSimpleName());
            return CommonResult.error(503, "数据库暂不可用，请稍后重试或核对操作结果");
        }
    }

    @GetMapping("/accounts/{id}/profile")
    @Operation(summary = "获取商务账号资料（GET /business/get/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> getProfile(@PathVariable("id") Long id) {
        return success(businessCenterService.getProfile(id));
    }

    @GetMapping("/accounts/{id}/insights")
    @Operation(summary = "获取商务账号洞察（GET /business/get/ 互动指标）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> getInsights(@PathVariable("id") Long id,
                                                         @RequestParam(value = "startDate", required = false) String startDate,
                                                         @RequestParam(value = "endDate", required = false) String endDate) {
        return success(businessCenterService.getInsights(id, startDate, endDate));
    }

    @GetMapping("/accounts/{id}/token-info")
    @Operation(summary = "查看商务 Token 权限范围（GET /tt_user/token_info/get/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> getTokenInfo(@PathVariable("id") Long id) {
        return success(businessCenterService.getTokenInfo(id));
    }

    @GetMapping("/ready-videos")
    @Operation(summary = "列出可供商务发布的系统成片")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<List<TkTiktokBusinessCenterReadyVideoRespVO>> listReadyVideos() {
        return success(businessCenterService.listReadyVideos());
    }

    @PostMapping("/media/upload")
    @Operation(summary = "上传媒体到已验证前缀 https://tkpublish.fnn.net.cn/")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    public CommonResult<TkTiktokBusinessCenterMediaUploadRespVO> uploadMedia(@RequestParam("file") MultipartFile file) {
        return success(businessCenterService.uploadMedia(file));
    }

    @PostMapping("/publish")
    @Operation(summary = "商务 Organic 纯发布（视频或图文，不传 tto_invite_link）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    public CommonResult<TkTiktokBusinessCenterPublishRespVO> publish(
            @Valid @RequestBody TkTiktokBusinessCenterPublishReqVO reqVO) {
        return success(businessCenterService.publish(reqVO));
    }

    @GetMapping("/publish/page")
    @Operation(summary = "商务纯发布记录分页")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<PageResult<TkTiktokBusinessCenterPublishRespVO>> getPublishPage(
            @RequestParam(value = "businessAccountId", required = false) Long businessAccountId,
            PageParam pageParam) {
        return success(businessCenterService.getPublishPage(businessAccountId, pageParam));
    }

    @GetMapping("/publish/{id}/status")
    @Operation(summary = "按本地记录轮询官方发布状态")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<TkTiktokBusinessCenterPublishRespVO> pollStatus(@PathVariable("id") Long id) {
        return success(businessCenterService.pollPublishStatus(id));
    }

    @GetMapping("/publish/status")
    @Operation(summary = "按官方 publish_id 轮询发布状态")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<TkTiktokBusinessCenterPublishRespVO> pollStatusByShareId(
            @RequestParam("businessAccountId") Long businessAccountId,
            @RequestParam("shareId") String shareId) {
        return success(businessCenterService.pollPublishStatusByShareId(businessAccountId, shareId));
    }

    @GetMapping("/publish/settings")
    @Operation(summary = "获取账号帖子隐私设置（GET /business/video/settings/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> getVideoSettings(@RequestParam("businessAccountId") Long businessAccountId) {
        return success(businessCenterService.getVideoSettings(businessAccountId));
    }

    @GetMapping("/publish/hashtags")
    @Operation(summary = "推荐话题（GET /business/hashtag/suggestion/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> suggestHashtags(@RequestParam("businessAccountId") Long businessAccountId,
                                                             @RequestParam("keyword") String keyword,
                                                             @RequestParam(value = "language", required = false) String language) {
        return success(businessCenterService.suggestHashtags(businessAccountId, keyword, language));
    }

    @GetMapping("/publish/locations")
    @Operation(summary = "搜索地域标签（GET /business/publish/location/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> searchLocations(@RequestParam("businessAccountId") Long businessAccountId,
                                                             @RequestParam("searchQuery") String searchQuery) {
        return success(businessCenterService.searchLocations(businessAccountId, searchQuery));
    }

    @GetMapping("/videos")
    @Operation(summary = "作品列表及互动数据（GET /business/video/list/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> listVideos(@RequestParam("businessAccountId") Long businessAccountId,
                                                        @RequestParam(required = false) Map<String, String> query) {
        return success(businessCenterService.listVideos(businessAccountId, query));
    }

    @GetMapping("/comments")
    @Operation(summary = "评论列表（GET /business/comment/list/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> listComments(@RequestParam("businessAccountId") Long businessAccountId,
                                                          @RequestParam(required = false) Map<String, String> query) {
        return success(businessCenterService.listComments(businessAccountId, query));
    }

    @GetMapping("/comments/replies")
    @Operation(summary = "评论回复列表（GET /business/comment/reply/list/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> listCommentReplies(@RequestParam("businessAccountId") Long businessAccountId,
                                                                @RequestParam(required = false) Map<String, String> query) {
        return success(businessCenterService.listCommentReplies(businessAccountId, query));
    }

    @PostMapping("/comments")
    @Operation(summary = "发表评论（POST /business/comment/create/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    public CommonResult<Map<String, Object>> createComment(@RequestParam("businessAccountId") Long businessAccountId,
                                                           @RequestBody Map<String, Object> body) {
        return success(businessCenterService.createComment(businessAccountId, body));
    }

    @PostMapping("/comments/replies")
    @Operation(summary = "回复评论（POST /business/comment/reply/create/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    public CommonResult<Map<String, Object>> createCommentReply(@RequestParam("businessAccountId") Long businessAccountId,
                                                                @RequestBody Map<String, Object> body) {
        return success(businessCenterService.createCommentReply(businessAccountId, body));
    }

    @PostMapping("/comments/like")
    @Operation(summary = "点赞或取消点赞评论")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:update')")
    public CommonResult<Map<String, Object>> likeComment(@RequestParam("businessAccountId") Long businessAccountId,
                                                         @RequestParam("commentId") String commentId,
                                                         @RequestParam(value = "action", required = false) String action) {
        return success(businessCenterService.likeComment(businessAccountId, commentId, action));
    }

    @PostMapping("/comments/hide")
    @Operation(summary = "隐藏或取消隐藏评论")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:update')")
    public CommonResult<Map<String, Object>> hideComment(@RequestParam("businessAccountId") Long businessAccountId,
                                                         @RequestParam("commentId") String commentId,
                                                         @RequestParam("videoId") String videoId,
                                                         @RequestParam(value = "action", required = false) String action) {
        return success(businessCenterService.hideComment(businessAccountId, commentId, videoId, action));
    }

    @PostMapping("/comments/delete")
    @Operation(summary = "删除自有评论")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:delete')")
    public CommonResult<Map<String, Object>> deleteComment(@RequestParam("businessAccountId") Long businessAccountId,
                                                           @RequestParam("commentId") String commentId) {
        return success(businessCenterService.deleteComment(businessAccountId, commentId));
    }

    @PostMapping("/comments/image/upload")
    @Operation(summary = "上传评论图片（POST /business/comment/image/upload/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    public CommonResult<Map<String, Object>> uploadCommentImage(@RequestParam("businessAccountId") Long businessAccountId,
                                                                @RequestParam("file") MultipartFile file) {
        return success(businessCenterService.uploadCommentImage(businessAccountId, file));
    }

    @GetMapping("/discovery/trending")
    @Operation(summary = "热搜词（GET /discovery/trending/search/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> trendingSearch(@RequestParam("businessAccountId") Long businessAccountId,
                                                            @RequestParam(value = "personalized", required = false) Boolean personalized) {
        return success(businessCenterService.trendingSearch(businessAccountId, personalized));
    }

    @GetMapping("/discovery/keywords")
    @Operation(summary = "推荐搜索词（GET /discovery/trending/search/keyword/，官方参数 query）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> recommendedKeywords(@RequestParam("businessAccountId") Long businessAccountId,
                                                                 @RequestParam("query") String query,
                                                                 @RequestParam(value = "personalized", required = false) Boolean personalized) {
        return success(businessCenterService.recommendedKeywords(businessAccountId, query, personalized));
    }

    @PostMapping("/spark/setting")
    @Operation(summary = "设置自然视频广告授权开关")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:update')")
    public CommonResult<Map<String, Object>> updateSparkSetting(@RequestParam("businessAccountId") Long businessAccountId,
                                                                @RequestParam("itemId") String itemId,
                                                                @RequestParam("adPromotable") Boolean adPromotable,
                                                                @RequestParam(value = "authorizationDays", required = false) Integer authorizationDays) {
        return success(businessCenterService.updateSparkSetting(businessAccountId, itemId, adPromotable, authorizationDays));
    }

    @PostMapping("/spark/authorize")
    @Operation(summary = "生成或延长自然视频广告授权码")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    public CommonResult<Map<String, Object>> createSparkAuthorize(@RequestParam("businessAccountId") Long businessAccountId,
                                                                  @RequestParam("itemId") String itemId,
                                                                  @RequestParam(value = "authorizationDays", required = false) Integer authorizationDays) {
        return success(businessCenterService.createSparkAuthorize(businessAccountId, itemId, authorizationDays));
    }

    @GetMapping("/spark/status")
    @Operation(summary = "查看自然视频广告授权状态")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> getSparkStatus(@RequestParam("businessAccountId") Long businessAccountId,
                                                            @RequestParam("itemId") String itemId) {
        return success(businessCenterService.getSparkStatus(businessAccountId, itemId));
    }

    @PostMapping("/spark/delete")
    @Operation(summary = "删除自然视频广告授权码")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:delete')")
    public CommonResult<Map<String, Object>> deleteSparkAuthorize(@RequestParam("businessAccountId") Long businessAccountId,
                                                                  @RequestParam("itemId") String itemId) {
        return success(businessCenterService.deleteSparkAuthorize(businessAccountId, itemId));
    }

    @GetMapping("/spark/recommend")
    @Operation(summary = "Spark 推荐素材（GET /business/video/recommend/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<Map<String, Object>> recommendSparkVideos(@RequestParam("businessAccountId") Long businessAccountId,
                                                                  @RequestParam(required = false) Map<String, String> query) {
        return success(businessCenterService.recommendSparkVideos(businessAccountId, query));
    }

    @GetMapping("/tto/prerequisites")
    @Operation(summary = "查看 TikTok One 前置条件（不假装 TCM 已成功）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<TkTiktokBusinessCenterTtoPrerequisiteVO> getTtoPrerequisites() {
        return success(businessCenterService.getTtoPrerequisites());
    }

    @PostMapping("/tto/join")
    @Operation(summary = "达人加入活动（POST /tto/creator/campaign/join/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<Map<String, Object>> joinCampaign(@RequestParam("businessAccountId") Long businessAccountId,
                                                          @RequestParam("inviteLink") String inviteLink) {
        return success(businessCenterService.joinCampaign(businessAccountId, inviteLink));
    }

    @PostMapping("/tto/link")
    @Operation(summary = "把视频挂到活动（POST /tto/creator/campaign/video/link/）")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<Map<String, Object>> linkCampaignVideo(@RequestParam("businessAccountId") Long businessAccountId,
                                                               @RequestParam(value = "inviteLink", required = false) String inviteLink,
                                                               @RequestParam(value = "inviteId", required = false) String inviteId,
                                                               @RequestParam("videoId") String videoId) {
        return submissionResult(() -> businessCenterService.linkCampaignVideo(businessAccountId,
                inviteId == null ? inviteLink : savedInvites.requireJoined(businessAccountId, inviteId), videoId));
    }

    @GetMapping("/tto/invites")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    @ApiAccessLog(enable = false)
    public CommonResult<List<TkTiktokOneSavedInvites.Invite>> listInvites() {
        return submissionResult(savedInvites::list);
    }

    @PostMapping("/tto/invites/decode")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<List<String>> decodeInvitePoster(@RequestParam("file") MultipartFile file) {
        return submissionResult(() -> savedInvites.decodePoster(file));
    }

    @PostMapping("/tto/invites")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<TkTiktokOneSavedInvites.Invite> saveInvite(@RequestBody TkTiktokOneSavedInvites.SaveRequest request) {
        return submissionResult(() -> savedInvites.save(request));
    }

    @PutMapping("/tto/invites/{id}/remark")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<TkTiktokOneSavedInvites.Invite> updateInviteRemark(@PathVariable("id") String id,
            @RequestBody TkTiktokOneSavedInvites.RemarkRequest request) {
        return submissionResult(() -> savedInvites.updateRemark(id, request));
    }

    @GetMapping("/tto/invites/{id}/status")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    public CommonResult<TkTiktokOneSavedInvites.JoinState> savedInviteStatus(@PathVariable("id") String id,
            @RequestParam("businessAccountId") long accountId) {
        return submissionResult(() -> savedInvites.status(accountId, id));
    }

    @GetMapping("/tto/invites/{id}/join-detail")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query')")
    @ApiAccessLog(enable = false)
    public CommonResult<TkTiktokOneSavedInvites.JoinDetail> savedInviteJoinDetail(@PathVariable("id") String id,
            @RequestParam("businessAccountId") long accountId) {
        return submissionResult(() -> savedInvites.joinDetail(accountId, id));
    }

    @GetMapping("/tto/invites/{id}/join-verification")
    @Operation(summary = "只读核验 TikTok One 达人加入状态")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:query') and @ss.hasPermission('tk:video-publish-center:query')")
    @RateLimiter(time = 60, count = 3, keyResolver = ExpressionRateLimiterKeyResolver.class,
            keyArg = "'tk:tto:join-verification:' + T(cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils).getLoginUserId()")
    @ApiAccessLog(enable = false)
    public CommonResult<TkTiktokOneSavedInvites.JoinVerification> verifySavedInviteJoin(@PathVariable("id") String id,
            @RequestParam("businessAccountId") long accountId) {
        return submissionResult(() -> savedInvites.verifyJoin(accountId, id));
    }

    @PostMapping("/tto/invites/{id}/join")
    @PreAuthorize("@ss.hasPermission('tk:business-publish-center:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<TkTiktokOneSavedInvites.JoinState> joinSavedInvite(@PathVariable("id") String id,
            @RequestParam("businessAccountId") long accountId) {
        return submissionResult(() -> savedInvites.join(accountId, id));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public CommonResult<?> invalidRequestBody() {
        return CommonResult.error(400, "请求内容格式不正确");
    }
}
