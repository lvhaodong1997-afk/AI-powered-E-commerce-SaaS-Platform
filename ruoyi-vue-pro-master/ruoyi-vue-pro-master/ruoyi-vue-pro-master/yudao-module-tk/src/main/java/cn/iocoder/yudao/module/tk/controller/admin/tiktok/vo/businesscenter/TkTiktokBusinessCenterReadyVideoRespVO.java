package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - 可供商务发布的系统成片")
@Data
public class TkTiktokBusinessCenterReadyVideoRespVO {

    private Long generationTaskId;
    private String title;
    private String outputUrl;
    private String publicUrl;
    private String urlReadyReason;
    private LocalDateTime createTime;
}
