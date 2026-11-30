package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class TkTiktokTtoTcmAccountRespVO {
    private Long id;
    private Long companyId;
    private String ttoTcmAccountId;
    private String ttoTcmAccountIds;
    private String advertiserIds;
    private String displayName;
    private String scopes;
    private String tokenStatus;
    private String authStatus;
    private LocalDateTime lastAuthTime;
    private String failReason;
}
