package cn.iocoder.yudao.module.tk.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.*;

import java.time.LocalDateTime;

@TableName("tk_tiktok_publish_detail")
@KeySequence("tk_tiktok_publish_detail_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TkTiktokPublishDetailDO extends TenantBaseDO {

    @TableId
    private Long id;

    private String businessTraceId;

    private Long companyId;
    private Long publishTaskId;
    private Long generationTaskId;
    private Long uploadedVideoId;
    private String sourceType;
    private Long accountId;
    private String channelId;
    private String accountDisplayName;
    private String publishId;
    private String publishUrl;
    private String tiktokStatus;
    private String status;
    private String postMode;
    private String privacyLevel;
    private String coverUrl;
    private Long coverTimestampMs;
    private Boolean allowComment;
    private Boolean allowDuet;
    private Boolean allowStitch;
    private Boolean commercialContent;
    private Boolean brandContent;
    private Boolean aigcContent;
    private String failReason;
    private Integer retryCount;
    private LocalDateTime publishUrlRegisteredTime;
    private LocalDateTime lastSyncTime;
    private String linkCaptureStatus;
    private Integer linkRetryCount;
    private LocalDateTime linkNextRetryTime;
    private String linkLastError;
    private Integer publicPostCount;

    private String transferSource;
    private String pullUrlCipher;
    private Long sourceFileSize;
    private String initPhase;
    private LocalDateTime initStartedAt;
    private LocalDateTime nextPollTime;
    private Long downloadedBytes;
}
