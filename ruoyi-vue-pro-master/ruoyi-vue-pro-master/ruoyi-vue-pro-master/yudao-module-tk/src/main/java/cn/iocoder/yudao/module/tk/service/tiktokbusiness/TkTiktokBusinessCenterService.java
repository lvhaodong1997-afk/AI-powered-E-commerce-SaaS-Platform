package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterMediaUploadRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterPublishReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterPublishRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterReadyVideoRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter.TkTiktokBusinessCenterTtoPrerequisiteVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

public interface TkTiktokBusinessCenterService {

    Map<String, Object> getProfile(Long businessAccountId);

    Map<String, Object> getInsights(Long businessAccountId, String startDate, String endDate);

    Map<String, Object> getTokenInfo(Long businessAccountId);

    List<TkTiktokBusinessCenterReadyVideoRespVO> listReadyVideos();

    TkTiktokBusinessCenterMediaUploadRespVO uploadMedia(MultipartFile file);

    TkTiktokBusinessCenterPublishRespVO publish(TkTiktokBusinessCenterPublishReqVO reqVO);

    TkTiktokBusinessCenterPublishRespVO pollPublishStatus(Long id);

    TkTiktokBusinessCenterPublishRespVO pollPublishStatusByShareId(Long businessAccountId, String shareId);

    PageResult<TkTiktokBusinessCenterPublishRespVO> getPublishPage(Long businessAccountId, PageParam pageParam);

    Map<String, Object> getVideoSettings(Long businessAccountId);

    Map<String, Object> suggestHashtags(Long businessAccountId, String keyword, String language);

    Map<String, Object> searchLocations(Long businessAccountId, String searchQuery);

    Map<String, Object> listVideos(Long businessAccountId, Map<String, String> query);

    Map<String, Object> listComments(Long businessAccountId, Map<String, String> query);

    Map<String, Object> listCommentReplies(Long businessAccountId, Map<String, String> query);

    Map<String, Object> createComment(Long businessAccountId, Map<String, Object> body);

    Map<String, Object> createCommentReply(Long businessAccountId, Map<String, Object> body);

    Map<String, Object> likeComment(Long businessAccountId, String commentId, String action);

    Map<String, Object> hideComment(Long businessAccountId, String commentId, String videoId, String action);

    Map<String, Object> deleteComment(Long businessAccountId, String commentId);

    Map<String, Object> uploadCommentImage(Long businessAccountId, MultipartFile file);

    Map<String, Object> trendingSearch(Long businessAccountId, Boolean personalized);

    Map<String, Object> recommendedKeywords(Long businessAccountId, String query, Boolean personalized);

    Map<String, Object> updateSparkSetting(Long businessAccountId, String itemId, Boolean adPromotable, Integer authorizationDays);

    Map<String, Object> createSparkAuthorize(Long businessAccountId, String itemId, Integer authorizationDays);

    Map<String, Object> getSparkStatus(Long businessAccountId, String itemId);

    Map<String, Object> deleteSparkAuthorize(Long businessAccountId, String itemId);

    Map<String, Object> recommendSparkVideos(Long businessAccountId, Map<String, String> query);

    TkTiktokBusinessCenterTtoPrerequisiteVO getTtoPrerequisites();

    Map<String, Object> joinCampaign(Long businessAccountId, String inviteLink);

    Map<String, Object> linkCampaignVideo(Long businessAccountId, String inviteLink, String videoId);
}
