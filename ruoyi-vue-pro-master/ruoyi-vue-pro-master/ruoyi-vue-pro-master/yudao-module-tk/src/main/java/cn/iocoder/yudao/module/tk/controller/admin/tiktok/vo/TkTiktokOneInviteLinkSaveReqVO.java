package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Schema(description = "管理后台 - 保存 TikTok One 官方邀请链接")
@Data
public class TkTiktokOneInviteLinkSaveReqVO {

    @NotBlank
    @Size(max = 2048)
    private String officialInviteLink;
    @Size(max = 64)
    private String campaignId;
    @Size(max = 64)
    private String partnerCampaignId;
}
