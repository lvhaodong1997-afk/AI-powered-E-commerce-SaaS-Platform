package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Schema(description = "管理后台 - TikTok 商务 URL property 说明")
@Data
public class TkTiktokBusinessUrlPropertyRespVO {

    private String provider;
    private String urlPropertyDomain;
    private String ossOrigin;
    private String contentPostingVerifiedPullDomainKey;
    private String note;
    private List<String> checklist = new ArrayList<>();
}
