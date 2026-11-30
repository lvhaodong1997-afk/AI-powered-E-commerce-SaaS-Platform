package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import lombok.Data;

import javax.validation.constraints.NotBlank;

@Data
public class TkTiktokOneApplyCampaignReqVO {
    @NotBlank
    private String officialInviteLink;
    private String campaignId;
    private String campaignName;
}
