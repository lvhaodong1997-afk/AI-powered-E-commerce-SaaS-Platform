package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class TkTiktokOneAttachPublishRespVO {
    private Long id;
    private Long onePublishId;
    private Long businessAccountId;
    private String openId;
    private String officialInviteLink;
    private String campaignId;
    private String videoUrl;
    private String caption;
    private String privacyLevel;
    private String shareId;
    private String postIds;
    private String attachStatus;
    private String joinStatus;
    private String publishStatus;
    private String tokenInfoScopes;
    private String failReason;
    private LocalDateTime lastPollTime;
    private LocalDateTime publishedTime;
    private Boolean watchNowVerified;
    private String productionNote;
    private LocalDateTime createTime;
}
