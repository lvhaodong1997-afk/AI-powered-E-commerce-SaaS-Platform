package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import lombok.Data;

@Data
public class TkTiktokOneOfficialCampaignListReqVO {
    private Long tcmAccountId;
    private String campaignType;
    private Integer page;
    private Integer pageSize;
    private String campaignId;
}
