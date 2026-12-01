package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - 商务发布媒体上传结果")
@Data
public class TkTiktokBusinessCenterMediaUploadRespVO {

    private String url;
    private String originalUrl;
}
