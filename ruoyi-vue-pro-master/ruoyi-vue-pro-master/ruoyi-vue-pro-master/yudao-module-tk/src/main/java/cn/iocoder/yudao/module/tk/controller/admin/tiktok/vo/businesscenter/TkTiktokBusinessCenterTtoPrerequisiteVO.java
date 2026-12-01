package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - TikTok One 前置条件")
@Data
public class TkTiktokBusinessCenterTtoPrerequisiteVO {

    private boolean tcmConfigured;
    private boolean tcmAccountAuthorized;
    private boolean officialInviteReady;
    private String blockedReason;
    private String hint;
}
