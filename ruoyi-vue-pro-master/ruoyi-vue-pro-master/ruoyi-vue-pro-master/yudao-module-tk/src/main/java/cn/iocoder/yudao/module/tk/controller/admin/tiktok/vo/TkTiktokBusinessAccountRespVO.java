package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - TikTok 商务发布账号 Response VO")
@Data
public class TkTiktokBusinessAccountRespVO {

    private Long id;
    private Long tenantId;
    private Long companyId;
    private String openId;
    private String displayName;
    private String username;
    private String avatarUrl;
    private String scopes;
    private LocalDateTime accessTokenExpireTime;
    private LocalDateTime refreshTokenExpireTime;
    private String tokenStatus;
    private String authStatus;
    private LocalDateTime lastAuthTime;
    private String failReason;
    private Integer status;
    private LocalDateTime createTime;
}
