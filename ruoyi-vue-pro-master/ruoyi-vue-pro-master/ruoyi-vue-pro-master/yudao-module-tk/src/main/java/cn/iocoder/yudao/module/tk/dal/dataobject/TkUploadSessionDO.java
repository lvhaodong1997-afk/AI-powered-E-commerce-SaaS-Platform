package cn.iocoder.yudao.module.tk.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@TableName("tk_upload_session")
@KeySequence("tk_upload_session_seq")
@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = true)
public class TkUploadSessionDO extends TenantBaseDO {

    @TableId
    private Long id;

    private String uploadId;
    private String purpose;
    private String sourceObjectKey;
    private String sourceLocalPath;
    private String sourceSha256;
    private String sourceEtag;
    private String sourceVersionId;
    private String conversionClaimToken;
    private LocalDateTime conversionLeaseUntil;
    private Long resultMediaId;
    private String failReason;
    private Integer photoWidth;
    private Integer photoHeight;
    private String finalSha256;
    private LocalDateTime sourceCleanedAt;

    private Long companyId;

    private Long libraryId;

    private String fileName;

    private Long fileSize;

    private String contentType;

    private String storageMode;

    /** Unsigned object URL fixed at session creation; null means historical material bucket. */
    private String storageUrl;

    private String ossMultipartId;

    private String status;

    private LocalDateTime expiresAt;

    private LocalDateTime completedTime;

    private LocalDateTime cancelledTime;
}
