package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import lombok.Data;

import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

@Data
public class TkTiktokOneAttachPublishReqVO {
    private Long onePublishId;
    @NotNull
    private Long businessAccountId;
    @Size(max = 2048)
    private String officialInviteLink;
    @Size(max = 64)
    private String campaignId;
    @Size(max = 2048)
    private String videoUrl;
    @Size(max = 4000)
    private String caption;
    @Size(max = 64)
    private String privacyLevel;
}
