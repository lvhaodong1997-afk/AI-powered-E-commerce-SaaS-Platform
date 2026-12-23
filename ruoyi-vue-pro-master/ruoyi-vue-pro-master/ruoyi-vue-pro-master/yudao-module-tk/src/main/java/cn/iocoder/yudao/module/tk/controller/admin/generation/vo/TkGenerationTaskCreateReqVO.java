package cn.iocoder.yudao.module.tk.controller.admin.generation.vo;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.util.List;

@Schema(description = "管理后台 - TK 智能生成任务创建 Request VO")
@Data
public class TkGenerationTaskCreateReqVO {

    private Long companyId;
    private String sourceUrl;

    @Schema(description = "用户自定义生成任务名称", example = "夏季防晒视频")
    @Size(max = 128, message = "任务名称不能超过128个字符")
    private String title;

    @NotNull(message = "素材库不能为空")
    private Long libraryId;

    private Long productId;
    private Long templateId;
    private Long voiceId;
    private String ttsProvider;

    @JsonAlias({"voice_code", "video_id"})
    private String voiceCode;

    @Schema(description = "租户自定义音色编号；设置后由后端解析真实音色编码", example = "12")
    private Long voiceProfileId;
    private Boolean voiceEnabled;

    private String mimoVoiceMode;
    private String mimoVoiceCode;
    private String mimoVoicePrompt;
    private String mimoVoiceSampleUrl;

    @JsonAlias({"target_language", "language"})
    private String targetLanguage;
    private String materialPurpose;
    private String scriptMode;
    @Schema(description = "手动文案是否使用译文，默认关闭")
    private Boolean manualTranslationEnabled;
    @Schema(description = "手动文案原文快照；promptText 为本次实际使用的文案")
    @Size(max = 3000, message = "手动原文不能超过3000个字符")
    private String manualOriginalText;
    private String productCategoryCode;

    @JsonAlias({"clip_plan_mode", "videoGenerationMode", "video_generation_mode"})
    private String clipPlanMode;

    private Long referenceAnalysisId;
    private Long scriptOptionId;
    private List<Long> scriptOptionIds;
    private Integer videosPerScript;
    private String openingUploadId;
    private String openingVideoUrl;
    private String openingVideoName;
    private String openingProcessMode;
    private Integer openingClipStartSecond;
    private Integer openingClipEndSecond;
    private Integer referenceDuration;
    @Schema(description = "时长模式；不传保留原行为，FOLLOW_NARRATION 跟随完整配音")
    @javax.validation.constraints.Pattern(regexp = "FOLLOW_NARRATION", message = "不支持的时长模式")
    private String durationMode;
    private String segmentDurationConfig;
    private String promptText;
    private Boolean bgmEnabled;
    private Long bgmAssetId;
    private Double bgmVolume;
    private Long audioPresetId;
    private Integer audioPresetVersion;
    private Integer audioMixVersion;
    private Boolean subtitleEnabled;
    private String subtitleStyle;
    @javax.validation.constraints.Pattern(regexp = "fixed|smart|random")
    private String subtitleMode;
    @Size(max = 30)
    private List<String> subtitlePool;
    @javax.validation.constraints.Pattern(regexp = "template|sweep|pop|reveal|fade|bounce|marker|price|type|still")
    private String subtitleEffect;
    private String subtitlePositionMode;
    private Boolean subtitleKeywordEnabled;
    private String subtitleKeywords;
    private String subtitleKeywordMode;
    private Boolean subtitleKaraokeEnabled;
    private String subtitleActiveColor;
    private String subtitleKeywordColor;
    private String subtitleFontSize;

}
