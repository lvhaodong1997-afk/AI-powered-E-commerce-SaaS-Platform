package cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.businesscenter;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotNull;
import java.util.List;

@Schema(description = "管理后台 - 商务发布中心纯发布 Request VO")
@Data
public class TkTiktokBusinessCenterPublishReqVO {

    @NotNull(message = "商务账号编号不能为空")
    private Long businessAccountId;
    /** VIDEO 或 PHOTO，默认 VIDEO */
    private String mediaType;
    private Long generationTaskId;
    private String videoUrl;
    private List<String> photoImages;
    private Integer photoCoverIndex;
    private String title;
    private String caption;
    private List<String> hashtags;
    private Boolean draft;
    private String locationId;
    private String locationName;
    @Schema(description = "Validate explicit post settings (new admin publish form)")
    private Boolean validatePostSettings;
    private String privacyLevel;
    private Boolean disableComment;
    private Boolean disableDuet;
    private Boolean disableStitch;
    private Boolean isAiGenerated;
    private Boolean autoAddMusic;
    private Integer thumbnailOffset;
    private String customThumbnailUrl;
}
