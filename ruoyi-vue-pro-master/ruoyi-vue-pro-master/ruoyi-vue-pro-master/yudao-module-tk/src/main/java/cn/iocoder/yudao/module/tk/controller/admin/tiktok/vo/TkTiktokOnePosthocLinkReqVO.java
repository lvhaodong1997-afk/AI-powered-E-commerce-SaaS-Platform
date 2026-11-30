package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import lombok.Data;

@Data
public class TkTiktokOnePosthocLinkReqVO {
    private Long businessAccountId;
    private Long tcmAccountId;
    private String campaignId;
    private String videoId;
    private String officialInviteLink;
    private String handleName;
    private String linkRequestId;
    private String action;
    private Integer page;
    private Integer pageSize;
}
