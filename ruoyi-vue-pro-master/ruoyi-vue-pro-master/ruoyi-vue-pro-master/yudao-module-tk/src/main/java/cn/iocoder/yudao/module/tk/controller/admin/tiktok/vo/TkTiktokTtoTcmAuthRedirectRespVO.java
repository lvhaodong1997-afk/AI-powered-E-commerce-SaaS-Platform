package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo;

import lombok.Data;

@Data
public class TkTiktokTtoTcmAuthRedirectRespVO {
    private String authorizeUrl;
    private String state;
    private boolean configured;
    private String failReason;
    private String registeredRedirectUri;
}
