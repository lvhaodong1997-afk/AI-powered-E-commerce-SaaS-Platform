package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.Size;

@Schema(description = "管理后台 - 比对 TikTok One 官方邀请链接")
@Data
public class TkTiktokOneCampaignCompareReqVO {

    @Size(max = 64)
    private String ttoTcmAccountId;
    @Size(max = 4096)
    private String accessToken;
    @Size(max = 2048)
    private String referenceLink;
    private String campaignResponseJson;
    private boolean fetchLive;
}
