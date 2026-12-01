package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - 商务发布中心发布结果 / 记录")
@Data
public class TkTiktokBusinessCenterPublishRespVO {

    private Long id;
    private Long businessAccountId;
    private String openId;
    private String mediaType;
    private Boolean draftFlag;
    private String caption;
    private String mediaUrls;
    private String shareId;
    private String officialStatus;
    private String officialMessage;
    private Object officialData;
    private String failReason;
    private LocalDateTime lastPollTime;
    private LocalDateTime createTime;
}
